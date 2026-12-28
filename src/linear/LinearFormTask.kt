// LinearFormTask.kt
//
// A task's body, lowered: a suspending function becomes a task the loop drives
// (impl_specs/async.md). The lowerer every body has writes the body's ops in the frame a
// method has - `self` the instance, the source's parameters and locals the frame's own - with
// the suspension written as the calls the runtime spells:
//
//   dst = f(args)    _sm_base = fTask(args);  tasksSuspendAt(handle, k);  return;
//                    LTk:;  dst = f_smResult(handle);  tasksReleaseHandle(handle);
//                    handle = null
//   return v         result = v;  tasksFinish();  return
//   the end          LTend:;  tasksFinish();  return
//   the top          if (this->branch == -1) goto LTend; if (this->branch == k) goto LTk; ...
//
// The instance is made from the ops as a yield machine's is (`MachineIl.kt`): every parameter
// and local and the temporaries that cross a resume are fields, and their uses go through
// `self`. This file is the suspension, the completion, the calls the protocol names, and the
// returned view's refusal.

package linear

import compiler

import common

import sema

// One field of the task class. `name` is the *source* name the body used (a parameter, a
// local, `result`, or the lowering's own handle name); `member` is the C++ member it is
// emitted as, `_sm_f<id>`. Naming own fields by id means no source name can shadow a member
// of the runtime's `Task` (branch, status, parent, refcount, loop, ...).
data class TskField(
    var name: Str,
    var member: Str,
    var typeNode: AstXmlNode
)

data class TskTask(
    var fields: List<TskField>,
    var body: List<AstXmlNode>,
    var inferred: Dictionary<Str, AstXmlNode>,
    var error: Str,
    var errorAt: AstXmlNode
) {
    // The member a field is emitted as, by the field's source name: the factory fills
    // parameters by it, the accessor and `main` read `result`.
    fun memberOf(name: Str): Str {
        for (*field in this.fields) {
            if (field.name == name) {
                return field.member
            }
        }
        return ""
    }
}

// Whether a body yields anywhere: a task's body that also yields is refused (`CgTask.kt`).
fun linHasYield(body: List<AstXmlNode>): Bool {
    for (*stmt in body) {
        if (xmlKind(stmt) == AstNodeCategory.StmtYield) {
            return true
        }
        if (linHasYield(ilContainerStmts(stmt, AstNodeKind.Body))) {
            return true
        }
        if (linHasYield(ilContainerStmts(stmt, AstNodeKind.Then))) {
            return true
        }
        if (linHasYield(ilContainerStmts(stmt, AstNodeKind.Else))) {
            return true
        }
    }
    return false
}

// The statements a container role holds: the node's `Stmt` children, one level below it
// (the parser's `container`).
fun ilContainerStmts(node: *AstXmlNode, role: AstNodeKind): List<AstXmlNode> {
    val container: *AstXmlNode = xmlChildPtr(node, role)
    if (xmlIsEmpty(container)) {
        return List<AstXmlNode>()
    }
    return xmlChildren(container, AstNodeKind.Stmt)
}

// A value a task's `return` hands out: the slot it was read into, and the statement's
// position - the returned view's refusal is reported there (`ilTaskReturnRefusal`).
data class IlTaskReturn(var slot: Int, var line: Int, var col: Int)

// A task lowered from the syntax: its unit (the `run()` body), the fields the pass made, the
// function context the body reads (the field names mapped back to the source names), and the
// `TskTask` the emitter's factory, accessor and struct read.
data class IlTaskMade(
    var task: TskTask,
    var unit: IlUnit,
    var fields: List<IlMachineField>,
    var info: IlFunction,
    var resultSlot: Int,
    var sourceNames: List<Str>
)

// A task's completion: `tasksFinish()` marks the task done and resumes its caller, then
// `run()` answers.
fun IlExtractor.taskCompletion(): Unit {
    this.emitProtocolCall(-1, "tasksFinish", List<Int>(), List<Int>())
    this.emit(IlOpKind.ReturnVoid, List<Int>())
}

