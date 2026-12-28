// CgTask.kt
//
// The async/task lowering (`impl_specs/async.md`) and the driver's `run`. Extension
// methods on `Emitter` (Codegen.kt).

package codegen

import compiler

import sema
import common
import linear
import profiling
import resources

// The async side of the program (impl_specs/async.md): which names can suspend and what a call
// to each answers, plus the per-callee factory/result pair the lowering calls. The coloring is
// the driver's `--showAsync` pass, run here because the lowering is the emitter's.
fun Emitter.collectAsync(): Unit {
    var decls: List<AstXmlNode> = List<AstXmlNode>()
    var members: List<Bool> = List<Bool>()
    for (*input in this.inputs) {
        asyncCollect(input.module, decls, *members)
    }
    var reasons: List<Str> = List<Str>()
    val nodes: List<Str> = asyncColor(decls, reasons, *members)
    // The member colors first, so `asyncOwnsDecl` (which reads both tables) answers the same
    // whatever order the fixed point discovered the nodes in.
    for (*node in nodes) {
        // A member node colors for the ownership test alone (`asyncMemberColored`): no task
        // lowers for it - the parser refuses `suspend` on an extension, and a method that
        // reaches a suspension is refused where it is emitted (`emitTask`).
        if (node.startsWith(".")) {
            this.asyncMemberColored.insert(node.substr(1, node.size() - 1), true)
        }
    }
    for (*node in nodes) {
        if (node.startsWith(".")) {
            continue
        }
        // Only a name some *emitted* function carries (`asyncEmitted`): a prelude declaration the
        // program never reaches is not part of it, so it must not color anything.
        if (!this.asyncEmitted(node)) {
            continue
        }
        // The table's type is the *owning* declaration's (`asyncOwnsDecl`): the one that declares
        // `suspend` or whose body reaches a suspension - not the first declaration the name has,
        // which a collision puts in the prelude (`Span<T>.at` under a user's `suspend fun at`,
        // whose `T` would be the accessor's answer).
        var ret: AstXmlNode = xmlEmptyNode()
        var at: Int = 0
        for (*decl in decls) {
        if (asyncNodeOf(decl, members[at]) != node) {
            at++
            continue
        }
        at++
        if (!this.asyncOwnsDecl(decl)) {
            continue
        }
        ret = xmlChild(decl, AstNodeKind.ReturnType)
        break
    }
        // `Unit` is the absence of a value: the lowering gives such a task no `result` field
        // (`lowerTask`), so the table has to agree here or the accessor reads a field that was
        // never declared (`suspend fun f(): Unit` - the socket server's leaves).
        if (
            xmlKind(ret) == AstNodeCategory.TypeNamed
            && xmlAttr(ret, AstNodeAttributeKind.Name) == "Unit"
        ) {
            ret = xmlEmptyNode()
        }
        this.asyncFns.insert(node, ret)
    }
    if (this.asyncFns.size() == 0 && this.asyncMemberColored.size() == 0) {
        return
    }
    // A `suspend fun` has no value: it lowers to a task, and no function of its name is left
    // to call. One named where a value is expected - handed to a function, stored, returned -
    // reached an indirect call the name-level coloring cannot see, and C++ refused a name
    // that is not there (`C2065`). The compiler's report, at that use.
    for (*input in this.inputs) {
        if (!input.prelude) {
            // The report names the file its node is in (`fail` reads the current one).
            this.curFile = input.fileName
            this.asyncRefuseAsValue(input.module, 0)
        }
        if (this.failed) {
            return
        }
    }
    // The task runtime is reached by generated calls, not by the program's own, so the reach
    // is recorded here (the rule the `main` argument list's `append` follows).
    this.referencedNames.insert("simse_tasksFinish", true)
    val count: Int = this.functions.size()
    var i: Int = 0
    while (i < count) {
        val fn: *CgFn = *this.functions[i]
        i++
        if (this.asyncLowersAsTask(fn)) {
            this.addTaskHelpers(fn)
        }
    }
}

// Whether `decl` is a declaration the coloring lowered as *its* task: it declares `suspend`, or
// its own body reaches a colored node - the same walk `asyncColor` colors a node by. The
// coloring's fixed point is name-level within each of its two spaces (a plain call's free
// functions, a member call's methods and extensions), so a declaration that merely *shares* a
// colored name with one that suspends is colored too; lowering that one as a task refused the
// whole transpile inside the prelude (`Span<T>.at` under a user's `suspend fun at`:
// `suspend: an extension function is not supported yet`, src/rtl:23). Such a declaration is the
// plain function it was: it declares no suspension and none of its calls spells one under its
// own name, so no task exists for it and none is built. A call *site* still suspends by the
// name it spells (`tskIsSuspension`), which is the approximation the coloring documents - what
// this decides is only which declarations become tasks.
fun Emitter.asyncOwnsDecl(decl: *AstXmlNode): Bool {
    if (asyncDeclared(decl)) {
        return true
    }
    var callees: List<Str> = List<Str>()
    var own: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        own.insert(xmlAttr(param, AstNodeAttributeKind.Name), true)
    }
    asyncCallees(xmlChildPtr(decl, AstNodeKind.Body), callees, *own)
    for (*callee in callees) {
        if (this.asyncFns.has(callee) || this.asyncMemberColored.has(callee)) {
            return true
        }
    }
    return false
}

