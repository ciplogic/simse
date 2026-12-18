package for_walk_form

// The for-walk on the form (impl_specs/for-walk.md, `--for-walk-il`): the loop is found and
// proved after the extraction, by its own ops, and rewritten there. This case runs every
// form the rewrite makes and every shape around a loop it has to keep straight, with the
// outputs the machine path gives:
//
//   * the value form and the indexed form, in a plain body;
//   * `continue` and `break` in both - the counter is bumped at the top of the header, so a
//     `continue` lands before the bump and no jump is retargeted;
//   * the pointer form (`for (*v in xs)`, and indexed), which binds the element's place;
//   * a `Range`: `until`, `..`, the indexed form, an empty one, one element;
//   * nested loops, an empty list and a one-element list, a loop that always breaks, a loop
//     ending an `if` arm;
//   * a body the flattening made: the loop before the yield, an indexed loop with a yield
//     inside, and the value form with one inside - which has no field for its counter, so
//     the proof refuses it and the machine's loop stays.

// ---- the value form, the indexed form ----

fun partValue(): Int {
    var vals: List<Int> = List<Int>()
    var i: Int = 0
    while (i < 5) {
        vals.append(i * i)
        i++
    }
    var total: Int = 0
    for (x in vals) {
        total += x
    }
    println("value: " + total.toString())
    return total
}

// `continue` skips the odd indices, `break` stops at index 6.
fun partIndexed(): Int {
    var vals: List<Int> = List<Int>()
    var i: Int = 0
    while (i < 10) {
        vals.append(i * i)
        i++
    }
    var text: Str = ""
    var sum: Int = 0
    for ((x, at) in vals) {
        if (at % 2 == 1) {
            continue
        }
        text = text + at.toString() + ":" + x.toString() + " "
        sum += x
        if (at == 6) {
            break
        }
    }
    println(text)
    println("indexed sum: " + sum.toString())
    return sum
}

fun partValueJumps(): Int {
    var vals: List<Int> = List<Int>()
    var i: Int = 0
    while (i < 8) {
        vals.append(i)
        i++
    }
    var text: Str = ""
    for (x in vals) {
        if (x == 2 || x == 5) {
            continue
        }
        if (x == 6) {
            break
        }
        text = text + x.toString()
    }
    println("jumps: " + text)
    return 0
}

// ---- the pointer form ----

fun partPointer(): Int {
    var vals: List<Int> = List<Int>()
    var i: Int = 0
    while (i < 4) {
        vals.append(i + 10)
        i++
    }
    for (*v in vals) {
        *v = *v + 1
    }
    var text: Str = ""
    for ((v, at) in vals) {
        text = text + at.toString() + "=" + v.toString() + " "
    }
    println("pointer: " + text)
    for ((*v, at) in vals) {
        if (at == 1) {
            continue
        }
        *v = *v * 2
    }
    var total: Int = 0
    for (v in vals) {
        total += v
    }
    println("pointer indexed: " + total.toString())
    return total
}

// ---- a range ----

fun partRange(): Int {
    var text: Str = ""
    for (i in 0 until 5) {
        text = text + i.toString()
    }
    println("until: " + text)
    text = ""
    for ((v, i) in 3..6) {
        text = text + i.toString() + "=" + v.toString() + " "
    }
    println("range indexed: " + text)
    var count: Int = 0
    for (i in 7..5) {
        count++
    }
    println("empty: " + count.toString())
    text = ""
    for (i in 4..4) {
        text = text + i.toString()
    }
    println("one: " + text)
    text = ""
    for (i in 2 until 7) {
        if (i == 4) {
            continue
        }
        if (i == 6) {
            break
        }
        text = text + i.toString()
    }
    println("range jumps: " + text)
    return count
}

// ---- nested, and the shapes around a loop ----

// The inner loop skips its second element and stops before its last.
fun partNested(): Int {
    var rows: List<List<Int>> = List<List<Int>>()
    var r: Int = 0
    while (r < 3) {
        var row: List<Int> = List<Int>()
        var c: Int = 0
        while (c < 4) {
            row.append(r * 10 + c)
            c++
        }
        rows.append(row)
        r++
    }
    var total: Int = 0
    for (row in rows) {
        for ((v, c) in row) {
            if (c == 1) {
                continue
            }
            if (c == 3) {
                break
            }
            total += v
        }
    }
    println("nested: " + total.toString())
    return total
}

fun partEdges(): Int {
    var none: List<Int> = List<Int>()
    var text: Str = ""
    for (x in none) {
        text = text + x.toString()
    }
    for ((x, at) in none) {
        text = text + at.toString()
    }
    println("none: [" + text + "]")
    var one: List<Int> = List<Int>()
    one.append(7)
    text = ""
    for ((x, at) in one) {
        text = text + at.toString() + ":" + x.toString() + " "
    }
    println("one element: [" + text + "]")
    return 0
}

// A body that always leaves has no header: the test, the element, the body, once.
fun partAlwaysBreaks(): Int {
    var vals: List<Int> = List<Int>()
    var i: Int = 0
    while (i < 5) {
        vals.append(i)
        i++
    }
    var text: Str = ""
    for (x in vals) {
        text = text + x.toString()
        break
    }
    for ((x, at) in vals) {
        text = text + at.toString()
        break
    }
    for (i in 0 until 9) {
        text = text + "r"
        break
    }
    println("always breaks: " + text)
    return 0
}

