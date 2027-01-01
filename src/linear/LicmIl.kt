// LicmIl.kt
//
// The loop-invariant motion, made on the linear form: an instruction whose operands cannot
// change while the loop runs is computed once, in the preheader, and the loop reads the slot
// it wrote. Two stages, each on by default and each with its escape hatch - `--no-licm`
// turns the pass off, `--no-licm-calls` the first stage, `--no-licm-reads` the second:
//
//   stage 1 (`ilLicmCalls`): a call the purity table proves writes nothing (`pureCallees`,
//     the same trust `ReusePure.kt` rests on), whose every argument is a literal or a slot
//     unwritten by the loop and held by value.
//   stage 2 (`ilLicmReads`): a read that takes no address and cannot trap - `GetField`,
//     `BinaryOp`, `UnaryOp` - whose every slot operand is invariant and never handed out.
//     `GetIndex` is not one: indexing unchecked storage traps where the loop never runs.
//
// The loop is the span binding's own (`ilSpanLoops`): its header, its back edge, its ops
// (`inside`), read off the back jump. The motion is a refusal-first one, the form's own
// rule: a loop whose header is jumped into from before it is refused whole (a jump enters
// the header without passing the preheader, and the hoisted slot would stand unwritten
// there), and a candidate is refused by any of:
//
//   - an operand the loop writes - the value would change on the next iteration;
//   - an operand the loop's calls may write - a call's record says which positions it
//     writes, and a call the tables did not place (`IlMethod.unplaced`) writes what no
//     mask names, so its every argument is weighed as written;
//   - an operand whose storage is handed out (`IlFacts.escapes`) - a callee may keep what
//     it is given, and an address into it may be read through;
//   - the destination written again in the loop - the moved write is the loop's
//     re-initialisation of its slot, and taking it out leaves later iterations reading
//     whatever an earlier one left behind;
//   - a read that can trap - a built-in `/` or `%` whose divisor is not a literal proved
//     non-zero (and not -1, the `Int` minimum's trap): the preheader runs it even on a
//     zero-trip loop, or above a guard inside the loop that never holds;
//   - a read of literals only - the emitter folds it where it stands, and hoisting it
//     only materialises a slot the loop then reads;
//   - the base of a `GetField` being a pointer or a handle - a read through a
//     pointer reaches storage no slot's invariance names, so only a value-typed base is
//     proved;
//   - the loop writing a static (`SetStatic`) - stage 1's callee may read one.
//
// The destination is weighed as well: a candidate whose slot the loop writes again - by
// another instruction, or through a call's argument - is refused. The hoisted write would
// stand where the loop's own write stood on every iteration, and a read placed before the
// next write (the sentinel a loop-top reset guards, written below only on a search hit)
// would then see the previous iteration's value instead of the invariant one.
//
// A hoisted instruction also runs in the preheader on paths that skipped it - a zero-trip
// loop, a cold arm inside the loop. For a trapping read that is a refusal above; for the
// rest it is a once-per-entry cost taken deliberately (a fresh string built for an error
// arm is the known price - refusing it wants the guard analysis this pass does not do).
//
// Where the pass stands in `emitUnit` (`src/codegen/IlMachine.kt`): after the span binding
// and before the for-walk, reading the body the optimizer left - the loops the program
// wrote, before a walk makes a counter of one. Checked like the passes around it: what it
// adds is its own against the extraction's, under `--verify-il`.

package linear

import compiler

import common

// ---- the flags -----------------------------------------------------------------

var ilLicmFlag: Bool = true
var ilLicmCallsFlag: Bool = true
var ilLicmReadsFlag: Bool = true

// The loop-invariant motion, on by default; the three flags are its escape hatches.
fun ilLicm(): Bool {
    return ilLicmFlag
}

fun ilSetLicm(value: Bool): Unit {
    ilLicmFlag = value
}

fun ilSetLicmCalls(value: Bool): Unit {
    ilLicmCallsFlag = value
}

fun ilSetLicmReads(value: Bool): Unit {
    ilLicmReadsFlag = value
}

// ---- the candidates --------------------------------------------------------------

