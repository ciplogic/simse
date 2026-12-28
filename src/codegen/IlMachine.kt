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

// ---- A machine, lowered from the syntax (LinearFormMachine.kt, MachineIl.kt) ---------------

// A machine lowered from the syntax: the method's unit, with every field's use through the
// instance; the fields; and the function context the unit was lowered in.
data class IlMachineMade(var unit: IlUnit, var fields: List<IlMachineField>, var info: IlFunction)

// The field each parameter of a machine's function is in the instance, keyed by the class
// and the parameter's own name: the factory fills the instance from its parameters.
var ilMachineParamFields: Dictionary<Str, Str> = Dictionary<Str, Str>()

// A machine's method as the lowerer's body context: the instance is the frame's `self` - the
// class as `closureSymbol`, its declaration as `selfDecl` - the source's receiver a
// parameter named as the source names it (`this`), then the declaration's parameters, and
// what a plain function's context carries (`ilFunctionFor`). No types proved ahead: the
// lowerer types as it goes.
fun Emitter.ilMachineFor(
    fn: *CgFn, decl: *AstXmlNode, className: *Str, selfDecl: AstXmlNode, symbol: Str,
    facts: *SemFacts
): IlFunction {
    var info: IlFunction = IlFunction(
        decl, fn.receiver, symbol,
        Dictionary<Str, Str>(), selfDecl, List<Str>(), List<AstXmlNode>(),
        *className, Dictionary<Str, Bool>(), Dictionary<Str, AstXmlNode>(),
        facts, fn.templateParams, *ilNoTypes,
        Dictionary<Str, Bool>(), Dictionary<Str, Str>()
    )
    if (!xmlIsEmpty(fn.receiver)) {
        info.paramNames.append("this")
        info.paramTypes.append(ilReceiverTypeNode(fn.receiver))
    }
    val params: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    for (*param in params) {
        val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        info.paramNames.append(xmlAttr(param, AstNodeAttributeKind.Name))
        if (xmlIsEmpty(paramType)) {
            info.paramTypes.append(xmlEmptyNode())
        } else {
            info.paramTypes.append(*paramType)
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

// Whether op `at` is the kit's refusal: an `Unsupported` whose text says `yield:`, as the
// three the kit writes do - a `this` parameter that is not the receiver, a slot with no type
// (`LinearFormMachine.kt`), a `return` with a value (`emitReturn`). It is the kit's wherever
// it stands, a dead run included: a field is a member of a class, and is declared by its
// type. Any other refusal - a shape the lowerer has no arm for - is the body's own, as in any
// body: reported where it is spelled, and gone with the dead run it stands in. The prefix is
// the kit's own: the task's kit refuses with `suspend: ` (`Task.kt`), and the pass that takes
// its bodies asks for that prefix here.
fun ilIsMachineRefusal(il: *IlBody, at: Int): Bool {
    val op: IlOp = *il.ops[at]
    return op.kind == IlOpKind.Unsupported && ilUnsupportedText(il, op).startsWith("yield: ")
}

// A yielding function's machine: its `advance` lowered from the syntax, and the instance
// made from the ops.
fun Emitter.ilLowerYieldable(
    fn: *CgFn, decl: *AstXmlNode, className: *Str, facts: *SemFacts
): IlMachineMade {
    // The class is not registered yet - its fields are what the pass decides. The lowerer
    // needs to know only that the body is a method's: a declaration of the class with no
    // fields says so. The body's symbol is the class's own: a lambda in the body is named
    // after it (`<class>_closure<n>`, `lambdaOf`), at namespace scope, as the statement
    // rewrite stamped it.
    var provisional: AstXmlNode = AstXmlNode(
        AstNodeKind.DataClass, AstNodeCategory.DataClass, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    provisional.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, *className))
    var info: IlFunction = this.ilMachineFor(fn, decl, className, provisional, *className, facts)
    val body: List<AstXmlNode> = xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt)
    // No local may be named the frame's `self` or the instance's own fields.
    val reserved: List<Str> = listOf<Str>(
        "self", ilMachineBranchField(), ilMachineCurrentField(), ilMachineReceiverField()
    )
    val lowered: IlMachineBody = ilLowerMachine(*info, *body, fn.file, *reserved, IL_MACHINE_YIELD)
    // The kit's refusal, when it made one, is the report. It is taken here, before the pass
    // and the printer read the body: what the kit refused - a slot with no type - is to the
    // printer an internal error, and one that stands earlier in the body than the refusal.
    var u: Int = 0
    while (u < lowered.unit.body.ops.size() && !this.failed) {
        if (ilIsMachineRefusal(*lowered.unit.body, u)) {
            this.ilUnsupportedFailure(*lowered.unit.body, u)
        }
        u++
    }
    if (this.failed) {
        return IlMachineMade(lowered.unit, List<IlMachineField>(), info)
    }
    val instance: IlMachineInstance = ilMachineUnit(
        *lowered.unit.body, *lowered.resumes, lowered.receiverSlot
    )
    for (*field in instance.fields) {
        if (xmlIsEmpty(field.typeNode)) {
            // The lowering's own temporary, live at a resume or held by a field, that the
            // rules could not type: a field is declared by its type, so this is refused
            // rather than written `/*unsupported*/`.
            val fieldNameDiag: Str = field.name
            this.fail(decl, `yield: a value of no type ('@fieldNameDiag') would have to live in the machine across a yield`)
            break
        }
    }
    for (*field in instance.fields) {
        if (lowered.unit.body.vars[field.slot].kind == IlVarKind.Argument) {
            val source: Str = lowered.unit.body.vars[field.slot].name
            ilMachineParamFields.insert(`@className|@source`, *field.name)
        }
    }
    return IlMachineMade(lowered.unit, instance.fields, info)
}

// The field a parameter of a machine's function is in the instance, keyed by the class
// and the parameter's own name: the factory fills the instance from its parameters. A
// field keeps the frame's name unless that names a member of the machine or an earlier
// field (`ilMachineFieldName`); every parameter the pass made a field of is in the table.
fun ilMachineParamField(className: *Str, name: Str): Str {
    val found: *Str = ilMachineParamFields.getPtr(`@className|@name`)
    if (found != null) {
        return * found
    }
    return name
}

// The machine is a class the type pass never saw, so its fields are registered as a data
// class here for the spelling helpers: the branch and the current value the method's own,
// then what the pass made.
fun Emitter.registerMachineType(
    className: *Str, fields: *List<IlMachineField>, elementType: *AstXmlNode
): Unit {
    var declNode: AstXmlNode =
        AstXmlNode(AstNodeKind.DataClass, AstNodeCategory.DataClass, List<AstNodeAttribute>(), Array<AstXmlNode>())
    declNode.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, *className))
    var branchType: AstXmlNode = ilNamedTypeNode("Int")
    this.addMachineFieldNode(*declNode, "branch", *branchType)
    this.addMachineFieldNode(*declNode, "current", *elementType)
    for (*field in fields) {
        this.addMachineFieldNode(*declNode, *field.name, field.typeNode)
    }
    this.types.insert(*className, declNode)
    this.machineDecl = declNode
}

