package interpseparator

// The separator of a quoted interpolation is chosen against the template's *text*, escapes
// decoded (`litTextDenotes`, ParserInterp.kt): the string pool decodes the template before
// its separators are counted - the compiler's count when it fuses the chain, the runtime's
// when it leaves the call - so an escape that denotes a candidate byte is that byte there.
// The compiler before chose `@` for `"A \x40 tail ${n}"` - no `@` among the source's bytes -
// and the decoded template then held two separators for one item, which the count rule
// answers with the template itself, unfilled (`A @ tail @`). The hole was met on the unfused
// path, which is gone; the shapes stay, the choice being the parser's either way.

fun main(): Int {
    val n: Int = 7
    // `@` through a hex escape and through an octal one: not free, so the next byte is taken.
    println("A \x40 tail ${n}")
    println("B \100 tail ${n}")
    // `|` through an escape leaves `@` free.
    println("C \x7C tail ${n}")
    // Every candidate in plain bytes: the byte that cannot be in the text.
    println("D @|~^% ${n}")
    // All but `%` in plain bytes and `%` through an escape: the same choice, where the
    // compiler before saw `%` free.
    println("E @|~^\x25 ${n}")
    // `\$` is a literal dollar and denotes no candidate.
    println("H a\$b ${n}")
    // `~` and `^` through escapes: `@` is free.
    println("I \x7e\x5e ${n}")
    println("J x\ty ${n}")
    return 0
}
