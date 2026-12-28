// DeadIl.kt
//
// Dead stores and dead locals on the form: the statement optimizer's `deadStores` and
// `deadLocals` as one pass over the instruction list.
//
//   t = a + 2;   ->   (gone: nothing in the body reads t)
//   t = f(x);    ->   f(x);      (the call is what the instruction was for)
//   U u;         ->   (gone)     (nothing reads u or writes it: storage nothing uses, a
//                                constructor and a destructor with it, for a `Str`, a `List`
//                                or a class)
//
// A store to a slot the body never reads is a store to nothing: the value cannot be observed.
// The slot must be one the body declares - a local, the lowering's expression slot, a
// temporary the extractor made - and never a parameter. A call keeps running without its
// destination; everything else goes whole, a construction and a pack among them: their
// arguments are instructions of their own here, and each keeps its own call. (The statement
// pass kept a construction whose argument held a call, since it could not split the two.)
// What a dropped instruction read is unread in its turn, so one walk keeps a list: a slot
// whose last reader went puts its own writers on it. Last, a declaration nothing names goes -
// the other half: the store goes first, the storage it wrote is left over.
//
// Not a liveness analysis: a slot read anywhere in the body, before the store or after it,
// keeps every store to it, as the statement pass kept them. And a field is not a slot: a
// machine's method writes its state through `self`, and whether a field is read is a question
// for every method of the class at once - not this pass's, which sees one body. It is
// answered once per machine, where the machine is made (`ilMachineDeadFields`), and what it
// answers is taken out before this pass runs (`ilDropDeadFieldStores`).

package linear

import common

// The slot an instruction is a store to, when the pass may take it: it writes a slot the body
// declares, and it is one the rule above knows. -1 for any other instruction.
fun ilDeadStoreOf(il: *IlBody, facts: *IlFacts, at: Int): Int {
    if (facts.writes[at].size() != 1) {
        return -1
    }
    val slot: Int = facts.writes[at][0]
    if (slot < 0 || slot >= il.vars.size() || il.vars[slot].kind == IlVarKind.Argument) {
        return -1
    }
    when (il.ops[at].kind) {
        IlOpKind.Call, IlOpKind.CallIndirect, IlOpKind.SpanOf -> {
            return slot
        }

        IlOpKind.SetVar, IlOpKind.SetVar_Null, IlOpKind.BinaryOp, IlOpKind.UnaryOp -> {
            return slot
        }

        IlOpKind.Cast, IlOpKind.Box, IlOpKind.Deref, IlOpKind.CopyValue -> {
            return slot
        }

        IlOpKind.GetField, IlOpKind.GetIndex, IlOpKind.FieldAddr, IlOpKind.IndexAddr -> {
            return slot
        }

        IlOpKind.GetStatic, IlOpKind.GetStaticAddr, IlOpKind.Addr -> {
            return slot
        }

        IlOpKind.CallCtor, IlOpKind.Pack, IlOpKind.Concat -> {
            return slot
        }
    }
    return -1
}

// A call without its destination: `Call` is a `CallVoid`, `CallIndirect` a `CallIndirectVoid`,
// and the span conversion the call it is spelled as.
fun ilCallWithoutValue(op: *IlOp): IlOp {
    var kind: IlOpKind = IlOpKind.CallVoid
    if (op.kind == IlOpKind.CallIndirect) {
        kind = IlOpKind.CallIndirectVoid
    }
    var operands: List<Int> = List<Int>()
    var j: Int = 1
    while (j < op.operands.size()) {
        operands.append(op.operands[j])
        j++
    }
    return IlOp(kind, operands)
}

