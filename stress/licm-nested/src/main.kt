package licm_nested

// The loop-invariant motion over loops in loops (`src/linear/LicmIl.kt`): what a loop cannot
// change is weighed per loop, and only a header's straight run is a candidate. Each answer is
// the same with the pass off.
//
//   - three deep, the innermost condition reading `cfg.limit`: the read leaves the innermost
//     loop and lands in the middle loop's body, just before the inner label - the middle
//     loop's own condition branches before that point, so it goes no further, and the
//     outermost, which writes it, is never asked. Eighteen trips, and `limit` ends at 0;
//   - two headers back to back (an outer body that begins with its inner loop);
//   - a `while (true)` opened by branches, a `continue` past its middle;
//   - a `for` with a `continue`.

data class Config(var limit: Int, var step: Int)

fun adjacent(): Int {
    val cfg: Config = Config(10, 3)
    var total: Int = 0
    var i: Int = 0
    while (true) {
        while (i < cfg.limit) {
            total = total + cfg.step
            i = i + 1
        }
        break
    }
    return total * 1000 + i
}

fun withContinue(): Int {
    val cfg: Config = Config(6, 2)
    var total: Int = 0
    var i: Int = 0
    while (true) {
        if (i == 3) {
            i = i + 1
            continue
        }
        if (i >= cfg.limit) {
            break
        }
        total = total + cfg.step
        i = i + 1
    }
    return total * 100 + i
}

fun forContinue(): Int {
    val cfg: Config = Config(4, 5)
    val xs: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7)
    var total: Int = 0
    for ((x, k) in xs) {
        if (k == cfg.step - 5) {
            continue
        }
        total = total + x * cfg.limit
    }
    return total
}

fun nested(): Int {
    val cfg: Config = Config(4, 1)
    var trips: Int = 0
    var round: Int = 0
    while (round < 2) {
        var j: Int = 0
        while (j < 3) {
            var k: Int = 0
            while (k < cfg.limit) {
                trips = trips + 1
                k = k + 1
            }
            j = j + 1
        }
        cfg.limit = cfg.limit - 2
        round = round + 1
    }
    return trips * 10 + cfg.limit
}

fun main(): Unit {
    println(nested().toString())
    println(adjacent().toString())
    println(withContinue().toString())
    println(forContinue().toString())
}
