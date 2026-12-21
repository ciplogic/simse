package diagnostic_enum_tostring

enum class Color { Red, Green = 5 }

fun main(): Int {
    val c: Color = Color.Green
    println(c.toString())
    return 0
}
