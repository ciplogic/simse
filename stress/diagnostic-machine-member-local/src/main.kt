package diagnosticmachinememberlocal

// The same shape from a generator the program declares, its machine in a declared local:
// `early` yields by value (`..Int`), and the linq methods take one that yields through a
// pointer (`..*T`). It was left for C++ to refuse (`T=Bool` in what it deduced, `C2672`).

fun early(xs: List<Int>): ..Int {
    for (x in xs) {
        yield x * 10
    }
}

fun main(): Int {
    val m = early(listOf(4, 5))
    println("local: " + m.toList().size().toString())
    return 0
}
