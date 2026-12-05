package fixtures

// A `yield` stores its value into the machine's `current` field. When the value is a view of
// something the lowering put in a temporary - a span over a list made in the loop - the
// address rule has to see that store, or `current` holds the address of a local of a step
// that has returned. Before the rule read the yield as a definition of one more field
// (`impl_specs/yield.md`), every shape below with a temporary lost its view: this program
// answered `0:128 1:128 2:128`. The `while` form was never touched, its list being a
// declared local, a field all along.
//
// Not here, and not a slot question: a `suspend fun` that returns a view of its own storage.
// The caller copies the result out and releases the task, so the view is dead on arrival
// whatever it was kept in (`impl_specs/async.md`).
//
// A view yielded from a *literal* was the one storage the rule could not name: the text a
// string literal is has storage of the step, made after the rewrite by the IL's frame
// (`_sm_base<n>`), and there was no slot to keep. `literal` answered `4`, then whatever was in
// the frame, for `wxyz`, and `literalLocal` - the view through a declared local, a field all
// along - the same. The rewrite binds the literal to a declared local ahead of its statement
// now, and a declared local is a field by the rule that already existed.

// A span over a list made in the loop.
fun views(n: Int): ..Span<Int> {
    for (i in 0 until n) {
        yield spanOf(listOf<Int>(i, i + 10))
    }
}

// A slice of it: still the temporary's storage.
fun sliced(n: Int): ..Span<Int> {
    for (i in 0 until n) {
        yield spanOf(listOf<Int>(i, i + 10, i + 20)).slice(1)
    }
}

fun pair(n: Int): List<Int> {
    val xs: List<Int> = listOf<Int>(n, n + 10)
    return xs
}

// The temporary is a call's result.
fun calls(n: Int): ..Span<Int> {
    for (i in 0 until n) {
        yield spanOf(pair(i))
    }
}

// A fresh temporary at every yield, two loops deep.
fun grid(n: Int): ..Span<Int> {
    for (i in 0 until n) {
        for (k in 0 until n) {
            yield spanOf(listOf<Int>(i * 10 + k, i * 10 + k + 100))
        }
    }
}

// The `while` form: the list is a declared local, a field all along.
fun localViews(n: Int): ..Span<Int> {
    var i: Int = 0
    while (i < n) {
        val xs: List<Int> = listOf<Int>(i, i + 10)
        yield spanOf(xs)
        i++
    }
}

// A view yielded from a literal: the literal's storage is the rewrite's to keep now.
fun literal(): ..StrView {
    yield spanOfStr("wxyz")
}

// The same through a declared local of the view.
fun literalLocal(): ..StrView {
    val v: StrView = spanOfStr("wxyz")
    yield v
}

// Inside a loop: the binding is made where the literal's statement is, so the field is
// written again at every iteration. (A binding hoisted to the top of the body is what an
// earlier probe tried, and the loop's shape did not compile: the step's two slots were
// declared inside a scope around the loop's setup.)
fun literalLoop(n: Int): ..StrView {
    for (i in 0 until n) {
        yield spanOfStr("wxyz")
    }
}

// Two loops deep, and behind a condition.
fun literalNested(xs: List<Int>): ..StrView {
    for (x in xs) {
        for (y in xs) {
            if (x < y) {
                yield spanOfStr("ab")
            }
        }
    }
}

// What the page told the programmer to do by hand: the text in a declared local first.
fun literalBound(): ..StrView {
    val t: Str = "wxyz"
    yield spanOfStr(t)
}

// Each view is read inside its iteration: it is valid until the machine steps again.
fun main(): Int {
    var text: Str = ""
    for (v in views(3)) {
        text = text + v[0].toString() + ":" + v[1].toString() + " "
    }
    println("views: " + text)
    text = ""
    for (v in sliced(3)) {
        text = text + v[0].toString() + ":" + v[1].toString() + " "
    }
    println("sliced: " + text)
    text = ""
    for (v in calls(3)) {
        text = text + v[0].toString() + ":" + v[1].toString() + " "
    }
    println("calls: " + text)
    text = ""
    for (v in grid(2)) {
        text = text + v[0].toString() + ":" + v[1].toString() + " "
    }
    println("grid: " + text)
    text = ""
    for (v in localViews(3)) {
        text = text + v[0].toString() + ":" + v[1].toString() + " "
    }
    println("localViews: " + text)
    text = ""
    for (v in literal()) {
        text = text + v.size().toString() + ":" + v.toString() + " "
    }
    println("literal: " + text)
    text = ""
    for (v in literalLocal()) {
        text = text + v.size().toString() + ":" + v.toString() + " "
    }
    println("literalLocal: " + text)
    text = ""
    for (v in literalLoop(3)) {
        text = text + v.size().toString() + ":" + v.toString() + " "
    }
    println("literalLoop: " + text)
    text = ""
    for (v in literalNested(listOf<Int>(1, 2, 3))) {
        text = text + v.size().toString() + ":" + v.toString() + " "
    }
    println("literalNested: " + text)
    text = ""
    for (v in literalBound()) {
        text = text + v.size().toString() + ":" + v.toString() + " "
    }
    println("literalBound: " + text)
    return 0
}
