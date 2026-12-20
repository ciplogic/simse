package spanplace

// A loop whose span the tree binds used to lose every store made *through* an element.
// `c[i].value = v` was rewritten to `span[i].value = v`, and an index read on a span is the
// getter's value (specs/functions.md): the store reached a copy of the element. An index
// that is a base or is written - a member's or an index's receiver, the operand of a `*`, a
// call's argument, an assignment's target - stays on the container now, and a loop whose
// every read is one binds nothing. Each function below is one shape of that store on a root
// a span can be taken of; the expectations are by hand.

data class Cell(var value: Int, var notes: List<Int>)

fun bump(p: *Cell): Unit {
    p.value = p.value + 100
}

fun cells(): List<Cell> {
    val c: List<Cell> = List<Cell>()
    c.append(Cell(1, listOf(1, 2)))
    c.append(Cell(2, listOf(3)))
    return c
}

// 1: a field stored through the element.
fun fieldStore(c: List<Cell>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].value = i * 10
        i++
    }
    return c[0].value + c[1].value
}

// 2: one loop, two lists: the span binds for the one read whole, not for the one written
// through.
fun twoLists(values: List<Int>, cells: List<Cell>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < values.size()) {
        total += values[i]
        cells[i].value = values[i] * 2
        i++
    }
    return total + cells[0].value + cells[1].value
}

// 3: a member chain stored through the element.
fun chainStore(c: List<Cell>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].notes[0] = i + 5
        i++
    }
    return c[0].notes[0] + c[1].notes[0]
}

// 4: a method on a member chain - a growing call, so the loop is not bound at all.
fun chainCall(c: List<Cell>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].notes.append(i)
        i++
    }
    return c[0].notes.size() + c[1].notes.size()
}

// 5: a callee writing through the element's address.
fun throughCallee(c: List<Cell>): Int {
    var i: Int = 0
    while (i < c.size()) {
        bump(*c[i])
        i++
    }
    return c[0].value + c[1].value
}

// 6: fields read through the element: borrowed, not copied.
fun fieldRead(c: List<Cell>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += c[i].value + c[i].notes[0]
        i++
    }
    return total
}

// 7: a pointer root.
fun pointerRoot(g: *List<Cell>): Int {
    var i: Int = 0
    while (i < g.size()) {
        g[i].value = i * 3
        i++
    }
    return g[0].value + g[1].value
}

// 8: a reference root: the caller's list is the one written.
fun referenceRoot(c: &List<Cell>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].value = i + 7
        i++
    }
    return 0
}

// 9: a generator's loop, its read whole.
fun genValues(xs: List<Int>): ..Int {
    var i: Int = 0
    while (i < xs.size()) {
        yield xs[i] * 2
        i++
    }
}

suspend fun one(): Int {
    return 1
}

// 10: a suspending function's loop, a field stored through the element.
suspend fun taskStore(c: List<Cell>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].value = i + 1
        i++
    }
    val n: Int = one()
    return c[0].value + c[1].value + n
}

fun peek(p: *Cell): Int {
    return p.value * 10 + p.notes.size()
}

// 11: an argument a `*Cell` parameter takes the address of: the element's own, not a
// copy's.
fun argumentAddress(c: List<Cell>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += peek(c[i])
        i++
    }
    return total
}

// 12: an element written whole, a character literal: the write's target is the container's
// - on the span it was `set(&span, i, '-')`, which C++ could not resolve.
fun elementWrite(text: Str): Str {
    var i: Int = 0
    var marks: Int = 0
    while (i < text.size()) {
        if (text[i] == 'a') {
            marks++
        }
        text[i] = '-'
        i++
    }
    return text + marks.toString()
}

// 13: an element of a list written whole through a read of itself.
fun elementDouble(scores: List<Int>): Int {
    var i: Int = 0
    while (i < scores.size()) {
        scores[i] = scores[i] * 2
        i++
    }
    return scores[0] + scores[1] + scores[2]
}

fun main(): Int {
    println("1 " + fieldStore(cells()).toString())
    val values: List<Int> = listOf(3, 4)
    println("2 " + twoLists(values, cells()).toString())
    println("3 " + chainStore(cells()).toString())
    println("4 " + chainCall(cells()).toString())
    println("5 " + throughCallee(cells()).toString())
    println("6 " + fieldRead(cells()).toString())
    println("7 " + pointerRoot(*cells()).toString())
    val own: List<Cell> = cells()
    val n: Int = referenceRoot(own)
    println("8 " + (own[0].value * 10 + own[1].value + n).toString())
    var seen: Str = ""
    for (v in genValues(listOf(1, 2, 3))) {
        seen = seen + v.toString()
    }
    println("9 " + seen)
    println("10 " + taskStore(cells()).toString())
    println("11 " + argumentAddress(cells()).toString())
    println("12 " + elementWrite("banana"))
    println("13 " + elementDouble(listOf(1, 2, 3)).toString())
    return 0
}