// Whether a function colors a node of its own and owns the color - the test `emitFunction`
// lowers it by: a free function against the plain table (the one a call site suspends by), a
// method or an extension against the member one, where the answer is the report that a
// suspending body's method has no task to lower into.
fun Emitter.asyncLowersAsTask(fn: *CgFn): Bool {
    val member: Bool = !xmlIsEmpty(fn.receiver) || fn.isMethod
    if (member) {
        if (!this.asyncMemberColored.has(fn.name)) {
            return false
        }
    } else {
        if (!this.asyncFns.has(fn.name)) {
            return false
        }
    }
    return this.asyncOwnsDecl(*fn.decl)
}

// Whether `node` names a suspending function where a value is expected: an `ExprName` that is
// not a call's callee, of a name the program reaches as suspending, and one the type pass
// gives no other type (a local that shadows the name is its own).
fun Emitter.asyncNamedAsValue(node: *AstXmlNode): Bool {
    if (xmlKind(node) != AstNodeCategory.ExprName || node.name == AstNodeKind.Callee) {
        return false
    }
    val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
    if (!this.asyncFns.has(name)) {
        return false
    }
    val named: AstXmlNode = this.cgOracleTypeIn(node, *this.reachLocalTypes)
    return xmlIsEmpty(named) || xmlKind(named) == AstNodeCategory.TypeFunction
}

// Every node of the program, for a suspending function's name used as a value.
fun Emitter.asyncRefuseAsValue(node: *AstXmlNode, depth: Int): Unit {
    if (depth > 128 || this.failed) {
        return
    }
    if (this.asyncNamedAsValue(node)) {
        val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
        this.fail(
            node,
            "suspend: '" + name + "' is a `suspend fun` and has no value to pass on - it lowers to a task,"
                    + " and no function of its name is left to call; call it by name"
        )
        return
    }
    for (*child in node.Children) {
        this.asyncRefuseAsValue(child, depth + 1)
    }
}

// The type a call to `name` answers, or an empty node for `Unit`; an empty node for a name that
// cannot suspend at all (the two are told apart by `asyncFns.has`).
fun Emitter.asyncReturn(name: *Str): AstXmlNode {
    if (!this.asyncFns.has(name)) {
        return xmlEmptyNode()
    }
    return * this.asyncFns.getPtr(name)
}

fun Emitter.asyncBase(fn: *CgFn): Str {
    return this.qualify(fn.packageName, fn.name)
}

fun Emitter.asyncTaskClass(fn: *CgFn): Str {
    return this.asyncBase(fn) + "_task"
}

fun Emitter.asyncFactory(fn: *CgFn): Str {
    return this.asyncBase(fn) + "Task"
}

fun Emitter.asyncResult(fn: *CgFn): Str {
    return this.asyncBase(fn) + "_smResult"
}

// The two generated symbols a suspension reaches: `<f>_smNew` (the factory) and `<f>_smResult`
// (the value accessor, only when the callee answers one). Registered as ordinary functions so
// `call` spells them and the prototype pass writes them; `emitTask` writes their definitions.
fun Emitter.addTaskHelpers(fn: *CgFn): Unit {
    // Read what is needed from `fn` *before* anything is appended: `addFunction` grows
    // `this.functions`, which moves it - a pointer taken into that list does not survive the
    // append (this is what made a self-recursive (or just unlucky) suspend program crash the
    // compiler non-deterministically).
    val taskName: Str = fn.name
    val taskFile: Str = fn.file
    val taskPackage: Str = fn.packageName
    val decl: *AstXmlNode = *fn.decl
    // The program spells this factory itself (`tasksSpawn(sizeOfTask(s))`): what it hands a
    // spawned child by value is copied into the task (`emitTaskTwin`). Reachability ran before
    // this (`collectProgramNames`), so the name is the program's own - no rewrite spells it yet.
    if (this.referencedNames.has(taskName + "Task")) {
        this.taskTwins.insert(taskName, true)
    }
    var factory: AstXmlNode = AstXmlNode(
        AstNodeKind.Function, AstNodeCategory.Function, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    factory.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, taskName + "Task"))
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        var copied: AstXmlNode = copy(param)
        copied.name = AstNodeKind.Param
        xmlAddChild(factory, copied)
    }
    // The factory answers the opaque handle a caller holds: a `RawPtr` (`*Unit`), never the
    // task type - the caller passes it back to the protocol and never dereferences it.
    var factoryReturn: AstXmlNode = ilPointerNode(this.namedTypeExpr("Unit"))
    factoryReturn.name = AstNodeKind.ReturnType
    xmlAddChild(factory, factoryReturn)
    val ret: AstXmlNode = this.asyncReturn(taskName)
    var accessor: AstXmlNode = AstXmlNode(
        AstNodeKind.Function, AstNodeCategory.Function, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    var hasAccessor: Bool = false
    if (!xmlIsEmpty(ret)) {
        hasAccessor = true
        accessor.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, taskName + "_smResult"))
        var handle: AstXmlNode = AstXmlNode(
            AstNodeKind.Param, AstNodeCategory.None, List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        handle.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, "_sm_h"))
        xmlAddChild(handle, ilPointerNode(this.namedTypeExpr("Unit")))
        xmlAddChild(accessor, handle)
        var accessorReturn: AstXmlNode = ret
        accessorReturn.name = AstNodeKind.ReturnType
        xmlAddChild(accessor, accessorReturn)
    }
    this.addFunction(factory, xmlEmptyNode(), taskFile, List<Str>(), false, taskPackage, false)
    if (this.failed || !hasAccessor) {
        return
    }
    this.addFunction(accessor, xmlEmptyNode(), taskFile, List<Str>(), false, taskPackage, false)
}