// Stage 2's opcodes: a read that answers a value and takes no address. An address
// (`FieldAddr`, `IndexAddr`) names storage, and a pointer or handle's storage is not what
// a slot's invariance proves. `GetIndex` is absent: indexing storage the loop can make
// empty traps, and the preheader would run it on a zero-trip loop.
fun ilLicmReadKind(kind: IlOpKind): Bool {
    when (kind) {
        IlOpKind.GetField, IlOpKind.BinaryOp, IlOpKind.UnaryOp -> {
            return true
        }
    }
    return false
}

// Stage 1's opcodes: a call. The purity table and the argument rule do the weighing.
fun ilLicmCallKind(kind: IlOpKind): Bool {
    when (kind) {
        IlOpKind.Call, IlOpKind.CallVoid -> {
            return true
        }
    }
    return false
}

// Whether a slot's frame type is a pointer or a handle - the storage a read goes through.
fun ilLicmIsByRef(il: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val text: Str = ilTypeName(il, il.vars[slot].typeIndex)
    return text.size() > 0 && (text[0] == '*' || text[0] == '&')
}

// Whether `op` writes a static - stage 1's callee may read one.
fun ilLicmWritesStatic(op: *IlOp): Bool {
    return op.kind == IlOpKind.SetStatic
}

// ---- the loop's facts --------------------------------------------------------------

// What the loop says about a slot: written by the loop itself, or written by a call it
// holds. A call whose record names the positions it writes freezes the slots at those
// positions (the receiver at 0); a call the tables did not place writes what no mask
// names, so every argument it takes is weighed as written. A write through an address -
// a call argument that is `&slot`, a store through a pointer - freezes the slot behind
// the address too. `writes` counts the loop's own writes per slot and `callFrozen` is
// the call half of `frozen` - split out so a candidate's destination can be weighed
// apart from its operands.
data class IlLicmFrozen(
    var frozen: List<Bool>,
    var joinsHeader: Bool,
    var writes: List<Int>,
    var callFrozen: List<Bool>
)

