package diagnostictaskvalue

// A `suspend fun` has no value. `leaf` lowers to a task, and no function of its name is left
// to call, so handing it to `applyIndirect` reached an indirect call the name-level coloring
// cannot see - and C++ refused a name that is not there (`C2065: 'ns1_leaf': undeclared
// identifier`). The compiler's report is at the use (impl_specs/async.md).

suspend fun leaf(): Int {
    return 7
}

fun applyIndirect(f: () -> Int, n: Int): Int {
    return f() + n
}

fun main(): Int {
    println("indirect: " + applyIndirect(leaf, 7).toString())
    return 0
}
