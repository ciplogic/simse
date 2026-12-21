// CgEmitFn.kt
//
// Emitting bodies: `emitFunctions`/`emitFunction`, the frame's scope and receiver, the
// emitted-type set, and `unInit` (the destructor). Extension methods on `Emitter`
// (Codegen.kt).

package codegen

import compiler

import sema
import common
import linear
import optimizations
import profiling
import resources


fun Emitter.emitFunctions(prototypeOnly: Bool, facts: *SemFacts): Unit {
    if (prototypeOnly) {
        // The pass's struct order (`structWaits`): the machine classes, by name.
        this.collectMachineClasses()
    }
    var i: Int = 0
    while (i < this.functions.size()) {
        // A prelude body is emitted only when the program reaches it
        // (`reachesPreludeBody`), so it costs a program only what it uses.
        val fn: *CgFn = *this.functions[i]
        if (fn.prelude && !this.reachesPreludeBody(fn)) {
            i++
            continue
        }
        this.curFile = fn.file
        this.curPrelude = fn.prelude
        this.structAt = i
        // The planning stage's replay (`replayPlanned`, CgReach.kt): with the walk on a
        // definition was written into a capture before the types were decided. Its writes
        // are performed here, where the definition pass stands, in place of emitting it again.
        var planned: Bool = false
        if (!prototypeOnly && i < this.planBodies.size()) {
            planned = this.planBodies[i].size() > 0
        }
        i++
        if (planned) {
            this.replayPlanned(i - 1)
        } else {
            this.emitFunction(fn, prototypeOnly, facts)
        }
        if (this.failed) {
            return
        }
        if (prototypeOnly) {
            // A struct that waited for a machine just written goes next.
            this.emitWaitingStructs(facts)
            if (this.failed) {
                return
            }
        }
    }
    if (prototypeOnly) {
        // What waits still names a machine this pass never writes. Written here, in function
        // order, as it stands: C++ refuses it by name, as it would have at its own place.
        this.structsFinal = true
        while (this.waitingStructs.size() > 0) {
            this.emitWaitingStruct(0, facts)
            if (this.failed) {
                return
            }
        }
    }
}

// The machine classes the prototype pass writes (`yieldClassName`), by name: what a
// struct's fields are read against (`holdsUnwrittenMachine`).
fun Emitter.collectMachineClasses(): Unit {
    var i: Int = 0
    while (i < this.functions.size()) {
        val fn: *CgFn = *this.functions[i]
        if (!fn.isNative && semMachineYielder(fn.decl)) {
            this.machineClasses.insert(this.yieldClassName(fn), true)
        }
        i++
    }
}

// The C++ class of the machine a yielding function lowers to: its own name, prefixed with
// the receiver's outer type for an extension (`machineName`), qualified by the package, and
// with the suffix that tells same-named declarations apart (`semMachineParamSuffix`). For a
// generic function the class is a template, and this is its name without the parameters.
fun Emitter.yieldClassName(fn: *CgFn): Str {
    return this.qualify(fn.packageName, this.machineName(fn.decl)) + "_yieldable" + fn.machineSuffix
}

// Whether a struct's field type names, by value, a machine class this pass writes and has
// not written yet - through an argument too (`List<..Int>` holds it). Through a pointer or
// a reference nothing below has to be complete. A class no function of the pass writes is
// not this order's to place.
fun Emitter.holdsUnwrittenMachine(typeNode: *AstXmlNode): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference) {
        return false
    }
    if (kind == AstNodeCategory.TypeYield) {
        val className: Str =
            this.qualify(xmlAttr(typeNode, AstNodeAttributeKind.Package), xmlAttr(typeNode, AstNodeAttributeKind.Name))
        if (this.machineClasses.has(className) && !this.emittedYieldables.has(className)) {
            return true
        }
    }
    for (*child in typeNode.Children) {
        if (this.holdsUnwrittenMachine(child)) {
            return true
        }
    }
    return false
}

// Called where a struct is about to be written on the prototype pass, with whether any of
// its fields holds an unwritten machine (`holdsUnwrittenMachine`). True - and the function
// has joined the waiting list - when it waits: the struct goes after that machine, and is
// written by `emitWaitingStructs` once the function that makes the machine has been written.
// A machine written already does not wait, so a program whose structs stand in their
// dependencies' order is emitted exactly as it stands. At the pass's end nothing waits.
fun Emitter.structWaits(className: *Str, waits: Bool): Bool {
    if (!waits || this.structsFinal) {
        return false
    }
    this.structWaiting = true
    var known: Bool = false
    for (at in this.waitingStructs) {
        if (at == this.structAt) {
            known = true
        }
    }
    if (!known) {
        this.waitingStructs.append(this.structAt)
    }
    if (diagOn("codegen")) {
        diagTrace("codegen", `struct @className waits for a machine a later function writes`)
    }
    return true
}