// The slots a loop writes, by any op inside it, and the calls that may write through an
// argument. A candidate that reads its own destination is refused: the write changes the
// value the next iteration reads, so the instruction is loop-carried, not invariant.
fun ilLicmFrozenOf(il: *IlBody, loop: *IlSpanLoop): IlLicmFrozen {
    val slots: Int = il.vars.size()
    var frozen: List<Bool> = List<Bool>(slots, false)
    var writes: List<Int> = List<Int>(slots, 0)
    var callFrozen: List<Bool> = List<Bool>(slots, false)
    // The slot each address names, over the whole body (`ilFactsOf`'s roots - `Addr`, a
    // field or element address, a `Deref`/`Box` view of one): the address of a local is
    // taken before the loop as often as in it, and a call in the loop writes through it -
    // `readLineInto(&buffer)` fills `buffer`, which no call operand names.
    var roots: List<Int> = List<Int>(slots, -1)
    var a: Int = 0
    while (a < il.ops.size()) {
        val aop: *IlOp = *il.ops[a]
        if (aop.kind == IlOpKind.Addr || aop.kind == IlOpKind.FieldAddr || aop.kind == IlOpKind.IndexAddr
            || aop.kind == IlOpKind.Deref || aop.kind == IlOpKind.Box
        ) {
            val temp: Int = ilOperandAt(aop.operands, 0)
            val base: Int = ilOperandAt(aop.operands, 1)
            if (temp >= 0 && temp < slots && base >= 0 && base < slots) {
                var root: Int = base
                if (roots[base] >= 0) {
                    root = roots[base]
                }
                roots[temp] = root
            }
        }
        a++
    }
    var i: Int = loop.headAt + 1
    while (i < loop.endAt && i < il.ops.size()) {
        if (loop.inside[i]) {
            val op: *IlOp = *il.ops[i]
            if (ilWritesDestination(op.kind) && ilOperandKind(*op, 0) == IlOperandKind.Var) {
                val dst: Int = ilOperandAt(op.operands, 0)
                if (dst >= 0 && dst < slots) {
                    frozen[dst] = true
                    writes[dst] = writes[dst] + 1
                }
            }
            if (op.kind == IlOpKind.SetField || op.kind == IlOpKind.SetIndex) {
                val base: Int = ilOperandAt(op.operands, 0)
                if (base >= 0 && base < slots) {
                    frozen[base] = true
                    val root: Int = roots[base]
                    if (root >= 0 && root < slots) {
                        frozen[root] = true
                    }
                }
            }
            if (op.kind == IlOpKind.Addr) {
                // An address of a slot taken in the loop: whatever is called through it
                // writes the slot behind the loop's own writes' backs.
                val base: Int = ilOperandAt(op.operands, 1)
                if (base >= 0 && base < slots) {
                    frozen[base] = true
                }
            }
            if (op.kind == IlOpKind.Store) {
                // A store through a pointer writes the storage the pointer names.
                val ptr: Int = ilOperandAt(op.operands, 0)
                if (ptr >= 0 && ptr < slots) {
                    frozen[ptr] = true
                    val root: Int = roots[ptr]
                    if (root >= 0 && root < slots) {
                        frozen[root] = true
                    }
                }
            }
            // The call's arguments, by the record's mask.
            var method: *IlMethod = ilMethodOf(il, *op)
            if (method != null && (op.kind == IlOpKind.Call || op.kind == IlOpKind.CallVoid)) {
                val base: Int = ilReuseArgBase(op.kind)
                var j: Int = base
                while (j < op.operands.size()) {
                    val slot: Int = ilOperandAt(op.operands, j)
                    val kind: IlOperandKind = ilOperandKind(*op, j)
                    if (slot >= 0 && slot < slots
                        && (kind == IlOperandKind.Var || kind == IlOperandKind.Value)
                    ) {
                        val position: Int = j - base
                        if (method.unplaced || ilWritesHas(method.writes, position)) {
                            frozen[slot] = true
                            callFrozen[slot] = true
                            val root: Int = roots[slot]
                            if (root >= 0 && root < slots) {
                                frozen[root] = true
                            }
                        }
                    }
                    j++
                }
            }
            if (op.kind == IlOpKind.CallIndirect || op.kind == IlOpKind.CallIndirectVoid) {
                // A call through a slot names no callee to trust: every argument it takes
                // is weighed as written, roots included.
                val base: Int = ilReuseArgBase(op.kind)
                var j: Int = base
                while (j < op.operands.size()) {
                    val slot: Int = ilOperandAt(op.operands, j)
                    val kind: IlOperandKind = ilOperandKind(*op, j)
                    if (slot >= 0 && slot < slots
                        && (kind == IlOperandKind.Var || kind == IlOperandKind.Value)
                    ) {
                        frozen[slot] = true
                        callFrozen[slot] = true
                        val root: Int = roots[slot]
                        if (root >= 0 && root < slots) {
                            frozen[root] = true
                        }
                    }
                    j++
                }
            }
        }
        i++
    }
    // A header jumped into from before it: the preheader is not on every path in.
    var joinsHeader: Bool = false
    val header: Int = ilOperandAt(il.ops[loop.headAt].operands, 0)
    val jumpers: List<List<Int>> = ilForJumpers(il)
    if (header >= 0 && header < jumpers.size()) {
        for (j in jumpers[header]) {
            if (j < loop.headAt) {
                joinsHeader = true
            }
        }
    }
    return IlLicmFrozen(frozen, joinsHeader, writes, callFrozen)
}

// Whether the loop holds a call whose mask says nothing about what it writes - the
// unplaced callee, whose every argument is frozen above.
fun ilLicmHasUnplacedCall(il: *IlBody, loop: *IlSpanLoop): Bool {
    var i: Int = loop.headAt + 1
    while (i < loop.endAt && i < il.ops.size()) {
        if (loop.inside[i]) {
            val op: *IlOp = *il.ops[i]
            if (op.kind == IlOpKind.Call || op.kind == IlOpKind.CallVoid) {
                val method: *IlMethod = ilMethodOf(il, *op)
                if (method != null && method.unplaced) {
                    return true
                }
            }
        }
        i++
    }
    return false
}

