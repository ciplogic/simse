// PassFoldCompare.kt
//
//   _sm_expr5 = 3 > 2;      ->   _sm_expr5 = true;
//
// A constant comparison folds to a `Bool` - its own pass, since an operation keeps its operands'
// type. `Int` and `Bool` only; a `Str` comparison would have to compare decoded bytes.

package optimizations
import compiler

import common
import linear

// The `Bool` a comparison of two constants folds to, or empty.
fun foldCompareValue(op: *Str, a: Int, b: Int): Opt<Bool> {
    when (op) {
        "==" -> {
            return (a == b)
        }

        "!=" -> {
            return (a != b)
        }

        "<" -> {
            return (a < b)
        }

        "<=" -> {
            return (a <= b)
        }

        ">" -> {
            return (a > b)
        }

        ">=" -> {
            return (a >= b)
        }
    }
    return ()
}

fun foldCompareBool(op: *Str, a: Bool, b: Bool): Opt<Bool> {
    when (op) {
        "==" -> {
            return (a == b)
        }

        "!=" -> {
            return (a != b)
        }
    }
    return ()
}

// The `Bool` a comparison of two constants is, or empty when it does not fold: the rule's
// whole condition, read without building.
fun foldCompareResult(e: *AstXmlNode): Opt<Bool> {
    if (xmlKind(e) != AstNodeCategory.ExprBinary) {
        return ()
    }
    val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
    if (!foldCompareOp(op)) {
        return ()
    }
    val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Lhs)
    val rhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Rhs)
    if (xmlIsEmpty(lhs) || xmlIsEmpty(rhs)) {
        return ()
    }
    if (foldKindOf(lhs) == FoldKind.Int && foldKindOf(rhs) == FoldKind.Int) {
        val a: Opt<Int> = foldIntValue(lhs)
        val b: Opt<Int> = foldIntValue(rhs)
        if (!a.hasValue() || !b.hasValue()) {
            return ()
        }
        val value: Opt<Bool> = foldCompareValue(op, a.value(), b.value())
        return value
    }
    if (foldKindOf(lhs) == FoldKind.Bool && foldKindOf(rhs) == FoldKind.Bool) {
        val a: Bool = xmlAttr(lhs, AstNodeAttributeKind.Value) == "true"
        val b: Bool = xmlAttr(rhs, AstNodeAttributeKind.Value) == "true"
        val value: Opt<Bool> = foldCompareBool(op, a, b)
        return value
    }
    return ()
}

fun foldCompareRule(e: *AstXmlNode): AstXmlNode {
    val value: Opt<Bool> = foldCompareResult(e)
    if (!value.hasValue()) {
        return e
    }
    return foldBoolLit(e, value.value())
}

