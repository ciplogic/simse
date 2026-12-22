// PassFoldConst.kt
//
//   _sm_expr1 = false;  ifFalse _sm_expr1 L5;   ->   ... ifFalse false L5;
// A slot written exactly once, at the top level, with a literal, stands for it at every top-level
// read after it with no label between; a label or `goto` clears that (a jump may not land between
// write and read). Deliberately not a dataflow analysis.

package optimizations
import compiler

import common
import linear

// One write: the name written and, when it is a literal, the constant.
data class FoldConstSlot(
    var name: Str,
    var kind: FoldKind,
    var text: Str
)

// The constant a value expression is, in the shape a substitution writes back; empty for anything
// but a literal.
fun foldConstValue(e: *AstXmlNode): Opt<FoldGlobalConst> {
    val kind: FoldKind = foldKindOf(e)
    if (kind == FoldKind.None) {
        return ()
    }
    var text: Str = xmlAttr(e, AstNodeAttributeKind.Text)
    if (kind == FoldKind.Bool) {
        text = xmlAttr(e, AstNodeAttributeKind.Value)
    }
    return (FoldGlobalConst(kind, text))
}

// The name a statement writes: a declaration's own or an assignment's target; "" otherwise.
fun foldConstWriteName(stmt: *AstXmlNode): Str {
    val kind: AstNodeCategory = xmlKind(stmt)
    if (kind == AstNodeCategory.StmtVarDecl) {
        if (xmlIsEmpty(xmlChildPtr(stmt, AstNodeKind.Init))) {
            return "" // a hoisted declaration: the storage, not a write
        }
        return xmlAttr(stmt, AstNodeAttributeKind.Name)
    }
    if (kind != AstNodeCategory.StmtAssign) {
        return ""
    }
    val target: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Target)
    if (xmlIsEmpty(target)) {
        return ""
    }
    return xmlAttr(target, AstNodeAttributeKind.Name)
}

// The write a statement is, when its value is a literal. Only a plain `=` qualifies: `x += 1` is
// also a read of `x`, so the value it spells is not what `x` holds (compound-assign).
fun foldConstWrite(stmt: *AstXmlNode): Opt<FoldConstSlot> {
    val name: Str = foldConstWriteName(stmt)
    if (name == "") {
        return ()
    }
    var value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlKind(stmt) == AstNodeCategory.StmtAssign) {
        if (xmlAttr(stmt, AstNodeAttributeKind.Op) != "=") {
            return ()
        }
        value = xmlChildPtr(stmt, AstNodeKind.Value)
    }
    if (xmlIsEmpty(value)) {
        return ()
    }
    val literal: Opt<FoldGlobalConst> = foldConstValue(value)
    if (!literal.hasValue()) {
        return ()
    }
    // The read is hoisted out of the parenthesized return: a call inside its desugared
    // block is not visited by the checker's statement walk, so the ported `Opt` members
    // would not be renamed there (`expandResOptMember`).
    val lit: FoldGlobalConst = literal.value()
    return (
        FoldConstSlot(name, lit.kind, lit.text)
    )
}

// Every write under `node`, at any depth, so a second write (to any value) disqualifies it.
fun foldConstCountWrites(node: *AstXmlNode, counts: *Dictionary<Str, Int>): Unit {
    val name: Str = foldConstWriteName(node)
    if (name != "") {
        var seen: Int = 0
        val seenPtr: *Int = counts.getPtr(name)
        if (seenPtr != null) {
            seen = * seenPtr
        }
        counts.insert(name, seen + 1)
    }
    for (*child in node.Children) {
        foldConstCountWrites(child, counts)
    }
}

// The table the walk has made available at the statement it stands at; a program-wide `var`
// because a rule takes one node and nothing else.
var linFoldConstAvailable: Dictionary<Str, FoldGlobalConst>

// This pass is not fused with the literal folds (`PassFoldAll.kt`): its rule reads the table
// the pass counts per body, so it walks on its own, with a one-rule list built once.
fun foldConstRuleList(): List<FoldRule> {
    var rules: List<FoldRule> = List<FoldRule>()
    rules.append(foldConstReadRule)
    return rules
}

var foldConstRules: List<FoldRule> = foldConstRuleList()

// A read of a slot seen written once, with a literal, above.
fun foldConstReadRule(e: *AstXmlNode): AstXmlNode {
    if (!foldConstReadFolds(e)) {
        return e
    }
    val lit: *FoldGlobalConst = linFoldConstAvailable.getPtr(xmlAttr(e, AstNodeAttributeKind.Name))
    return foldGlobalLiteral(e, *lit)
}