// After each function of the prototype pass: the structs that waited, in function order,
// and again while one is written - it may be the machine another waits for.
fun Emitter.emitWaitingStructs(facts: *SemFacts) {
    var wrote: Bool = true
    while (wrote) {
        wrote = false
        var i: Int = 0
        while (i < this.waitingStructs.size() && !this.failed) {
            if (this.emitWaitingStruct(i, facts)) {
                wrote = true
            } else {
                i++
            }
        }
    }
}

// Writes the `i`-th waiting function - lowered anew, as a task is on each pass. True when
// its struct was written and it left the list; false when it asked to wait again, in its
// place.
fun Emitter.emitWaitingStruct(i: Int, facts: *SemFacts): Bool {
    val at: Int = this.waitingStructs[i]
    val fn: *CgFn = *this.functions[at]
    this.curFile = fn.file
    this.curPrelude = fn.prelude
    this.structAt = at
    this.structWaiting = false
    this.emitFunction(fn, true, facts)
    if (this.failed || this.structWaiting) {
        return false
    }
    this.waitingStructs.removeAt(i)
    return true
}

fun Emitter.beginScope(fn: *CgFn, selfK: NameKind, selfTypePtr: *AstXmlNode): Unit {
    this.nameKinds.clear()
    this.localTypes.clear()
    this.selfKind = selfK
    this.selfType = selfTypePtr
    if (!xmlIsEmpty(fn.receiver)) {
        this.nameKinds.insert("self", selfK)
    }
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    for (*param in params) {
        val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (!xmlIsEmpty(paramType)) {
            this.nameKinds.insert(xmlAttr(param, AstNodeAttributeKind.Name), this.kindOf(paramType))
            this.localTypes.insert(xmlAttr(param, AstNodeAttributeKind.Name), paramType)
        }
    }
}

fun Emitter.receiverParam(receiverType: *AstXmlNode): Str {
    val mapped: Str = this.type(receiverType)
    val kind: AstNodeCategory = xmlKind(receiverType)
    if (kind == AstNodeCategory.TypeReference || kind == AstNodeCategory.TypePointer) {
        return mapped + " self"
    }
    return mapped + "* self"
}

// The class name of a machine: the function's own, prefixed with the receiver's outer
// type name for an extension (`List<T>`'s `iter` is `List_iter`), so containers do not
// collide.
fun Emitter.machineName(decl: *AstXmlNode): Str {
    val name: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
    val receiver: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Receiver)
    val outer: Str = this.outerTypeName(receiver)
    if (outer == "") {
        return name
    }
    return `@(outer)_@name`
}

// The outer name of a type, ignoring handles and arguments: `*List<Int>` and `List<Str>`
// are both `List`.
fun Emitter.outerTypeName(typeNode: *AstXmlNode): Str {
    if (xmlIsEmpty(typeNode)) {
        return ""
    }
    var node: AstXmlNode = typeNode
    while (true) {
        val kind: AstNodeCategory = xmlKind(node)
        if (kind != AstNodeCategory.TypeReference && kind != AstNodeCategory.TypePointer) {
            break
        }
        val inner: AstXmlNode = xmlChild(node, AstNodeKind.Inner)
        if (xmlIsEmpty(inner)) {
            break
        }
        node = inner
    }
    val outerKind: AstNodeCategory = xmlKind(node)
    if (outerKind != AstNodeCategory.TypeNamed && outerKind != AstNodeCategory.TypeGeneric) {
        return ""
    }
    return xmlAttr(node, AstNodeAttributeKind.Name)
}

// Every type name in a type node, nesting included: `List<Array<Int>>` names both. The
// roles are the positions a type occupies (`Type` for a declaration's, `Inner` for a
// handle's pointee, ...).
fun Emitter.collectTypeNames(node: *AstXmlNode): Unit {
    val role: AstNodeKind = node.name
    if (role != AstNodeKind.Type && role != AstNodeKind.Inner && role != AstNodeKind.TypeArg
        && role != AstNodeKind.ReturnType && role != AstNodeKind.TargetType
        && role != AstNodeKind.ParamType && role != AstNodeKind.Receiver
    ) {
        return
    }
    val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
    if (name != "") {
        this.referencedTypes.insert(name, true)
        // A prelude typealias names its target: `StrView` *is* `Span<Char>` everywhere, so
        // what the alias reaches is what the target reaches. The prelude operators are the
        // reason this matters - an index site synthesizes its `get` at emission, so no call
        // node exists for the walk to see and only the receiver's *type name* can reach it
        // (`collectProgramNames`'s operator rule). A body that indexes its `StrView`
        // parameter (`fmtStrWith`'s template walk) names the alias, which without this
        // resolution never reached `Span` and left the emitted body calling a `get` nothing
        // declared - a program that indexes a span of its own papered over it by naming
        // `Span` itself.
        val alias: *AstXmlNode = this.types.getPtr(name)
        if (alias != null && alias.name == AstNodeKind.TypeAlias) {
            val target: *AstXmlNode = xmlChildPtr(alias, AstNodeKind.TargetType)
            if (!xmlIsEmpty(target)) {
                this.collectTypeNames(target)
            }
        }
    }
    for (child in node.Children) {
        this.collectTypeNames(child)
    }
}

