// OptimizeIl.kt
//
// The optimizer on the form. A body is extracted into instructions and optimized there, one
// instruction at a time. The passes that rewrote the lowered statements moved here one at a
// time, each deleted from the statements once its twin here held - the rule the linear form's
// plan set (impl_specs/linear-form-plan.md, "What this plan does not do") - and
// `src/optimizations/` is gone: the finishing's loop keeps its hoisting, its peephole and its
// flattening, and a machine's methods are not re-cleaned.
//
// A pass stands among the form's own - the span binding, the for-walk, the concat fusion, the
// reference promotion and the reuse - in the emitter's order (`emitBodyAt`,
// src/codegen/IlMachine.kt), and is checked like one of them under `--verify-il`
// (src/linear/VerifyIl.kt), by the stage's name.
//
// What a pass asks of a body is its facts (`IlFacts`): per instruction the slots it reads
// and the slots it writes, and the block it falls in; once per body, the slots whose storage
// is handed out.

package linear

import common

// One body's facts, read in one walk (`ilFactsOf`).
data class IlFacts(
    // Per instruction: the slots it reads, and the slots it writes.
    var reads: List<List<Int>>,

    var writes: List<List<Int>>,

    // Per instruction: the block it falls in. A block is the run of instructions between two
    // boundaries - a label or a jump, the boundary's own instruction included - so no jump
    // lands inside one: a slot written and read inside a block is live for that block only.
    var blocks: List<Int>,

    // Per slot: whether its storage is handed out.
    var escapes: List<Bool>,

    // Per slot: the instruction that declares it, or -1 - a parameter, a slot declared where
    // it is initialised, a slot the extractor made.
    var declaredAt: List<Int>,

    // Per slot: the instructions that read it.
    var readers: List<List<Int>>
)

// Whether an instruction ends a block: a label, or a jump.
fun ilIsBoundary(kind: IlOpKind): Bool {
    return kind == IlOpKind.Label || kind == IlOpKind.Goto || kind == IlOpKind.IfTrue
            || kind == IlOpKind.IfFalse
}

// A call: one that names a declaration or a callable slot, and takes arguments it may read,
// keep or write through. A construction and a pack take values too, but copy them into their
// fields and elements.
fun ilIsCall(kind: IlOpKind): Bool {
    when (kind) {
        IlOpKind.Call, IlOpKind.CallVoid, IlOpKind.SpanOf -> {
            return true
        }

        IlOpKind.CallIndirect, IlOpKind.CallIndirectVoid -> {
            return true
        }
    }
    return false
}

// The first operand of an instruction that is a value it passes on - a call's argument (the
// receiver counts as one, as the ABI does), a construction's, a pack's.
fun ilArgBase(kind: IlOpKind): Int {
    when (kind) {
        IlOpKind.CallVoid, IlOpKind.CallIndirectVoid, IlOpKind.Pack -> {
            return 1
        }
    }
    return 2
}

// Whether an instruction takes the address of a part of a slot: its destination is an
// address into the base's storage, live as long as any read of it is.
fun ilIsAddress(kind: IlOpKind): Bool {
    return kind == IlOpKind.FieldAddr || kind == IlOpKind.IndexAddr
}

// The number recorded for `key`, `missing` when there is none.
fun ilStrIntAt(map: *Dictionary<Str, Int>, key: Str, missing: Int): Int {
    val found: *Int = map.getPtr(key)
    if (found == null) {
        return missing
    }
    return * found
}

// Whether the read `at` of the address `temp` uses it in place: in the block it was taken
// in, and through an instruction that spends it - a field or an element read or written
// through it, a call that takes it as an argument, the next address built on it. A read in
// another block, or one that keeps the address (a copy into a slot, a return, a
// construction's field), hands it on.
fun ilAddressSpent(il: *IlBody, facts: *IlFacts, temp: Int, takenAt: Int, at: Int): Bool {
    if (facts.blocks[at] != facts.blocks[takenAt]) {
        return false
    }
    val op: IlOp = il.ops[at]
    when (op.kind) {
        IlOpKind.GetField, IlOpKind.GetIndex, IlOpKind.FieldAddr, IlOpKind.IndexAddr -> {
            return op.operands.size() > 1 && op.operands[1] == temp
        }

        IlOpKind.SetField, IlOpKind.SetIndex, IlOpKind.Store -> {
            return op.operands.size() > 0 && op.operands[0] == temp
        }
    }
    // It is a read of the address, so never the destination: an argument.
    return ilIsCall(op.kind) && op.operands.size() > ilArgBase(op.kind)
}

