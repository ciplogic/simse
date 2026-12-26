// ForWalkIl.kt
//
// The for-walk on the form (impl_specs/for-walk.md; impl_specs/linear-form-plan.md, step 9).
//
// A `for` over a span's own machine is the counter walk: the span bound once, a counter from
// 0, the element read through the span before the counter steps. The walk reads the template
// the extraction leaves - the machine built from what is iterated, the loop whose condition
// is the machine's step - by its ops, and proves each loop off its ops: the frame's types,
// each call's record, and which ops are the loop's. Nothing is read off a name, so a loop
// written to the template's shape is found too, and answered for by the same gates.
//
// Under `--diagnostics walk` it traces each decision, one line per loop; the rewrite of what
// it proved is `ForWalkRewrite.kt`.
//
// The template comes in two placements. In a plain body the machine, the counter and the loop
// variable are slots. A body the flattening made (impl_specs/yield.md, async.md) keeps every
// named local in a field of the state object: the machine is a field, read through its
// address each step; the counter is a field; the step fills the loop variable's field through
// a slot standing for it. A loop is found the same way in both, and its proof is run on
// storages - a slot, a field of one, an element of one - so that `total = ...` (a write of
// `self.total`) is not taken for a write of `self.xs`.

package linear

import compiler

import common

import parser

import sema

// One `for` as the extraction left it: the machine built from what is iterated, and the loop
// whose condition is the machine's step.
data class IlForLoop(
    // The op that builds the machine from what it iterates (`Call machine, wrap, source`),
    // -1 when the machine is a value the frame already holds.
    var buildAt: Int,

    // The slots: what is handed to the wrap (the span, the range), the slot the step is
    // called on (the machine, or the address of its field), the step's answer, and the slot
    // the step fills - the loop variable.
    var source: Int,
    var machine: Int,
    var ok: Int,
    var element: Int,

    // The loop: its header label (-1 when the body always leaves and the flattening dropped
    // it with its back edge), its step - the first op of the body, the condition - and the
    // first op of the group the step closes: what stands between the header and the step.
    var headAt: Int,
    var stepAt: Int,
    var groupAt: Int,

    // The indexed form (`for ((v, i) in xs)`): the counter, which op `counterInitAt` set to -1
    // before the header and the body's first ops bump. A slot (`counter`), or the field
    // `counterObject.counterField` of the state object in a flattened body. All -1 in the
    // value form.
    var counter: Int,
    var counterInitAt: Int,
    var counterObject: Int,
    var counterField: Int,

    // A flattened body keeps the machine in the field `machineObject.machineField` - op
    // `machineStoreAt` puts it there - and the step fills the field
    // `elementObject.elementField` through the slot standing for it. Each -1 where the loop's
    // own is a slot.
    var machineStoreAt: Int,
    var machineObject: Int,
    var machineField: Int,
    var elementObject: Int,
    var elementField: Int
)

// What a loop iterates.
enum class IlForSourceKind {
    // The frame names no type for it.
    Unknown,

    // A machine the walk does not inline: a generator's, a user type's own.
    Other,
    Range,
    Span
}

data class IlForSource(
    var kind: IlForSourceKind,

    // The storages the span borrows (`ilForStorages`), empty when none is named (a range's
    // bounds are copied values, so a range names none; a call's result names none either).
    var storages: List<Str>
)

// The indexed form: a counter was found, in a slot or in a field.
fun ilForIndexed(loop: *IlForLoop): Bool {
    return loop.counter >= 0 || loop.counterObject >= 0
}

// Whether op `at` is a machine's step: a method call of two arguments - the machine and the
// slot it fills - whose callee writes the second (`IlMethod.writes`, the receiver at 0).
fun ilForStep(il: *IlBody, at: Int): Bool {
    val op: *IlOp = *il.ops[at]
    if (op.kind != IlOpKind.Call || op.operands.size() != 4) {
        return false
    }
    val method: *IlMethod = ilMethodOf(il, op)
    if (method == null) {
        return false
    }
    return method.kind == IlMethodKind.Method && method.argCount == 2 && ilWritesHas(method.writes, 1)
}

// Whether `op` defines `slot`: its destination, or a call argument the callee writes. A
// declaration is storage, and defines nothing.
fun ilOpDefines(il: *IlBody, op: *IlOp, slot: Int): Bool {
    if (op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit) {
        return false
    }
    if (ilWritesDestination(op.kind) && ilOperandAt(op.operands, 0) == slot) {
        return true
    }
    if (!ilCallLike(op.kind) && op.kind != IlOpKind.CallVoid) {
        return false
    }
    var j: Int = ilReuseArgBase(op.kind)
    while (j < op.operands.size()) {
        if (op.operands[j] == slot && ilOperandIsOut(il, op, j)) {
            return true
        }
        j++
    }
    return false
}

// The last op before `before` that defines `slot`, -1 when none does.
fun ilForLastDef(il: *IlBody, slot: Int, before: Int): Int {
    var j: Int = before - 1
    while (j >= 0) {
        if (ilOpDefines(il, *il.ops[j], slot)) {
            return j
        }
        j--
    }
    return -1
}

// Whether a `Value` operand is the literal `text` (a negative operand names `pool[-1-n]`).
fun ilForLiteral(il: *IlBody, operand: Int, text: Str): Bool {
    return operand < 0 && ilPoolText(il, -1 - operand) == text
}

// Whether an operand is itself the pool entry holding `text` - an operator's text, a field's
// name - where the op reads the pool directly and not through a literal.
fun ilForPoolIs(il: *IlBody, operand: Int, text: Str): Bool {
    return operand >= 0 && operand < il.pool.size() && ilPoolText(il, operand) == text
}

