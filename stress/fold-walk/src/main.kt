package foldwalk

// The fold walk writes back every statement's folds. It used to keep one "changed" flag for a
// whole statement list - once set it stayed set, so nothing visited later was rebuilt, and one
// run folded one statement's expressions. A run is a round of the optimizer's, and `mergeLocals`
// is a later pass in the same round: it could merge a temp into another *before the constant the
// temp held was folded*, and a name written twice is out of `foldConst`'s reach for good. On the
// compiler before the fix `find` emits `_sm_expr5 = -1; return _sm_expr5;` where the source says
// `return 0 - 1`, and `mask` emits `_sm_expr3 = 24; _sm_expr6 = _sm_expr3 | 32;` for `8 | 16 | 32`.
// The golden pins what a run folds now; what the programs print is the same either way.

// The shape of `Str.findFrom`: a constant returned from a block of its own, beside another
// single-use temp of the same type in another block (the two are what `mergeLocals` merges).
fun find(sub: Int, n: Int): Int {
    val len: Int = 10
    val needle: Int = sub
    if (needle == 0) {
        if (n > len) {
            return 0 - 1
        }
        return n
    }
    if (needle > len || n > len - needle) {
        return 0 - 1
    }
    var i: Int = n
    while (i >= 0 && i + needle <= len) {
        if (needle == 1) {
            return i
        }
        i = i + 1
    }
    return 0 - 1
}

// A constant the lowering spells over two statements (`a | b` then `| c`), in each of several
// blocks: the shape of the optimizer's own pass tables.
fun mask(which: Int): Int {
    if (which == 0) {
        return 1 | 2 | 4
    }
    if (which == 1) {
        return 8 | 16 | 32
    }
    if (which == 2) {
        return 2 | 4
    }
    if (which == 3) {
        return 1 | 4 | 16
    }
    return 2 | 4 | 8 | 16
}

fun main(): Int {
    println("find: " + find(0, 3).toString() + " " + find(0, 30).toString() + " " + find(20, 3).toString() + " " + find(1, 3).toString() + " " + find(2, 3).toString())
    println("mask: " + mask(0).toString() + " " + mask(1).toString() + " " + mask(2).toString() + " " + mask(3).toString() + " " + mask(9).toString())
    return 0
}
