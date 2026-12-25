package fixtures

val bonus: Int = 100

// A field of the enclosing class named bare in a method. The language spells a method's
// fields through `this` (the spec, the tour and the compiler's own sources do), and nothing
// bound the bare name: it reached C++ as it stood, for cl.exe to refuse in its own words
// (`C2065 'x': undeclared identifier`). The compiler's report names the way out, at the
// name. A name something else answers for - a function, a file-level val - is not this:
// the use says that, as it does outside a method. In a lambda the receiver is out of reach
// altogether, and the report says that instead.

data class Point(var x: Int, var y: Int, var bonus: Int) {
    fun sum(): Int {
        return helper() + bonus + x + y
    }
    fun total(): Int {
        val f: () -> Int = () -> x + 1
        return f() + this.y
    }
}

fun helper(): Int { return 7 }

fun main(): Int {
    val p: Point = Point(1, 2, 3)
    println((p.sum() + p.total()).toString())
    return 0
}
