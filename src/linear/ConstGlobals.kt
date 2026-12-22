// ConstGlobals.kt
//
// Constant globals, and the program-wide analysis that decides which one (`CgTask`, before
// any body). A global becomes its literal only when nothing in the program writes it, takes
// its address, binds the name, or passes it to a function with a handle parameter - the AST
// does not record what a name resolved to. "The program" is walked whole: a class's member
// functions bind, write and borrow as top-level ones do.
//
// The table is read on the form (`ConstIl.kt`): a read of one, a `GetStatic` naming it, is
// the literal it holds. The analysis came here from `src/optimizations/FoldGlobals.kt` with
// the constant folds; what did not come is the statement walk that applied it.

package linear

import compiler

import common

// One constant global: the kind of literal it is and its text - a literal node's `Text` (a
// string keeps its quotes, a char its apostrophes), or `Value` for a `Bool`.
data class IlConstGlobal(
    var kind: IlLiteralKind,
    var text: Str
)

// The literal kinds a fold reads or writes; `None` is not a literal.
enum class IlLiteralKind {
    None,
    Int,
    Float,
    Bool,
    Char,
    Str
}

// What the analysis found; one per program.
data class IlConstGlobalScan(
    var written: Dictionary<Str, Bool>,
    var addressed: Dictionary<Str, Bool>,
    var bound: Dictionary<Str, Bool>,
    var borrowed: Dictionary<Str, Bool>,
    var handleFns: Dictionary<Str, Bool>,
    var candidates: List<IlConstGlobal>,
    var names: List<Str>
)

var ilGlobalScan: IlConstGlobalScan

// The table the form's pass reads; absent means not constant.
var ilConstGlobals: Dictionary<Str, IlConstGlobal>

fun getIlConstGlobals(): *Dictionary<Str, IlConstGlobal> {
    return * ilConstGlobals
}

fun ilConstGlobalsReset(): Unit {
    ilGlobalScan = IlConstGlobalScan(
        Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), List<IlConstGlobal>(), List<Str>()
    )
    ilConstGlobals = Dictionary<Str, IlConstGlobal>()
}

// The literal kind a type can take, or `None`. The `Int*` widths are one `Int` literal: the
// slot keeps the declared type, the literal its value.
fun ilConstTypeKind(typeName: *Str): IlLiteralKind {
    if (typeName == "Str") {
        return IlLiteralKind.Str
    }
    if (typeName == "Bool") {
        return IlLiteralKind.Bool
    }
    if (typeName == "Char") {
        return IlLiteralKind.Char
    }
    if (typeName == "Int" || typeName == "Int8" || typeName == "Int16"
        || typeName == "Int32" || typeName == "Int64"
    ) {
        return IlLiteralKind.Int
    }
    if (typeName == "Float32" || typeName == "Float64") {
        return IlLiteralKind.Float
    }
    return IlLiteralKind.None
}

// The literal kind of a literal node; `None` for anything else.
fun ilLiteralKindOf(e: *AstXmlNode): IlLiteralKind {
    when (xmlKind(e)) {
        AstNodeCategory.ExprIntLit -> {
            return IlLiteralKind.Int
        }

        AstNodeCategory.ExprFloatLit -> {
            return IlLiteralKind.Float
        }

        AstNodeCategory.ExprBoolLit -> {
            return IlLiteralKind.Bool
        }

        AstNodeCategory.ExprCharLit -> {
            return IlLiteralKind.Char
        }

        AstNodeCategory.ExprStrLit -> {
            return IlLiteralKind.Str
        }
    }
    return IlLiteralKind.None
}

// Whether a parameter type is a handle (`&T`, `*T`, `PList<T>`); one spelling per package,
// like `semaIsHandleType`.
fun ilConstIsHandleType(typeNode: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference) {
        return true
    }
    return kind == AstNodeCategory.TypeGeneric
            && xmlAttr(typeNode, AstNodeAttributeKind.Name) == "PList"
}

// A file-level `val`/`var` whose initializer is a literal of its simple type; anything else is
// not a candidate.
fun ilConstCandidate(decl: *AstXmlNode, out: *List<IlConstGlobal>, names: *List<Str>): Unit {
    val typeNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Type)
    val init: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Init)
    if (xmlIsEmpty(typeNode) || xmlIsEmpty(init) || xmlKind(typeNode) != AstNodeCategory.TypeNamed) {
        return
    }
    val wanted: IlLiteralKind = ilConstTypeKind(xmlAttr(typeNode, AstNodeAttributeKind.Name))
    if (wanted == IlLiteralKind.None || ilLiteralKindOf(init) != wanted) {
        return
    }
    var text: Str = xmlAttr(init, AstNodeAttributeKind.Text)
    if (wanted == IlLiteralKind.Bool) {
        text = xmlAttr(init, AstNodeAttributeKind.Value)
    }
    out.append(IlConstGlobal(wanted, text))
    names.append(xmlAttr(decl, AstNodeAttributeKind.Name))
}

