// VerifyIl.kt
//
// The IL's verifier (impl_specs/typed-il.md, step 1; impl_specs/linear-form-plan.md,
// step 4). Two layers.
//
// **The structural checks, always on** (`ilVerifyStructure`, at emission): every op's
// operands agree with its signature row - the count, and each operand inside the table it
// indexes - a call's argument count agrees with its method record, and every jump lands on
// a label the body defines. A finding is a compiler bug, and fails as `internal:`.
//
// **The pass checks, under `--verify-il`**: after every op-level pass the body is walked
// again, and a must-defined analysis over the control flow (`ilVerifyFindings`) reports a
// read that no write reaches on every path. The analysis is the *greatest* fixed point:
// every block starts holding every slot and the joins only shrink. An intersection
// iterated the other way - upward from nothing - cannot justify a slot that is defined
// before a loop and read inside it: the loop's equations admit both answers, and the
// least one is wrong (11,006 false findings on the compiler's own tree, before this was
// understood).
//
// What defines a slot: the frame's arguments at entry, the destination of a writing op,
// an argument at an `Out` position (the callee fills it). A `Declare` is storage. The
// language default-constructs a declared slot, so an unwritten read is a value - the
// program's own, read on a path that never assigned - and is not an error in itself. What
// is never right is a *pass* creating one. So the findings are taken on the form as
// extracted and again after each pass, and a finding a pass added names the pass: that is
// what makes a rewrite that breaks a body say which rewrite did it.

package linear
import compiler

import common

var ilVerifyFlag: Bool = false

fun ilVerify(): Bool {
    return ilVerifyFlag
}

fun ilSetVerify(value: Bool): Unit {
    ilVerifyFlag = value
}

// How many findings the pass checks reported over the whole program, and the cap on the
// ones printed: the first names the pass, and the rest would only repeat it. A finding is
// counted and printed once - at the pass that first had it - so `first after` is true:
// the stages run in order, and a later stage would see the same finding again.
var ilVerifyReports: Int = 0
var ilVerifySeen: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

fun ilVerifySeenFirst(key: Str): Bool {
    if (ilVerifySeen.has(key)) {
        return false
    }
    ilVerifySeen.insert(key, true)
    return true
}

fun ilVerifyReported(): Bool {
    return ilVerifyReports > 0
}

