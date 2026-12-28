// MachineIl.kt
//
// The instance of a machine, made from the ops. A body that suspends (`LinearFormMachine.kt`)
// is lowered as the source wrote it - every value a slot of the frame - and a suspension is a
// return: a slot the next call reads again cannot live in the step. So some slots are the
// instance's fields, and the body reads and writes them through `self`.
//
// Which slots are the instance's (`impl_specs/yield.md`, "The instance: which slots are
// fields"):
//
//   - every parameter and every local the program wrote, those with a type - the count the
//     statement rewrite made, and `Task.kt` makes still - whatever a resume reads;
//   - a lowering temporary that is live at a resume: read there before any write reaches -
//     liveness over the ops, backwards to a fixed point (`ilMachineLive`);
//   - a lowering temporary whose address a field's definition keeps: the storage its value
//     reaches - a receiver, an object, an argument the call's record names a place or fills,
//     the operand of an `Addr` - and, through a copy, what the value copied reaches
//     (`ilMachineHeld`; the `yield-for` case says why: an iterator field keeps the address of
//     the span a step made).
//
// How a field is used (`ilMachineRewrite`) - the shapes the label-form extractor made for
// `this->x` in a machine's method, so nothing in the printer moves:
//
//   a definition      t = <op>;  self->f = t     (a plain copy is the store itself)
//   a receiver, an object          a = &self->f, and `a` where the slot stood
//   a place, a storage   r = self->f, untyped and read once: inlined at the use, `&self->f`
//                     where the call's record says `places`, `*self->p`, `makeRef(self->x)`
//   any other read     a typed read of the field's type, a scalar or a handle inlined at the
//                     use and a record a named copy; a callee is copied and the call's record
//                     renamed to the copy
//
// A declaration of a field is the class's, not the method's, and goes. The body is then any
// other's: the passes of `emitUnit`, each answering to the verifier.

package linear

import compiler

import common

import sema

// A field of the instance: its name in the class, the type the frame gave the slot, and the
// slot - the factory fills it from the function's own parameter of that name.
data class IlMachineField(var name: Str, var typeNode: AstXmlNode, var slot: Int)

// What the pass answers: the fields in the frame's order, and the slot the instance is.
data class IlMachineInstance(var fields: List<IlMachineField>, var stateSlot: Int)

// The instance's own members, besides the fields: the branch the last call left the machine
// on, and what it last yielded (`advance` stores it and `tryAdvance` reads it).
fun ilMachineBranchField(): Str {
    return "branch"
}

fun ilMachineCurrentField(): Str {
    return "current"
}

// The receiver's field: the source's `this`, which the factory fills from its own `self`.
fun ilMachineReceiverField(): Str {
    return "_sm_self"
}

// The instance of a machine, from the body `ilLowerMachine` made: the slots that are its
// fields, and the body with their uses through it. `resumes` are the labels the suspensions
// resume at, `receiverSlot` the source's `this`.
fun ilMachineUnit(il: *IlBody, resumes: *List<Int>, receiverSlot: Int): IlMachineInstance {
    return ilMachineUnitKind(il, resumes, receiverSlot, IL_MACHINE_YIELD)
}

