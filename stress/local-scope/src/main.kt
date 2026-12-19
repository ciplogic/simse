// A local is visible only from its declaration onward (specs/declarations.md, "Hoisting"):
// before that, a name means what the enclosing scope binds it to - a file-level val, a
// function, a parameter, an outer block's local - and a declaration's own initializer sees
// the same. The emitted C++ declares a function's locals at its top, so the compiler keeps
// the two apart by name; every line below is what the source says.
package ns1

val N: Str = "static"

fun twice(f: (Int) -> Int, v: Int): Int {
    return f(v)
}

fun inc(x: Int): Int {
    return x + 1
}

fun shadowParam(count: Int): Int {
    val count: Int = count + 1
    return count
}

fun main(): Unit {
    val suffix: (Str) -> Str = (s: Str) -> s + N
    println(N)
    val N: Int = 5
    println(N.toString())

    println(twice(inc, 4).toString())
    val inc: Int = 7
    println(inc.toString())

    println(shadowParam(10).toString())

    val total: Int = 30
    if (total > 10) {
        println(total.toString())
        val total: Int = 40
        println(total.toString())
    }
    println(total.toString())

    println(suffix("x-"))
}
