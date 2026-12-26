// IlMachine.kt
//
// The closure and machine classes and the task methods (`impl_specs/yield.md`,
// `impl_specs/async.md`). `Emitter` extension functions.

package codegen

import compiler

import sema
import common
import io
import linear
import profiling

// The closures a body constructs, into their own section: first every data class (so a
// lambda's body may construct a nested one), then every free invoke method. The class text
// is emitted once per symbol; a second half marks the methods with a `_invoke` key.
fun Emitter.emitClosureClasses(unit: *IlUnit): IlText {
    if (unit.closures.size() == 0) {
        return IlText(true, "", "")
    }
    val savedClosures: Dictionary<Str, Str> = this.closureTypes
    this.closureTypes = this.ilClosureTypeTable(unit)
    var classesText = Str()
    var i: Int = 0
    while (i < unit.closures.size()) {
        val closure: *IlClosure = *unit.closures[i]
        i++
        if (!closure.error.isEmpty()) {
            // A contract violation the construct proved (sema/LambdaInfer's sibling check in
            // `lambdaOf`): the lambda's own annotations or body against the callable
            // position it is used in.
            this.closureFail(closure, closure.error)
            this.closureTypes = savedClosures
            return IlText(false, "", closure.error)
        }
        if (this.emittedClosures.has(closure.symbol)) {
            continue
        }
        val classText: IlText = this.emitClosureStruct(closure)
        if (!classText.ok) {
            this.closureFail(closure, classText.reason)
            this.closureTypes = savedClosures
            return classText
        }
        classesText.appendStr(classText.text)
        this.emittedClosures.insert(closure.symbol, true)
    }
    var methodsText = Str()
    i = 0
    while (i < unit.closures.size()) {
        val closure: *IlClosure = *unit.closures[i]
        i++
        val methodKey: Str = closure.symbol + "_invoke"
        if (this.emittedClosures.has(methodKey)) {
            continue
        }
        val methodText: IlText = this.emitClosureInvoke(unit, closure)
        if (!methodText.ok) {
            this.closureFail(closure, methodText.reason)
            this.closureTypes = savedClosures
            return methodText
        }
        methodsText.appendStr(methodText.text)
        this.emittedClosures.insert(methodKey, true)
    }
    this.closureTypes = savedClosures
    var text = Str()
    text.appendStr(classesText)
    text.appendStr(methodsText)
    this.sections.appendTo("closures", text)
    return IlText(true, text, "")
}

// A closure failure is the *lambda's*, not the enclosing function's: position it at the
// lambda expression the author wrote.
fun Emitter.closureFail(closure: *IlClosure, message: *Str): Unit {
    var node: AstXmlNode =
        AstXmlNode(AstNodeKind.Expr, AstNodeCategory.None, List<AstNodeAttribute>(), Array<AstXmlNode>())
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Line, ilIntText(closure.line)))
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Column, ilIntText(closure.column)))
    this.fail(node, message)
}