// Every `for` in the body, in op order: a machine's step right before the jump on its
// answer. The shape is the parser's template (ParserStmt.parseFor) and any loop written to
// it.
fun ilForLoops(il: *IlBody): List<IlForLoop> {
    var found: List<IlForLoop> = List<IlForLoop>()
    var i: Int = 1
    while (i + 1 < il.ops.size()) {
        if (ilForStep(il, i)) {
            val after: *IlOp = *il.ops[i + 1]
            val step: *IlOp = *il.ops[i]
            if (after.kind == IlOpKind.IfFalse
                && ilOperandAt(after.operands, 0) == ilOperandAt(step.operands, 0)
            ) {
                found.append(ilForLoopAt(il, i))
            }
        }
        i++
    }
    return found
}

// The loop whose step is op `stepAt`. Back from the step lies its group - the out slot's
// declaration, and in a flattened body the address of the machine's field and the loop
// variable's field - closed by the header label. The header is there when the body can jump
// back: a body that always leaves (`break`, `return`) has none, the flattening having dropped
// it with its back edge. Then the machine and the counter are looked for before the group:
// `at` is the header's op, or the op that closes the group.
fun ilForLoopAt(il: *IlBody, stepAt: Int): IlForLoop {
    val step: IlOp = il.ops[stepAt]
    var loop: IlForLoop = IlForLoop(
        -1, step.operands[2], step.operands[2], step.operands[0], step.operands[3], -1, stepAt,
        stepAt, -1, -1, -1, -1, -1, -1, -1, -1, -1
    )
    var at: Int = stepAt - 1
    while (at >= 0) {
        val op: *IlOp = *il.ops[at]
        if (op.kind == IlOpKind.Declare) {
            at--
            continue
        }
        if (op.operands.size() >= 3 && ilOperandAt(op.operands, 0) == loop.machine
            && op.kind == IlOpKind.FieldAddr
        ) {
            loop.machineObject = op.operands[1]
            loop.machineField = op.operands[2]
            at--
            continue
        }
        if (op.operands.size() >= 3 && ilOperandAt(op.operands, 0) == loop.element
            && op.kind == IlOpKind.GetField
        ) {
            loop.elementObject = op.operands[1]
            loop.elementField = op.operands[2]
            at--
            continue
        }
        break
    }
    loop.groupAt = at + 1
    if (at >= 0 && il.ops[at].kind == IlOpKind.Label) {
        loop.headAt = at
    }
    ilForBuilt(il, *loop, at)
    if (loop.buildAt >= 0) {
        ilForCounter(il, *loop, at)
    }
    return loop
}

// The machine's construction: the last op before the loop (`preEnd` is the op before its
// header, or before its group) that defines the machine is a call of one argument - what it
// iterates. A flattened body defines its machine by the store into the machine's field; the
// value that op stores is asked the same way.
fun ilForBuilt(il: *IlBody, loop: *IlForLoop, preEnd: Int): Unit {
    var j: Int = preEnd
    while (j >= 0 && loop.buildAt < 0) {
        val op: *IlOp = *il.ops[j]
        var builtAt: Int = -1
        if (loop.machineObject >= 0) {
            if (op.kind == IlOpKind.SetField && op.operands.size() >= 3
                && op.operands[0] == loop.machineObject && op.operands[1] == loop.machineField
            ) {
                loop.machineStoreAt = j
                builtAt = ilForLastDef(il, op.operands[2], j)
            }
        } else {
            if (ilOpDefines(il, op, loop.machine)) {
                builtAt = j
                j = 0
            }
        }
        if (builtAt >= 0) {
            val call: *IlOp = *il.ops[builtAt]
            if (call.kind == IlOpKind.Call && call.operands.size() == 3) {
                val method: *IlMethod = ilMethodOf(il, call)
                if (method != null && method.argCount == 1) {
                    loop.buildAt = builtAt
                    loop.source = call.operands[2]
                }
            }
        }
        j--
    }
}

// The indexed form's counter. The body's first ops bump it - `c = c + 1`, then the index is
// bound from it; in a flattened body the field is read, bumped and written back - and the
// template set it to -1 between the machine's construction and the loop. Without both, the
// loop is the value form.
fun ilForCounter(il: *IlBody, loop: *IlForLoop, preEnd: Int): Unit {
    var at: Int = loop.stepAt + 2
    if (at >= il.ops.size()) {
        return
    }
    var bump: *IlOp = *il.ops[at]
    var readAt: Int = -1
    if (bump.kind == IlOpKind.GetField) {
        readAt = at
        at++
        if (at >= il.ops.size()) {
            return
        }
        bump = *il.ops[at]
    }
    if (bump.kind != IlOpKind.BinaryOp || bump.operands.size() < 4
        || !ilForPoolIs(il, bump.operands[1], "+")
    ) {
        return
    }
    val bumped: Int = bump.operands[2]
    if (bumped < 0) {
        return
    }
    var j: Int = preEnd
    while (j > loop.buildAt && loop.counterInitAt < 0) {
        val op: *IlOp = *il.ops[j]
        if (readAt < 0) {
            // A slot: `c = c + 1`, and the index bound from it next.
            if (at + 1 < il.ops.size() && bump.operands[0] == bumped
                && op.kind == IlOpKind.SetVar && op.operands.size() == 2 && op.operands[0] == bumped
                && ilForLiteral(il, op.operands[1], "-1")
            ) {
                val bind: *IlOp = *il.ops[at + 1]
                if (bind.kind == IlOpKind.SetVar && bind.operands.size() == 2 && bind.operands[1] == bumped) {
                    loop.counter = bumped
                    loop.counterInitAt = j
                }
            }
        } else {
            // A field: read into a slot, bumped, written back next.
            val read: *IlOp = *il.ops[readAt]
            if (at + 1 < il.ops.size() && read.operands.size() >= 3
                && op.kind == IlOpKind.SetField && op.operands.size() >= 3
                && op.operands[0] == read.operands[1] && op.operands[1] == read.operands[2]
                && ilForLiteral(il, op.operands[2], "-1")
            ) {
                val write: *IlOp = *il.ops[at + 1]
                if (write.kind == IlOpKind.SetField && write.operands.size() >= 3
                    && write.operands[0] == read.operands[1] && write.operands[1] == read.operands[2]
                    && write.operands[2] == bump.operands[0]
                ) {
                    loop.counterObject = read.operands[1]
                    loop.counterField = read.operands[2]
                    loop.counterInitAt = j
                }
            }
        }
        j--
    }
}

