package spanreference

// A span conversion over a *counted reference* to a container (`c: &List<T>`, `s: &Str`).
// The conversions take a raw pointer (`spanOf(items: *List<T>)`), and a `&T` argument is
// not read through for a `*T` parameter (specs/memory-model.md, "Automatic dereference"):
// the spelling is `spanOf(*c)`, the box's raw pointer. The `for` promotion and the span
// hoist wrote `spanOf(c)` until now, and the inference could not name `T` - `cannot infer
// type parameter 'T' of 'spanOf'` - so no `for` over a reference to a container compiled,
// and no loop indexing one. The emission golden pins the shapes: `totalOf`'s `for`
// iterates `spanOf((*items))`; `sumRows`'s and `countBytes`'s loops bind, `_sm_span<n>`
// derived once before the loop, from `(*c)` and from `(*s)`; and `noisy`'s growing call
// keeps the per-access spelling.

fun totalOf(items: &List<Int>): Int {
    var total: Int = 0
    for (x in items) {
        total += x
    }
    return total
}

// A reference root bound: the loop is immobile.
fun sumRows(c: &List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += c[i]
        i++
    }
    return total
}

// A reference to a string, bound the same way.
fun countBytes(s: &Str): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < s.size()) {
        total += Int(s[i]) & 1
        i++
    }
    return total
}

// A growing call in the loop: a pointer or a reference root keeps the per-access rewrite.
fun noisy(c: &List<Int>, out: List<Int>): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < c.size()) {
        total += c[i]
        out.append(total)
        i++
    }
    return total
}

fun main(): Int {
    val xs: List<Int> = List<Int>()
    xs.append(3)
    xs.append(4)
    println(totalOf(xs))
    println(sumRows(xs))
    val text: Str = "ab"
    println(countBytes(text))
    val out: List<Int> = List<Int>()
    println(noisy(xs, out))
    // A by-value parameter is the callee's own: the caller's list stays empty.
    println(out.size())
    return 0
}
