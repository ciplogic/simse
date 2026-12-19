// SemaLocals.kt
//
// Where a local is visible: from its declaration onward, and inside its own block
// (specs/declarations.md, "Hoisting"). The checker's walk is the pass that can tell: it keeps
// scopes and walks a body in order. A name used before the declaration of a local of that
// name, or after the block that declared it, is reported here - unless the module answers for
// the name (a function, a file-level val, a type), since that is what the use says then, and
// the renamer keeps the local apart (`linRenameShadowed`, `src/linear/SimplifyNames.kt`).
//
// Extension methods on `Analyzer` (`Sema.kt`). The tables are the analyzer's fields.

package sema
import compiler

import parser
import common
import errors


// A body's walk begins (`analyzeFunction`; a lambda where no function's walk is up): every
// local the body declares, at any depth, is one it declares *later* until the walk reaches it.
// A lambda inside a function shares the function's tables, its own declarations included.
fun Analyzer.beginBody(body: *AstXmlNode): Unit {
    if (this.bodyDepth == 0) {
        this.bodyLocals = Dictionary<Str, Bool>()
        this.laterLocals = Dictionary<Str, Int>()
        this.deadLocals = Dictionary<Str, Bool>()
        this.collectLocals(body)
    }
    this.bodyDepth++
}


fun Analyzer.endBody(): Unit {
    this.bodyDepth--
}


// Every declaration under `node`: a lambda's own too, since it is the enclosing body's walk
// that meets them.
fun Analyzer.collectLocals(node: *AstXmlNode): Unit {
    if (xmlKind(node) == AstNodeCategory.StmtVarDecl) {
        this.addBodyLocal(xmlAttr(node, AstNodeAttributeKind.Name))
        // `val (a, b) = e`: one declaration that the type pass fans out into one per binder.
        val destructures: Str = xmlAttr(node, AstNodeAttributeKind.Destructures)
        if (destructures != "") {
            var binders: List<Str> = destructures.split(",")
            for (*binder in binders) {
                this.addBodyLocal(*binder)
            }
        }
    }
    for (*child in node.Children) {
        this.collectLocals(child)
    }
}


// One local the body declares somewhere, counted among those the walk has not reached. The
// compiler's own names (a `for` template's machine and slot) are not the programmer's.
fun Analyzer.addBodyLocal(name: Str): Unit {
    if (name == "" || name == "_" || name.startsWith("_sm_")) {
        return
    }
    this.bodyLocals.insert(name, true)
    var count: Int = 1
    val seen: *Int = this.laterLocals.getPtr(name)
    if (seen != null) {
        count = *seen + 1
    }
    this.laterLocals.insert(name, count)
}


// The walk reached a declaration (`declareValue`): from here on the scopes answer for the name.
fun Analyzer.localDeclared(name: *Str): Unit {
    val seen: *Int = this.laterLocals.getPtr(*name)
    if (seen != null) {
        val left: Int = *seen - 1
        if (left > 0) {
            this.laterLocals.insert(*name, left)
        } else {
            this.laterLocals.remove(*name)
        }
    }
}


// The scope about to be popped (`popScope`): a local it declares is out of scope after it.
fun Analyzer.localsLeaveScope(): Unit {
    val leaving: *Dictionary<Str, ValueBinding> = *this.scopes[this.scopes.size() - 1]
    val names: List<Str> = leaving.keys()
    for (*name in names) {
        if (this.bodyLocals.has(*name)) {
            this.deadLocals.insert(*name, true)
        }
    }
}


// A name used where no scope binds it. A local this body declares later, or declared in a
// block that has ended, is not what it means; whether anything else does is the next
// question, and when nothing does the emitter and C++ have their say, as before (the
// linear-form plan's step 12).
fun Analyzer.checkLocalInScope(expr: *AstXmlNode): Unit {
    if (this.bodyDepth == 0) {
        return
    }
    val name: Str = xmlAttr(expr, AstNodeAttributeKind.Name)
    if (this.lookupValue(*name).hasValue()) {
        return
    }
    if (name.startsWith("_sm_")) {
        return
    }
    val later: Bool = this.laterLocals.has(name)
    if (!later && !this.deadLocals.has(name)) {
        return
    }
    if (this.moduleAnswers(*name, expr)) {
        return
    }
    if (later) {
        this.diag(
            xmlLine(expr), xmlColumn(expr),
            `'@name' is used before its declaration: a local is visible only from its declaration onward`
        )
        return
    }
    this.diag(
        xmlLine(expr), xmlColumn(expr),
        `'@name' is not in scope here: the block that declares it has ended`
    )
}


// Whether the module declares a name no scope binds: a function (a bare call resolves
// program-wide, so any package's), a type this file sees or a type parameter, or - asked of
// the type oracle - a file-level val or an enum's own name.
fun Analyzer.moduleAnswers(name: *Str, expr: *AstXmlNode): Bool {
    if (this.declaresFunctionAnywhere(name)) {
        return true
    }
    if (this.types.has(*name) || this.typeParamVisible(name)) {
        return true
    }
    return !xmlIsEmpty(this.oracleType(expr))
}
