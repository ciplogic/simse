// ConstGlobals.kt
//
// Constant globals, and the program-wide analysis that decides which one. A global becomes
// its literal only when no body writes it or takes its address: a `SetStatic` names the
// variable written, a `GetStaticAddr` its address taken (a method's receiver and a handle
// argument alike), a `GetStatic` alone is a read. The candidate is a file-level variable
// whose declared type and initializer are one simple literal, read off the declaration
// (`ilConstCandidate`); a local or a parameter that shadows the name is a slot on the form,
// so it is no fact about the global.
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

// One module's static candidates: the module-level declarations only, no body walked.
fun ilConstScanDecls(module: *AstXmlNode): Unit {
    for (*decl in module.Children) {
        if (decl.name == AstNodeKind.Var) {
            ilConstCandidate(decl, *ilGlobalScan.candidates, *ilGlobalScan.names)
        }
    }
}

// One body's ops, scanned for the global rules on the form: a `SetStatic` names the variable
// written, a `GetStaticAddr` its address taken, and a `GetStatic` alone is a read. `writes`
// is false for a static initializer's own body, whose top-level `SetStatic`s are its
// initializers, not writes.
fun ilConstScanOps(body: *IlBody, writes: Bool): Unit {
    for (*op in body.ops) {
        if (op.kind == IlOpKind.SetStatic && writes && op.operands.size() >= 1) {
            val nameAt: Int = op.operands[0]
            if (nameAt >= 0 && nameAt < body.pool.size()) {
                ilGlobalScan.written.insert(body.pool[nameAt], true)
            }
        } else if (op.kind == IlOpKind.GetStaticAddr && op.operands.size() >= 2) {
            val nameAt: Int = op.operands[1]
            if (nameAt >= 0 && nameAt < body.pool.size()) {
                ilGlobalScan.addressed.insert(body.pool[nameAt], true)
            }
        }
    }
}

// One lowered unit: its body and every lambda it builds (a lambda body's writes are the
// program's, whether or not the lambda runs).
fun ilConstScanUnit(unit: *IlUnit, writes: Bool): Unit {
    ilConstScanOps(*unit.body, writes)
    for (*lambda in unit.lambdas) {
        ilConstScanOps(*lambda, true)
    }
}

// The candidates left standing, as the table the form's pass reads.
fun ilConstGlobalsBuild(): Unit {
    for ((candidate, i) in ilGlobalScan.candidates) {
        val name: Str = ilGlobalScan.names[i]
        if (!ilGlobalScan.written.has(name) && !ilGlobalScan.addressed.has(name)) {
            ilConstGlobals.insert(name, candidate)
        }
    }
    if (diagOn("codegen")) {
        val candidateText: Str = ilGlobalScan.candidates.size().toString()
        val keptText: Str = ilConstGlobals.size().toString()
        val writtenText: Str = ilGlobalScan.written.size().toString()
        val addressedText: Str = ilGlobalScan.addressed.size().toString()
        diagTrace(
            "codegen",
            `const globals: @candidateText candidate(s), @keptText constant; written=@writtenText addressed=@addressedText`
        )
    }
}