// The instance of a task (`IL_MACHINE_TASK`): the same fields in the frame's order, named
// `_sm_f<id>` as the task rewrite named them, so no source name can shadow a member of the
// runtime's `Task` (branch, status, parent, refcount, loop, ...).
fun ilMachineUnitKind(
    il: *IlBody, resumes: *List<Int>, receiverSlot: Int, kind: Int
): IlMachineInstance {
    val slots: Int = il.vars.size()
    var field: List<Bool> = List<Bool>(slots, false)
    // The instance is `self`: the frame's first argument, named so (`buildFrame`).
    var stateSlot: Int = -1
    var s: Int = 0
    while (s < slots) {
        val kind: IlVarKind = il.vars[s].kind
        if (il.vars[s].name == "self" && kind == IlVarKind.Argument && stateSlot < 0) {
            stateSlot = s
        }
        // A slot with no type cannot be a field. The kit refused a parameter or a local
        // without one (`machineRefuseUntyped`); a temporary without one that the rules
        // below would make a field is refused where the pass's answer is read
        // (`ilLowerYieldable`).
        if (s != stateSlot && (kind == IlVarKind.Argument || kind == IlVarKind.Local)
            && !xmlIsEmpty(ilVarType(il, s))
        ) {
            field[s] = true
        }
        s++
    }
    if (stateSlot < 0) {
        return IlMachineInstance(List<IlMachineField>(), -1)
    }
    ilMachineLive(il, resumes, *field)
    ilMachineHeld(il, stateSlot, *field)
    // The names in the class. A task's are `_sm_f<id>` in the frame's order, as its
    // statement rewrite named them; a yield machine's keep the frame's own unless that
    // names a member of the machine or an earlier field's.
    var taken: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    taken.insert(ilMachineBranchField(), true)
    taken.insert(ilMachineCurrentField(), true)
    taken.insert(ilMachineReceiverField(), true)
    taken.insert("advance", true)
    var names: List<Str> = List<Str>(slots, "")
    if (kind == IL_MACHINE_TASK) {
        var id: Int = 0
        s = 0
        while (s < slots) {
            if (field[s] && s != stateSlot) {
                names[s] = "_sm_f" + id.toString()
                id++
            }
            s++
        }
        return ilMachineRewrite(il, stateSlot, *field, *names)
    }
    if (receiverSlot >= 0 && receiverSlot < slots && field[receiverSlot]) {
        names[receiverSlot] = ilMachineReceiverField()
    }
    s = 0
    while (s < slots) {
        if (field[s] && names[s] == "") {
            names[s] = ilMachineFieldName(il.vars[s].name, *taken)
        }
        s++
    }
    return ilMachineRewrite(il, stateSlot, *field, *names)
}

// A field's name in the class: the frame's, unless it names a member of the machine or an
// earlier field - then `_sm_f_` before it, as the statement rewrite named a colliding one,
// and a number after that on a second collision.
fun ilMachineFieldName(name: Str, taken: *Dictionary<Str, Bool>): Str {
    var candidate: Str = name
    if (taken.has(candidate)) {
        candidate = "_sm_f_" + name
        var n: Int = 2
        while (taken.has(candidate)) {
            candidate = "_sm_f_" + name + "_" + n.toString()
            n++
        }
    }
    taken.insert(candidate, true)
    return candidate
}

// ---- which temporaries ----------------------------------------------------------------------------

// Liveness over the ops, backwards to a fixed point: what each op reads before it writes,
// on some path from it on. A temporary live where a suspension resumes is read by a later
// call than the one that wrote it, and is a field.
fun ilMachineLive(il: *IlBody, resumes: *List<Int>, field: *List<Bool>): Unit {
    val count: Int = il.ops.size()
    val slots: Int = il.vars.size()
    val labelAt: List<Int> = ilLabelPositions(il)
    var reads: List<List<Int>> = List<List<Int>>()
    var defs: List<Int> = List<Int>(count, -1)
    var succs: List<List<Int>> = List<List<Int>>()
    var i: Int = 0
    while (i < count) {
        val op: *IlOp = *il.ops[i]
        var read: List<Int> = List<Int>()
        ilVerifyReads(il, op, *read)
        reads.append(read)
        if (ilWritesDestination(op.kind)) {
            defs[i] = ilOperandAt(op.operands, 0)
        }
        var succ: List<Int> = List<Int>()
        val kind: IlOpKind = op.kind
        if (kind == IlOpKind.Goto || kind == IlOpKind.IfTrue || kind == IlOpKind.IfFalse) {
            val target: Int = ilOperandAt(op.operands, ilJumpTargetOperand(op))
            if (target >= 0 && target < labelAt.size() && labelAt[target] >= 0) {
                succ.append(labelAt[target])
            }
        }
        if (kind != IlOpKind.Goto && kind != IlOpKind.Return && kind != IlOpKind.ReturnVoid) {
            if (i + 1 < count) {
                succ.append(i + 1)
            }
        }
        succs.append(succ)
        i++
    }
    var live: List<List<Bool>> = List<List<Bool>>()
    i = 0
    while (i < count) {
        live.append(List<Bool>(slots, false))
        i++
    }
    var changed: Bool = true
    var guard: Int = 0
    while (changed && guard <= count + 1) {
        changed = false
        i = count - 1
        while (i >= 0) {
            var fresh: List<Bool> = List<Bool>(slots, false)
            for (at in succs[i]) {
                var s: Int = 0
                while (s < slots) {
                    if (live[at][s]) {
                        fresh[s] = true
                    }
                    s++
                }
            }
            if (defs[i] >= 0 && defs[i] < slots) {
                fresh[defs[i]] = false
            }
            for (slot in reads[i]) {
                if (slot >= 0 && slot < slots) {
                    fresh[slot] = true
                }
            }
            var same: Bool = true
            var s: Int = 0
            while (s < slots) {
                if (fresh[s] != live[i][s]) {
                    same = false
                }
                s++
            }
            if (!same) {
                live[i] = fresh
                changed = true
            }
            i--
        }
        guard++
    }
    // A body the sweep could not settle is not one this walk understands: every temporary
    // the body reads is a field - too many, never a lost value.
    if (changed) {
        i = 0
        while (i < count) {
            for (slot in reads[i]) {
                if (slot >= 0 && slot < slots) {
                    field[slot] = true
                }
            }
            i++
        }
        return
    }
    for (label in * resumes) {
        if (label < 0 || label >= labelAt.size() || labelAt[label] < 0) {
            continue
        }
        val at: Int = labelAt[label]
        var s: Int = 0
        while (s < slots) {
            if (live[at][s]) {
                field[s] = true
            }
            s++
        }
    }
}