// Whether the loop writes a static.
fun ilLicmHasStaticWrite(il: *IlBody, loop: *IlSpanLoop): Bool {
    var i: Int = loop.headAt + 1
    while (i < loop.endAt && i < il.ops.size()) {
        if (loop.inside[i] && ilLicmWritesStatic(*il.ops[i])) {
            return true
        }
        i++
    }
    return false
}

// ---- the candidate's proof ------------------------------------------------------------

// The operand slots an instruction reads: the `Var`/`Value` positions that are neither the
// destination nor a call's method record.
fun ilLicmOperandSlots(il: *IlBody, op: *IlOp, slots: List<Int>): List<Int> {
    var out: List<Int> = List<Int>()
    var j: Int = 0
    while (j < op.operands.size()) {
        val kind: IlOperandKind = ilOperandKind(*op, j)
        if (kind == IlOperandKind.Var || kind == IlOperandKind.Value) {
            val slot: Int = op.operands[j]
            val isDst: Bool = j == 0 && ilWritesDestination(op.kind)
            val isRecord: Bool = (op.kind == IlOpKind.Call && j == 1)
                    || (op.kind == IlOpKind.CallVoid && j == 0)
            if (!isDst && !isRecord && slot >= 0 && slot < slots.size()) {
                out.append(slot)
            }
        }
        j++
    }
    return out
}

// The destination's proof: the loop writes the candidate's slot nowhere else - no second
// instruction, and no call through an argument. The candidate's own write is the one the
// count allows; a second one means the value a read sees is the loop's, not the invariant's.
fun ilLicmDstStands(op: *IlOp, frozen: *IlLicmFrozen): Bool {
    if (!ilWritesDestination(op.kind) || ilOperandKind(*op, 0) != IlOperandKind.Var) {
        return true
    }
    val dst: Int = ilOperandAt(op.operands, 0)
    if (dst < 0 || dst >= frozen.writes.size()) {
        return true
    }
    return frozen.writes[dst] <= 1 && !frozen.callFrozen[dst]
}

// The trap proof for a stage-2 read: a built-in division is the one read here that can
// trap on its operands (`x / 0`, and `Int` minimum / -1). Hoisting it into the preheader
// runs it on a zero-trip loop, or above a guard inside the loop that never holds, where
// the loop's own copy never ran at all. Proved impossible only one way: the divisor is an
// integer literal neither 0 nor -1. A slot divisor the loop cannot change can still be
// zero, and a declared operator is a call on its own terms - neither is proved.
fun ilLicmTrapStands(il: *IlBody, op: *IlOp): Bool {
    if (op.kind != IlOpKind.BinaryOp || op.operands.size() < 4) {
        return true
    }
    val at: Int = op.operands[1]
    if (at < 0 || at >= il.pool.size()) {
        return true
    }
    val symbol: Str = il.pool[at]
    if (symbol != "/" && symbol != "%") {
        return true
    }
    if (op.operands.size() > 4 && op.operands[4] >= 0) {
        return false
    }
    val text: Str = ilLiteralText(il, op.operands[3])
    if (ilLiteralKindOfText(text) != IlLiteralKind.Int) {
        return false
    }
    val value: Opt<Int> = ilLiteralInt(text)
    if (!value.hasValue()) {
        return false
    }
    return value.value() != 0 && value.value() != -1
}

// Stage 1: a call the purity table proves, whose arguments are literals or slots the loop
// cannot change.
fun ilLicmCallStands(il: *IlBody, pure: *Dictionary<Str, Bool>, op: *IlOp, frozen: *IlLicmFrozen): Bool {
    if (!ilLicmDstStands(*op, *frozen)) {
        return false
    }
    if (!ilReusePureCall(il, *pure, *op)) {
        return false
    }
    val slots: Int = il.vars.size()
    val base: Int = ilReuseArgBase(op.kind)
    var j: Int = base
    while (j < op.operands.size()) {
        val slot: Int = op.operands[j]
        val kind: IlOperandKind = ilOperandKind(*op, j)
        if (slot >= 0 && (kind == IlOperandKind.Var || kind == IlOperandKind.Value)) {
            // A slot argument: the callee reads what it holds, so the slot must stand as
            // stage 2's operands do - unwritten by the loop, by an instruction or through
            // a call (`frozen`), and held by value: a pointer's storage a call elsewhere
            // in the loop may rewrite through an alias no slot names. Not `escapes`: the
            // facts walk hands every argument to every call out, pure ones included, where
            // `ReusePure`'s rule is the precise one - a call that may write the position.
            if (slot >= slots || frozen.frozen[slot] || ilLicmIsByRef(il, slot)) {
                return false
            }
        }
        if (slot >= 0 && kind == IlOperandKind.Out) {
            return false
        }
        j++
    }
    return true
}

