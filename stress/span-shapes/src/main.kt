package spanshapes

// One loop per shape the span binding reads (impl_specs/for-walk.md, "The span binding on
// the form: the classifier, traced"). A `while` whose condition or body reads `c[i]` with a
// plain-name `c` has its root proven stable or refused with a reason, and where it is bound
// the *reads* of the root - an element taken whole, into a sum, an argument's place aside -
// go through one span taken before the loop. An index that is a base (a member's or an
// index's receiver, the operand of a `*`) or a call's argument stays on the container
// ("An index that is a base stays on the container when a loop's span is bound", of that
// file), and a loop whose every read is one of those binds nothing. Shapes 1 to 31 are the
// classifier's shapes, on a list of two rows - `a` (kids 1, 2; tag 1) and `b` (kids 3; tag
// 2); 32 to 50 take an element whole, each on a root a span can be taken of and a decision
// the tree makes. Each function answers a number; `main` prints each with its shape's
// number, and the expectations are by hand.
//
// The emission golden pins what the tree made of each: a `_sm_span<n>` bound once before the
// loop, a `spanOf` at each access, or no span at all. The rewrite on the form
// (`--span-hoist`) is read against this golden, shape by shape. Where the two differ by rule
// - an element's address handed to a callee (shapes 6, 7, 21 and 25), which the form binds
// and the tree refuses; a base or an argument, which the form's rewrite reaches through the
// span and the tree leaves on the container - the difference is the record's.

data class Row(var name: Str, var kids: List<Int>, var tag: Int)

fun takesPtr(p: *Str): Int {
    return p.size()
}

fun takesIntPtr(p: *Int): Int {
    return 1
}

fun takesRow(p: *Row): Int {
    return p.tag
}

fun takesRowRef(p: Row): Int {
    return p.tag
}

// Not trusted and not signed: a call the stability proof refuses.
fun unknownCall(p: *Row): Int {
    return p.tag
}

fun twice(v: Int): Int {
    return v * 2
}

fun rows(): List<Row> {
    val c: List<Row> = List<Row>()
    c.append(Row("a", listOf(1, 2), 1))
    c.append(Row("b", listOf(3), 2))
    return c
}

// 1: a field read by value, then a call on it.
fun fieldRead(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += c[i].name.size()
        i++
    }
    return total
}

// 2: a field stored through the element.
fun fieldStore(c: List<Row>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].tag = i
        i++
    }
    return c[0].tag + c[1].tag
}

// 3: a member chain read.
fun chainRead(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += c[i].kids.size()
        total += c[i].kids[0]
        i++
    }
    return total
}

// 4: a store into a member chain.
fun chainStore(c: List<Row>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].kids[0] = i
        i++
    }
    return c[0].kids[0] + c[1].kids[0]
}

// 5: a method called on a member chain.
fun chainCall(c: List<Row>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].kids.append(i)
        i++
    }
    return c[0].kids.size() + c[1].kids.size()
}

// 6: the address of a member chain, handed to a callee - an index under a deref.
fun chainAddress(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += takesPtr(*c[i].name)
        i++
    }
    return total
}

// 7: the element's own address, handed to a callee.
fun elementAddress(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += takesRow(*c[i])
        i++
    }
    return total
}

// 8: an argument a `*Row` parameter takes the address of.
fun borrowed(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += takesRow(c[i])
        i++
    }
    return total
}

// 9: the place promotion of an element: `*(c[i])`.
fun promotedElement(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        val row: Row = c[i]
        total += row.tag
        i++
    }
    return total
}

// 10: the place promotion of a field: `*(c[i].name)`.
fun promotedField(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        val text: Str = c[i].name
        total += text.size()
        i++
    }
    return total
}

// 11: a copy the block writes: no promotion, the element taken whole.
fun writtenCopy(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        var row: Row = c[i]
        row.tag = i + 1
        total += row.tag
        i++
    }
    return total
}

// 12: a method on the element.
fun elementMethod(texts: List<Str>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < texts.size()) {
        total += texts[i].size()
        i++
    }
    return total
}

// 13: an explicit `&`: a boxed copy.
fun boxedCopy(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += takesRowRef(&c[i])
        i++
    }
    return total
}

// 14: the element's element: a loop in the loop.
fun elementElement(nested: List<List<Int>>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < nested.size()) {
        var k: Int = 0
        while (k < nested[i].size()) {
            total += nested[i][k]
            k++
        }
        i++
    }
    return total
}

// 15: a `for` over the element's field.
fun loopOverField(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        for (kid in c[i].kids) {
            total += kid
        }
        i++
    }
    return total
}

// 16: a closure over the root.
fun closureOverRoot(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        val read: () -> Int = () -> c[i].tag
        total += read()
        i++
    }
    return total
}

// 17: a shrinking call in a member chain.
fun chainShrink(c: List<Row>): Int {
    var i: Int = 0
    while (i < c.size()) {
        c[i].kids.removeAt(0)
        i++
    }
    return c[0].kids.size() + c[1].kids.size()
}

