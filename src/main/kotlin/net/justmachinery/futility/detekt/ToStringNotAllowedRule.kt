package net.justmachinery.futility.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import dev.detekt.api.RuleName
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.resolution.KaExplicitReceiverValue
import org.jetbrains.kotlin.analysis.api.resolution.successfulFunctionCallOrNull
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression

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
class ToStringNotAllowedRule(config: Config) :
    Rule(config, "Usage of implicit or explicit toString() on forbidden type."),
    RequiresAnalysisApi {

    override val ruleName = RuleName("ToStringNotAllowed")

    override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
        super.visitSimpleNameExpression(expression)

        if (expression.text == "toString") {
            val parent = expression.parent as? KtCallExpression ?: return
            analyze(parent) {
                (parent.resolveToCall()?.successfulFunctionCallOrNull()
                    ?.partiallyAppliedSymbol
                    ?.dispatchReceiver as? KaExplicitReceiverValue)?.let {
                    checkExpression(it.expression)
                }
            }
        }
    }

    override fun visitStringTemplateExpression(expression: KtStringTemplateExpression) {
        super.visitStringTemplateExpression(expression)

        val entries = expression.entries.mapNotNull { it.expression }
        if (entries.isEmpty()) {
            return
        }
        analyze(expression) {
            entries.forEach { entry ->
                checkExpression(entry)
            }
        }
    }

    private fun KaSession.checkExpression(expression: KtExpression) {
        val type = expression.expressionType ?: return
        if (type.withNullability(false).isSubtypeOf(FORBIDDEN_MARKER)) {
            report(Finding(Entity.from(expression.parent), message = "toString not allowed on this type"))
        }
    }

    companion object {
        private val FORBIDDEN_MARKER = ClassId.topLevel(FqName(ToStringNotAllowed::class.qualifiedName!!))
    }
}
