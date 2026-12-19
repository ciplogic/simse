package fixtures

// An index nothing reads, in a flattened body (impl_specs/for-walk.md, "The index nothing
// reads"; `--for-walk` in `compiler-args`). The template makes the indexed form's counter
// whether or not the syntax's index is read, and the flattening leaves no binding to an
// index nothing reads: a generator's and a task's loop is then the indexed form with no
// binding ops. The element is read into the loop variable right after the test there -
// before anything of the body - as the step read it. Placed by a fixed offset instead, it
// landed wherever the fifth op after the step stood: after the body's first read of the
// variable, a step late (`taskUnread` answered 4), or inside an inner loop, past a label a
// resume jumps to - a read of slots the return had dropped (`innerWhile` crashed).
//
// A plain body with the index unread is the value form - no binding, and so no counter
// found - and stands here to show the difference. Every expectation is by hand (`main`).

suspend fun one(): Int {
    return 1
}

// A generator, the index unread, an inner loop with the yield inside it.
fun innerWhile(vals: List<Int>): ..Int {
    for ((x, i) in vals) {
        var k: Int = 0
        while (k < x) {
            yield k
            k = k + 1
        }
    }
}

// A generator over a range, the index unread.
fun rangeUnread(n: Int): ..Int {
    for ((v, i) in 0 until n) {
        yield v * 2
    }
}

// A generator, the index read: the binding stands, and the element after it.
fun usedIndex(vals: List<Int>): ..Int {
    for ((x, i) in vals) {
        yield x * 10 + i
    }
}

// A plain body, the index unread: the value form.
fun plainUnread(vals: List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in vals) {
        sum = sum + x
    }
    return sum
}

// A task, the index unread, the loop variable the body's first read; a suspension after
// the loop makes the body a flattened one.
suspend fun taskUnread(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        sum = sum + x
    }
    val add: Int = one()
    return sum + add
}

// A task, the index unread, an inner loop in the body.
suspend fun taskInner(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        var k: Int = 0
        while (k < x) {
            sum = sum + 1
            k = k + 1
        }
    }
    val add: Int = one()
    return sum + add
}

// innerWhile 0 + (0 + 1) + (0 + 1 + 2) = 4; rangeUnread 0 + 2 + 4 = 6; usedIndex 10 + 21 +
// 32 = 63; plainUnread 1 + 2 + 3 = 6; taskUnread 1 + 2 + 3 + 1 = 7; taskInner 1 + 2 + 3 +
// 1 = 7.
fun main(): Unit {
    val xs: List<Int> = listOf(1, 2, 3)
    var a: Int = 0
    for (v in innerWhile(xs)) {
        a = a + v
    }
    var b: Int = 0
    for (v in rangeUnread(3)) {
        b = b + v
    }
    var c: Int = 0
    for (v in usedIndex(xs)) {
        c = c + v
    }
    println("innerWhile: " + a.toString())
    println("rangeUnread: " + b.toString())
    println("usedIndex: " + c.toString())
    println("plainUnread: " + plainUnread(xs).toString())
    println("taskUnread: " + taskUnread(*xs).toString())
    println("taskInner: " + taskInner(*xs).toString())
}
