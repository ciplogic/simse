package licm_reduced

// The smallest loop whose counter the motion must leave alone (`src/linear/LicmIl.kt`):
// `i = i + 1` reads its own destination, so it is loop-carried, not invariant - moved out,
// the loop never ends. The emission is the same with the pass off: nothing here is a
// candidate, and that is what the case holds.

fun main(): Unit {
    var i: Int = 0
    while (i < 5) {
        i = i + 1
    }
    println(i.toString())
}
