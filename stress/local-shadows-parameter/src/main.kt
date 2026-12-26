package localshadowsparameter

// A local of a handle parameter's name is the assignment's target, as the scope says: the
// parameter is written through (`*out = x`) only while the name is the parameter's own.
// The statement lowering renamed every such local before the extractor read the body, so
// a check keyed on the name alone was right; a body lowered from the syntax keeps the
// program's names and resolves them through the scopes, and the check asks the slot
// (`assign`: an `Argument` slot, and the parameter's name). `out += "!"` is the compound
// form of the same question. `buffer` is never written: it prints `keep`.
fun make(): Str {
    return "made"
}

fun f(out: *Str): Str {
    var out: Str = "local"
    out = make()
    out += "!"
    return out
}

fun main(): Unit {
    var buffer: Str = "keep"
    println(f(*buffer))
    println(buffer)
}