// The prelude types the program reaches, closed over the field types of the *prelude*
// structs it names: naming AstXmlNode reaches AstNodeAttribute, which reaches
// AstNodeAttributeKind, and so on. A program that never names the compiler AST carries
// none of it; the compiler itself names it everywhere and carries it all. The seed is
// `referencedTypes` - which collectProgramNames closed over the reached prelude bodies,
// and which collectTypeNames filled from the program itself, so the fields of a program
// struct are already here and only the prelude structs need walking.
//
// The pointer form on every walk: a value binds a copy per element.
fun Emitter.computeEmittedTypes(): Dictionary<Str, Bool> {
    var out: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    val seed: List<Str> = this.referencedTypes.keys()
    for (*name in seed) {
        out.insert(*name, true)
    }
    // `Span` is named by the runtime's own sections (`strtable`, `strops`, the print
    // overloads), not only by a program's declarations, so it is emitted for every program -
    // the role the header had. (`StrView`, the alias, has no C++ name: every spelling is
    // emitted as `Span<Char>`.)
    out.insert("Span", true)
    var changed: Bool = true
    while (changed) {
        changed = false
        val names: List<Str> = out.keys()
        for (*name in names) {
            // The merged prelude's declarations carry no package (all of them are bare), so
            // both spellings of "prelude" are walked here.
            val pkg: Str = this.typePackage(name)
            if (pkg != "rtl" && pkg != "") {
                continue
            }
            val decl: *AstXmlNode = this.types.getPtr(*name)
            if (decl == null || decl.name != AstNodeKind.DataClass || this.typeIsRaw(decl)) {
                continue
            }
            // A union class is emitted with its implicit tag enum, which is a declaration of
            // its own: reaching `Opt` has to reach `SmOptTypes` too.
            if (xmlAttr(decl, AstNodeAttributeKind.IsUnionClass) == "true") {
                val tag: Str = unionTagName(*name)
                if (!out.has(tag)) {
                    out.insert(tag, true)
                    changed = true
                }
            }
            for (*field in xmlChildren(decl, AstNodeKind.Field)) {
            val fieldType: *AstXmlNode = xmlChildPtr(field, AstNodeKind.Type)
            if (!xmlIsEmpty(fieldType) && this.gatherTypeNames(fieldType, out)) {
                changed = true
            }
        }
        }
    }
    return out
}

// The type names a type node names, nesting included (List<AstXmlNode> names both), added
// to `out`; true when a name was added that was not there (the closure walks until no
// struct adds one).
fun Emitter.gatherTypeNames(node: *AstXmlNode, out: *Dictionary<Str, Bool>): Bool {
    val role: AstNodeKind = node.name
    if (role != AstNodeKind.Type && role != AstNodeKind.Inner && role != AstNodeKind.TypeArg
        && role != AstNodeKind.ReturnType && role != AstNodeKind.TargetType
        && role != AstNodeKind.ParamType && role != AstNodeKind.Receiver
    ) {
        return false
    }
    var added: Bool = false
    val name: *Str = xmlAttr(node, AstNodeAttributeKind.Name)
    if ( * name != "") {
        val at: Int = out.size()
        out.insert(*name, true)
        if (out.size() != at) {
            added = true
        }
    }
    for (*child in node.Children) {
        if (this.gatherTypeNames(child, out)) {
            added = true
        }
    }
    return added
}

// The names a body's own C++ scope already has, which a hoisted declaration may not
// collide with (`linFinishForEmission`'s `reserved`).
fun Emitter.cgReservedNames(decl: *AstXmlNode, hasSelf: Bool, argv: Bool): List<Str> {
    var names: List<Str> = List<Str>()
    if (hasSelf) {
        names.append("self")
    }
    val params: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    for (*param in params) {
        names.append(xmlAttr(param, AstNodeAttributeKind.Name))
    }
    if (argv) {
        names.append("simse_argIndex")
    }
    return names
}

