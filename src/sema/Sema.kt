// Sema.kt
//
// The name/type-resolution pass: it consumes the AstXmlNode AST (schema in
// impl_specs/ast-xmlnode.md). Positional information comes from the
// `line`/`column` attributes.

package sema
import compiler

import parser
import common

// The read-only AstXmlNode accessors (xmlAttr, xmlChild, ...) live in
// src/common/xmlutil.kt and arrive through `import common`.

// `type` is an empty AstXmlNode when unknown.
data class ValueBinding(
    var isMutable: Bool,

    var checkAssign: Bool,
    var type: AstXmlNode
)

fun semaIsBuiltinType(name: *Str): Bool {
    if (name == "Int" || name == "Int8" || name == "Int16" || name == "Int32"
        || name == "Int64" || name == "Float32" || name == "Float64" || name == "Char"
        || name == "Str" || name == "Bool" || name == "Unit" || name == "List"
        || name == "Array" || name == "RawArray" || name == "Dictionary"
        || name == "SmallVector" || name == "PList"
    ) {
        return true
    }
    return false
}

// The same names as `semaIsBuiltinType`, for the unknown-type suggestion (a "did you mean"
// hint can also point at a builtin the program never declares). The two lists must agree;
// semaIsBuiltinType stays the spelling the checks read.
fun semaBuiltinTypeNames(): List<Str> {
    return listOf<Str>(
        "Int", "Int8", "Int16", "Int32", "Int64", "Float32", "Float64", "Char",
        "Str", "Bool", "Unit", "List", "Array", "RawArray", "Dictionary", "SmallVector", "PList"
    )
}

// The bare calls the emitter spells itself, by name (`IlPrintCall.kt`'s `simse_println`):
// `print` and `println` have no Simse declaration to collect, so the unknown-function
// check must not fire on them.
fun semaIsBuiltinCall(name: *Str): Bool {
    return name == "print" || name == "println"
}

fun semaBuiltinGenericArity(name: *Str): Int {
    when (name) {
        "List", "Array", "RawArray", "PList" -> {
            return 1
        }

        "Dictionary", "SmallVector" -> {
            return 2
        }
    }
    return -1
}

// A handle: `&T`, `*T`, or the `PList<T>` alias of `&List<T>`. The extractor spells
// the same rule as `ilIsHandleType`, the emitter as `Emitter.isHandleType`.
fun semaIsHandleType(typeNode: *AstXmlNode): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind == AstNodeCategory.TypeReference || kind == AstNodeCategory.TypePointer) {
        return true
    }
    return kind == AstNodeCategory.TypeGeneric
            && xmlAttr(typeNode, AstNodeAttributeKind.Name) == "PList"
}

// A *view*: `Span<T>` (`StrView` is its `Span<Char>` alias, src/rtl/StrView.kt), which
// owns no storage, so the C++ has no conversion from an owned value (`checkViewArgument`).
fun semaIsSpanType(node: *AstXmlNode): Bool {
    return xmlKind(node) == AstNodeCategory.TypeGeneric
            && xmlAttr(node, AstNodeAttributeKind.Name) == "Span"
}

// An owned value a view cannot be handed as it stands: `Str` or `List<T>`, after
// unwrapping handles (`*Str` names the same owned storage).
fun semaIsOwnedViewSource(actual: *AstXmlNode): Bool {
    var base: *AstXmlNode = actual
    var guard: Int = 0
    while (guard < 64) {
        guard++
        val kind: AstNodeCategory = xmlKind(base)
        if (kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference) {
            val inner: *AstXmlNode = xmlChildPtr(base, AstNodeKind.Inner)
            if (xmlIsEmpty(inner)) {
                return false
            }
            base = inner
            continue
        }
        if (kind == AstNodeCategory.TypeGeneric
            && xmlAttr(base, AstNodeAttributeKind.Name) == "PList"
        ) {
            val args: List<AstXmlNode> = xmlChildren(base, AstNodeKind.TypeArg)
            if (args.size() == 0) {
                return false
            }
            base = * args [0]
            continue
        }
        break
    }
    if (xmlKind(base) == AstNodeCategory.TypeNamed
        && xmlAttr(base, AstNodeAttributeKind.Name) == "Str"
    ) {
        return true
    }
    return xmlKind(base) == AstNodeCategory.TypeGeneric
            && xmlAttr(base, AstNodeAttributeKind.Name) == "List"
}