// The operand a jump's label is: the `Goto`'s one, the second of a conditional one.
fun ilJumpTargetOperand(op: *IlOp): Int {
    if (op.kind == IlOpKind.Goto) {
        return 0
    }
    return 1
}

// The ops that write `slot` as their destination.
fun ilMachineDefsOf(il: *IlBody, slot: Int, out: *List<Int>): Unit {
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (ilWritesDestination(op.kind) && ilOperandAt(op.operands, 0) == slot) {
            out.append(i)
        }
        i++
    }
}

// The temporaries whose address a field holds. A definition of a field - an op that writes
// a field slot, or a store into the instance (`current`, a yield's value) - is read for the
// storage its value reaches: a place the op takes the address of (a receiver, an object, an
// argument the call addresses, an `Addr`'s operand), and, through a copy, what the value it
// copies reaches (the copy's source is followed, never kept: `_sm_for4 = _sm_base3` holds
// what `_sm_base3` held).
fun ilMachineHeld(il: *IlBody, stateSlot: Int, field: *List<Bool>): Unit {
    val slots: Int = il.vars.size()
    var pendingOps: List<Int> = List<Int>()
    var pendingSlots: List<Int> = List<Int>()
    var seenOp: List<Bool> = List<Bool>(il.ops.size(), false)
    var seenSlot: List<Bool> = List<Bool>(slots, false)
    // Every definition of a field slot, and every store into the instance.
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.SetField && ilOperandAt(op.operands, 0) == stateSlot) {
            pendingSlots.append(ilOperandAt(op.operands, 2))
        } else if (ilWritesDestination(op.kind)) {
            val dst: Int = ilOperandAt(op.operands, 0)
            if (dst >= 0 && dst < slots && field[dst]) {
                pendingOps.append(i)
            }
        }
        i++
    }
    var defs: List<Int> = List<Int>()
    while (pendingOps.size() > 0 || pendingSlots.size() > 0) {
        while (pendingSlots.size() > 0) {
            val slot: Int = pendingSlots[pendingSlots.size() - 1]
            pendingSlots.removeAt(pendingSlots.size() - 1)
            if (slot < 0 || slot >= slots || seenSlot[slot]) {
                continue
            }
            seenSlot[slot] = true
            // Followed on for what it holds, not kept: a temporary is a field only when a
            // definition takes a slot's address (`ilMachineHold`).
            defs.clear()
            ilMachineDefsOf(il, slot, *defs)
            for (at in * defs) {
                val def: *IlOp = *il.ops[at]
                val kind: IlOpKind = def.kind
                if (kind == IlOpKind.Addr || kind == IlOpKind.FieldAddr
                    || kind == IlOpKind.IndexAddr
                ) {
                    ilMachineHold(ilOperandAt(def.operands, 1), slots, *field, *pendingSlots)
                } else if (kind == IlOpKind.SetVar || kind == IlOpKind.CopyValue
                    || kind == IlOpKind.DeclareInit
                ) {
                    pendingSlots.append(ilOperandAt(def.operands, 1))
                } else if (!seenOp[at]) {
                    seenOp[at] = true
                    pendingOps.append(at)
                }
            }
        }
        if (pendingOps.size() == 0) {
            continue
        }
        val at: Int = pendingOps[pendingOps.size() - 1]
        pendingOps.removeAt(pendingOps.size() - 1)
        val op: *IlOp = *il.ops[at]
        var j: Int = 0
        while (j < op.operands.size()) {
            val position: IlOperandKind = ilOperandKind(op, j)
            if (position != IlOperandKind.Var && position != IlOperandKind.Value
                && position != IlOperandKind.Out
            ) {
                j++
                continue
            }
            val value: Int = ilOperandAt(op.operands, j)
            if (value < 0 || value >= slots || value == stateSlot) {
                j++
                continue
            }
            if (ilMachineReachesStorage(il, op, j)) {
                ilMachineHold(value, slots, *field, *pendingSlots)
            } else if ((j != 0 || !ilWritesDestination(op.kind))
                && ilOperandKindIn(il, op, j) != IlOperandKind.Out
            ) {
                pendingSlots.append(value)
            }
            j++
        }
    }
}