// For each label, the op that declares it, -1 when none does.
fun ilForLabelAt(il: *IlBody): List<Int> {
    var at: List<Int> = List<Int>(il.labels.size(), -1)
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Label) {
            val label: Int = ilOperandAt(op.operands, 0)
            if (label >= 0 && label < at.size()) {
                at[label] = i
            }
        }
        i++
    }
    return at
}

// The op a jump goes to, -1 when none declares its label.
fun ilForJumpAt(op: *IlOp, labelAt: *List<Int>): Int {
    val label: Int = ilOperandAt(op.operands, op.operands.size() - 1)
    if (label < 0 || label >= labelAt.size()) {
        return -1
    }
    return labelAt[label]
}

// Where the loop ends: the op of the label its condition's jump goes to. Sought through the
// whole body - an exit threaded into an enclosing loop's header stands before the loop - and
// the body's end when no op carries the label.
fun ilForExitAt(il: *IlBody, loop: *IlForLoop, labelAt: *List<Int>): Int {
    val exitAt: Int = ilForJumpAt(*il.ops[loop.stepAt + 1], labelAt)
    if (exitAt < 0) {
        return il.ops.size()
    }
    return exitAt
}

// Whether `op` may continue at the next op.
fun ilOpFallsThrough(op: *IlOp): Bool {
    return op.kind != IlOpKind.Goto && op.kind != IlOpKind.Return && op.kind != IlOpKind.ReturnVoid
}

// For each label, the ops that jump to it: a jump to a label may stand anywhere in the
// body - an inner loop's jumps back to its header stand after it.
fun ilForJumpers(il: *IlBody): List<List<Int>> {
    var jumpers: List<List<Int>> = List<List<Int>>(il.labels.size(), List<Int>())
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Goto || op.kind == IlOpKind.IfTrue || op.kind == IlOpKind.IfFalse) {
            val label: Int = ilOperandAt(op.operands, op.operands.size() - 1)
            if (label >= 0 && label < jumpers.size()) {
                jumpers[label].append(i)
            }
        }
        i++
    }
    return jumpers
}

// The ops of every loop in the body, in the order `ilForLoops` found them: a flag per op.
// One loop is read on its own (`ilForLoopInside`) except where its exit stands before it,
// and then the loops around it say where it ends.
fun ilForLoopsInside(
    il: *IlBody, loops: *List<IlForLoop>, jumpers: *List<List<Int>>, labelAt: *List<Int>
): List<List<Bool>> {
    var exits: List<Int> = List<Int>()
    var i: Int = 0
    while (i < loops.size()) {
        exits.append(ilForExitAt(il, *loops[i], labelAt))
        i++
    }
    var all: List<List<Bool>> = List<List<Bool>>()
    i = 0
    while (i < loops.size()) {
        all.append(ilForLoopInside(il, *loops[i], loops, exits, i, jumpers, labelAt))
        i++
    }
    return all
}

// The ops of a loop, each read inside its extent - from its header (its step, without a
// header) to where the loop ends (`ilForLoopEnd`):
//
// - those reached forward from the header: fall-through, and the jumps that stay inside the
//   extent. A return stops the walk. Code the header never reaches - after a return, or past
//   a jump out - is not read, though it stands inside the extent: an `if` whose then-branch
//   ends in the loop puts its else-branch between the loop and the loop's exit label.
// - those that reach a jump back to the header without passing it - the natural loop of the
//   header, which does not follow a return either.
//
// A body the flattening made (impl_specs/yield.md, async.md) needs both. A yield is a
// return: the body's part before one is reached from the header and never reaches the back
// edge, and the part after it - the label the next call resumes at - reaches the back edge
// and is never reached from the header inside this function. The entry's jump to that label
// stands before the header, and is the back edge itself when the yield was the body's last
// statement: so a jump back is one that stands inside the extent, wherever it came from.
//
// A part after a yield that only leaves the loop is in neither set. Nothing of the loop runs
// after it: the walk reads the span at the header and at the element, both before.
//
// Without a header nothing jumps back: the loop is what its step reaches, up to where it
// leaves. `ilForRefusal` keeps the machine when no op past the header is named.
fun ilForLoopInside(
    il: *IlBody, loop: *IlForLoop, loops: *List<IlForLoop>, exits: *List<Int>, index: Int,
    jumpers: *List<List<Int>>, labelAt: *List<Int>
): List<Bool> {
    var inside: List<Bool> = List<Bool>(il.ops.size(), false)
    var start: Int = loop.headAt
    if (loop.headAt < 0) {
        start = loop.stepAt
    }
    val end: Int = ilForLoopEnd(il, loop, loops, exits, index)
    if (!(end > start)) {
        return inside
    }
    var work: List<Int> = List<Int>()
    work.append(start)
    var cursor: Int = 0
    while (cursor < work.size()) {
        val at: Int = work[cursor]
        cursor++
        if (at < start || at >= end || inside[at]) {
            continue
        }
        inside[at] = true
        val op: *IlOp = *il.ops[at]
        if (op.kind == IlOpKind.Return || op.kind == IlOpKind.ReturnVoid) {
            continue
        }
        if (op.kind == IlOpKind.Goto) {
            work.append(ilForJumpAt(op, labelAt))
            continue
        }
        if (op.kind == IlOpKind.IfTrue || op.kind == IlOpKind.IfFalse) {
            work.append(ilForJumpAt(op, labelAt))
        }
        work.append(at + 1)
    }
    if (loop.headAt < 0) {
        return inside
    }
    var reached: List<Bool> = List<Bool>(il.ops.size(), false)
    work = List<Int>()
    val header: Int = ilOperandAt(il.ops[loop.headAt].operands, 0)
    if (header >= 0 && header < jumpers.size()) {
        for (*jump in jumpers[header]) {
            if (*jump > loop.headAt && *jump < end) {
                work.append(*jump)
            }
        }
    }
    cursor = 0
    while (cursor < work.size()) {
        val at: Int = work[cursor]
        cursor++
        if (at < start || at >= end || reached[at]) {
            continue
        }
        reached[at] = true
        inside[at] = true
        if (at > 0 && ilOpFallsThrough(*il.ops[at - 1])) {
            work.append(at - 1)
        }
        if (il.ops[at].kind == IlOpKind.Label) {
            val label: Int = ilOperandAt(il.ops[at].operands, 0)
            if (label >= 0 && label < jumpers.size()) {
                for (*jump in jumpers[label]) {
                    work.append(*jump)
                }
            }
        }
    }
    return inside
}

