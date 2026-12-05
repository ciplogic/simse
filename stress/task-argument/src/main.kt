package fixtures

// A container handed to a `suspend fun` by value (impl_specs/async.md, "A container argument").
//
// The factory the compiler declares for a suspending function takes the function's parameters as
// the borrow rewrite left them: a container the body only reads is a pointer. The factory's call
// is built by the task rewrite, and until that rewrite converted the arguments itself they
// reached C++ as written - a `Str` where the factory wanted a `Str*` - and nothing built
// (`C2664`). A pointer parameter gets the address of a field of the caller's task now: the
// callee reads through it when its own task runs, after the caller's step has returned, so it
// has to be storage that lives as long as the caller. The child holds the caller while it runs.
//
//   * read-only callees: borrowed, and read when the task runs - from a declared local, a call's
//     result, a field of a suspending caller's own task, a static, and after an await of the
//     callee's own;
//   * callees that write their parameter: by value, the callee's own copy. What the caller's
//     variable holds afterwards is what the language says a by-value parameter is - a copy.
//   * a literal to a callee that writes its parameter: a copy too. The callee's parameter used
//     to be folded away as a constant when its one call site passed a literal, which made the
//     callee's own assignment to it a `val` error.

suspend fun one(): Int {
    return 1
}

suspend fun sizeOf(text: Str): Int {
    return text.size()
}

suspend fun totalOf(xs: List<Int>): Int {
    return xs[0] + xs[1] + xs[2]
}

suspend fun sizeAfterAwait(text: Str): Int {
    val n: Int = one()
    return text.size() + n
}

suspend fun overwrite(text: Str): Int {
    text = text + "de"
    return text.size()
}

// One call site, and it passes a literal: the shape the constant-parameter fold used to take.
suspend fun overwriteLiteral(text: Str): Int {
    text = text + "de"
    return text.size()
}

// The same in a function that is not a `suspend fun`.
fun appendX(text: Str): Str {
    text = text + "x"
    return text
}

suspend fun drain(ys: List<Int>): Int {
    var total: Int = 0
    while (ys.size() > 0) {
        total += ys[0]
        ys.removeAt(0)
    }
    return total
}

fun makeStr(): Str {
    return "wxyz"
}

fun makeList(): List<Int> {
    return listOf<Int>(4, 5, 6)
}

var staticText: Str = "static"

// A suspending caller's local is a field of its own task.
suspend fun outer(): Int {
    val s: Str = "abcdef"
    val ys: List<Int> = listOf<Int>(7, 8, 9)
    val n: Int = sizeOf(s)
    val t: Int = totalOf(ys)
    println("outer: " + n.toString() + " " + t.toString() + " " + s + " " + ys.size().toString())
    return n + t
}

fun main(): Int {
    val s: Str = "abc"
    val ys: List<Int> = listOf<Int>(1, 2, 3)
    val a: Int = sizeOf(s)
    val b: Int = totalOf(ys)
    val c: Int = sizeOf(makeStr())
    val d: Int = totalOf(makeList())
    val e: Int = sizeAfterAwait(s)
    val f: Int = sizeOf(staticText)
    println("read: " + a.toString() + " " + b.toString() + " " + c.toString() + " " + d.toString() + " " + e.toString() + " " + f.toString())
    println("after: " + s + " " + ys.size().toString())
    val w: Int = overwrite(s)
    println("written: " + s + " " + w.toString())
    val x: Int = drain(ys)
    println("drained: " + x.toString() + " " + ys.size().toString())
    println("literal: " + overwriteLiteral("abc").toString())
    println("plain: " + appendX("ab"))
    val o: Int = outer()
    println("outer: " + o.toString())
    return 0
}