// A yielding function, emitted as the state machine it was lowered to
// (impl_specs/yield.md). It builds a machine on the stack and returns it by value, so a
// local iterator is a local struct; `&evens(n)` boxes a copy.
fun Emitter.emitYieldable(
    fn: *
    CgFn,
    decl: *
    AstXmlNode,
    className: *Str,
    classType: *Str,
    prototypeOnly: Bool,
    selfK: NameKind,
    selfTypePtr: *
    AstXmlNode,
    facts: *
    SemFacts
): Unit {
    val returnNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.ReturnType)
    val elementType: *AstXmlNode = xmlChildPtr(returnNode, AstNodeKind.Inner)
    if (xmlIsEmpty(elementType)) {
        this.fail(decl, "unsupported: '..' without an element type")
        return
    }

    // A machine is emitted once: the prototype pass writes the class and the factory's
    // declaration, the definition pass only fills the factory in. The planning stage
    // (`planProgramBodies`, CgReach.kt; `countingIlCalls` is on while it writes a definition)
    // writes neither - its capture is the factory's, performed by the bodies pass. It runs the
    // machine dry, nothing written and the mark left unset, for what the run finds out: the
    // for-walk's rewrites in the methods, the fields they leave dead, and the calls.
    val planning: Bool = this.countingIlCalls
    if (!this.emittedYieldables.has(className)) {
        // The linear body first: `yield` is a *lowering* and trades on the control flow
        // being labels and gotos (impl_specs/yield.md).
        val fnNameDiag: Str = fn.name
        // The machine's method storage is the machine's fields (`this->`). These names
        // are reserved: a local of any of them would alias the machine's own.
        val machineReserved: List<Str> = listOf<Str>("current", "branch", "_sm_self")
        var lowered: List<AstXmlNode> =
            linLowerForEmission(
                xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt), cgLowerWhere(fn, fnNameDiag),
                *machineReserved
            )
        // The lowering's trace for a body that becomes a machine: the three stages every
        // other body traces (`--diagnostics lowering`), since the rewrite below reads exactly
        // these.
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
        // This map is the machine's methods' frame too: the lowering rewrites the
        // statements in place, so the names the pass proved are the names they carry.
        var inferred: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        lowered = semInferTypes(lowered, facts, semantics, inferred)
        if (diagOn("lowering")) {
            val headInferDiag: Str = cgDiagStmts(lowered)
            diagTrace("lowering", `fn @fnNameDiag after semInferTypes @headInferDiag`)
        }
        val finalBody: List<AstXmlNode> = linFinishForEmission(lowered, machineReserved)
        if (diagOn("lowering")) {
            val headFinalDiag: Str = cgDiagStmts(finalBody)
            diagTrace("lowering", `fn @fnNameDiag after linFinishForEmission @headFinalDiag`)
        }
        // The lambda classes first: a lambda local is about to become a field, and a field
        // needs the class as a name (`yldStampClosures`).
        yldStampClosures(finalBody, className)
        val machine: Yielded = linLowerYield(decl, elementType, finalBody, "advance", facts)
        if (!machine.error.isEmpty()) {
            this.fail(decl, machine.error)
            return
        }
        if (!planning) {
            // The machine's fields hold machines by value, so its struct is written after the
            // functions that make them (`structWaits`) - which may be later in the pass. A
            // field the walk left dead is left out of the class (`emitMachine`), and waits
            // for nothing.
            var waits: Bool = false
            for (*field in machine.fields) {
                if (!this.cgWalkedFieldDead(className, *field.name)
                    && this.holdsUnwrittenMachine(field.typeNode)
                ) {
                    waits = true
                }
            }
            if (this.structWaits(className, waits)) {
                return
            }
            this.emittedYieldables.insert(className, true)
        }
        this.sections.dry = planning
        this.emitMachine(fn, decl, className, elementType, machine, facts, inferred)
        this.sections.dry = false
        if (this.failed) {
            return
        }
    }

    val qualifyText: Str = this.qualify(fn.packageName, xmlAttr(decl, AstNodeAttributeKind.Name))
    val factory: Str = `@classType @qualifyText`
    val tmpl: Str = this.templateClause(this.fnTemplateParams(fn))
    val factoryParams: List<Str> = this.parameterList(fn, decl)
    if (prototypeOnly) {
        if (tmpl != "") {
            this.line(0, tmpl)
        }
        val cgJoinText: Str = cgJoin(factoryParams, ", ")
        this.line(0, `@factory(@cgJoinText);`)
        this.emitDeducedCallableOverload(fn, decl, *classType, qualifyText, true)
        return
    }
    this.sourceComment(decl)
    if (tmpl != "") {
        this.line(0, tmpl)
    }
    val cgJoinText2: Str = cgJoin(factoryParams, ", ")
    this.line(0, `@factory(@cgJoinText2) {`)
    this.line(1, classType + " machine{};")
    // A field no body of the machine reads is not in the class (`emitMachine`): nothing is
    // stored into it here either.
    val declared: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    for (*param in declared) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        // The field carries a mangled name when the parameter's own would collide with a
        // machine member (`linear::yldFieldName`), the same rule the body rewrite uses.
        val yldFieldNameText: Str = yldFieldName(name)
        if (!ilMachineDeadFields.has(*className + "|" + yldFieldNameText)) {
            this.line(1, `machine.@yldFieldNameText = @name;`)
        }
    }
    if (!xmlIsEmpty(xmlChildPtr(decl, AstNodeKind.Receiver))
        && !ilMachineDeadFields.has(*className + "|" + yldReceiverField())
    ) {
        // An extension function's receiver crosses a yield like any other value, so it is
        // a field the factory fills from its own `self` (`yldReceiverField`).
        val yldReceiverFieldText: Str = yldReceiverField()
        this.line(1, `machine.@yldReceiverFieldText = self;`)
    }
    if (!ilMachineDeadFields.has(*className + "|" + yldBranchField())) {
        this.line(1, "machine.branch = 0;")
    }
    this.line(1, "return machine;")
    this.line(0, "}")
    this.emitDeducedCallableOverload(fn, decl, *classType, qualifyText, false)
}

