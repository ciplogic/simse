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
//     non-zero (and not -1, the `Int` minimum's trap): the rule for the day a body op is a
//     candidate, where the preheader would run it above a guard that never holds - a header's
//     own op runs on every entry either way, the zero-trip one included;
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
// What moves is the header block's own, and the header runs on every entry, the zero-trip
// one too: the preheader evaluates what the condition evaluated, once, and nothing more. A
// body op is never a candidate, so nothing is computed on a path the original skipped (a
// cold arm's string, a `continue`-guarded update). Taking one would want a guard analysis,
// or a peeled first trip to compute it in - `ilLicmStraightEnd` names the body ops that run
// on every trip, the ones a peel could take, and the trace reads it.
//
// Where the pass stands in `emitUnit` (`src/codegen/IlMachine.kt`): after the span binding
// and before the for-walk, reading the body the optimizer left - the loops the program
// wrote, before a walk makes a counter of one. Checked like the passes around it: what it
// adds is its own against the extraction's, under `--verify-il`.
//
// `--diagnostics licm` says why: one line per instruction of a candidate kind inside a loop -
// where it stands, and the reason it does not move, or that it does. Three places: the
// header block (a candidate, read every round; the last round's lines are the settled
// reasons), the body's straight run (`straight`: every trip, never a candidate today, a
// `GetIndex` included - what a peeled first trip could take; first round alone), and the
// rest of the body (`body`, first round alone). The reasons are the `Why` functions', the
// predicates the hoist reads: "" is a proof that holds. The reading a new rule is ranked
// by, as `il`'s `not folded` lines are the typed fold's.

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

// The slot each address names, over the whole body (`ilFactsOf`'s roots - `Addr`, a field or
// element address, a `Deref`/`Box` view of one): the address of a local is taken before the
// loop as often as in it, and a call in the loop writes through it - `readLineInto(&buffer)`
// fills `buffer`, which no call operand names. Read of the body alone: once a round.
fun ilLicmRoots(il: *IlBody): List<Int> {
    val slots: Int = il.vars.size()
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
    return roots
}

