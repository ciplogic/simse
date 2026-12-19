package app

// A local is visible only inside its own block, from its declaration onward
// (specs/declarations.md, "Hoisting"): one declared in an `if`'s arm, or a loop's variable,
// is not in scope after it. The compiler before accepted both and ran them, the first on the
// value the block had left in the hoisted slot.

fun main(): Unit {
    if (true) {
        val z: Int = 1
        println(z.toString())
    }
    println(z.toString())
    for (x in listOf<Int>(1, 2)) {
        println(x.toString())
    }
    println(x.toString())
}