// The factory's parameters: the receiver first when there is one (an extension function's
// receiver is an ordinary `T* self`), then the declaration's own.
fun Emitter.parameterList(fn: *CgFn, decl: *AstXmlNode): List<Str> {
    var params: List<Str> = List<Str>()
    if (!xmlIsEmpty(fn.receiver)) {
        params.append(this.receiverParam(fn.receiver))
        if (this.failed) {
            return params
        }
    }
    val declared: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    for (*param in declared) {
        val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (xmlIsEmpty(paramType)) {
            val xmlAttrText: Str = xmlAttr(param, AstNodeAttributeKind.Name)
            this.fail(
                param,
                `unsupported: parameter '@xmlAttrText' without a type`
            )
            return params
        }
        val typeText: Str = this.type(paramType)
        val xmlAttrText2: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        params.append(`@typeText @xmlAttrText2`)
        if (this.failed) {
            return params
        }
    }
    return params
}

// The machine is a class the type pass never saw, so its fields are registered as a data
// class here for the spelling helpers. A receiver field is a *pointer* (`T* self`), so
// `this._sm_self.size()` reaches through it; the frame, not this table, decides names.
fun Emitter.registerMachineType(className: *Str, machine: *Yielded): Unit {
    var declNode: AstXmlNode =
        AstXmlNode(AstNodeKind.DataClass, AstNodeCategory.DataClass, List<AstNodeAttribute>(), Array<AstXmlNode>())
    declNode.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, className))
    for (*field in machine.fields) {
        var fieldNode: AstXmlNode =
            AstXmlNode(AstNodeKind.Field, AstNodeCategory.None, List<AstNodeAttribute>(), Array<AstXmlNode>())
        fieldNode.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, field.name))
        xmlAddChild(fieldNode, this.renameRole(field.typeNode, AstNodeKind.Type))
        xmlAddChild(declNode, this.renameRole(fieldNode, AstNodeKind.Field))
    }
    this.types.insert(className, declNode)
    this.machineDecl = declNode
}

