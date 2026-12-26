package localafterblock

// A local is visible from its declaration onward and inside its own block
// (specs/declarations.md, "Hoisting"). After the block that declared it has ended, the
// name means what the enclosing scopes bind it to - here a file-level val, which the
// checker accepts (`moduleAnswers`). The compiler used to declare every local at the top of
// the function under one name per declaration, and the block's local kept the plain name:
// the read after the block was handed to that local, a stale one, and printed 1 for 10.
// A body lowered from the syntax resolves a name through its scopes, and a local gives
// its name way in the frame when the body meets the name free anywhere (`noteFreeName`).
val n: Int = 10
val text: Str = "static"

fun pick(c: Bool): Int {
    if (c) {
        val n: Int = 1
        return n
    }
    return n
}

fun main(): Unit {
    println(pick(true).toString())
    println(pick(false).toString())
    if (true) {
        val n: Int = 2
        println(n.toString())
    }
    println(n.toString())
    var i: Int = 0
    while (i < 2) {
        val text: Str = "local"
        println(text)
        i = i + 1
    }
    println(text)
}
