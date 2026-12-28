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
//
// **The fields of a state object** (`IlVerifyFields`). A body the flattening made
// (impl_specs/yield.md, async.md) keeps every named local in a field of its state object,
// and a yield - a suspension - is a `return`: the next call enters at the dispatcher, a
// chain of tests of one field against literals, each jumping to the label that value
// resumes at. A slot is gone after the return; a field is not, and what the path to the
// yield wrote is what the resumption starts from. So for a field the dispatcher's own edges
// are left out - taken, they would say nothing was written - and each return hands its state
// to the label of its own literal (`ilVerifyResumes`). The finding is the slots': a field
// read where no write reaches it on every path, the form's own passed over and one a pass
// added reported - by the field and its line; and for a field the body never writes (a
// task's parameter, which its factory fills) by the field alone, such a one being read
// unwritten wherever it is read (`ilVerifyNeverWritten`). It is what a loop variable's field
// is when a rewrite writes it after the body's first read of it - on the resumption's path as
// on the first entry - and the slots' finding cannot see that (impl_specs/for-walk.md, "The
// index nothing reads").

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

// What the last body's analysis read of a dispatch (`ilVerifyFindings`): how many fields of
// the state object it keeps, how many tests the dispatcher makes, and of its returns how
// many resume and how many end the path. Read by `ilVerifyBaseline`'s trace.
var ilVerifyLastFields: Int = 0
var ilVerifyLastTests: Int = 0
var ilVerifyLastResumes: Int = 0
var ilVerifyLastEnds: Int = 0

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

// The dispatch of a body the flattening made, read off its first ops (`ilVerifyDispatch`):
// the state object's slot, and each test's literal - a pool entry - beside the op of its
// jump.
data class IlVerifyDispatch(
    var stateSlot: Int,
    var literals: List<Int>,
    var jumps: List<Int>
)

// The state object's fields as storages: the slot the object is, where the first field
// stands after the slots, each one's pool entry, and for each slot the field it stands for.
// A slot stands for a field when one op alone makes it, and makes it from the field: an
// untyped slot a `GetField` filled - it cannot hold a copy, and the emitter spells the
// field's own place where the slot is used - or the address a `FieldAddr` took (`address`
// says which of the two).
data class IlVerifyFields(
    var stateSlot: Int,
    var first: Int,
    var pool: List<Int>,
    var alias: List<Int>,
    var address: List<Bool>
)

// The dispatcher: after the hoisted storage - `Declare` ops, which a jump may not cross - a
// chain of tests of one field of one slot, `GetField b, O, F`, `BinaryOp e, "==", b,
// <literal>`, `IfTrue e, L`, two at least: the end's and the first resumption's. A plain
// body's `if (o.f == 1)` stands alone - its label follows its jump, or its branch's ops do -
// so a second test's read cannot follow it; a task with nothing to suspend has one test,
// and nothing resumes in it. The jumps are named by their ops; where each lands is
// `ilVerifyFindings`'s own reading of the body.
fun ilVerifyDispatch(il: *IlBody): IlVerifyDispatch {
    var none: IlVerifyDispatch = IlVerifyDispatch(-1, List<Int>(), List<Int>())
    val ops: Int = il.ops.size()
    var i: Int = 0
    while (i < ops) {
        val kind: IlOpKind = il.ops[i].kind
        if (kind != IlOpKind.Declare && kind != IlOpKind.DeclareInit) {
            break
        }
        i++
    }
    if (i + 2 >= ops || il.ops[i].kind != IlOpKind.GetField || il.ops[i].operands.size() != 3) {
        return none
    }
    val stateSlot: Int = il.ops[i].operands[1]
    val field: Int = il.ops[i].operands[2]
    var literals: List<Int> = List<Int>()
    var jumps: List<Int> = List<Int>()
    while (i + 2 < ops) {
        val read: *IlOp = *il.ops[i]
        val test: *IlOp = *il.ops[i + 1]
        val jump: *IlOp = *il.ops[i + 2]
        if (
            read.kind != IlOpKind.GetField || read.operands.size() != 3
            || read.operands[1] != stateSlot || read.operands[2] != field
            || test.kind != IlOpKind.BinaryOp || test.operands.size() < 4
            || !ilForPoolIs(il, test.operands[1], "==")
            || test.operands[2] != read.operands[0] || test.operands[3] >= 0
            || jump.kind != IlOpKind.IfTrue || jump.operands.size() != 2
            || jump.operands[0] != test.operands[0]
        ) {
            break
        }
        literals.append(-1 - test.operands[3])
        jumps.append(i + 2)
        i += 3
    }
    if (literals.size() < 2) {
        return none
    }
    return IlVerifyDispatch(stateSlot, literals, jumps)
}

