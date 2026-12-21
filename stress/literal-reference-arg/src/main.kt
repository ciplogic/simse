package literal_reference_arg

// A literal passed where a counted reference (`&T`) is wanted has no storage of its own,
// and the IL's `Box` reads a slot (`Box dst=Var, src=Var`): the extraction writes the
// literal into a slot of its own type first (`boxSource`) and boxes that - the storage the
// machine rewrites bind ahead of the statement by signature (`yldBindAddressedLiterals`,
// `impl_specs/yield.md`), here where the body's own frame asks for it. Before the fix the
// extraction emitted `Box held, <literal operand>` and the body failed as `internal: the
// body of 'main' is not expressible in the IL (a slot operand out of the frame - line 7)`
// for every literal kind, where a variable or a construction as the argument compiled.
//
// The same materialization answers the language's own box spelling (`val r: &Str = &"ab"`,
// `into`'s `ExprRef` arm), and the shapes that always worked - a literal to a `*T`
// parameter, a literal receiver, a literal to a bare type parameter - stay as they were.

fun sizeOf(s: &Str): Int {
    return s.size()
}

fun idInt(n: &Int): Int {
    return n
}

fun idBool(b: &Bool): Bool {
    return b
}

fun idChar(c: &Char): Char {
    return c
}

fun idFloat(f: &Float64): Float64 {
    return f
}

fun sizeOfPtr(s: *Str): Int {
    return s.size()
}

fun echo<T>(v: T): T {
    return v
}

// Every literal kind at a `&T` parameter, and a literal in a nested call's argument.
fun partLiteralReference(): Int {
    println(sizeOf("ab").toString())                     // 2 - the report's shape
    println(idInt(5).toString())                         // 5
    println(idBool(true).toString())                     // true
    println(idFloat(1.5).toString())                     // 1.500000 - std::to_string
    println(idChar('x').toString())                      // 120 - a Char stringifies as its byte
    println((sizeOf("abc") + sizeOf("de")).toString())   // 5
    return 0
}

// The box the language's own spelling builds: the literal is the `Box`'s source.
fun partExplicitBox(): Int {
    val r: &Str = &"ab"
    println(r.size().toString())                         // 2
    return 0
}

// The shapes that compiled before the fix, kept green: a variable's box, a literal to a
// `*T` parameter (the frame materialized it already), a literal receiver, a literal to a
// bare type parameter (a value rides the call as an operand).
fun partControls(): Int {
    val t: Str = "held"
    println(sizeOf(t).toString())                        // 4
    println(sizeOfPtr("ab").toString())                  // 2
    println("ab".size().toString())                      // 2
    println(echo("ab"))                                  // ab
    return 0
}

// The slot is written where the statement is, not hoisted past the loop.
fun partLoop(): Int {
    for (i in 1..2) {
        println(sizeOf("z").toString())                  // 1, 1
    }
    return 0
}

fun main(): Int {
    partLiteralReference()
    partExplicitBox()
    partControls()
    partLoop()
    return 0
}