// The slots a loop writes, by any op inside it, and the calls that may write through an
// argument. A candidate that reads its own destination is refused: the write changes the
// value the next iteration reads, so the instruction is loop-carried, not invariant.
// `roots` and `jumpers` are the body's (`ilLicmRoots`, `ilForJumpers`), read of the loop's
// own ops here.
fun ilLicmFrozenOf(
    il: *IlBody, loop: *IlSpanLoop, roots: *List<Int>, jumpers: *List<List<Int>>
): IlLicmFrozen {
    val slots: Int = il.vars.size()
    var frozen: List<Bool> = List<Bool>(slots, false)
    var writes: List<Int> = List<Int>(slots, 0)
    var callFrozen: List<Bool> = List<Bool>(slots, false)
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
    if (header >= 0 && header < jumpers.size()) {
        for (j in jumpers[header]) {
            if (j < loop.headAt) {
                joinsHeader = true
            }
        }
    }
    return IlLicmFrozen(frozen, joinsHeader, writes, callFrozen)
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

// Whether the loop writes a slot - by an instruction, or through a call's argument. Split
// by the writer, for the trace's reason.
fun ilLicmFrozenWhy(frozen: *IlLicmFrozen, slot: Int): Str {
    if (slot < 0 || slot >= frozen.frozen.size()) {
        return ""
    }
    if (!frozen.frozen[slot]) {
        return ""
    }
    if (slot < frozen.callFrozen.size() && frozen.callFrozen[slot]) {
        return "an operand a call writes"
    }
    return "an operand the loop writes"
}

// The destination's proof: the loop writes the candidate's slot nowhere else - no second
// instruction, and no call through an argument. The candidate's own write is the one the
// count allows; a second one means the value a read sees is the loop's, not the invariant's.
// "" when it stands, else the reason.
fun ilLicmDstWhy(op: *IlOp, frozen: *IlLicmFrozen): Str {
    if (!ilWritesDestination(op.kind) || ilOperandKind(*op, 0) != IlOperandKind.Var) {
        return ""
    }
    val dst: Int = ilOperandAt(op.operands, 0)
    if (dst < 0 || dst >= frozen.writes.size()) {
        return ""
    }
    if (frozen.writes[dst] > 1) {
        return "a destination the loop writes again"
    }
    if (frozen.callFrozen[dst]) {
        return "a destination a call writes"
    }
    return ""
}

// The trap proof for a stage-2 read: a built-in division is the one read here that can
// trap on its operands (`x / 0`, and `Int` minimum / -1). Hoisting it into the preheader
// would run it above a guard inside the loop that never holds, where the loop's own copy
// never ran at all - a header's own op runs on every entry, the zero-trip one too, so for
// it the rule is caution and not need. Proved impossible only one way: the divisor is an
// integer literal neither 0 nor -1. A slot divisor the loop cannot change can still be
// zero, and a declared operator is a call on its own terms - neither is proved.
// "" when the read cannot trap, else the reason.
fun ilLicmTrapWhy(il: *IlBody, op: *IlOp): Str {
    if (op.kind != IlOpKind.BinaryOp || op.operands.size() < 4) {
        return ""
    }
    val at: Int = op.operands[1]
    if (at < 0 || at >= il.pool.size()) {
        return ""
    }
    val symbol: Str = il.pool[at]
    if (symbol != "/" && symbol != "%") {
        return ""
    }
    if (op.operands.size() > 4 && op.operands[4] >= 0) {
        return "a division by a declared operator"
    }
    val text: Str = ilLiteralText(il, op.operands[3])
    if (ilLiteralKindOfText(text) != IlLiteralKind.Int) {
        return "a division whose divisor is not an integer literal"
    }
    val value: Opt<Int> = ilLiteralInt(text)
    if (!value.hasValue()) {
        return "a division whose divisor is not an integer literal"
    }
    if (value.value() == 0 || value.value() == -1) {
        return "a division by 0 or -1"
    }
    return ""
}

// Stage 1: a call the purity table proves, whose arguments are literals or slots the loop
// cannot change. "" when it stands, else the reason.
fun ilLicmCallWhy(il: *IlBody, pure: *Dictionary<Str, Bool>, op: *IlOp, frozen: *IlLicmFrozen): Str {
    val dstWhy: Str = ilLicmDstWhy(*op, *frozen)
    if (dstWhy != "") {
        return dstWhy
    }
    if (!ilReusePureCall(il, *pure, *op)) {
        return "a call the purity table does not prove"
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
            if (slot >= slots) {
                return "an argument no slot names"
            }
            val frozenWhy: Str = ilLicmFrozenWhy(*frozen, slot)
            if (frozenWhy != "") {
                return frozenWhy
            }
            if (ilLicmIsByRef(il, slot)) {
                return "an argument held by reference"
            }
        }
        if (slot >= 0 && kind == IlOperandKind.Out) {
            return "an argument the callee writes"
        }
        j++
    }
    return ""
}

// Stage 2: a read whose every slot operand is invariant and never handed out, and whose
// base - the first `Var` operand - is a value type, so the read reaches storage the loop's
// own writes name. "" when it stands, else the reason. `allowTrap` skips the trap proof: the
// trace asks what a hoist would take if the read ran where the original ran it (a peeled
// first trip); the hoist itself never does.
fun ilLicmReadWhy(
    il: *IlBody, facts: *IlFacts, op: *IlOp, frozen: *IlLicmFrozen, allowTrap: Bool
): Str {
    val dstWhy: Str = ilLicmDstWhy(*op, *frozen)
    if (dstWhy != "") {
        return dstWhy
    }
    if (!allowTrap) {
        val trapWhy: Str = ilLicmTrapWhy(il, *op)
        if (trapWhy != "") {
            return trapWhy
        }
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
                val frozenWhy: Str = ilLicmFrozenWhy(*frozen, slot)
                if (frozenWhy != "") {
                    return frozenWhy
                }
                if (facts.escapes[slot]) {
                    return "an operand handed out"
                }
                if ((op.kind == IlOpKind.GetField || op.kind == IlOpKind.GetIndex)
                    && bases.size() == 0 && ilOperandKind(*op, j) == IlOperandKind.Var
                ) {
                    bases.append(slot)
                }
            }
        }
        j++
    }
    if (bases.size() > 0 && ilLicmIsByRef(il, bases[0])) {
        return "a base held by reference"
    }
    if (!seenSlot) {
        // A read of literals only (`_sm_expr9 = -1`): the emitter folds it where it stands
        // and reads the slot in place - hoisting only materialises a named slot instead.
        return "a read of literals only"
    }
    return ""
}