// The machine: its fields, then one method per way of advancing it.
fun Emitter.emitMachine(
    fn: *CgFn, decl: *AstXmlNode, className: *Str, elementType: *AstXmlNode,
    machine: *Yielded, facts: *SemFacts, inferred: *Dictionary<Str, AstXmlNode>
): Unit {
    this.sourceComment(decl)
    this.registerMachineType(className, machine)
    // A machine's methods are the lowering's output (linear/Yield.kt): they are not finished
    // as an authored body is, and nothing here re-cleans them. What there is to fold in one - a
    // jump through a suspend point's trampoline (`LYk: goto Lx`), the label it orphans and the
    // unreachable `goto` it guarded (a `C4102` if it stayed) - the jump cleanup takes on the
    // form, before the body is emitted (src/linear/JumpsIl.kt), and the dead stores after it
    // (src/linear/DeadIl.kt).
    // A generic function's machine is a class template: its fields are typed with the
    // function's type parameters, so they are declared where used (impl_specs/yield.md).
    // A machine receiver adds its own class parameter to both (`fnTemplateParams`).
    val tmplParams: List<Str> = this.fnTemplateParams(fn)
    // The closures the advance body constructs, learned by extracting it once before
    // anything is written. The machine struct holds them *by value* (a lambda local is a
    // field), and the machine is emitted in the prototypes section - before the `closures`
    // section renders - so each class is defined right here, on the fly, with its invoke
    // declared: the struct that carries it and the body that calls it both see a complete
    // type. The later `emitClosureClasses` (over the really extracted body) skips the marked
    // structs and writes the invoke definitions into `closures`.
    val savedClosureTable: Dictionary<Str, Str> = this.closureTypes
    var dryClosures: List<IlClosure> = List<IlClosure>()
    // And what the same extraction answers for the whole class: a field no method reads, in
    // no lambda of one either, is left out of the struct below and out of the factory
    // (`emitYieldable`), and its stores are taken out of the methods as each is extracted
    // (`ilDropDeadFieldStores`). Asked by name, whatever the base: a name read anywhere is
    // read. Recorded on the planning stage's run too, which comes before any body is written.
    var fieldReads: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*method in machine.methods) {
        val dryInfo: IlFunction =
            this.ilMachineMethod(className, method, this.machineDecl, facts, inferred, tmplParams)
        val dryUnit: IlUnit = ilExtractUnit(dryInfo, method.body, fn.file)
        ilRecordFieldReads(*dryUnit, *fieldReads)
        for (*held in dryUnit.closures) {
            dryClosures.append(*held)
        }
    }
    for (*field in machine.fields) {
        if (field.name != yldCurrentField() && !fieldReads.has(field.name)) {
            ilMachineDeadFields.insert(*className + "|" + field.name, true)
        }
    }
    var dryTable: Dictionary<Str, Str> = Dictionary<Str, Str>()
    for (*held in dryClosures) {
        dryTable.insert(held.symbol, this.ilClosureTypeText(held))
    }
    this.closureTypes = dryTable
    for (*held in dryClosures) {
        if (this.emittedClosures.has(held.symbol)) {
            continue
        }
        val structText: IlText = this.emitClosureStruct(held)
        if (!structText.ok) {
            this.closureFail(held, structText.reason)
            this.closureTypes = savedClosureTable
            return
        }
        this.sections.appendText(structText.text)
        if (!this.sections.dry) {
            // Dry, the planning stage wrote none of them: the prototype pass will.
            this.emittedClosures.insert(held.symbol, true)
        }
    }
    val tmpl: Str = this.templateClause(tmplParams)
    // The class carries the values that cross a yield and nothing else: the method that
    // advances it is a free *extension* function below (`advance(M* self)`), the shape a
    // lambda's call has (`<sym>_invoke`), so the class is an ordinary data class.
    if (tmpl != "") {
        this.line(0, tmpl)
    }
    this.line(0, `struct @className {`)
    for (*field in machine.fields) {
        if (this.cgWalkedFieldDead(className, *field.name)) {
            // A `for` the walk rewrote kept its machine in this field, and builds none now.
            // Registered still (`registerMachineType`): the methods' extraction reads the
            // store the rewrite then takes out. Where that loop holds a yield, the walk's
            // counter is kept in the field across it: an `Int`.
            if (this.cgWalkedCounterField(className, *field.name)) {
                val counterNameText: Str = field.name
                this.line(1, `Int @counterNameText{};`)
            }
            continue
        }
        if (ilMachineDeadFields.has(*className + "|" + field.name)) {
            // No body of the machine reads it (the dry extraction above). Registered still.
            continue
        }
        if (xmlIsEmpty(field.typeNode)) {
            val fieldNameText: Str = field.name
            this.fail(decl, `yield: the field '@fieldNameText' has no type`)
            return
        }
        // A field holding a closure spells the class the way the closure table says it
        // (`ns1_feed_closure1<T>` for a generic machine's) - the class is the lowering's,
        // not a declared type the type dictionary knows.
        var typeText2: Str = this.type(field.typeNode)
        val closureText: Opt<Str> = this.ilClosureTypeOfNodeOpt(field.typeNode)
        if (closureText.hasValue()) {
            typeText2 = closureText.value()
        }
        val fieldNameText2: Str = field.name
        this.line(1, `@typeText2 @fieldNameText2{};`)
        if (this.failed) {
            return
        }
    }
    this.line(0, "};")
    this.line(0, "")
    this.closureTypes = savedClosureTable
    // A generic machine's class is a template, so its use as a *type* carries the
    // parameters: `List_iter_yieldable<T>* self`.
    var classTypeText: Str = className
    if (tmplParams.size() > 0) {
        val cgJoinText: Str = cgJoin(tmplParams, ", ")
        classTypeText = `@className<@cgJoinText>`
    }
    for (*method in machine.methods) {
        // The receiver rides first, the way every receiver function's `self` does.
        var params: List<Str> = List<Str>()
        params.append(`@classTypeText* self`)
        for (*param in method.params) {
        val typeText3: Str = this.type(param.typeNode)
        val paramNameText: Str = param.name
        params.append(`@typeText3 @paramNameText`)
        if (this.failed) {
            return
        }
    }
        // `advance()` answers whether there was a value; `value()` hands out the element.
        var result: Str = this.type(elementType)
        if (method.name == "advance") {
            result = "Bool"
        }
        val methodNameText: Str = method.name
        val cgJoinText3: Str = cgJoin(params, ", ")
        if (tmpl != "") {
            this.line(0, tmpl)
        }
        this.line(0, `@result @methodNameText(@cgJoinText3) {`)
        // An extension function: the receiver is a `self` parameter (`M*`), so the machine's
        // fields are reached through `self->`, exactly as any receiver function's are.
        val savedClosure: Bool = this.inClosureMethod
        val savedSelfKind: NameKind = this.selfKind
        val savedSelfType: AstXmlNode = this.selfType
        val savedReturn: AstXmlNode = this.curReturnType
        val savedKinds: Dictionary<Str, NameKind> = this.nameKinds
        val savedTypes: Dictionary<Str, AstXmlNode> = this.localTypes
        this.inClosureMethod = false
        this.selfKind = NameKind.Value
        var classType: AstXmlNode =
            AstXmlNode(AstNodeKind.Type, AstNodeCategory.TypeNamed, List<AstNodeAttribute>(), Array<AstXmlNode>())
        classType.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, className))
        this.selfType = classType
        this.curReturnType = elementType
        // The method's own parameters tell a pointer receiver from a value one.
        for (*param in method.params) {
        if (!xmlIsEmpty(param.typeNode)) {
            this.nameKinds.insert(param.name, this.kindOf(param.typeNode))
            this.localTypes.insert(param.name, param.typeNode)
        }
    }
        // The body goes through the same two paths as any other, with the machine's frame:
        // its fields are read and written through `self`, as a lambda body reads captures.
        val info: IlFunction = this.ilMachineMethod(
            className, method, this.machineDecl, facts, inferred, tmplParams
        )
        this.dumpIlUnit(info, method.body, fn.file)
        this.emitBodyAt(info, method.body, fn.file, 1, false)
        this.inClosureMethod = savedClosure
        this.selfKind = savedSelfKind
        this.selfType = savedSelfType
        this.curReturnType = savedReturn
        this.nameKinds = savedKinds
        this.localTypes = savedTypes
        if (this.failed) {
            return
        }
        this.line(0, "}")
        this.line(0, "")
    }
    // The one-method surface the `Yieldable` protocol names (`tryAdvance(current:
    // *TItem): Bool`): step, and when there is an element write it through the caller's
    // slot - the callee hands the element out instead of exposing a `current` field. A
    // wrapper over the lowering's own step for now: `advance`/`current` stay the ABI the
    // parse-time `for` desugar reads (it cannot spell `TItem` before types exist), and
    // every authored machine-receiver body calls this one (`modules/linq`,
    // `toValues`). The copy is the one the desugar's `val v = ...current` always made.
    val elemTypeText: Str = this.type(elementType)
    if (this.failed) {
        return
    }
    if (tmpl != "") {
        this.line(0, tmpl)
    }
    this.line(0, `Bool tryAdvance(@classTypeText* self, @elemTypeText* out) {`)
    this.line(1, "if (!advance(self)) {")
    this.line(2, "return false;")
    this.line(1, "}")
    this.line(1, "*out = self->current;")
    this.line(1, "return true;")
    this.line(0, "}")
    this.line(0, "")
}

