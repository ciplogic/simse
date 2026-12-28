// LinearFormMachine.kt
//
// A machine's body, lowered: the method the runtime calls, read straight from the syntax as
// any body is (LinearFormLower.kt), with the suspension and the resumption written as ops.
// The field pass then makes the instance (`MachineIl.kt`): which slots live in it, and their
// uses through it.
//
// A function that yields is a state machine (`impl_specs/yield.md`): its locals live in an
// instance, a `yield` hands a value out and returns, and the next call enters where the
// last one returned. So the lowering of its body is the lowering of the method:
//
//   yield v          SetField self, current, v;  SetField self, branch, k;
//                    Return true;  Label LYk
//   return           SetField self, branch, -1;  Return false      (a `return` with a
//                    value is refused in a machine that yields: `emitReturn`)
//   the top          b = self->branch; if (b == -1) goto LYend; if (b == k) goto LYk; ...
//   the end          LYend:; self->branch = -1; return false
//
// A task's body (`impl_specs/async.md`) is still the statement rewrite's, and is lowered this
// way next (`impl_specs/linear-form-next-session.md`, step 3): a call that suspends is the
// child's factory, `tasksSuspendAt`, a return and the label; a `return` is `tasksFinish()`.
// What the statement rewrite did with names - which local is a field, `this->x` for every
// use - is not done here: the body is lowered as the source wrote it, and the pass reads it.

package linear

import compiler

import common

import sema

// A body that yields: `IlExtractor.machine`, 0 for a body that is not one.
val IL_MACHINE_YIELD: Int = 1

// A body that suspends as a task (`LinearFormTask.kt`).
val IL_MACHINE_TASK: Int = 2

// A machine's body lowered: the unit, where each suspension resumes - the k-th suspension's
// label, by its index in `labels` -, the slot the source's `this` is, the task's result field
// (-1 when it has none), the source name each frame slot stands for, and the task returns.
data class IlMachineBody(
    var unit: IlUnit,
    var resumes: List<Int>,
    var receiverSlot: Int,
    var resultSlot: Int,
    var sourceNames: List<Str>,
    var taskReturns: List<IlTaskReturn>
)

// The label the k-th suspension resumes at, and the one every finished path ends at.
fun ilMachineResumeLabel(kind: Int, at: Int): Str {
    if (kind == IL_MACHINE_TASK) {
        return "LT" + at.toString()
    }
    return "LY" + at.toString()
}

fun ilMachineEndLabel(kind: Int): Str {
    if (kind == IL_MACHINE_TASK) {
        return "LTend"
    }
    return "LYend"
}

