package concat_pieces

// One concatenation of many pieces. The compiler's time in a chain was exponential in its
// pieces: the type oracle inferred each operand's type again at every `+` up the chain,
// and the emitter's reach walk asked it at every node - 246 ms at six pieces, 72 s at
// nine, and this case's first line did not finish in two minutes. Each operand is
// inferred once now. The expected output is by hand.

fun textOf(n: Int): Str {
    return "n" + n.toString()
}

fun main(): Unit {
    val name: Str = "count"
    val n: Int = 7

    // Twenty literals, left to right.
    println("a" + "b" + "c" + "d" + "e" + "f" + "g" + "h" + "i" + "j" + "k" + "l" + "m" + "n"
        + "o" + "p" + "q" + "r" + "s" + "t")

    // Names, call results and a sum's text between the literals: nothing to fold.
    println("x=" + name + "|" + n.toString() + "|" + textOf(n) + "|" + name + "|" + (n + 1).toString()
        + "|" + textOf(n + 2) + "|" + name + "|" + (n * 2).toString() + "|" + "end")

    // A balanced tree, four levels deep.
    println(((("a" + "b") + ("c" + "d")) + (("e" + "f") + ("g" + "h")))
        + ((("i" + "j") + ("k" + "l")) + (("m" + "n") + ("o" + "p"))))

    // In a variable's initializer, where the body's own type pass asks.
    val s: Str = "1" + "2" + "3" + "4" + "5" + "6" + "7" + "8" + "9" + "10" + "11" + "12"
    println(s)
}
