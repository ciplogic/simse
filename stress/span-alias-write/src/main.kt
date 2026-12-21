package fixtures

// A span named through its alias (`StrView` is `Span<Char>`, src/rtl/StrView.kt). The emitter's
// span rule asked the type node for `Span` and did not look through the alias, so a read through
// a view was the operator's call and a write through one went out as `set` against the alias -
// which cl.exe refused (C2664): a right program that did not build. Both of the rule's sites
// resolve the alias first now (CgCall.kt, the read; IlEmit.kt, the write), and a view spells
// its element through the pointer, as a `Span<T>` does. The view borrows the text, so the
// write reaches it. A `Char` prints its code (`ai/language.md`), so the first line is
// `a`, `X`, `d` as 97, 88, 100.

fun main(): Unit {
    val text: Str = "abcd"
    val view: StrView = spanOfStr(*text)
    view[1] = 'X'
    val first: Char = view[0]
    val second: Char = view[1]
    val last: Char = view[3]
    println(first.toString() + second.toString() + last.toString())
    println(text)
}