// A suspending function, emitted as the task it was lowered to (impl_specs/async.md). The
// struct is declared on the prototype pass and defined on the body pass, so a `run()` that
// calls another task's factory is always preceded by every factory's prototype.
fun Emitter.emitTask(fn: *CgFn, decl: *AstXmlNode, prototypeOnly: Bool, facts: *SemFacts): Unit {
    val isMain: Bool = xmlIsEmpty(fn.receiver) && fn.name == "main"
    if (!xmlIsEmpty(fn.receiver)) {
        this.fail(decl, "suspend: an extension function is not supported yet")
        return
    }
    if (fn.templateParams.size() > 0) {
        this.fail(decl, "suspend: a generic suspending function is not supported yet")
        return
    }
    if (isMain && cgIsMainArgs(decl)) {
        this.fail(decl, "suspend: a `main(args)` that suspends is not supported yet")
        return
    }
    val className: Str = this.asyncTaskClass(fn)
    val lowered: CgTaskLowered = this.ilTaskLowered(fn, decl, facts)
    if (this.failed) {
        return
    }
    val task: TskTask = lowered.task
    val made: IlTaskMade = lowered.made
    // The span binding on the form (linear/SpanHoistIl.kt) keeps a span in a field of the
    // state where the loop suspends inside. The class is the prototype pass's and its type
    // is registered on the body pass, each before that pass walks the body: so the body is
    // read before either (`ilSpanReadTask`) - once, on the prototype pass with the walk off,
    // or in the for-walk's planning stage, which is a body pass before `ilForWalkPlanned` -
    // and what it needs is added to the lowering's fields (`taskSpanFields`): written with
    // the struct, named by the registered type.
    if (!ilForWalkPlanned && (prototypeOnly || this.countingIlCalls)) {
        this.ilSpanReadTask(fn, className, *task, *made, facts)
    }
    this.taskSpanFields(className, *task)
    if (prototypeOnly) {
        // The struct's fields hold machines by value, so it is written after the functions
        // that make them (`structWaits`) - which may be later in the pass.
        // A `for` the for-walk rewrote kept its machine in a field of the state object, and
        // builds none now: the field is left out, and waits for nothing.
        // (`Emitter.cgWalkedFieldDead`, CgReach.kt.)
        var waits: Bool = false
        for (*field in task.fields) {
            if (!this.cgWalkedFieldDead(className, field.member)
                && this.holdsUnwrittenMachine(field.typeNode)
            ) {
                waits = true
            }
        }
        if (this.structWaits(className, waits)) {
            return
        }
        this.sourceComment(decl)
        this.line(0, `struct @className : simse_tasks::Task {`)
        for (*field in task.fields) {
            if (this.cgWalkedFieldDead(className, field.member)) {
                // Where the loop holds a suspension, the walk's counter is kept in the field
                // across it: an `Int`.
                if (this.cgWalkedCounterField(className, field.member)) {
                    val counterMemberText: Str = field.member
                    this.line(1, `Int @counterMemberText{};`)
                }
                continue
            }
            val typeText: Str = this.type(field.typeNode)
            val fieldMemberText: Str = field.member
            this.line(1, `@typeText @fieldMemberText{};`)
            if (this.failed) {
                return
            }
        }
        // The copies a spawned child owns (`emitTaskTwin`), and the twin's declaration beside
        // the struct that holds them.
        val copies: List<CgTaskCopy> = this.taskTwinCopies(fn, decl, *task)
        for (copy in copies) {
            val ownedText: Str = copy.typeText
            val ownedNameText: Str = copy.owned
            this.line(1, `@ownedText @ownedNameText{};`)
        }
        this.line(1, "void run() override;")
        this.line(0, "};")
        this.line(0, "")
        if (copies.size() > 0) {
            val twinParams: List<Str> = this.taskTwinParams(decl, *copies)
            val factoryText: Str = this.asyncFactory(fn)
            val cgJoinText: Str = cgJoin(twinParams, ", ")
            this.line(0, `RawPtr @factoryText(@cgJoinText);`)
            this.line(0, "")
        }
        return
    }
    this.registerTaskType(className, *task)
    this.sourceComment(decl)
    this.line(0, `void @className::run() {`)
    // A C++ member function: the task's own storage is `this->`, the way a machine's method
    // reads it (there is no `self` parameter).
    val savedClosure: Bool = this.inClosureMethod
    val savedSelfKind: NameKind = this.selfKind
    val savedSelfType: AstXmlNode = this.selfType
    val savedReturn: AstXmlNode = this.curReturnType
    this.inClosureMethod = true
    this.selfKind = NameKind.Value
    this.selfType = this.namedTypeExpr(className)
    this.curReturnType = this.asyncReturn(fn.name)
    if (ilShow()) {
        val returnNodeDiag: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.ReturnType)
        var hasValueDiag: Bool = !xmlIsEmpty(returnNodeDiag)
        if (hasValueDiag && xmlKind(returnNodeDiag) == AstNodeCategory.TypeNamed
            && xmlAttr(returnNodeDiag, AstNodeAttributeKind.Name) == "Unit"
        ) {
            hasValueDiag = false
        }
        var returnDiag: AstXmlNode = xmlEmptyNode()
        if (hasValueDiag) {
            returnDiag = * returnNodeDiag
        }
        val shown: IlTaskMade = this.ilLowerTaskable(
            fn, decl, className, facts, hasValueDiag, returnDiag
        )
        this.dumpUnit(*shown.unit, facts)
    }
    this.emitUnit(*made.unit, *made.info, 1, false)
    this.inClosureMethod = savedClosure
    this.selfKind = savedSelfKind
    this.selfType = savedSelfType
    this.curReturnType = savedReturn
    if (this.failed) {
        return
    }
    this.line(0, "}")
    this.emitTaskFactory(fn, decl, className, *task)
    this.emitTaskAccessor(fn, className, *task)
    if (isMain) {
        this.emitAsyncMain(fn, className, *task)
    }
}