// Stage 2: a read whose every slot operand is invariant and never handed out, and whose
// base - the first `Var` operand - is a value type, so the read reaches storage the loop's
// own writes name.
fun ilLicmReadStands(il: *IlBody, facts: *IlFacts, op: *IlOp, frozen: *IlLicmFrozen): Bool {
    if (!ilLicmDstStands(*op, *frozen)) {
        return false
    }
    if (!ilLicmTrapStands(il, *op)) {
        return false
    }
    val slots: Int = il.vars.size()
    var seenSlot: Bool = false
    var bases: List<Int> = List<Int>()
    var j: Int = 0
    while (j < op.operands.size()) {
        val kind: IlOperandKind = ilOperandKind(*op, j)
        if (kind == IlOperandKind.Var || kind == IlOperandKind.Value) {
            val slot: Int = op.operands[j]
            val isDst: Bool = j == 0 && ilWritesDestination(op.kind)
            if (!isDst && slot >= 0 && slot < slots) {
                seenSlot = true
                if (facts.escapes[slot]) {
                    return false
                }
                if (frozen.frozen[slot]) {
                    return false
                }
                if (op.kind == IlOpKind.GetField
                    && bases.size() == 0 && ilOperandKind(*op, j) == IlOperandKind.Var
                ) {
                    bases.append(slot)
                }
            }
        }
        j++
    }
    if (bases.size() > 0 && ilLicmIsByRef(il, bases[0])) {
        return false
    }
    if (!seenSlot) {
        // A read of literals only (`_sm_expr9 = -1`): the emitter folds it where it stands
        // and reads the slot in place - hoisting only materialises a named slot instead.
        return false
    }
    return true
}

// Whether an op runs on every trip to the loop's header. The pass hoists into the preheader,
// which is not on every path a candidate stands on: a `throw`'s string, an error path's
// message, a `continue`-guarded update - each is built or run only when the loop takes the path
// that reaches it, and hoisting such a candidate moves work above a guard that decided it. A
// candidate is proved safe only where the walk from the header reaches it without crossing a
// jump - straight-line code, the body's own run - and refuses it everywhere else.
fun ilLicmRunsEveryTrip(il: *IlBody, loop: *IlSpanLoop, at: Int): Bool {
    var seen: List<Bool> = List<Bool>(il.ops.size(), false)
    var work: List<Int> = List<Int>()
    work.append(loop.headAt + 1)
    var w: Int = 0
    while (w < work.size()) {
        val here: Int = work[w]
        w++
        if (here <= loop.headAt || here >= il.ops.size() || seen[here]) {
            continue
        }
        seen[here] = true
        // The candidate itself is what the walk is for: reaching it answers the question, and
        // nothing past it is weighed - a jump into the candidate's own middle would make the
        // reach meaningless, and the loop's back edge is not on the path either.
        if (here == at) {
            return true
        }
        val op: *IlOp = *il.ops[here]
        // A jump ends the straight line: whatever follows is reached only by that jump.
        if (op.kind == IlOpKind.Goto || op.kind == IlOpKind.IfTrue || op.kind == IlOpKind.IfFalse
            || op.kind == IlOpKind.Return || op.kind == IlOpKind.ReturnVoid
        ) {
            continue
        }
        work.append(here + 1)
        if (here >= loop.backAt) {
            // Past the last op the loop's own run can reach on the way to the back jump.
            continue
        }
    }
    return false
}

// ---- the rewrite ---------------------------------------------------------------------

