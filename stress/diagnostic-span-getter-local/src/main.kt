package spangetterlocal

// A getter answers a value, so an element read through `Span.get` - and an inferred local
// from it - is not a place to write.
data class Box(var a: Int)

operator fun Box.get(index: Int): Int {
    return this.a
}

fun main(): Int {
    val xs: List<Box> = listOf<Box>(Box(1))
    val s: Span<Box> = spanOf(xs)
    val b = s[0]
    b[0] = 2
    return 0
}
