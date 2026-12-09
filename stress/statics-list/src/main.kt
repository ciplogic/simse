package staticslist

// The list literal initializes a file-level variable (limitations.md used to list this as
// not compiling): `listOf(...)` is not a call, and its declaration exists only so the
// checker has a signature to read. The initializer used to be spelled from syntax, the one
// path with no IL, and the spelling there had to be the literal's own. An initializer is a
// body now (impl_specs/statics.md, "The initializer is a body"), so the extraction builds
// the same `Pack` for it as for a local's - the type from the argument the call writes,
// else the first element's.
val xs: List<Int> = listOf(1, 2, 3)
val words: List<Str> = listOf("a", "b")
val typed: List<Int> = listOf<Int>(4, 5)
var grown: List<Int> = listOf(1)

// Nested in another expression, where no declaration gives the type: the first element's.
val count: Int = listOf(10, 20, 30).size()
val first: Str = listOf("x", "y")[0]

// A file-level static reads in `main` like any other, and a `var` one still mutates.
fun main(): Int {
    println(xs.size())
    println(xs[0] + xs[2])
    println(words.size())
    println(words[1])
    println(typed[1])
    grown.append(9)
    println(grown.size())
    println(count)
    println(first)
    return 0
}