// A task lowered: its fields and body (`TskTask`), and the unit the lowerer made and the
// pass made the instance from (`IlTaskMade`).
data class CgTaskLowered(var task: TskTask, var made: IlTaskMade)

// A task lowered from the syntax: `ilLowerTaskable` below.
fun Emitter.ilLowerTaskable(
    fn: *CgFn, decl: *AstXmlNode, className: *Str, facts: *SemFacts,
    hasValue: Bool, returnType: AstXmlNode
): IlTaskMade {
    var provisional: AstXmlNode = AstXmlNode(
        AstNodeKind.DataClass, AstNodeCategory.DataClass,
        List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    provisional.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, *className))
    val info0: IlFunction = this.ilMachineFor(
        fn, decl, className, provisional, `@className::run`, facts
    )
    val body: List<AstXmlNode> = xmlChildren(xmlChildPtr(decl, AstNodeKind.Body), AstNodeKind.Stmt)
    val reserved: List<Str> = listOf<Str>(
        "self", "branch", "status", "parent", "refcount", "loop", "home", "orphan", "result"
    )
    var lowered: IlMachineBody = ilLowerMachine(
        *info0, *body, fn.file, *reserved, IL_MACHINE_TASK, *this.asyncFns, hasValue, returnType
    )
    // The kit's refusals (`suspend: `) are the report, wherever they stand in the body.
    var u: Int = 0
    while (u < lowered.unit.body.ops.size() && !this.failed) {
        val op: *IlOp = *lowered.unit.body.ops[u]
        if (op.kind == IlOpKind.Unsupported
            && ilUnsupportedText(*lowered.unit.body, op).startsWith("suspend: ")
        ) {
            this.ilUnsupportedFailure(*lowered.unit.body, u)
        }
        u++
    }
    if (this.failed) {
        return IlTaskMade(
            TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()),
            lowered.unit, List<IlMachineField>(), info0, -1, List<Str>()
        )
    }
    // A task that answers a view must not hand out a view of its own storage.
    val refusal: IlTaskReturnRefusal = ilTaskReturnRefusal(
        *lowered.unit.body, *lowered.taskReturns, returnType, facts
    )
    if (refusal.message != "") {
        val savedLine: Int = this.ilAtLine
        val savedCol: Int = this.ilAtCol
        this.ilAtLine = refusal.line
        this.ilAtCol = refusal.col
        var at: AstXmlNode = AstXmlNode(
            AstNodeKind.Expr, AstNodeCategory.None, this.ilPosAttrs(), Array<AstXmlNode>()
        )
        this.fail(at, refusal.message)
        this.ilAtLine = savedLine
        this.ilAtCol = savedCol
        return IlTaskMade(
            TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()),
            lowered.unit, List<IlMachineField>(), info0, -1, List<Str>()
        )
    }
    val instance: IlMachineInstance = ilMachineUnitKind(
        *lowered.unit.body, *lowered.resumes, lowered.receiverSlot, IL_MACHINE_TASK
    )
    var fields: List<TskField> = List<TskField>()
    for (*field in instance.fields) {
        if (xmlIsEmpty(field.typeNode)) {
            val fieldNameDiag: Str = field.name
            this.fail(
                decl,
                `suspend: a value of no type ('@fieldNameDiag') would have to live in the task across a suspension`
            )
            return IlTaskMade(
                TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()),
                lowered.unit, List<IlMachineField>(), info0, -1, List<Str>()
            )
        }
        var source: Str = ""
        if (field.slot >= 0 && field.slot < lowered.sourceNames.size()) {
            source = lowered.sourceNames[field.slot]
        }
        if (source == "" && field.slot >= 0 && field.slot < lowered.unit.body.vars.size()) {
            source = lowered.unit.body.vars[field.slot].name
        }
        fields.append(TskField(source, field.name, field.typeNode))
    }
    var info: IlFunction = info0
    for (*field in fields) {
        info.stateNames.insert(field.member, field.name)
    }
    val task: TskTask = TskTask(
        fields, List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()
    )
    return IlTaskMade(task, lowered.unit, instance.fields, info, lowered.resultSlot, lowered.sourceNames)
}

// The task as the scan lowered it (`IlConstScan.kt`), copied from `ilHeldTasks` when it is
// there: every pass that needs the task takes the one lowering. The copy keeps the held form
// untouched: each pass runs its own rewrites on its copy.
fun Emitter.ilTaskLowered(fn: *CgFn, decl: *AstXmlNode, facts: *SemFacts): CgTaskLowered {
    if (this.structAt >= 0) {
        val held: *CgTaskLowered = this.ilHeldTasks.getPtr(this.structAt)
        if (held != null) {
            return * held
        }
    }
    val lowered: CgTaskLowered = this.lowerTask(fn, decl, facts)
    if (!this.failed && this.structAt >= 0) {
        this.ilHeldTasks.insert(this.structAt, lowered)
    }
    return lowered
}