fun Emitter.addMachineFieldNode(declNode: *AstXmlNode, name: Str, typeNode: *AstXmlNode): Unit {
    var fieldNode: AstXmlNode =
        AstXmlNode(AstNodeKind.Field, AstNodeCategory.None, List<AstNodeAttribute>(), Array<AstXmlNode>())
    fieldNode.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    xmlAddChild(fieldNode, this.renameRole(typeNode, AstNodeKind.Type))
    xmlAddChild(declNode, this.renameRole(fieldNode, AstNodeKind.Field))
}

// The machine lowered from the syntax: its class, then the method that advances it.
fun Emitter.emitMachineLowered(
    fn: *CgFn, decl: *AstXmlNode, className: *Str, elementType: *AstXmlNode,
    made: *IlMachineMade, facts: *SemFacts
): Unit {
    this.sourceComment(decl)
    this.registerMachineType(className, *made.fields, elementType)
    // A generic function's machine is a class template: its fields are typed with the
    // function's type parameters, so they are declared where used (impl_specs/yield.md).
    // A machine receiver adds its own class parameter to both (`fnTemplateParams`).
    val tmplParams: List<Str> = this.fnTemplateParams(fn)
    // The closures the advance body constructs. The machine struct holds them *by value* (a
    // lambda local is a field), and the machine is emitted in the prototypes section - before
    // the `closures` section renders - so each class is defined right here, on the fly, with
    // its invoke declared: the struct that carries it and the body that calls it both see a
    // complete type. The later `emitClosureClasses` skips the marked structs.
    val savedClosureTable: Dictionary<Str, Str> = this.closureTypes
    var dryClosures: List<IlClosure> = List<IlClosure>()
    // And what the body answers for the whole class: a field no method reads, in no lambda of
    // one either, is left out of the struct below and out of the factory (`emitYieldable`),
    // and its stores are taken out of the method (`ilDropDeadFieldStores`). Asked by name,
    // whatever the base. Recorded on the planning stage's run too.
    var fieldReads: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    ilRecordFieldReads(*made.unit, *fieldReads)
    for (*held in made.unit.closures) {
        dryClosures.append(*held)
    }
    for (*field in made.fields) {
        if (field.name != "current" && !fieldReads.has(field.name)) {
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
    // advances it is a free *extension* function below (`advance(M* self)`), so the class is
    // an ordinary data class.
    if (tmpl != "") {
        this.line(0, tmpl)
    }
    this.line(0, `struct @className {`)
    this.line(1, "Int branch{};")
    val elemTypeText: Str = this.type(elementType)
    if (this.failed) {
        return
    }
    val currentNameText: Str = "current"
    this.line(1, `@elemTypeText @currentNameText{};`)
    for (*field in made.fields) {
        if (this.cgWalkedFieldDead(className, *field.name)) {
            // A `for` the walk rewrote kept its machine in this field, and builds none now.
            // Registered still (`registerMachineType`): the stores the rewrite takes out were
            // read. Where that loop holds a yield, the walk's counter is kept in the field
            // across it: an `Int`.
            if (this.cgWalkedCounterField(className, *field.name)) {
                val counterNameText: Str = field.name
                this.line(1, `Int @counterNameText{};`)
            }
            continue
        }
        if (ilMachineDeadFields.has(*className + "|" + field.name)) {
            // No body of the machine reads it.
            continue
        }
        // A field holding a closure spells the class the way the closure table says it
        // (`ns1_gen_closure1<T>` for a generic machine's) - the class is the lowering's,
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
    var classTypeText: Str = *className
    if (tmplParams.size() > 0) {
        val cgJoinText: Str = cgJoin(tmplParams, ", ")
        classTypeText = `@className<@cgJoinText>`
    }
    if (tmpl != "") {
        this.line(0, tmpl)
    }
    this.line(0, `Bool advance(@classTypeText* self) {`)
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
    classType.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, *className))
    this.selfType = classType
    this.curReturnType = elementType
    // The body is the unit the lowerer made and the pass rewrote, through the same passes as
    // any other; its function context now names the registered class.
    val info: IlFunction = this.ilMachineFor(
        fn, decl, className, this.machineDecl, *className, facts
    )
    if (ilShow()) {
        // `--showLinearRepresentation`: the method as a run without the flag emits it - a
        // second lowering, its own unit, as `dumpSyntaxUnit` lowers one (`IlCodeGen.kt`).
        // Never the unit about to be emitted: the dump runs the optimizer, the fusion, the
        // promotion, the reuse and the merge on what it is given, and a body passed through
        // them twice is not the one `emitUnit` reads.
        val shown: IlMachineMade = this.ilLowerYieldable(fn, decl, className, facts)
        this.dumpUnit(*shown.unit, facts)
    }
    this.emitUnit(*made.unit, *info, 1, false)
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
    // The one-method surface the `Yieldable` protocol names (`tryAdvance(current:
    // *TItem): Bool`): step, and when there is an element write it through the caller's
    // slot - the callee hands the element out instead of exposing a `current` field. A
    // wrapper over the machine's own step: `advance`/`current` stay the ABI the parse-time
    // `for` desugar reads, and every authored machine-receiver body calls this one
    // (`modules/linq`, `toValues`).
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

// A yielding function, emitted as the state machine it was lowered to
// (impl_specs/yield.md). It builds a machine on the stack and returns it by value, so a
// local iterator is a local struct; `&evens(n)` boxes a copy.
fun Emitter.emitYieldable(
    fn: *CgFn,
    decl: *AstXmlNode,
    className: *Str,
    classType: *Str,
    prototypeOnly: Bool,
    selfK: NameKind,
    selfTypePtr: *AstXmlNode,
    facts: *SemFacts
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
        val made: IlMachineMade = this.ilLowerYieldable(fn, decl, className, facts)
        if (this.failed) {
            return
        }
        if (!planning) {
            // The machine's fields hold machines by value, so its struct is written after
            // the functions that make them (`structWaits`); a field the walk left dead is
            // left out of the class (`emitMachineLowered`), and waits for nothing.
            var waits: Bool = this.holdsUnwrittenMachine(elementType)
            for (*field in made.fields) {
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
        this.emitMachineLowered(fn, decl, className, elementType, *made, facts)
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
    // A field no body of the machine reads is not in the class (`emitMachineLowered`):
    // nothing is stored into it here either.
    val declared: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    for (*param in declared) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        // The field carries another name than the parameter's when the parameter's own is a
        // member of the machine (`ilMachineFieldName`): the same rule the pass named it by.
        val paramFieldText: Str = ilMachineParamField(className, name)
        if (!ilMachineDeadFields.has(*className + "|" + paramFieldText)) {
            this.line(1, `machine.@paramFieldText = @name;`)
        }
    }
    if (!xmlIsEmpty(xmlChildPtr(decl, AstNodeKind.Receiver))
        && !ilMachineDeadFields.has(*className + "|" + ilMachineReceiverField())
    ) {
        // An extension function's receiver crosses a yield like any other value, so it is
        // a field the factory fills from its own `self` (`ilMachineReceiverField`).
        val receiverFieldText: Str = ilMachineReceiverField()
        this.line(1, `machine.@receiverFieldText = self;`)
    }
    if (!ilMachineDeadFields.has(*className + "|" + ilMachineBranchField())) {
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

// A task method as the extractor's body context: the `run()` of a lowered `suspend` body. Like a
// machine's method there is no declaration and the class travels as `selfDecl`, so `this.<field>`
// resolves to the task's own storage; the protocol is free functions (`tasks*`), so no header field
// or member is named by the body.
//
// `task` is a *pointer* for the same reason a machine method's record is: `IlFunction.inferredTypes`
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
    // taken as extracted, and each pass answers for any it adds. One of the form's own is
    // still a pass's: a machine's step comes from the field pass, and a slot it reads after
    // a resume is that pass's finding (`ilVerifyMachineStep`).
    var baseline: List<List<Str>> = List<List<Str>>()
    if (ilVerify()) {
        baseline = ilVerifyBaseline(unit)
        ilVerifyMachineStep(unit, *baseline)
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
        // The planning stage, a machine's method (`emitMachineLowered`): its text and its
        // closures are the prototype pass's, written with the class. What the plan wanted of
        // the body is above - the for-walk's rewrites, and the calls.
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
