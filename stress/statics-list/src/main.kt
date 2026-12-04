package staticslist

// The list literal initializes a file-level variable (limitations.md used to list this as
// not compiling): `listOf(...)` is not a call, and its declaration exists only so the
// checker has a signature to read. An initializer is spelled from syntax - the one path
// with no IL - so the spelling there has to be the literal's own, `List<T>{...}`, typed
// as the extraction types it: the argument the call writes, else its first element, and
// here also the type the variable declares.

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