// A machine method as the extractor's body context: no declaration, the method's
// parameters, and - like a lambda - a class reached through `this`. Its fields are not
// captures (the lowering already spelled every field access as `this.x`), so a parameter
// sharing a field's name resolves to the parameter; the class travels as `selfDecl`. The
// machine's own type parameters travel as the body's (`fn.typeParams`): a lambda inside
// the body takes them as its closure class's template parameters.
fun Emitter.ilMachineMethod(
    className: *Str, method: *YldMethod, selfDecl: *AstXmlNode, facts: *SemFacts,
    inferred: *Dictionary<Str, AstXmlNode>, templateParams: List<Str>
): IlFunction {
    val methodNameText2: Str = method.name
    var info: IlFunction = IlFunction(
        xmlEmptyNode(), xmlEmptyNode(),
        `@className::@methodNameText2`, Dictionary<Str, Str>(),
        selfDecl, List<Str>(), List<AstXmlNode>(), className,
        Dictionary<Str, Bool>(), Dictionary<Str, AstXmlNode>(),
        facts, templateParams, inferred,
        Dictionary<Str, Bool>(), Dictionary<Str, Str>()
    )
    var i: Int = 0
    for (*param in method.params) {
        info.paramNames.append(param.name)
        info.paramTypes.append(param.typeNode)
    }
    i = 0
    for (*entry in this.statics) {
        val typeNode: *AstXmlNode = xmlChildPtr(entry.decl, AstNodeKind.Type)
        if (!xmlIsEmpty(typeNode)) {
            info.statics.insert(xmlAttr(entry.decl, AstNodeAttributeKind.Name), ilTypeText(typeNode))
        }
    }
    return info
}

