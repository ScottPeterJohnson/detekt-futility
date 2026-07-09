package net.justmachinery.futility.detekt

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.rules.KotlinCoreEnvironmentTest
import io.gitlab.arturbosch.detekt.test.compileAndLintWithContext
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.junit.jupiter.api.Test

@KotlinCoreEnvironmentTest
internal class UnrelatedTypeEqualityTest(private val env: KotlinCoreEnvironment) {

    private fun lint(code: String) =
        UnrelatedTypeEquality(Config.empty).compileAndLintWithContext(env, code)

    @Test
    fun `reports equality between two unrelated final classes`() {
        val code = """
            class A
            class B
            fun f() = A() == B()
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports equality between two unrelated data classes with matching fields`() {
        val code = """
            data class D1(val n: Int)
            data class D2(val n: Int)
            fun f() = D1(1) == D2(1)
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports inequality between two unrelated data classes`() {
        val code = """
            data class D1(val n: Int)
            data class D2(val n: Int)
            fun f() = D1(1) != D2(2)
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports equality between an anonymous object and an unrelated final class`() {
        val code = """
            interface I
            class A
            fun f() = (object : I {}) == A()
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports final class compared against an unrelated open class`() {
        // A is final and not a subtype of O, so no instance of A can be an O.
        val code = """
            open class O
            class A
            fun f(o: O) = o == A()
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports equality between two unrelated open classes`() {
        // Single inheritance: no class can extend both O1 and O2.
        val code = """
            open class O1
            open class O2
            fun f(a: O1, b: O2) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `does not report open class against an interface`() {
        val code = """
            interface I
            open class O
            fun f(o: O, i: I) = o == i
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report abstract class against an interface`() {
        val code = """
            interface I
            abstract class C
            fun f(c: C, i: I) = c == i
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `reports final class against an interface it does not implement`() {
        val code = """
            interface I
            class A
            fun f(a: A, i: I) = a == i
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `does not report final class against an interface it implements`() {
        val code = """
            interface I
            class A : I
            fun f(a: A, i: I) = a == i
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report interface against interface`() {
        val code = """
            interface I1
            interface I2
            fun f(a: I1, b: I2) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `reports sealed class compared against an unrelated class`() {
        // Every branch of S is a class unrelated to A.
        val code = """
            sealed class S {
                class S1 : S()
                class S2 : S()
            }
            class A
            fun f(s: S, a: A) = s == a
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `does not report sealed class against its own branch`() {
        val code = """
            sealed class S {
                class S1 : S()
                class S2 : S()
            }
            fun f(s: S, s1: S.S1) = s == s1
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report sealed class when a branch implements the interface`() {
        val code = """
            interface I
            sealed class S {
                class S1 : S(), I
                class S2 : S()
            }
            fun f(s: S, i: I) = s == i
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `reports sealed interface whose implementations are all unrelated`() {
        val code = """
            sealed interface SI
            class C : SI
            open class O
            fun f(si: SI, o: O) = si == o
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `does not report nested sealed hierarchy sharing a branch`() {
        val code = """
            interface I
            sealed class S {
                sealed class Mid : S() {
                    class Leaf : Mid(), I
                }
                class S2 : S()
            }
            fun f(s: S, i: I) = s == i
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `reports both-nullable disjoint comparison with the null-check message`() {
        val code = """
            class A
            class B
            fun f(a: A?, b: B?) = a == b
        """.trimIndent()
        val findings = lint(code)
        findings shouldHaveSize 1
        findings.single().message shouldContain "only when both sides are null"
    }

    @Test
    fun `reports single-nullable disjoint comparison as always false`() {
        val code = """
            class A
            class B
            fun f(a: A?, b: B) = a == b
        """.trimIndent()
        val findings = lint(code)
        findings shouldHaveSize 1
        findings.single().message shouldContain "always false"
    }

    @Test
    fun `does not report nullable comparisons of the same type`() {
        val code = """
            class A
            fun f(a: A?, b: A) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report comparisons against null`() {
        val code = """
            class A
            fun f(a: A?) = a == null
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `reports same generic class with unrelated type arguments`() {
        val code = """
            fun f(a: List<Int>, b: List<String>) = a == b
        """.trimIndent()
        val findings = lint(code)
        findings shouldHaveSize 1
        findings.single().message shouldContain "unrelated type arguments"
    }

    @Test
    fun `does not report same generic class with related type arguments`() {
        // List is covariant and Int is a subtype of Number.
        val code = """
            fun f(a: List<Int>, b: List<Number>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report invariant generic class with related type arguments`() {
        // mutableListOf<Int>(1) == mutableListOf<Number>(1) is true: equality is element-wise.
        val code = """
            fun f(a: MutableList<Int>, b: MutableList<Number>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `reports generic classifiers related by subtyping with unrelated type arguments`() {
        // Aligned onto the common constructor: compared as List<Int> vs List<String>.
        val code = """
            fun f(a: MutableList<Int>, b: List<String>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports invariant type argument mismatch through one parameter of several`() {
        // Map keys are invariant; values match but String and Int keys are disjoint.
        val code = """
            fun f(a: Map<String, Int>, b: Map<Int, Int>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `reports nested generic argument mismatch`() {
        val code = """
            fun f(a: List<List<Int>>, b: List<List<String>>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `does not report contravariant positions`() {
        // A Comparator<Any> is both a Comparator<String> and a Comparator<Int>.
        val code = """
            fun f(a: Comparable<String>, b: Comparable<Int>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report star projections`() {
        val code = """
            fun f(a: Map<String, Int>, b: Map<*, Int>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `reports both-nullable type arguments`() {
        // listOf<Int?>(null) == listOf<String?>(null) is true.
        val code = """
            fun f(a: List<Int?>, b: List<String?>) = a == b
        """.trimIndent()
        lint(code) shouldHaveSize 1
    }

    @Test
    fun `does not report type parameters`() {
        val code = """
            class A
            fun <T> f(t: T, a: A) = t == a
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }

    @Test
    fun `does not report other binary operators`() {
        val code = """
            fun f() = 1 + 2
        """.trimIndent()
        lint(code) shouldHaveSize 0
    }
}