// A slot whose storage a field holds: a field when it is a temporary (a parameter or a local
// is one already), and followed on for what it holds.
fun ilMachineHold(slot: Int, slots: Int, field: *List<Bool>, pending: *List<Int>): Unit {
    if (slot < 0 || slot >= slots) {
        return
    }
    field[slot] = true
    pending.append(slot)
}

// The index of the object operand: what a field read, a field write, an index read, an index
// write, a field's address and an element's address reach through.
fun ilMachineObjectOperand(kind: IlOpKind): Int {
    when (kind) {
        IlOpKind.SetField, IlOpKind.SetIndex -> {
            return 0
        }

        IlOpKind.GetField, IlOpKind.GetIndex, IlOpKind.FieldAddr, IlOpKind.IndexAddr -> {
            return 1
        }
    }
    return -1
}

// Whether operand `index` of `op` reaches a slot's storage, and not a copy of its value: an
// object, the operand of an `Addr` or a `Box`, the operand of a `Deref` when it is a value (a
// deref of a value is its address), a method's receiver when it is storage (a value the call
// addresses; a pointer or a handle is passed as the value it holds), and an argument the
// call's record says is addressed (`places`) or fills (`writes`), or whose parameter is
// declared a pointer. For the held analysis: such a slot's address is in what the op makes.
fun ilMachineReachesStorage(il: *IlBody, op: *IlOp, index: Int): Bool {
    val kind: IlOpKind = op.kind
    if (ilMachineObjectOperand(kind) == index) {
        return true
    }
    if ((kind == IlOpKind.Addr || kind == IlOpKind.Box) && index == 1) {
        return true
    }
    if (kind == IlOpKind.Deref && index == 1) {
        return ilMachineIsStorage(il, ilOperandAt(op.operands, 1))
    }
    if (kind == IlOpKind.Call || kind == IlOpKind.CallVoid || kind == IlOpKind.SpanOf) {
        val method: *IlMethod = ilMethodOf(il, op)
        if (method == null) {
            return false
        }
        val first: Int = ilReuseArgBase(kind)
        if (index < first) {
            return false
        }
        // A method's receiver: its storage when it is storage - a value the call addresses
        // (`T* self`); a pointer or a handle is passed as the value it holds.
        if (method.kind == IlMethodKind.Method && index == first) {
            return ilMachineIsStorage(il, ilOperandAt(op.operands, index))
        }
        // An argument's position is its distance from the first one: the receiver of a
        // `Method` stands there as position 0, and the record's masks and its `argTypes`
        // number the same way (`placesMask` gives argument `i` the position `i + 1`;
        // `ilOperandIsOut` reads `index - base`).
        val position: Int = index - first
        if (ilWritesHas(method.places, position) || ilWritesHas(method.writes, position)) {
            return true
        }
        // A parameter declared a pointer takes a value's address (`ilValText`, by the
        // expected type): `spanOf(xs)`.
        if (position < method.argTypes.size()) {
            val paramType: AstXmlNode = ilTypeNode(il, method.argTypes[position])
            if (xmlKind(paramType) == AstNodeCategory.TypePointer) {
                return ilMachineIsStorage(il, ilOperandAt(op.operands, index))
            }
        }
        return false
    }
    return false
}

