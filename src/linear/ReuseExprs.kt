// ReuseExprs.kt: two instructions computing the same pure, memory-independent expression become one
// computation - the second reads the first. Covered: BinaryOp, UnaryOp, FieldAddr, IndexAddr,
// GetStaticAddr (impl_specs/expr-reuse.md). Memory-reading ops and fresh-identity ops (`Pack`,
// `toArray`, `Concat`) are excluded. One linear region at a time: a branch keeps the tables; a label
// keeps entries from at or before the earliest jump to it; a back edge empties them. Operands compare
// by value (slot number and last writer); both slots must be written exactly once. An element address
// dies at an impure call (the buffer may move), unless the callee is proved pure
// (`ilReusePureCall`, the trust `ReusePure.kt` rests on). Runs before `ilReusePure` so the purity
// rule sees the alias a merged address creates.

package linear

import common

// The opcodes this pass reuses: the pure, memory-independent ones (impl_specs/expr-reuse.md).
fun ilReuseExprOp(kind: IlOpKind): Bool {
    return kind == IlOpKind.BinaryOp || kind == IlOpKind.UnaryOp
            || kind == IlOpKind.FieldAddr || kind == IlOpKind.IndexAddr
            || kind == IlOpKind.GetStaticAddr
}

// The call opcodes: every form that names a callee (or a function slot) and may write what it
// is given - a mutating call moves a container's buffer (an append reallocs).
fun ilReuseCallOp(kind: IlOpKind): Bool {
    return ilCallLike(kind) || kind == IlOpKind.CallVoid || kind == IlOpKind.CallIndirect
            || kind == IlOpKind.CallIndirectVoid || kind == IlOpKind.CallCtor
}

// Whether the callee is one the purity table proves writes nothing: such a call moves no buffer.
// The indirect forms and constructions name no callee to trust - a refusal, never a "safe".
fun ilReusePureCall(il: *IlBody, pure: *Dictionary<Str, Bool>, op: *IlOp): Bool {
    val methodIndex: Int = ilReuseMethodIndex(op)
    if (methodIndex < 0 || methodIndex >= il.methods.size()) {
        return false
    }
    return pure.has(il.methods[methodIndex].name)
}

// The container-element addresses: `&xs[i]` names the buffer's storage, which a callee may move.
// A field address keeps its validity across calls - its base is the slot chain the key already
// tracks.
fun ilReuseAddrOp(kind: IlOpKind): Bool {
    return kind == IlOpKind.IndexAddr
}

// Whether the body has a reusable op at all: the cheap gate in front of the scans.
fun ilReuseExprHas(il: *IlBody): Bool {
    for (op in il.ops) {
        if (ilReuseExprOp(( * op).kind)) {
            return true
        }
    }
    return false
}

// The label facts the region rule reads: the earliest op that jumps to each label, and whether any
// jump to it is a back edge. A label no op jumps to is not a fact at all.
fun ilReuseLabelFacts(
    il: *IlBody, first: *Dictionary<Int, Int>, loops: *Dictionary<Int, Bool>
): Unit {
    var labelPos: Dictionary<Int, Int> = Dictionary<Int, Int>()
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Label && op.operands.size() > 0) {
            labelPos.insert(op.operands[0], i)
        }
        i++
    }
    i = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        val kind: IlOpKind = op.kind
        var labelOperand: Int = -1
        if (kind == IlOpKind.Goto) {
            labelOperand = 0
        } else if (kind == IlOpKind.IfTrue || kind == IlOpKind.IfFalse) {
            labelOperand = 1
        }
        if (labelOperand >= 0 && op.operands.size() > labelOperand) {
            val target: Int = op.operands[labelOperand]
            val at: *Int = labelPos.getPtr(target)
            if (at != null) {
                if (*at < i) {
                    // The label sits above its jump: a loop's back edge.
                    loops.insert(target, true)
                }
                val seen: *Int = first.getPtr(target)
                if (seen == null || *seen > i) {
                    first.insert(target, i)
                }
            }
        }
        i++
    }
}

// The entries recorded after `after` do not run on every path into the label, so a join takes them
// past it; the entries at or before it ran on all of them.
fun ilReuseRegionDrop(firstDst: *Dictionary<Str, Int>, firstAt: *Dictionary<Str, Int>, after: Int): Unit {
    var stale: List<Str> = List<Str>()
    for (key in firstAt.keys()) {
        if (*firstAt.getPtr(key) > after) {
            stale.append(key)
        }
    }
    for (key in stale) {
        firstAt.remove(key)
        firstDst.remove(key)
    }
}

