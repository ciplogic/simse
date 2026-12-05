package fixtures

// The two ways out of `stress/diagnostic-task-view`, and the shapes around them that were
// never the task's storage: each builds, and answers what its source says.
//
//   * the owner returned - a `List<Int>` is the task's to give;
//   * a view of the caller's storage through a pointer parameter - directly, held across a
//     suspension, and through a copy of the pointer;
//   * a view handed in and handed back, and a view of a static;
//   * a view of the caller's list that the task keeps in something of its own first - a list
//     of views, a data class - or builds in the `return` itself. What holds a view is not what
//     it looks into.

suspend fun owner(n: Int): List<Int> {
    return listOf<Int>(n, n + 1)
}

suspend fun one(): Int {
    return 1
}

suspend fun direct(xs: *List<Int>): Span<Int> {
    return spanOf(xs)
}

// The view is a field of the task, and the suspension happens while it is held: what it
// views is still the caller's list.
suspend fun held(xs: *List<Int>): Span<Int> {
    val view: Span<Int> = spanOf(xs)
    val n: Int = one()
    return view.slice(n)
}

suspend fun throughPointer(xs: *List<Int>): Span<Int> {
    val p: *List<Int> = xs
    return spanOf(p)
}

suspend fun handedBack(view: Span<Int>): Span<Int> {
    return view.slice(1)
}

var counters: List<Int> = listOf<Int>(4, 5, 6)

suspend fun ofStatic(): Span<Int> {
    return spanOf(counters)
}

// A list of views of the caller's list, made in the task. What a view reaches is not the
// storage of the list that holds it, so one of them can be handed back: the rule reads a part
// of a place by the type the type pass gives it.
suspend fun ofParts(xs: *List<Int>): Span<Int> {
    val parts: List<Span<Int>> = listOf<Span<Int>>(spanOf(xs).slice(0, 1), spanOf(xs).slice(1))
    return parts[1]
}

// Built in the `return` itself: the lowering keeps the view in a slot, and the slot is asked
// where it was made from.
suspend fun tail(xs: *List<Int>): Span<Int> {
    return spanOf(xs).slice(1)
}

data class Box(val view: Span<Int>, val at: Int)

// A data class the task makes from the caller's view: a construction takes its arguments by
// value, so what it holds is still the caller's.
suspend fun ofBox(xs: *List<Int>): Span<Int> {
    val box: Box = Box(spanOf(xs), 0)
    return box.view
}

fun main(): Int {
    val xs: List<Int> = listOf<Int>(7, 8, 9)
    val first: List<Int> = owner(7)
    println(first[0].toString() + " " + first[1].toString())
    println(direct(*xs)[2])
    println(held(*xs)[0])
    println(throughPointer(*xs)[1])
    println(handedBack(spanOf(*xs))[0])
    println(ofStatic()[1])
    val tailView: Span<Int> = tail(*xs)
    println(tailView[0].toString() + " " + tailView[1].toString())
    val partsView: Span<Int> = ofParts(*xs)
    println(partsView[0].toString() + " " + partsView[1].toString())
    val boxView: Span<Int> = ofBox(*xs)
    println(boxView[0].toString() + " " + boxView[1].toString())
    return 0
}