// Whether the slot stands for storage in the rewrite - its address is taken: an object, or a
// method's receiver. Typed, and of no handle or pointer type, whose value is the address
// (`IlExtractor.needsPlace`); an argument the call addresses is spelled `&r` over a read.
fun ilMachineIsAddressed(il: *IlBody, op: *IlOp, index: Int): Bool {
    val kind: IlOpKind = op.kind
    val slot: Int = ilOperandAt(op.operands, index)
    if (ilMachineObjectOperand(kind) == index) {
        return ilMachineIsStorage(il, slot)
    }
    if (kind == IlOpKind.Call || kind == IlOpKind.CallVoid || kind == IlOpKind.SpanOf) {
        val method: *IlMethod = ilMethodOf(il, op)
        if (method != null && method.kind == IlMethodKind.Method && index == ilReuseArgBase(kind)) {
            return ilMachineIsStorage(il, slot)
        }
    }
    return false
}

// Whether a slot is storage a callee reaches into, and not a value to copy.
fun ilMachineIsStorage(il: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val typeNode: AstXmlNode = ilVarType(il, slot)
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    return !ilIsHandleType(*typeNode)
}

// ---- the rewrite ----------------------------------------------------------------------------------

// The body with every field's uses through the instance.
fun ilMachineRewrite(
    il: *IlBody, stateSlot: Int, field: *List<Bool>, names: *List<Str>
): IlMachineInstance {
    var fields: List<IlMachineField> = List<IlMachineField>()
    var poolOf: List<Int> = List<Int>(il.vars.size(), -1)
    var s: Int = 0
    while (s < il.vars.size()) {
        if (field[s] && s != stateSlot) {
            fields.append(IlMachineField(names[s], ilVarType(il, s), s))
            poolOf[s] = ilForPool(il, names[s])
        }
        s++
    }
    val instance: IlMachineInstance = IlMachineInstance(fields, stateSlot)
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    // The typed temporaries the pass makes, declared with the frame; and the counter of
    // its temporaries, after the frame's last `_sm_base<n>`.
    var declared: List<Int> = List<Int>()
    var nextTemp: Int = 1
    for (*slot in il.vars) {
        val taken: Int = ilMachineTempNumber(slot.name)
        if (taken >= nextTemp) {
            nextTemp = taken + 1
        }
    }
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: IlOp = *il.ops[i]
        val line: Int = il.lines[i]
        val col: Int = il.cols[i]
        // A field's declaration is the class's, not the method's. `DeclareInit` names the
        // slot alone (`LinearFormSig.kt`: the initializer is a separate assignment), so it
        // is a declaration too and stores nothing: the op that fills the slot is the store
        // (`FieldAddr` of it, then `initByValue` through that).
        if ((op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit)
            && ilMachineIsField(op.operands, 0, *field)
        ) {
            i++
            continue
        }
        var kind: IlOpKind = op.kind
        var operands: List<Int> = List<Int>()
        for (value in op.operands) {
            operands.append(value)
        }
        // `&x` of a field is the field's address; so is a deref of it, which spells the same
        // (`*xs` at an argument).
        if ((kind == IlOpKind.Addr || kind == IlOpKind.Deref)
            && ilMachineIsField(op.operands, 1, *field)
            && ilMachineIsStorage(il, op.operands[1])
        ) {
            kind = IlOpKind.FieldAddr
            operands = ilOps3(ilOperandAt(op.operands, 0), stateSlot, poolOf[op.operands[1]])
        }
        // A compound assignment's raw form is spelled in place on its left operand (`i += 1`),
        // which is the slot it also writes. For a field it is the plain operation, read and
        // stored - the way a capture's is (`assignCompound`).
        if (kind == IlOpKind.BinaryOp && ilMachineIsField(operands, 0, *field)) {
            val raw: Int = ilOperandAt(operands, 1)
            if (raw >= 0 && raw < il.pool.size() && isCompoundAssignOp(il.pool[raw])) {
                operands[1] = ilForPool(il, compoundBinaryOp(il.pool[raw]))
            }
        }
        var pre: List<IlOp> = List<IlOp>()
        var post: List<IlOp> = List<IlOp>()
        // A call through a field - a function the machine captured (`keep(item)`) - names its
        // callee by the slot the record names (`ilCallVal` reads the name off the frame), and a
        // field has no name of its own in the method. The value is read into a temporary of its
        // type, and the record names that one: the form the lowerer makes for a capture a
        // lambda calls (`_sm_base3 = self.f; _sm_base3(n)`). A callable is a record, so the
        // temporary is never inlined (`ilTypedTempFolds`), and its name is declared.
        if (kind == IlOpKind.Call || kind == IlOpKind.CallVoid) {
            var m: Int = 0
            while (m < operands.size()) {
                if (ilOperandKind(op, m) != IlOperandKind.Method) {
                    m++
                    continue
                }
                val recordAt: Int = operands[m]
                if (recordAt < 0 || recordAt >= il.methods.size()) {
                    break
                }
                val record: *IlMethod = *il.methods[recordAt]
                val callee: Int = ilMachineSlotNamed(il, record.name)
                // Bounded by the marks, as every per-slot table is: a slot the pass added is
                // never a field, and a record naming one must not read past them.
                if (record.kind == IlMethodKind.Function && record.staticBase < 0
                    && callee >= 0 && callee < field.size() && field[callee]
                ) {
                    val copy: Int = ilMachineTemp(il, *declared, ilVarType(il, callee), *nextTemp)
                    pre.append(IlOp(IlOpKind.GetField, ilOps3(copy, stateSlot, poolOf[callee])))
                    var named: IlMethod = *record
                    named.name = il.vars[copy].name
                    il.methods.append(named)
                    operands[m] = il.methods.size() - 1
                }
                break
            }
        }
        val writes: Bool = ilWritesDestination(kind)
        var j: Int = 0
        while (j < operands.size()) {
            // The destination is written, not read (below); everything else that is a slot
            // is read - a `Store`'s pointer included, which stands first.
            if (j == 0 && writes) {
                j++
                continue
            }
            // Only a slot stands for a value: a text, a type, a method or a label operand is
            // an index into another table, and may number a field slot by coincidence.
            val position: IlOperandKind = ilOperandKind(op, j)
            if (position != IlOperandKind.Var && position != IlOperandKind.Value
                && position != IlOperandKind.Out
            ) {
                j++
                continue
            }
            val value: Int = operands[j]
            if (!ilMachineIsField(operands, j, *field) || value == stateSlot) {
                j++
                continue
            }
            val at: IlOp = IlOp(kind, operands)
            if (ilMachineIsAddressed(il, *at, j)) {
                // The field's storage: its address, typed as the slot is.
                val inner: AstXmlNode = ilVarType(il, value)
                val pointer: AstXmlNode = ilPointerNode(*inner)
                val address: Int = ilMachineTemp(il, *declared, pointer, *nextTemp)
                pre.append(
                    IlOp(IlOpKind.FieldAddr, ilOps3(address, stateSlot, poolOf[value]))
                )
                operands[j] = address
            } else if (ilMachineReachesStorage(il, *at, j)) {
                // The op takes the slot's place or storage - an argument the call's record
                // addresses or fills, one whose parameter is a pointer, the source of an
                // address or of a box, a deref of the value. The read is untyped, so it is
                // always inlined, and the `&` the printer spells lands on the field itself.
                val read: Int = ilMachineTemp(il, *declared, xmlEmptyNode(), *nextTemp)
                pre.append(IlOp(IlOpKind.Declare, ilOps1(read)))
                pre.append(IlOp(IlOpKind.GetField, ilOps3(read, stateSlot, poolOf[value])))
                operands[j] = read
            } else {
                // A read of the value, typed as the field is: the type travels with it to
                // the printer, which decides by it (`ilReceiverArg`, the step's wrap, the
                // concat fusion's items). A scalar or a handle is inlined at this one read
                // (`ilTypedTempFolds`); a record stays a named copy, as the extraction of
                // the statement rewrite made one.
                val read: Int = ilMachineTemp(il, *declared, ilVarType(il, value), *nextTemp)
                pre.append(IlOp(IlOpKind.GetField, ilOps3(read, stateSlot, poolOf[value])))
                operands[j] = read
            }
            j++
        }
        var put: Bool = true
        if (writes && ilMachineIsField(operands, 0, *field)) {
            val dst: Int = operands[0]
            if (kind == IlOpKind.SetVar) {
                // A plain copy is the store itself.
                post.append(
                    IlOp(IlOpKind.SetField, ilOps3(stateSlot, poolOf[dst], ilOperandAt(operands, 1)))
                )
                put = false
            } else {
                // The op writes a temporary of the field's type, declared with the frame,
                // and the store follows: a value a field is defined by may be one the
                // printer cannot inline (a list literal, a construction), and a typed
                // temporary is inlined only where it can be (`ilTypedTempFolds`).
                val made: Int = ilMachineTemp(il, *declared, ilVarType(il, dst), *nextTemp)
                operands[0] = made
                post.append(IlOp(IlOpKind.SetField, ilOps3(stateSlot, poolOf[dst], made)))
            }
        }
        if (put) {
            pre.append(IlOp(kind, operands))
        }
        for (*added in pre) {
            ops.append(*added)
            lines.append(line)
            cols.append(col)
        }
        for (*added in post) {
            ops.append(*added)
            lines.append(line)
            cols.append(col)
        }
        i++
    }
    // The typed temporaries with the frame's declarations, at the top.
    var head: List<IlOp> = List<IlOp>()
    var headLines: List<Int> = List<Int>()
    var headCols: List<Int> = List<Int>()
    i = 0
    while (i < declared.size()) {
        head.append(IlOp(IlOpKind.Declare, ilOps1(declared[i])))
        headLines.append(0)
        headCols.append(0)
        i++
    }
    for (*added in ops) {
        head.append(*added)
    }
    for (added in lines) {
        headLines.append(added)
    }
    for (added in cols) {
        headCols.append(added)
    }
    il.ops = head
    il.lines = headLines
    il.cols = headCols
    return instance
}