// A body's facts: one walk over its instructions, then one over the addresses it takes.
//
// A slot's storage is handed out by - an argument of a call, a construction or a pack (a `*T`
// parameter keeps its address, and a callee may keep what it is given); the source of an
// address (`Addr`), of a box, of a load through a pointer (`Deref`), and the pointer a store
// goes through (`Store`) - the shapes that were a name under `&`/`*` or in an argument's
// place in the statements. The value such a store writes is only read. A copy's source
// (`CopyValue`) is copied and is not.
//
// An address into a slot (`FieldAddr`, `IndexAddr`) is that slot's storage as long as some
// read of it lives: one in another block, or one that keeps it, hands the *root* out - the
// slot the chain of addresses starts from. A read that spends it in place, in the block it was
// taken in, hands nothing on: `xs[i].append(x)` takes `xs[i]`'s address and hands it to the
// call, as the statements' path did.
//
// One read no operand spells is counted here: a call through a slot of callable type names
// the slot by its method record (`ilNamedCallee`), so the slot is read, and handed out for a
// pass's purposes - the read stays where the name says, whatever a pass does to operands.
fun ilFactsOf(il: *IlBody): IlFacts {
    val slots: Int = il.vars.size()
    var facts: IlFacts = IlFacts(
        List<List<Int>>(), List<List<Int>>(), List<Int>(),
        List<Bool>(slots, false), List<Int>(slots, -1), List<List<Int>>(slots, List<Int>())
    )
    val byName: Dictionary<Str, Int> = ilSlotsByName(il)
    var addresses: List<Int> = List<Int>()
    var block: Int = 0
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (ilIsBoundary(op.kind)) {
            block++
        }
        facts.blocks.append(block)
        var reads: List<Int> = List<Int>()
        var writes: List<Int> = List<Int>()
        // A declaration is storage: it names its slot and neither reads nor writes it.
        if (op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit) {
            if (op.kind == IlOpKind.Declare && op.operands.size() > 0 && op.operands[0] >= 0
                && op.operands[0] < slots
            ) {
                facts.declaredAt[op.operands[0]] = i
            }
            facts.reads.append(reads)
            facts.writes.append(writes)
            i++
            continue
        }
        val writesDst: Bool = ilWritesDestination(op.kind)
        // The operand whose storage a load, a box, an address or a store through a pointer
        // reaches: the pointer or the value of a `Deref`/`Box`/`Addr`, the pointer of a `Store`
        // (its value is only read).
        val addressSource: Bool = op.kind == IlOpKind.Deref || op.kind == IlOpKind.Box
                || op.kind == IlOpKind.Addr
        val storedThrough: Bool = op.kind == IlOpKind.Store
        val passesOn: Bool = ilIsCall(op.kind) || op.kind == IlOpKind.CallCtor
                || op.kind == IlOpKind.Pack
        var j: Int = 0
        while (j < op.operands.size()) {
            val kind: IlOperandKind = ilOperandKind(op, j)
            if (kind == IlOperandKind.Var || kind == IlOperandKind.Value) {
                val slot: Int = op.operands[j]
                if (slot >= 0 && slot < slots) {
                    if (j == 0 && writesDst) {
                        writes.append(slot)
                    } else {
                        reads.append(slot)
                        facts.readers[slot].append(i)
                        if ((passesOn && j >= ilArgBase(op.kind)) || (addressSource && j == 1)
                            || (storedThrough && j == 0)
                        ) {
                            facts.escapes[slot] = true
                        }
                    }
                }
            }
            j++
        }
        // A call through a slot of callable type reads it by name (`ilNamedCallee`): a read
        // no operand carries, so a pass that rewrites operands - the local merge - cannot
        // move it, and the slot counts as handed out.
        val named: Int = ilNamedCallee(il, op, *byName)
        if (named >= 0) {
            reads.append(named)
            facts.readers[named].append(i)
            facts.escapes[named] = true
        }
        if (ilIsAddress(op.kind)) {
            addresses.append(i)
        }
        facts.reads.append(reads)
        facts.writes.append(writes)
        i++
    }
    // The slot each address enters, for the address built on it.
    var roots: List<Int> = List<Int>(slots, -1)
    for (at in addresses) {
        val address: IlOp = il.ops[at]
        val temp: Int = address.operands[0]
        val base: Int = address.operands[1]
        if (temp < 0 || temp >= slots || base < 0 || base >= slots) {
            continue
        }
        var root: Int = base
        if (roots[base] >= 0) {
            root = roots[base]
        }
        roots[temp] = root
        for (reader in facts.readers[temp]) {
            if (reader != at && !ilAddressSpent(il, facts, temp, at, reader)) {
                facts.escapes[root] = true
            }
        }
    }
    return facts
}

// The optimizer's passes over one unit, as the emitter runs them after the extraction: the
// jump cleanup first (`JumpsIl.kt`), so the reads a constant may stand for are not cut by a
// jump that goes; then the constants and the branches (`ConstIl.kt`); the cleanup again, for
// a branch that became a `goto` or nothing; and last the dead stores and the declarations
// they leave (`DeadIl.kt`) - a slot a constant stood for, a branch that went. The form's own
// passes after them read a body whose jumps land where they end and without what no
// instruction reads. Answers whether any body changed. (The local merge stands apart, last of
// all: `MergeSlotsIl.kt`.)
fun ilOptimizeUnit(unit: *IlUnit): Bool {
    // To a fixed point, as the statement optimizer's own loop was: what one round drops - a
    // branch on a literal, the `goto` and the label that hid behind it - brings a write and a
    // read next to each other for the next.
    var changed: Bool = false
    var again: Bool = true
    var round: Int = 0
    while (again && round < 4) {
        round++
        again = ilCleanJumpsUnit(unit)
        if (ilFoldConstantsUnit(unit)) {
            again = true
        }
        if (ilCleanJumpsUnit(unit)) {
            again = true
        }
        if (ilDropDeadUnit(unit)) {
            again = true
        }
        if (again) {
            changed = true
        }
    }
    return changed
}
