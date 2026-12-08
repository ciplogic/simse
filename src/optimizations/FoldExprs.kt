// FoldExprs.kt
//
// The shared half of the `PassFold*` passes: what a literal is, how one is built, and the walk
// that offers a body's expressions to a rule. A rule answers its input unchanged when it folded
// nothing, a different *kind* when it did - that kind test is the change protocol, so it reports
// honestly without a deep `==`. Bottom-up, in place; a lambda and a type node are not entered.

package optimizations
import compiler

import common
import linear

// A fold rule: one expression in, the node that stands in its place. A rule reports a fold by
// answering a node of a different *kind* (`foldExprsUnder`).
typealias FoldRule = (*AstXmlNode) -> AstXmlNode

// ---- literals --------------------------------------------------------------

// The literal kinds a fold can produce or read; `None` is not a literal.
enum class FoldKind {
    None,
    Int,
    Float,
    Bool,
    Char,
    Str
}

fun foldKindOf(e: *AstXmlNode): FoldKind {
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprIntLit -> {
            return FoldKind.Int
        }

        AstNodeCategory.ExprFloatLit -> {
            return FoldKind.Float
        }

        AstNodeCategory.ExprBoolLit -> {
            return FoldKind.Bool
        }

        AstNodeCategory.ExprCharLit -> {
            return FoldKind.Char
        }

        AstNodeCategory.ExprStrLit -> {
            return FoldKind.Str
        }
    }
    return FoldKind.None
}

// The literal's own text: `Text` (a string keeps its quotes, a char its apostrophes), or
// `Value` for a `Bool`.
fun foldLiteralText(e: *AstXmlNode): Str {
    if (foldKindOf(e) == FoldKind.Bool) {
        return xmlAttr(e, AstNodeAttributeKind.Value)
    }
    if (foldKindOf(e) != FoldKind.None) {
        return xmlAttr(e, AstNodeAttributeKind.Text)
    }
    return ""
}

// The position attributes a built node keeps from the node it replaces, so diagnostics still
// point at the source.
fun foldPosAttrs(like: *AstXmlNode): List<AstNodeAttribute> {
    return listOf<AstNodeAttribute>(
        AstNodeAttribute(AstNodeAttributeKind.Line, xmlLine(like).toString()),
        AstNodeAttribute(AstNodeAttributeKind.Column, xmlColumn(like).toString())
    )
}

// `like` as a literal of another kind: the role (`name`) is kept - it is the position the
// emitter reads from.
fun foldAsLiteral(like: *AstXmlNode, kind: AstNodeCategory, text: Str): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(like.name, kind, foldPosAttrs(like), Array<AstXmlNode>())
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Text, text))
    return node
}

fun foldIntLit(like: *AstXmlNode, value: Int): AstXmlNode {
    return foldAsLiteral(like, AstNodeCategory.ExprIntLit, value.toString())
}

fun foldBoolLit(like: *AstXmlNode, value: Bool): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(like.name, AstNodeCategory.ExprBoolLit, foldPosAttrs(like), Array<AstXmlNode>())
    var text: Str = "false"
    if (value) {
        text = "true"
    }
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Value, text))
    return node
}

// A string literal carries its own quotes, because the emitter reads `Text` back as source
// spelling (`CgStringTable.cgLiteralByteLength`), so a fold builds `"..."`, not bare text.
fun foldStrLit(like: *AstXmlNode, text: Str): AstXmlNode {
    return foldAsLiteral(like, AstNodeCategory.ExprStrLit, `"@text"`)
}

// The integer a literal holds, or empty: the value by its spelling (`0x` prefixes
// hexadecimal, `litParseInt64`), and one that outranks `Int32` folds nothing - it is an
// `Int64` literal, exactly the decimal rule.
fun foldIntValue(e: *AstXmlNode): Opt<Int> {
    if (foldKindOf(e) != FoldKind.Int) {
        return ()
    }
    val wide: Opt<Int64> = litParseInt64(xmlAttr(e, AstNodeAttributeKind.Text))
    if (!wide.hasValue() || wide.value() > 2147483647) {
        return ()
    }
    val narrow: Int = wide.value()
    return simse_optSome<Int>(narrow)
}

// Whether an operator is one of the simple arithmetic ones; `&&`/`||` are not, since the lowering
// turns a short-circuit into branches before these passes see it.
fun foldArithOp(op: *Str): Bool {
    when (op) {
        "+", "-", "*", "/", "%", "&", "|", "^", "<<", ">>" -> {
            return true
        }
    }
    return false
}

fun foldCompareOp(op: *Str): Bool {
    when (op) {
        "==", "!=", "<", "<=", ">", ">=" -> {
            return true
        }
    }
    return false
}

// ---- the walk --------------------------------------------------------------

// Whether the walk rewrote anything; a field so the recursion can report without a pair.
data class FoldState(
    var changed: Bool
)

