// IlCodeGen.kt
//
// The instruction-list backend: the IL's own types and the walks that turn a body's
// instruction list into C++ text (`emitBodyAt`). The IL is the only codegen, and an
// instruction it cannot spell is a hard error, never a fallback (impl_specs/linear-il.md).
// The walks are `Emitter` extension functions: a split file cannot reopen the class.

package codegen
import compiler

import sema
import common
import io
import linear
import profiling

data class IlFrame(
    // Keyed by *slot index*, not name: two scopes may declare the same name.
    var defOp: Dictionary<Int, Int>,

    var defineCount: Dictionary<Int, Int>,
    var useCount: Dictionary<Int, Int>,
// Keyed by slot: whether a *typed* single-use temporary is inlined at its use. Decided
// once per body when the counts are complete (`ilDecideTypedFolds`), because the answer
// looks at the ops between the definition and the use.
    var typedFold: Dictionary<Int, Bool>,
// Keyed by slot: a single-use temporary that stays a named slot because, inlined, it would
// stand deeper in one expression than the spelling rebuilds (`ilDecideTypedFolds`).
    var deepNamed: Dictionary<Int, Bool>
)

// A jump crossing a declaration needs a scope: a `goto` may not skip an initialization
// ([stmt.dcl]/3, MSVC C2362). `end` is the label it lands on, `lastJump` the last jump.
data class IlCrossing(
    var end: Int,

    var lastJump: Int
)

// One open block, and the label it ends before.
data class IlScope(
    var start: Int,

    var end: Int
)

// The text one body's instructions spell, or why they could not be spelled.
data class IlText(
    var ok: Bool,

    var text: Str,
    var reason: Str
)

// `--showLinearRepresentation`: the IL of the body the emitter is about to read, on
// stderr (impl_specs/linear-il.md). A body the parser wrote, lowered as `emitSyntaxAt`
// lowers it; `reserved` is what that takes.
fun Emitter.dumpIl(fn: *CgFn, decl: *AstXmlNode, body: *List<AstXmlNode>, facts: *SemFacts, reserved: *List<Str>): Unit {
    if (!ilShow()) {
        return
    }
    this.dumpSyntaxUnit(this.ilFunctionFor(fn, decl, facts, *ilNoTypes), body, fn.file, reserved)
}

// The same for a body in the label form whose function record the caller built - a task's
// `run`, a machine's method (src/codegen/CgTask.kt, IlMachine.kt). Every body goes through
// `emitUnit`, and every body is dumped: a flattened one too, where a pass that reads loops
// (the for-walk, the span binding) meets its hardest shapes.
fun Emitter.dumpIlUnit(info: *IlFunction, body: *List<AstXmlNode>, file: *Str): Unit {
    if (!ilShow()) {
        return
    }
    var unit: IlUnit = ilExtractUnit(info, body, file)
    this.dumpUnit(*unit, info.facts)
}

// The same for a body the parser wrote.
fun Emitter.dumpSyntaxUnit(
    info: *IlFunction, body: *List<AstXmlNode>, file: *Str, reserved: *List<Str>
): Unit {
    if (!ilShow()) {
        return
    }
    var unit: IlUnit = ilLowerUnit(info, body, file, reserved)
    this.dumpUnit(*unit, info.facts)
}

// The dump shows the IL the emitter is about to read, so the optimizer, the fusion, the
// reuse and the local merge run here too, in the emitter's order.
fun Emitter.dumpUnit(unit: *IlUnit, facts: *SemFacts): Unit {
    ilOptimizeUnit(unit)
    this.ilFuseConcatUnit(unit)
    ilPromoteRefsUnit(unit, facts, *this.freshHandles)
    ilReuseUnit(unit, *this.pureCallees)
    ilMergeSlotsUnit(unit)
    val text: Str = printIlUnit(unit)
    // `eprintln` adds a newline the dump already ends with: drop that byte.
    if (text.size() > 0) {
        eprintln(text.substr(0, text.size() - 1))
    }
}

