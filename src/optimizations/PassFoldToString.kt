// PassFoldToString.kt: `42.toString()` is `"42"`, so the call never reaches the C++.
//   _sm_expr4 = 42.toString();   ->   _sm_expr4 = "42";
//
// The receiver must already be a literal, so the fold's result keeps `Str`. `Int`/`Bool` only,
// since the RTL converts through `std::to_string`: `Float64` (MSVC `%f` rounding) and `Char`
// (decoding a literal) are other jobs, and a `Str` receiver is left alone.

package optimizations
import compiler

import common
import linear

// The text a constant's `toString()` is, or empty when it will not fold.
fun foldToStringText(recv: *AstXmlNode): Str {
    val kind: FoldKind = foldKindOf(recv)
    if (kind == FoldKind.Bool) {
        return xmlAttr(recv, AstNodeAttributeKind.Value)
    }
    if (kind == FoldKind.Int) {
        val value: Opt<Int> = foldIntValue(recv)
        if (!value.hasValue()) {
            return ""
        }
        return value.value().toString()
    }
    return ""
}

// Whether the rule folds `e` - `toString` with no arguments on an `Int` or `Bool` literal -
// read without building the text.
fun foldToStringFolds(e: *AstXmlNode): Bool {
    if (xmlKind(e) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    if (xmlIsEmpty(callee) || xmlKind(callee) != AstNodeCategory.ExprMember) {
        return false
    }
    if (xmlAttr(callee, AstNodeAttributeKind.Name) != "toString") {
        return false
    }
    if (xmlCount(e, AstNodeKind.Arg) != 0) {
        return false
    }
    val recv: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    if (xmlIsEmpty(recv)) {
        return false
    }
    val kind: FoldKind = foldKindOf(recv)
    if (kind == FoldKind.Bool) {
        return true
    }
    if (kind == FoldKind.Int) {
        return foldIntValue(recv).hasValue()
    }
    return false
}

// `toString` with no arguments on a constant receiver is the constant's text.
fun foldToStringRule(e: *AstXmlNode): AstXmlNode {
    if (!foldToStringFolds(e)) {
        return e
    }
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    val recv: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    return foldStrLit(e, foldToStringText(recv))
}

