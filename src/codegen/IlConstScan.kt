// IlConstScan.kt
//
// The constant-globals analysis on the form (`linear/ConstGlobals.kt`): the candidates are
// the module-level declarations; whether one stays constant is read off the ops of every
// body the program emits (`ilConstScanUnit`). Every body is lowered here, before the
// optimizer's constant fold first runs (`ConstIl.kt`), so the table it reads is whole; what
// the lowerer makes of each plain body and destructor is kept in `Emitter.ilHeldUnits` and
// handed to the body's own emission (`emitSyntaxAt`), so no body is lowered twice - except a
// suspending one, which the scan lowers as the plain body it is written as and `ilScanTasks`
// lowers again as the task it becomes, the coloring having read the calls in between.

package codegen

import compiler

import common
import linear
import sema

// One body lowered for the scan: whether its unit is kept for emission too (a plain body or
// a destructor), and the unit itself.
data class IlScanBody(
    var cacheable: Bool,
    var unit: IlUnit
)

// The unit the emission path would lower for `fn`, lowered for the scan only. A task and a
// machine keep their whole lowering in `ilHeldTasks`/`ilHeldMachines`, keyed by the
// function's index, for the emission passes (`emitTask`, `emitYieldable`).
fun Emitter.ilLowerForScan(index: Int, fn: *CgFn, decl: *AstXmlNode, facts: *SemFacts): IlScanBody {
    if (!xmlIsEmpty(fn.receiver) && fn.name == "unInit") {
        val className: Str = this.outerTypeName(fn.receiver)
        if (className == "") {
            return IlScanBody(false, ilEmptyUnit())
        }
        val classPtr: *AstXmlNode = this.types.getPtr(className)
        if (classPtr == null) {
            return IlScanBody(false, ilEmptyUnit())
        }
        val classDecl: AstXmlNode = *classPtr
        val emittedName: Str = this.qualify(this.typePackage(className), className)
        var qualified: Str = emittedName
        if (fn.templateParams.size() > 0) {
            val cgJoinText: Str = cgJoin(fn.templateParams, ", ")
            qualified = `@emittedName<@cgJoinText>`
        }
        val dtorSignature: Str = `@qualified::~@emittedName()`
        val reserved: List<Str> = this.cgReservedNames(decl, true, false)
        val body: List<AstXmlNode> = xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt)
        val info: IlFunction = this.ilDestructorFor(fn, decl, classDecl, dtorSignature, emittedName, facts, *ilNoTypes)
        return IlScanBody(true, ilLowerUnit(*info, *body, fn.file, *reserved))
    }
    // A suspending body is lowered as the plain body it is written as, like every other: the
    // coloring reads the calls this lowering resolves (`collectAsync`), and the suspending
    // bodies are lowered again as tasks after the scan (`ilScanTasks`).
    val returnNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.ReturnType)
    val yielding: Bool = !xmlIsEmpty(returnNode) && xmlKind(returnNode) == AstNodeCategory.TypeYield
    if (yielding) {
        val made: IlMachineMade = this.ilLowerYieldable(fn, decl, this.yieldClassName(fn), facts)
        if (!this.failed && index >= 0) {
            this.ilHeldMachines.insert(index, made)
        }
        return IlScanBody(false, made.unit)
    }
    val isMain: Bool = xmlIsEmpty(fn.receiver) && fn.name == "main"
    val mainArgs: Bool = isMain && cgIsMainArgs(decl)
    val params0: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    if (isMain && params0.size() > 0 && !mainArgs) {
        return IlScanBody(false, ilEmptyUnit())
    }
    val body: List<AstXmlNode> = xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt)
    val reserved: List<Str> = this.cgReservedNames(decl, !xmlIsEmpty(fn.receiver), mainArgs)
    val info: IlFunction = this.ilFunctionFor(fn, decl, facts, *ilNoTypes)
    return IlScanBody(true, ilLowerUnit(*info, *body, fn.file, *reserved))
}

// The suspending bodies as the tasks they become: `collectAsync` has colored them, over the
// bodies the scan lowered. The filter is `ilConstScanFunction`'s and so is its hold on the
// failure state - a body the task lowering refuses is reported where the emission lowers it
// again. A task's unit is not its plain body's: the entry the scan held is given up, and the
// task's whole lowering stands in `ilHeldTasks` under the same index.
fun Emitter.ilScanTasks(facts: *SemFacts): Unit {
    if (this.asyncColoredAt.size() == 0) {
        return
    }
    var i: Int = 0
    while (i < this.ilHeldUnits.size() && i < this.functions.size()) {
        val fn: *CgFn = *this.functions[i]
        val index: Int = i
        i++
        if (fn.isNative || !fn.hasBody || !this.ilHeldUnits[index].ready) {
            continue
        }
        if (!this.asyncLowersAsTask(index)) {
            continue
        }
        val decl: *AstXmlNode = *fn.decl
        val savedFailed: Bool = this.failed
        val savedError: Str = this.error
        val savedRefusal: Str = this.ilRefusalError
        val savedLine: Int = this.ilAtLine
        val savedCol: Int = this.ilAtCol
        this.failed = false
        this.error = ""
        this.ilRefusalError = ""
        diagStageStart()
        val lowered: CgTaskLowered = this.lowerTask(fn, decl, facts)
        diagStageEnd(CompileStage.Extract)
        val ok: Bool = !this.failed
        this.failed = savedFailed
        this.error = savedError
        this.ilRefusalError = savedRefusal
        this.ilAtLine = savedLine
        this.ilAtCol = savedCol
        if (ok) {
            this.ilHeldTasks.insert(index, lowered)
        }
        this.ilHeldUnits[index] = IlHeldUnit(ilEmptyUnit(), false)
    }
}

