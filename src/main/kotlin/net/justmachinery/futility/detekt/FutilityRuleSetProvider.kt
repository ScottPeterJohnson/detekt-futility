package net.justmachinery.futility.detekt

import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

class FutilityRuleSetProvider : RuleSetProvider {
    override val ruleSetId = RuleSetId("futility")

    override fun instance(): RuleSet {
        return RuleSet(
            ruleSetId,
            listOf(
                ::UnrelatedTypeEquality,
                ::ToStringNotAllowedRule,
            ),
        )
    }
}
