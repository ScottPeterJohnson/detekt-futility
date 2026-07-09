package net.justmachinery.futility.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.renderer.types.impl.KaTypeRendererForSource
import org.jetbrains.kotlin.analysis.api.symbols.KaClassKind
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaNamedClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbolModality
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaStarTypeProjection
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.KaTypeArgumentWithVariance
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.types.Variance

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
class UnrelatedTypeEquality(config: Config) : Rule(
    config,
    description = "== between two unrelated types is likely unintended. If not use explicit .equals() instead.",
), RequiresAnalysisApi {
    private sealed class Disjoint {
        object Classifiers : Disjoint()
        class Arguments(val left: KaType, val right: KaType) : Disjoint()
    }

    override fun visitBinaryExpression(expression: KtBinaryExpression) {
        super.visitBinaryExpression(expression)

        val operation = expression.operationToken
        if (operation != KtTokens.EQEQ && operation != KtTokens.EXCLEQ){
            return
        }

        val left = expression.left ?: return
        val right = expression.right ?: return

        analyze(expression) {
            val leftType = left.expressionType ?: return
            if(leftType is KaErrorType){ return }
            val rightType = right.expressionType ?: return
            if(rightType is KaErrorType){ return }

            val disjoint = disjointness(leftType, rightType) ?: return

            val message = when (disjoint) {
                is Disjoint.Classifiers -> {
                    val leftName = leftType.withNullability(false).classNameOrType()
                    val rightName = rightType.withNullability(false).classNameOrType()
                    val bothNullable = leftType.isNullable && rightType.isNullable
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
                    "'${expression.text}' compares ${renderShort(leftType)} and ${renderShort(rightType)} " +
                        "with unrelated type arguments ${renderShort(disjoint.left)} and ${renderShort(disjoint.right)}. " +
                        "If a cross-type equals makes this meaningful, call .equals() explicitly."
                }
            }
            report(Finding(Entity.from(expression), message))
        }
    }

    /**
     * Whether values of the two types can never be meaningfully equal, and why. Null means the
     * comparison is (or can't be proven not to be) coherent.
     */
    private fun KaSession.disjointness(leftType: KaType, rightType: KaType): Disjoint? {
        val lhs = leftType.withNullability(false)
        val rhs = rightType.withNullability(false)

        // `x == null` and other Nothing-typed operands compare fine against everything.
        if (lhs.isNothingType || rhs.isNothingType){
            return null
        }

        // Directly related types share instances trivially.
        if (lhs.isSubtypeOf(rhs) || rhs.isSubtypeOf(lhs)){
            return null
        }

        // Type parameters and other non-class classifiers can't be decided; stay quiet.
        val leftClassType = lhs as? KaClassType ?: return null
        val rightClassType = rhs as? KaClassType ?: return null
        val leftClass = leftClassType.symbol as? KaClassSymbol ?: return null
        val rightClass = rightClassType.symbol as? KaClassSymbol ?: return null
        if (!mayShareInstance(leftClass, rightClass)){
            return Disjoint.Classifiers
        }

        return argumentDisjointness(leftClassType, rightClassType, leftClass, rightClass)
    }

    /**
     * The classifiers are compatible; check whether generic type arguments make the comparison
     * incoherent anyway. Erasure means this isn't "provably always false" — two empty lists of
     * disjoint element types are equal — but comparing e.g. List<Int> to List<String> is usually pretty nonsensical.
     */
    private fun KaSession.argumentDisjointness(
        lhs: KaClassType,
        rhs: KaClassType,
        leftClass: KaClassSymbol,
        rightClass: KaClassSymbol,
    ): Disjoint? {
        // Align both sides onto a common classifier so arguments correspond:
        // ArrayList<Int> vs List<String> is compared as List<Int> vs List<String>.
        val (a, b) = when {
            leftClass == rightClass -> lhs to rhs
            leftClass.isSubClassOf(rightClass) ->
                (supertypeWithSymbol(lhs, rightClass) ?: return null) to rhs
            rightClass.isSubClassOf(leftClass) ->
                lhs to (supertypeWithSymbol(rhs, leftClass) ?: return null)
            // Unrelated-but-compatible classifiers (interfaces): no argument correspondence.
            else -> return null
        }

        val parameters = (a.symbol as? KaNamedClassSymbol)?.typeParameters ?: return null
        for ((index, parameter) in parameters.withIndex()) {
            val pa = a.typeArguments.getOrNull(index) ?: return null
            val pb = b.typeArguments.getOrNull(index) ?: return null
            if (pa is KaStarTypeProjection || pb is KaStarTypeProjection){
                continue
            }
            val paType = (pa as? KaTypeArgumentWithVariance) ?: continue
            val pbType = (pb as? KaTypeArgumentWithVariance) ?: continue
            // Contravariant positions can't be disjoint: a Comparator<Any> is both a
            // Comparator<String> and a Comparator<Int>.
            val variances = listOf(parameter.variance, paType.variance, pbType.variance)
            if (variances.any { it == Variance.IN_VARIANCE }){
                continue
            }
            if (disjointness(paType.type, pbType.type) != null){
                return Disjoint.Arguments(paType.type, pbType.type)
            }
        }
        return null
    }

    private fun KaSession.supertypeWithSymbol(type: KaType, symbol: KaClassSymbol): KaClassType? =
        type.allSupertypes.firstOrNull { (it as? KaClassType)?.symbol == symbol } as? KaClassType

    /**
     * Whether some runtime instance could be of both [a] and [b] — i.e. whether a common subtype
     * could exist.
     */
    private fun KaSession.mayShareInstance(a: KaClassSymbol, b: KaClassSymbol): Boolean {
        if (a == b || a.isSubClassOf(b) || b.isSubClassOf(a)){
            return true
        }
        // A sealed type's instances are exactly the instances of its known subclasses.
        if (a.modality == KaSymbolModality.SEALED){
            return (a as? KaNamedClassSymbol)?.sealedClassInheritors.orEmpty().any { mayShareInstance(it, b) }
        }
        if (b.modality == KaSymbolModality.SEALED){
            return (b as? KaNamedClassSymbol)?.sealedClassInheritors.orEmpty().any { mayShareInstance(a, it) }
        }
        val aInterface = a.classKind == KaClassKind.INTERFACE
        val bInterface = b.classKind == KaClassKind.INTERFACE
        return when {
            // Two unrelated classes: single inheritance means no common subtype can exist.
            !aInterface && !bInterface -> false
            // Two interfaces: some class elsewhere could implement both.
            aInterface && bInterface -> true
            // Class vs interface: only a subclass of a non-final class could implement it.
            else -> (if (aInterface) b else a).modality != KaSymbolModality.FINAL
        }
    }

    private fun KaType.classNameOrType(): String =
        (this as? KaClassType)?.classId?.shortClassName?.asString() ?: toString()

    @OptIn(KaExperimentalApi::class)
    private fun KaSession.renderShort(type: KaType): String =
        type.render(KaTypeRendererForSource.WITH_SHORT_NAMES, position = Variance.INVARIANT)
}