// One past the last op a loop may own. Where the exit follows the body - every layout but one
// - it is the label the condition's jump goes to.
//
// The one is an exit threaded into an enclosing loop's header: the label stands before the
// loop, which is then the last thing the enclosing loop's body does, so its ops may run to
// that loop's exit label - the innermost loop around it whose exit follows its own header.
// Where no loop around it names the end, the body's end is taken: more is read than the
// loop's, never less.
fun ilForLoopEnd(
    il: *IlBody, loop: *IlForLoop, loops: *List<IlForLoop>, exits: *List<Int>, index: Int
): Int {
    var start: Int = loop.headAt
    if (loop.headAt < 0) {
        start = loop.stepAt
    }
    val exitAt: Int = exits[index]
    if (exitAt > start || loop.headAt < 0) {
        return exitAt
    }
    var end: Int = -1
    var j: Int = 0
    while (j < loops.size()) {
        if (j != index && loops[j].headAt >= 0 && loops[j].headAt < loop.headAt
            && exits[j] > loop.headAt && (end < 0 || exits[j] < end)
        ) {
            end = exits[j]
        }
        j++
    }
    if (end < 0) {
        return il.ops.size()
    }
    return end
}

// A storage - where a value lives - as the gates' key. A named variable is its slot (`5`),
// a field of one `5.items`, an element `5.items.[]`, a file-level variable `@name`, and a
// place in one `@name.items`. Two storages overlap when one is the other or a place inside
// it: writing `5` moves `5.items`, writing `5.items` moves `5.items.[]`, and `5.total` is
// none of `5.items`'s.
fun ilForInside(inner: Str, outer: Str): Bool {
    return inner.size() > outer.size() && inner.startsWith(outer + ".")
}

fun ilForOverlaps(a: Str, b: Str): Bool {
    return a == b || ilForInside(a, b) || ilForInside(b, a)
}

fun ilForOverlapsAny(storage: Str, storages: *List<Str>): Bool {
    for (*other in storages) {
        if (ilForOverlaps(storage, *other)) {
            return true
        }
    }
    return false
}

fun ilForIsStatic(storage: Str): Bool {
    return storage.startsWith("@")
}

fun ilForStorageAdd(out: *List<Str>, storage: Str): Unit {
    if (!out.contains(storage)) {
        out.append(storage)
    }
}

// The storages a slot's value is placed on, or is an address of - each with `suffix` added
// when the op that made the slot selected a place in it (`.items`, `.[]`). A named variable
// is its own storage - and, when it is built as an address of a place, that place's too
// (`p = &c`, `p = &box.parts`). A temporary is what made it: a member or an index read, an
// address, a copy. The walk's root is what the loop iterates is placed on, and an operand
// naming an overlapping storage is what its gates read.
//
// `cache` answers per slot for the body; `progress` cuts a cycle of copies.
fun ilForStorages(
    il: *IlBody, slot: Int, suffix: Str, depth: Int, out: *List<Str>,
    cache: *Dictionary<Str, List<Str>>, progress: *List<Str>
): Unit {
    if (slot < 0 || slot >= il.vars.size() || depth > 16) {
        return
    }
    val key: Str = ilIntText(slot)
    val cached: *List<Str> = cache.getPtr(key)
    if (cached != null) {
        for (*s in *cached) {
            ilForStorageAdd(out, s + suffix)
        }
        return
    }
    if (progress.contains(key)) {
        return
    }
    progress.append(key)
    var own: List<Str> = List<Str>()
    val named: Bool = il.vars[slot].kind == IlVarKind.Local || il.vars[slot].kind == IlVarKind.Argument
    if (named) {
        own.append(key)
    }
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (ilOpDefines(il, op, slot)) {
            ilForDefStorages(il, op, named, depth, own, cache, progress)
        }
        i++
    }
    cache.insert(key, own)
    progress.removeAt(progress.size() - 1)
    for (*s in own) {
        ilForStorageAdd(out, s + suffix)
    }
}