// 18: a pointer root, a growing call in the loop.
fun pointerGrowing(g: *List<Row>): Int {
    var total: Int = 0
    var text: Str = ""
    var i: Int = 0
    while (i < g.size()) {
        total += g[i].tag
        text.appendStr("x")
        i++
    }
    return total + text.size()
}

// 19: a pointer root, a call the proof refuses.
fun pointerUnknown(g: *List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < g.size()) {
        total += unknownCall(g[i])
        i++
    }
    return total
}

// 20: the root's name declared in the loop.
fun nameDeclared(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        val c: Int = i + 1
        total += c
        i++
    }
    return total
}

// 21: the address of a member chain's element, handed to a callee.
fun chainElementAddress(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += takesIntPtr(*c[i].kids[i])
        i++
    }
    return total
}

// 22: a reference root, bound.
fun referenceBound(c: &List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += c[i].tag
        i++
    }
    return total
}

// 23: a reference root, a call the proof refuses.
fun referenceUnknown(c: &List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += unknownCall(c[i])
        i++
    }
    return total
}

// 24: a pointer root, an immobile loop.
fun pointerImmobile(g: *List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < g.size()) {
        total += g[i].tag
        i++
    }
    return total
}

// 25: a pointer root, the address of a member chain, a growing call.
fun pointerChainAddress(g: *List<Row>): Int {
    var total: Int = 0
    var text: Str = ""
    var i: Int = 0
    while (i < g.size()) {
        total += takesPtr(*g[i].name)
        text.appendStr("x")
        i++
    }
    return total + text.size()
}

// 26: a closure whose parameter is spelled like the root.
fun closureParameter(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        val firstOf: (List<Row>) -> Int = (c: List<Row>) -> c[0].tag
        total += c[i].tag + firstOf(c)
        i++
    }
    return total
}

// 27: a closure over the root that does not index it.
fun closureNoIndex(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        val count: () -> Int = () -> c.size()
        total += c[i].tag + count()
        i++
    }
    return total
}

// 28: the condition indexes the root.
fun conditionIndexes(c: List<Row>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c[0].kids.size()) {
        total += i
        i++
    }
    return total
}

// 29: a generator's body: a loop with no yield in it, and one with - the machine's own.
fun genShapes(xs: List<Int>): ..Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i]
        i++
    }
    yield total
    while (i > 0) {
        i--
        yield xs[i]
    }
}

suspend fun one(): Int {
    return 1
}

// 30: a suspending function's body: the loop, then a suspension after it.
suspend fun taskShapes(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i]
        i++
    }
    val n: Int = one()
    return total + n
}

// 31: the suspension inside the loop.
suspend fun taskInside(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i] + one()
        i++
    }
    return total
}

// 32: an element taken whole, a plain root: the span bound once before the loop.
fun plainWhole(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i]
        i++
    }
    return total
}

// 33: an element passed to a call stays on the container; the one read beside it goes
// through the span.
fun argumentWhole(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += twice(xs[i])
        total += xs[i]
        i++
    }
    return total
}

// 34: an element taken whole, a pointer root: bound, the loop immobile.
fun pointerWhole(g: *List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < g.size()) {
        total += g[i]
        i++
    }
    return total
}

// 35: a pointer root with a growing call: the per-access span.
fun pointerFalling(g: *List<Int>, out: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < g.size()) {
        total += g[i]
        out.append(i)
        i++
    }
    return total * 10 + out.size()
}

// 36: an element taken whole, a reference root: the span of `*c`.
fun referenceWhole(c: &List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += c[i]
        i++
    }
    return total
}

// 37: a `Str` root: its characters through one span.
fun strWhole(text: Str): Int {
    var count: Int = 0
    var i: Int = 0
    while (i < text.size()) {
        if (text[i] == 'a') {
            count++
        }
        i++
    }
    return count
}

// 38: a pointer to a `Str`: bound.
fun strPointer(text: *Str): Int {
    var count: Int = 0
    var i: Int = 0
    while (i < text.size()) {
        if (text[i] == 'a') {
            count++
        }
        i++
    }
    return count
}

// 39: an element written whole: `set` on the span.
fun setWhole(text: Str): Str {
    var i: Int = 0
    while (i < text.size()) {
        text[i] = 'y'
        i++
    }
    return text
}

// 40: an element compounded: the read and the write on the span.
fun compoundWhole(scores: List<Int>): Int {
    var i: Int = 0
    while (i < scores.size()) {
        scores[i] += 10
        i++
    }
    return scores[0] + scores[1] + scores[2]
}

// 41: a suspending function's loop over whole elements, a suspension after it.
suspend fun taskWhole(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i]
        i++
    }
    val n: Int = one()
    return total + n
}

// 42: the same, the suspension inside the loop: the span lives across it.
suspend fun taskWholeInside(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i] + one()
        i++
    }
    return total
}

