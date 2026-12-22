// MergeSlotsIl.kt
//
// One slot per type and block, instead of one per local (the statement optimizer's
// `mergeLocals`, on the form):
//
//   Str a;  Str b;                    Str a;
//   ...  a = x.toString();  ...   ->  ...  a = x.toString();  ...
//   L4:;  b = y.toString();           L4:;  a = y.toString();
//
// `a` and `b` are each written once and read once inside one block, so neither is live while
// the other is, and both are declared at the top of the body. Sharing one slot is one fewer
// object constructed and destroyed - for a `Str`, a `List` or a class, which the C++ compiler
// does not overlap. A scalar buys no stack either way (it is already a register), only a
// shorter declaration.
//
// A flag is the case the plain block test misses. A `Bool` local's one read is usually the
// `if` that closes the block it was written in, and that jump stands in the *next* block
// (`IlFacts.blocks` counts a boundary where it starts), so the same-block test rejects the
// very flags an if-chain makes. The flag is dead once the branch decided, and the branch is
// reached only by falling out of the block that wrote it, so a `Bool` written in one block
// and read by the next block's opening conditional shares too. Only `Bool`: a `Str`/object
// slot wants its block to hold it.
//
// Each restriction is a refusal: the slot is a local's or the lowering's own expression slot
// declared bare at the top of the body (a parameter, a slot declared where it is initialised
// and the extractor's temporaries are not candidates), its storage is never handed out
// (`IlFacts.escapes`), it is written once and read once, the read after the write, and both
// in one block - or the flag's case.

package linear

import common

// A local that may share its slot: the slot, its type's text, where it is written, and the
// block the write falls in.
data class IlMergeLocal(
    var slot: Int,

    var typeText: Str,

    var write: Int,

    var block: Int
)

// Whether the slot may share: the restrictions above.
fun ilMergeShares(
    il: *IlBody, facts: *IlFacts, slot: Int, writes: *List<Int>, reads: *List<Int>,
    writeAt: *List<Int>, readAt: *List<Int>
): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val kind: IlVarKind = il.vars[slot].kind
    if (kind != IlVarKind.Local && kind != IlVarKind.Expression) {
        return false
    }
    val typeIndex: Int = il.vars[slot].typeIndex
    if (typeIndex < 0 || typeIndex >= il.types.size()) {
        return false
    }
    if (facts.escapes[slot]) {
        return false
    }
    if (writes[slot] != 1 || reads[slot] != 1) {
        return false
    }
    val write: Int = writeAt[slot]
    val read: Int = readAt[slot]
    if (write < 0 || read < 0 || write >= read) {
        return false
    }
    val writeBlock: Int = facts.blocks[write]
    val readBlock: Int = facts.blocks[read]
    if (writeBlock == readBlock) {
        return true
    }
    if (ilTypeName(il, typeIndex) != "Bool" || readBlock != writeBlock + 1) {
        return false
    }
    val reader: IlOp = il.ops[read]
    return reader.kind == IlOpKind.IfTrue || reader.kind == IlOpKind.IfFalse
}

// The body with its locals sharing one slot per type and block. A write keeps its place, so
// evaluation order and side effects do not move. Answers whether the body changed.
fun ilMergeSlots(il: *IlBody): Bool {
    val slots: Int = il.vars.size()
    if (slots == 0 || il.ops.size() == 0) {
        return false
    }
    val facts: IlFacts = ilFactsOf(il)

    // How often each slot is written and read, and where.
    var writes: List<Int> = List<Int>(slots, 0)
    var reads: List<Int> = List<Int>(slots, 0)
    var writeAt: List<Int> = List<Int>(slots, -1)
    var readAt: List<Int> = List<Int>(slots, -1)
    var i: Int = 0
    while (i < il.ops.size()) {
        for (slot in facts.writes[i]) {
            writes[slot] = writes[slot] + 1
            writeAt[slot] = i
        }
        for (slot in facts.reads[i]) {
            reads[slot] = reads[slot] + 1
            readAt[slot] = i
        }
        i++
    }

    // The locals that may share, in the order their declarations stand.
    var candidates: List<IlMergeLocal> = List<IlMergeLocal>()
    i = 0
    while (i < il.ops.size()) {
        val op: IlOp = il.ops[i]
        if (op.kind == IlOpKind.Declare && op.operands.size() > 0
            && ilMergeShares(il, facts, op.operands[0], writes, reads, writeAt, readAt)
        ) {
            val slot: Int = op.operands[0]
            candidates.append(
                IlMergeLocal(slot, ilTypeName(il, il.vars[slot].typeIndex), writeAt[slot], facts.blocks[writeAt[slot]])
            )
        }
        i++
    }
    if (candidates.size() < 2) {
        return false
    }

    // The slots taken over: one per ordinal a type has already reached in a block, so two
    // locals share exactly when their blocks differ. The owner must be declared before the
    // local is written - every declaration is at the top of the body, and this keeps it so
    // for a slot the statements left in place.
    var taken: Dictionary<Str, Int> = Dictionary<Str, Int>()
    var reached: Dictionary<Str, Int> = Dictionary<Str, Int>()
    var merge: Dictionary<Int, Int> = Dictionary<Int, Int>()
    for (*local in candidates) {
        val typeText: Str = local.typeText
        val blockText: Str = local.block.toString()
        val reachedKey: Str = `@typeText#@blockText`
        val ordinal: Int = ilStrIntAt(*reached, reachedKey, 0)
        reached.insert(reachedKey, ordinal + 1)
        val ordinalText: Str = ordinal.toString()
        val slotKey: Str = `@typeText#@ordinalText`
        val owner: *Int = taken.getPtr(slotKey)
        if (owner == null) {
            taken.insert(slotKey, local.slot)
        } else {
            if (facts.declaredAt[*owner] >= 0 && facts.declaredAt[*owner] < local.write) {
                merge.insert(local.slot, * owner)
            }
        }
    }
    if (merge.size() == 0) {
        return false
    }

    // The write and the read of a merged slot name its owner; its declaration goes. The slot
    // stays in the frame, named by no instruction: a declaration is printed for a `Declare`,
    // and this one's is gone.
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    i = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Declare && op.operands.size() > 0 && merge.has(op.operands[0])) {
            i++
            continue
        }
        var operands: List<Int> = List<Int>()
        var j: Int = 0
        while (j < op.operands.size()) {
            var value: Int = op.operands[j]
            val kind: IlOperandKind = ilOperandKind(op, j)
            if (kind == IlOperandKind.Var || kind == IlOperandKind.Value) {
                val target: *Int = merge.getPtr(value)
                if (target != null) {
                    value = * target
                }
            }
            operands.append(value)
            j++
        }
        ops.append(IlOp(op.kind, operands))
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
fun ilMergeSlotsUnit(unit: *IlUnit): Bool {
    var changed: Bool = ilMergeSlots(*unit.body)
    for (*lambda in unit.lambdas) {
        if (ilMergeSlots(lambda)) {
            changed = true
        }
    }
    return changed
}