fun Emitter.emitFunction(fn: *CgFn, prototypeOnly: Bool, facts: *SemFacts): Unit {
    // Read-only here: borrow instead of copying the whole function AST out of the CgFn.
    val decl: *AstXmlNode = *fn.decl
    this.curDecl = * fn.decl
    // Cleared before any early return can leave a previous body's ABI behind: the flag
    // is re-set below when this function is one of the out-parameter ones.
    this.curSretOut = ""
    if (fn.isNative) {
        return
    }
    // A `union class`'s generated member: resolved and called like any method, but its C++
    // is written inline with the struct (`emitUnionClass`), so no prototype or body here.
    if (xmlAttr(decl, AstNodeAttributeKind.IsUnionGenerated) == "true") {
        return
    }
    // `unInit` is the type's destructor, not a callable function: the struct declares
    // `~T()` and the definition is emitted where a body belongs (`emitUninit`).
    if (!xmlIsEmpty(fn.receiver) && fn.name == "unInit") {
        this.emitUninit(fn, decl, facts, prototypeOnly)
        return
    }
    // A suspending function is emitted as the task it lowers to (impl_specs/async.md), not as
    // a function: the coloring pass's set is what says so, and a `@SmGen` leaf's C++ is its
    // own (the file and socket steps). The set is keyed by *name*, and the coloring is
    // name-level within its two spaces: `asyncLowersAsTask` tells a declaration that suspends
    // from one that only shares the colored name with one that does (a prelude extension under
    // a user's `suspend fun at`), which stays the ordinary function it was.
    if (this.asyncLowersAsTask(fn)) {
        if (diagOn("async")) {
            // The name is taken here: `fnNameDiag` is declared further down, after this
            // path has returned, so this line read the empty slot and printed no name.
            // The IL verifier's walk found it (`--verify-il --diagnostics il`).
            val asyncName: Str = fn.name
            diagTrace("async", `fn @asyncName lowers as a task`)
        }
        this.emitTask(fn, decl, prototypeOnly, facts)
        return
    }
    val isMain: Bool = xmlIsEmpty(fn.receiver) && fn.name == "main"
    if (isMain && prototypeOnly) {
        return
    }
    val mainArgs: Bool = isMain && cgIsMainArgs(decl)
    val params0: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    if (isMain && params0.size() > 0 && !mainArgs) {
        this.fail(decl, "unsupported: main with parameters")
        return
    }

    this.setActiveTypeParams(fn.templateParams)
    this.setActiveConstraints(decl)
    // A machine receiver (`fun ..*T.select<T, U>(...)`): the receiver's machine class is
    // the caller's, so the function is a C++ template over it (`_SmIter`) and a machine
    // pattern in the signature spells that parameter (`type`).
    this.machineIter = semMachineReceiver(fn.receiver)
    val tmplParams: List<Str> = this.fnTemplateParams(fn)
    val returnNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.ReturnType)
    // A yielding body is lowered to a state machine and the function to a factory for it
    // (impl_specs/yield.md): the emitted return type is the machine's class, not `..T`;
    // for a generic function the class is a template, so its name carries the parameters.
    val yielding: Bool = !xmlIsEmpty(returnNode) && xmlKind(returnNode) == AstNodeCategory.TypeYield
    val yieldClass: Str = this.yieldClassName(fn)
    var yieldType: Str = yieldClass
    if (yielding && tmplParams.size() > 0) {
        val cgJoinText: Str = cgJoin(tmplParams, ", ")
        yieldType = `@yieldClass<@cgJoinText>`
    }
    var ret: Str = "void"
    if (isMain) {
        ret = "int"
    } else if (yielding) {
        ret = yieldType
    } else if (!xmlIsEmpty(returnNode)) {
        ret = this.type(returnNode)
    }
    if (this.failed) {
        return
    }
    // The out-parameter ABI (`CgCore.kt`'s sret set): a heavy value is returned through a
    // hidden `T* _sm_out`, the body's returns store into it, and a call with a
    // destination writes where the value is going to live - no copy crosses the boundary
    // for any value type, `Str`, a container or a user data class alike.
    val sretThis: Bool = !isMain && !yielding && this.sretFns.has(this.qualify(fn.packageName, fn.name))
    val sretRetText: Str = ret
    if (sretThis) {
        ret = "void"
    }

    var params: List<Str> = List<Str>()
    var hasSelf: Bool = false
    var selfK: NameKind = NameKind.Value
    var selfTypePtr: AstXmlNode = xmlEmptyNode()
    if (!xmlIsEmpty(fn.receiver)) {
        params.append(this.receiverParam(fn.receiver))
        hasSelf = true
        selfK = this.kindOf(fn.receiver)
        selfTypePtr = fn.receiver
        if (this.failed) {
            return
        }
    }
    // The argv form's parameter is built from argc/argv, not passed.
    if (!mainArgs) {
        for (*param in params0) {
            val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
            if (xmlIsEmpty(paramType)) {
                val xmlAttrText: Str = xmlAttr(param, AstNodeAttributeKind.Name)
                this.fail(
                    param,
                    `unsupported: parameter '@xmlAttrText' without a type`
                )
                return
            }
            if (xmlAttr(param, AstNodeAttributeKind.Name) == "this" && !hasSelf) {
                params.append(this.receiverParam(paramType))
                hasSelf = true
                selfK = this.kindOf(paramType)
                selfTypePtr = paramType
            } else {
                val typeText: Str = this.type(paramType)
                val xmlAttrText2: Str = xmlAttr(param, AstNodeAttributeKind.Name)
                params.append(`@typeText @xmlAttrText2`)
            }
            if (this.failed) {
                return
            }
        }
    }
    if (!hasSelf) {
        selfK = NameKind.Value
    }

    // The entry point keeps its unprefixed name; every other function is prefixed.
    var fnName: Str = "main"
    if (!isMain) {
        fnName = this.qualify(fn.packageName, fn.name)
    }
    val cgJoinText2: Str = cgJoin(params, ", ")
    var outParams: List<Str> = params
    if (sretThis) {
        outParams = List<Str>()
        outParams.append(sretRetText + "* _sm_out")
        for (*oneParam in params) {
            outParams.append(oneParam)
        }
    }
    val cgJoinText3: Str = cgJoin(outParams, ", ")
    var signature: Str = `@ret @fnName(@cgJoinText3)`
    if (mainArgs) {
        signature = "int main(int argc, char** argv)"
    }
    val tmpl: Str = this.templateClause(tmplParams)
    if (yielding) {
        // The machine plus the factory, nothing else: the source body *is* the machine.
        this.emitYieldable(fn, decl, yieldClass, yieldType, prototypeOnly, selfK, selfTypePtr, facts)
        return
    }
    if (prototypeOnly) {
        if (tmpl != "") {
            this.line(0, tmpl)
        }
        this.line(0, signature + ";")
        if (!isMain && !mainArgs) {
            this.emitDeducedCallableOverload(fn, decl, ret, fnName, true)
        }
        if (this.freshHandles.has(fn.packageName + "|" + fn.name)) {
            this.emitFreshTwin(fn, decl, facts, true)
        }
        return
    }
    if (!fn.hasBody) {
        return
    }

    this.sourceComment(decl)
    if (tmpl != "") {
        this.line(0, tmpl)
    }
    this.line(0, signature + " {")
    this.beginScope(fn, selfK, selfTypePtr)
    if (isMain && this.needsStaticInit()) {
        // Static storage is initialized before the body runs (specs/statics.md), the
        // resources among them (specs/resources.md).
        this.line(1, "simse_initStatics();")
    }
    if (mainArgs) {
        val argName: Str = xmlAttr(params0[0], AstNodeAttributeKind.Name)
        // The argument list is built here, not at a program call site, so the reach is
        // recorded as well as spelled: `append`'s C++ is a generated section.
        val appendSymbol: Str = "simse_list_append"
        this.referencedNames.insert(appendSymbol, true)
        this.line(1, `List<Str> @argName = List<Str>();`)
        this.line(1, "int simse_argIndex = 1;")
        this.line(1, "while (simse_argIndex < argc) {")
        this.line(2, `@appendSymbol(@argName, Str(argv[simse_argIndex]));`)
        this.line(2, "simse_argIndex = simse_argIndex + 1;")
        this.line(1, "}")
    }
    this.curReturnType = returnNode
    if (sretThis) {
        this.curSretOut = "_sm_out"
    } else {
        this.curSretOut = ""
    }
    // Structured control flow is lowered to labels/gotos and expressions extracted into
    // temporaries, in a loop because each stage leaves work for the others
    // (impl_specs/linear-lowering.md); the emitter below knows the linear forms only.
    val fnNameDiag: Str = fn.name
    diagTrace("codegen", `fn @fnNameDiag: emitting, body stages begin`)
    // What the emitter declares in the body's scope; the rename at the lowering's front and
    // the one in the finishing both keep a local off these names.
    val reserved: List<Str> = this.cgReservedNames(decl, !xmlIsEmpty(fn.receiver), mainArgs)
    var lowered: List<AstXmlNode> =
        linLowerForEmission(
            xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt), cgLowerWhere(fn, fnNameDiag), *reserved
        )
    if (diagOn("lowering")) {
        val headLowerDiag: Str = cgDiagStmts(lowered)
        val roundsDiag: Str = linLowerLastRounds.toString()
        var settledDiag: Str = ""
        if (!linLowerLastSettled) {
            settledDiag = ", which did not settle"
        }
        diagTrace("lowering", `fn @fnNameDiag after linLowerForEmission, @roundsDiag round(s)@settledDiag: @headLowerDiag`)
    }
    val semantics: SemBody = SemBody(
        decl, fn.templateParams, selfTypePtr, xmlEmptyNode(),
        List<Str>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>()
    )
    // The proof of the pass: `inferred` tells the backend a slot holds a machine, which a
    // declaration can never say (`..T` is not spellable).
    var inferred: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    lowered = semInferTypes(lowered, facts, semantics, inferred)
    if (diagOn("lowering")) {
        val headInferDiag: Str = cgDiagStmts(lowered)
        diagTrace("lowering", `fn @fnNameDiag after semInferTypes @headInferDiag`)
    }
    val finalBody: List<AstXmlNode> = linFinishForEmission(lowered, *reserved, `fn:@signature`)
    if (diagOn("lowering")) {
        val headFinalDiag: Str = cgDiagStmts(finalBody)
        diagTrace("lowering", `fn @fnNameDiag after linFinishForEmission @headFinalDiag`)
    }
    if (diagOn("il")) {
        val unit: IlUnit = ilExtractUnit(this.ilFunctionFor(fn, decl, facts, inferred), finalBody, fn.file)
        val opsDiag: Str = unit.body.ops.size().toString()
        diagTrace("il", `fn @fnNameDiag @opsDiag op(s) extracted`)
        eprintln(printIlUnit(unit))
    }
    this.dumpIl(fn, decl, finalBody, facts, inferred)
    this.emitBodyAt(this.ilFunctionFor(fn, decl, facts, inferred), finalBody, fn.file, 1, true)
    if (this.failed) {
        return
    }
    this.line(0, "}")
    if (this.freshHandles.has(fn.packageName + "|" + fn.name)) {
        this.emitFreshTwin(fn, decl, facts, false)
    }
    if (!isMain && !mainArgs) {
        this.emitDeducedCallableOverload(fn, decl, ret, fnName, false)
    }
}

