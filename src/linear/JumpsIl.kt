// JumpsIl.kt
//
// The jump cleanup on the form - the statement optimizer's `threadJumps` and `foldLabels`
// and the peephole's two passes (`Simplify.kt`), as one pass over the instruction list:
//
//   goto L8;  ...  L8:;  goto L1;   ->   goto L1;  ...
//   L14:;  L12:;  L9:;             ->   L14:;
//   goto L5;  L5:;                 ->   L5:;
//   return x;  y = 1;  L2:;        ->   return x;  L2:;
//   L3:;   (nothing jumps to L3)   ->   (gone)
//
// A jump lands on a label, and what follows it is either another label or an unconditional
// `goto`: landing there is landing wherever that goes. So the label a jump to `L` lands on
// (`ilJumpLands`) is the first label of the run `L` stands in - or, when a `goto T` follows
// the run, the same, asked of `T`. Every jump names that label and the labels it replaces
// go; then what no path reaches goes: a jump to the label right after it, and the
// instructions after a `goto` or a `return`, up to the next label. A round can expose the
// next (a conditional branch to its own label, dropped, leaves a label a `goto` now
// follows), so the pass runs to a fixed point, under a guard.
//
// Nothing is reordered and no instruction moves: a write keeps its place, so evaluation
// order and side effects stand. What goes is a label no jump names, a jump to the next
// instruction, and instructions no path reaches.

package linear

import common

// Whether an instruction ends every path that reaches it: nothing after it runs before the
// next label.
fun ilIsTerminator(kind: IlOpKind): Bool {
    return kind == IlOpKind.Goto || kind == IlOpKind.Return || kind == IlOpKind.ReturnVoid
}

// The label a jump names: the operand of a `Goto`, the second of a conditional one (-1 for
// any other instruction, or a malformed jump).
fun ilJumpTarget(op: *IlOp): Int {
    if (op.kind == IlOpKind.Goto && op.operands.size() > 0) {
        return op.operands[0]
    }
    if ((op.kind == IlOpKind.IfTrue || op.kind == IlOpKind.IfFalse) && op.operands.size() > 1) {
        return op.operands[1]
    }
    return -1
}

// Where each of the body's labels stands, or -1 where it has no `Label` instruction.
fun ilLabelPositions(il: *IlBody): List<Int> {
    var positions: List<Int> = List<Int>(il.labels.size(), -1)
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: IlOp = il.ops[i]
        if (op.kind == IlOpKind.Label && op.operands.size() > 0) {
            val label: Int = op.operands[0]
            if (label >= 0 && label < positions.size()) {
                positions[label] = i
            }
        }
        i++
    }
    return positions
}

// The label a jump to `label` lands on, by the rule above: the first label of its run, or
// where the `goto` after the run lands. A label of its own that jumps to itself (`L:; goto L;`)
// is a loop, and stays; so is a ring of labels only jumping, which the guard leaves at the
// label it reached - any of them is the same loop.
fun ilJumpLands(il: *IlBody, positions: *List<Int>, label: Int): Int {
    val count: Int = il.ops.size()
    var current: Int = label
    var hops: Int = 0
    while (hops <= il.labels.size()) {
        hops++
        val at: Int = positions[current]
        if (at < 0) {
            return current
        }
        // The run's first label, and the first instruction after the run.
        var first: Int = at
        while (first > 0 && il.ops[first - 1].kind == IlOpKind.Label) {
            first--
        }
        var after: Int = at + 1
        while (after < count && il.ops[after].kind == IlOpKind.Label) {
            after++
        }
        val landed: Int = il.ops[first].operands[0]
        if (after >= count || il.ops[after].kind != IlOpKind.Goto) {
            return landed
        }
        val target: Int = il.ops[after].operands[0]
        if (target == landed || target == current || target < 0 || target >= il.labels.size()) {
            return landed
        }
        current = target
    }
    return current
}