// Whether op `at` is the one op that makes `slot` - the one whose destination it is. A
// callee filling the slot, or a store through it, writes *the field* and leaves the slot
// what it was: the field's place, still.
fun ilVerifySoleMake(il: *IlBody, slot: Int, at: Int): Bool {
    var i: Int = 0
    while (i < il.ops.size()) {
        if (i != at && il.ops[i].operands.size() > 0 && il.ops[i].operands[0] == slot
            && ilWritesDestination(il.ops[i].kind)
        ) {
            return false
        }
        i++
    }
    return true
}

// The storage of the field whose pool entry is `poolAt`, among the state object's; -1 when
// the body does not name it.
fun ilVerifyFieldOf(fields: *IlVerifyFields, poolAt: Int): Int {
    var i: Int = 0
    while (i < fields.pool.size()) {
        if (fields.pool[i] == poolAt) {
            return fields.first + i
        }
        i++
    }
    return -1
}

// The state object's fields the body names, each a storage from `slots` on, in the order
// met; and for each slot the field it stands for (`IlVerifyFields`), which is asked of the
// one op that made the slot: a slot made twice stands for neither.
fun ilVerifyFieldsOf(il: *IlBody, dispatch: *IlVerifyDispatch, slots: Int): IlVerifyFields {
    var fields: IlVerifyFields = IlVerifyFields(
        dispatch.stateSlot, slots, List<Int>(), List<Int>(slots, -1), List<Bool>(slots, false)
    )
    if (dispatch.stateSlot < 0) {
        return fields
    }
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.operands.size() >= 3 && op.operands[1] == dispatch.stateSlot
            && (op.kind == IlOpKind.GetField || op.kind == IlOpKind.FieldAddr)
        ) {
            if (ilVerifyFieldOf(*fields, op.operands[2]) < 0) {
                fields.pool.append(op.operands[2])
            }
            val field: Int = ilVerifyFieldOf(*fields, op.operands[2])
            val slot: Int = op.operands[0]
            if (slot >= 0 && slot < slots && ilVerifySoleMake(il, slot, i)) {
                if (op.kind == IlOpKind.FieldAddr) {
                    fields.alias[slot] = field
                    fields.address[slot] = true
                } else {
                    if (xmlIsEmpty(ilVarType(il, slot))) {
                        fields.alias[slot] = field
                    }
                }
            }
        }
        i++
    }
    return fields
}

