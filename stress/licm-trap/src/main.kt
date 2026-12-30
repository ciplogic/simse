package licm_trap

// What the motion keeps in a loop because the preheader would run it where the loop never
// did (`src/linear/LicmIl.kt`): a division whose divisor is a slot (`100 / n` with `n` 0 -
// a zero-trip loop) and an index into a list the loop can leave empty (`xs[0]`). A loop's
// body is never a candidate, so both stay. What does move is the second condition's own
// `xs.size()` - a pure call over a slot the loop never writes, safe on an empty list (the
// golden shows it above the label). The program prints the same two lines with the pass off.

fun main(): Unit {
    var n: Int = 0
    var i: Int = 0
    var total: Int = 0
    while (i < n) {
        total = total + (100 / n)
        i = i + 1
    }
    println("div survived " + total.toString())
    var xs: List<Int> = List<Int>()
    var j: Int = 0
    while (j < xs.size()) {
        total = total + xs[0]
        j = j + 1
    }
    println("index survived " + total.toString())
}