// A loop ends each arm of an `if`: the exit label is the arm's end, and what follows the
// `if` is in neither loop.
fun partArm(flag: Bool): Int {
    var vals: List<Int> = List<Int>()
    var i: Int = 0
    while (i < 3) {
        vals.append(i + 1)
        i++
    }
    var total: Int = 0
    if (flag) {
        for (x in vals) {
            total += x
        }
    } else {
        for (x in vals) {
            total += 10 * x
        }
    }
    var text: Str = ""
    for ((x, at) in vals) {
        if (x == 2) {
            break
        } else {
            text = text + at.toString() + x.toString()
        }
    }
    println("arm text: " + text)
    return total
}

// ---- a body the flattening made ----

// The loop completes before the suspension: nothing of it has to cross one.
fun sumThen(xs: List<Int>): ..Int {
    var total: Int = 0
    for (x in xs) {
        total += x
    }
    yield total
}

// The indexed form's counter is a field of the state object: it crosses the yield.
fun indexedYield(xs: List<Int>): ..Int {
    for ((x, at) in xs) {
        yield at * 100 + x
    }
}

// The value form's counter would be a slot of the step: it has no field to cross a yield
// with, so the proof refuses the loop and the machine's own stays.
fun valueYield(xs: List<Int>): ..Int {
    for (x in xs) {
        yield x
    }
}

// A `continue` before the yield, in the indexed form: the skipped iteration still bumps.
fun indexedContinue(xs: List<Int>): ..Int {
    for ((x, at) in xs) {
        if (at == 1) {
            continue
        }
        yield x
    }
}

suspend fun one(): Int {
    return 1
}

// The task lowering: an indexed loop in a `suspend fun`, and no suspension inside it.
suspend fun totalIndexed(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, at) in xs) {
        sum = sum + x * at
    }
    return sum
}

// A range with a suspension inside the loop, the value form: refused, and the machine's.
suspend fun totalOf(n: Int): Int {
    var sum: Int = 0
    for (i in 0 until n) {
        val add: Int = one()
        sum = sum + i * add
    }
    return sum
}

// An indexed `Range` with a yield inside: the counter is the template's field.
fun rangeYield(): ..Int {
    for ((v, i) in 2..4) {
        yield v * 10 + i
    }
}

// The pointer form in a flattened body: the loop before the suspension.
fun pointerThen(xs: List<Int>): ..Int {
    for (*v in xs) {
        *v = *v + 1
    }
    var total: Int = 0
    for (v in xs) {
        total += v
    }
    yield total
}

// The indexed pointer form with a suspension inside.
fun pointerYield(xs: List<Int>): ..Int {
    for ((*v, at) in xs) {
        *v = *v + at
        yield *v
    }
}

// A span behind a pointer: read through once, before the loop.
fun overPointer(view: *Span<Int>): Int {
    var total: Int = 0
    for ((x, i) in *view) {
        total += x * (i + 1)
    }
    return total
}

// A `Range` in the value form, the loop before the yield: walked, as a span's is.
fun rangeThen(n: Int): ..Int {
    var total: Int = 0
    for (i in 0 until n) {
        total += i
    }
    yield total
}

fun main(): Int {
    partValue()
    partIndexed()
    partValueJumps()
    partPointer()
    partRange()
    partNested()
    partEdges()
    partAlwaysBreaks()
    println("arm true: " + partArm(true).toString())
    println("arm false: " + partArm(false).toString())
    val xs: List<Int> = listOf<Int>(3, 1, 4)
    var text: Str = ""
    for (v in sumThen(xs)) {
        text = text + v.toString() + " "
    }
    println("sumThen: " + text)
    text = ""
    for (v in indexedYield(xs)) {
        text = text + v.toString() + " "
    }
    println("indexedYield: " + text)
    text = ""
    for (v in valueYield(xs)) {
        text = text + v.toString() + " "
    }
    println("valueYield: " + text)
    text = ""
    for (v in indexedContinue(xs)) {
        text = text + v.toString() + " "
    }
    println("indexedContinue: " + text)
    println("totalIndexed: " + totalIndexed(*xs).toString())
    println("totalOf: " + totalOf(5).toString())
    text = ""
    for (v in rangeYield()) {
        text = text + v.toString() + " "
    }
    println("rangeYield: " + text)
    val ps: List<Int> = listOf<Int>(5, 6, 7)
    text = ""
    for (v in pointerThen(ps)) {
        text = text + v.toString() + " "
    }
    println("pointerThen: " + text)
    val qs: List<Int> = listOf<Int>(5, 6, 7)
    text = ""
    for (v in pointerYield(qs)) {
        text = text + v.toString() + " "
    }
    println("pointerYield: " + text)
    val vals: List<Int> = listOf<Int>(3, 1, 4)
    val view: Span<Int> = spanOf(vals)
    println("overPointer: " + overPointer(*view).toString())
    text = ""
    for (v in rangeThen(5)) {
        text = text + v.toString() + " "
    }
    println("rangeThen: " + text)
    return 0
}