fun Emitter.ilFunctionFor(
    fn: *CgFn, decl: *AstXmlNode, facts: *SemFacts,
    inferred: *Dictionary<Str, AstXmlNode>
): IlFunction {
    var symbol: Str = this.qualify(fn.packageName, xmlAttr(decl, AstNodeAttributeKind.Name))
    if (xmlIsEmpty(fn.receiver) && xmlAttr(decl, AstNodeAttributeKind.Name) == "main") {
        symbol = "main"
    }
    var info: IlFunction = IlFunction(
        decl, fn.receiver, symbol,
        Dictionary<Str, Str>(), xmlEmptyNode(), List<Str>(), List<AstXmlNode>(),
        "", Dictionary<Str, Bool>(), Dictionary<Str, AstXmlNode>(),
        facts, fn.templateParams, inferred,
        Dictionary<Str, Bool>(), Dictionary<Str, Str>()
    )
    // The declared parameters, named and typed: the extractor's read-through rules read
    // them (a handle-typed one is its pointee for a compound assignment, the short
    // spelling of `*p += x` - `assignCompound`).
    val params: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    for (*param in params) {
        val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (xmlIsEmpty(paramType)) {
            continue
        }
        info.paramNames.append(xmlAttr(param, AstNodeAttributeKind.Name))
        info.paramTypes.append(*paramType)
        // A handle-typed parameter whose *pointee* matches a `plusAssign` declaration:
        // `p += x` on it lowers to that in-place call (`assignCompound`'s handle arm),
        // so the decision is made here, where the natives table lives.
        val paramKind: AstNodeCategory = xmlKind(paramType)
        if (paramKind == AstNodeCategory.TypePointer || paramKind == AstNodeCategory.TypeReference) {
            val pointee: *AstXmlNode = xmlChildPtr(paramType, AstNodeKind.Inner)
            if (xmlIsEmpty(pointee)) {
                continue
            }
            val extsPA: *List<CgNativeExt> = this.nativeExtensions.getPtr("plusAssign")
            if (extsPA == null) {
                continue
            }
            for ((*ext, extAt) in extsPA) {
                if (xmlIsEmpty(ext.receiver) || ext.argCount != 1) {
                    continue
                }
                if (this.unifyType(this.resolveAlias(*ext.receiver), *pointee, ext.typeParams)) {
                    info.plusAssignParams.insert(xmlAttr(param, AstNodeAttributeKind.Name), true)
                    break
                }
            }
        }
    }
    for (*entry in this.statics) {
        val typeNode: *AstXmlNode = xmlChildPtr(entry.decl, AstNodeKind.Type)
        if (!xmlIsEmpty(typeNode)) {
            info.statics.insert(
                xmlAttr(entry.decl, AstNodeAttributeKind.Name),
                ilTypeText(typeNode)
            )
        }
    }
    return info
}

// The extractor's view of a destructor body: like a machine method's, there is no `self`
// parameter - `this` is C++'s - so the class travels as `closureSymbol`/`selfDecl` and the
// frame's receiver slot is what `this` names. The receiver the *type rules* read it as is
// the class under the name the program declares it (`receiver`): `closureSymbol` is the
// emitted name (`ns1_Box`), which names no type the rules know, and a body lowered from
// the syntax asks them what `this.field` is - as a label-form body's types were proved
// before the extraction (`stress/uninit`: the destructor's concatenation fused).
fun Emitter.ilDestructorFor(
    fn: *CgFn, decl: *AstXmlNode, classDecl: AstXmlNode, symbol: Str, className: Str,
    facts: *SemFacts, inferred: *Dictionary<Str, AstXmlNode>
): IlFunction {
    var info: IlFunction = IlFunction(
        decl, ilNamedTypeNode(xmlAttr(classDecl, AstNodeAttributeKind.Name)), symbol,
        Dictionary<Str, Str>(), classDecl, List<Str>(), List<AstXmlNode>(),
        className, Dictionary<Str, Bool>(), Dictionary<Str, AstXmlNode>(),
        facts, fn.templateParams, inferred,
        Dictionary<Str, Bool>(), Dictionary<Str, Str>()
    )
    for (*entry in this.statics) {
        val typeNode: *AstXmlNode = xmlChildPtr(entry.decl, AstNodeKind.Type)
        if (!xmlIsEmpty(typeNode)) {
            info.statics.insert(
                xmlAttr(entry.decl, AstNodeAttributeKind.Name),
                ilTypeText(typeNode)
            )
        }
    }
    return info
}