// A task method as the extractor's body context: the `run()` of a lowered `suspend` body. Like a
// machine's method there is no declaration and the class travels as `selfDecl`, so `this.<field>`
// resolves to the task's own storage; the protocol is free functions (`tasks*`), so no header field
// or member is named by the body.
//
// `task` is a *pointer* for the same reason `ilMachineMethod`'s `method` is: `IlFunction.inferredTypes`
// is a pointer into `task.inferred`, and a by-value parameter would make that address dangle the
// moment this returns (a stack-use-after-scope the extractor then reads - `stress/suspend` pinned
// it).
fun Emitter.ilTaskMethod(
    className: *Str, task: *TskTask, selfDecl: *AstXmlNode, facts: *SemFacts
): IlFunction {
    var info: IlFunction = IlFunction(
        xmlEmptyNode(), xmlEmptyNode(),
        `@className::run`, Dictionary<Str, Str>(),
        selfDecl, List<Str>(), List<AstXmlNode>(), className,
        Dictionary<Str, Bool>(), Dictionary<Str, AstXmlNode>(),
        facts, List<Str>(), task.inferred,
        Dictionary<Str, Bool>(), Dictionary<Str, Str>()
    )
    // A field by the name the body wrote it as (Task.kt keeps the two).
    for (*field in task.fields) {
        info.stateNames.insert(field.member, field.name)
    }
    for (*entry in this.statics) {
        val typeNode: *AstXmlNode = xmlChildPtr(entry.decl, AstNodeKind.Type)
        if (!xmlIsEmpty(typeNode)) {
            info.statics.insert(xmlAttr(entry.decl, AstNodeAttributeKind.Name), ilTypeText(typeNode))
        }
    }
    return info
}

// A failure with a position when the frame has a declaration, position-less otherwise (a
// lambda's body, a machine's method).
fun Emitter.failFromInfo(info: *IlFunction, message: *Str): Unit {
    var node: AstXmlNode = xmlEmptyNode()
    if (!xmlIsEmpty(info.decl)) {
        node = copy(info.decl)
    }
    this.fail(node, message)
}

// The IL's own post-pass (src/linear/MergeConcat.kt): a `+` chain over `Str` and an
// `fmtStr`/`fmtStrWith` whose format is a literal become one `Concat` instruction, which the emitter
// expands into one length sum, one `resize` and one slot write per part
// (`ilConcatStatements`) - one buffer, allocated once, each part written once. The
// primitives' C++ is a *generated* section, so its reach is recorded as well as spelled: the
// same rule the `main` argument list's `append` follows (src/rtl/rtl.kt).
fun Emitter.ilFuseConcatUnit(unit: *IlUnit): Unit {
    var fused: Bool = ilFuseConcat(*unit.body)
    for (*lambda in unit.lambdas) {
        if (ilFuseConcat(lambda)) {
            fused = true
        }
    }
    if (fused) {
        this.referencedNames.insert(ilConcatSymbol(), true)
        // The other two the expansion calls: no AST call site exists for the emitter to
        // have walked, so the whole trio is recorded here or the bodies are dropped while
        // the emitted calls stay (src/rtl/rtl.kt).
        this.referencedNames.insert("strCountDigits", true)
        this.referencedNames.insert("strBoolView", true)
    }
}

// A body is emitted from its instruction list - the IL is the *only* codegen
// (impl_specs/linear-il.md). One it cannot spell is an extractor bug, so it fails. This is
// the entry for a body in the label form, what a machine's rewrite hands over; a body the
// parser wrote enters by `emitSyntaxAt`.
fun Emitter.emitBodyAt(info: *IlFunction, body: *List<AstXmlNode>, file: *Str, level: Int, measure: Bool): Unit {
    diagStageStart()
    val unit: IlUnit = ilExtractUnit(info, body, file)
    diagStageEnd(CompileStage.Extract)
    this.emitUnit(*unit, info, level, measure)
}