// The value twin of a fresh-handle function (`CgCore.freshHandleEligible`): the same
// parameters and the same body, emitted `void <name>_v(T* _sm_out, ...)` with every
// return's `&Ctor(...)` stored into the caller's storage - the ABI a promoted call takes
// (`PromoteRefs` rewrites the call to the twin; `IlEmit`'s twin branches spell the body).
// The authored `Ref<T>` function stays for every other call site.
fun Emitter.emitFreshTwin(fn: *CgFn, decl: *AstXmlNode, facts: *SemFacts, prototypeOnly: Bool): Unit {
    this.curDecl = * fn.decl
    this.curSretOut = ""
    this.setActiveTypeParams(fn.templateParams)
    this.setActiveConstraints(decl)
    this.machineIter = false
    val params0: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    val returnNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.ReturnType)
    val inner: *AstXmlNode = xmlChildPtr(*returnNode, AstNodeKind.Inner)
    val payloadText: Str = this.type(*inner)
    if (this.failed) {
        return
    }
    var params: List<Str> = List<Str>()
    for (*param in params0) {
        val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (xmlIsEmpty(paramType)) {
            return
        }
        val typeText: Str = this.type(paramType)
        val paramName: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        params.append(`@typeText @paramName`)
        if (this.failed) {
            return
        }
    }
    val twinName: Str = this.qualify(fn.packageName, fn.name + "_v")
    val cgJoinText: Str = cgJoin(params, ", ")
    var paramText: Str = `@payloadText* _sm_out`
    if (cgJoinText != "") {
        paramText = `@payloadText* _sm_out, @cgJoinText`
    }
    val signature: Str = `void @twinName(@paramText)`
    if (prototypeOnly) {
        this.line(0, signature + ";")
        return
    }
    this.sourceComment(decl)
    this.line(0, signature + " {")
    this.beginScope(fn, NameKind.Value, xmlEmptyNode())
    this.curReturnType = *returnNode
    this.curTwinOut = "_sm_out"
    val reserved: List<Str> = this.cgReservedNames(decl, false, false)
    var lowered: List<AstXmlNode> =
        linLowerForEmission(
            xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt), cgLowerWhere(fn, twinName), *reserved
        )
    val semantics: SemBody = SemBody(
        decl, fn.templateParams, xmlEmptyNode(), xmlEmptyNode(),
        List<Str>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>()
    )
    var inferred: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    lowered = semInferTypes(lowered, facts, semantics, inferred)
    val finalBody: List<AstXmlNode> = linFinishForEmission(lowered, *reserved, `fn:@signature`)
    this.emitBodyAt(this.ilFunctionFor(fn, decl, facts, inferred), finalBody, fn.file, 1, true)
    this.curTwinOut = ""
    if (this.failed) {
        return
    }
    this.line(0, "}")
}