// The structural checks: "" when the body verifies, else the first finding, with the
// source line named.
fun ilVerifyStructure(il: *IlBody): Str {
    var labels: List<Bool> = List<Bool>(il.labels.size(), false)
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Label) {
            val label: Int = ilOperandAt(op.operands, 0)
            if (label < 0 || label >= il.labels.size()) {
                val at: Str = ilLineOf(il, i)
                return `a label with no name - line @at`
            }
            labels[label] = true
        }
        i++
    }
    i = 0
    while (i < il.ops.size()) {
        // The op is read through its pointer, and nothing is spelled until there is a
        // finding: the check runs on every body, and a copied `IlOp` with a formatted line
        // and opcode per instruction was most of what it cost.
        val op: *IlOp = *il.ops[i]
        val tokens: *List<Str> = ilOpcodeTokens(op.kind)
        if (tokens == null) {
            val lineText: Str = ilLineOf(il, i)
            return `an op with no signature - line @lineText`
        }
        var repeats: Bool = false
        if (tokens.size() > 0) {
            repeats = ilTokenRepeats(tokens[tokens.size() - 1])
        }
        var least: Int = tokens.size()
        if (repeats) {
            least = tokens.size() - 1
        }
        var problem: Str = ""
        if (op.operands.size() < least) {
            val kindText: Str = ilOpKindText(op.kind)
            problem = `an '@kindText' with too few operands`
        } else if (!repeats && op.operands.size() > tokens.size()) {
            val kindText: Str = ilOpKindText(op.kind)
            problem = `an '@kindText' with too many operands`
        }
        var j: Int = 0
        while (problem == "" && j < op.operands.size()) {
            val kind: IlOperandKind = ilOperandKindAt(tokens, j)
            val value: Int = op.operands[j]
            if (kind == IlOperandKind.Var) {
                if (value < 0 || value >= il.vars.size()) {
                    problem = "a slot operand out of the frame"
                }
            } else if (kind == IlOperandKind.Value) {
                // A slot, or a literal: a negative operand names `pool[-1 - value]`.
                if (value >= il.vars.size() || value < -il.pool.size()) {
                    problem = "a value operand neither in the frame nor in the pool"
                }
            } else if (kind == IlOperandKind.Text) {
                if (value < 0 || value >= il.pool.size()) {
                    problem = "a text operand out of the pool"
                }
            } else if (kind == IlOperandKind.Type) {
                if (value < 0 || value >= il.types.size()) {
                    problem = "a type operand out of the table"
                }
            } else if (kind == IlOperandKind.Method) {
                if (value < 0 || value >= il.methods.size()) {
                    problem = "a method operand out of the table"
                }
            } else if (kind == IlOperandKind.Label) {
                if (value < 0 || value >= il.labels.size()) {
                    problem = "a label operand out of the table"
                }
            } else if (kind == IlOperandKind.Operator) {
                // -1 is the built-in spelling; anything else names a record.
                if (value < -1 || value >= il.methods.size()) {
                    problem = "an operator operand out of the table"
                }
            }
            if (problem == "" && kind == IlOperandKind.Label
                && op.kind != IlOpKind.Label && !labels[value]
            ) {
                val target: Str = il.labels[value]
                problem = `a jump to '@target', which the body never defines`
            }
            j++
        }
        // A call's argument count against its method record: the record counts the
        // receiver as its first argument, and the op carries it first among its slots.
        if (problem == "" && (ilCallLike(op.kind) || op.kind == IlOpKind.CallVoid)) {
            var methodAt: Int = 0
            var first: Int = 1
            if (ilCallLike(op.kind)) {
                methodAt = 1
                first = 2
            }
            val at: Int = ilOperandAt(op.operands, methodAt)
            if (at >= 0 && at < il.methods.size()) {
                val method: *IlMethod = *il.methods[at]
                val given: Int = op.operands.size() - first
                if (given != method.argCount) {
                    val name: Str = method.name
                    val wantText: Str = method.argCount.toString()
                    val givenText: Str = given.toString()
                    problem = `a call of '@name' with @givenText argument(s) where its record says @wantText`
                }
            }
        }
        // A span conversion is what its opcode says: one argument, the address of what the
        // span borrows; a destination that is a span.
        if (problem == "" && op.kind == IlOpKind.SpanOf) {
            if (op.operands.size() != 3) {
                problem = "a span conversion with other than one argument"
            } else {
                // The argument is a literal where the source is (`spanOfStr("a")`), and
                // then it is no slot to read a type off.
                val argSlot: Int = op.operands[2]
                val dstType: AstXmlNode = ilVarType(il, op.operands[0])
                if (argSlot >= 0) {
                    val argType: AstXmlNode = ilVarType(il, argSlot)
                    if (!xmlIsEmpty(argType) && xmlKind(argType) != AstNodeCategory.TypePointer) {
                        problem = "a span conversion whose argument is not an address"
                    }
                }
                if (!xmlIsEmpty(dstType) && !ilIsSpanType(*dstType)) {
                    problem = "a span conversion whose destination is not a span"
                }
            }
        }
        if (problem != "") {
            val lineText: Str = ilLineOf(il, i)
            return `@problem - line @lineText`
        }
        i++
    }
    return ""
}

// One op's reads: the slot operands that are neither the destination nor an `Out`
// position - what the body itself reads. Negative operands are literals, not slots.
fun ilVerifyReads(il: *IlBody, op: *IlOp, reads: *List<Int>): Unit {
    if (op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit) {
        return
    }
    val writes: Bool = ilWritesDestination(op.kind)
    var j: Int = 0
    while (j < op.operands.size()) {
        val kind: IlOperandKind = ilOperandKind(op, j)
        if (kind == IlOperandKind.Var || kind == IlOperandKind.Value) {
            val value: Int = op.operands[j]
            var isDst: Bool = j == 0 && writes
            if (value >= 0 && value < il.vars.size() && !isDst && !ilOperandIsOut(il, op, j)) {
                reads.append(value)
            }
        }
        j++
    }
}