// The body lowered to a task: the fields, the `run()` body, and the frame the pass made.
// Computed per pass (the struct is written on the prototype pass, `run()` on the body
// pass), which is the same body twice and deterministic each time.
fun Emitter.lowerTask(fn: *CgFn, decl: *AstXmlNode, facts: *SemFacts): CgTaskLowered {
    val returnNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.ReturnType)
    var hasValue: Bool = !xmlIsEmpty(returnNode)
    if (hasValue && xmlKind(returnNode) == AstNodeCategory.TypeNamed
        && xmlAttr(returnNode, AstNodeAttributeKind.Name) == "Unit"
    ) {
        hasValue = false
    }
    val body: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Body)
    if (xmlIsEmpty(body)) {
        this.fail(
            decl,
            "suspend: a body-less `suspend` declaration has no lowering yet (the leaves arrive with the file and socket steps)"
        )
        return CgTaskLowered(
            TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()),
            IlTaskMade(
                TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()),
                IlUnit(ilEmptyBody(), List<IlBody>(), List<IlClosure>()),
                List<IlMachineField>(), ilTaskEmptyInfo(), -1, List<Str>()
            )
        )
    }
    if (linHasYield(xmlChildren(body, AstNodeKind.Stmt))) {
        this.fail(
            decl,
            "suspend: a body that both yields and awaits is not supported (a `yield` returns to the consumer, an await to the scheduler: one body cannot be lowered as both)"
        )
        return CgTaskLowered(
            TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()),
            IlTaskMade(
                TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode()),
                IlUnit(ilEmptyBody(), List<IlBody>(), List<IlClosure>()),
                List<IlMachineField>(), ilTaskEmptyInfo(), -1, List<Str>()
            )
        )
    }
    var resultType: AstXmlNode = xmlEmptyNode()
    if (hasValue) {
        resultType = * returnNode
    }
    val className: Str = this.asyncTaskClass(fn)
    val made: IlTaskMade = this.ilLowerTaskable(fn, decl, className, facts, hasValue, resultType)
    if (this.failed) {
        return CgTaskLowered(made.task, made)
    }
    return CgTaskLowered(made.task, made)
}

// An empty function context for a task that was refused before it was lowered.
fun ilTaskEmptyInfo(): IlFunction {
    var node: AstXmlNode = xmlEmptyNode()
    return IlFunction(
        node, node, "", Dictionary<Str, Str>(), node, List<Str>(), List<AstXmlNode>(), "",
        Dictionary<Str, Bool>(), Dictionary<Str, AstXmlNode>(), null, List<Str>(), *ilNoTypes,
        Dictionary<Str, Bool>(), Dictionary<Str, Str>()
    )
}

// The task class as the type pass sees it: a data class with the task's own fields, so a
// body's `this.<name>` resolves. The header (`branch`, ...) is the runtime's and the protocol
// is free functions, so nothing here spells it.
fun Emitter.registerTaskType(className: *Str, task: TskTask): Unit {
    var declNode: AstXmlNode = AstXmlNode(
        AstNodeKind.DataClass, AstNodeCategory.DataClass, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    declNode.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, className))
    // `branch` is the runtime's `Task` field, not the class's own: registering it as a field of
    // the view is what lets the dispatcher read `this.branch` (the machine's own shape).
    var branchNode: AstXmlNode = AstXmlNode(
        AstNodeKind.Field, AstNodeCategory.None, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    branchNode.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, "branch"))
    xmlAddChild(branchNode, this.renameRole(this.namedTypeExpr("Int"), AstNodeKind.Type))
    xmlAddChild(declNode, this.renameRole(branchNode, AstNodeKind.Field))
    for (*field in task.fields) {
        var fieldNode: AstXmlNode = AstXmlNode(
            AstNodeKind.Field, AstNodeCategory.None, List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        fieldNode.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, field.member))
        xmlAddChild(fieldNode, this.renameRole(field.typeNode, AstNodeKind.Type))
        xmlAddChild(declNode, this.renameRole(fieldNode, AstNodeKind.Field))
    }
    this.types.insert(className, declNode)
    this.machineDecl = declNode
}

// The spans the binding on the form keeps in fields of this task's state
// (linear/SpanHoistIl.kt, `ilSpanStateFields`): appended to the lowering's fields where they
// are not yet. Written with the struct on the prototype pass, registered with the type on
// the body pass - by which a read's spelling infers the field's type and goes through the
// span's own pointer, and the class writer's loops need nothing of their own.
fun Emitter.taskSpanFields(className: *Str, task: *TskTask): Unit {
    for (*field in ilSpanStateFieldsOf(className)) {
        var there: Bool = false
        for (*own in task.fields) {
        if (own.member == field.name) {
            there = true
        }
    }
        if (!there) {
            task.fields.append(TskField(field.name, field.name, field.typeNode))
        }
    }
}

// The prototype pass - or the for-walk's planning stage - reads a task's `run()` before its
// class is written and its type registered: the frame as the body pass makes it
// (`ilTaskMethod`, over the type registered as it is there), the unit extracted from it, and
// the pass over that recording what the body needs of the class (`ilSpanReadUnit`). Nothing
// is written.
fun Emitter.ilSpanReadTask(
    fn: *CgFn, className: *Str, task: *TskTask, made: *IlTaskMade, facts: *SemFacts
): Unit {
    val savedDecl: AstXmlNode = this.machineDecl
    this.registerTaskType(className, *task)
    ilSpanReadUnit(*made.unit, *made.info)
    this.machineDecl = savedDecl
}

