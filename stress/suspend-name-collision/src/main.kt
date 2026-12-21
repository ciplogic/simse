package fixtures

// A `suspend fun` named like a prelude extension (`impl_specs/linear-form-next-session.md`,
// "Found on the way, not fixed", item 2). The coloring colored by the *name* a call spells,
// so `Span<T>.at` - a prelude extension sharing the name - was colored as one node with the
// programs `suspend fun at`, and `emitTask` refused it (`src/rtl:23:5: suspend: an extension
// function is not supported yet`), failing the whole transpile from a program the prelude
// never enters. The coloring now colors a member call apart from a plain call (`x.f()` and
// `f(x)` bind across it never) and skips the calls a body makes through its own names, so
// only a declaration that suspends - or one whose own body reaches one - lowers as a task.
// Every name here has a prelude extension of its own (`Span.at`, `Str.size`, `Span.get`,
// `List.toList`, the list `contains`), and none of them is colored by this program any more:
// the four suspending functions answer 1, 3, 5 and 7, and `f` sums them.

suspend fun at(n: Int): Int {
    return n
}

suspend fun size(n: Int): Int {
    return n + 1
}

suspend fun get(n: Int): Int {
    return n + 2
}

suspend fun toList(n: Int): Int {
    return n + 3
}

suspend fun f(): Int {
    val a: Int = at(1)
    val b: Int = size(2)
    val c: Int = get(3)
    val d: Int = toList(4)
    return a + b + c + d
}

fun main(): Unit {
    println(f().toString())
}
