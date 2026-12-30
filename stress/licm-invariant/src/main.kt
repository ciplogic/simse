package licm_invariant

// The loop-invariant motion (`src/linear/LicmIl.kt`) where it moves: a loop's header block,
// the straight run from the label to the first branch - a `while`'s condition. Nothing in a
// loop's body is a candidate, so a shape is pinned here by standing in the condition. Three
// in one condition, each computed once in the preheader, where the golden shows each above
// the label:
//
//   - a field read of a local the loop neither writes nor hands out (`cfg.limit`);
//   - a pure zero-argument call (`tick()`) - the purity table's word;
//   - the sum of the two: loop-carried until the first two have moved, so it goes on the
//     pass's second round - the motion runs to a fixed point.
//
// The control's condition reads a field the loop writes: refused, read again every trip.

data class Config(var limit: Int, var step: Int)

data fun tick(): Int {
    return 7
}

// `cfg.limit + tick()` is 17: seventeen trips, and the sum of 0 to 16 is 136.
fun hoisted(): Int {
    val cfg: Config = Config(10, 3)
    var sum: Int = 0
    var i: Int = 0
    while (i < cfg.limit + tick()) {
        sum = sum + i
        i = i + 1
    }
    return sum
}

// `cfg.limit` falls by two a trip: three trips, and 1 - hoisted, it would be fifteen.
fun refused(): Int {
    val cfg: Config = Config(6, 1)
    var sum: Int = 0
    var i: Int = 0
    while (i < cfg.limit) {
        cfg.limit = cfg.limit - 2
        sum = sum + i
        i = i + 1
    }
    return sum
}

fun main(): Unit {
    println(hoisted().toString())
    println(refused().toString())
}
