package callablenative

// A prelude native function name standing as a value: its resolution is carried on the
// body (`IlBody.nameSymbols`), not searched in the emitter's table.
fun apply(f: (Int64) -> Int, x: Int64): Int {
    return f(x)
}

fun main() {
    println(apply(bitWidth64, 255))
    println(apply(bitWidth64, 1))
}