// The factory: build the task, hand it the loop, fill its parameters from the call's. It does
// not run the body - the loop does, once - and does not park the task: `tasksSuspendAt` does,
// because only the caller knows the branch to resume at.
fun Emitter.emitTaskFactory(fn: *CgFn, decl: *AstXmlNode, className: *Str, task: *TskTask): Unit {
    val params: List<Str> = this.parameterList(fn, decl)
    if (this.failed) {
        return
    }
    // The task handle the caller holds is opaque: a `RawPtr`, never the task type.
    val asyncFactoryText: Str = this.asyncFactory(fn)
    val cgJoinText: Str = cgJoin(params, ", ")
    this.line(0, `RawPtr @asyncFactoryText(@cgJoinText) {`)
    this.line(1, `@className* task = new @className();`)
    this.line(1, "task->loop = &simse_tasks::taskLoop();")
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        val memberOfText: Str = task.memberOf(name)
        this.line(1, `task->@memberOfText = @name;`)
    }
    this.line(1, "return (RawPtr) task;")
    this.line(0, "}")
    this.emitTaskTwin(fn, decl, className, *task)
}

// A borrowed container the factory's twin takes by value: the parameter's name, the task
// member its address is read through, the member the copy lives in, and the copy's C++ type.
data class CgTaskCopy(
    var name: Str,
    var member: Str,
    var owned: Str,
    var typeText: Str
)

// Whether a type is a container that owns its storage - `Str`, `List`, `Array`, `Dictionary` -
// so a copy of it is storage of its own. A view is not: a copy of a `Span` still looks into
// the original's.
fun cgOwningContainer(typeNode: *AstXmlNode): Bool {
    val outer: Str = semOuterTypeName(typeNode)
    return outer == "Str" || outer == "List" || outer == "Array" || outer == "Dictionary"
}

// The copy of parameter `name` among `copies`, or null.
fun cgCopyOf(copies: *List<CgTaskCopy>, name: Str): *CgTaskCopy {
    for (*copy in copies) {
        if (copy.name == name) {
            return copy
        }
    }
    return null
}

// The containers the factory's twin takes by value: the callee's parameters that are pointers
// to a container owning its storage (what the borrow rule makes of one the body only reads),
// for a factory the program spells itself. Nothing for any other factory - an awaited call
// passes an address, and is emitted as it always was.
fun Emitter.taskTwinCopies(fn: *CgFn, decl: *AstXmlNode, task: *TskTask): List<CgTaskCopy> {
    var copies: List<CgTaskCopy> = List<CgTaskCopy>()
    if (!this.taskTwins.has(fn.name)) {
        return copies
    }
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        val typeNode: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (xmlIsEmpty(typeNode) || xmlKind(typeNode) != AstNodeCategory.TypePointer) {
            continue
        }
        val pointee: *AstXmlNode = xmlChildPtr(typeNode, AstNodeKind.Inner)
        if (xmlIsEmpty(pointee) || !cgOwningContainer(pointee)) {
            continue
        }
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        val typeText: Str = this.type(pointee)
        copies.append(CgTaskCopy(name, task.memberOf(name), "_sm_own" + copies.size().toString(), typeText))
    }
    return copies
}

// The twin's parameters: the callee's, with each copied container by value.
fun Emitter.taskTwinParams(decl: *AstXmlNode, copies: List<CgTaskCopy>): List<Str> {
    var params: List<Str> = List<Str>()
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        val copy: *CgTaskCopy = cgCopyOf(*copies, name)
        if (copy != null) {
            val copyTypeText: Str = copy.typeText
            params.append(`@copyTypeText @name`)
        } else {
            val typeText: Str = this.type(xmlChildPtr(param, AstNodeKind.Type))
            params.append(`@typeText @name`)
        }
    }
    return params
}

// The factory's twin, for a child the program spawns itself (`tasksSpawn(sizeOfTask(s))`): the
// borrowed containers by value, each copied into a field the task owns, and the borrowed field
// pointed at the copy. A spawned child is parentless - nothing keeps the spawner alive for it -
// so what it reads has to be its own. A call by address (`sizeOfTask(*s)`) still reaches the
// factory above: the pointer is the programmer's. C++ picks the overload by the argument.
fun Emitter.emitTaskTwin(
    fn: *CgFn, decl: *AstXmlNode, className: *Str, task: *TskTask
): Unit {
    val copies: List<CgTaskCopy> = this.taskTwinCopies(fn, decl, task)
    if (copies.size() == 0) {
        return
    }
    val params: List<Str> = this.taskTwinParams(decl, *copies)
    val factoryText: Str = this.asyncFactory(fn)
    val cgJoinText: Str = cgJoin(params, ", ")
    this.line(0, `RawPtr @factoryText(@cgJoinText) {`)
    this.line(1, `@className* task = new @className();`)
    this.line(1, "task->loop = &simse_tasks::taskLoop();")
    for (*param in xmlChildren(decl, AstNodeKind.Param)) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        val copy: *CgTaskCopy = cgCopyOf(*copies, name)
        if (copy != null) {
            val ownedText: Str = copy.owned
            val memberText: Str = copy.member
            this.line(1, `task->@ownedText = @name;`)
            this.line(1, `task->@memberText = simse_addressOf(task->@ownedText);`)
        } else {
            val memberOfText: Str = task.memberOf(name)
            this.line(1, `task->@memberOfText = @name;`)
        }
    }
    this.line(1, "return (RawPtr) task;")
    this.line(0, "}")
}

