package net.justmachinery.futility.detekt

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import io.gitlab.arturbosch.detekt.api.internal.RequiresTypeResolution
import org.jetbrains.kotlin.descriptors.ClassDescriptor
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.renderer.DescriptorRenderer
import org.jetbrains.kotlin.resolve.BindingContext
import org.jetbrains.kotlin.resolve.DescriptorUtils
import org.jetbrains.kotlin.types.KotlinType
import org.jetbrains.kotlin.types.TypeConstructor
import org.jetbrains.kotlin.types.TypeUtils
import org.jetbrains.kotlin.types.Variance
import org.jetbrains.kotlin.types.error.ErrorUtils
import org.jetbrains.kotlin.types.typeUtil.isNothing
import org.jetbrains.kotlin.types.typeUtil.isSubtypeOf
import org.jetbrains.kotlin.types.typeUtil.makeNotNullable
import org.jetbrains.kotlin.types.typeUtil.supertypes

/**
 * Reports `==` / `!=` comparisons whose operand types can never hold the same instance, or whose
 * generic type arguments make the comparison incoherent.
 *
 * Kotlin inherits Java's `equals(Any?)` contract, so the compiler permits structural equality
 * checks between completely unrelated types. This is bad and a giant footgun. You almost always want to compare related types.
 *
 * Disjointness is decided on the class hierarchy: two unrelated classes can never share an
 * instance (single inheritance), a final class can never be an interface it doesn't implement,
 * and sealed hierarchies are expanded into their known subclasses. Interface-vs-interface and
 * open-class-vs-interface stay quiet, since a common subtype could exist elsewhere.
 *
 * When the classifiers are compatible but the types are generic, type arguments are compared
 * recursively: `List<Int> == List<String>` is incoherent even though erasure makes it legal.
 * Contravariant (`in`) positions are skipped — (a `Comparator<Any>` is a `Comparator<String>`),
 * as are star projections.
 *
 * If both operands are nullable the comparison isn't provably constant — `null == null` is true —
 * but equating two otherwise-disjoint types is then just a confusing way to write
 * `a == null && b == null`, so it is reported with its own message.
 *
 * <noncompliant>
 * open class O
 * class A
 * class B
 * data class D1(val n: Int)
 * data class D2(val n: Int)
 *
 * A() == B()          // always false
 * D1(1) == D2(1)      // always false
 * D1(1) != D2(2)      // always true
 * fun f(o: O) = o == A()                          // always false: A is final and not a subtype of O
 * fun g(a: A?, b: B?) = a == b                    // true only when both are null, flagged by rule
 * fun h(a: List<Int>, b: List<String>) = a == b   // incoherent type arguments
 * </noncompliant>
 *
 * <compliant>
 * class A
 * open class O : A()
 * interface I
 *
 * A() == A()                      // same type
 * fun f(o: O) = o == A()          // O is a subtype of A; a common runtime value is possible
 * fun f(o: O, i: I) = o == i      // a subclass of O could implement I
 * fun g(a: List<Int>, b: List<Number>) = a == b   // Int is a subtype of Number
 * </compliant>
 */
@RequiresTypeResolution
class UnrelatedTypeEquality(config: Config) : Rule(config) {
    override val issue = Issue(
        javaClass.simpleName,
        Severity.Defect,
        "== between two unrelated types is likely unintended. If not use explicit .equals() instead.",
        Debt.FIVE_MINS,
    )

    private sealed class Disjoint {
        object Classifiers : Disjoint()
        class Arguments(val left: KotlinType, val right: KotlinType) : Disjoint()
    }

    override fun visitBinaryExpression(expression: KtBinaryExpression) {
        super.visitBinaryExpression(expression)

        val operation = expression.operationToken
        if (operation != KtTokens.EQEQ && operation != KtTokens.EXCLEQ){
            return
        }

        if (bindingContext == BindingContext.EMPTY){
            return
        }

        val left = expression.left ?: return
        val right = expression.right ?: return

        val leftType = bindingContext.getType(left)?.takeUnless { it.isErroneous() } ?: return
        val rightType = bindingContext.getType(right)?.takeUnless { it.isErroneous() } ?: return

        val disjoint = disjointness(leftType, rightType) ?: return

        val message = when (disjoint) {
            is Disjoint.Classifiers -> {
                val leftName = leftType.makeNotNullable().classNameOrType()
                val rightName = rightType.makeNotNullable().classNameOrType()
                val bothNullable = TypeUtils.isNullableType(leftType) && TypeUtils.isNullableType(rightType)
                if (bothNullable) {
                    "'${expression.text}' compares otherwise-unrelated nullable types $leftName and $rightName; " +
                        "it is ${if (operation == KtTokens.EQEQ) "true" else "false"} only when both sides are null. " +
                        "Write the null checks explicitly instead."
                } else {
                    "'${expression.text}' compares unrelated types $leftName and $rightName; " +
                        "the result is always ${if (operation == KtTokens.EQEQ) "false" else "true"}."
                }
            }
            is Disjoint.Arguments -> {
                "'${expression.text}' compares ${leftType.render()} and ${rightType.render()} " +
                    "with unrelated type arguments ${disjoint.left.render()} and ${disjoint.right.render()}. " +
                    "If a cross-type equals makes this meaningful, call .equals() explicitly."
            }
        }
        report(CodeSmell(issue, Entity.from(expression), message))
    }