// Structural unification of an extension receiver pattern against the actual type;
// references/pointers on the actual side are auto-dereferenced.
fun semaUnifyReceiver(pattern: *AstXmlNode, actual: *AstXmlNode, typeParams: *List<Str>): Bool {
    var actualPtr: *AstXmlNode = actual
    val pk: AstNodeCategory = xmlKind(pattern)
    if (pk != AstNodeCategory.TypeReference && pk != AstNodeCategory.TypePointer) {
        while ((xmlKind(actualPtr) == AstNodeCategory.TypeReference || xmlKind(actualPtr) == AstNodeCategory.TypePointer)
            && !xmlIsEmpty(xmlChildPtr(actualPtr, AstNodeKind.Inner))
        ) {
            actualPtr = xmlChildPtr(actualPtr, AstNodeKind.Inner)
        }
    }
    val ak: AstNodeCategory = xmlKind(actualPtr)
    when (pk) {
        AstNodeCategory.TypeIntLit -> {
            return ak == AstNodeCategory.TypeIntLit && xmlAttr(actualPtr, AstNodeAttributeKind.Text) == xmlAttr(
                pattern,
                AstNodeAttributeKind.Text
            )
        }

        AstNodeCategory.TypeNamed -> {
            if (xmlIsTypeParam(xmlAttr(pattern, AstNodeAttributeKind.Name), typeParams)) {
                return true
            }
            return ak == AstNodeCategory.TypeNamed && xmlAttr(actualPtr, AstNodeAttributeKind.Name) == xmlAttr(
                pattern,
                AstNodeAttributeKind.Name
            )
        }

        AstNodeCategory.TypeGeneric -> {
            if (xmlIsTypeParam(xmlAttr(pattern, AstNodeAttributeKind.Name), typeParams)) {
                return true
            }
            if (ak != AstNodeCategory.TypeGeneric || xmlAttr(actualPtr, AstNodeAttributeKind.Name) != xmlAttr(
                    pattern,
                    AstNodeAttributeKind.Name
                )
            ) {
                return false
            }
            val patternArgs: List<AstXmlNode> = xmlChildren(pattern, AstNodeKind.TypeArg)
            val actualArgs: List<AstXmlNode> = xmlChildren(actualPtr, AstNodeKind.TypeArg)
            if (patternArgs.size() != actualArgs.size()) {
                return false
            }
            var i: Int = 0
            while (i < patternArgs.size()) {
                if (!semaUnifyReceiver(patternArgs[i], actualArgs[i], typeParams)) {
                    return false
                }
                i++
            }
            return true
        }

        AstNodeCategory.TypeReference -> {
            if (ak == AstNodeCategory.TypeReference && !xmlIsEmpty(xmlChildPtr(actualPtr, AstNodeKind.Inner))
                && !xmlIsEmpty(xmlChildPtr(pattern, AstNodeKind.Inner))
            ) {
                return semaUnifyReceiver(
                    xmlChildPtr(pattern, AstNodeKind.Inner),
                    xmlChildPtr(actualPtr, AstNodeKind.Inner),
                    typeParams
                )
            }
            return false
        }

        AstNodeCategory.TypePointer -> {
            if (ak == AstNodeCategory.TypePointer && !xmlIsEmpty(xmlChildPtr(actualPtr, AstNodeKind.Inner))
                && !xmlIsEmpty(xmlChildPtr(pattern, AstNodeKind.Inner))
            ) {
                return semaUnifyReceiver(
                    xmlChildPtr(pattern, AstNodeKind.Inner),
                    xmlChildPtr(actualPtr, AstNodeKind.Inner),
                    typeParams
                )
            }
            return false
        }
    }
    return false
}

