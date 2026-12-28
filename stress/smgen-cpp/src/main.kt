package fixtures

// A program naming a *generated* declaration: `@SmGen("cpp", "simse_str_tryToFloat")` says
// the C++ is the `strops` section's, which the program does not carry unless something names
// it - so this case is the `res` text being reached by a program that is not the RTL
// (`impl_specs/generators.md`, `impl_specs/native-interop.md`). The symbol is the parsing
// native's, TryParse-shaped (`Bool`, the value through a `*Float64`): the section's text
// names no `Opt`, so reaching it pulls no Opt machinery.

@SmGen("cpp", "simse_str_tryToFloat")
fun parse(text: Str, out: *Float64): Bool

fun main(): Int {
    var value: Float64 = 0
    println(parse("2.5", value).toString())
    println(value.toString())
    var bad: Float64 = 0
    println(parse("nope", bad).toString())
    println(bad.toString())
    return 0
}