// A body the parser wrote: lowered from the syntax straight to ops
// (`ilLowerUnit`, src/linear/LinearFormLower.kt), then emitted as every body is. `reserved`
// is what the emitter declares in the body's C++ scope (its parameters, `self`), which a
// local's frame name keeps off.
fun Emitter.emitSyntaxAt(
    info: *IlFunction, body: *List<AstXmlNode>, file: *Str, reserved: *List<Str>,
    level: Int, measure: Bool
): Unit {
    diagStageStart()
    val unit: IlUnit = ilLowerUnit(info, body, file, reserved)
    diagStageEnd(CompileStage.Extract)
    this.emitUnit(*unit, info, level, measure)
}

// The passes over a body's instruction list, then its text.
fun Emitter.emitUnit(unit: *IlUnit, info: *IlFunction, level: Int, measure: Bool): Unit {
    // A field no body of the machine reads (`ilMachineDeadFields`, the class's answer to a
    // question one body cannot ask): its stores go here, before the optimizer, which then
    // takes what a store alone kept alive.
    ilDropDeadFieldStores(unit)
    // `--diagnostics walk`: the for-walk's finding and proof read off the body's ops
    // (src/linear/ForWalkIl.kt), one line per loop.
    if (diagOn("walk")) {
        ilForLoopsTrace(unit)
    }
    // The pass checks (`--verify-il`, src/linear/VerifyIl.kt): the form's own findings are
    // taken as extracted, and each pass answers for any it adds.
    var baseline: List<List<Str>> = List<List<Str>>()
    if (ilVerify()) {
        baseline = ilVerifyBaseline(unit)
    }
    // The optimizer on the form (src/linear/OptimizeIl.kt), a round of the jump cleanup
    // (src/linear/JumpsIl.kt), the constants and the branches (src/linear/ConstIl.kt) and the
    // dead stores and the declarations they leave (src/linear/DeadIl.kt), to a fixed point.
    // Checked like the passes after it: what they add is their own against the extraction's.
    // Timed with the local merge, as the optimizer.
    diagStageStart()
    ilOptimizeUnit(unit)
    diagStageEnd(CompileStage.Optimize)
    if (ilVerify()) {
        ilVerifyStage(unit, *baseline, "the optimizer")
    }
    // The span binding, made on the form (src/linear/SpanHoistIl.kt) - the only binding,
    // the tree-level pass (`SemaCall.kt`, `hoistSpanAt`) being deleted. Before the for-walk,
    // as the tree's was before any walk: the pass reads the loops the program wrote, and
    // never a counter walk the walk makes of one - and the body as extracted, before the
    // concat fusion, the reference promotion and the reuse. A pass like the walk, and
    // checked like one: what it adds is its own against the extraction's.
    ilSpanHoistUnit(unit, info)
    if (ilVerify()) {
        ilVerifyStage(unit, *baseline, "the span binding")
    }
    // The for-walk: each loop the proof accepts becomes the counter walk
    // (src/linear/ForWalkRewrite.kt). A pass like the three after it, and checked like one:
    // what it adds is its own against the extraction's.
    if (ilForWalk()) {
        ilForWalkApply(unit, info.facts)
        if (ilVerify()) {
            ilVerifyStage(unit, *baseline, "the for-walk")
        }
    }
    diagStageStart()
    this.ilFuseConcatUnit(unit)
    diagStageEnd(CompileStage.Fuse)
    if (ilVerify()) {
        ilVerifyStage(unit, *baseline, "the concat fusion")
    }
    diagStageStart()
    ilPromoteRefsUnit(unit, info.facts, *this.freshHandles)
    diagStageEnd(CompileStage.Promote)
    if (ilVerify()) {
        ilVerifyStage(unit, *baseline, "the reference promotion")
    }
    diagStageStart()
    ilReuseUnit(unit, *this.pureCallees)
    diagStageEnd(CompileStage.Reuse)
    if (ilVerify()) {
        ilVerifyStage(unit, *baseline, "the pure-call reuse")
    }
    // The local merge (src/linear/MergeSlotsIl.kt), the optimizer's last pass and the last
    // of all: the fusion and the reuse take the single-use temporaries they need first - a
    // `toString` result they fold into a concatenation is one read exactly - and the slots
    // they leave are shared. Checked like the passes before it.
    diagStageStart()
    ilMergeSlotsUnit(unit)
    diagStageEnd(CompileStage.Optimize)
    if (ilVerify()) {
        ilVerifyStage(unit, *baseline, "the local merge")
    }
    // The reach's IL counter (`CgReach.kt`, ForWalkIl.kt), while the planning stage runs
    // only: every call this body - and every lambda it constructs - still makes after the
    // last IL pass, a walk rewrite included, by callee name. `ilCallsSeen` keeps the
    // program's totals: what the forms still call, the second collection keeps
    // (`reachAfterWalk`) - a template's name a refused loop still builds, and the walk's own
    // callee, which no syntax names. A wrap the forms still call builds its machine, whose
    // class joins `cgReachMachines`.
    if (this.countingIlCalls) {
        var bodyCounts: Dictionary<Str, Int> = Dictionary<Str, Int>()
        ilCountUnitCallsTo(unit, *bodyCounts, *cgReachWrapNames, *cgReachMachines)
        for (*name in bodyCounts.keys()) {
            val seen: *Int = this.ilCallsSeen.getPtr(*name)
            var total: Int = 0
            if (seen != null) {
                total = *seen
            }
            val added: Int = *(bodyCounts.getPtr(*name))
            this.ilCallsSeen.insert(*name, total + added)
            if (diagOn("walk") && added > 0 && this.forTemplateCalls.has(*name)) {
                val symbolDiag: Str = unit.body.symbol
                val nameText: Str = *name
                val countDiag: Str = added.toString()
                diagTrace("walk", `for-walk: '@symbolDiag' still calls '@nameText' @countDiag time(s)`)
            }
        }
    }
    if (this.sections.dry) {
        // The planning stage, a machine's method (`emitMachine`): its text and its closures
        // are the prototype pass's, written with the class. What the plan wanted of the body
        // is above - the for-walk's rewrites, and the calls.
        return
    }
    diagStageStart()
    val emitted: IlText = this.emitIlBodyText(unit, level)
    diagStageEnd(CompileStage.Emit)
    if (!emitted.ok) {
        val infoSymbolText: Str = info.symbol
        val emittedReasonText: Str = emitted.reason
        // A shape the extractor itself reported is the author's, not an internal one. The
        // report may already be formed and positioned (`ilUnsupportedFailure` sets it, and
        // `ilEmitOpsChecked`'s save/restore rolled the fail state back): use it as it
        // stands, at the statement the shape stands on.
        if (emittedReasonText.startsWith("unsupported: ")) {
            if (this.ilRefusalError != "") {
                this.failed = true
                this.error = this.ilRefusalError
                this.ilRefusalError = ""
                return
            }
            this.failFromInfo(info, emittedReasonText)
            return
        }
        // A report the *emitter* wrote carries its own position (`file:line:col:
        // unsupported: ...`): it is the author's too, and re-positioning it at the
        // declaration would lose the call site's line.
        if (emittedReasonText.indexOf(": unsupported: ") >= 0) {
            this.failed = true
            this.error = emittedReasonText
            return
        }
        val message: Str =
            `internal: the body of '@infoSymbolText' is not expressible in the IL (@emittedReasonText)`
        this.failFromInfo(info, message)
        return
    }
    // A lambda is a data class plus a free invoke method, which the text above *constructs*
    // but does not define: both go into the `closures` section, all of them before the
    // bodies, so no body needs a local class with an `auto operator()`.
    val classes: IlText = this.emitClosureClasses(unit)
    if (!classes.ok) {
        if (!this.failed) {
            val classesReasonText: Str = classes.reason
            this.failFromInfo(
                info, `internal: a closure class could not be written (@classesReasonText)`
            )
        }
        return
    }
    // The profiler's timer comes before the body's storage, so no jump can cross into its
    // scope (impl_specs/profiling.md). `measure` is false for a machine's methods.
    if (measure) {
        val preamble: Str = profPreamble(this.profIndexOf(info.symbol))
        if (preamble != "") {
            this.sections.appendLine(cgIndent(level), preamble)
        }
    }
    this.sections.appendText(emitted.text)
}