// One round: every jump names the label it lands on and the labels it replaces go; then a
// jump to the label right after it, the instructions after a `goto` or a `return` up to the
// next label, and a label no jump names. Answers whether any instruction moved.
fun ilCleanJumpsRound(il: *IlBody): Bool {
    val count: Int = il.ops.size()
    val labels: Int = il.labels.size()
    val positions: List<Int> = ilLabelPositions(il)
    // Where a jump to each label lands, asked once per label.
    var lands: List<Int> = List<Int>(labels, -1)
    var label: Int = 0
    while (label < labels) {
        lands[label] = ilJumpLands(il, *positions, label)
        label++
    }

    // The jumps retargeted, the labels they replace dropped.
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    var changed: Bool = false
    var i: Int = 0
    while (i < count) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Label && op.operands.size() > 0 && op.operands[0] >= 0
            && op.operands[0] < labels && lands[op.operands[0]] != op.operands[0]
        ) {
            changed = true
            i++
            continue
        }
        val target: Int = ilJumpTarget(op)
        if (target >= 0 && target < labels && lands[target] != target) {
            ops.append(IlOp(op.kind, ilRetarget(op, lands[target])))
            changed = true
        } else {
            ops.append(*op)
        }
        lines.append(il.lines[i])
        cols.append(il.cols[i])
        i++
    }

    // A jump to the label right after it; the instructions after a `goto` or a `return`.
    var kept: List<IlOp> = List<IlOp>()
    var keptLines: List<Int> = List<Int>()
    var keptCols: List<Int> = List<Int>()
    i = 0
    while (i < ops.size()) {
        val op: *IlOp = *ops[i]
        val target: Int = ilJumpTarget(op)
        if (target >= 0 && i + 1 < ops.size() && ops[i + 1].kind == IlOpKind.Label
            && ops[i + 1].operands.size() > 0 && ops[i + 1].operands[0] == target
        ) {
            changed = true
            i++
            continue
        }
        kept.append(*op)
        keptLines.append(lines[i])
        keptCols.append(cols[i])
        if (ilIsTerminator(op.kind)) {
            while (i + 1 < ops.size() && ops[i + 1].kind != IlOpKind.Label) {
                changed = true
                i++
            }
        }
        i++
    }

    // A label no jump names: a label's own operand is no jump.
    var named: List<Bool> = List<Bool>(labels, false)
    for (*op in kept) {
        if (op.kind == IlOpKind.Label) {
            continue
        }
        var j: Int = 0
        while (j < op.operands.size()) {
            val value: Int = op.operands[j]
            if (ilOperandKind(op, j) == IlOperandKind.Label && value >= 0 && value < labels) {
                named[value] = true
            }
            j++
        }
    }
    ops = List<IlOp>()
    lines = List<Int>()
    cols = List<Int>()
    i = 0
    while (i < kept.size()) {
        val op: IlOp = kept[i]
        if (op.kind == IlOpKind.Label && op.operands.size() > 0 && op.operands[0] >= 0
            && op.operands[0] < labels && !named[op.operands[0]]
        ) {
            changed = true
            i++
            continue
        }
        ops.append(op)
        lines.append(keptLines[i])
        cols.append(keptCols[i])
        i++
    }
    if (!changed) {
        return false
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
    return true
}

// The jump with one new target; its other operands are the same.
fun ilRetarget(op: *IlOp, target: Int): List<Int> {
    var operands: List<Int> = List<Int>()
    var j: Int = 0
    while (j < op.operands.size()) {
        if (ilOperandKind(op, j) == IlOperandKind.Label) {
            operands.append(target)
        } else {
            operands.append(op.operands[j])
        }
        j++
    }
    return operands
}

// The body with its jumps landing where they end, to a fixed point. Answers whether it changed.
fun ilCleanJumps(il: *IlBody): Bool {
    if (il.ops.size() == 0) {
        return false
    }
    var changed: Bool = false
    var again: Bool = true
    var round: Int = 0
    while (again && round < 16) {
        round++
        again = ilCleanJumpsRound(il)
        if (again) {
            changed = true
        }
    }
    return changed
}

// Every body of a unit - the function and the lambdas it constructs - since the labels of
// one are not the labels of another.
fun ilCleanJumpsUnit(unit: *IlUnit): Bool {
    var changed: Bool = ilCleanJumps(*unit.body)
    for (*lambda in unit.lambdas) {
        if (ilCleanJumps(lambda)) {
            changed = true
        }
    }
    return changed
}
