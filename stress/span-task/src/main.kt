package spantask

suspend fun one(n: Int): Int {
    return n
}

// Under --span-hoist a loop of a task that suspends inside keeps its span in a field of the
// task's state (src/linear/SpanHoistIl.kt): written before the header, read through the field
// across the suspension. Three shapes of that field, none of them in span-shapes: two roots
// in one loop, a field for each - the second a root the loop's condition never reads; a
// header that is the join label of an `if` before the loop, split, the field written after
// the label; and a loop in a loop, the inner one suspending. A fourth is a place through
// the field (impl_specs/for-walk.md, "A place goes through the span"): an element's field
// stored through its address, and the address handed to a callee.

// 1: two roots, a field for each.
suspend fun twoRoots(a: List<Int>, b: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < a.size()) {
        total += a[i] * b[i] + one(i)
        i++
    }
    return total
}

// 2 and 3: the header is the join label of an `if` before the loop.
suspend fun joinedHead(xs: List<Int>, reset: Bool): Int {
    var total: Int = 0
    var i: Int = 5
    if (reset) {
        i = 0
    }
    while (i < xs.size()) {
        total += xs[i] + one(i)
        i++
    }
    return total
}

// 4: a loop in a loop, the inner one suspending.
suspend fun nested(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        val row: Int = xs[i]
        var j: Int = 0
        while (j < row) {
            total += xs[j] + one(j)
            j++
        }
        i++
    }
    return total
}

data class PlaceRow(var tag: Int)

fun readsTag(p: *PlaceRow): Int {
    return p.tag
}

// 5: a place in a suspending loop - an element's address through the field of the state.
suspend fun place(rows: List<PlaceRow>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < rows.size()) {
        val v: Int = i + one(i)
        rows[i].tag = v
        total += readsTag(rows[i])
        i++
    }
    return total
}

fun main(): Unit {
    val xs: List<Int> = listOf<Int>(1, 2, 3, 4)
    val ys: List<Int> = listOf<Int>(5, 6, 7, 8)
    println("1 " + twoRoots(xs, ys).toString())
    println("2 " + joinedHead(xs, false).toString())
    println("3 " + joinedHead(xs, true).toString())
    println("4 " + nested(xs).toString())
    val rows: List<PlaceRow> = listOf<PlaceRow>(PlaceRow(0), PlaceRow(0), PlaceRow(0))
    println("5 " + place(rows).toString())
}
