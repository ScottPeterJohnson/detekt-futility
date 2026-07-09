package net.justmachinery.futility.detekt

import dev.detekt.api.Config
import dev.detekt.test.junit.KotlinCoreEnvironmentTest
import dev.detekt.test.lintWithContext
import dev.detekt.test.utils.KotlinEnvironmentContainer
import io.kotest.matchers.collections.shouldHaveSize
import org.junit.jupiter.api.Test

@KotlinCoreEnvironmentTest
internal class ToStringNotAllowedRuleTest(private val env: KotlinEnvironmentContainer) {

    private fun lint(code: String) =
        ToStringNotAllowedRule(Config.empty).lintWithContext(
            env,
            "import net.justmachinery.futility.detekt.ToStringNotAllowed\n" +
                "import net.justmachinery.futility.detekt.MultipleStringRepresentations\n" +
                code,
        )

    @Test
    fun `reports explicit toString on a forbidden type`() {
        val code = """
            class Secret : ToStringNotAllowed
            fun f(s: Secret) = s.toString()
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports string template interpolation of a forbidden type`() {
        val code = """
            class Secret : ToStringNotAllowed
            fun f(s: Secret) = "value: ${'$'}s"
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports explicit toString nested inside a string template`() {
        val code = """
            class Secret : ToStringNotAllowed
            fun f(s: Secret) = "value: ${'$'}{s.toString()}"
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports through transitive marker interfaces`() {
        val code = """
            class Ambiguous : MultipleStringRepresentations
            fun f(a: Ambiguous) = "${'$'}a"
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports through subtyping`() {
        val code = """
            open class Secret : ToStringNotAllowed
            class MoreSecret : Secret()
            fun f(s: MoreSecret) = "${'$'}s"
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `does not report toString on ordinary types`() {
        val code = """
            class Ok
            fun f(o: Ok) = o.toString() + "${'$'}o"
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report templates interpolating ordinary values`() {
        val code = """
            fun f(n: Int) = "n is ${'$'}n"
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }
}