// A call to a protocol function the runtime declares (`tasksFinish`, `tasksSuspendAt`,
// `tasksReleaseHandle`): the record comes from the facts' declaration, as any call's does.
fun IlExtractor.emitProtocolCall(
    dst: Int, name: Str, args: List<Int>, argTypes: List<Int>
): Unit {
    var targetAt: Int = -1
    var target: AstXmlNode = xmlEmptyNode()
    var pkg: Str = ""
    if (this.fn.facts != null) {
        val named: *List<Int> = this.fn.facts.functionsByName.getPtr(name)
        if (named != null) {
            for (fi in named) {
                val fact: *SemFnFact = *this.fn.facts.functions[fi]
                if (xmlIsEmpty(fact.decl)) {
                    continue
                }
                if (fact.paramCount != args.size()) {
                    continue
                }
                targetAt = fi
                target = fact.decl
                pkg = fact.packageName
                break
            }
        }
    }
    var nativeSymbol: Str = ""
    if (!xmlIsEmpty(target) && xmlAttr(target, AstNodeAttributeKind.IsNative) == "true") {
        nativeSymbol = this.ilNativeSymbolOf(target)
    }
    val writes: Str = ilWritesOf(name, argTypes, this.out, target)
    val grows: Bool = this.ilCallGrows(name, target)
    val unplaced: Bool = ilCallUnplaced(name, AstNodeCategory.ExprName, IlCallSurface.Declared)
    val methodAt: Int = this.methodIndex(
        name, IlMethodKind.Function, -1, -1, -1, argTypes, true, pkg, nativeSymbol,
        writes, grows, "", IlCallSurface.Declared, targetAt, -1, unplaced
    )
    var operands: List<Int> = List<Int>()
    if (dst >= 0) {
        operands.append(dst)
    }
    operands.append(methodAt)
    for (arg in args) {
        operands.append(arg)
    }
    if (dst >= 0) {
        this.emit(IlOpKind.Call, operands)
    } else {
        this.emit(IlOpKind.CallVoid, operands)
    }
}

// A call the lowering spells and no declaration in the facts carries: the factory `<f>Task`
// and the accessor `<f>_smResult` are added by the emitter after the facts are collected
// (`CgTask.addTaskHelpers`), and the spelling finds them by name.
fun IlExtractor.emitTaskGeneratedCall(
    dst: Int, name: Str, args: List<Int>, argTypes: List<Int>, retType: Int, pkg: Str
): Unit {
    val methodAt: Int = this.methodIndex(
        name, IlMethodKind.Function, -1, retType, retType, argTypes, true, pkg, "",
        "", false, "", IlCallSurface.Declared, -1, -1, true
    )
    var operands: List<Int> = List<Int>()
    if (dst >= 0) {
        operands.append(dst)
    }
    operands.append(methodAt)
    for (arg in args) {
        operands.append(arg)
    }
    if (dst >= 0) {
        this.emit(IlOpKind.Call, operands)
    } else {
        this.emit(IlOpKind.CallVoid, operands)
    }
}

