package staticsinit

// A file-level variable's initializer is a body (impl_specs/statics.md, "The initializer is
// a body"). It used to be spelled from the syntax alone, so it got none of the lowering a
// body gets, and the compiler before the change refused two of these: a lambda in one with
// `unsupported: a lambda outside a closure construction`, and a union class's construction
// with `unsupported: construct a union class in a 'var'/'val' declaration`.

typealias IntFn = (Int) -> Int

union class Shape(var Radius: Int, var Label: Str)

val base: Int = 40

// An initializer that builds a closure. Its parameter has no annotation: the variable's
// declared type is where it comes from, as it is for a local's.
val plusBase: IntFn = (n) -> n + base

// An initializer that constructs a union class, one that calls, one that constructs a
// data class, and a literal.
val round: Shape = Shape(5)
val xs: List<Int> = listOf(1, 2, 3)
val box: Box = Box(5)
val title: Str = "statics"

data class Box(var value: Int) {
    fun twice(): Int {
        return this.value * 2
    }
}

fun main(): Int {
    // A call through a static of callable type: through its value, as a local's is.
    println(plusBase(2).toString())
    println(xs.size().toString())
    println(box.twice().toString())
    println(title)
    println((round.getTypeOf() == SmShapeTypes.Radius).toString())
    return 0
}