    /**
     * Whether values of the two types can never be meaningfully equal, and why. Null means the
     * comparison is (or can't be proven not to be) coherent.
     */
    private fun disjointness(leftType: KotlinType, rightType: KotlinType): Disjoint? {
        val lhs = leftType.makeNotNullable()
        val rhs = rightType.makeNotNullable()

        // `x == null` and other Nothing-typed operands compare fine against everything.
        if (lhs.isNothing() || rhs.isNothing()){
            return null
        }

        // Directly related types share instances trivially.
        if (lhs.isSubtypeOf(rhs) || rhs.isSubtypeOf(lhs)){
            return null
        }

        // Type parameters and other non-class classifiers can't be decided; stay quiet.
        val leftClass = lhs.classDescriptor() ?: return null
        val rightClass = rhs.classDescriptor() ?: return null
        if (!mayShareInstance(leftClass, rightClass)){
            return Disjoint.Classifiers
        }

        return argumentDisjointness(lhs, rhs, leftClass, rightClass)
    }

    /**
     * The classifiers are compatible; check whether generic type arguments make the comparison
     * incoherent anyway. Erasure means this isn't "provably always false" — two empty lists of
     * disjoint element types are equal — but comparing e.g. List<Int> to List<String> is usually pretty nonsensical.
     */
    private fun argumentDisjointness(
        lhs: KotlinType,
        rhs: KotlinType,
        leftClass: ClassDescriptor,
        rightClass: ClassDescriptor,
    ): Disjoint? {
        // Align both sides onto a common constructor so arguments correspond:
        // ArrayList<Int> vs List<String> is compared as List<Int> vs List<String>.
        val (a, b) = when {
            lhs.constructor == rhs.constructor -> lhs to rhs
            DescriptorUtils.isSubclass(leftClass, rightClass) ->
                (lhs.supertypeWithConstructor(rhs.constructor) ?: return null) to rhs
            DescriptorUtils.isSubclass(rightClass, leftClass) ->
                lhs to (rhs.supertypeWithConstructor(lhs.constructor) ?: return null)
            // Unrelated-but-compatible classifiers (interfaces): no argument correspondence.
            else -> return null
        }

        for ((index, parameter) in a.constructor.parameters.withIndex()) {
            val pa = a.arguments.getOrNull(index) ?: return null
            val pb = b.arguments.getOrNull(index) ?: return null
            if (pa.isStarProjection || pb.isStarProjection){
                continue
            }
            // Contravariant positions can't be disjoint: a Comparator<Any> is both a
            // Comparator<String> and a Comparator<Int>.
            val variances = listOf(parameter.variance, pa.projectionKind, pb.projectionKind)
            if (variances.any { it == Variance.IN_VARIANCE }){
                continue
            }
            if (disjointness(pa.type, pb.type) != null){
                return Disjoint.Arguments(pa.type, pb.type)
            }
        }
        return null
    }

    private fun KotlinType.supertypeWithConstructor(constructor: TypeConstructor): KotlinType? =
        supertypes().firstOrNull { it.constructor == constructor }

    /**
     * Whether some runtime instance could be of both [a] and [b] — i.e. whether a common subtype
     * could exist.
     */
    private fun mayShareInstance(a: ClassDescriptor, b: ClassDescriptor): Boolean {
        if (DescriptorUtils.isSubclass(a, b) || DescriptorUtils.isSubclass(b, a)){
            return true
        }
        // A sealed type's instances are exactly the instances of its known subclasses.
        if (a.modality == Modality.SEALED){
            return a.sealedSubclasses.any { mayShareInstance(it, b) }
        }
        if (b.modality == Modality.SEALED){
            return b.sealedSubclasses.any { mayShareInstance(a, it) }
        }
        val aInterface = a.kind == ClassKind.INTERFACE
        val bInterface = b.kind == ClassKind.INTERFACE
        return when {
            // Two unrelated classes: single inheritance means no common subtype can exist.
            !aInterface && !bInterface -> false
            // Two interfaces: some class elsewhere could implement both.
            aInterface && bInterface -> true
            // Class vs interface: only a subclass of a non-final class could implement it.
            else -> (if (aInterface) b else a).modality != Modality.FINAL
        }
    }

    private fun KotlinType.isErroneous(): Boolean = ErrorUtils.containsErrorType(this)

    private fun KotlinType.classDescriptor(): ClassDescriptor? =
        constructor.declarationDescriptor as? ClassDescriptor

    private fun KotlinType.classNameOrType(): String =
        classDescriptor()?.name?.asString() ?: toString()

    private fun KotlinType.render(): String = DescriptorRenderer.SHORT_NAMES_IN_TYPES.renderType(this)
}
