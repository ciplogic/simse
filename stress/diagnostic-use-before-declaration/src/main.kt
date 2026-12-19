package app

// A local is visible only from its declaration onward (specs/declarations.md, "Hoisting").
// Before it, the name is not the local's: an initializer, a plain read, a read inside an `if`
// and an assignment all stand before the `val` they name here, and each is the same report.
// The compiler before bound them to the local the emitted C++ declares at the top of the
// function, and cl.exe refused the program ("'b': undeclared identifier").

fun main(): Unit {
    val a: Int = b + 1
    val b: Int = 2
    println(a)
    println(c)
    val c: Int = 3
    if (true) {
        println(d)
    }
    val d: Int = 4
    var total: Int = 0
    total = total + later
    val later: Int = 4
    println(total)
}
