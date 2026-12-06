package taskpack

// A packed call to a `suspend fun`: `totalOf(1, 2, 3)`, the callee taking a `List<Int>` by
// value. The factory takes the callee's parameters, and the pack is one fresh list - which
// the callee reads when *its* task runs, after the caller's step has returned, so it cannot
// be a local of the step. It reached C++ as three arguments for one parameter (`C2660`),
// then was the compiler's report. The task rewrite makes the list in a field of the
// caller's task now, before the factory call, and hands it on like any field's value
// (impl_specs/async.md).

suspend fun one(): Int {
    return 1
}

suspend fun totalOf(xs: List<Int>): Int {
    return xs[0] + xs[1] + xs[2]
}

// A suspending caller: the elements are the caller's own fields.
suspend fun nested(): Int {
    val n: Int = one()
    return totalOf(n, n + 1, 6)
}

// A callee that writes its list: the parameter is the callee's own copy.
suspend fun drainOf(xs: List<Int>): Int {
    val first: Int = xs[0]
    xs.removeAt(0)
    return first + xs.size()
}

suspend fun main(): Int {
    val t: Int = totalOf(1, 2, 3)
    println("packed: " + t.toString())
    val k: Int = 4
    println("local: " + totalOf(k, 2, 3).toString())
    println("nested: " + nested().toString())
    println("writing: " + drainOf(7, 8, 9).toString())
    val xs: List<Int> = listOf(5, 6, 7)
    println("listed: " + totalOf(xs).toString())
    return 0
}
