package diagnosticinterpitem

// An item with no text of its own is the compiler's report, at the item - the one
// `xs.toString()` written by hand gets - where cl.exe used to refuse the generated file.
// The lone argument is an item here, not the list the call reads: a list is that list only
// while it is a list of `Str`s (`fmtStr("x|y", xs)` with this `xs` is refused the same way).

fun main(): Int {
    val xs: List<Int> = listOf(1, 2)
    println("xs=$xs")
    return 0
}
