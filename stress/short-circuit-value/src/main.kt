package shortcircuitvalue

// A `&&`/`||` in a *value* position - an assignment, a declaration, a `return` - whose
// operands are all plain names or literals. The expression lowering binds the chain to one
// slot and a guard jump, and rebuilds the statement around them. With plain operands it used
// to hand the statement back as it stood, dropping the temporaries, while still answering
// "changed": the lowering never settled, and the compiler hung on `c = a || b`. (One operand
// that is not plain rebuilt the statement for another reason, which is why the compiler
// could always build itself.) The previous compiler hangs on this file.

fun either(x: Bool, y: Bool): Bool {
    return x || y
}

fun both(x: Bool, y: Bool): Bool {
    return x && y
}

fun show(v: Bool): Unit {
    println(v.toString())
}

typealias BoolFn = (Bool, Bool) -> Bool

fun eitherOf<T>(tag: T, x: Bool, y: Bool): Bool {
    return x || y
}

// What the shape promises: an operand the operator skips is never evaluated.
var hits: Int = 0

fun seen(v: Bool): Bool {
    hits = hits + 1
    return v
}

fun main(): Int {
    var a: Bool = true
    var b: Bool = false
    var c: Bool = false
    c = a || b
    println(c.toString())
    c = b || a
    println(c.toString())
    c = a && b
    println(c.toString())
    c = b && a
    println(c.toString())
    val d: Bool = a || b
    val e: Bool = b && a
    println(d.toString())
    println(e.toString())
    a = false
    c = a || b
    println(c.toString())
    c = a || true
    println(c.toString())
    c = a && false
    println(c.toString())
    c = a || b || true
    println(c.toString())
    var f: Bool = b || a
    println(f.toString())
    val g: Bool = either(a, b)
    println(g.toString())
    val h: Bool = both(true, true)
    println(h.toString())
    val i: Bool = either(false, true)
    println(i.toString())
    // The neighbours, which always compiled: a condition, and a call argument.
    if (b || true) {
        println("then")
    }
    show(a && b)
    show(b || true)
    // A skipped operand is never evaluated: the count after each value says so.
    a = true
    hits = 0
    c = a || seen(b)
    println(c.toString() + " " + hits.toString())
    hits = 0
    c = b || seen(a)
    println(c.toString() + " " + hits.toString())
    hits = 0
    c = b && seen(a)
    println(c.toString() + " " + hits.toString())
    hits = 0
    c = a && seen(b)
    println(c.toString() + " " + hits.toString())
    hits = 0
    c = b || b || seen(a)
    println(c.toString() + " " + hits.toString())
    hits = 0
    c = a || seen(b) || seen(b)
    println(c.toString() + " " + hits.toString())
    // Two operators in one value: a chain nested in an operand is skipped with it.
    val x: Bool = true
    c = (a && b) || x
    println(c.toString())
    c = a && (b || x)
    println(c.toString())
    c = !a || b
    println(c.toString())
    hits = 0
    c = a || seen(b && seen(x))
    println(c.toString() + " " + hits.toString())
    hits = 0
    c = b && seen(a || seen(x))
    println(c.toString() + " " + hits.toString())
    // The same chain in other bodies: a lambda's, and a generic function's.
    val pick: BoolFn = (p: Bool, q: Bool) -> p || q
    println(pick(b, a).toString())
    println(pick(b, b).toString())
    println(eitherOf<Str>("s", b, a).toString())
    println(eitherOf<Int>(7, b, b).toString())
    return 0
}