// A suspending call in a task's body: the child's factory, the suspension, the return, the
// resumption label, the child's answer read out and the handle released. `args` are the
// call's converted arguments and `argTypes` their slot types; `dst` is where the answer goes
// (-1 when the source drops it).
fun IlExtractor.lowerTaskSuspension(
    dst: Int, calleeName: Str, args: List<Int>, argTypes: List<Int>, targetPackage: Str
): Unit {
    val retPtr: *AstXmlNode = this.asyncFns.getPtr(calleeName)
    if (retPtr == null) {
        return
    }
    val calleeReturn: AstXmlNode = *retPtr
    val hasResult: Bool = !xmlIsEmpty(calleeReturn)
    val rawPtrNode: AstXmlNode = ilPointerNode(ilNamedTypeNode("Unit"))
    val rawPtrType: Int = ilForType(this.out, rawPtrNode)
    val intType: Int = ilForIntType(this.out)
    // The two callees the lowering makes - the factory and the accessor - are placed for
    // the for-walk's proof, as the statement rewrite placed them (`TaskCallees.kt`).
    tskPlaceSuspension(calleeName)
    tskPlaceFactory(calleeName, args.size())
    this.machineSuspends++
    val at: Int = this.machineSuspends
    // The child handle lives across the suspension: a field of the task's own, as the
    // statement rewrite kept it. The runtime's protocol takes it, so it cannot be a
    // temporary of a step (`tasksReleaseHandle`'s mask counts its argument as written).
    val handle: Int = this.freshTaskFieldSlot("RawPtr", rawPtrNode)
    this.emitTaskGeneratedCall(
        handle, calleeName + "Task", args, argTypes, rawPtrType, targetPackage
    )
    var suspendArgs: List<Int> = List<Int>()
    suspendArgs.append(handle)
    suspendArgs.append(this.literalOperand(at.toString()))
    var suspendTypes: List<Int> = List<Int>()
    suspendTypes.append(rawPtrType)
    suspendTypes.append(intType)
    this.emitProtocolCall(-1, "tasksSuspendAt", suspendArgs, suspendTypes)
    this.emit(IlOpKind.ReturnVoid, List<Int>())
    val resume: Int = this.labelIndex(ilMachineResumeLabel(IL_MACHINE_TASK, at))
    this.machineResumes.append(resume)
    this.emit(IlOpKind.Label, ilOps1(resume))
    if (hasResult && dst >= 0) {
        if (xmlIsEmpty(ilVarType(this.out, dst))) {
            this.setSlotType(dst, calleeReturn)
        }
        val resultType: Int = this.out.vars[dst].typeIndex
        var readArgs: List<Int> = List<Int>()
        readArgs.append(handle)
        var readTypes: List<Int> = List<Int>()
        readTypes.append(rawPtrType)
        this.emitTaskGeneratedCall(
            dst, calleeName + "_smResult", readArgs, readTypes, resultType, targetPackage
        )
    }
    var releaseArgs: List<Int> = List<Int>()
    releaseArgs.append(handle)
    var releaseTypes: List<Int> = List<Int>()
    releaseTypes.append(rawPtrType)
    this.emitProtocolCall(-1, "tasksReleaseHandle", releaseArgs, releaseTypes)
    this.emit(IlOpKind.SetVar_Null, ilOps1(handle))
}

// A slot of the task's own that crosses a suspension: a `Local` (the field pass makes
// every typed local a field), named `_sm_base<n>` after the frame's own. No declaration is
// hoisted: the class carries it.
fun IlExtractor.freshTaskFieldSlot(typeText: Str, typeNode: AstXmlNode): Int {
    while (this.varAt.has("_sm_base" + ilIntText(this.nextBase))) {
        this.nextBase++
    }
    val slot: Int = this.addVar(
        "_sm_base" + ilIntText(this.nextBase), typeText, IlVarKind.Local, typeNode
    )
    this.nextBase++
    return slot
}

// Whether a type is a view - `Span<T>`, or a `typealias` reaching one (`StrView`) - through
// the program's types.
fun ilTaskIsViewType(typeNode: *AstXmlNode, facts: *SemFacts): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    if (facts == null) {
        return semaIsSpanType(typeNode)
    }
    val resolved: AstXmlNode = semResolveTypeAlias(typeNode, *facts.types)
    return semaIsSpanType(resolved)
}

// The report for a `return` that hands out a view of the task's own storage.
fun ilTaskReturnedViewMessage(): Str {
    return "suspend: the returned view looks into the task's own storage, which is released before the caller reads the result; return the owner instead (a `List<T>`, a `Str`), or view the caller's storage through a pointer parameter (`spanOf(*xs)`)"
}

// A refusal found on the form: the message, and the statement it stands at.
data class IlTaskReturnRefusal(var message: Str, var line: Int, var col: Int)

// The returned view's refusal, read off the ops: a view of the task's own storage is dead on
// arrival, because the caller copies the result out and releases the task.
fun ilTaskReturnRefusal(
    il: *IlBody, returns: *List<IlTaskReturn>, returnType: AstXmlNode, facts: *SemFacts
): IlTaskReturnRefusal {
    if (returns.size() == 0 || facts == null || !ilTaskIsViewType(returnType, facts)) {
        return IlTaskReturnRefusal("", 0, 0)
    }
    return ilTaskTaintReturns(il, returns)
}