// Every expression under `node` through every rule, in the order given, and the node that stands
// in its place. The rules share one traversal - each is a bottom-up rewrite of the same nodes, so
// a rule's output is the next rule's input (`foldAllRules`).
fun foldExprsUnder(node: *AstXmlNode, rules: *List<FoldRule>, state: *FoldState): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(node)
    // A fold produces a value, so it may not stand in a place: the walk does not enter a `Target`
    // or the operand of `&`/`*` (the storage - folding it would write through a temporary).
    if (node.name == AstNodeKind.Target || kind == AstNodeCategory.ExprRef
        || kind == AstNodeCategory.ExprDeref
    ) {
        return node
    }
    if (kind == AstNodeCategory.ExprLambda || kind == AstNodeCategory.TypeNamed
        || kind == AstNodeCategory.TypeGeneric || kind == AstNodeCategory.TypePointer
        || kind == AstNodeCategory.TypeReference
    ) {
        return node
    }
    // A folded child rebuilds its parent; the flag is read before the children, so a fold deeper
    // down is what says "rebuild me". The children list is built on the first child that folds -
    // a visit that folds nothing copies no children (`node.Children.toList()` used to copy the
    // whole list of every visited node).
    val before: Bool = state.changed
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    var rebuilt: Bool = false
    var i: Int = 0
    while (i < node.Children.count()) {
        val childBefore: Bool = state.changed
        val rewritten: AstXmlNode = foldExprsUnder(*node.Children[i], rules, state)
        if (state.changed != childBefore || rebuilt) {
            if (!rebuilt) {
                var j: Int = 0
                while (j < i) {
                    kids.append(node.Children[j])
                    j++
                }
                rebuilt = true
            }
            kids.append(rewritten)
        }
        i++
    }
    var here: AstXmlNode = node
    if (state.changed != before) {
        here = exprLike(node, kids)
    }
    i = 0
    while (i < rules.size()) {
        val rule: FoldRule = rules[i]
        val after: AstXmlNode = rule(*here)
        if (xmlKind(after) != xmlKind(here)) {
            state.changed = true
            here = after
        }
        i++
    }
    return here
}

// A rule's condition on one node, read without building anything: what `test` answers for a
// node is whether a rule folds *that* node as it stands.
typealias FoldTest = (*AstXmlNode) -> Bool

// The nodes the walk does not enter (`foldExprsUnder`).
fun foldWalkSkips(node: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(node)
    return node.name == AstNodeKind.Target || kind == AstNodeCategory.ExprRef
        || kind == AstNodeCategory.ExprDeref || kind == AstNodeCategory.ExprLambda
        || kind == AstNodeCategory.TypeNamed || kind == AstNodeCategory.TypeGeneric
        || kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference
}

// Whether a rule folds any node under `node`, read in place: every node is visited through a
// pointer and nothing is returned by value. A rule folds a node only for the literals that node
// already holds, and the walk is bottom-up, so a node that folds during the walk folds before
// it - this answers exactly whether `foldExprsUnder` would change something.
fun foldHasWork(node: *AstXmlNode, test: FoldTest): Bool {
    if (foldWalkSkips(node)) {
        return false
    }
    if (test(node)) {
        return true
    }
    for (*child in node.Children) {
        if (foldHasWork(child, test)) {
            return true
        }
    }
    return false
}

// One statement list, every expression through every rule, written back in place. A statement
// is read first (`foldHasWork`): only one with something to fold pays for the walk that
// returns its nodes by value. The flag is one for the whole list, as it always was - a run
// rebuilds from the first statement that folds, and a later statement's folds wait for the
// next round (`impl_specs/linear-form-plan.md`, step 13, the risk section).
fun foldExprsInList(stmts: *List<AstXmlNode>, rules: *List<FoldRule>, test: FoldTest): Bool {
    var state: FoldState = FoldState(false)
    var i: Int = 0
    while (i < stmts.size()) {
        if (foldHasWork(stmts[i], test)) {
            val before: Bool = state.changed
            val stmt: AstXmlNode = foldExprsUnder(*stmts[i], rules, *state)
            // A statement whose own kind did not move is still a different node when a child
            // folded, so the write-back test is the flag and not the kind.
            if (state.changed != before) {
                stmts[i] = stmt
            }
        }
        i++
    }
    return state.changed
}

// The literal folds as one traversal, in the order the passes used to run: a constant global,
// then integer arithmetic, then a comparison, then `toString` - so each rule sees what the one
// before it just spelled.
fun foldAllRules(): List<FoldRule> {
    var rules: List<FoldRule> = List<FoldRule>()
    rules.append(foldGlobalRule)
    rules.append(foldArithRule)
    rules.append(foldCompareRule)
    rules.append(foldToStringRule)
    return rules
}
