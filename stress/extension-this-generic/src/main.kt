package extension_this_generic

// A generic extension written in the `this:` form (the prelude's own form for every generic
// method on a builtin) with a *body*, over the container's natives - and its result chained.
// Before 2026-12-28 the call site of such a body fell to the C++ member spelling
// (`counts.get(word)`, C2039), and a member call on its result lost its type: the lowering
// read an extension's receiver from the dot form alone, where the checker read both.

fun peekFirst<K, V>(this: Dictionary<K, V>): Opt<V> {
    val ks: List<K> = this.keys()
    if (ks.size() == 0) {
        return simse_optNone<V>()
    }
    return this.get(ks[0])
}

fun total(this: List<Int>): Int {
    var sum: Int = 0
    for (x in this) {
        sum = sum + x
    }
    return sum
}

fun main(): Int {
    val counts: Dictionary<Str, Int> = dictionaryOf<Str, Int>()
    counts.insert("a", 3)
    counts.insert("b", 4)
    println(counts.peekFirst().value().toString())
    println(counts.peekFirst().hasValue().toString())
    val empty: Dictionary<Str, Int> = dictionaryOf<Str, Int>()
    println(empty.peekFirst().hasValue().toString())
    val xs: List<Int> = listOf(1, 2, 3)
    println(xs.total().toString())
    println(xs.total().toString().size().toString())
    return 0
}