// Whether the rule folds `e`, read without building.
fun foldConstReadFolds(e: *AstXmlNode): Bool {
    if (xmlKind(e) != AstNodeCategory.ExprName) {
        return false
    }
    return linFoldConstAvailable.getPtr(xmlAttr(e, AstNodeAttributeKind.Name)) != null
}

// The names under `node` that the body must not treat as a value whichever they hold: one
// handed to a call (a `*T` parameter keeps its address), one under a `&`/`*` (the storage,
// reachable without naming it), and a method call's receiver (`T* self`, `agents.md`) - which
// is a plain name, the emitter handing it as `T* self` so that `text.appendStr(x)` writes
// `text`. The dead passes that read the same set from a use-def table are on the form now
// (`src/linear/DeadIl.kt`); this is what the constant walk still asks of the statements.
fun foldConstMarkEscapes(node: *AstXmlNode, unsafe: *Dictionary<Str, Bool>): Unit {
    if (node.name == AstNodeKind.Arg && xmlKind(node) == AstNodeCategory.ExprName) {
        unsafe.insert(xmlAttr(node, AstNodeAttributeKind.Name), true)
    }
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.ExprRef || kind == AstNodeCategory.ExprDeref) {
        var place: List<Str> = List<Str>()
        foldConstNamesUnder(node, *place)
        for (placeName in place) {
            unsafe.insert(placeName, true)
        }
    }
    if (kind == AstNodeCategory.ExprCall && xmlKind(xmlChildPtr(node, AstNodeKind.Callee)) == AstNodeCategory.ExprMember) {
        val recv: *AstXmlNode = xmlChildPtr(xmlChildPtr(node, AstNodeKind.Callee), AstNodeKind.Receiver)
        if (!xmlIsEmpty(recv) && xmlKind(recv) == AstNodeCategory.ExprName) {
            unsafe.insert(xmlAttr(recv, AstNodeAttributeKind.Name), true)
        }
    }
    for (*child in node.Children) {
        foldConstMarkEscapes(child, unsafe)
    }
}

// Every name under `node`, a lambda body included.
fun foldConstNamesUnder(node: *AstXmlNode, names: *List<Str>): Unit {
    if (xmlKind(node) == AstNodeCategory.ExprName) {
        names.append(xmlAttr(node, AstNodeAttributeKind.Name))
    }
    for (*child in node.Children) {
        foldConstNamesUnder(child, names)
    }
}

fun linFoldConstBody(stmts: *List<AstXmlNode>): Bool {
    var counts: Dictionary<Str, Int> = Dictionary<Str, Int>()
    var unsafe: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (bodyStmt in stmts) {
        foldConstCountWrites(*bodyStmt, *counts)
        foldConstMarkEscapes(*bodyStmt, *unsafe)
    }
    // The names written exactly once, at the top level, with a literal, and not escaping.
    var singles: Dictionary<Str, FoldGlobalConst> = Dictionary<Str, FoldGlobalConst>()
    for (stmt in stmts) {
        val write: Opt<FoldConstSlot> = foldConstWrite(*stmt)
        if (write.hasValue()) {
            val count: *Int = counts.getPtr(write.value().name)
            if ( * count == 1 && !unsafe.has(write.value().name)) {
                singles.insert(write.value().name, FoldGlobalConst(write.value().kind, write.value().text))
            }
        }
    }
    if (singles.size() == 0) {
        return false
    }
    var changed: Bool = false
    linFoldConstAvailable = Dictionary<Str, FoldGlobalConst>()
    // A `while`, not a `for`: the body writes back through the index when a fold lands
    // (`stmts[i] = rewritten`), so the walk needs the place and not a copy.
    var i: Int = 0
    while (i < stmts.size()) {
        val stmt: *AstXmlNode = *stmts[i]
        if (linIsLabel(stmt) || linIsGoto(stmt)) {
            // A jump may land here from anywhere, so nothing written before is certain.
            linFoldConstAvailable = Dictionary<Str, FoldGlobalConst>()
        }
        if (linFoldConstAvailable.size() > 0 && foldHasWork(stmts[i], foldConstReadFolds)) {
            var state: FoldState = FoldState(false)
            val rewritten: AstXmlNode = foldExprsUnder(*stmts[i], *foldConstRules, *state)
            if (state.changed) {
                stmts[i] = rewritten
                changed = true
            }
        }
        val write: Opt<FoldConstSlot> = foldConstWrite(*stmts[i])
        if (write.hasValue()) {
            val single: *FoldGlobalConst = singles.getPtr(write.value().name)
            if (single != null) {
                linFoldConstAvailable.insert(write.value().name, *single)
            }
        }
        i++
    }
    return changed
}

// Self-registration (`Optimize.kt`). The constant walk counts a body's writes and escapes
// on its own, so it reads no fact table.
val linFoldConstPass: Bool = registerLinOptPass("foldConst", linFoldConstBody)
