package enumtoint

// An enum's `toInt()` on anything but a plain local or parameter used to be emitted as a
// cast of its *address*: a file-level variable, a member, a member through a pointer and a
// list element all failed in C++. A declared member function takes `self` by pointer, so a
// receiver that is a place was lowered to its address - and the conversion inherited that
// receiver, though it has no `self`: it is a cast of the value.
//
// A pointer to the enum itself as the receiver (`p.toInt()`, `p: *Color`) was the shape left:
// the conversion reads the pointer, which does not cast to `Int` (C2440). It is the value the
// pointer points at now.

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

// The address of a file-level variable, as a function's result.
fun ptrOf(): *Color {
    return *current
}

// A file-level static's initializer is a body (impl_specs/statics.md, "The initializer is a
// body"): the same conversion, from the extraction's own record.
val fromGlobal: Int = current.toInt()
val fromMember: Int = Color.Green.toInt()
val pe: *Color = *current
val fromPointer: Int = pe.toInt()

fun main(): Int {
    println(current.toInt())
    val b: Box = Box(Color.Green)
    println(b.c.toInt())
    val p: *Box = *b
    println(p.c.toInt())
    val q: *Color = *b.c
    println(q.toInt())
    val sp: Span<Color> = spanOf(listOf<Color>(Color.Blue))
    println(sp.atPtr(0).toInt())
    println(ptrOf().toInt())
    println((*q).toInt())
    val o: Outer = Outer(Box(Color.Blue))
    println(o.inner.c.toInt())
    println(asInt(Color.Blue))
    println(pick().toInt())
    var xs: List<Color> = List<Color>()
    xs.append(Color.Green)
    println(xs[0].toInt())
    println(fromGlobal)
    println(fromMember)
    println(fromPointer)
    println(Color.fromInt(2).toInt())
    println((current == Color.Red).toString())
    println((b.c == Color.Green).toString())
    return 0
}