// Whether operand `index` is a slot that is a field. Bounded by the marks and not by the frame:
// the pass adds slots as it goes, and one of its own is never a field - the marks were
// made before them.
fun ilMachineIsField(operands: *List<Int>, index: Int, field: *List<Bool>): Bool {
    val slot: Int = ilOperandAt(operands, index)
    return slot >= 0 && slot < field.size() && field[slot]
}

// The slot a name is in the frame, or -1: the first named so. A call's record names its
// callee's slot this way.
fun ilMachineSlotNamed(il: *IlBody, name: Str): Int {
    var i: Int = 0
    while (i < il.vars.size()) {
        if (il.vars[i].name == name) {
            return i
        }
        i++
    }
    return -1
}

// The number in a temporary's name (`_sm_base7`): 0 for a name that is not one's.
fun ilMachineTempNumber(name: Str): Int {
    if (!name.startsWith("_sm_base")) {
        return 0
    }
    val digits: Str = name.substr(8, name.size() - 8)
    if (digits.size() == 0) {
        return 0
    }
    var value: Int = 0
    var i: Int = 0
    while (i < digits.size()) {
        val ch: Char = digits[i]
        if (ch < '0' || ch > '9') {
            return 0
        }
        value = value * 10 + (ch - '0')
        i++
    }
    return value
}

// A temporary of the pass's own, `_sm_base<n>` after the frame's last. Typed when a type is
// given, and then declared with the frame (`declared`); untyped else, declared by the caller
// where it is first written.
fun ilMachineTemp(
    il: *IlBody, declared: *List<Int>, typeNode: AstXmlNode, nextTemp: *Int
): Int {
    val slot: Int = il.vars.size()
    il.vars.append(
        IlVar("_sm_base" + ilIntText(nextTemp[0]), ilMachineType(il, typeNode), IlVarKind.Temp)
    )
    nextTemp[0] = nextTemp[0] + 1
    if (!xmlIsEmpty(typeNode)) {
        declared.append(slot)
    }
    return slot
}

// The type table's entry for a slot of the pass's: the type's (`ilForType`), or the
// untyped `?` the frame uses.
fun ilMachineType(il: *IlBody, typeNode: AstXmlNode): Int {
    if (xmlIsEmpty(typeNode)) {
        var i: Int = 0
        while (i < il.types.size()) {
            if (il.types[i] == "?") {
                return i
            }
            i++
        }
        il.types.append("?")
        il.typeNodes.append(xmlEmptyNode())
        return il.types.size() - 1
    }
    return ilForType(il, typeNode)
}
