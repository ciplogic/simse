// PassFoldArith.kt
//
//   _sm_expr3 = 4 * 5;      ->   _sm_expr3 = 20;
//
// `Int` only - a `Float64` fold needs a spelling that parses back to the same bits. A division or
// remainder by 0 or -1, or a shift past 31, is left alone: those are undefined, not values.

package optimizations
import compiler

import common
import linear

// The value a binary integer operation folds to, or empty when the fold is unsafe.
fun foldIntOp(op: *Str, a: Int, b: Int): Opt<Int> {
    when (op) {
        "+" -> {
            return (a + b)
        }

        "-" -> {
            return (a - b)
        }

        "*" -> {
            return (a * b)
        }

        "/" -> {
            if (b == 0 || b == -1) {
                return ()
            }
            return (a / b)
        }

        "%" -> {
            if (b == 0 || b == -1) {
                return ()
            }
            return (a % b)
        }

        "&" -> {
            return (a & b)
        }

        "|" -> {
            return (a | b)
        }

        "^" -> {
            return (a ^ b)
        }

        "<<" -> {
            if (b < 0 || b > 31) {
                return ()
            }
            return (a << b)
        }

        ">>" -> {
            if (b < 0 || b > 31) {
                return ()
            }
            return (a >> b)
        }
    }
    return ()
}

// The integer an operation between two integer literals is, or empty when it does not fold:
// the rule's whole condition, read without building (`PassFoldToString.kt` has the same split).
fun foldArithValue(e: *AstXmlNode): Opt<Int> {
    if (xmlKind(e) != AstNodeCategory.ExprBinary) {
        return ()
    }
    val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
    if (!foldArithOp(op)) {
        return ()
    }
    val lhs = xmlChildPtr(e, AstNodeKind.Lhs)
    val rhs = xmlChildPtr(e, AstNodeKind.Rhs)
    if (xmlIsEmpty(lhs) || xmlIsEmpty(rhs)) {
        return ()
    }
    val a: Opt<Int> = foldIntValue(lhs)
    val b: Opt<Int> = foldIntValue(rhs)
    if (!a.hasValue() || !b.hasValue()) {
        return ()
    }
    val value: Opt<Int> = foldIntOp(op, a.value(), b.value())
    return value
}

// An integer operation between two integer literals is the integer it computes.
fun foldArithRule(e: *AstXmlNode): AstXmlNode {
    val value: Opt<Int> = foldArithValue(e)
    if (!value.hasValue()) {
        return e
    }
    return foldIntLit(e, value.value())
}
