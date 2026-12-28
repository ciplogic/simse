// SemaLocals.kt
//
// Where a local is visible: from its declaration onward, and inside its own block
// (specs/declarations.md, "Hoisting"). The checker's walk is the pass that can tell: it keeps
// scopes and walks a body in order. A name used before the declaration of a local of that
// name, or after the block that declared it, is reported here - unless the module answers for
// the name (a function, a file-level val, a type), since that is what the use says then, and
// the lowerer keeps the local apart (`frameNameFor`, `src/linear/LinearFormLower.kt`).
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
// question (`checkBareField`, then `moduleAnswers`), and when nothing does the name is the
// compiler's report now - before, the emitter and C++ had their say, as the linear-form
// plan's step 12 left it. A callee stands in a position the call check owns
// (`analyzeCall`'s unknown-function, and the builtins and generated helpers it excludes),
// so in a callee the name keeps the scope diagnostics alone.
fun Analyzer.checkLocalInScope(expr: *AstXmlNode, inCallee: Bool): Unit {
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
        if (this.checkBareField(name, expr)) {
            return
        }
        if (inCallee) {
            return
        }
        if (this.moduleAnswers(*name, expr) || semaIsBuiltinType(name) || semaIsBuiltinCall(name)) {
            return
        }
        this.diagUnknownName(name, xmlLine(expr), xmlColumn(expr))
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

// A field of the enclosing class named bare in a method. The language spells a method's
// fields through `this` (`this.id`, specs/functions.md, "Methods inside classes"), and no
// scope binds the bare name: it reached C++ as it stood, for cl.exe to refuse in its own
// words (`'x': undeclared identifier`, then `C3536` for the temporary). Reported as the
// compiler's own, naming the way out - unless something else answers for the name (a
// function, a file-level val, a type), which is then what the use says, as it is for a
// local. `this` is the binding `analyzeFunction` declares with the class's type (a
// method's) or the receiver's (an extension's); a builtin receiver declares no fields, and
// the name stays C++'s as before. In a lambda nested in the body the receiver is out of
// reach, and the report says that and the lambda's own way out, a pointer bound outside it.
// Answers whether the name is settled - reported here, or answered by something else:
// false leaves it to the caller's question (`checkLocalInScope`, the unknown-name report).
fun Analyzer.checkBareField(name: Str, expr: *AstXmlNode): Bool {
    val self: Opt<ValueBinding> = this.lookupValue("this")
    if (!self.hasValue()) {
        return false
    }
    val selfType: AstXmlNode = self.value().type
    if (xmlKind(selfType) != AstNodeCategory.TypeNamed) {
        return false
    }
    val typeName: Str = xmlAttr(*selfType, AstNodeAttributeKind.Name)
    val decl: *AstXmlNode = this.types.getPtr(typeName)
    if (decl == null) {
        return false
    }
    for (*field in semAllFields(*this.types, *decl)) {
        if (xmlAttr(field, AstNodeAttributeKind.Name) != name) {
            continue
        }
        if (this.moduleAnswers(*name, expr)) {
            return true
        }
        if (this.bodyDepth > 1) {
            // The lambda's own body (`beginBody` has two callers): `this` is not reached
            // there (`diagnostic-lambda-this`), so the method's way out is not one.
            this.diag(
                xmlLine(expr), xmlColumn(expr),
                `'@name' is a field of '@typeName': a lambda cannot reach 'this' - bind a pointer outside it ('var p: *@typeName = *this') and write 'p.@name'`
            )
            return true
        }
        this.diag(
            xmlLine(expr), xmlColumn(expr),
            `'@name' is a field of '@typeName': a method names its fields through 'this' ('this.@name')`
        )
        return true
    }
    return false
}


// Whether ANY package declares a file-level static of the bare name (`globalStatics`,
// keyed `pkg|name` like the functions): a static read resolves program-wide at emission
// (`GetStatic`), so a cross-file `var` answers for its name the same a val's oracle type
// does.
fun Analyzer.declaresStaticAnywhere(name: *Str): Bool {
    val keys: List<Str> = this.globalStatics.keys()
    for (*key in keys) {
        val bar: Int = key.lastIndexOf("|")
        if (bar >= 0 && key.substr(bar + 1, -1) == name) {
            return true
        }
    }
    return false
}

// Whether the module declares a name no scope binds: a function (a bare call resolves
// program-wide, so any package's), a file-level static (a bare static read resolves
// program-wide too), a type this file sees or a type parameter, or - asked of the type
// oracle - a file-level val or an enum's own name.
fun Analyzer.moduleAnswers(name: *Str, expr: *AstXmlNode): Bool {
    if (this.declaresFunctionAnywhere(name)) {
        return true
    }
    if (this.declaresStaticAnywhere(name)) {
        return true
    }
    if (this.types.has(*name) || this.typeParamVisible(name)) {
        return true
    }
    return !xmlIsEmpty(this.oracleType(expr))
}