// A machine's body, lowered from the syntax. The frame is the method's (`ilMachineFor`):
// `self` the instance, the receiver and the parameters the source's. `reserved` is what no
// local may be named - the instance's own fields among it.
fun ilLowerMachine(
    fn: *IlFunction, body: *List<AstXmlNode>, file: *Str, reserved: *List<Str>, kind: Int,
    asyncFns: *Dictionary<Str, AstXmlNode>, hasValue: Bool, returnType: AstXmlNode
): IlMachineBody {
    var unit: IlUnit = IlUnit(ilEmptyBody(), List<IlBody>(), List<IlClosure>())
    var counter: Int = 1
    var context: SemBody = ilEmptySemantics()
    var extractor: IlExtractor = ilNewExtractor(fn, *unit, *counter, *context, true, reserved)
    extractor.machine = kind
    extractor.asyncFns = * asyncFns
            extractor.taskHasValue = hasValue
    extractor.taskReturnType = returnType
    if (kind == IL_MACHINE_TASK) {
        tskPlaceProtocol()
    }
    extractor.begin(file)
    // A task's result field: the source cannot name it (`result` is reserved), and every
    // `return v` stores it - the accessor reads it through `TskTask.memberOf("result")`.
    if (kind == IL_MACHINE_TASK && hasValue) {
        var resultName: Str = "result"
        if (extractor.varAt.has(resultName)) {
            resultName = extractor.shadowName("result")
        }
        val rslot: Int = extractor.addVar(resultName, ilTypeText(returnType), IlVarKind.Local, returnType)
        extractor.sourceNames[rslot] = "result"
        extractor.taskResultSlot = rslot
    }
    // A parameter written `this` cannot be a field. The one that is the receiver stands first
    // (`ilMachineFor`), and is the parser's doing; any other is the source's own.
    var p: Int = 0
    if (!xmlIsEmpty(fn.receiver)) {
        p = 1
    }
    while (p < fn.paramNames.size()) {
        if (fn.paramNames[p] == "this") {
            extractor.line = xmlLine(fn.decl)
            extractor.col = xmlColumn(fn.decl)
            if (kind == IL_MACHINE_TASK) {
                extractor.unsupported("suspend: a `this` parameter is not supported yet")
            } else {
                extractor.unsupported(
                    "yield: a `this` parameter cannot be a field; write the receiver before the name (`fun T.name`) instead"
                )
            }
        }
        p++
    }
    // The receiver is a parameter here, under the name the source gives it (`this`); `self`
    // is the instance.
    var i: Int = 0
    while (i < extractor.out.vars.size()) {
        if (extractor.out.vars[i].name == "this" && extractor.out.vars[i].kind == IlVarKind.Argument) {
            extractor.receiverSlot = i
        }
        i++
    }
    var root: AstXmlNode = AstXmlNode(
        AstNodeKind.Body, AstNodeCategory.None, List<AstNodeAttribute>(), body.toArray()
    )
    extractor.noteDeclarations(*root)
    extractor.stmts(body)
    extractor.machineRefuseUntyped()
    // The end every path falls into, then the entry that picks the path: built last, when
    // the count of suspensions is known.
    extractor.emit(IlOpKind.Label, ilOps1(extractor.labelIndex(ilMachineEndLabel(kind))))
    if (kind == IL_MACHINE_TASK) {
        extractor.taskCompletion()
    } else {
        extractor.machineReturn(false, -1)
    }
    val entry: List<IlOp> = extractor.machineEntry()
    val lowered: IlBody = extractor.settle()
    // The declarations, the entry, the statements: `settle` put the declarations first.
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    val declared: Int = extractor.hoisted.size()
    i = 0
    while (i < declared && i < lowered.ops.size()) {
        ops.append(lowered.ops[i])
        lines.append(lowered.lines[i])
        cols.append(lowered.cols[i])
        i++
    }
    for (*op in entry) {
        ops.append(*op)
        lines.append(0)
        cols.append(0)
    }
    while (i < lowered.ops.size()) {
        ops.append(lowered.ops[i])
        lines.append(lowered.lines[i])
        cols.append(lowered.cols[i])
        i++
    }
    lowered.ops = ops
    lowered.lines = lines
    lowered.cols = cols
    unit.body = lowered
    return IlMachineBody(
        unit, extractor.machineResumes, extractor.receiverSlot,
        extractor.taskResultSlot, extractor.sourceNames, extractor.taskReturns
    )
}

// The entry: the runtime calls the method again, and the branch the instance was left on
// says where the last call returned from. One test per suspension and one for the end - the
// end first, so a finished machine is finished whatever it was told to resume at. Each test
// reads the field into a slot of its own and answers into one of its own, so every slot has
// one definition and one read and is inlined at it (`ilTypedTempFolds`): the entry is
// spelled `if (self->branch == k) goto LYk;`. The verifier reads a state object's dispatcher
// off exactly this shape (`ilVerifyDispatch`).
fun IlExtractor.machineEntry(): List<IlOp> {
    var entry: List<IlOp> = List<IlOp>()
    entry = this.machineTest(entry, "-1", this.labelIndex(ilMachineEndLabel(this.machine)))
    var at: Int = 1
    while (at <= this.machineSuspends) {
        entry = this.machineTest(entry, at.toString(), this.machineResumes[at - 1])
        at++
    }
    return entry
}