// The storages one op that defines a slot places its value on.
fun ilForDefStorages(
    il: *IlBody, op: *IlOp, named: Bool, depth: Int, out: *List<Str>,
    cache: *Dictionary<Str, List<Str>>, progress: *List<Str>
): Unit {
    if (op.operands.size() < 2) {
        return
    }
    val from: Int = ilOperandAt(op.operands, 1)
    if (op.kind == IlOpKind.GetStatic || op.kind == IlOpKind.GetStaticAddr) {
        // The pool entry is the name; there is no slot.
        if (from >= 0 && from < il.pool.size()) {
            ilForStorageAdd(out, "@" + ilPoolText(il, from))
        }
        return
    }
    var follows: Bool = false
    var suffix: Str = ""
    if (named) {
        // Only an address of a place: a plain copy (`val d = c`) is the copy's own storage,
        // the place promotion's own relaxation.
        if (op.kind == IlOpKind.Addr || op.kind == IlOpKind.Box) {
            follows = true
        }
        if (op.kind == IlOpKind.FieldAddr) {
            follows = true
            suffix = "." + ilPoolText(il, op.operands[2])
        }
        if (op.kind == IlOpKind.IndexAddr) {
            follows = true
            suffix = ".[]"
        }
        if (op.kind == IlOpKind.SetVar) {
            val fromType: AstXmlNode = ilVarType(il, from)
            follows = xmlKind(fromType) == AstNodeCategory.TypePointer
                || xmlKind(fromType) == AstNodeCategory.TypeReference
        }
    } else {
        if (op.kind == IlOpKind.GetField || op.kind == IlOpKind.FieldAddr) {
            follows = true
            suffix = "." + ilPoolText(il, op.operands[2])
        }
        if (op.kind == IlOpKind.GetIndex || op.kind == IlOpKind.IndexAddr) {
            follows = true
            suffix = ".[]"
        }
        if (op.kind == IlOpKind.Addr || op.kind == IlOpKind.Box || op.kind == IlOpKind.Deref
            || op.kind == IlOpKind.SetVar || op.kind == IlOpKind.Cast
        ) {
            follows = true
        }
    }
    if (follows && from >= 0) {
        ilForStorages(il, from, suffix, depth + 1, out, cache, progress)
    }
}

// What a span slot borrows, when a place names it. Its one definition is the conversion
// (`SpanOf s, spanOf, xs`: the storages of what it converted), a copy of another span slot,
// or an address of a place - a flattened body binds the span into a field of the state
// object, whose one store is followed to the value it bound. A span none of these made is
// placed on its own storage: a parameter's, a variable's. One nothing names (a call's
// result) has none.
fun ilForBorrowed(
    il: *IlBody, slot: Int, depth: Int, out: *List<Str>,
    cache: *Dictionary<Str, List<Str>>, progress: *List<Str>
): Unit {
    if (slot < 0 || slot >= il.vars.size() || depth > 8) {
        return
    }
    var defs: Int = 0
    var lastAt: Int = -1
    var i: Int = 0
    while (i < il.ops.size()) {
        if (ilOpDefines(il, *il.ops[i], slot)) {
            defs++
            lastAt = i
        }
        i++
    }
    if (defs == 1) {
        val op: *IlOp = *il.ops[lastAt]
        if (op.kind == IlOpKind.SpanOf) {
            if (op.operands.size() >= 3) {
                ilForStorages(il, op.operands[2], "", 0, out, cache, progress)
            }
            return
        }
        if (op.kind == IlOpKind.SetVar || op.kind == IlOpKind.Addr) {
            ilForBorrowed(il, ilOperandAt(op.operands, 1), depth + 1, out, cache, progress)
            return
        }
        if (op.kind == IlOpKind.FieldAddr && op.operands.size() >= 3) {
            var stores: Int = 0
            var storeAt: Int = -1
            i = 0
            while (i < il.ops.size()) {
                val store: *IlOp = *il.ops[i]
                if (store.kind == IlOpKind.SetField && store.operands.size() >= 3
                    && store.operands[0] == op.operands[1] && store.operands[1] == op.operands[2]
                ) {
                    stores++
                    storeAt = i
                }
                i++
            }
            if (stores == 1) {
                val store: *IlOp = *il.ops[storeAt]
                ilForBorrowed(il, ilOperandAt(store.operands, 2), depth + 1, out, cache, progress)
                return
            }
        }
    }
    ilForStorages(il, slot, "", 0, out, cache, progress)
}

// What a loop iterates, and the storages the span borrows.
fun ilForSource(
    il: *IlBody, loop: *IlForLoop, cache: *Dictionary<Str, List<Str>>, progress: *List<Str>
): IlForSource {
    var source: IlForSource = IlForSource(IlForSourceKind.Other, List<Str>())
    if (loop.source < 0 || loop.source >= il.vars.size()) {
        return source
    }
    var typeNode: AstXmlNode = ilVarType(il, loop.source)
    if (xmlIsEmpty(typeNode)) {
        source.kind = IlForSourceKind.Unknown
        return source
    }
    // A receiver passed by pointer (`r: Range` is `*Range` in the frame) is its pointee.
    val pointee: AstXmlNode = semPointee(*typeNode)
    if (!xmlIsEmpty(pointee)) {
        typeNode = pointee
    }
    if (xmlKind(typeNode) == AstNodeCategory.TypeNamed
        && xmlAttr(typeNode, AstNodeAttributeKind.Name) == "Range"
    ) {
        source.kind = IlForSourceKind.Range
        return source
    }
    if (!ilIsSpanType(*typeNode)) {
        return source
    }
    source.kind = IlForSourceKind.Span
    ilForBorrowed(il, loop.source, 0, source.storages, cache, progress)
    return source
}

// Whether slot `x` names one of the storages: is one, is placed on one, or is an address of
// one - of the place `suffix` selects in it.
fun ilForPlaceTouches(
    il: *IlBody, x: Int, suffix: Str, storages: *List<Str>, cache: *Dictionary<Str, List<Str>>,
    progress: *List<Str>
): Bool {
    if (x < 0 || x >= il.vars.size()) {
        return false
    }
    var own: List<Str> = List<Str>()
    ilForStorages(il, x, suffix, 0, own, cache, progress)
    for (*s in own) {
        if (ilForOverlapsAny(*s, storages)) {
            return true
        }
    }
    return false
}

fun ilForTouches(
    il: *IlBody, x: Int, storages: *List<Str>, cache: *Dictionary<Str, List<Str>>,
    progress: *List<Str>
): Bool {
    return ilForPlaceTouches(il, x, "", storages, cache, progress)
}

