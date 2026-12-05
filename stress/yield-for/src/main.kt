package fixtures

// A suspension inside a `for`: a `yield` in the loop's body, or a call that suspends.
//
// The yield and task rewrites make every declared local a field of the machine, and left the
// lowering's own temporaries (`_sm_expr<n>`) as locals of the step - which holds while a
// temporary is one statement's. Two things in a `for` are not, and each lost its value at the
// suspension, so the loop stepped a dead frame:
//
//   * the iterator is a field, and it holds the *address* of the iterable (`spanOf(xs)`,
//     `until(a, b)`), reading it on every resume after the step that made it has returned;
//   * under `--for-walk` the loop is an index loop, and its element sits in a temporary that
//     is simply *live* across the suspension.
//
// So a `for` over a container or a range with a suspension inside answered the first element
// for every one of them, garbage, or a crash: `for (x in xs) { yield x }` over [true, false]
// said `true, true`, and `suspend fun total(n)` below said 29890 for 6 (512 with the walk on).
// The iterable is a field now, and so is what it was made from (a span views the list that
// owns the storage), and so is anything else the resume reads.
//
// The `while` form was never touched (`stress/machines`, `stress/suspend`): it keeps its index
// in a declared local, which was a field all along.

// Over a list the caller owns: the span views its storage.
fun overList(xs: List<Bool>): ..Bool {
    for (x in xs) {
        yield x
    }
}

// Over a list made in the loop's own header: it lives in a temporary, and the span views it.
fun overTemp(): ..Int {
    for (x in listOf<Int>(10, 20, 30)) {
        yield x
    }
}

// Over a range: the `Range` the loop is built from is a temporary too.
fun overRange(n: Int): ..Int {
    for (i in 0 until n) {
        yield i
    }
}

// The indexed form: a second loop variable, the counter.
fun indexed(xs: List<Str>): ..Str {
    for ((x, n) in xs) {
        yield n.toString() + ":" + x
    }
}

// Two loops in one body, and a suspension in only some of the iterations.
fun twoLoops(xs: List<Int>): ..Int {
    for (x in xs) {
        yield x
    }
    for (y in xs) {
        yield y * 10
    }
}

fun whenBig(xs: List<Int>): ..Int {
    for (x in xs) {
        if (x > 1) {
            yield x
        }
    }
}

// A loop inside the loop: two iterators, two spans, each resumed on its own.
fun nested(xs: List<Int>): ..Int {
    for (x in xs) {
        for (y in xs) {
            yield x * 10 + y
        }
    }
}

// A `for` over a machine, inside a generator: the copy of the source is what is stepped.
fun inner(xs: List<Int>): ..Int {
    var i: Int = 0
    while (i < xs.size()) {
        yield xs[i]
        i++
    }
}

fun overMachine(xs: List<Int>): ..Int {
    for (v in inner(xs)) {
        yield v + 100
    }
}

// The loop completes before the suspension: nothing of it has to cross one.
fun sumThen(xs: List<Int>): ..Int {
    var total: Int = 0
    for (x in xs) {
        total = total + x
    }
    yield total
}

// A value short-circuit as the yielded value, inside the loop (`stress/short-circuit-value`).
fun flags(xs: List<Bool>): ..Bool {
    for (x in xs) {
        yield x || false
        yield x && true
    }
}

suspend fun one(): Int {
    return 1
}

// The task lowering shares the rule: the range, and then a list.
suspend fun total(n: Int): Int {
    var sum: Int = 0
    for (i in 0 until n) {
        val add: Int = one()
        sum = sum + i * add
    }
    return sum
}

suspend fun totalOf(xs: *List<Int>): Int {
    var sum: Int = 0
    for (x in xs) {
        val add: Int = one()
        sum = sum + x * add
    }
    return sum
}

// A view of a *literal*, held in a field of the task across a suspension
// (`impl_specs/yield.md`, "The slots that become fields"): the literal's text had storage of
// the step, made after the rewrite by the IL's frame, and the field read it after the resume.
// The rewrite binds the literal to a declared local ahead of its statement now, and a declared
// local is a field.
suspend fun heldView(): Str {
    val view: StrView = spanOfStr("wxyz")
    val n: Int = one()
    return view.size().toString() + ":" + view.substr(0, n) + view.substr(n, view.size() - n)
}

fun main(): Int {
    val bools: List<Bool> = listOf<Bool>(true, false)
    val ones: List<Int> = listOf<Int>(1, 2)
    val three: List<Int> = listOf<Int>(1, 2, 3)
    val words: List<Str> = listOf<Str>("a", "b")
    var text: Str = ""
    for (v in overList(bools)) {
        text = text + v.toString() + " "
    }
    println("overList: " + text)
    text = ""
    for (v in overTemp()) {
        text = text + v.toString() + " "
    }
    println("overTemp: " + text)
    text = ""
    for (v in overRange(3)) {
        text = text + v.toString() + " "
    }
    println("overRange: " + text)
    text = ""
    for (v in indexed(words)) {
        text = text + v + " "
    }
    println("indexed: " + text)
    text = ""
    for (v in twoLoops(ones)) {
        text = text + v.toString() + " "
    }
    println("twoLoops: " + text)
    text = ""
    for (v in whenBig(three)) {
        text = text + v.toString() + " "
    }
    println("whenBig: " + text)
    text = ""
    for (v in nested(ones)) {
        text = text + v.toString() + " "
    }
    println("nested: " + text)
    text = ""
    for (v in overMachine(three)) {
        text = text + v.toString() + " "
    }
    println("overMachine: " + text)
    text = ""
    for (v in sumThen(three)) {
        text = text + v.toString() + " "
    }
    println("sumThen: " + text)
    text = ""
    for (v in flags(bools)) {
        text = text + v.toString() + " "
    }
    println("flags: " + text)
    println("total: " + total(4).toString())
    // By pointer: a container cannot cross a call to a `suspend fun` by value yet.
    println("totalOf: " + totalOf(*three).toString())
    println("heldView: " + heldView())
    return 0
}
