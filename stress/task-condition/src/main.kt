package taskcondition

// A suspension in a condition. `impl_specs/async.md` said this was rejected, with a report
// that pointed into the prelude (`src/rtl:199:31: unsupported type 'T'`) instead of the
// condition, and told the reader to bind the call to a local first. On the tree's compiler
// both shapes build and answer what the source says; the case pins that, and the page is
// corrected with it.

suspend fun one(): Int {
    return 1
}

// `while (i + one() <= n)`: i runs 1 to 6, and the total is 21.
suspend fun total(n: Int): Int {
    var i: Int = 0
    var total: Int = 0
    while (i + one() <= n) {
        i++
        total = total + i
    }
    return total
}

// `if (one() + i > 2)`: true first at i = 2, the third element.
suspend fun firstBig(xs: List<Int>): Int {
    var i: Int = 0
    while (i < xs.size()) {
        if (one() + i > 2) {
            return xs[i]
        }
        i++
    }
    return -1
}

fun main(): Int {
    println("total: " + total(6).toString())
    val xs: List<Int> = listOf(5, 6, 7, 8)
    println("firstBig: " + firstBig(xs).toString())
    return 0
}