// Whether slot `x` holds the container of one of the storages: its storages are above one of
// them (`grid` holds `grid.[]`).
fun ilForContainerOf(
    il: *IlBody, x: Int, storages: *List<Str>, cache: *Dictionary<Str, List<Str>>,
    progress: *List<Str>
): Bool {
    if (x < 0 || x >= il.vars.size()) {
        return false
    }
    var own: List<Str> = List<Str>()
    ilForStorages(il, x, "", 0, own, cache, progress)
    for (*k in own) {
        for (*s in storages) {
            if (ilForInside(*s, *k)) {
                return true
            }
        }
    }
    return false
}

// Whether the address a temporary holds outlives being a call's argument: an op keeps it -
// stores it, returns it, packs it, writes through it. A temporary handed on through another
// is asked of that one. A named variable's uses are the other gates' to read: what it is
// handed to inside the loop is an op there, and after the loop the walk is over.
fun ilForAddressKept(il: *IlBody, slot: Int, depth: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    if (il.vars[slot].kind == IlVarKind.Local || il.vars[slot].kind == IlVarKind.Argument) {
        return false
    }
    if (depth > 8) {
        return true
    }
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (ilOpReadsSlot(il, op, slot)) {
            if (op.kind == IlOpKind.Call || op.kind == IlOpKind.CallVoid || op.kind == IlOpKind.SpanOf) {
                // The call's record says whether it writes that position.
            } else {
                if (op.kind == IlOpKind.Deref || op.kind == IlOpKind.SetVar || op.kind == IlOpKind.Cast
                    || op.kind == IlOpKind.CopyValue || op.kind == IlOpKind.FieldAddr
                    || op.kind == IlOpKind.IndexAddr
                ) {
                    if (ilForAddressKept(il, ilOperandAt(op.operands, 0), depth + 1)) {
                        return true
                    }
                } else {
                    if (op.kind != IlOpKind.GetField && op.kind != IlOpKind.GetIndex) {
                        return true
                    }
                }
            }
        }
        i++
    }
    return false
}

// Whether the handle `&storage` built is kept: it lands in a named variable (the author's
// `&`, an address that outlives the call it may be handed to), or is read by anything but
// a call at a position the callee does not write.
fun ilForHandleKept(il: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    if (il.vars[slot].kind == IlVarKind.Local || il.vars[slot].kind == IlVarKind.Argument) {
        return true
    }
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (ilOpReadsSlot(il, op, slot)) {
            if ((op.kind != IlOpKind.Call && op.kind != IlOpKind.CallVoid)
                || ilOperandIsOut(il, op, ilForOperandOf(op, slot))
            ) {
                return true
            }
        }
        i++
    }
    return false
}

// The operand index at which `op` reads `slot`, -1 when none. Only an operand that names a
// slot: a call's method record is an index into another table, and one that equals a
// slot's number is no read of it.
fun ilForOperandOf(op: *IlOp, slot: Int): Int {
    var j: Int = 0
    while (j < op.operands.size()) {
        val kind: IlOperandKind = ilOperandKind(op, j)
        if (op.operands[j] == slot && (kind == IlOperandKind.Var || kind == IlOperandKind.Value)) {
            return j
        }
        j++
    }
    return -1
}

// Whether a construction builds a closure (its type is one of the unit's).
fun ilForIsClosure(il: *IlBody, typeAt: Int, closures: *List<IlClosure>): Bool {
    if (typeAt < 0 || typeAt >= il.types.size()) {
        return false
    }
    for (*closure in closures) {
        if (closure.symbol == il.types[typeAt]) {
            return true
        }
    }
    return false
}

