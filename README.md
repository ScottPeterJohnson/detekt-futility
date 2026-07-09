# detekt-futility

A few custom [detekt](https://detekt.dev) rules.

Ruleset id: **`futility`**.

## Rules

### `UnrelatedTypeEquality`

 Reports `==` / `!=` comparisons whose operand types can never hold the same instance, or whose
 generic type arguments make the comparison incoherent.

 Kotlin inherits Java's `equals(Any?)` contract, so the compiler permits structural equality
 checks between completely unrelated types. This is bad and a giant footgun. You almost always want to compare related types.

 Disjointness is decided on the class hierarchy: two unrelated classes can never share an
 instance (single inheritance), a final class can never be an interface it doesn't implement,
 and sealed hierarchies are expanded into their known subclasses. Interface-vs-interface and
 open-class-vs-interface stay quiet, since a common subtype could exist elsewhere.

 When the classifiers are compatible but the types are generic, type arguments are compared
 recursively: `List<Int> == List<String>` is incoherent even though erasure makes it legal.
 Contravariant (`in`) positions are skipped — (a `Comparator<Any>` is a `Comparator<String>`),
 as are star projections.
 
 If both operands are nullable the comparison isn't provably constant — `null == null` is true —
 but equating two otherwise-disjoint types is then just a confusing way to write
 `a == null && b == null`, so it is reported with its own message.
 
Noncompliant:
```kotlin
 open class O
 class A
 class B
 data class D1(val n: Int)
 data class D2(val n: Int)
 
 A() == B()          // always false
 D1(1) == D2(1)      // always false
 D1(1) != D2(2)      // always true
 fun f(o: O) = o == A()                          // always false: A is final and not a subtype of O
 fun g(a: A?, b: B?) = a == b                    // true only when both are null, flagged by rule
 fun h(a: List<Int>, b: List<String>) = a == b   // incoherent type arguments
 ```

Compliant:
```kotlin
class A
open class O : A()
interface I

A() == A()                      // same type
fun f(o: O) = o == A()          // O is a subtype of A; a common runtime value is possible
fun f(o: O, i: I) = o == i      // a subclass of O could implement I
fun g(a: List<Int>, b: List<Number>) = a == b   // Int is a subtype of Number
```

### `ToStringNotAllowed`

Some types need more care than a default string conversion. Implement the marker interface
`net.justmachinery.futility.detekt.ToStringNotAllowed` (or `MultipleStringRepresentations`)
and this rule flags every `x.toString()` call and string-template
interpolation (`"$x"`).

```kotlin
class RawEmailAddress(val value: String) : ToStringNotAllowed

fun log(addr: RawEmailAddress) {
    println("got mail from $addr")     // reported
    println(addr.toString())           // reported
    println("got mail from ${addr.value}") // fine
}
```

The marker interfaces ship in this jar, so using them means depending on it at compile time too
(`implementation`/`compileOnly`), not just `detektPlugins`.

### Requires type resolution

These rules are built against detekt 2.0 and use the Kotlin Analysis API for type resolution
(`RequiresAnalysisApi`). They only fire under the type-resolving detekt entrypoints — the
`detektMain` / `detektTest` Gradle tasks, or the CLI with `--analysis-mode full` plus
`--classpath` / `--jvm-target`.

## Using it

Add the jar to the `detektPlugins` configuration:

```kotlin
dependencies {
    detektPlugins("net.justmachinery.futility:detekt-futility:VERSION")
}
```

Enable rules in your detekt config:

```yaml
futility:
  active: true
  UnrelatedTypeEquality:
    active: true
  ToStringNotAllowed:
    active: true
```

## Building

```bash
./gradlew build                        # compile + test
./gradlew test -Pcompile-test-snippets # also type-check the code snippets in the tests
./gradlew publishToMavenLocal          # install to ~/.m2 for local consumption
```
