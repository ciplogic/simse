package diagnostic_task_pack

// A packed call to a `suspend fun` - `totalOf(1, 2, 3)`, the callee taking a `List<Int>` by
// value. The factory takes the callee's parameters, and a pack would be one fresh list built in
// the caller: storage the callee reads when its own task runs, after the caller's step has
// returned, so it cannot be a local of the step. Until the task rewrite can keep that list in a
// field, the call is the compiler's report, at the call. It reached C++ as three arguments for
// one parameter (`C2660`), a report no reader could use.

suspend fun totalOf(xs: List<Int>): Int {
    return xs[0] + xs[1] + xs[2]
}

fun main(): Int {
    val t: Int = totalOf(1, 2, 3)
    println(t.toString())
    return 0
}
