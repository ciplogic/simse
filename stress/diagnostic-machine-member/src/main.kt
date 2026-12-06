package diagnosticmachinemember

// A member call on a machine that resolves to nothing. `flags` hands out a `..Bool` machine,
// and `toList` is declared on `Yieldable<*T>` alone (modules/linq/linq.kt): on this receiver
// it resolves to nothing. The emitter used to spell such a call as the machine's generated
// surface whatever its name - `ys = advance(&_sm_expr2);` - and C++ refused the result
// (`C2679`). It is the compiler's report now, at the call (impl_specs/yield.md).

fun flags(xs: List<Int>): ..Bool {
    for (x in xs) {
        yield x > 2
    }
}

fun main(): Int {
    val xs: List<Int> = listOf(1, 2, 3)
    val picked: List<Bool> = flags(xs).toList()
    println(picked.size())
    return 0
}
