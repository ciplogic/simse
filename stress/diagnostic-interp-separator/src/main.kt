package fixtures

// A quoted interpolation whose text denotes every candidate separator: the five printable
// ones in plain bytes and `\x01` through an escape. The choice is made against the decoded
// text (interp-separator runs it with the fusion off), so nothing is free here, and the
// desugar refuses the string by name - where it chose `\x01` before, which the fusion alone
// answered right and the runtime's count did not.

fun main(): Int {
    val n: Int = 7
    println("@|~^% \x01 ${n}")
    return 0
}