// The state object's fields one op reads and defines, as storages. A `SetField` defines; a
// `GetField` reads, unless its slot stands for the field - then the read is where that slot
// is read, and the write where a callee fills the slot or a store goes through its address,
// which is where the emitter spells the field's own place. A `FieldAddr` reads nothing.
fun ilVerifyFieldUses(
    il: *IlBody, op: *IlOp, fields: *IlVerifyFields, reads: *List<Int>, defs: *List<Int>
): Unit {
    if (op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit) {
        return
    }
    if (op.kind == IlOpKind.SetField && op.operands.size() >= 2 && op.operands[0] == fields.stateSlot) {
        val written: Int = ilVerifyFieldOf(fields, op.operands[1])
        if (written >= 0) {
            defs.append(written)
        }
        return
    }
    if (op.operands.size() >= 3 && op.operands[1] == fields.stateSlot
        && (op.kind == IlOpKind.GetField || op.kind == IlOpKind.FieldAddr)
    ) {
        val slot: Int = op.operands[0]
        val stands: Bool = slot >= 0 && slot < fields.alias.size() && fields.alias[slot] >= 0
        if (op.kind == IlOpKind.GetField && !stands) {
            val read: Int = ilVerifyFieldOf(fields, op.operands[2])
            if (read >= 0) {
                reads.append(read)
            }
        }
        return
    }
    val writes: Bool = ilWritesDestination(op.kind)
    val call: Bool = ilCallLike(op.kind) || op.kind == IlOpKind.CallVoid
    var j: Int = 0
    while (j < op.operands.size()) {
        val kind: IlOperandKind = ilOperandKind(op, j)
        if (kind == IlOperandKind.Var || kind == IlOperandKind.Value) {
            val slot: Int = op.operands[j]
            if (slot >= 0 && slot < fields.alias.size() && !(j == 0 && writes)) {
                val field: Int = fields.alias[slot]
                if (field >= 0) {
                    if (call && ilOperandIsOut(il, op, j)) {
                        defs.append(field)
                    } else {
                        if (op.kind == IlOpKind.Store && j == 0 && fields.address[slot]) {
                            defs.append(field)
                        } else {
                            if (!fields.address[slot] || (op.kind == IlOpKind.Deref && j == 1)) {
                                reads.append(field)
                            }
                        }
                    }
                }
            }
        }
        j++
    }
}

// For each op, the block a `Return` there hands its state to - the label its resumption
// enters, where the dispatcher's jump for its literal lands - and -1 for every other op. The
// literal is the one the op before the return ends with: the branch a yield stores
// (`LinearFormMachine.kt`), the number a suspension passes the runtime (`LinearFormTask.kt`).
// A return that ends
// with nothing the dispatcher tests - a task's completion - resumes nowhere: its path ends,
// as a slot's does.
fun ilVerifyResumes(
    il: *IlBody, dispatch: *IlVerifyDispatch, branchOf: *List<Int>, blockOf: *List<Int>
): List<Int> {
    var resumes: List<Int> = List<Int>(il.ops.size(), -1)
    var i: Int = 1
    while (i < il.ops.size()) {
        val op: IlOp = il.ops[i]
        if (op.kind == IlOpKind.Return || op.kind == IlOpKind.ReturnVoid) {
            val before: *IlOp = *il.ops[i - 1]
            val last: Int = before.operands.size() - 1
            if (last >= 0 && before.operands[last] < 0
                && ilOperandKind(before, last) == IlOperandKind.Value
            ) {
                val literal: Int = -1 - before.operands[last]
                var t: Int = 0
                while (t < dispatch.literals.size()) {
                    if (dispatch.literals[t] == literal) {
                        val lands: Int = branchOf[dispatch.jumps[t]]
                        if (lands >= 0) {
                            resumes[i] = blockOf[lands]
                        }
                    }
                    t++
                }
            }
        }
        i++
    }
    return resumes
}