fun IlExtractor.machineTest(entry: List<IlOp>, literal: Str, label: Int): List<IlOp> {
    val branch: Int = this.freshSlot("Int", ilNamedTypeNode("Int"))
    val flag: Int = this.freshSlot("Bool", ilNamedTypeNode("Bool"))
    entry.append(IlOp(IlOpKind.GetField, ilOps3(branch, this.selfSlot, this.poolIndex(ilMachineBranchField()))))
    entry.append(
        IlOp(
            IlOpKind.BinaryOp,
            ilOps5(flag, this.poolIndex("=="), branch, this.literalOperand(literal), -1)
        )
    )
    entry.append(IlOp(IlOpKind.IfTrue, ilOps2(flag, label)))
    return entry
}

// The frame's parameters and locals are the instance's fields, and a field is declared by
// its type. One the rules could not name is refused, as the statement rewrite refused it -
// it would otherwise stay a local of the step, re-entered empty at the next resume. The
// report stands at the declaration. A `for` over a machine a call creates is the one shape
// the source writes that has no type to make a field of (`_sm_for<n>` is the lowerer's name
// for the loop's slot).
fun IlExtractor.machineRefuseUntyped(): Unit {
    var s: Int = 0
    while (s < this.out.vars.size()) {
        val kind: IlVarKind = this.out.vars[s].kind
        if ((kind == IlVarKind.Argument || kind == IlVarKind.Local)
            && xmlIsEmpty(ilVarType(*this.out, s))
        ) {
            var i: Int = 0
            while (i < this.out.ops.size()) {
                val op: IlOp = *this.out.ops[i]
                if ((op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit)
                    && op.operands.size() > 0 && op.operands[0] == s
                ) {
                    this.line = this.out.lines[i]
                    this.col = this.out.cols[i]
                    break
                }
                i++
            }
            val name: Str = this.out.vars[s].name
            if (this.machine == IL_MACHINE_TASK) {
                if (kind == IlVarKind.Argument) {
                    this.unsupported(`suspend: the parameter '@name' has no type`)
                } else if (name.startsWith("_sm_for")) {
                    this.unsupported(
                        "suspend: a `for` over a machine cannot cross a suspension; collect the values into a `List` first"
                    )
                } else {
                    this.unsupported(`suspend: the local '@name' has no type to make a field of`)
                }
            } else if (kind == IlVarKind.Argument) {
                this.unsupported(`yield: the parameter '@name' has no type`)
            } else {
                if (name.startsWith("_sm_for")) {
                    this.unsupported(
                        "yield: a `for` over a machine cannot cross a yield (the machine a call creates has no type to make a field of); collect the values into a `List` first"
                    )
                } else {
                    this.unsupported(`yield: the local '@name' has no type to make a field of`)
                }
            }
            return
        }
        s++
    }
}

// `yield v`: the value into the instance, the branch the next call resumes at, the return -
// the method answers that there was a value - and the label that resumes there.
fun IlExtractor.lowerYield(stmt: *AstXmlNode): Bool {
    if (this.machine != IL_MACHINE_YIELD) {
        return false
    }
    val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
    if (xmlIsEmpty(value)) {
        return false
    }
    this.machineSuspends++
    val at: Int = this.machineSuspends
    this.emit(
        IlOpKind.SetField, ilOps3(
            this.selfSlot, this.poolIndex(ilMachineCurrentField()), this.operandOf(value)
        )
    )
    this.emit(
        IlOpKind.SetField, ilOps3(
            this.selfSlot, this.poolIndex(ilMachineBranchField()), this.literalOperand(at.toString())
        )
    )
    this.emit(IlOpKind.Return, ilOps1(this.literalOperand("true")))
    val resume: Int = this.labelIndex(ilMachineResumeLabel(this.machine, at))
    this.machineResumes.append(resume)
    this.emit(IlOpKind.Label, ilOps1(resume))
    return true
}

// The end of a path through a machine: the instance is told it is finished, and the method
// answers. `retSlot` is the value the source returned, when `hasValue`: already evaluated -
// its calls ran - and handed nowhere, for the method answers whether there was a value.
fun IlExtractor.machineReturn(hasValue: Bool, retSlot: Int): Unit {
    this.emit(
        IlOpKind.SetField, ilOps3(
            this.selfSlot, this.poolIndex(ilMachineBranchField()), this.literalOperand("-1")
        )
    )
    this.emit(IlOpKind.Return, ilOps1(this.literalOperand("false")))
}
