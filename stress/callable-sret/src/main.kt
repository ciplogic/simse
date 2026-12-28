package callablesret

// A callable value's name shadows a top-level function of the same name: the type rules
// and the out-parameter ABI both resolve the value first. `sizeOf`'s declaration answers
// `Str` while the callable parameter answers `Int` - the old type rules reported the
// declaration's type at `return sizeOf(3)`; `pick`'s declaration and callable both return
// `Str`, and the old ABI rewrite spelled the value's call as the declaration's
// (`pick(&_sm_expr1, 3)` on a `Func<Str(Int)>`, which C++ refuses).
fun pick(x: Int): Str {
    return "declaration"
}

fun sizeOf(x: Int): Str {
    return "declaration"
}

fun applyPick(pick: (Int) -> Str): Str {
    return pick(3)
}

fun applyCount(sizeOf: (Int) -> Int): Int {
    return sizeOf(3)
}

fun main(): Int {
    val chosen: (Int) -> Str = (x: Int) -> "value:"+x.toString()
    println(applyPick(chosen))
    println(chosen(4))
    println(applyCount((x: Int) -> x * 2).toString())
    return 0
}
