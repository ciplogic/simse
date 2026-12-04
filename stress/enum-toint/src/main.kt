package enumtoint

// An enum's `toInt()` on anything but a plain local or parameter used to be emitted as a
// cast of its *address*: a file-level variable, a member, a member through a pointer and a
// list element all failed in C++. A declared member function takes `self` by pointer, so a
// receiver that is a place was lowered to its address - and the conversion inherited that
// receiver, though it has no `self`: it is a cast of the value.

enum class Color {
    Red,
    Green,
    Blue
}

var current: Color = Color.Red

data class Box(var c: Color)

data class Outer(var inner: Box)

fun asInt(c: Color): Int {
    return c.toInt()
}

fun pick(): Color {
    return Color.Blue
}

// A file-level static's initializer is spelled from syntax, with no IL: the same conversion.
val fromGlobal: Int = current.toInt()
val fromMember: Int = Color.Green.toInt()

fun main(): Int {
    println(current.toInt())
    val b: Box = Box(Color.Green)
    println(b.c.toInt())
    val p: *Box = *b
    println(p.c.toInt())
    val o: Outer = Outer(Box(Color.Blue))
    println(o.inner.c.toInt())
    println(asInt(Color.Blue))
    println(pick().toInt())
    var xs: List<Color> = List<Color>()
    xs.append(Color.Green)
    println(xs[0].toInt())
    println(fromGlobal)
    println(fromMember)
    println(Color.fromInt(2).toInt())
    println((current == Color.Red).toString())
    println((b.c == Color.Green).toString())
    return 0
}