// The value accessor: the caller reads the child's `result` through it, because it holds the
// handle opaquely (a `RawPtr`) and never the task type.
fun Emitter.emitTaskAccessor(fn: *CgFn, className: *Str, task: *TskTask): Unit {
    var ret: AstXmlNode = this.asyncReturn(fn.name)
    if (xmlIsEmpty(ret)) {
        return
    }
    val retText: Str = this.type(ret)
    if (this.failed) {
        return
    }
    val asyncResultText: Str = this.asyncResult(fn)
    this.line(0, `@retText @asyncResultText(RawPtr _sm_h) {`)
    val memberOfText2: Str = task.memberOf("result")
    this.line(1, `return ((@className*) _sm_h)->@memberOfText2;`)
    this.line(0, "}")
}

// A suspending `main` is the root task: build it, hand it to the loop, drive until it is done,
// and answer its result as the exit code.
fun Emitter.emitAsyncMain(fn: *CgFn, className: *Str, task: *TskTask): Unit {
    var ret: AstXmlNode = this.asyncReturn(fn.name)
    this.line(0, "")
    this.line(0, "int main() {")
    if (this.needsStaticInit()) {
        this.line(1, "simse_initStatics();")
    }
    val asyncFactoryText2: Str = this.asyncFactory(fn)
    this.line(1, `@className* simse_root = (@className*) @asyncFactoryText2();`)
    this.line(1, "simse_tasksStart(simse_root);")
    this.line(1, "simse_tasksRunLoop();")
    this.line(1, "int simse_rc = 0;")
    if (!xmlIsEmpty(ret)) {
        val memberOfText3: Str = task.memberOf("result")
        this.line(1, `simse_rc = (int) simse_root->@memberOfText3;`)
    }
    this.line(1, "simse_root->release();")
    this.line(1, "return simse_rc;")
    this.line(0, "}")
    this.referencedNames.insert("simse_tasksFinish", true)
}

// The emission's steps for the `time` topic, banked as each next one starts (`run()` marks
// them; Driver.kt has the compile's stages and LinearForm.kt the IL's phases inside
// `Bodies`).
enum class CgStep {
    Collect,
    Tables,
    Types,
    Statics,
    Prototypes,
    Initializers,
    Bodies,
    Generators
}

var cgStepNow: CgStep = CgStep.Collect
var cgStepMarkedAt: Int64 = 0
var cgStepMicros: List<Int64> = cgEmptyStepMicros()

fun cgEmptyStepMicros(): List<Int64> {
    val zero: Int64 = 0
    var totals: List<Int64> = List<Int64>()
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    return totals
}

// The emission begins: the first step starts, nothing is banked.
fun cgStepStart(): Unit {
    if (diagOn("time")) {
        cgStepNow = CgStep.Collect
        cgStepMarkedAt = nowMicros()
    }
}

// The step under way is banked, and `step` begins. Nothing is read unless the topic is on.
fun cgStepNext(step: CgStep): Unit {
    if (!diagOn("time")) {
        return
    }
    cgStepBank()
    cgStepNow = step
}

fun cgStepBank(): Unit {
    if (!diagOn("time")) {
        return
    }
    val now: Int64 = nowMicros()
    val at: Int = cgStepNow.toInt()
    cgStepMicros[at] = cgStepMicros[at] + (now - cgStepMarkedAt)
    cgStepMarkedAt = now
}

// The eight steps in milliseconds and their sum: what the `time` topic prints between the
// compile's stages and the IL's phases.
fun cgStepReport(): Str {
    val total: Int64 = cgStepMicros[0] + cgStepMicros[1] + cgStepMicros[2] + cgStepMicros[3]
    +cgStepMicros[4] + cgStepMicros[5] + cgStepMicros[6] + cgStepMicros[7]
    val collectText: Str = (cgStepMicros[0] / 1000).toString()
    val tablesText: Str = (cgStepMicros[1] / 1000).toString()
    val typesText: Str = (cgStepMicros[2] / 1000).toString()
    val staticsText: Str = (cgStepMicros[3] / 1000).toString()
    val prototypesText: Str = (cgStepMicros[4] / 1000).toString()
    val initializersText: Str = (cgStepMicros[5] / 1000).toString()
    val bodiesText: Str = (cgStepMicros[6] / 1000).toString()
    val generatorsText: Str = (cgStepMicros[7] / 1000).toString()
    val totalText: Str = (total / 1000).toString()
    return `emission's steps in ms: collection=@collectText, tables=@tablesText, types=@typesText, statics=@staticsText, prototypes=@prototypesText, initializers=@initializersText, bodies=@bodiesText, generators and rendering=@generatorsText - together @totalText`
}