// Whether a declaration is the machine a `for` desugaring made (`_sm_for1`,
// ParserStmt.parseFor): the template's own fact on the node, not the name's spelling.
fun semaIsForMachine(decl: *AstXmlNode): Bool {
    return xmlAttr(decl, AstNodeAttributeKind.ForTemplate) == "machine"
}

// The element a machine's type hands out - the `Inner` of its `..T`, read through a handle
// (`&M`, `*M` as a binding's type) - as a value type. Empty when `typeNode` names no
// machine: what a read of the machine's `current` typed, for the slot its step fills.
fun semaMachineElement(typeNode: AstXmlNode): AstXmlNode {
    val machine: AstXmlNode = semPointee(typeNode)
    if (xmlKind(machine) != AstNodeCategory.TypeYield) {
        return xmlEmptyNode()
    }
    val inner: AstXmlNode = xmlChild(machine, AstNodeKind.Inner)
    if (xmlIsEmpty(inner)) {
        return xmlEmptyNode()
    }
    return semReRole(inner, AstNodeKind.Type)
}

// The schema's spelling of a type node ("List<Int>", "*Str", "(Int) -> Bool"), for
// diagnostics that have to name one.
fun semaTypeText(node: *AstXmlNode): Str {
    val kind: AstNodeCategory = xmlKind(node)
    when (kind) {
        AstNodeCategory.TypeIntLit -> {
            return xmlAttr(node, AstNodeAttributeKind.Text)
        }

        AstNodeCategory.TypeNamed -> {
            return xmlAttr(node, AstNodeAttributeKind.Name)
        }

        AstNodeCategory.TypeGeneric -> {
            val nameText: Str = xmlAttr(node, AstNodeAttributeKind.Name)
            val argsText: Str = semaTypeTextList(xmlChildren(node, AstNodeKind.TypeArg))
            return `@nameText<@argsText>`
        }

        AstNodeCategory.TypeReference -> {
            return "&" + semaTypeText(xmlChildPtr(node, AstNodeKind.Inner))
        }

        AstNodeCategory.TypePointer -> {
            if (xmlIsRawPtrType(node)) {
                return "RawPtr"
            }
            return "*" + semaTypeText(xmlChildPtr(node, AstNodeKind.Inner))
        }

        AstNodeCategory.TypeFunction -> {
            val paramsText: Str = semaTypeTextList(xmlChildren(node, AstNodeKind.ParamType))
            val retText: Str = semaTypeText(xmlChildPtr(node, AstNodeKind.ReturnType))
            return `(@paramsText) -> @retText`
        }
    }
    return "?"
}

fun semaTypeTextList(types: *List<AstXmlNode>): Str {
    var out: Str
    val count: Int = types.size()
    if (count == 0) {
        return out
    }
    // Parts are rendered first so the buffer can be reserved once: `out + part` copies.
    var parts: List<Str> = List<Str>()
    var len: Int = 2 * (count - 1)
    var i: Int = 0
    while (i < count) {
        val text: Str = semaTypeText(types[i])
        len += text.size()
        parts.append(text)
        i++
    }
    out.reserve(len)
    i = 0
    while (i < count) {
        if (i > 0) {
            out.appendStr(", ")
        }
        out.appendStr(parts[i])
        i++
    }
    return out
}

// One participating file and its parsed Module; the Module carries the package that
// namespaces its declarations. `prelude` marks a file the implicit `rtl` surface came from.
data class SemaInput(
    var fileName: Str,

    var module: AstXmlNode,

    var prelude: Bool
)

