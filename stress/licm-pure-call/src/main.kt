package licm_pure_call

// Stage 1 of the loop-invariant motion (`src/linear/LicmIl.kt`): a call the purity table
// proves, standing in a loop's condition, over a slot the loop never writes, is computed
// once in the preheader. `triple(base)` is 21: twenty-one trips, and the sum of 0 to 20 is
// 210 - the golden shows the call above the label. The second loop writes the argument
// inside itself: refused, the call answers per trip (`base` falls by one a trip, its triple
// by three: six trips, 15) - hoisted, it would be twenty-one trips and 210.

data fun triple(n: Int): Int = n * 3

fun main(): Unit {
    var base: Int = 7
    var i: Int = 0
    var total: Int = 0
    while (i < triple(base)) {
        total = total + i
        i = i + 1
    }
    println(total.toString())

    var k: Int = 0
    var falling: Int = 0
    while (k < triple(base)) {
        base = base - 1
        falling = falling + k
        k = k + 1
    }
    println(falling.toString())
}