// The candidate's proof by its stage: "" when it stands, else the reason. A loop that
// writes a static refuses stage 1 whole - its callee may read one. An opcode that is no
// candidate's never stands.
fun ilLicmWhy(il: *IlBody, facts: *IlFacts, pure: *Dictionary<Str, Bool>, op: *IlOp, loop: *IlSpanLoop,
    frozen: *IlLicmFrozen
): Str {
    if (ilLicmCallKind(op.kind)) {
        if (!ilLicmCallsFlag) {
            return "the call stage is off"
        }
        if (ilLicmHasStaticWrite(il, *loop)) {
            return "a loop that writes a static"
        }
        return ilLicmCallWhy(il, *pure, *op, *frozen)
    }
    if (ilLicmReadKind(op.kind)) {
        if (!ilLicmReadsFlag) {
            return "the read stage is off"
        }
        return ilLicmReadWhy(il, *facts, *op, *frozen, false)
    }
    return "an opcode that is no candidate"
}

// Where the body's straight run ends, for the trace (`--diagnostics licm`): the last op
// before the back jump when nothing between the header's jump and that jump is a label or a
// jump - a body with no `continue`, no inner guard, one trip one pass. An op in that run
// runs on every trip that has a next one, which is what a hoist into a peeled first trip
// would need of it; -1 when the body is not that shape.
fun ilLicmStraightEnd(il: *IlBody, loop: *IlSpanLoop, headerEnd: Int): Int {
    if (headerEnd >= loop.backAt || headerEnd < loop.headAt) {
        return -1
    }
    var at: Int = headerEnd + 1
    while (at < loop.backAt && at < il.ops.size()) {
        val kind: IlOpKind = (*il.ops[at]).kind
        if (kind == IlOpKind.Label || kind == IlOpKind.Goto || kind == IlOpKind.IfTrue
            || kind == IlOpKind.IfFalse || kind == IlOpKind.Return || kind == IlOpKind.ReturnVoid
        ) {
            return -1
        }
        at++
    }
    // The back jump must be the loop's last op: past it, the shape is not a plain body.
    if (loop.backAt + 1 < loop.endAt && loop.backAt + 1 < il.ops.size()
        && loop.inside[loop.backAt + 1]
    ) {
        return -1
    }
    return loop.backAt - 1
}

// `--diagnostics licm`: one line for an instruction of a candidate kind inside a loop -
// where it stands (`place`: the header block, a candidate; the body, never one) and why
// it does not move, or that it does.
fun ilLicmTrace(il: *IlBody, op: *IlOp, at: Int, place: Str, round: Int, why: Str): Unit {
    val fileDiag: Str = il.file
    var lineDiag: Str = "0"
    if (at >= 0 && at < il.lines.size()) {
        lineDiag = il.lines[at].toString()
    }
    val kind: Str = ilOpKindText(op.kind)
    val sym: Str = il.symbol
    var callee: Str = ""
    if (op.kind == IlOpKind.Call || op.kind == IlOpKind.CallVoid) {
        val method: *IlMethod = ilMethodOf(il, *op)
        if (method != null) {
            callee = method.name
        }
    }
    var decision: Str = "hoisted"
    if (why != "") {
        decision = "refused: " + why
    }
    val roundText: Str = round.toString()
    diagTrace("licm", `licm file=@fileDiag line=@lineDiag round=@roundText @place @kind @callee @decision in @sym`)
}

