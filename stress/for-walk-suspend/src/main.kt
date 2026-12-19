package fixtures

// A suspension inside a walked loop (impl_specs/for-walk.md, "The suspension's callees";
// `--for-walk` in `compiler-args`; `expected.cpp.out` is its emission). The task lowering
// spells a suspending call as `<f>Task(args)`, then `tasksSuspendAt`, a `return`, a resume
// label and `<f>_smResult(handle)` - names no table placed, so the proof refused every loop
// a suspension stood in. They are placed now, by what `f` writes: the callee's own mask, so
// a loop is walked or refused exactly as it is with a call that does not suspend.
//
// A walked step keeps what a resume needs in fields - the template's counter, the span, the
// loop variable - and its header re-reads the span from its field on every entry, so a
// resume (which jumps to the header) finds nothing missing. The value form's counter would
// be a local of the walk's own, which the suspension's `return` drops: that form stays with
// its machine.
//
// Walked: `indexed` (the callee takes nothing), `peeking` (a callee reading the walked list
// through a pointer - its factory writes nothing), `innerWhile` (an inner loop, the
// suspension inside it), `breakAfter`, `continueAfter`, `earlyReturn` (the jumps around a
// resume), `twice` (two suspensions in an iteration, the index passed on). Refused:
// `setting` (the callee writes an element of the walked list through its pointer: the
// factory writes position 0), `valued` (the value form). Every expectation is by hand.

suspend fun one(): Int {
    return 1
}

suspend fun peek(xs: *List<Int>): Int {
    return xs[0]
}

suspend fun setFirst(xs: *List<Int>): Unit {
    xs[0] = 9
}

suspend fun twiceOf(n: Int): Int {
    return n * 2
}

suspend fun indexed(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        val add: Int = one()
        sum = sum + x * add + i
    }
    return sum
}

suspend fun peeking(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        val first: Int = peek(xs)
        sum = sum + x * first
    }
    return sum
}

suspend fun innerWhile(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        var k: Int = 0
        while (k < x) {
            val add: Int = one()
            sum = sum + add
            k = k + 1
        }
    }
    return sum
}

suspend fun breakAfter(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        val add: Int = one()
        sum = sum + x * add
        if (i == 1) {
            break
        }
    }
    return sum
}

suspend fun continueAfter(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        val add: Int = one()
        if (i == 1) {
            continue
        }
        sum = sum + x * add + i
    }
    return sum
}

suspend fun earlyReturn(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        val add: Int = one()
        sum = sum + x * add
        if (i == 1) {
            return sum
        }
    }
    return sum
}

suspend fun twice(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        val a: Int = one()
        val b: Int = twiceOf(i)
        sum = sum + a + b
    }
    return sum
}

// The hazard: the element is read at the head, before the body writes the list.
suspend fun setting(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        setFirst(xs)
        sum = sum + x + i
    }
    return sum
}

suspend fun valued(xs: *List<Int>): Int {
    var sum: Int = 0
    for (x in xs) {
        val add: Int = one()
        sum = sum + x * add
    }
    return sum
}

suspend fun afterLoop(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        sum = sum + x
    }
    val add: Int = one()
    return sum + add
}

// Over 1 2 3, a fresh list each: indexed (1 + 0) + (2 + 1) + (3 + 2) = 9; peeking 1 + 2 + 3
// = 6; innerWhile 1 + 2 + 3 = 6; breakAfter 1 + 2 = 3; continueAfter (1 + 0) + (3 + 2) = 6;
// earlyReturn 1 + 2 = 3; twice (1 + 0) + (1 + 2) + (1 + 4) = 9; setting 1 + 2 + 3 + 0 + 1 +
// 2 = 9 (each element read before the body's write); valued 1 + 2 + 3 = 6; afterLoop 6 + 1
// = 7.
fun main(): Unit {
    val a: List<Int> = listOf(1, 2, 3)
    println("indexed: " + indexed(*a).toString())
    val b: List<Int> = listOf(1, 2, 3)
    println("peeking: " + peeking(*b).toString())
    val c: List<Int> = listOf(1, 2, 3)
    println("innerWhile: " + innerWhile(*c).toString())
    val d: List<Int> = listOf(1, 2, 3)
    println("breakAfter: " + breakAfter(*d).toString())
    val e: List<Int> = listOf(1, 2, 3)
    println("continueAfter: " + continueAfter(*e).toString())
    val f: List<Int> = listOf(1, 2, 3)
    println("earlyReturn: " + earlyReturn(*f).toString())
    val g: List<Int> = listOf(1, 2, 3)
    println("twice: " + twice(*g).toString())
    val h: List<Int> = listOf(1, 2, 3)
    println("setting: " + setting(*h).toString())
    val j: List<Int> = listOf(1, 2, 3)
    println("valued: " + valued(*j).toString())
    val k: List<Int> = listOf(1, 2, 3)
    println("afterLoop: " + afterLoop(*k).toString())
}
