package diagnostic_task_view_literal

// The shape a `StrView`-answering task is most likely to be written in: `return
// spanOfStr("...")`. The text of a literal is a copy the task holds - a field, since a
// literal a call takes by address is bound to a declared local - so a view of it dies with
// the task. Return a `Str` instead; `stress/task-view` is the control for the ways out.

suspend fun lit(): StrView {
    return spanOfStr("wxyz")
}

fun main(): Int {
    println(lit().size().toString() + ":" + lit().toString())
    return 0
}
