package staticslist

// The list literal initializes a file-level variable (limitations.md used to list this as
// not compiling): `listOf(...)` is not a call, and its declaration exists only so the
// checker has a signature to read. An initializer is spelled from syntax - the one path
// with no IL - so the spelling there has to be the literal's own, `List<T>{...}`, with
// the type the variable declares or the one the call writes.

val xs: List<Int> = listOf(1, 2, 3)
val words: List<Str> = listOf("a", "b")
val typed: List<Int> = listOf<Int>(4, 5)
var grown: List<Int> = listOf(1)

// A file-level static reads in `main` like any other, and a `var` one still mutates.
fun main(): Int {
    println(xs.size())
    println(xs[0] + xs[2])
    println(words.size())
    println(words[1])
    println(typed[1])
    grown.append(9)
    println(grown.size())
    return 0
}