// One op's reads: the slot operands that are neither the destination nor an `Out`
// position - what the body itself reads. Negative operands are literals, not slots. A call
// through a slot of callable type reads the slot by name (`ilNamedCallee`), and that read
// counts here too: a pass that dropped the slot's store would be reported by it.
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
    val named: Int = ilNamedCallee(il, op, *ilSlotsByName(il))
    if (named >= 0) {
        reads.append(named)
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

// The reads no write reaches on every path, as keys (`<slot>:<line>`, a field's
// `<object>.<field>:<line>`), in op order.
//
// The blocks are the runs with one way in: they start at a label, and where an op is one
// control leaves by - a jump carries the state where *it* stands to its target, and what the
// run defined after it is not on that path. A block that ran on to the next label gave the
// jump the state at the label instead, with it everything defined after the jump: a
// flattened body's entry dispatch jumps from the top of its first run to each resume label,
// and the slots its preheader writes below it then read as written on the resume path,
// where nothing wrote them.
//
// The sets are flat - block `b`'s storages live at `b * stores` - and every block but the
// entry starts holding every storage: the analysis intersects, so it must start from the top
// and shrink. A block nothing reaches is skipped, so its emptiness neither poisons a join nor
// reports.
//
// The storages are the slots, then the state object's fields (`IlVerifyFields`), and the two
// read different edges at a join. A slot's are every edge's. A field's leave the
// dispatcher's jumps out - taken, the fields are as the resumption left them, not as the
// entry's path has them - and take each return's edge to the label its literal resumes at
// (`ilVerifyResumes`).
fun ilVerifyFindings(il: *IlBody, found: *List<Str>): Unit {
    val slots: Int = il.vars.size()
    val ops: Int = il.ops.size()
    if (slots == 0 || ops == 0) {
        return
    }
    // A body the flattening made keeps its named locals in the state object's fields; a
    // plain one has no dispatch, and its storages are its slots alone.
    val dispatch: IlVerifyDispatch = ilVerifyDispatch(il)
    val fields: IlVerifyFields = ilVerifyFieldsOf(il, *dispatch, slots)
    val fieldCount: Int = fields.pool.size()
    val stores: Int = slots + fieldCount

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
    // its own, and not every edge of the body. A field's are a slot's without the
    // dispatcher's jumps, and with each return's edge to the label its literal resumes at.
    var preds: List<List<Int>> = List<List<Int>>(blocks, List<Int>())
    var fieldPreds: List<List<Int>> = List<List<Int>>(blocks, List<Int>())
    var dispatchJump: List<Bool> = List<Bool>(ops, false)
    var resumes: List<Int> = List<Int>(ops, -1)
    if (fieldCount > 0) {
        var t: Int = 0
        while (t < dispatch.jumps.size()) {
            dispatchJump[dispatch.jumps[t]] = true
            t++
        }
        resumes = ilVerifyResumes(il, *dispatch, *branchOf, *blockOf)
    }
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
                fieldPreds[blockOf[nextOf[i]]].append(blockOf[i])
            }
            if (branchOf[i] >= 0 && blockOf[branchOf[i]] != blockOf[i]) {
                preds[blockOf[branchOf[i]]].append(blockOf[i])
                if (!dispatchJump[i]) {
                    fieldPreds[blockOf[branchOf[i]]].append(blockOf[i])
                }
            }
            if (resumes[i] >= 0) {
                fieldPreds[resumes[i]].append(blockOf[i])
            }
        }
        i++
    }
    ilVerifyLastFields = fieldCount
    ilVerifyLastTests = dispatch.literals.size()
    ilVerifyLastResumes = 0
    ilVerifyLastEnds = 0
    i = 0
    while (i < ops) {
        if (resumes[i] >= 0) {
            ilVerifyLastResumes++
        } else {
            if (il.ops[i].kind == IlOpKind.Return || il.ops[i].kind == IlOpKind.ReturnVoid) {
                ilVerifyLastEnds++
            }
        }
        i++
    }

    var isArg: List<Bool> = List<Bool>(slots, false)
    var inSet: List<Bool> = List<Bool>(blocks * stores, true)
    var outSet: List<Bool> = List<Bool>(blocks * stores, true)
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
    while (k < stores) {
        // The frame writes no field at entry.
        inSet[k] = false
        k++
    }
    var meet: List<Bool> = List<Bool>(stores, true)
    var state: List<Bool> = List<Bool>(stores, false)
    var changed: Bool = true
    var rounds: Int = 0
    while (changed && rounds < blocks + 8) {
        changed = false
        rounds++
        b = 0
        while (b < blocks) {
            if (reachBlock[b]) {
                // The entry holds the arguments and no field - and, where a jump returns
                // to it, only what every way back still holds.
                k = 0
                while (k < stores) {
                    if (b == 0 && k < slots) {
                        meet[k] = isArg[k]
                    } else {
                        if (b == 0) {
                            meet[k] = false
                        } else {
                            meet[k] = true
                        }
                    }
                    k++
                }
                var p: Int = 0
                while (p < preds[b].size()) {
                    val from: Int = preds[b][p] * stores
                    k = 0
                    while (k < slots) {
                        if (meet[k] && !outSet[from + k]) {
                            meet[k] = false
                        }
                        k++
                    }
                    p++
                }
                p = 0
                while (p < fieldPreds[b].size()) {
                    val from: Int = fieldPreds[b][p] * stores
                    k = slots
                    while (k < stores) {
                        if (meet[k] && !outSet[from + k]) {
                            meet[k] = false
                        }
                        k++
                    }
                    p++
                }
                // Through the block: what it defines adds to what reaches it.
                k = 0
                while (k < stores) {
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
                    if (fieldCount > 0) {
                        var fieldReads: List<Int> = List<Int>()
                        ilVerifyFieldUses(il, *il.ops[i], *fields, *fieldReads, *defs)
                    }
                    for (d in defs) {
                        state[d] = true
                    }
                    i++
                }
                val base: Int = b * stores
                k = 0
                while (k < stores) {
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
            val base: Int = b * stores
            k = 0
            while (k < stores) {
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
                if (fieldCount > 0) {
                    var fieldDefs: List<Int> = List<Int>()
                    ilVerifyFieldUses(il, *il.ops[i], *fields, *reads, *fieldDefs)
                }
                for (r in reads) {
                    if (!state[r]) {
                        var line: Int = 0
                        if (i < il.lines.size()) {
                            line = il.lines[i]
                        }
                        var name: Str = ""
                        if (r < slots) {
                            name = il.vars[r].name
                        } else {
                            val fieldText: Str = ilPoolText(il, fields.pool[r - slots])
                            name = il.vars[fields.stateSlot].name + "." + fieldText
                        }
                        val lineText: Str = line.toString()
                        found.append(`@name:@lineText`)
                    }
                }
                var defs: List<Int> = List<Int>()
                ilVerifyDefs(il, *il.ops[i], *defs)
                if (fieldCount > 0) {
                    var fieldReads: List<Int> = List<Int>()
                    ilVerifyFieldUses(il, *il.ops[i], *fields, *fieldReads, *defs)
                }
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
    for (star in ilVerifyNeverWritten(*unit.body, *found)) {
        found.append(star)
    }
    baseline.append(found)
    if (diagOn("il")) {
        ilVerifyTraceDispatch(*unit.body)
    }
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
        for (star in ilVerifyNeverWritten(lambda, *lambdaFound)) {
            lambdaFound.append(star)
        }
        baseline.append(lambdaFound)
    }
    return baseline
}

// A machine's step as the field pass left it (`MachineIl.kt`): a lowering slot the step reads
// after a resume, before any write of that step, stayed a local of the step - and is empty
// when the step is entered again. The analysis finds it as a read no write reaches on every
// path (a resuming `return` is no slot's edge), but in the body as extracted that finding is
// the form's own: every later stage is measured against it, and none reports it. So it is
// asked here, once, of the baseline. A body with a dispatcher is a machine's; a key with no
// dot names a slot; a parameter is the caller's. The fields are not asked - the factory fills
// them (`ilVerifyNeverWritten`).
fun ilVerifyMachineStep(unit: *IlUnit, baseline: *List<List<Str>>): Unit {
    val il: *IlBody = *unit.body
    val dispatch: IlVerifyDispatch = ilVerifyDispatch(il)
    if (dispatch.stateSlot < 0) {
        return
    }
    val symbol: Str = il.symbol
    var own: List<Str> = baseline[0]
    for (key in own) {
        val colon: Int = key.indexOf(":")
        if (colon < 0) {
            continue
        }
        val name: Str = key.substr(0, colon)
        val lineText: Str = key.substr(colon + 1, key.size() - colon - 1)
        if (name.indexOf(".") >= 0 || lineText == "*") {
            continue
        }
        var slot: Int = -1
        var s: Int = 0
        while (s < il.vars.size() && slot < 0) {
            if (il.vars[s].name == name) {
                slot = s
            }
            s++
        }
        if (slot < 0) {
            continue
        }
        val kind: IlVarKind = il.vars[slot].kind
        if (kind == IlVarKind.Argument) {
            continue
        }
        if (ilVerifySeenFirst(`@symbol|@key|the machine's step`)) {
            ilVerifyReports++
            if (ilVerifyReports <= 40) {
                eprintln(
                    `verify-il: '@symbol' line @lineText: '@name' is read after a resume before any write in that step - the machine's step`
                )
            }
        }
    }
}

// A finding's key with any line at all: `<name>:*`.
fun ilVerifyAnyLine(key: Str): Str {
    val colon: Int = key.indexOf(":")
    if (colon < 0) {
        return key
    }
    return key.substr(0, colon) + ":*"
}

// For each field of the state object the form reads unwritten and never writes - a task's
// parameter, which its factory fills before the first entry - one more key of the baseline,
// its line a star. Such a field is read unwritten wherever it is read, and the form reads it
// so itself: a pass that reads it where the form did not (the span binding's conversion of
// a second root, before the loop: `self.b` at the loop's line, where the form first read it
// in the body) has made no unwritten read. A field the form writes somewhere keeps its
// findings by line: there a line is a path, and a path can be new.
fun ilVerifyNeverWritten(il: *IlBody, found: *List<Str>): List<Str> {
    var out: List<Str> = List<Str>()
    val slots: Int = il.vars.size()
    if (slots == 0 || il.ops.size() == 0) {
        return out
    }
    val dispatch: IlVerifyDispatch = ilVerifyDispatch(il)
    val fields: IlVerifyFields = ilVerifyFieldsOf(il, *dispatch, slots)
    val fieldCount: Int = fields.pool.size()
    if (fieldCount == 0) {
        return out
    }
    var written: List<Bool> = List<Bool>(fieldCount, false)
    var i: Int = 0
    while (i < il.ops.size()) {
        var reads: List<Int> = List<Int>()
        var defs: List<Int> = List<Int>()
        ilVerifyFieldUses(il, *il.ops[i], *fields, *reads, *defs)
        for (d in defs) {
            if (d >= slots && d - slots < fieldCount) {
                written[d - slots] = true
            }
        }
        i++
    }
    for (key in found) {
        val colon: Int = key.indexOf(":")
        if (colon < 0) {
            continue
        }
        val name: Str = key.substr(0, colon)
        // A field's key is `<object>.<field>`; a slot's name has no dot.
        val dot: Int = name.indexOf(".")
        if (dot < 0) {
            continue
        }
        val fieldText: Str = name.substr(dot + 1, name.size() - dot - 1)
        var f: Int = 0
        while (f < fieldCount) {
            if (!written[f] && ilPoolText(il, fields.pool[f]) == fieldText) {
                out.append(name + ":*")
            }
            f++
        }
    }
    return out
}

fun ilStrListHas(list: *List<Str>, wanted: Str): Bool {
    for (item in list) {
        if (item == wanted) {
            return true
        }
    }
    return false
}

// `--diagnostics il`: the dispatch the analysis read in `il`, when it read one - the
// fields, the tests, and what the returns do.
fun ilVerifyTraceDispatch(il: *IlBody): Unit {
    if (ilVerifyLastFields == 0) {
        return
    }
    val symbol: Str = il.symbol
    val fieldsText: Str = ilVerifyLastFields.toString()
    val testsText: Str = ilVerifyLastTests.toString()
    val resumesText: Str = ilVerifyLastResumes.toString()
    val endsText: Str = ilVerifyLastEnds.toString()
    diagTrace(
        "il",
        `verify-il: '@symbol' keeps @fieldsText field(s) in its state object; @testsText test(s) dispatch, @resumesText return(s) resume, @endsText end the path`
    )
}

// One body after one stage: its findings against the form's own. A finding the stage
// added is the stage's, and is reported with the stage's name. The form's own is the key as
// it stands, or - for a field the body never writes - the key's name with any line
// (`ilVerifyNeverWritten`).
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
        val known: Bool = ilStrListHas(baseline, key) || ilStrListHas(baseline, ilVerifyAnyLine(key))
        if (!known && ilVerifySeenFirst(`@symbol|@key`)) {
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