// The taint walk itself: `tainted[s]` says a slot's value may view storage this task owns.
// A place of a slot whose type is no indirection is the task's storage; an address, a span
// conversion or a call handed such a place (or a view of one) taints what it produces, and
// a store or a container read carries it on.
fun ilTaskTaintReturns(il: *IlBody, returns: *List<IlTaskReturn>): IlTaskReturnRefusal {
    val slots: Int = il.vars.size()
    val count: Int = il.ops.size()
    var tainted: List<Bool> = List<Bool>(slots, false)
    var changed: Bool = true
    var guard: Int = 0
    while (changed && guard <= count + 4) {
        changed = false
        var i: Int = 0
        while (i < count) {
            val op: *IlOp = *il.ops[i]
            val kind: IlOpKind = op.kind
            if (kind == IlOpKind.Declare || kind == IlOpKind.DeclareInit
                || kind == IlOpKind.Label || kind == IlOpKind.Goto
                || kind == IlOpKind.IfTrue || kind == IlOpKind.IfFalse
                || kind == IlOpKind.Return || kind == IlOpKind.ReturnVoid
                || kind == IlOpKind.SetVar_Null || kind == IlOpKind.GetStatic
                || kind == IlOpKind.SetStatic
            ) {
                i++
                continue
            }
            val dst: Int = ilOperandAt(op.operands, 0)
            if (kind == IlOpKind.Call && (dst < 0 || dst >= slots)) {
                i++
                continue
            }
            var valueTainted: Bool = false
            if (kind == IlOpKind.SetVar || kind == IlOpKind.CopyValue) {
                valueTainted = ilTaskTaintedSlot(op.operands, 1, tainted)
            } else if (kind == IlOpKind.Addr || kind == IlOpKind.FieldAddr
                || kind == IlOpKind.IndexAddr
            ) {
                valueTainted = ilTaskPlaceOwn(il, ilOperandAt(op.operands, 1), tainted)
            } else if (kind == IlOpKind.Box) {
                val src: Int = ilOperandAt(op.operands, 1)
                valueTainted = ilTaskTaintedSlot(op.operands, 1, tainted)
                        || ilTaskPlaceOwn(il, src, tainted)
            } else if (kind == IlOpKind.Deref) {
                val src: Int = ilOperandAt(op.operands, 1)
                valueTainted = ilTaskTaintedSlot(op.operands, 1, tainted)
                if (!valueTainted && src >= 0 && src < il.vars.size()) {
                    val typeNode: AstXmlNode = ilVarType(il, src)
                    val tkind: AstNodeCategory = xmlKind(typeNode)
                    if (xmlIsEmpty(typeNode)) {
                        valueTainted = true
                    } else if (tkind != AstNodeCategory.TypePointer
                        && tkind != AstNodeCategory.TypeReference
                        && !ilTaskIsViewType(typeNode, null)
                    ) {
                        // A deref of a value is its address (`*list` borrows the list).
                        valueTainted = true
                    }
                }
            } else if (kind == IlOpKind.GetIndex || kind == IlOpKind.GetField) {
                valueTainted = ilTaskTaintedSlot(op.operands, 1, tainted)
            } else if (kind == IlOpKind.Pack) {
                var k: Int = 1
                while (k < op.operands.size()) {
                    if (ilTaskTaintedSlot(op.operands, k, tainted)) {
                        valueTainted = true
                    }
                    k++
                }
            } else if (kind == IlOpKind.SpanOf || kind == IlOpKind.Call
                || kind == IlOpKind.CallCtor
            ) {
                valueTainted = ilTaskCallTainted(il, op, tainted)
            } else if (kind == IlOpKind.SetField || kind == IlOpKind.SetIndex) {
                // Storing a view of own storage into a place of own storage taints the base.
                val base: Int = ilOperandAt(op.operands, 0)
                if (ilTaskValueStoredTainted(il, op, tainted)) {
                    if (base >= 0 && base < slots && !tainted[base]) {
                        tainted[base] = true
                        changed = true
                    }
                }
                i++
                continue
            } else if (kind == IlOpKind.CallVoid) {
                if (ilTaskTaintMutator(il, op, *tainted)) {
                    changed = true
                }
                i++
                continue
            } else if (kind == IlOpKind.BinaryOp || kind == IlOpKind.UnaryOp
                || kind == IlOpKind.Cast || kind == IlOpKind.GetStaticAddr
            ) {
                valueTainted = false
            }
            if (dst >= 0 && dst < slots && valueTainted && !tainted[dst]) {
                tainted[dst] = true
                changed = true
            }
            i++
        }
    }
    for (*ret in returns) {
        if (ret.slot >= 0 && ret.slot < slots && tainted[ret.slot]) {
            return IlTaskReturnRefusal(ilTaskReturnedViewMessage(), ret.line, ret.col)
        }
    }
    return IlTaskReturnRefusal("", 0, 0)
}

