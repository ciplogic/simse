// precedence.kt — the one table of binary-operator precedence, read by both the parser's Pratt
// binding power (`binaryBindingPower`) and the printer's parenthesisation (`ilValPrecedence`),
// so the two cannot drift.

package common

// The relative precedence of a binary operator, 1 (loosest) to 10 (tightest), or -1 when `op` is
// not binary. The order is the language's (specs/built-in-types.md) - bitwise binds tighter than
// a comparison but looser than a shift, unlike C - and `in`/`..` share ranks; the parser turns
// both into calls (`rangeOf`, `contains`), so no operator form reaches the emitter.
fun opPrecedenceRank(op: *Str): Int {
    when (op) {
        "||" -> {
            return 1
        }

        "&&" -> {
            return 2
        }

        "==", "!=", "in" -> {
            return 3
        }

        "<", ">", "<=", ">=" -> {
            return 4
        }

        "|" -> {
            return 5
        }

        "^" -> {
            return 6
        }

        "&" -> {
            return 7
        }

        "<<", ">>", ".." -> {
            return 8
        }

        "+", "-" -> {
            return 9
        }

        "*", "/", "%" -> {
            return 10
        }
    }
    return -1
}
