package net.justmachinery.futility.detekt

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.RuleSet
import io.gitlab.arturbosch.detekt.api.RuleSetProvider

class FutilityRuleSetProvider : RuleSetProvider {
    override val ruleSetId: String = "futility"

    override fun instance(config: Config): RuleSet {
        return RuleSet(
            ruleSetId,
            listOf(
                UnrelatedTypeEquality(config),
                ToStringNotAllowedRule(config),
            ),
        )
    }
}