// One function's contribution to the scan; a body its lowerer refuses is skipped - the
// real emission reports it, in the order it always did.
fun Emitter.ilConstScanFunction(index: Int, fn: *CgFn, facts: *SemFacts): Unit {
    if (fn.isNative || !fn.hasBody) {
        return
    }
    if (fn.prelude && !this.reachesPreludeBody(fn)) {
        return
    }
    val decl: *AstXmlNode = *fn.decl
    if (xmlAttr(decl, AstNodeAttributeKind.IsUnionGenerated) == "true") {
        return
    }
    val savedFailed: Bool = this.failed
    val savedError: Str = this.error
    val savedRefusal: Str = this.ilRefusalError
    val savedLine: Int = this.ilAtLine
    val savedCol: Int = this.ilAtCol
    this.failed = false
    this.error = ""
    this.ilRefusalError = ""
    diagStageStart()
    val lowered: IlScanBody = this.ilLowerForScan(index, fn, decl, facts)
    diagStageEnd(CompileStage.Extract)
    val ok: Bool = !this.failed
    this.failed = savedFailed
    this.error = savedError
    this.ilRefusalError = savedRefusal
    this.ilAtLine = savedLine
    this.ilAtCol = savedCol
    if (!ok) {
        return
    }
    ilConstScanUnit(*lowered.unit, true)
    if (lowered.cacheable && index >= 0 && index < this.ilHeldUnits.size()) {
        this.ilHeldUnits[index] = IlHeldUnit(lowered.unit, true)
    }
}

// One file's static initializers as the init body lowers them; its own top-level
// `SetStatic`s are the initializations, not writes to a constant.
fun Emitter.ilConstScanStaticsGroup(
    stmts: *List<AstXmlNode>, file: Str, at: *AstXmlNode, facts: *SemFacts
): Unit {
    var decl: AstXmlNode =
        AstXmlNode(AstNodeKind.Function, AstNodeCategory.Function, List<AstNodeAttribute>(), Array<AstXmlNode>())
    decl.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Line, xmlLine(at).toString()))
    decl.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Column, xmlColumn(at).toString()))
    decl.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, cgStaticInitSymbol))
    var fn: CgFn = CgFn(
        decl, xmlEmptyNode(), file, List<Str>(), false, "", false,
        cgStaticInitSymbol, false, true, false, 0, ""
    )
    val reserved: List<Str> = this.cgReservedNames(*decl, false, false)
    val info: IlFunction = this.ilFunctionFor(*fn, *decl, facts, *ilNoTypes)
    diagStageStart()
    val unit: IlUnit = ilLowerUnit(*info, *stmts, file, *reserved)
    diagStageEnd(CompileStage.Extract)
    ilConstScanUnit(*unit, false)
    this.ilHeldStatics.append(IlHeldUnit(unit, true))
}

fun Emitter.ilConstScanStatics(facts: *SemFacts): Unit {
    var group: List<AstXmlNode> = List<AstXmlNode>()
    var groupFile: Str = ""
    var groupAt: *AstXmlNode = * xmlMissingNode
    for (*entry in this.statics) {
        // The same filter `emitStaticInit` makes: an unreached prelude static is no body the
        // program emits, and its groups line up with the emission's.
        if (entry.prelude && !this.staticReached(entry)) {
            continue
        }
        val init: *AstXmlNode = xmlChildPtr(entry.decl, AstNodeKind.Init)
        if (xmlIsEmpty(init)) {
            continue
        }
        if (group.size() > 0 && entry.file != groupFile) {
            this.ilConstScanStaticsGroup(*group, groupFile, groupAt, facts)
            group = List<AstXmlNode>()
        }
        if (group.size() == 0) {
            groupFile = entry.file
            groupAt = init
        }
        group.append(cgStaticInitStmt(entry, init))
    }
    if (group.size() > 0) {
        this.ilConstScanStaticsGroup(*group, groupFile, groupAt, facts)
    }
}

// The whole scan: every emitted body's ops, lowered once and kept where the body can be
// emitted from the same form (`ilHeldUnits`).
fun Emitter.ilConstScanForm(facts: *SemFacts): Unit {
    this.ilHeldUnits = List<IlHeldUnit>()
    this.ilHeldStatics = List<IlHeldUnit>()
    this.ilHeldTasks = Dictionary<Int, CgTaskLowered>()
    this.ilHeldMachines = Dictionary<Int, IlMachineMade>()
    var units: Int = 0
    while (units < this.functions.size()) {
        this.ilHeldUnits.append(IlHeldUnit(ilEmptyUnit(), false))
        units++
    }
    var i: Int = 0
    while (i < this.functions.size()) {
        val fn: *CgFn = *this.functions[i]
        this.ilConstScanFunction(i, fn, facts)
        i++
    }
    this.ilConstScanStatics(facts)
    ilConstGlobalsBuild()
}