// Why one op of a loop keeps its machine, "" when it says nothing against the walk.
fun ilForOpRefusal(
    il: *IlBody, op: *IlOp, closures: *List<IlClosure>,
    storages: *List<Str>, cache: *Dictionary<Str, List<Str>>, progress: *List<Str>
): Str {

    // The storage itself: defined, written, its address taken as a file-level variable's. A
    // call's `Out` argument is the call's own fact: a mutator's receiver is written through,
    // not rebound.
    if (op.kind == IlOpKind.SetStatic && op.operands.size() >= 1 && op.operands[0] >= 0) {
        if (ilForOverlapsAny("@" + ilPoolText(il, op.operands[0]), storages)) {
            return "rebind: the file-level variable written"
        }
    }
    if (op.kind == IlOpKind.GetStaticAddr && op.operands.size() >= 2 && op.operands[1] >= 0) {
        if (ilForOverlapsAny("@" + ilPoolText(il, op.operands[1]), storages)) {
            return "escape: the file-level variable's address"
        }
    }
    if (ilWritesDestination(op.kind) && op.operands.size() >= 1 && op.operands[0] >= 0) {
        if (ilForOverlapsAny(ilIntText(op.operands[0]), storages)) {
            return "rebind: the storage defined"
        }
    }

    // A field of the storage written (a member chain to it: `this.items = ...`,
    // `box.parts.depth = ...`), a value stored through an address of it, an element of the
    // storage's own container written (`grid[i] = v` under a loop over `grid[i]`: the element
    // may be the storage). An element write through the storage itself is stable: it goes
    // through the buffer, and does not move it.
    if (op.kind == IlOpKind.SetField && op.operands.size() >= 3 && op.operands[0] >= 0) {
        if (ilForPlaceTouches(
                il, op.operands[0], "." + ilPoolText(il, op.operands[1]), storages, cache, progress
            )
        ) {
            return "rebind: a field of the storage written"
        }
    }
    if (op.kind == IlOpKind.Store
        && ilForTouches(il, ilOperandAt(op.operands, 0), storages, cache, progress)
    ) {
        return "rebind: a store through an address of the storage"
    }
    if (op.kind == IlOpKind.SetIndex
        && ilForContainerOf(il, ilOperandAt(op.operands, 0), storages, cache, progress)
    ) {
        return "rebind: an element of the storage's container written"
    }

    // Calls. A construction copies its arguments - except a closure, which keeps what it
    // captures. A call no record names cannot be asked. A call whose callee the borrow
    // fixpoint could not place may write what no mask names. Then the mask: a position the
    // callee writes, holding the storage or an address of it.
    if (op.kind == IlOpKind.CallIndirect || op.kind == IlOpKind.CallIndirectVoid) {
        return "call: a callee no record names"
    }
    if (op.kind == IlOpKind.CallCtor) {
        if (ilForIsClosure(il, ilOperandAt(op.operands, 1), closures)) {
            var j: Int = 2
            while (j < op.operands.size()) {
                if (ilForTouches(il, op.operands[j], storages, cache, progress)) {
                    return "escape: captured by a closure"
                }
                j++
            }
        }
        return ""
    }
    if (ilCallLike(op.kind) || op.kind == IlOpKind.CallVoid) {
        val method: *IlMethod = ilMethodOf(il, op)
        if (method == null) {
            return "call: no record"
        }
        // What the callee writes is its record's mask - or, for a callee the tables did not
        // place, the mask it was placed with where it was made: the suspension's two
        // synthesized callees (`tskCalleeWrites`, TaskCallees.kt).
        val name: Str = method.name
        var writes: Str = method.writes
        if (method.unplaced) {
            val placed: *Str = tskCalleeWrites.getPtr(name)
            if (placed == null) {
                return "call: unplaced " + name
            }
            writes = *placed
        }
        val base: Int = ilReuseArgBase(op.kind)
        var j: Int = base
        while (j < op.operands.size()) {
            if (ilWritesHas(*writes, j - base)
                && ilForTouches(il, op.operands[j], storages, cache, progress)
            ) {
                return "call: " + name + " writes a position holding it"
            }
            j++
        }
        return ""
    }

    // Addresses of the storage. The conversions' (`&c` for a `*T` parameter, a field's, an
    // element's) are refused when they are kept. The handle `&c` is the author's `&`: refused
    // unless every read of it hands it to a call at a position that callee does not write.
    if (op.kind == IlOpKind.Addr || op.kind == IlOpKind.FieldAddr || op.kind == IlOpKind.IndexAddr) {
        // The place the op selects: the field's, the element's, the variable's own.
        var place: Str = ""
        if (op.kind == IlOpKind.FieldAddr && op.operands.size() >= 3) {
            place = "." + ilPoolText(il, op.operands[2])
        }
        if (op.kind == IlOpKind.IndexAddr) {
            place = ".[]"
        }
        if (ilForPlaceTouches(il, ilOperandAt(op.operands, 1), place, storages, cache, progress)
            && ilForAddressKept(il, ilOperandAt(op.operands, 0), 0)
        ) {
            return "escape: an address of the storage kept"
        }
        return ""
    }
    if (op.kind == IlOpKind.Box) {
        if (ilForTouches(il, ilOperandAt(op.operands, 1), storages, cache, progress)
            && ilForHandleKept(il, ilOperandAt(op.operands, 0))
        ) {
            return "escape: the storage's handle kept"
        }
    }
    return ""
}

// Why a loop keeps its machine, "" when it walks - the walk's own proof
// (impl_specs/for-walk.md): no rebind of the storage the span borrows, no address of it
// kept, no call that writes it. A range needs no proof. A span over a storage nothing names
// (a call's result) has none to run: nothing in the loop can reach what it borrows.
//
// `inside` is the loop's ops. The step's own record is placed by the machine's contract
// (`ilCallUnplaced`): it fills the slot it is handed.
fun ilForRefusal(
    il: *IlBody, loop: *IlForLoop, inside: *List<Bool>,
    closures: *List<IlClosure>, source: *IlForSource, cache: *Dictionary<Str, List<Str>>,
    progress: *List<Str>
): Str {
    // A loop whose ops `ilForLoopInside` could not name - none, or the header alone - has
    // nothing proved of them: the machine stays.
    var known: Bool = false
    var k: Int = loop.headAt + 1
    if (loop.headAt < 0) {
        k = loop.stepAt
    }
    while (k < inside.size()) {
        if (inside[k]) {
            known = true
        }
        k++
    }
    if (!known) {
        return "loop: its ops are not named by the layout"
    }
    // A flattened body's value form: the walk's counter is a slot of its own there, and a
    // slot does not survive a yield, which is a return (`ForWalkRewrite.kt`). The indexed
    // form's counter is the template's field and does. Where the loop holds a return the
    // counter is kept in the field the loop's machine went into - the prototype pass writes
    // it an `Int` there - and that field is the plan's to record: the plan is the first walk
    // over a body and the only one before the state class is written. After it the field is
    // there exactly when it was recorded; a body the plan does not take is refused as before.
    // A loop over a machine of its own is not of the walk's shape, whatever its counter.
    if (loop.machineObject >= 0 && !ilForIndexed(loop) && ilForReturns(il, inside)
        && source.kind != IlForSourceKind.Other
    ) {
        if (ilForWalkPlanned && !ilForWalkCounterField(il, loop)) {
            return "counter: no field to keep it across the loop's yield"
        }
    }
    if (source.kind == IlForSourceKind.Range) {
        return ""
    }
    if (source.kind == IlForSourceKind.Unknown) {
        return "receiver: a type the frame does not name"
    }
    if (source.kind != IlForSourceKind.Span || source.storages.size() == 0) {
        return ""
    }
    var i: Int = loop.headAt + 1
    while (i < il.ops.size()) {
        if (inside[i]) {
            val refusal: Str = ilForOpRefusal(il, *il.ops[i], closures, source.storages, cache, progress)
            if (refusal != "") {
                return refusal
            }
        }
        i++
    }
    return ""
}

// Whether any op of the loop returns.
fun ilForReturns(il: *IlBody, inside: *List<Bool>): Bool {
    var i: Int = 0
    while (i < il.ops.size()) {
        if (inside[i]
            && (il.ops[i].kind == IlOpKind.Return || il.ops[i].kind == IlOpKind.ReturnVoid)
        ) {
            return true
        }
        i++
    }
    return false
}