fun ilTaskTaintedSlot(operands: *List<Int>, index: Int, tainted: List<Bool>): Bool {
    val slot: Int = ilOperandAt(operands, index)
    return slot >= 0 && slot < tainted.size() && tainted[slot]
}

// Whether a place of `slot` is storage this task owns: a slot whose type is no indirection,
// or a view or pointer slot whose value is already tainted.
fun ilTaskPlaceOwn(il: *IlBody, slot: Int, tainted: List<Bool>): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    if (tainted[slot]) {
        return true
    }
    val typeNode: AstXmlNode = ilVarType(il, slot)
    if (xmlIsEmpty(typeNode)) {
        return true
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference) {
        return false
    }
    if (ilTaskIsViewType(typeNode, null)) {
        return false
    }
    return true
}

// The value stored by a `SetField`/`SetIndex`: its operand is the last one.
fun ilTaskValueStoredTainted(il: *IlBody, op: *IlOp, tainted: List<Bool>): Bool {
    val last: Int = op.operands.size() - 1
    if (ilOperandKind(op, last) == IlOperandKind.Method) {
        return false
    }
    return ilTaskTaintedSlot(op.operands, last, tainted)
}

// Whether a call's result may view own storage: a call reading through a receiver or
// argument that is own storage (or a tainted value), or a construction holding one.
fun ilTaskCallTainted(il: *IlBody, op: *IlOp, tainted: List<Bool>): Bool {
    val method: *IlMethod = ilMethodOf(il, op)
    val first: Int = ilReuseArgBase(op.kind)
    if (method != null && method.kind == IlMethodKind.Method) {
        val recv: Int = ilOperandAt(op.operands, first)
        if (recv >= 0 && recv < tainted.size() && tainted[recv]) {
            return true
        }
        if (recv >= 0 && recv < il.vars.size() && ilTaskPlaceOwn(il, recv, tainted)) {
            return true
        }
    }
    var j: Int = first
    while (j < op.operands.size()) {
        val value: Int = ilOperandAt(op.operands, j)
        val position: IlOperandKind = ilOperandKind(op, j)
        if ((position == IlOperandKind.Var || position == IlOperandKind.Value
                    || position == IlOperandKind.Out) && value >= 0 && value < tainted.size()
        ) {
            if (tainted[value]) {
                return true
            }
            if (method != null) {
                val pos: Int = j - first
                var addressed: Bool = ilWritesHas(method.places, pos) || ilWritesHas(method.writes, pos)
                if (!addressed && pos < method.argTypes.size()) {
                    val paramType: AstXmlNode = ilTypeNode(il, method.argTypes[pos])
                    addressed = xmlKind(paramType) == AstNodeCategory.TypePointer
                }
                if (addressed && ilTaskPlaceOwn(il, value, tainted)) {
                    return true
                }
            }
        }
        j++
    }
    return false
}

// A mutating call (`parts.append(spanOf(*ys))`) stores what its arguments are into its
// receiver: a tainted argument taints the receiver. Answers whether it changed a slot.
fun ilTaskTaintMutator(il: *IlBody, op: *IlOp, tainted: *List<Bool>): Bool {
    val method: *IlMethod = ilMethodOf(il, op)
    if (method == null || method.kind != IlMethodKind.Method) {
        return false
    }
    val first: Int = ilReuseArgBase(op.kind)
    val recv: Int = ilOperandAt(op.operands, first)
    if (recv < 0 || recv >= tainted.size()) {
        return false
    }
    var any: Bool = tainted[recv]
    var j: Int = first + 1
    while (j < op.operands.size()) {
        val value: Int = ilOperandAt(op.operands, j)
        if (value >= 0 && value < tainted.size() && tainted[value]) {
            any = true
        }
        j++
    }
    if (!any) {
        return false
    }
    if (tainted[recv]) {
        return false
    }
    tainted[recv] = true
    return true
}
