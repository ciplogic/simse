package diagnostic_task_view_by_value

// A view of a list the task made, handed to a callee by value: what a callee is given by
// value it may hand back (impl_specs/async.md, "Known restrictions"). The walk reads a view
// taken by value as it reads a returned one.

fun wrap(v: Span<Int>): Span<Int> {
    return v
}

suspend fun wrapped(): Span<Int> {
    val ys: List<Int> = listOf<Int>(5, 6)
    return wrap(spanOf(*ys))
}

fun main(): Int {
    println(wrapped()[0].toString())
    return 0
}
