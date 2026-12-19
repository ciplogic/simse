package fixtures

// The value form's counter in a flattened body, where the loop holds a yield or a
// suspension (impl_specs/for-walk.md, "The value form's counter is a field in a flattened
// body"; `--for-walk` in `compiler-args`). The walk's counter is a slot of its own, which
// the return drops, so these loops kept their machine - refused as `counter: no field to
// keep it across the loop's yield` - and `Span_iterValues_yieldable`,
// `Range_iterValues_yieldable` stood in the file. Now the counter is kept in the field the
// machine went into: the state class writes it an `Int`, the header reads it on every entry
// and writes it back after the bump. The golden is the emission, with no machine in it.
//
// Every expectation is by hand (`main`).

suspend fun one(): Int {
    return 1
}

// A generator over a list, the yield in the loop.
fun doubled(vals: List<Int>): ..Int {
    for (v in vals) {
        yield v * 2
    }
}

// A generator over a range, the yield in the loop.
fun squares(n: Int): ..Int {
    for (v in 0 until n) {
        yield v * v
    }
}

// A generic generator: its class one template, its method walked once in the plan and once
// in the prototype pass, the counter's field recorded under the same key in each.
fun echo<T>(vals: List<T>): ..T {
    for (v in vals) {
        yield v
    }
}

// Two loops, each with its yield: two counters.
fun twoLoops(xs: List<Int>, ys: List<Int>): ..Int {
    for (x in xs) {
        yield x
    }
    for (y in ys) {
        yield y * 10
    }
}

// A loop in a loop, the yield in the inner one: the outer's counter crosses the yield too.
fun nested(xs: List<Int>, ys: List<Int>): ..Int {
    for (x in xs) {
        for (y in ys) {
            yield x * 10 + y
        }
    }
}

// A task with the suspension inside the loop.
suspend fun stepped(xs: *List<Int>): Int {
    var sum: Int = 0
    for (v in xs) {
        val extra: Int = one()
        sum = sum + v + extra
    }
    return sum
}

// doubled over 1, 2, 3: 2, 4, 6 - three values, 12. squares(4): 0, 1, 4, 9 - four, 14.
// echo over 1, 2, 3: 1, 2, 3 - three, 6. twoLoops yields over 1, 2, 3 and then over 1, 2:
// 1, 2, 3, 10, 20 - five, 36. nested(ys, ys): 11, 12, 21, 22 - four, 66. stepped:
// (1 + 1) + (2 + 1) + (3 + 1): 9. A count beside each sum: a counter that came back wrong
// after a resume would repeat or skip a value.
fun main(): Unit {
    val xs: List<Int> = listOf(1, 2, 3)
    val ys: List<Int> = listOf(1, 2)
    var b: Int = 0
    var n: Int = 0
    for (v in doubled(xs)) {
        b = b + v
        n++
    }
    println(`doubled: @n value(s), @b`)
    var e: Int = 0
    var m: Int = 0
    for (v in squares(4)) {
        e = e + v
        m++
    }
    println(`squares: @m value(s), @e`)
    var g: Int = 0
    var q: Int = 0
    for (v in echo(xs)) {
        g = g + v
        q++
    }
    println(`echo: @q value(s), @g`)
    var t: Int = 0
    var o: Int = 0
    for (v in twoLoops(xs, ys)) {
        t = t + v
        o++
    }
    println(`twoLoops: @o value(s), @t`)
    var d: Int = 0
    var p: Int = 0
    for (v in nested(ys, ys)) {
        d = d + v
        p++
    }
    println(`nested: @p value(s), @d`)
    println("stepped: " + stepped(*xs).toString())
}