// One parameter of a generic function whose declared type is a callable that mentions the
// function's own type parameters.
data class CgCallableArg(
    var name: Str,
    var typeText: Str
)

// A generic function whose callable parameter type mentions its own type parameters gets a
// forwarding overload: the callable is taken as its own template parameter and converted
// in the forwarding call. MSVC will not deduce a type parameter through a dependent
// `std::function` argument when the argument is a closure or a named function - it works
// when the argument already *is* a `Func<...>`, which is why the declared signature stays:
// the overload is less specialized, so partial ordering keeps using it there.
fun Emitter.emitDeducedCallableOverload(
    fn: *CgFn, decl: *AstXmlNode, ret: Str, fnName: Str, prototypeOnly: Bool
): Unit {
    if (fn.templateParams.size() == 0 || !fn.hasBody) {
        return
    }
    val callables: List<CgCallableArg> = this.cgDeducedCallables(fn, decl)
    if (callables.size() == 0) {
        return
    }
    var taken: List<Str> = List<Str>()
    for (*typeParam in fn.templateParams) {
        taken.append(typeParam)
    }
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        taken.append(xmlAttr(param, AstNodeAttributeKind.Name))
    }
    var cbNames: List<Str> = List<Str>()
    var i: Int = 0
    while (i < callables.size()) {
        var cbName: Str = "_sm_cb" + (i + 1).toString()
        while (cbName in taken) {
            cbName = cbName + "_"
        }
        taken.append(cbName)
        cbNames.append(cbName)
        i++
    }
    var params: List<Str> = List<Str>()
    var args: List<Str> = List<Str>()
    if (!xmlIsEmpty(fn.receiver)) {
        params.append(this.receiverParam(fn.receiver))
        args.append("self")
        if (this.failed) {
            return
        }
    }
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        if (name == "this") {
            continue
        }
        var callableAt: Int = -1
        var c: Int = 0
        while (c < callables.size()) {
            if (callables[c].name == name) {
                callableAt = c
            }
            c++
        }
        if (callableAt >= 0) {
            val cbName2: Str = cbNames[callableAt]
            params.append(`@cbName2 @name`)
            val typeText: Str = callables[callableAt].typeText
            args.append(`@typeText(@name)`)
            continue
        }
        val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (xmlIsEmpty(paramType)) {
            return // the declared signature reports the missing type
        }
        val typeText2: Str = this.type(paramType)
        if (this.failed) {
            return
        }
        params.append(`@typeText2 @name`)
        args.append(name)
    }
    var all: List<Str> = this.fnTemplateParams(fn)
    for (*cbName3 in cbNames) {
        all.append(cbName3)
    }
    val tmpl: Str = this.templateClause(all)
    val cgJoinText: Str = cgJoin(params, ", ")
    val cgJoinText2: Str = cgJoin(args, ", ")
    if (prototypeOnly) {
        this.line(0, tmpl)
        this.line(0, `@ret @fnName(@cgJoinText);`)
        return
    }
    // The forwarding call spells the function's template arguments when a machine
    // receiver is involved: neither the machine's class nor a parameter that lives only
    // in the machine is deducible from a callable argument.
    var callee: Str = fnName
    if (this.machineIter) {
        val explicitText: Str = cgJoin(this.fnTemplateParams(fn), ", ")
        callee = `@fnName<@explicitText>`
    }
    this.line(0, tmpl)
    this.line(0, `@ret @fnName(@cgJoinText) {`)
    if (ret == "void") {
        this.line(1, `@callee(@cgJoinText2);`)
    } else {
        this.line(1, `return @callee(@cgJoinText2);`)
    }
    this.line(0, "}")
}