// One expression's key: the opcode, then every operand but the destination. A slot contributes its
// number and its last writer, so a reassignment changes the key; constants contribute themselves.
// `lastWrite` is the frame's "last writer of each slot" list, by slot.
fun ilReuseExprKey(op: *IlOp, lastWrite: *List<Int>): Str {
    var key: Str = op.kind.toInt().toString()
    var j: Int = 1
    while (j < op.operands.size()) {
        val operand: Int = op.operands[j]
        val operandKind: IlOperandKind = ilOperandKind(op, j)
        val isSlot: Bool = (operandKind == IlOperandKind.Var || operandKind == IlOperandKind.Value)
                && operand >= 0 && operand < lastWrite.size()
        if (isSlot) {
            key = key + "|#" + operand.toString() + "@" + lastWrite[operand].toString()
        } else {
            key = key + "|=" + operand.toString()
        }
        j++
    }
    return key
}

// The body with every repeated pure memory-independent expression merged into its first occurrence
// in the same linear region. Iterated to a fixpoint: merging `&self->out` is what makes
// `&(that)->pool` match its twin.
fun ilReuseExprs(il: *IlBody, pure: *Dictionary<Str, Bool>): Bool {
    if (il.vars.size() == 0 || il.ops.size() == 0 || !ilReuseExprHas(il)) {
        return false
    }
    var changed: Bool = false
    var progress: Bool = true
    while (progress) {
        progress = false
        val slots: Int = il.vars.size()
        var lastWrite: List<Int> = List<Int>(slots, -1)
        // How many instructions write each slot: only a singly-written slot may be merged.
        var defCount: List<Int> = List<Int>(slots, 0)
        for (*op0 in il.ops) {
            val written0: Int = ilReuseDst(op0)
            if (written0 >= 0 && written0 < slots) {
                defCount[written0]++
            }
        }
        // The tables of the current linear region, and the label facts the region rule reads.
        var labelFirst: Dictionary<Int, Int> = Dictionary<Int, Int>()
        var labelLoops: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
        ilReuseLabelFacts(il, *labelFirst, *labelLoops)
        var firstDst: Dictionary<Str, Int> = Dictionary<Str, Int>()
        var firstAt: Dictionary<Str, Int> = Dictionary<Str, Int>()
        var drop: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
        var replace: Dictionary<Int, Int> = Dictionary<Int, Int>()
        var i: Int = 0
        // Where the walk's most recent non-pure call sits (-1 before one).
        var lastCallAt: Int = -1
        while (i < il.ops.size()) {
            val op: *IlOp = *il.ops[i]
            val kind: IlOpKind = op.kind
            if (kind == IlOpKind.Label) {
                // A back edge empties the tables; any other label keeps only the entries
                // recorded at or before its earliest jump.
                if (op.operands.size() > 0 && labelLoops.has(op.operands[0])) {
                    firstDst = Dictionary<Str, Int>()
                    firstAt = Dictionary<Str, Int>()
                } else if (op.operands.size() > 0) {
                    val earliest: *Int = labelFirst.getPtr(op.operands[0])
                    if (earliest != null) {
                        ilReuseRegionDrop(*firstDst, *firstAt, *earliest)
                    }
                }
            } else if (ilReuseCallOp(kind)) {
                // A pure callee moves no buffer; an impure one may.
                if (!ilReusePureCall(il, *pure, op)) {
                    lastCallAt = i
                }
            } else if (ilReuseExprOp(kind) && op.operands.size() >= 2) {
                val dst: Int = op.operands[0]
                if (dst >= 0 && dst < slots) {
                    val key: Str = ilReuseExprKey(op, lastWrite)
                    val keep: *Int = firstDst.getPtr(key)
                    if (keep == null) {
                        firstDst.insert(key, dst)
                        firstAt.insert(key, i)
                    } else if (ilReuseAddrOp(kind) && *firstAt.getPtr(key) < lastCallAt) {
                        // A call sat between the kept address and this one: the buffer may
                        // have moved, so the classes before and after it stay separate.
                        firstDst.insert(key, dst)
                        firstAt.insert(key, i)
                    } else if (defCount[dst] == 1 && defCount[ * keep] == 1
                    && lastWrite[ * keep] == *firstAt.getPtr(key)) {
                        // Both slots written nowhere else, and the first one's value still
                        // stands: this one is a read of that one.
                        drop.insert(i, true)
                        if (dst != * keep) {
                            replace.insert(dst, *keep)
                        }
                        progress = true
                    }
                }
            }
            val written: Int = ilReuseDst(op)
            if (written >= 0 && written < slots) {
                lastWrite[written] = i
            }
            i++
        }
        if (!progress) {
            break
        }
        ilApplySlotMerge(il, *drop, *replace)
        changed = true
    }
    return changed
}
