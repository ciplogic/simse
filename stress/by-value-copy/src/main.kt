package byvaluecopy

// A by-value parameter is the callee's own copy: what `mut` does to `s` must not reach the
// caller's `a`, and what `mutList` does to `xs` must not reach the caller's list. The borrow
// pass lends a callee the caller's variables only where it proved the callee read-only -
// `pair` in stress/strings is, so its two `Str` arguments ride as addresses - and a callee
// that writes its parameter keeps the true C++ by-value boundary (`Str s`, a copy).
//
// Pinned with the emission because the typed fold (impl_specs/linear-form-plan.md, step 5)
// inlines the temporaries at a call's arguments, where a reading of `f(&_sm_expr8)` as a
// by-value call looked like a silent copy for a moment: it was the read-only lending, and
// this is the program that tells the two apart.

fun mut(s: Str): Str {
    s.appendStr("!")
    return s
}

fun mutList(xs: List<Int>): List<Int> {
    xs.append(99)
    return xs
}

fun main(): Int {
    val a: Str = "a"
    val b: Str = mut(a)
    println(a)
    println(b)
    val xs: List<Int> = listOf(1, 2)
    val ys: List<Int> = mutList(xs)
    println(xs.size())
    println(ys.size())
    return 0
}
