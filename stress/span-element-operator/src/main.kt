package spanelement

// A `Span<Box>` uses the span's own `get`/`set`; the element's `operator get` is not the
// span index's, and the span's direct pointer write must not call it.
data class Box(var a: Int)

operator fun Box.get(index: Int): Int {
    return this.a
}

fun main(): Int {
    val xs: List<Box> = listOf<Box>(Box(1), Box(2))
    val s: Span<Box> = spanOf(xs)
    s[0] = Box(5)
    println(s[0].a.toString())
    s[1] = Box(6)
    println(xs[1].a.toString())
    return 0
}
