package diagnosticunknownoption

// An option the driver does not know is refused by name. It was taken for a source file, and
// the compile failed inside it instead: `--no-such-option:1:1: error: expected 'package'
// declaration` - a report about a file nobody wrote. The option is in this case's
// `compiler-args`; the program itself compiles.

fun main(): Unit {
    println("never printed: the option is refused before a source is read")
}