// One module's static candidates and the functions with a handle parameter. Every module's
// decls run before any body does: the handle table has to be whole, or a call to a module not
// yet reached would look by-value.
fun ilConstScanDecls(module: *AstXmlNode): Unit {
    for (*decl in module.Children) {
        if (decl.name == AstNodeKind.Var) {
            ilConstCandidate(decl, *ilGlobalScan.candidates, *ilGlobalScan.names)
        }
    }
    ilConstScanHandleFns(module)
}

// Every function with a handle parameter, at any depth: a class's member function takes one as
// a top-level function does. The table is keyed by the function's name, and a member is reached
// through its class.
fun ilConstScanHandleFns(node: *AstXmlNode): Unit {
    if (node.name == AstNodeKind.Function) {
        for (*param in node.Children) {
            if (param.name != AstNodeKind.Param) {
                continue
            }
            val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
            if (!xmlIsEmpty(paramType) && ilConstIsHandleType(paramType)) {
                ilGlobalScan.handleFns.insert(xmlAttr(node, AstNodeAttributeKind.Name), true)
            }
        }
    }
    for (*child in node.Children) {
        ilConstScanHandleFns(child)
    }
}

// What one node says about the globals, over the whole module: every function's body, a class's
// member functions included, and a file-level initializer too. The walk used to cover a
// module's top-level functions alone, and `stress/statics-member` is what that answered - a
// member's write, its shadowing parameter or local, and a name handed to it through a pointer
// parameter were all invisible, so every read of the name became its initial literal.
fun ilConstScanNode(node: *AstXmlNode): Unit {
    val kind: AstNodeCategory = xmlKind(node)
    // The names a body binds, at any depth (lambda bodies included): a local or a parameter of
    // that name is what the name means there.
    if (kind == AstNodeCategory.StmtVarDecl || node.name == AstNodeKind.Param) {
        ilGlobalScan.bound.insert(xmlAttr(node, AstNodeAttributeKind.Name), true)
    }
    if (kind == AstNodeCategory.StmtAssign) {
        var targetName: Str = xmlAttr(node, AstNodeAttributeKind.Name)
        val target: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Target)
        if (!xmlIsEmpty(target)) {
            targetName = xmlAttr(target, AstNodeAttributeKind.Name)
        }
        if (targetName != "") {
            ilGlobalScan.written.insert(targetName, true)
        }
    }
    if (kind == AstNodeCategory.ExprRef || kind == AstNodeCategory.ExprDeref) {
        val operand: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Operand)
        if (!xmlIsEmpty(operand) && xmlKind(operand) == AstNodeCategory.ExprName) {
            ilGlobalScan.addressed.insert(xmlAttr(operand, AstNodeAttributeKind.Name), true)
        }
    }
    // A method call's receiver is handed over as `T* self`, so a name it is made on can be
    // written there: a `val` global is not automatically constant.
    if (kind == AstNodeCategory.ExprCall) {
        val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
        if (!xmlIsEmpty(callee) && xmlKind(callee) == AstNodeCategory.ExprMember) {
            val recv: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
            if (!xmlIsEmpty(recv) && xmlKind(recv) == AstNodeCategory.ExprName) {
                ilGlobalScan.addressed.insert(xmlAttr(recv, AstNodeAttributeKind.Name), true)
            }
        }
        ilConstScanCall(node)
    }
    for (*child in node.Children) {
        ilConstScanNode(child)
    }
}

// Every `ExprName` argument of a call to a function known to take a handle - a member call too:
// `box.setAt(score)` hands `score`'s address to `setAt` exactly as `setAt(score)` would.
fun ilConstScanCall(call: *AstXmlNode): Unit {
    val callee: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
    if (xmlIsEmpty(callee)) {
        return
    }
    val calleeKind: AstNodeCategory = xmlKind(callee)
    if (calleeKind != AstNodeCategory.ExprName && calleeKind != AstNodeCategory.ExprGenericName
        && calleeKind != AstNodeCategory.ExprMember
    ) {
        return
    }
    if (!ilGlobalScan.handleFns.has(xmlAttr(callee, AstNodeAttributeKind.Name))) {
        return
    }
    for (*arg in call.Children) {
        if (arg.name != AstNodeKind.Arg || xmlKind(arg) != AstNodeCategory.ExprName) {
            continue
        }
        ilGlobalScan.borrowed.insert(xmlAttr(arg, AstNodeAttributeKind.Name), true)
    }
}

// Every body of one module, a class's member functions included; runs after
// `ilConstScanDecls` has seen them all.
fun ilConstScanBodies(module: *AstXmlNode): Unit {
    ilConstScanNode(module)
}

// The candidates left standing, as the table the form's pass reads.
fun ilConstGlobalsBuild(): Unit {
    for ((candidate, i) in ilGlobalScan.candidates) {
        val name: Str = ilGlobalScan.names[i]
        var ok: Bool = !ilGlobalScan.written.has(name)
        ok = ok && !ilGlobalScan.addressed.has(name)
        ok = ok && !ilGlobalScan.bound.has(name)
        ok = ok && !ilGlobalScan.borrowed.has(name)
        if (ok) {
            ilConstGlobals.insert(name, candidate)
        }
    }
}
