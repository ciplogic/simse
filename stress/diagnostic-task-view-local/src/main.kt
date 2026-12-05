package diagnostic_task_view_local

// The same rule on a list the task declares (`stress/diagnostic-task-view` has the one the
// lowering makes): the local is a field of the task, and the caller releases the task before
// it reads the result.

suspend fun sliceOf(n: Int): Span<Int> {
    val xs: List<Int> = listOf<Int>(n, n + 1)
    return spanOf(xs)
}

fun main(): Int {
    println(sliceOf(7)[0])
    return 0
}