data class Analyzer(
    var inputs: List<SemaInput>,

    var file: Str,
    var types: Dictionary<Str, AstXmlNode>,
    var functions: Dictionary<Str, List<AstXmlNode>>,
    var globalTypes: Dictionary<Str, AstXmlNode>,
    var globalFunctions: Dictionary<Str, List<AstXmlNode>>,
    var globalStatics: Dictionary<Str, AstXmlNode>,
    var packageDecls: Dictionary<Str, List<AstXmlNode>>,

// The `protocol` declarations, by protocol name (specs/declarations.md, "Protocols"):
// collected once for the whole compilation, like the `unInit` types, because a constraint
// (`when T: Printable`) may name one from any module. A protocol's *method* name is its
// node's `Name` attribute; the `Protocol` attribute is the protocol's own name.
    var globalProtocols: Dictionary<Str, AstXmlNode>,
    var declaredPackages: List<Str>,

// The `when` constraints of the function being analyzed (`T` -> its protocols): what a
// call inside its body may rely on when it passes the function's own type parameter on to
// another constrained call. Empty outside a function body.
    var currentConstraints: Dictionary<Str, List<Str>>,
    var scopes: List<Dictionary<Str, ValueBinding>>,
    var typeScopes: List<List<Str>>,
    var loopDepth: Int,
    var diags: List<Str>,

// The class a method body is analyzed inside, so `this.field` has a type: the `for` rewrite
// resolves an iterated *field* (`this.functions`) like any other receiver. Empty outside a
// data class's methods.
    var classType: AstXmlNode,

// The program facts the type oracle reads (`semTypeOfExpr`), built by `buildVisible` from
// the same visible types and functions the checker resolves against - one per file, since
// that is what `buildVisible` rebuilds (`impl_specs/linear-form-plan.md`, step 7).
    var oracleFacts: SemFacts,

// The checker's scopes flattened into the oracle's frame, kept between questions: rebuilt
// only after a scope moved or a binding was declared (`oracleType`).
    var oracleNames: Dictionary<Str, AstXmlNode>,
    var oracleNamesStale: Bool,

// Where a local is visible (`SemaLocals.kt`): every local the body being walked declares
// (`bodyLocals`, collected when the walk begins), those of them the walk has not reached
// (`laterLocals`, a count), and those whose block has ended (`deadLocals`). `bodyDepth` is
// the body walks in progress; a lambda's inside a function's shares the function's tables.
    var bodyLocals: Dictionary<Str, Bool>,
    var laterLocals: Dictionary<Str, Int>,
    var deadLocals: Dictionary<Str, Bool>,
    var bodyDepth: Int
) {
}


fun newAnalyzer(inputs: *List<SemaInput>): Analyzer {
    return Analyzer(
        inputs,
        "",
        Dictionary<Str, AstXmlNode>(),
        Dictionary<Str, List<AstXmlNode>>(),
        Dictionary<Str, AstXmlNode>(),
        Dictionary<Str, List<AstXmlNode>>(),
        Dictionary<Str, AstXmlNode>(),
        Dictionary<Str, List<AstXmlNode>>(),
        Dictionary<Str, AstXmlNode>(),
        List<Str>(),
        Dictionary<Str, List<Str>>(),
        List<Dictionary<Str, ValueBinding>>(),
        List<List<Str>>(),
        0,
        List<Str>(),
        xmlEmptyNode(),
        semNewFacts(),
        Dictionary<Str, AstXmlNode>(),
        true,
        Dictionary<Str, Bool>(),
        Dictionary<Str, Int>(),
        Dictionary<Str, Bool>(),
        0
    )
}

// Analyzes the whole compilation and returns "<fileName>:<line>:<col>: <message>"
// diagnostics; an empty list means clean.
fun analyze(inputs: *List<SemaInput>): List<Str> {
    var analyzer: Analyzer = newAnalyzer(inputs)
    analyzer.run()
    return analyzer.diags
}