// 43: a generator: a loop with no yield in it, bound, and one with - not a candidate.
fun genWhole(xs: List<Int>): ..Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i]
        i++
    }
    yield total
    while (i > 0) {
        i--
        yield xs[i] * 2
    }
}

// 44: the element's element taken whole: the inner read's base is a temporary, not a root.
fun nestedWhole(nested: List<List<Int>>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < nested.size()) {
        total += nested[i].size()
        var k: Int = 0
        while (k < nested[i].size()) {
            total += nested[i][k]
            k++
        }
        i++
    }
    return total
}

// 45: a closure that indexes the root: refused.
fun closureWhole(c: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        val read: () -> Int = () -> c[i]
        total += read()
        i++
    }
    return total
}

// 46: two roots, both bound.
fun bothRoots(a: List<Int>, b: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < a.size()) {
        total += a[i] + b[i]
        i++
    }
    return total
}

// 47: one loop, a root read through a field and one read whole: the second binds.
fun mixedPlaceAndWhole(items: List<Row>, weights: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < items.size()) {
        total += items[i].tag + weights[i]
        i++
    }
    return total
}

// 48: a loop in a loop, both over the root: two spans, the inner one first.
fun loopInLoop(xs: List<Int>): Int {
    var total: Int = 0
    var j: Int = 0
    while (j < xs.size()) {
        var i: Int = 0
        while (i < xs.size()) {
            total += xs[i] * (j + 1)
            i++
        }
        j++
    }
    return total
}

// 49: the condition takes an element whole.
fun conditionWhole(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (xs[i] < 3) {
        total += xs[i]
        i++
    }
    return total
}

// 50: a read of the root after the loop: on the container.
fun afterLoop(xs: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < xs.size()) {
        total += xs[i]
        i++
    }
    return total + xs[0]
}

fun main(): Int {
    val texts: List<Str> = listOf("a", "bb")
    val nested: List<List<Int>> = listOf(listOf(1, 2), listOf(3))
    val xs: List<Int> = listOf(1, 2, 3)
    val weights: List<Int> = listOf(5, 5)
    val word: Str = "banana"
    println("1 " + fieldRead(rows()).toString())
    println("2 " + fieldStore(rows()).toString())
    println("3 " + chainRead(rows()).toString())
    println("4 " + chainStore(rows()).toString())
    println("5 " + chainCall(rows()).toString())
    println("6 " + chainAddress(rows()).toString())
    println("7 " + elementAddress(rows()).toString())
    println("8 " + borrowed(rows()).toString())
    println("9 " + promotedElement(rows()).toString())
    println("10 " + promotedField(rows()).toString())
    println("11 " + writtenCopy(rows()).toString())
    println("12 " + elementMethod(texts).toString())
    println("13 " + boxedCopy(rows()).toString())
    println("14 " + elementElement(nested).toString())
    println("15 " + loopOverField(rows()).toString())
    println("16 " + closureOverRoot(rows()).toString())
    println("17 " + chainShrink(rows()).toString())
    println("18 " + pointerGrowing(*rows()).toString())
    println("19 " + pointerUnknown(*rows()).toString())
    println("20 " + nameDeclared(rows()).toString())
    println("21 " + chainElementAddress(rows()).toString())
    println("22 " + referenceBound(rows()).toString())
    println("23 " + referenceUnknown(rows()).toString())
    println("24 " + pointerImmobile(*rows()).toString())
    println("25 " + pointerChainAddress(*rows()).toString())
    println("26 " + closureParameter(rows()).toString())
    println("27 " + closureNoIndex(rows()).toString())
    println("28 " + conditionIndexes(rows()).toString())
    var seen: Str = ""
    for (v in genShapes(xs)) {
        seen = seen + v.toString()
    }
    println("29 " + seen)
    println("30 " + taskShapes(xs).toString())
    println("31 " + taskInside(xs).toString())
    println("32 " + plainWhole(xs).toString())
    println("33 " + argumentWhole(xs).toString())
    println("34 " + pointerWhole(*xs).toString())
    println("35 " + pointerFalling(*xs, listOf(9)).toString())
    println("36 " + referenceWhole(xs).toString())
    println("37 " + strWhole("banana").toString())
    println("38 " + strPointer(*word).toString())
    println("39 " + setWhole("abc"))
    println("40 " + compoundWhole(listOf(1, 2, 3)).toString())
    println("41 " + taskWhole(xs).toString())
    println("42 " + taskWholeInside(xs).toString())
    var seen2: Str = ""
    for (v in genWhole(xs)) {
        seen2 = seen2 + v.toString()
    }
    println("43 " + seen2)
    println("44 " + nestedWhole(nested).toString())
    println("45 " + closureWhole(xs).toString())
    println("46 " + bothRoots(xs, listOf(10, 20, 30)).toString())
    println("47 " + mixedPlaceAndWhole(rows(), weights).toString())
    println("48 " + loopInLoop(xs).toString())
    println("49 " + conditionWhole(xs).toString())
    println("50 " + afterLoop(xs).toString())
    return 0
}