// One body: every loop's candidates hoisted into its preheader. Answers whether it changed.
fun ilLicmBody(il: *IlBody, pure: *Dictionary<Str, Bool>): Bool {
    if (!ilLicmFlag || il.ops.size() == 0 || il.vars.size() == 0) {
        return false
    }
    if (!ilLicmCallsFlag && !ilLicmReadsFlag) {
        return false
    }
    var changed: Bool = false
    var progress: Bool = true
    while (progress) {
        progress = false
        val loops: List<IlSpanLoop> = ilSpanLoops(il)
        var i: Int = 0
        while (i < loops.size() && !progress) {
            val loop: IlSpanLoop = loops[i]
            if (loop.headAt > 0 && loop.endAt > loop.headAt) {
                val facts: IlFacts = ilFactsOf(il)
                var hoisted: List<Int> = List<Int>()
                var at: Int = loop.headAt + 1
                while (at < loop.endAt && at < il.ops.size()) {
                    if (loop.inside[at] && ilLicmRunsEveryTrip(il, *loop, at)) {
                        val op: *IlOp = *il.ops[at]
                        val frozen: IlLicmFrozen = ilLicmFrozenOf(il, *loop)
                        if (frozen.joinsHeader) {
                            // The preheader is not on every path in: nothing moves.
                            break
                        }
                        if (ilLicmCallsFlag && ilLicmCallKind(op.kind)
                            && !ilLicmHasStaticWrite(il, *loop)
                            && ilLicmCallStands(il, *pure, *op, *frozen)
                        ) {
                            hoisted.append(at)
                        } else if (ilLicmReadsFlag && ilLicmReadKind(op.kind)
                            && ilLicmReadStands(il, *facts, *op, *frozen)
                        ) {
                            hoisted.append(at)
                        }
                    }
                    at++
                }
                if (hoisted.size() > 0) {
                    // The hoisted instructions go before the header label, in the order
                    // the loop ran them; the loop's own copies go.
                    var hoistedAt: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
                    for (h in hoisted) {
                        hoistedAt.insert(h, true)
                    }
                    var ops: List<IlOp> = List<IlOp>()
                    var lines: List<Int> = List<Int>()
                    var cols: List<Int> = List<Int>()
                    var h2: Int = 0
                    var k: Int = 0
                    while (k < il.ops.size()) {
                        if (k == loop.headAt) {
                            while (h2 < hoisted.size()) {
                                val src: Int = hoisted[h2]
                                ops.append(IlOp((*il.ops[src]).kind, (*il.ops[src]).operands))
                                lines.append(il.lines[src])
                                cols.append(il.cols[src])
                                h2++
                            }
                        }
                        if (!hoistedAt.has(k)) {
                            ops.append(IlOp((*il.ops[k]).kind, (*il.ops[k]).operands))
                            lines.append(il.lines[k])
                            cols.append(il.cols[k])
                        }
                        k++
                    }
                    // Replacing `il.ops` invalidates every loop in hand: their heads, back
                    // edges and inside masks address the body that was just rewritten, and a
                    // hoisted op read at a stale index can be hoisted again - a walk that
                    // never settles. So one loop's worth of hoists ends the pass: the loops
                    // in hand are dropped here, and the outer walk re-derives them from the
                    // new body with `ilSpanLoops` before it touches anything else.
                    il.ops = ops
                    il.lines = lines
                    il.cols = cols
                    progress = true
                    changed = true
                    if (diagOn("il")) {
                        val count: Int = hoisted.size()
                        val head: Int = loop.headAt
                        val sym: Str = il.symbol
                        diagTrace("il", `licm: '@count' hoisted before '@head' in '@sym'`)
                    }
                }
            }
            i++
        }
    }
    return changed
}

// Every body of a unit - the function and the lambdas it constructs.
fun ilLicmUnit(unit: *IlUnit, pure: *Dictionary<Str, Bool>): Bool {
    var changed: Bool = ilLicmBody(*unit.body, *pure)
    for (*lambda in unit.lambdas) {
        if (ilLicmBody(*lambda, *pure)) {
            changed = true
        }
    }
    return changed
}