// The body without its dead stores and the declarations they leave. Answers whether it changed.
fun ilDropDead(il: *IlBody): Bool {
    val count: Int = il.ops.size()
    val slots: Int = il.vars.size()
    if (count == 0 || slots == 0) {
        return false
    }
    val facts: IlFacts = ilFactsOf(il)

    // How many instructions read each slot, which write it, and how many of them are left.
    var readers: List<Int> = List<Int>(slots, 0)
    var writers: List<List<Int>> = List<List<Int>>(slots, List<Int>())
    var written: List<Int> = List<Int>(slots, 0)
    var i: Int = 0
    while (i < count) {
        for (slot in facts.reads[i]) {
            readers[slot] = readers[slot] + 1
        }
        if (facts.writes[i].size() == 1) {
            val slot: Int = facts.writes[i][0]
            writers[slot].append(i)
            written[slot] = written[slot] + 1
        }
        i++
    }

    // One walk over a list: every store to a slot nothing reads is on it, and a slot whose
    // last reader went puts its own writers on it.
    var gone: List<Bool> = List<Bool>(count, false)
    var kept: List<Bool> = List<Bool>(count, false)
    var queue: List<Int> = List<Int>()
    i = 0
    while (i < count) {
        val slot: Int = ilDeadStoreOf(il, *facts, i)
        if (slot >= 0 && readers[slot] == 0) {
            queue.append(i)
        }
        i++
    }
    var head: Int = 0
    var changed: Bool = false
    while (head < queue.size()) {
        val at: Int = queue[head]
        head++
        if (gone[at] || kept[at]) {
            continue
        }
        val op: IlOp = il.ops[at]
        val slot: Int = facts.writes[at][0]
        changed = true
        written[slot] = written[slot] - 1
        if (ilCallLike(op.kind) || op.kind == IlOpKind.CallIndirect) {
            kept[at] = true
            continue
        }
        gone[at] = true
        for (read in facts.reads[at]) {
            readers[read] = readers[read] - 1
            if (readers[read] != 0) {
                continue
            }
            for (writer in writers[read]) {
                if (ilDeadStoreOf(il, *facts, writer) >= 0) {
                    queue.append(writer)
                }
            }
        }
    }

    // A declaration nothing names: no instruction reads the slot or writes it any more.
    i = 0
    while (i < count) {
        val op: IlOp = il.ops[i]
        if ((op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit)
            && op.operands.size() > 0
        ) {
            val slot: Int = op.operands[0]
            if (slot >= 0 && slot < slots && readers[slot] == 0 && written[slot] == 0) {
                gone[i] = true
                changed = true
            }
        }
        i++
    }
    if (!changed) {
        return false
    }
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    i = 0
    while (i < count) {
        if (gone[i]) {
            i++
            continue
        }
        if (kept[i]) {
            ops.append(ilCallWithoutValue(*il.ops[i]))
        } else {
            ops.append(il.ops[i])
        }
        lines.append(il.lines[i])
        cols.append(il.cols[i])
        i++
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
    return true
}

// The fields of a machine no body of it reads, as keys (`<class>|<field>`): recorded when
// the machine runs, after every method of it is extracted once (`Emitter.emitMachineLowered`) - a
// read is a `GetField` or a `FieldAddr` naming the field, in the method or in a lambda of
// it, whatever its base (a name read anywhere is read). `current` is never among them:
// `tryAdvance` reads it behind the form's back. The class leaves the fields out, the factory
// stores nothing into them, and `ilDropDeadFieldStores` takes the methods' stores out.
var ilMachineDeadFields: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// Every field a body of the unit reads, into `reads` (`ilMachineDeadFields`): a `GetField`
// or a `FieldAddr` naming it - and a call: a callable the machine holds is called as a
// method of `self` (`Call f(self, x)`, `self->f(x)`), which names the field and reads
// nothing else. Asked by name, whatever the base, so a call to a method named like a
// field keeps the field: a read too many costs a line, one too few a program.
fun ilRecordFieldReads(unit: *IlUnit, reads: *Dictionary<Str, Bool>): Unit {
    ilRecordFieldReadsBody(*unit.body, reads)
    for (*lambda in unit.lambdas) {
        ilRecordFieldReadsBody(*lambda, reads)
    }
}

fun ilRecordFieldReadsBody(il: *IlBody, reads: *Dictionary<Str, Bool>): Unit {
    for (*op in il.ops) {
        val operands: *List<Int> = *op.operands
        if (op.kind == IlOpKind.GetField || op.kind == IlOpKind.FieldAddr) {
            reads.insert(ilPoolText(il, ilOperandAt(operands, 2)), true)
        } else if (op.kind == IlOpKind.Call || op.kind == IlOpKind.CallVoid) {
            var methodAt: Int = ilOperandAt(operands, 0)
            if (op.kind == IlOpKind.Call) {
                methodAt = ilOperandAt(operands, 1)
            }
            if (methodAt >= 0 && methodAt < il.methods.size()) {
                reads.insert(il.methods[methodAt].name, true)
            }
        }
    }
}

// The class a slot's type names, for a key: the pointee of a pointer - the form writes
// `*M`, the emitter `M*` - and the template of an instantiation (`*M<T>`) are the class.
fun ilClassOfTypeText(typeText: Str): Str {
    var start: Int = 0
    while (start < typeText.size() && typeText[start] == '*') {
        start++
    }
    var end: Int = typeText.size()
    while (end > start && typeText[end - 1] == '*') {
        end--
    }
    var i: Int = start
    while (i < end && typeText[i] != '<') {
        i++
    }
    return typeText.substr(start, i - start)
}

// The key of the `SetField` at `at` - `<class>|<field>`, the class of its base slot's type -
// or "" when its operands are not in the tables.
fun ilSetFieldKey(il: *IlBody, at: Int): Str {
    val op: *IlOp = *il.ops[at]
    val operands: *List<Int> = *op.operands
    val base: Int = ilOperandAt(operands, 0)
    if (base < 0 || base >= il.vars.size()) {
        return ""
    }
    val typeIndex: Int = il.vars[base].typeIndex
    if (typeIndex < 0 || typeIndex >= il.types.size()) {
        return ""
    }
    return ilClassOfTypeText(il.types[typeIndex]) + "|" + ilPoolText(il, ilOperandAt(operands, 1))
}

// The stores to the fields of a machine no body of it reads, out of every body of the unit:
// each `SetField` asked by its base's class. Before the optimizer, so that a value only the
// store read is the optimizer's own dead store; a call keeps running, as ever.
fun ilDropDeadFieldStores(unit: *IlUnit): Bool {
    if (ilMachineDeadFields.size() == 0) {
        return false
    }
    var changed: Bool = ilDropDeadFieldStoresBody(*unit.body)
    for (*lambda in unit.lambdas) {
        if (ilDropDeadFieldStoresBody(*lambda)) {
            changed = true
        }
    }
    return changed
}

fun ilDropDeadFieldStoresBody(il: *IlBody): Bool {
    val count: Int = il.ops.size()
    var gone: List<Bool> = List<Bool>(count, false)
    var any: Bool = false
    var i: Int = 0
    while (i < count) {
        if (il.ops[i].kind == IlOpKind.SetField && ilMachineDeadFields.has(ilSetFieldKey(il, i))) {
            gone[i] = true
            any = true
        }
        i++
    }
    if (!any) {
        return false
    }
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    i = 0
    while (i < count) {
        if (gone[i]) {
            i++
            continue
        }
        ops.append(il.ops[i])
        lines.append(il.lines[i])
        cols.append(il.cols[i])
        i++
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
    return true
}

// Every body of a unit - the function and the lambdas it constructs - since the slots of one
// are not the slots of another.
fun ilDropDeadUnit(unit: *IlUnit): Bool {
    var changed: Bool = ilDropDead(*unit.body)
    for (*lambda in unit.lambdas) {
        if (ilDropDead(lambda)) {
            changed = true
        }
    }
    return changed
}
