// Async.kt
//
// The coloring pass: which functions can suspend, and why. `suspend` on a declaration is the
// marker, and every function that *calls* one can suspend too, transitively, up to `main`. Nothing
// is annotated by hand except the leaf: the least fixed point below carries that outward. A function
// no suspension reaches keeps its plain signature and its direct call, which is the whole point -
// coloring stops at the first function that reaches no suspension, so pure helper code never becomes
// a state machine.
//
// The call graph is *name-level*, the approximation the prelude reachability already uses
// (impl_specs/for.md): a callee is the name a call spells - `f`, `f<T>`, or the member of `x.f` - so
// a name two declarations share is one node and the pass colors conservatively. Two cuts are taken
// through it. The member spelling: a call binds across it never - `x.f()` resolves on the receiver's
// type, `f(x)` to a free function - so a member call colors the node `.f` and a plain call the node
// `f`, and a `suspend fun at` of the program's own no longer colors the prelude's `Span<T>.at`
// (which no task lowers, and which `emitTask` refused). And the body's own names: a call through a
// callable parameter or a local has no declaration to reach (`impl_specs/async.md`, "Known
// restrictions"), so a body calling one colors nothing - `forEach(f)` must not color from a user's
// `suspend fun f` because its own parameter is spelled `f`. Closed world is what makes the rest
// knowable at all: every module is scanned and nothing links separately, so there is no call that
// could be async without being visible.
//
// `--showAsync` dumps the result (the debug view this pass exists for). Until the machine lowering
// lands, a program that *calls* a suspending function does not compile - there is no task to run -
// so the dump is how the inference is checked.

package sema
import compiler

import common
import io

// A declaration's marker: the `suspend` modifier, which the parser carries as `IsSuspend`
// (impl_specs/async.md). It is a modifier on the declaration, not a type - the signature keeps
// its plain return type, which is why nothing else in the checker has to know about it.
fun asyncDeclared(decl: *AstXmlNode): Bool {
    return xmlAttr(decl, AstNodeAttributeKind.IsSuspend) == "true"
}

// The nodes a call in `node` reaches: the spelled name of a `Name`, `GenericName` or `Member`
// callee, a member call spelled `.name` so that it colors only declarations a receiver resolves
// to (the member cut the header describes). A call whose spelled name is one `own` carries - a
// callable parameter of the enclosing declaration, or a local the walk has passed - binds to
// that name, not to a declaration of it, and reaches nothing. The set is filled as the walk
// goes (a body's names from its `val`/`var` statements; the parameters the caller seeds), so a
// use before its declaration is a use of the outer name, which the checker refuses first. The
// node is borrowed: every caller walks whole declarations, and a copy per declaration is the
// program's AST again.
fun asyncCallees(node: *AstXmlNode, out: *List<Str>, own: *Dictionary<Str, Bool>): Unit {
    if (xmlKind(node) == AstNodeCategory.StmtVarDecl) {
        own.insert(xmlAttr(node, AstNodeAttributeKind.Name), true)
    }
    if (xmlKind(node) == AstNodeCategory.ExprCall) {
        val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
        val kind: AstNodeCategory = xmlKind(callee)
        if (
            kind == AstNodeCategory.ExprName || kind == AstNodeCategory.ExprGenericName
            || kind == AstNodeCategory.ExprMember
        ) {
            var spelled: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            if (kind == AstNodeCategory.ExprMember) {
                spelled = "." + spelled
            }
            if (!own.has(spelled)) {
                out.append(spelled)
            }
        }
    }
    for (*child in node.Children) {
        asyncCallees(child, out, own)
    }
}