// The callable parameters that need the forwarding overload: the declared type resolves to
// a function type and mentions one of the function's own type parameters.
fun Emitter.cgDeducedCallables(fn: *CgFn, decl: *AstXmlNode): List<CgCallableArg> {
    var out: List<CgCallableArg> = List<CgCallableArg>()
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        if (name == "this") {
            continue
        }
        val typeNode: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (xmlIsEmpty(typeNode)) {
            continue
        }
        if (xmlKind(this.resolveAlias(*typeNode)) != AstNodeCategory.TypeFunction) {
            continue
        }
        if (!cgTypeMentions(typeNode, fn.templateParams)) {
            continue
        }
        out.append(CgCallableArg(name, this.type(typeNode)))
    }
    return out
}

// Whether a type node names one of the given type parameters, at any depth.
fun cgTypeMentions(node: *AstXmlNode, names: *List<Str>): Bool {
    if (names.size() == 0) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.TypeNamed || kind == AstNodeCategory.TypeGeneric) {
        if (xmlAttr(node, AstNodeAttributeKind.Name) in names) {
            return true
        }
    }
    for (*child in node.Children) {
        if (cgTypeMentions(child, names)) {
            return true
        }
    }
    return false
}

// The instruction-list backend lives in `src/codegen/IlCodeGen.kt`: the IL's types and
// the walks that spell a body's instructions are extension functions on `Emitter` there.

