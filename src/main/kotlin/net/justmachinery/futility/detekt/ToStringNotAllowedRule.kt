package net.justmachinery.futility.detekt

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import io.gitlab.arturbosch.detekt.api.internal.RequiresTypeResolution
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.resolve.BindingContext
import org.jetbrains.kotlin.resolve.calls.util.getReceiverExpression
import org.jetbrains.kotlin.resolve.calls.util.getResolvedCall
import org.jetbrains.kotlin.resolve.descriptorUtil.fqNameSafe
import org.jetbrains.kotlin.types.typeUtil.supertypes

/**
 * Marker for types whose default string conversion requires more care than toString() —
 * implement this and the [ToStringNotAllowedRule] flags implicit or explicit toString() usage.
 */
interface ToStringNotAllowed

/** Marker for types with several string representations, none of which is a sensible default. */
interface MultipleStringRepresentations : ToStringNotAllowed

/**
 * Reports explicit `x.toString()` calls and string-template interpolation (`"$x"`) on types
 * implementing [ToStringNotAllowed], so a class can opt out of ever silently becoming its
 * default string.
 */
@RequiresTypeResolution
class ToStringNotAllowedRule(config: Config) : Rule(config) {
    override val issue = Issue(
        "ToStringNotAllowed",
        Severity.CodeSmell,
        "Usage of implicit or explicit toString() on forbidden type.",
        Debt.TWENTY_MINS,
    )

    override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
        super.visitSimpleNameExpression(expression)
        if (bindingContext == BindingContext.EMPTY){
            return
        }

        if (expression.text == "toString") {
            val parent = expression.parent as? KtCallExpression ?: return
            val receiver = parent.getResolvedCall(bindingContext)?.getReceiverExpression() ?: return
            checkExpression(receiver)
        }
    }

    override fun visitStringTemplateExpression(expression: KtStringTemplateExpression) {
        super.visitStringTemplateExpression(expression)
        if (bindingContext == BindingContext.EMPTY){
            return
        }

        expression.entries.mapNotNull { it.expression }.forEach { entry ->
            checkExpression(entry)
        }
    }

    private fun checkExpression(expression: KtExpression) {
        val type = bindingContext.getType(expression) ?: return
        val relevantTypes = listOf(type) + type.supertypes()
        if (relevantTypes.any { it.constructor.declarationDescriptor?.fqNameSafe?.asString() == FORBIDDEN_MARKER }) {
            report(CodeSmell(issue, Entity.from(expression.parent), message = "toString not allowed on this type"))
        }
    }

    companion object {
        private val FORBIDDEN_MARKER = ToStringNotAllowed::class.qualifiedName!!
    }
}
