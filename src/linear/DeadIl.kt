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
// for every method of the class at once - not this pass's, which sees one body.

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