// Where the header block ends: the last op that runs on every trip to the loop's header -
// the straight run from the label to its first jump, the jump included (the back jump is
// one, so the run never passes it). The pass hoists into the preheader, which is not on
// every path a candidate stands on: a `throw`'s string, an error path's message, a
// `continue`-guarded update - each is built or run only when the loop takes the path that
// reaches it, and hoisting such a candidate moves work above a guard that decided it. A
// candidate is proved safe only in that run, and refused everywhere else.
fun ilLicmHeaderEnd(il: *IlBody, loop: *IlSpanLoop): Int {
    var at: Int = loop.headAt + 1
    while (at < loop.endAt && at < il.ops.size() && at <= loop.backAt) {
        val kind: IlOpKind = (*il.ops[at]).kind
        // A jump ends the straight line: whatever follows is reached only by that jump.
        if (kind == IlOpKind.Goto || kind == IlOpKind.IfTrue || kind == IlOpKind.IfFalse
            || kind == IlOpKind.Return || kind == IlOpKind.ReturnVoid
        ) {
            return at
        }
        at++
    }
    return at - 1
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
    // `--diagnostics licm`: the body's instructions of a candidate kind, read as the pass
    // reads them - the body's ops in the first round alone, since a rewrite moves them.
    val trace: Bool = diagOn("licm")
    var changed: Bool = false
    var progress: Bool = true
    var round: Int = 0
    while (progress) {
        round++
        progress = false
        val loops: List<IlSpanLoop> = ilSpanLoops(il)
        if (loops.size() == 0) {
            break
        }
        // The facts and the body's tables read the body, not the loop or the candidate: once
        // a round, however many loops stand in it and however many candidates in a loop.
        val facts: IlFacts = ilFactsOf(il)
        val roots: List<Int> = ilLicmRoots(il)
        val jumpers: List<List<Int>> = ilForJumpers(il)
        var i: Int = 0
        while (i < loops.size() && !progress) {
            val loop: IlSpanLoop = loops[i]
            if (loop.headAt > 0 && loop.endAt > loop.headAt) {
                val frozen: IlLicmFrozen = ilLicmFrozenOf(il, *loop, *roots, *jumpers)
                val headerEnd: Int = ilLicmHeaderEnd(il, *loop)
                // The trace alone reads the body's straight run, and the first round alone.
                var straightEnd: Int = -1
                if (trace && round == 1) {
                    straightEnd = ilLicmStraightEnd(il, *loop, headerEnd)
                }
                var hoisted: List<Int> = List<Int>()
                var at: Int = loop.headAt + 1
                while (at < loop.endAt && at < il.ops.size()) {
                    if (loop.inside[at]) {
                        val op: *IlOp = *il.ops[at]
                        val headerRun: Bool = at <= headerEnd
                        val candidate: Bool = ilLicmCallKind(op.kind) || ilLicmReadKind(op.kind)
                        val straightRun: Bool = trace && round == 1 && !headerRun && straightEnd >= 0
                            && at <= straightEnd
                        val traced: Bool = trace && round == 1 && candidate
                        if (headerRun || traced || (straightRun && op.kind == IlOpKind.GetIndex)) {
                            var why: Str = ""
                            var place: Str = "body"
                            if (frozen.joinsHeader) {
                                // The preheader is not on every path in: nothing moves.
                                why = "a header jumped into from before it"
                                if (headerRun) {
                                    place = "header"
                                } else if (straightRun) {
                                    place = "straight"
                                }
                            } else {
                                if (op.kind == IlOpKind.GetIndex) {
                                    // Not a candidate: it traps where the loop never runs. The
                                    // trace asks what a peeled first trip would take.
                                    why = ilLicmReadWhy(il, *facts, *op, *frozen, true)
                                    if (why == "") {
                                        val trapWhy: Str = ilLicmTrapWhy(il, *op)
                                        why = "stands where it runs: it traps (" + trapWhy + ")"
                                    }
                                    place = "straight"
                                } else {
                                    why = ilLicmWhy(il, *facts, *pure, *op, *loop, *frozen)
                                    if (headerRun) {
                                        place = "header"
                                    } else if (straightRun) {
                                        // A trapping read is a refusal for the hoist; where the
                                        // peeled trip ran it, the trap is the original's own.
                                        if (why != "" && ilLicmReadKind(op.kind)
                                            && ilLicmReadWhy(il, *facts, *op, *frozen, true) == ""
                                        ) {
                                            why = "stands where it runs: it traps (" + ilLicmTrapWhy(il, *op) + ")"
                                        }
                                        place = "straight"
                                    }
                                }
                            }
                            if (headerRun) {
                                if (why == "") {
                                    hoisted.append(at)
                                }
                                if (trace) {
                                    ilLicmTrace(il, *op, at, place, round, why)
                                }
                            } else {
                                ilLicmTrace(il, *op, at, place, round, why)
                            }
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