// A storage's key spelled with its slot's name (`0.xs` as `self.xs`).
fun ilForStorageText(il: *IlBody, storage: Str): Str {
    if (ilForIsStatic(storage)) {
        return storage
    }
    val dot: Int = storage.indexOf(".")
    var head: Str = storage
    if (dot >= 0) {
        head = storage.substr(0, dot)
    }
    var text: Str = head
    var slot: Int = 0
    while (slot < il.vars.size()) {
        if (ilIntText(slot) == head) {
            text = il.vars[slot].name
        }
        slot++
    }
    if (dot >= 0) {
        text = text + storage.substr(dot, storage.size() - dot)
    }
    return text
}

// `--diagnostics walk`: one line per loop a body holds - where it stands, what it iterates,
// and the walk's decision for it.
fun ilForLoopsTrace(unit: *IlUnit): Unit {
    ilForLoopsTraceBody(*unit.body, *unit.closures)
    for (*lambda in unit.lambdas) {
        ilForLoopsTraceBody(*lambda, *unit.closures)
    }
}

fun ilForLoopsTraceBody(il: *IlBody, closures: *List<IlClosure>): Unit {
    val loops: List<IlForLoop> = ilForLoops(il)
    if (loops.size() == 0) {
        return
    }
    var cache: Dictionary<Str, List<Str>> = Dictionary<Str, List<Str>>()
    var progress: List<Str> = List<Str>()
    var jumpers: List<List<Int>> = ilForJumpers(il)
    var labelAt: List<Int> = ilForLabelAt(il)
    var insides: List<List<Bool>> = ilForLoopsInside(il, *loops, *jumpers, *labelAt)
    var i: Int = 0
    while (i < loops.size()) {
        val inside: List<Bool> = insides[i]
        val source: IlForSource = ilForSource(il, *loops[i], *cache, *progress)
        val refusal: Str = ilForRefusal(il, *loops[i], *inside, closures, *source, *cache, *progress)
        var decision: Str = "walked"
        if (source.kind == IlForSourceKind.Other) {
            decision = "other"
        }
        if (refusal != "") {
            decision = "refused " + refusal
        }
        var kind: Str = "?"
        if (source.kind == IlForSourceKind.Other) {
            kind = "other"
        }
        if (source.kind == IlForSourceKind.Range) {
            kind = "range"
        }
        if (source.kind == IlForSourceKind.Span) {
            kind = "span"
        }
        var form: Str = "value"
        if (ilForIndexed(*loops[i])) {
            form = "indexed"
        }
        var placement: Str = "slots"
        if (loops[i].machineObject >= 0) {
            placement = "fields"
        }
        var roots: Str = ""
        var s: Int = 0
        while (s < source.storages.size()) {
            roots = roots + " " + ilForStorageText(il, source.storages[s])
            s++
        }
        if (roots == "") {
            roots = " -"
        }
        val fileDiag: Str = il.file
        val lineDiag: Str = il.lines[loops[i].stepAt].toString()
        diagTrace(
            "walk",
            `forWalk file=@fileDiag line=@lineDiag @decision kind=@kind form=@form placement=@placement root=@roots`
        )
        i++
    }
}

// One more call of `name` in `counts` (the reach counters' tables): a Dictionary replaces
// on `insert`, so the count is read back first. Shared by the reach walk's counters
// (`CgEmitType.kt` and `CgReach.kt`, which import linear) and the IL counter below.
fun ilCountBump(counts: *Dictionary<Str, Int>, name: Str): Unit {
    var count: Int = 0
    val seen: *Int = counts.getPtr(name)
    if (seen != null) {
        count = *seen
    }
    counts.insert(name, count + 1)
}

// The reach's IL counter: for every op of `il.ops` that spells a call, one call of its
// method's name. The method record is read the way `ilForStep` reads the step's; an op that
// names no record (a construction) is skipped. A call through a function value *has* a
// record, under the slot's own name - it is counted, and `reachAfterWalk` leaves a name no
// declaration answers out. A name no syntax calls - the lowering's own, the for-walk's -
// is in the table and nowhere else, which is what makes the table a seed of the reach's
// second collection (`CgReach.kt`).
//
// A call of a name in `wraps` - a `for` template's machine wrap - builds the machine its
// destination is typed as, and that machine's class joins `built`: which machines the forms
// still make is then known exactly, one wrap per machine.
fun ilCountCallsTo(
    il: *IlBody,
    counts: *Dictionary<Str, Int>,
    wraps: *Dictionary<Str, Bool>,
    built: *Dictionary<Str, Bool>
): Unit {
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Call || op.kind == IlOpKind.CallVoid) {
            val method: *IlMethod = ilMethodOf(il, op)
            if (method != null) {
                ilCountBump(counts, method.name)
                if (op.kind == IlOpKind.Call && wraps.has(method.name) && op.operands.size() > 0) {
                    val machine: Str = ilOuterName(ilVarTypeName(il, op.operands[0]))
                    if (machine != "" && machine != "?") {
                        built.insert(machine, true)
                    }
                }
            }
        }
        i++
    }
}

// The body and every lambda it constructs: one unit's calls under the same count.
fun ilCountUnitCallsTo(
    unit: *IlUnit,
    counts: *Dictionary<Str, Int>,
    wraps: *Dictionary<Str, Bool>,
    built: *Dictionary<Str, Bool>
): Unit {
    ilCountCallsTo(*unit.body, counts, wraps, built)
    for (*lambda in unit.lambdas) {
        ilCountCallsTo(*lambda, counts, wraps, built)
    }
}

// A type spelling's outer name: `Span_iterValues_yieldable<Int>` is
// `Span_iterValues_yieldable`.
fun ilOuterName(typeText: Str): Str {
    val at: Int = typeText.find("<")
    if (at < 0) {
        return typeText
    }
    return typeText.substr(0, at)
}