// One op's definitions: the destination of a writing op, and an `Out` argument's slot.
// A `Declare` defines nothing here - it is storage (the file's header says why).
fun ilVerifyDefs(il: *IlBody, op: *IlOp, defs: *List<Int>): Unit {
    if (ilWritesDestination(op.kind)) {
        val d: Int = ilOperandAt(op.operands, 0)
        if (d >= 0 && d < il.vars.size()) {
            defs.append(d)
        }
    }
    if (!ilCallLike(op.kind) && op.kind != IlOpKind.CallVoid) {
        return
    }
    var j: Int = ilReuseArgBase(op.kind)
    while (j < op.operands.size()) {
        if (ilOperandIsOut(il, op, j)) {
            val value: Int = op.operands[j]
            if (value >= 0 && value < il.vars.size()) {
                defs.append(value)
            }
        }
        j++
    }
}

// Whether control leaves an op otherwise than by falling into the next: the three jumps and
// the two returns. A conditional jump also falls through - what follows it is the run after.
fun ilVerifyLeaves(kind: IlOpKind): Bool {
    return kind == IlOpKind.Goto || kind == IlOpKind.IfTrue || kind == IlOpKind.IfFalse
        || kind == IlOpKind.Return || kind == IlOpKind.ReturnVoid
}