fun Emitter.run(): Res<Str> {
    if (diagOn("codegen")) {
        val inputsDiag: Str = this.inputs.size().toString()
        diagTrace("codegen", `emitting @inputsDiag input module(s)`)
    }
    cgStepStart()
    this.collect()
    // The facts the semantic oracle reads (sema/TypeInfer.kt), one value per program:
    // built right after collection so both reachability and emission share one oracle
    // (`impl_specs/linear-form-plan.md`, step 7).
    val facts: SemFacts = this.collectFacts()
    val savedFacts: *SemFacts = cgSemFacts
    cgSemFacts = * facts
            // The protocol implementations the dispatch sets will reach must count as reached
            // *before* the reached-name fixpoint runs (`CgProtocol.kt`): a prelude body the glue
            // reaches calls its own callees, and the fixpoint is what pulls those in - after it,
            // `StrView.toString` would be emitted while the `size`/`substr` it calls are not.
            this.collectProtocolReach()
    // Reachability before the coloring: `collectAsync` keeps only the suspending declarations
    // the program reaches, which is what tells a prelude `suspend fun` from one of the
    // program's own.
    this.collectProgramNames()
    // The for-walk asks the reach again of the forms later, and starts from what this left
    // (`reachAfterWalk`, CgReach.kt).
    this.reachAfterNames()
    if (diagOn("codegen")) {
        val reachDiag: Str = this.referencedNames.size().toString()
        diagTrace("codegen", `@reachDiag name(s) reached for emission`)
    }
    // The concat trio's reach, before `emitFunctions` decides it (`ilConcatReachScan`'s
    // header says why this cannot wait for the fusion itself).
    this.ilConcatReachScan()
    this.collectAsync()
    // A `suspend fun` named as a value is refused there (`asyncRefuseAsValue`).
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    if (diagOn("async")) {
        val asyncDiag: Str = this.asyncFns.size().toString()
        diagTrace("async", `@asyncDiag task function(s) colored`)
    }
    cgStepNext(CgStep.Tables)
    // The assembly phases, in order (impl_specs/generators.md): includes, support,
    // profile, types, strings, resources, forward, statics, prototypes, closures, init,
    // bodies. `support` and `forward` are not begun here because a generator writes them,
    // and `closures` is written by the emitter's body pass (`emitClosureClasses`).
    this.sections.begin("includes")
    this.preludeText()
    this.emitNativeDeclarations()
    // Sorting is what makes the indices canonical, so the table does not depend on the
    // order the walk met literals in. The resources are literals too, pooled before the sort.
    this.collectResourceLiterals()
    this.literals.sort()
    this.sections.begin("profile")
    this.emitProfileText()
    this.sections.begin("strings")
    this.emitStringTable()
    if (diagOn("codegen")) {
        val stringsDiag: Str = this.literals.count().toString()
        diagTrace("codegen", `string table: @stringsDiag literal(s)`)
    }
    this.sections.begin("resources")
    this.emitResourceTable()
    // The planning stage (`planProgramBodies`, CgReach.kt), with the walk on only: the
    // program's definitions are written now, into captures the bodies pass performs
    // (`replayPlanned`), and the reach is asked again of their forms. So it stands before
    // anything depends on the reach: the types, the statics, the prototypes. The literals
    // are pooled and sorted above, which a definition's text reads. Its time is the bodies'.
    cgStepNext(CgStep.Bodies)
    // The program's constant globals (`linear/ConstGlobals.kt`), read off the lowered ops of
    // every body (`ilConstScanForm`, IlConstScan.kt): each body is lowered once, here,
    // before the optimizer's constant fold first reads the table (`ConstIl.kt`), and a plain
    // body's form is kept for its own emission (`Emitter.ilHeldUnits`). One table per
    // program: a property of the whole.
    ilConstGlobalsReset()
    for (*input in this.inputs) {
        ilConstScanDecls(*input.module)
    }
    this.ilConstScanForm(facts)
    // The escape (retention) table on the form (`linear/EscapeIl.kt`), read by the stack
    // promotion during the bodies' emission: the fixpoint over the held units' ops, where
    // every body was lowered once above and no optimizer pass has touched it yet.
    this.ilEscapeScan()
    // The out-parameter set reads the held bodies' value names (`collectSretFns`), so it
    // follows the scan that lowers them. Nothing between the collection (`collect`) and
    // here reads the set; its consumers - the prototypes, the statics, the bodies - are
    // all later.
    this.collectSretFns()
    this.planProgramBodies(facts)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    cgStepNext(CgStep.Tables)
    cgStepNext(CgStep.Types)
    val emittedTypes: Dictionary<Str, Bool> = this.computeEmittedTypes()
    this.sections.begin("types")
    this.emitForwardTypes(emittedTypes)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    this.emitTypes(emittedTypes)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    cgStepNext(CgStep.Statics)
    this.sections.begin("statics")
    this.emitStatics()
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    if (diagOn("codegen")) {
        val typesDiag: Str = emittedTypes.size().toString()
        diagTrace("codegen", `@typesDiag type(s) emitted`)
    }
    cgStepNext(CgStep.Prototypes)
    this.sections.begin("prototypes")
    this.emitFunctions(true, facts)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    this.emitProtocolDispatches(true)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    cgStepNext(CgStep.Initializers)
    this.sections.begin("init")
    this.emitStaticInit(facts)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    cgStepNext(CgStep.Bodies)
    this.sections.begin("bodies")
    if (diagOn("codegen")) {
        val fnsDiag: Str = this.functions.size().toString()
        diagTrace("codegen", `@fnsDiag function(s) on the emission list`)
    }
    this.emitFunctions(false, facts)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    this.emitProtocolDispatches(false)
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    cgStepNext(CgStep.Generators)
    this.emitProfileNames()
    // The generators last (impl_specs/generators.md): their text goes into named sections,
    // so when this runs does not decide where it renders, and the reachability rule sees
    // every body. `this.sections` *is* the pointer - `*this.sections` would fill a copy.
    val generated: Res<Str> = sourceGenEmit(this.sections, *this.referencedNames)
    if (!generated.isOk()) {
        this.fail(xmlEmptyNode(), generated.Error)
        return Res<Str>.err(this.error)
    }
    if (this.failed) {
        return Res<Str>.err(this.error)
    }
    val rendered: Str = this.sections.render()
    cgSemFacts = savedFacts
    cgStepBank()
    if (diagOn("codegen")) {
        val linesDiag: Str = rendered.size().toString()
        diagTrace("codegen", `amalgamation: @linesDiag bytes`)
    }
    return Res<Str>.ok(rendered)
}
