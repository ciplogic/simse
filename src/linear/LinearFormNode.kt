// LinearFormNode.kt
//
// The syntax-node helpers the form's passes still build nodes with: a synthetic statement,
// a role, a name, and the questions about a short-circuit and a void call.
package linear

import compiler
import common

fun linStmt(kind: AstNodeCategory, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = listOf<AstNodeAttribute>(
        AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()),
        AstNodeAttribute(AstNodeAttributeKind.Column, column.toString())
    )
    return AstXmlNode(AstNodeKind.Stmt, kind, attrs, Array<AstXmlNode>())
}

// The same node under a new structural role; roles live in the element name
// (impl_specs/ast-xmlnode.md), so a reused expression must be re-rooted.
fun linRole(child: *AstXmlNode, role: AstNodeKind): AstXmlNode {
    var renamed: AstXmlNode = child
    renamed.name = role
    return renamed
}

fun linName(role: AstNodeKind, name: *Str, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = listOf<AstNodeAttribute>(
        AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()),
        AstNodeAttribute(AstNodeAttributeKind.Column, column.toString()),
        AstNodeAttribute(AstNodeAttributeKind.Name, name)
    )
    return AstXmlNode(role, AstNodeCategory.ExprName, attrs, Array<AstXmlNode>())
}

// Whether an expression contains `&&` or `||` anywhere, including inside a call's
// arguments, where no lowering of a condition can decompose it.
fun linContainsShortCircuit(e: *AstXmlNode): Bool {
    if (xmlKind(e) == AstNodeCategory.ExprBinary) {
        val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
        if (op == "&&" || op == "||") {
            return true
        }
    }
    for (*kid in e.Children) {
        if (linContainsShortCircuit(kid)) {
            return true
        }
    }
    return false
}

// A condition that is nothing but `&&`/`||`/`!` over leaves with no short-circuit
// inside them: what a lowering can decompose into jumps.
fun linIsDecomposable(e: *AstXmlNode): Bool {
    if (xmlKind(e) == AstNodeCategory.ExprBinary) {
        val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
        if (op == "&&" || op == "||") {
            return linIsDecomposable(xmlChildPtr(e, AstNodeKind.Lhs))
                    && linIsDecomposable(xmlChildPtr(e, AstNodeKind.Rhs))
        }
    }
    if (xmlKind(e) == AstNodeCategory.ExprUnary && xmlAttr(e, AstNodeAttributeKind.Op) == "!") {
        return linIsDecomposable(xmlChildPtr(e, AstNodeKind.Operand))
    }
    return !linContainsShortCircuit(e)
}

// `print(...)`/`println(...)` answer nothing: a call to one is a statement in shape, so a
// value position leaves it where it is and the extractor makes it a void call
// (`IlExtractor.isUnitValue`).
fun exprIsVoidCall(e: *AstXmlNode): Bool {
    if (xmlKind(e) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    return name == "println" || name == "print"
}

// `&&`, `||` (and a future `?:`): operands that may not even be evaluated.
fun exprIsShortCircuit(e: *AstXmlNode): Bool {
    if (xmlKind(e) != AstNodeCategory.ExprBinary) {
        return false
    }
    val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
    return op == "&&" || op == "||"
}

// A fresh node with the same role, kind and attributes - the role is what a parent looks a
// child up by (`xmlChild`/`xmlChildren`).
fun exprLike(like: *AstXmlNode, kids: *List<AstXmlNode>): AstXmlNode {
    return AstXmlNode(like.name, like.kind, copy(like.attributes), kids.toArray())
}

// The same node with every `role` child replaced, in order, by `replacements`; `like` is
// never modified. The children are read in place (`iter`): a `Children.toList` copy here is
// one `AstXmlNode` per child, attributes included.
fun exprReplaceRole(like: *AstXmlNode, role: AstNodeKind, replacements: *List<AstXmlNode>): AstXmlNode {
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    var seen: Int = 0
    for (*child in like.Children) {
        if (child.name == role) {
            if (seen < replacements.size()) {
                kids.append(replacements[seen])
            }
            seen++
        } else {
            kids.append(child)
        }
    }
    while (seen < replacements.size()) {
        kids.append(replacements[seen])
        seen++
    }
    return exprLike(like, kids)
}