// The reads no write reaches on every path, as keys (`<slot>:<line>`), in op order.
//
// The blocks are the runs with one way in: they start at a label, and where an op is one
// control leaves by - a jump carries the state where *it* stands to its target, and what the
// run defined after it is not on that path. A block that ran on to the next label gave the
// jump the state at the label instead, with it everything defined after the jump: a
// flattened body's entry dispatch jumps from the top of its first run to each resume label,
// and the slots its preheader writes below it then read as written on the resume path,
// where nothing wrote them.
//
// The sets are flat - block `b`'s slots live at `b * slots` - and every block but the entry
// starts holding every slot: the analysis intersects, so it must start from the top and
// shrink. A block nothing reaches is skipped, so its emptiness neither poisons a join nor
// reports.
fun ilVerifyFindings(il: *IlBody, found: *List<Str>): Unit {
    val slots: Int = il.vars.size()
    val ops: Int = il.ops.size()
    if (slots == 0 || ops == 0) {
        return
    }
    // Where each label stands, as an op index, and where each block starts.
    var labelPos: List<Int> = List<Int>(il.labels.size(), -1)
    var blockOf: List<Int> = List<Int>(ops, 0)
    var starts: List<Int> = List<Int>()
    starts.append(0)
    var blockId: Int = 0
    var i: Int = 0
    while (i < ops) {
        val op: IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Label) {
            val label: Int = ilOperandAt(op.operands, 0)
            if (label >= 0 && label < labelPos.size()) {
                labelPos[label] = i
            }
            if (i > 0) {
                blockId++
                starts.append(i)
            }
        }
        blockOf[i] = blockId
        if (ilVerifyLeaves(op.kind) && i + 1 < ops && il.ops[i + 1].kind != IlOpKind.Label) {
            blockId++
            starts.append(i + 1)
        }
        i++
    }
    val blocks: Int = blockId + 1

    // The control flow, op by op: where control falls through to, and where it jumps.
    var nextOf: List<Int> = List<Int>(ops, -1)
    var branchOf: List<Int> = List<Int>(ops, -1)
    i = 0
    while (i < ops) {
        val op: IlOp = *il.ops[i]
        var next: Int = i + 1
        if (op.kind == IlOpKind.Goto || op.kind == IlOpKind.Return
            || op.kind == IlOpKind.ReturnVoid
        ) {
            next = -1
        }
        if (op.kind == IlOpKind.Goto || op.kind == IlOpKind.IfTrue
            || op.kind == IlOpKind.IfFalse
        ) {
            var labelAt: Int = 1
            if (op.kind == IlOpKind.Goto) {
                labelAt = 0
            }
            val label: Int = ilOperandAt(op.operands, labelAt)
            if (label >= 0 && label < labelPos.size()) {
                branchOf[i] = labelPos[label]
            }
        }
        if (next < ops) {
            nextOf[i] = next
        }
        i++
    }

    // What runs: from the first op, along both successors. The block edges are recorded
    // only from the ops that run, so a dead block is no one's predecessor.
    var reachOp: List<Bool> = List<Bool>(ops, false)
    var work: List<Int> = List<Int>()
    reachOp[0] = true
    work.append(0)
    while (work.size() > 0) {
        val at: Int = work[work.size() - 1]
        work.removeAt(work.size() - 1)
        if (nextOf[at] >= 0 && !reachOp[nextOf[at]]) {
            reachOp[nextOf[at]] = true
            work.append(nextOf[at])
        }
        if (branchOf[at] >= 0 && !reachOp[branchOf[at]]) {
            reachOp[branchOf[at]] = true
            work.append(branchOf[at])
        }
    }
    var reachBlock: List<Bool> = List<Bool>(blocks, false)
    // Each block's predecessors, as they are recorded from the ops that run: a join reads
    // its own, and not every edge of the body.
    var preds: List<List<Int>> = List<List<Int>>(blocks, List<Int>())
    var b: Int = 0
    while (b < blocks) {
        reachBlock[b] = reachOp[starts[b]]
        b++
    }
    i = 0
    while (i < ops) {
        if (reachOp[i]) {
            if (nextOf[i] >= 0 && blockOf[nextOf[i]] != blockOf[i]) {
                preds[blockOf[nextOf[i]]].append(blockOf[i])
            }
            if (branchOf[i] >= 0 && blockOf[branchOf[i]] != blockOf[i]) {
                preds[blockOf[branchOf[i]]].append(blockOf[i])
            }
        }
        i++
    }

    var isArg: List<Bool> = List<Bool>(slots, false)
    var inSet: List<Bool> = List<Bool>(blocks * slots, true)
    var outSet: List<Bool> = List<Bool>(blocks * slots, true)
    var k: Int = 0
    while (k < slots) {
        if (il.vars[k].kind == IlVarKind.Argument) {
            isArg[k] = true
        }
        if (!isArg[k]) {
            inSet[k] = false
        }
        k++
    }
    var meet: List<Bool> = List<Bool>(slots, true)
    var state: List<Bool> = List<Bool>(slots, false)
    var changed: Bool = true
    var rounds: Int = 0
    while (changed && rounds < blocks + 8) {
        changed = false
        rounds++
        b = 0
        while (b < blocks) {
            if (reachBlock[b]) {
                // The entry holds the arguments - and, where a jump returns to it, only
                // what every way back still holds.
                k = 0
                while (k < slots) {
                    if (b == 0) {
                        meet[k] = isArg[k]
                    } else {
                        meet[k] = true
                    }
                    k++
                }
                var p: Int = 0
                while (p < preds[b].size()) {
                    val from: Int = preds[b][p] * slots
                    k = 0
                    while (k < slots) {
                        if (meet[k] && !outSet[from + k]) {
                            meet[k] = false
                        }
                        k++
                    }
                    p++
                }
                // Through the block: what it defines adds to what reaches it.
                k = 0
                while (k < slots) {
                    state[k] = meet[k]
                    k++
                }
                var end: Int = ops
                if (b + 1 < blocks) {
                    end = starts[b + 1]
                }
                i = starts[b]
                while (i < end) {
                    var defs: List<Int> = List<Int>()
                    ilVerifyDefs(il, *il.ops[i], *defs)
                    for (d in defs) {
                        state[d] = true
                    }
                    i++
                }
                val base: Int = b * slots
                k = 0
                while (k < slots) {
                    if (inSet[base + k] != meet[k]) {
                        inSet[base + k] = meet[k]
                        changed = true
                    }
                    if (outSet[base + k] != state[k]) {
                        outSet[base + k] = state[k]
                        changed = true
                    }
                    k++
                }
            }
            b++
        }
    }
    if (changed) {
        // Past the bound the sets are not the fixpoint. Said, not guessed from: a slot
        // name cannot start with `!`, so this key is its own.
        found.append("!the walk did not settle:0")
        return
    }

    // The reads, each against the state its op sees.
    b = 0
    while (b < blocks) {
        if (reachBlock[b]) {
            val base: Int = b * slots
            k = 0
            while (k < slots) {
                state[k] = inSet[base + k]
                k++
            }
            var end: Int = ops
            if (b + 1 < blocks) {
                end = starts[b + 1]
            }
            i = starts[b]
            while (i < end) {
                var reads: List<Int> = List<Int>()
                ilVerifyReads(il, *il.ops[i], *reads)
                for (r in reads) {
                    if (!state[r]) {
                        var line: Int = 0
                        if (i < il.lines.size()) {
                            line = il.lines[i]
                        }
                        val name: Str = il.vars[r].name
                        val lineText: Str = line.toString()
                        found.append(`@name:@lineText`)
                    }
                }
                var defs: List<Int> = List<Int>()
                ilVerifyDefs(il, *il.ops[i], *defs)
                for (d in defs) {
                    state[d] = true
                }
                i++
            }
        }
        b++
    }
}

