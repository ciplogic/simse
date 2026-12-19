package fixtures

// A generator's and a task's own loops, in the plan (impl_specs/for-walk.md, "A generator's
// and a task's bodies in the plan"; `--for-walk` in `compiler-args`). A body the flattening
// made keeps the `for` template's machine in a field of its state object, typed by the
// machine's class; planned, a loop the walk rewrites builds none, the field is left out of
// the class, and - nothing building the machine any more - its class is not in the file:
// no `Span_iterValues_yieldable`, no `Range_iterValues_yieldable`, with their `advance`,
// `tryAdvance` and factories. Before, the loops were walked in the bodies pass all the same,
// and the class stayed, named by the field. The golden is the emission.
//
// The value form with a yield or a suspension inside the loop is not here: the walk's
// counter is a slot of its own there, which the return drops, and the loop keeps its machine
// (`stress/for-walk-suspend`). Every expectation is by hand (`main`).

suspend fun one(): Int {
    return 1
}

// A generator, the indexed form, the index read, the yield in the loop.
fun tens(vals: List<Int>): ..Int {
    for ((v, i) in vals) {
        yield v * 10 + i
    }
}

// A generator over a range.
fun squares(n: Int): ..Int {
    for ((v, i) in 0 until n) {
        yield v * v
    }
}

// A task whose loop is walked, the suspension after it.
suspend fun total(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((v, i) in xs) {
        sum = sum + v
    }
    val add: Int = one()
    return sum + add
}

// A task with the suspension inside the loop: the counter is the template's own field, and
// the resume enters at the header.
suspend fun stepped(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((v, i) in xs) {
        val extra: Int = one()
        sum = sum + v + extra
    }
    return sum
}

// tens 10 + 1, 20 + 2, 30 + 3: 63; squares 0 + 1 + 4: 5; total 1 + 2 + 3 + 1: 7;
// stepped (1 + 1) + (2 + 1) + (3 + 1): 9.
fun main(): Unit {
    val xs: List<Int> = listOf(1, 2, 3)
    var b: Int = 0
    for (v in tens(xs)) {
        b = b + v
    }
    var e: Int = 0
    for (v in squares(3)) {
        e = e + v
    }
    println("tens: " + b.toString())
    println("squares: " + e.toString())
    println("total: " + total(*xs).toString())
    println("stepped: " + stepped(*xs).toString())
}
