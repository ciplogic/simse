package spangetterwrite

// The receiver of the inner index is `s[0]`, a getter's value: the write needs an
// `operator set` on `Box`, and the checker reports it at the write.
data class Box(var a: Int)

operator fun Box.get(index: Int): Int {
    return this.a
}

fun main(): Int {
    val xs: List<Box> = listOf<Box>(Box(1))
    val s: Span<Box> = spanOf(xs)
    s[0][0] = 2
    return 0
}