// The findings of a unit as extracted - the body's, then each lambda's - which is what
// every later stage is measured against.
fun ilVerifyBaseline(unit: *IlUnit): List<List<Str>> {
    var baseline: List<List<Str>> = List<List<Str>>()
    var found: List<Str> = List<Str>()
    ilVerifyFindings(*unit.body, *found)
    baseline.append(found)
    if (diagOn("il") && found.size() > 0) {
        // The form's own unwritten reads, each named: what a later finding is compared
        // against, and what a reader of the form wants to see once.
        val symbol: Str = unit.body.symbol
        val countText: Str = found.size().toString()
        diagTrace("il", `verify-il: '@symbol' carries @countText unwritten read(s) of its own`)
        for (key in found) {
            diagTrace("il", `verify-il:   '@key'`)
        }
    }
    for (*lambda in unit.lambdas) {
        var lambdaFound: List<Str> = List<Str>()
        ilVerifyFindings(lambda, *lambdaFound)
        baseline.append(lambdaFound)
    }
    return baseline
}

fun ilStrListHas(list: *List<Str>, wanted: Str): Bool {
    for (item in list) {
        if (item == wanted) {
            return true
        }
    }
    return false
}

// One body after one stage: its findings against the form's own. A finding the stage
// added is the stage's, and is reported with the stage's name.
fun ilVerifyCompare(il: *IlBody, baseline: *List<Str>, stage: Str): Unit {
    val symbol: Str = il.symbol
    val structural: Str = ilVerifyStructure(il)
    if (structural != "" && ilVerifySeenFirst(`@symbol|@structural|@stage`)) {
        ilVerifyReports++
        if (ilVerifyReports <= 40) {
            eprintln(`verify-il: '@symbol': @structural - after @stage`)
        }
    }
    var found: List<Str> = List<Str>()
    ilVerifyFindings(il, *found)
    for (key in found) {
        if (!ilStrListHas(baseline, key) && ilVerifySeenFirst(`@symbol|@key`)) {
            ilVerifyReports++
            if (ilVerifyReports <= 40) {
                val colon: Int = key.indexOf(":")
                val name: Str = key.substr(0, colon)
                val lineText: Str = key.substr(colon + 1, key.size() - colon - 1)
                eprintln(
                    `verify-il: '@symbol' line @lineText: '@name' is read where no write reaches it on every path - first after @stage`
                )
            }
        }
    }
}

// A unit after one stage: the body and every lambda it constructs.
fun ilVerifyStage(unit: *IlUnit, baseline: *List<List<Str>>, stage: Str): Unit {
    var own: List<Str> = baseline[0]
    ilVerifyCompare(*unit.body, *own, stage)
    var i: Int = 0
    while (i < unit.lambdas.size()) {
        var lambdaOwn: List<Str> = baseline[i + 1]
        ilVerifyCompare(*unit.lambdas[i], *lambdaOwn, stage)
        i++
    }
}
