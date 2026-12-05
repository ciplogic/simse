package diagnostic_task_view

// A `suspend fun` must not return a view of its own storage: the caller copies the result out
// of the task and then releases the task, so the view is dead on arrival whatever the task
// kept its storage in. This was a miscompile - `1 1` for `7 8` - and is the compiler's own
// report, at the `return` (impl_specs/async.md, "Known restrictions"). `stress/task-view` is
// the control: the two ways out build and answer what they say.

suspend fun view(n: Int): Span<Int> {
    return spanOf(listOf<Int>(n, n + 1))
}

fun main(): Int {
    println(view(7)[0].toString() + " " + view(7)[1].toString())
    return 0
}