// `unInit` is a type's destructor. The struct declares `~T()` (`emitDataClass`) and this
// emits the definition, `T::~T() { ... }`, where a body belongs - after the prototypes, so the
// body may call anything. The receiver is C++'s `this` rather than a `self` parameter, which
// is what the closure spelling already means (`inClosureMethod`); the frame's `self` slot is
// what `this` names, so the body reaches its fields through `this->`.
fun Emitter.emitUninit(fn: *CgFn, decl: *AstXmlNode, facts: *SemFacts, prototypeOnly: Bool): Unit {
    if (prototypeOnly) {
        // Declared inside the struct, which `emitDataClass` writes.
        return
    }
    if (!fn.hasBody) {
        return
    }
    val className: Str = this.outerTypeName(fn.receiver)
    if (className == "") {
        this.fail(decl, "unInit: the receiver has no type name")
        return
    }
    val classPtr: *AstXmlNode = this.types.getPtr(className)
    if (classPtr == null) {
        this.fail(decl, `unInit: no declaration of '@className'`)
        return
    }
    val classDecl: AstXmlNode = *classPtr
    val emittedName: Str = this.qualify(this.typePackage(className), className)
    var qualified: Str = emittedName
    if (fn.templateParams.size() > 0) {
        val cgJoinText3: Str = cgJoin(fn.templateParams, ", ")
        qualified = `@emittedName<@cgJoinText3>`
    }
    val dtorSignature: Str = `@qualified::~@emittedName()`
    this.setActiveTypeParams(fn.templateParams)
    val tmpl: Str = this.templateClause(fn.templateParams)
    this.sourceComment(decl)
    if (tmpl != "") {
        this.line(0, tmpl)
    }
    this.line(0, `@qualified::~@emittedName() {`)

    val savedClosure: Bool = this.inClosureMethod
    val savedSelfKind: NameKind = this.selfKind
    val savedSelfType: AstXmlNode = this.selfType
    val savedReturn: AstXmlNode = this.curReturnType
    val savedKinds: Dictionary<Str, NameKind> = this.nameKinds
    val savedTypes: Dictionary<Str, AstXmlNode> = this.localTypes
    this.nameKinds = Dictionary<Str, NameKind>()
    this.localTypes = Dictionary<Str, AstXmlNode>()
    this.inClosureMethod = true
    this.selfKind = NameKind.Value
    var classType: AstXmlNode =
        AstXmlNode(AstNodeKind.Type, AstNodeCategory.TypeNamed, List<AstNodeAttribute>(), Array<AstXmlNode>())
    classType.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, className))
    this.selfType = classType
    this.curReturnType = xmlEmptyNode()

    // `self` is reserved: the frame has a slot of that name for `this`.
    val reserved: List<Str> = this.cgReservedNames(decl, true, false)
    var lowered: List<AstXmlNode> =
        linLowerForEmission(
            xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt), cgLowerWhere(fn, "~" + className),
            *reserved
        )
    val semantics: SemBody = SemBody(
        decl, fn.templateParams, fn.receiver, xmlEmptyNode(),
        List<Str>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>()
    )
    var inferred: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    lowered = semInferTypes(lowered, facts, semantics, inferred)
    // The destructor's emitted symbol is the body's cache key.
    val finalBody: List<AstXmlNode> =
        linFinishForEmission(lowered, *reserved, `dtor:@dtorSignature`)
    this.emitBodyAt(
        this.ilDestructorFor(fn, decl, classDecl, dtorSignature, emittedName, facts, inferred),
        finalBody, fn.file, 1, false
    )
    this.inClosureMethod = savedClosure
    this.selfKind = savedSelfKind
    this.selfType = savedSelfType
    this.curReturnType = savedReturn
    this.curSretOut = ""
    this.nameKinds = savedKinds
    this.localTypes = savedTypes
    if (this.failed) {
        return
    }
    this.line(0, "}")
}

// ---- the diagnostics trace (--diagnostics, Diagnostics.kt) --------------------------------
//
// One statement list, compactly: up to six statements as `<kind>(name,init=<kind>)`, the
// head of a body at a stage boundary. The `lowering` topic prints one of these per stage, so
// a statement that changes shape between two stages is visible by diffing the lines.

fun cgDiagStmt(stmt: *AstXmlNode): Str {
    val kindText: Str = xmlKindText(xmlKind(stmt))
    val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
    if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
        val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
        var initText: Str = "-"
        if (!xmlIsEmpty(init)) {
            initText = xmlKindText(xmlKind(init))
        }
        val kidsText: Str = stmt.Children.count().toString()
        return `@kindText(@name,init=@initText,kids=@kidsText)`
    }
    if (xmlKind(stmt) == AstNodeCategory.StmtWhile) {
        val cond: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Cond)
        var condText: Str = "-"
        if (!xmlIsEmpty(cond)) {
            condText = xmlKindText(xmlKind(cond))
        }
        return `@kindText(cond=@condText)`
    }
    if (name != "") {
        return `@kindText(@name)`
    }
    return kindText
}

fun cgDiagStmts(body: List<AstXmlNode>): Str {
    var out: Str = "["
    var i: Int = 0
    while (i < body.size() && i < 6) {
        if (i > 0) {
            out = out + "; "
        }
        out = out + cgDiagStmt(body[i])
        i++
    }
    if (body.size() > 6) {
        val rest: Int = body.size() - 6
        out = out + "; +" + rest.toString() + " more"
    }
    return out + "]"
}