// The nodes a module's functions color, in declaration order: the functions themselves, and a
// data class's methods beside a parallel flag - a method has no `Receiver` child to say it
// with, and a name is not the fact (`at` is a method of `Span` and a free function of the
// program in the same compile).
fun asyncCollect(module: *AstXmlNode, decls: *List<AstXmlNode>, members: *List<Bool>): Unit {
    val top: List<AstXmlNode> = xmlDecls(module)
    for (*decl in top) {
        if (decl.name == AstNodeKind.Function) {
            decls.append(decl)
            members.append(false)
        }
        if (decl.name == AstNodeKind.DataClass) {
            val classMethods: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Function)
            for (*method in classMethods) {
                decls.append(method)
                members.append(true)
            }
        }
    }
}

fun asyncName(fn: *AstXmlNode): Str {
    return xmlAttr(fn, AstNodeAttributeKind.Name)
}

// The node a declaration colors: the member spelling for an extension (a `Receiver` child) or a
// class method (`members` says which, beside the declaration), the plain name for a free
// function - the two spaces a call resolves within, never across (`asyncCallees`).
fun asyncNodeOf(fn: *AstXmlNode, member: Bool): Str {
    val name: Str = asyncName(fn)
    if (!xmlIsEmpty(xmlChildPtr(fn, AstNodeKind.Receiver)) || member) {
        return "." + name
    }
    return name
}

// The fixed point: a node is async when a declaration of it is declared async, or when the body
// of any declaration coloring that node calls a node that is. `reasons` runs parallel to the
// result: the callee that carried the suspension in, or "" for a declaration that named `Async`
// itself - which is what makes the dump a path rather than just a set.
fun asyncColor(
    functions: List<AstXmlNode>, reasons: *List<Str>, members: *List<Bool>
): List<Str> {
    var asyncNodes: List<Str> = List<Str>()
    var i: Int = 0
    while (i < functions.size()) {
        val fn: *AstXmlNode = *functions[i]
        if (asyncDeclared(fn)) {
            asyncNodes.append(asyncNodeOf(fn, members[i]))
            reasons.append("")
        }
        i++
    }
    var changed: Bool = true
    var guard: Int = 0
    while (changed && guard < 256) {
        guard++
        changed = false
        i = 0
        while (i < functions.size()) {
            val fn: *AstXmlNode = *functions[i]
            val node: Str = asyncNodeOf(fn, members[i])
            if (node in asyncNodes) {
                i++
                continue
            }
            var callees: List<Str> = List<Str>()
            var own: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
            for (*param in xmlChildren(fn, AstNodeKind.Param)) {
                own.insert(xmlAttr(param, AstNodeAttributeKind.Name), true)
            }
            asyncCallees(xmlChildPtr(fn, AstNodeKind.Body), callees, *own)
            for (*callee in callees) {
            if (callee in asyncNodes) {
                asyncNodes.append(node)
                reasons.append(callee)
                changed = true
                break
            }
        }
            i++
        }
    }
    return asyncNodes
}

// `--showAsync`: the async side, each line naming the callee that carried the suspension in,
// sorted so two runs agree byte for byte, then how much stayed synchronous.
fun asyncDump(
    functions: List<AstXmlNode>, asyncNodes: List<Str>, reasons: List<Str>,
    members: *List<Bool>
): Unit {
    var lines: List<Str> = List<Str>()
    var i: Int = 0
    while (i < asyncNodes.size()) {
        val nodeText: Str = asyncNodes[i]
        var line: Str = `async! @nodeText`
        if (reasons[i] == "") {
            line = line + "  (declared suspend)"
        } else {
            val reasonText: Str = reasons[i]
            line = `async  @nodeText   <- @reasonText`
        }
        lines.append(line)
        i++
    }
    lines.sort(compareLessThan)
    for (*line in lines) {
        eprintln(line)
    }
    var sync: Int = 0
    i = 0
    while (i < functions.size()) {
        if (asyncNodeOf(*functions[i], members[i]) !in asyncNodes) {
            sync++
        }
        i++
    }
    eprintln(`sync @sync declarations reach no suspension`)
    eprintln("legend: async! is declared suspend, async is inferred from the callee it shows;"
        + " `.name` is a member call's method, colored apart from a free function of the name")
}
