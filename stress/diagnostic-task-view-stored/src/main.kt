package diagnostic_task_view_stored

// A view of a list the task made, stored into a list of views through a method, and handed
// back out of that list. The rule reads what a method with arguments stores into its
// receiver by those arguments (impl_specs/async.md, "Known restrictions"); `stress/task-view`
// holds the shapes that store the caller's views and build.

suspend fun firstOf(xs: *List<Int>): Span<Int> {
    val parts: List<Span<Int>> = listOf<Span<Int>>()
    val ys: List<Int> = listOf<Int>(5, 6)
    parts.append(spanOf(*ys))
    return parts[0]
}

fun main(): Int {
    val xs: List<Int> = listOf<Int>(7, 8)
    println(firstOf(*xs)[0].toString())
    return 0
}
