// SpanHoistIl.kt
//
// The span binding on the linear form (`--span-hoist`). A `while` loop whose condition or
// body reads `c[i]` with a plain-name `c` - a parameter, a local, a file-level variable, a
// flattened body's field - may read one span bound before the loop instead of the container
// at each access (impl_specs/for-walk.md, "The span binding"). The loop is found by its back
// edge and the root by its index ops; the proof is the tree-level pass's own
// (`Analyzer.hoistSpanAt`, src/sema/SemaCall.kt; its stability, `bpSpanWalk`,
// src/parser/BorrowParams.kt), read off the ops, refusal for refusal and in its order - the
// two traces are compared as sets before the tree's pass is deleted. That pass answers
// nothing while the flag is on, so a root is weighed once.
//
// What the form sees that the tree does not: a flattened body (a task's `run`, a machine's
// method - impl_specs/async.md, yield.md) keeps its frame in fields of `self`, its yielding
// loops re-enter at a label inside the loop, and a block may stand past the back jump. So a
// loop's ops are its natural loop, a variable is a field, and a name is read through
// `IlFunction.stateNames`.
//
// The pass reads the body as extracted, before the concat fusion, the reference promotion and
// the pure-call reuse (`emitBodyAt`), as the for-walk does: an element read twice is two
// reads here, each with a temporary of its own.
//
// Where the two traces differ, and why each difference stands: impl_specs/for-walk.md, "The
// span binding on the form". `--diagnostics spanhoist` is the trace, `spandump` the units as
// the pass reads them.

package linear
import compiler

import common

import parser

// ---- finding -----------------------------------------------------------------

// One loop as the ops spell it: its header - the op of the label an op after it jumps back
// to - its last back jump, one past the last op it may own (`ilSpanLoopEnd`), its line
// (`ilSpanLoopLine`), and, per op, whether the op is the loop's (`ilSpanInside`).
data class IlSpanLoop(
    var headAt: Int,
    var backAt: Int,
    var endAt: Int,
    var line: Int,
    var inside: List<Bool>
)

// One root of one loop: the name the index ops read, as the program wrote it, and where it
// stands. A parameter's or a local's own is the slot. A file-level variable's is `slot` -1
// and `field` "@": refused, never weighed. A flattened body's variable is a field of `self`
// (`slot` -1, `field` the member). `typeSlot` is the slot whose type is the root's - the
// root's own, or the temporary the first index op read it through.
data class IlSpanRoot(
    var name: Str,
    var slot: Int,
    var field: Str,
    var typeSlot: Int,

// The same name on a second slot inside the loop: a declaration the loop made, shadowing
// the root - a rebind, as the tree reads a second declaration of the name.
    var shadowed: Bool,

// The temporary's type is a pointer to the variable: the body read the field through its
// address (`FieldAddr`, the calls on a flattened body's value taking a pointer to it). The
// address is the form's and not the program's, so the root's type is one pointer in.
    var address: Bool,

// The name is read under a closure the loop builds, and nowhere the loop's own body
// indexes it: the tree's collector walks a lambda's body, and the lambda is an escape for
// every name under it.
    var closure: Bool
)

// What one body's pass reads: the body; - when it is a flattened one (a task's `run`, a
// machine's method, a lambda) - the slot `self` names and the names a task's fields were
// written as; and the unit's lambdas beside their closure records, for the closures a loop
// builds (`ilSpanClosureBody`).
data class IlSpanBody(
    var il: *IlBody,
    var self: Int,
    var stateNames: *Dictionary<Str, Str>,
    var lambdas: *List<IlBody>,
    var closures: *List<IlClosure>
)

// What the pass says of one root: the refusal's reason ("" - none), whether the
// declaration-free rewrite follows it (the tree's: after a pointer root's refused binding),
// and the conversion.
data class IlSpanDecision(var refuse: Str, var fallback: Bool, var conversion: Str)

// Every loop of the body, by its back edge, in the order its headers stand - an enclosing
// loop before the ones in it, which its extent may name (`ilSpanLoopEnd`).
fun ilSpanLoops(il: *IlBody): List<IlSpanLoop> {
    val labelAt: List<Int> = ilForLabelAt(il)
    val jumpers: List<List<Int>> = ilForJumpers(il)
    var loops: List<IlSpanLoop> = List<IlSpanLoop>()
    var label: Int = 0
    while (label < labelAt.size()) {
        val headAt: Int = labelAt[label]
        if (headAt >= 0) {
            var backAt: Int = -1
            for (j in jumpers[label]) {
                if (j > headAt && j > backAt) {
                    backAt = j
                }
            }
            if (backAt > headAt) {
                var at: Int = loops.size()
                while (at > 0 && loops[at - 1].headAt > headAt) {
                    at--
                }
                val fresh: IlSpanLoop = IlSpanLoop(
                    headAt, backAt, backAt + 1, ilSpanLoopLine(il, headAt, jumpers), List<Bool>()
                )
                var shifted: List<IlSpanLoop> = List<IlSpanLoop>()
                var k: Int = 0
                while (k < at) {
                    shifted.append(loops[k])
                    k++
                }
                shifted.append(fresh)
                while (k < loops.size()) {
                    shifted.append(loops[k])
                    k++
                }
                loops = shifted
            }
        }
        label++
    }
    var i: Int = 0
    while (i < loops.size()) {
        var loop: IlSpanLoop = loops[i]
        loop.endAt = ilSpanLoopEnd(il, *loop, *loops, *labelAt)
        loops[i] = loop
        i++
    }
    i = 0
    while (i < loops.size()) {
        var loop: IlSpanLoop = loops[i]
        loop.inside = ilSpanInside(il, *loop, *jumpers, *labelAt)
        loops[i] = loop
        i++
    }
    return loops
}

// The loop's line. A header nothing jumps into from before it is the loop's own label, and
// carries the loop's line - a `while (true)`'s body begins with the next op, on another
// line. A header something jumps into from before is the join label of an `if` the loop
// follows, standing where the condition begins (`intToStr`: the `while` jumps back to the
// `if`'s label), and it carries the `if`'s line: then the condition's first op does, the
// first after the header that is not a label.
fun ilSpanLoopLine(il: *IlBody, headAt: Int, jumpers: *List<List<Int>>): Int {
    if (headAt >= il.lines.size()) {
        return 0
    }
    var line: Int = il.lines[headAt]
    val header: Int = ilOperandAt(il.ops[headAt].operands, 0)
    var joined: Bool = false
    if (header >= 0 && header < jumpers.size()) {
        for (j in jumpers[header]) {
            if (j < headAt) {
                joined = true
            }
        }
    }
    if (joined) {
        var at: Int = headAt + 1
        while (at < il.ops.size() && (*il.ops[at]).kind == IlOpKind.Label) {
            at++
        }
        if (at >= il.ops.size()) {
            at = headAt
        }
        if (at < il.lines.size()) {
            line = il.lines[at]
        }
    }
    return line
}

// One past the last op a loop may own. Where the condition's ops - the ones the header falls
// through - hold a jump to a label after the last back jump, that label is the exit, and it
// ends the loop. A jump to a label before the header is an exit threaded into an enclosing
// loop's header - a generator's nested loop (`impl_specs/yield.md`), a copy loop that is the
// body's last statement: the loop's ops may then run to that loop's own exit. A loop with no
// exit test of its own (`while (true)`) runs to the first label a `break` inside it jumps to
// past its back jumps, or, where there is none, to the body's end: more is read than the
// loop's, never less (`ilForLoopEnd`).
fun ilSpanLoopEnd(
    il: *IlBody, loop: *IlSpanLoop, loops: *List<IlSpanLoop>, labelAt: *List<Int>
): Int {
    var threaded: Int = -1
    var at: Int = loop.headAt + 1
    while (at <= loop.backAt && at < il.ops.size()) {
        val op: *IlOp = *il.ops[at]
        val kind: IlOpKind = op.kind
        if (kind == IlOpKind.Goto || kind == IlOpKind.Return || kind == IlOpKind.ReturnVoid) {
            break
        }
        if (kind == IlOpKind.IfTrue || kind == IlOpKind.IfFalse) {
            val target: Int = ilForJumpAt(op, labelAt)
            if (target > loop.backAt) {
                return target
            }
            if (target >= 0 && target < loop.headAt && threaded < 0) {
                threaded = target
            }
        }
        at++
    }
    if (threaded >= 0) {
        var e: Int = 0
        while (e < loops.size()) {
            if (loops[e].headAt == threaded && loops[e].endAt > loop.backAt) {
                return loops[e].endAt
            }
            e++
        }
    }
    var end: Int = il.ops.size()
    at = loop.headAt + 1
    while (at <= loop.backAt && at < il.ops.size()) {
        val op: *IlOp = *il.ops[at]
        if (op.kind == IlOpKind.Goto) {
            val target: Int = ilForJumpAt(op, labelAt)
            if (target > loop.backAt && target < end) {
                end = target
            }
        }
        at++
    }
    return end
}

// The ops of the loop, each read inside its extent - the header to `endAt` - by the
// for-walk's rule (`ilForLoopInside`), to a fixed point:
//
// - those reached forward from an op already the loop's: fall-through, and the jumps that
//   stay inside the extent. A return stops that walk.
// - those that reach a jump back to the header without passing it - through a fall-through,
//   and through every jump to a label.
//
// A body the flattening made needs both, and the fixed point. A suspension is a return: the
// body's part before one is reached from the header and never reaches the back edge, and the
// part after it - the label the next call resumes at - reaches the back edge and is never
// reached from the header. The entry's jump to that label stands before the header, and is a
// back jump only when the suspension was the body's last statement: so a jump back is one
// that stands inside the extent, wherever it came from. And a block the part after the
// suspension jumps to, which ends in a return of its own (`if (c) { return xs[i] }`), is in
// neither walk once. The for-walk may leave such a part out - nothing of the loop runs after
// it, and it reads the span at the header and at the element - and the binding may not: the
// index read stands in it. So each walk starts again from what the other found, until
// neither adds an op.
fun ilSpanInside(
    il: *IlBody, loop: *IlSpanLoop, jumpers: *List<List<Int>>, labelAt: *List<Int>
): List<Bool> {
    var inside: List<Bool> = List<Bool>(il.ops.size(), false)
    val start: Int = loop.headAt
    val end: Int = loop.endAt
    if (!(end > start)) {
        return inside
    }
    val header: Int = ilOperandAt(il.ops[start].operands, 0)
    var round: Int = 0
    while (round < 16) {
        round++
        var grew: Bool = false
        // Forward: from the header the first time, from every op of the loop after. Each
        // op is asked once a round (`seen`): a loop of nested `if`s would else be walked
        // once per path through them.
        var seen: List<Bool> = List<Bool>(il.ops.size(), false)
        var work: List<Int> = List<Int>()
        if (round == 1) {
            work.append(start)
        } else {
            var s: Int = start
            while (s < end && s < il.ops.size()) {
                if (inside[s]) {
                    work.append(s)
                }
                s++
            }
        }
        var w: Int = 0
        while (w < work.size()) {
            val at: Int = work[w]
            w++
            if (at < start || at >= end || seen[at]) {
                continue
            }
            seen[at] = true
            // A seed is already the loop's; what follows it is asked all the same.
            if (!inside[at]) {
                inside[at] = true
                grew = true
            }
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
        // Backward: from the jumps back to the header.
        work = List<Int>()
        if (header >= 0 && header < jumpers.size()) {
            for (j in jumpers[header]) {
                if (j > start && j < end) {
                    work.append(j)
                }
            }
        }
        w = 0
        while (w < work.size()) {
            val at: Int = work[w]
            w++
            if (at < start || at >= end || inside[at]) {
                continue
            }
            inside[at] = true
            grew = true
            if (at > 0 && ilOpFallsThrough(*il.ops[at - 1])) {
                work.append(at - 1)
            }
            val op: *IlOp = *il.ops[at]
            if (op.kind == IlOpKind.Label) {
                val label: Int = ilOperandAt(op.operands, 0)
                if (label >= 0 && label < jumpers.size()) {
                    for (j in jumpers[label]) {
                        work.append(j)
                    }
                }
            }
        }
        if (!grew) {
            break
        }
    }
    return inside
}

// The slot `self` names when the body keeps its frame in fields - `-1` when it does not.
fun ilSpanSelf(il: *IlBody, flattened: Bool): Int {
    if (!flattened) {
        return -1
    }
    var self: Int = -1
    var s: Int = 0
    while (s < il.vars.size()) {
        if (il.vars[s].name == "self" && il.vars[s].kind == IlVarKind.Argument) {
            self = s
        }
        s++
    }
    return self
}

// Whether a slot is a name the program wrote: a parameter's or a local's own.
fun ilSpanNamed(il: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val kind: IlVarKind = il.vars[slot].kind
    return kind == IlVarKind.Argument || kind == IlVarKind.Local
}

// The name the program wrote a slot as. The lowering gives a declaration that shares its
// name with one the body already met another - `_sm_<name>_<n>`, the counter after an
// underscore, a shape none of the names the compiler makes for itself has
// (`SimRenamer.shadowName`, SimplifyNames.kt) - and the tree read the body before that, by
// the program's names: a decision names the root as the program wrote it, and the `_sm_`
// refusal stays the template's and the receiver's.
fun ilSpanSourceName(name: Str): Str {
    // The receiver: `this` in the program, `self` in the frame (the reserved slot).
    if (name == "self") {
        return "this"
    }
    if (!name.startsWith("_sm_")) {
        return name
    }
    var last: Int = -1
    var i: Int = name.size() - 1
    while (i >= 5) {
        if (name[i] == '_') {
            last = i
            break
        }
        i--
    }
    if (last < 5) {
        return name
    }
    val counter: Opt<Int> = name.substr(last + 1, name.size() - last - 1).toInt()
    if (!counter.hasValue() || counter.value() < 2) {
        return name
    }
    return name.substr(4, last - 4)
}

// A named slot's name as the program wrote it.
fun ilSpanVarName(il: *IlBody, slot: Int): Str {
    return ilSpanSourceName(il.vars[slot].name)
}

// The name the program wrote a field of `self` as: a task's by its record, a machine's or a
// lambda's as the field is spelled - a name that collided with a machine's own members is
// emitted `_sm_f_`-prefixed (`yldFieldName`).
fun ilSpanStateName(body: *IlSpanBody, field: Str): Str {
    val named: *Str = body.stateNames.getPtr(field)
    if (named != null) {
        return *named
    }
    if (field.startsWith("_sm_f_")) {
        return field.substr(5, field.size() - 5)
    }
    return field
}

// Whether an op reads a field of `self`: its value (`GetField`), or its address (`FieldAddr`
// - the calls on a flattened body's value take a pointer to it). Either is the body's own
// variable, read as the program wrote it.
fun ilSpanIsStateRead(op: *IlOp): Bool {
    return op.kind == IlOpKind.GetField || op.kind == IlOpKind.FieldAddr
}

// The root an index op's base stands on at `at`: a named slot is itself, a temporary is what
// made it - the file-level variable it read, or the field of `self` it read in a flattened
// body. Anything else a temporary was made from - a member chain, a call's result - is not a
// plain name, and there is no root to weigh (`slot` -1, `field` "").
fun ilSpanRootOf(body: *IlSpanBody, at: Int, base: Int): IlSpanRoot {
    val il: *IlBody = body.il
    val none: IlSpanRoot = IlSpanRoot("", -1, "", -1, false, false, false)
    if (ilSpanNamed(il, base)) {
        val source: Str = ilSpanVarName(il, base)
        // A name the compiler made - a walk's span slot, a for-lowering's span - is the
        // compiler's own storage and no candidate: the program wrote no loop over it. (The
        // tree refuses such a root as "template, receiver or static"; where it meets one is a
        // nested loop's binding, which `ilSpanRoots` reads for the loop around it.)
        if (source.startsWith("_sm_")) {
            return none
        }
        return IlSpanRoot(source, base, "", base, false, false, false)
    }
    if (base < 0 || base >= il.vars.size()) {
        return none
    }
    val defAt: Int = ilForLastDef(il, base, at)
    if (defAt < 0) {
        return none
    }
    val def: *IlOp = *il.ops[defAt]
    if (def.kind == IlOpKind.GetStatic || def.kind == IlOpKind.GetStaticAddr) {
        val staticName: Str = ilPoolText(il, ilOperandAt(def.operands, 1))
        return IlSpanRoot(staticName, -1, "@", base, false, false, false)
    }
    if (ilSpanIsStateRead(def) && body.self >= 0 && ilOperandAt(def.operands, 1) == body.self) {
        val field: Str = ilPoolText(il, ilOperandAt(def.operands, 2))
        return IlSpanRoot(ilSpanStateName(body, field), -1, field, base, false, def.kind == IlOpKind.FieldAddr, false)
    }
    return none
}

// The roots of one loop, in the order its index ops first read them. An index op a loop
// nested in this one has rewritten (`rewritten`, the binding's number) reads that binding's
// span now, a name the compiler made: a root of its own, one per binding. The tree reads it
// the same way - it weighs the nested loop first, and the binding is then a local declared
// inside this one, refused as a template's.
fun ilSpanRoots(body: *IlSpanBody, loop: *IlSpanLoop, rewritten: *List<Int>): List<IlSpanRoot> {
    val il: *IlBody = body.il
    var roots: List<IlSpanRoot> = List<IlSpanRoot>()
    var at: Int = loop.headAt
    while (at < il.ops.size()) {
        if (loop.inside[at] && at < rewritten.size()) {
            val op: *IlOp = *il.ops[at]
            var base: Int = -1
            if (op.kind == IlOpKind.GetIndex || op.kind == IlOpKind.IndexAddr) {
                base = ilOperandAt(op.operands, 1)
            }
            if (op.kind == IlOpKind.SetIndex) {
                base = ilOperandAt(op.operands, 0)
            }
            if (base >= 0) {
                var root: IlSpanRoot = IlSpanRoot("", -1, "", -1, false, false, false)
                if (rewritten[at] > 0) {
                    root = IlSpanRoot("_sm_span" + rewritten[at].toString(), -1, "", -1, false, false, false)
                } else {
                    if (rewritten[at] == 0) {
                        root = ilSpanRootOf(body, at, base)
                    }
                }
                if (root.name != "") {
                    var found: Int = -1
                    var r: Int = 0
                    while (r < roots.size()) {
                        if (roots[r].name == root.name) {
                            found = r
                        }
                        r++
                    }
                    if (found < 0) {
                        roots.append(root)
                    } else {
                        if (root.slot != roots[found].slot || root.field != roots[found].field) {
                            var changed: IlSpanRoot = roots[found]
                            changed.shadowed = true
                            roots[found] = changed
                        }
                    }
                }
            }
            // A closure the loop builds: the names its body indexes are the loop's roots
            // too (`ilSpanClosureRoots`).
            if (op.kind == IlOpKind.CallCtor) {
                val inner: *IlBody = ilSpanClosureBody(body, op)
                if (inner != null) {
                    ilSpanClosureRoots(*inner, *roots)
                }
            }
        }
        at++
    }
    return roots
}

// The body of the closure a construction builds, or null: the lambda the extraction laid
// beside its record.
fun ilSpanClosureBody(body: *IlSpanBody, op: *IlOp): *IlBody {
    val closure: *IlClosure = ilSpanClosureOf(body.il, op, body.closures)
    if (closure == null) {
        return null
    }
    var k: Int = 0
    while (k < body.closures.size() && k < body.lambdas.size()) {
        if (body.closures[k].symbol == closure.symbol && body.closures[k].line == closure.line) {
            return *body.lambdas[k]
        }
        k++
    }
    return null
}

// The plain names a closure's body indexes: its captures (fields of its `self`), its own
// parameters and locals - the names the tree's collector reads under the lambda.
fun ilSpanClosureIndexNames(inner: *IlBody): List<Str> {
    val names: List<Str> = List<Str>()
    val self: Int = ilSpanSelf(inner, true)
    var at: Int = 0
    while (at < inner.ops.size()) {
        val op: *IlOp = *inner.ops[at]
        var base: Int = -1
        if (op.kind == IlOpKind.GetIndex || op.kind == IlOpKind.IndexAddr) {
            base = ilOperandAt(op.operands, 1)
        }
        if (op.kind == IlOpKind.SetIndex) {
            base = ilOperandAt(op.operands, 0)
        }
        var name: Str = ""
        if (base >= 0 && base < inner.vars.size()) {
            if (ilSpanNamed(inner, base)) {
                name = ilSpanVarName(inner, base)
            } else {
                val defAt: Int = ilForLastDef(inner, base, at)
                if (defAt >= 0) {
                    val def: *IlOp = *inner.ops[defAt]
                    if (def.kind == IlOpKind.GetField && self >= 0 && ilOperandAt(def.operands, 1) == self) {
                        name = ilPoolText(inner, ilOperandAt(def.operands, 2))
                    }
                }
            }
        }
        if (name != "" && !name.startsWith("_sm_") && !names.contains(name)) {
            names.append(name)
        }
        at++
    }
    return names
}

// The names a closure's body indexes, added to a loop's roots where the loop's own body has
// not made them ones already (what it decides of those stands: the closure is an escape for
// the name there, `ilSpanEscapes`).
fun ilSpanClosureRoots(inner: *IlBody, roots: *List<IlSpanRoot>): Unit {
    for (name in ilSpanClosureIndexNames(*inner)) {
        var found: Bool = false
        for (*root in roots) {
            if (root.name == name) {
                found = true
            }
        }
        if (!found) {
            roots.append(IlSpanRoot(name, -1, "", -1, false, false, true))
        }
    }
}

// ---- the names under a slot --------------------------------------------------------

// Whether the name `name` stands anywhere under what `slot` holds at `before` - the tree's
// `bpNameUnder` on the form. A named slot is its own name; a field of `self` is the name it
// was written as; a temporary is the op that defined it last before `before`, read through
// its sources.
fun ilSpanNamesUnder(body: *IlSpanBody, before: Int, slot: Int, name: Str, depth: Int): Bool {
    val il: *IlBody = body.il
    if (slot < 0 || slot >= il.vars.size() || depth > 8) {
        return false
    }
    if (ilSpanNamed(il, slot)) {
        return ilSpanVarName(il, slot) == name
    }
    val defAt: Int = ilForLastDef(il, slot, before)
    if (defAt < 0) {
        return false
    }
    val op: *IlOp = *il.ops[defAt]
    if (op.kind == IlOpKind.GetStatic || op.kind == IlOpKind.GetStaticAddr) {
        return ilPoolText(il, ilOperandAt(op.operands, 1)) == name
    }
    if (ilSpanIsStateRead(op) && body.self >= 0 && ilOperandAt(op.operands, 1) == body.self) {
        return ilSpanStateName(body, ilPoolText(il, ilOperandAt(op.operands, 2))) == name
    }
    val writes: Bool = ilWritesDestination(op.kind)
    var j: Int = 0
    while (j < op.operands.size()) {
        val operand: Int = op.operands[j]
        val operandKind: IlOperandKind = ilOperandKind(op, j)
        if (operand >= 0 && !(writes && j == 0)
            && (operandKind == IlOperandKind.Var || operandKind == IlOperandKind.Value)
        ) {
            if (ilSpanNamesUnder(body, defAt, operand, name, depth + 1)) {
                return true
            }
        }
        j++
    }
    return false
}

// Whether the operand is the root itself: the root's slot, or the field of `self` a
// temporary read it through.
fun ilSpanIsRoot(body: *IlSpanBody, at: Int, operand: Int, root: *IlSpanRoot): Bool {
    val il: *IlBody = body.il
    if (root.slot >= 0) {
        return operand == root.slot
    }
    if (root.field == "" || root.field == "@" || operand < 0 || operand >= il.vars.size()) {
        return false
    }
    val defAt: Int = ilForLastDef(il, operand, at)
    if (defAt < 0) {
        return false
    }
    val def: *IlOp = *il.ops[defAt]
    if (!ilSpanIsStateRead(def) || ilOperandAt(def.operands, 1) != body.self) {
        return false
    }
    return ilPoolText(il, ilOperandAt(def.operands, 2)) == root.field
}

// The first op after `at` that reads `slot`, -1 when none does before another op defines
// it. A temporary's reader is not always the next op: a method call on an element computes
// the receiver's address first and its arguments after (`table[index].xorWith(crc.shr(8))`).
fun ilSpanNextRead(il: *IlBody, at: Int, slot: Int): Int {
    var j: Int = at + 1
    while (j < il.ops.size()) {
        val op: *IlOp = *il.ops[j]
        if (ilOpReadsSlot(il, op, slot)) {
            return j
        }
        if (ilOpDefines(il, op, slot)) {
            return -1
        }
        j++
    }
    return -1
}

// The op that uses a temporary's value and the slot it reads it in: the temporary itself,
// or the last of the temporaries it was copied into on its way (an argument's place is made
// in one and passed in another: `xmlEscape(texts[t])`). A copy into a slot the program
// wrote is the use: the value is kept there. `at` -1 when nothing uses it.
data class IlSpanUse(var at: Int, var slot: Int)

fun ilSpanTempUse(il: *IlBody, at: Int, slot: Int, depth: Int): IlSpanUse {
    val none: IlSpanUse = IlSpanUse(-1, -1)
    if (depth > 8) {
        return none
    }
    val readAt: Int = ilSpanNextRead(il, at, slot)
    if (readAt < 0) {
        return none
    }
    val op: *IlOp = *il.ops[readAt]
    if (op.kind == IlOpKind.SetVar && ilOperandAt(op.operands, 1) == slot) {
        val copied: Int = ilOperandAt(op.operands, 0)
        if (copied >= 0 && !ilSpanNamed(il, copied)) {
            return ilSpanTempUse(il, readAt, copied, depth + 1)
        }
    }
    return IlSpanUse(readAt, slot)
}

// Whether the op at `at` is an index op reading `root`.
fun ilSpanOpReadsRoot(body: *IlSpanBody, at: Int, root: *IlSpanRoot): Bool {
    val op: *IlOp = *body.il.ops[at]
    var base: Int = -1
    if (op.kind == IlOpKind.GetIndex || op.kind == IlOpKind.IndexAddr) {
        base = ilOperandAt(op.operands, 1)
    }
    if (op.kind == IlOpKind.SetIndex) {
        base = ilOperandAt(op.operands, 0)
    }
    if (base < 0) {
        return false
    }
    return ilSpanIsRoot(body, at, base, root)
}

// The root a chain of member links ends in - `box.parts.depth`, read through the temporaries
// the links were made in - or none (`name` "") when the chain meets something else first: an
// index link (`c[i].f`, an element write), a call's result, a literal.
fun ilSpanChainRoot(body: *IlSpanBody, before: Int, slot: Int, depth: Int): IlSpanRoot {
    val il: *IlBody = body.il
    val none: IlSpanRoot = IlSpanRoot("", -1, "", -1, false, false, false)
    if (slot < 0 || slot >= il.vars.size() || depth > 16) {
        return none
    }
    if (ilSpanNamed(il, slot)) {
        return IlSpanRoot(ilSpanVarName(il, slot), slot, "", slot, false, false, false)
    }
    val defAt: Int = ilForLastDef(il, slot, before)
    if (defAt < 0) {
        return none
    }
    val op: *IlOp = *il.ops[defAt]
    if (ilSpanIsStateRead(op) && body.self >= 0 && ilOperandAt(op.operands, 1) == body.self) {
        val field: Str = ilPoolText(il, ilOperandAt(op.operands, 2))
        return IlSpanRoot(ilSpanStateName(body, field), -1, field, slot, false, op.kind == IlOpKind.FieldAddr, false)
    }
    if (op.kind == IlOpKind.GetField || op.kind == IlOpKind.FieldAddr) {
        return ilSpanChainRoot(body, defAt, ilOperandAt(op.operands, 1), depth + 1)
    }
    return none
}

// Whether two roots are one variable.
fun ilSpanSameRoot(a: *IlSpanRoot, b: *IlSpanRoot): Bool {
    return a.slot == b.slot && a.field == b.field && a.name != ""
}

// ---- calls ------------------------------------------------------------------------

// The method record a call names, or null. An operator a declaration resolved is not
// weighed as a call: the tree reads `ExprCall` nodes only (`bpSpanWalk`,
// `semaSpanImmobile`), and an operator's syntax is not one - a `Str`'s `+` carries a `plus`
// record here, and is no growing call there.
fun ilSpanMethodOf(il: *IlBody, op: *IlOp): *IlMethod {
    return ilMethodOf(il, op)
}

// The operand a call's arguments start at: after the destination and the record.
fun ilSpanArgBase(kind: IlOpKind): Int {
    if (kind == IlOpKind.CallVoid || kind == IlOpKind.CallIndirectVoid) {
        return 1
    }
    return 2
}

// Whether an op is a call the stability proof weighs: the four call forms, a construction,
// and the span conversion (`SpanOf` is laid out as a call and borrows its argument: the
// for-lowering's `for (j in jumpers[label])` is `spanOf(jumpers[label])`).
fun ilSpanIsCall(op: *IlOp): Bool {
    val kind: IlOpKind = op.kind
    return kind == IlOpKind.Call || kind == IlOpKind.CallVoid || kind == IlOpKind.CallCtor
        || kind == IlOpKind.CallIndirect || kind == IlOpKind.CallIndirectVoid
        || kind == IlOpKind.SpanOf
}

// Whether a callee may be given an address it could keep: proved to write nothing, a
// construction, a machine's step. The tree refuses an explicit `&` before it asks
// (`ExprRef` is an escape) and lets an implicit conversion through to the call's own rule;
// the form cannot tell the two apart, so it asks this of the callee.
fun ilSpanKeepsNothing(body: *IlSpanBody, op: *IlOp): Bool {
    if (op.kind == IlOpKind.CallCtor) {
        return true
    }
    val method: *IlMethod = ilSpanMethodOf(body.il, op)
    if (method == null) {
        return false
    }
    if (method.surface == IlCallSurface.ArmBuilder || method.surface == IlCallSurface.MachineStep) {
        return true
    }
    if (method.kind == IlMethodKind.Constructor) {
        return true
    }
    if (method.kind == IlMethodKind.Function
        && (bpKnownTypes.has(method.name) || bpBuiltinType(method.name))
    ) {
        return true
    }
    return bpCallTrusted(method.name, *bpTrustedNames)
}

// Whether a call in the loop may move the root's buffer - the tree's rule (`bpSpanWalk`),
// its tables and their order. Safe when the callee is a construction, a machine's step,
// trusted, a `mutates` callee on another named receiver, or - a callee with a write
// signature, or one the task lowering placed as its own callee is (`tskCalleeWrites`) - when
// no slot it writes holds the root.
fun ilSpanCallSafe(body: *IlSpanBody, at: Int, op: *IlOp, root: *IlSpanRoot): Bool {
    val il: *IlBody = body.il
    val kind: IlOpKind = op.kind
    if (kind == IlOpKind.CallCtor) {
        return true
    }
    if (kind == IlOpKind.CallIndirect || kind == IlOpKind.CallIndirectVoid) {
        // A callable's: no table names it, and what it runs is not in this body.
        return false
    }
    val method: *IlMethod = ilSpanMethodOf(il, op)
    if (method == null) {
        return false
    }
    if (ilSpanKeepsNothing(body, op)) {
        return true
    }
    val name: Str = method.name
    val member: Bool = method.kind == IlMethodKind.Method
    val base: Int = ilSpanArgBase(kind)
    if (bpMutatesNames.has(name) && member) {
        val receiver: Int = ilOperandAt(op.operands, base)
        if (ilSpanNamed(il, receiver) && ilSpanVarName(il, receiver) != root.name) {
            return true
        }
    }
    var signature: Str = ""
    val proved: *Str = bpWritesNames.getPtr(name)
    if (proved != null) {
        signature = *proved
    } else {
        val placed: *Str = tskCalleeWrites.getPtr(name)
        if (placed == null) {
            return false
        }
        signature = *placed
    }
    if (signature.isEmpty()) {
        return true
    }
    var rootSafe: Bool = true
    for (posText in signature.split(",")) {
        val parsed: Opt<Int> = posText.trim().toInt()
        if (!parsed.hasValue()) {
            rootSafe = false
            break
        }
        val pos: Int = parsed.value()
        if (pos < 0) {
            rootSafe = false
            break
        }
        var argAt: Int = pos
        if (member && pos > 0) {
            argAt = pos - 1
        }
        if (base + argAt >= op.operands.size()) {
            rootSafe = false
            break
        }
        val slot: Int = ilOperandAt(op.operands, base + argAt)
        if (slot >= 0 && ilSpanNamesUnder(body, at, slot, root.name, 0)) {
            rootSafe = false
            break
        }
    }
    return rootSafe
}

// ---- stability --------------------------------------------------------------------

// Whether the loop makes the root anew: a definition of it inside the loop - an assignment,
// a declaration the body makes (the `for` template's element, written by the machine's
// step), a second slot of its name.
fun ilSpanRebindsRoot(body: *IlSpanBody, loop: *IlSpanLoop, root: *IlSpanRoot): Bool {
    val il: *IlBody = body.il
    if (root.shadowed) {
        return true
    }
    // Every slot the program gave the root's name: the root's own, and any the body
    // declared under it (the renaming tells them apart, the tree did not).
    var named: List<Int> = List<Int>()
    if (root.slot >= 0) {
        var s: Int = 0
        while (s < il.vars.size()) {
            if (ilSpanNamed(il, s) && ilSpanVarName(il, s) == root.name) {
                named.append(s)
            }
            s++
        }
    }
    var at: Int = loop.headAt
    while (at < il.ops.size()) {
        if (loop.inside[at]) {
            val op: *IlOp = *il.ops[at]
            if (root.slot >= 0) {
                var n: Int = 0
                var rebound: Bool = false
                while (n < named.size() && !rebound) {
                    val slot: Int = named[n]
                if (ilOpDefines(il, op, slot)
                    || ((op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit)
                        && ilOperandAt(op.operands, 0) == slot)
                ) {
                    rebound = true
                }
                    n++
                }
                if (rebound) {
                    return true
                }
            } else {
                if (root.field != "@" && op.kind == IlOpKind.SetField
                    && ilOperandAt(op.operands, 0) == body.self
                    && ilPoolText(il, ilOperandAt(op.operands, 1)) == root.field
                ) {
                    return true
                }
            }
        }
        at++
    }
    return false
}

// The closure a construction builds, or null when the type is not one of the unit's.
fun ilSpanClosureOf(il: *IlBody, op: *IlOp, closures: *List<IlClosure>): *IlClosure {
    val typeAt: Int = ilOperandAt(op.operands, 1)
    if (typeAt < 0 || typeAt >= il.types.size()) {
        return null
    }
    for (*closure in closures) {
        if (closure.symbol == il.types[typeAt]) {
            return closure
        }
    }
    return null
}

// Whether a call takes `slot`: its receiver, or one of its arguments.
fun ilSpanHolds(call: *IlOp, slot: Int): Bool {
    if (slot < 0) {
        return false
    }
    var j: Int = ilSpanArgBase(call.kind)
    while (j < call.operands.size()) {
        if (call.operands[j] == slot) {
            return true
        }
        j++
    }
    return false
}

// Whether a value is bound to a name the program wrote: the slot itself, or the temporary
// the op made, copied into one by the op that reads it (`SetVar name, t`).
fun ilSpanBoundToName(il: *IlBody, at: Int, slot: Int): Bool {
    if (slot < 0) {
        return false
    }
    if (ilSpanNamed(il, slot)) {
        return true
    }
    val use: IlSpanUse = ilSpanTempUse(il, at, slot, 0)
    if (use.at < 0) {
        return false
    }
    val reader: *IlOp = *il.ops[use.at]
    return reader.kind == IlOpKind.SetVar && ilOperandAt(reader.operands, 1) == use.slot
        && ilSpanNamed(il, ilOperandAt(reader.operands, 0))
}

// Whether an op takes an address the root stands under and keeps it - into a named slot, or
// into a temporary nothing hands to a call. An address handed to a call is that call's
// question (`ilSpanCallSafe`): a value argument converted to a pointer parameter is this
// address (`f(c)` for `f(xs: *List<Int>)`), and the tree's rule asks the callee's written
// positions of it, not the `&` it never wrote. An element's address (`IndexAddr`) is always
// a call's - the receiver of the element's own methods (`c[i].toString()`), or an argument
// - or, kept in a slot, the place rule's question (`ilSpanPlaceRead`).
fun ilSpanEscapes(body: *IlSpanBody, at: Int, op: *IlOp, root: *IlSpanRoot): Bool {
    val il: *IlBody = body.il
    val kind: IlOpKind = op.kind
    if (kind == IlOpKind.CallCtor) {
        val closure: *IlClosure = ilSpanClosureOf(il, op, body.closures)
        if (closure != null) {
            // The tree's walk does not enter the lambda: the lambda is an escape for any
            // name read under it, a capture or a parameter of its own spelled alike.
            if (closure.captures.contains(root.name)) {
                return true
            }
            val inner: *IlBody = ilSpanClosureBody(body, op)
            return inner != null && ilSpanClosureIndexNames(*inner).contains(root.name)
        }
        return false
    }
    if (kind == IlOpKind.IndexAddr) {
        return false
    }
    // A field's address (`FieldAddr`) is never the program's `&`: `&c[i].field` boxes the
    // field's value. It is the lowering's own - the place of a chain read on (`c[i].field[0]
    // = v`, `c[i].field.append(x)`), the receiver a method takes by reference, or the place
    // promotion's binding (`val name: Str = c[i].field`, `*(place)` in the tree, the place
    // rule's question in `ilSpanPlaceRead`).
    if (kind != IlOpKind.Addr && kind != IlOpKind.Box) {
        return false
    }
    val kept: Int = ilOperandAt(op.operands, 0)
    // A temporary handed to a call is that call's - a construction's too, which copies its
    // arguments (`Res<Str>.err("…" + digits + "…")`); a slot keeps it whatever reads it later.
    if (!ilSpanNamed(il, kept) && kept >= 0 && ilSpanHandedToCall(il, at, kept, 0)) {
        return false
    }
    return ilSpanNamesUnder(body, at, ilOperandAt(op.operands, 1), root.name, 0)
}

// The first op after `at` that mentions `slot` in any operand - one it reads, or one a
// callee writes through (a `mutates` method's receiver is an out operand) - or that defines
// it anew; -1 when none does.
fun ilSpanNextMention(il: *IlBody, at: Int, slot: Int): Int {
    var j: Int = at + 1
    while (j < il.ops.size()) {
        val op: *IlOp = *il.ops[j]
        var m: Int = 0
        while (m < op.operands.size()) {
            val kind: IlOperandKind = ilOperandKind(op, m)
            if (op.operands[m] == slot && (kind == IlOperandKind.Var || kind == IlOperandKind.Value)) {
                return j
            }
            m++
        }
        j++
    }
    return -1
}

// Whether a temporary is handed to a call - as an argument, or as the receiver a callee
// writes through - following the copies into other temporaries on its way.
fun ilSpanHandedToCall(il: *IlBody, at: Int, slot: Int, depth: Int): Bool {
    if (depth > 8) {
        return false
    }
    val j: Int = ilSpanNextMention(il, at, slot)
    if (j < 0) {
        return false
    }
    val op: *IlOp = *il.ops[j]
    if (op.kind == IlOpKind.SetVar && ilOperandAt(op.operands, 1) == slot) {
        val copied: Int = ilOperandAt(op.operands, 0)
        if (copied >= 0 && !ilSpanNamed(il, copied)) {
            return ilSpanHandedToCall(il, j, copied, depth + 1)
        }
    }
    return ilSpanIsCall(op) && ilSpanHolds(op, slot)
}

// The tree's stability fact of the loop (`bpSpanWalk`): a rebind, an escape, or a call the
// tables do not place - in that order, the reason each would give.
fun ilSpanUnstable(
    body: *IlSpanBody, loop: *IlSpanLoop, root: *IlSpanRoot
): Bool {
    val il: *IlBody = body.il
    if (ilSpanRebindsRoot(body, loop, root)) {
        return true
    }
    var at: Int = loop.headAt
    while (at < il.ops.size()) {
        if (loop.inside[at]) {
            val op: *IlOp = *il.ops[at]
            // A field of the root written (`box.parts = ...`): the chain of member links
            // ends in the root, and no index link is in it.
            if (op.kind == IlOpKind.SetField) {
                val bottom: IlSpanRoot = ilSpanChainRoot(body, at, ilOperandAt(op.operands, 0), 0)
                if (ilSpanSameRoot(*bottom, root)) {
                    return true
                }
            }
            if (ilSpanEscapes(body, at, op, root)) {
                return true
            }
            if (ilSpanIsCall(op) && !ilSpanCallSafe(body, at, op, root)) {
                return true
            }
        }
        at++
    }
    return false
}

// Whether an index read of the root sits in a place context (`semaSpanPlaceContext` on the
// form): its address kept - into a slot, or in a temporary nothing reads as a field's place -
// or its value dereferenced.
fun ilSpanPlaceRead(body: *IlSpanBody, loop: *IlSpanLoop, root: *IlSpanRoot): Bool {
    val il: *IlBody = body.il
    var at: Int = loop.headAt
    while (at < il.ops.size()) {
        if (loop.inside[at]) {
            val op: *IlOp = *il.ops[at]
            val kind: IlOpKind = op.kind
            if (kind == IlOpKind.GetIndex || kind == IlOpKind.IndexAddr) {
                if (ilSpanIsRoot(body, at, ilOperandAt(op.operands, 1), root)) {
                    val value: Int = ilOperandAt(op.operands, 0)
                    // The op that uses the value decides what it is, and reads it in the
                    // slot it was last copied into.
                    val use: IlSpanUse = ilSpanTempUse(il, at, value, 0)
                    val readAt: Int = use.at
                    if (readAt >= 0) {
                        val next: *IlOp = *il.ops[readAt]
                        val nextKind: IlOpKind = next.kind
                        val used: Int = use.slot
                        if (kind == IlOpKind.GetIndex) {
                            // The element read into a name the program wrote (`var loop =
                            // loops[i]`) is a copy, and the expression is over: what the
                            // name is put to later - a deref of the variable, a store into
                            // it - is not a place the read stands in. The tree reads the
                            // declaration as a statement of its own.
                            if (ilSpanNamed(il, value)) {
                                at++
                                continue
                            }
                            // `*c[i]`: the value is a pointer and is loaded through, or
                            // stored through. The address of the value is not that: an
                            // element read by value is a copy (`jumpers[label]` handed to a
                            // call as `*List`), and the tree derefs no copy.
                            val sourceAt: Int = ilOperandAt(next.operands, 1)
                            if (nextKind == IlOpKind.Deref && sourceAt == used) {
                                return true
                            }
                            if (nextKind == IlOpKind.Store && ilOperandAt(next.operands, 0) == used) {
                                return true
                            }
                        } else {
                            if (ilSpanNamed(il, used)) {
                                return true
                            }
                            // A field's place (`c[i].f = v`, `c[i].f` read), or the receiver or
                            // an argument of a call - `c[i].toString()`, `f(c[i])` for a `*T`
                            // parameter: the call's own rule weighs the latter.
                            val placeAt: Int = ilOperandAt(next.operands, 1)
                            val place: Bool = nextKind == IlOpKind.GetField || nextKind == IlOpKind.FieldAddr
                            val handed: Bool = ilSpanIsCall(next) && ilSpanHolds(next, used)
                            // The element's own element (`c[i][j]`): the outer read's address
                            // is the inner read's base. The body is read as extracted, where
                            // the reuse has not yet made one address of two reads, so the
                            // base is a temporary of its own.
                            val nested: Bool = (nextKind == IlOpKind.GetIndex || nextKind == IlOpKind.IndexAddr)
                                && placeAt == used
                            // A field's address bound to a name: the place promotion's
                            // declaration (`val name: Str = c[i].field`), a deref of the index
                            // in the tree.
                            var promoted: Bool = false
                            if (place && placeAt == used && nextKind == IlOpKind.FieldAddr) {
                                promoted = ilSpanBoundToName(il, use.at, ilOperandAt(next.operands, 0))
                            }
                            if (promoted) {
                                return true
                            }
                            if (!nested && !(place && placeAt == used) && !handed
                                && !(nextKind == IlOpKind.SetField && ilOperandAt(next.operands, 0) == used)
                            ) {
                                return true
                            }
                        }
                    }
                }
            }
        }
        at++
    }
    return false
}

// The tree's immobility of the loop (`semaSpanImmobile`): no write through a deref, no call
// of a name in the grows closure - whatever receiver it is on.
fun ilSpanImmobile(body: *IlSpanBody, loop: *IlSpanLoop): Bool {
    val il: *IlBody = body.il
    var at: Int = loop.headAt
    while (at < il.ops.size()) {
        if (loop.inside[at]) {
            val op: *IlOp = *il.ops[at]
            if (op.kind == IlOpKind.Store) {
                return false
            }
            if (op.kind == IlOpKind.CallIndirect || op.kind == IlOpKind.CallIndirectVoid) {
                // The callable's name is what the tree reads.
                val callee: Int = ilOperandAt(op.operands, ilSpanArgBase(op.kind) - 1)
                if (ilSpanNamed(il, callee) && bpGrowsNames.has(il.vars[callee].name)) {
                    return false
                }
            } else {
                if (ilSpanIsCall(op)) {
                    val method: *IlMethod = ilSpanMethodOf(il, op)
                    if (method != null && bpGrowsNames.has(method.name)) {
                        return false
                    }
                }
            }
        }
        at++
    }
    return true
}

// Whether the loop is a generator's yielding one: it stores a resume point in the branch
// field (0 or more; -1 is the machine's end). The tree leaves such a loop to the machine
// pass - nothing, and no trace.
fun ilSpanYields(body: *IlSpanBody, loop: *IlSpanLoop): Bool {
    val il: *IlBody = body.il
    if (body.self < 0) {
        return false
    }
    var at: Int = loop.headAt
    while (at < il.ops.size()) {
        if (loop.inside[at]) {
            val op: *IlOp = *il.ops[at]
            if (op.kind == IlOpKind.SetField && ilOperandAt(op.operands, 0) == body.self
                && ilPoolText(il, ilOperandAt(op.operands, 1)) == yldBranchField()
            ) {
                val stored: Int = ilOperandAt(op.operands, 2)
                if (stored >= 0) {
                    return true
                }
                val text: Str = ilPoolText(il, -1 - stored)
                val parsed: Opt<Int> = text.toInt()
                if (!parsed.hasValue() || parsed.value() >= 0) {
                    return true
                }
            }
        }
        at++
    }
    return false
}

// ---- types ------------------------------------------------------------------------

// The conversion that borrows the root's type - `spanConversion` on the form: through a
// pointer or a reference to the outer type. A `List` takes `spanOf`, an `Array`
// `spanOfArray`, a `Str` `spanOfStr`; anything else has no span view.
fun ilSpanConversion(typeNode: AstXmlNode): Str {
    var node: AstXmlNode = typeNode
    var guard: Int = 0
    while (guard < 8) {
        guard++
        val kind: AstNodeCategory = xmlKind(node)
        if (kind != AstNodeCategory.TypePointer && kind != AstNodeCategory.TypeReference) {
            break
        }
        val inner: AstXmlNode = xmlChild(node, AstNodeKind.Inner)
        if (xmlIsEmpty(inner)) {
            break
        }
        node = inner
    }
    val kind: AstNodeCategory = xmlKind(node)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return ""
    }
    val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
    if (name == "List") {
        return "spanOf"
    }
    if (name == "Array") {
        return "spanOfArray"
    }
    if (name == "Str") {
        return "spanOfStr"
    }
    return ""
}

// The root's type: its slot's, or the type of the temporary the first index op read a
// field or a static through.
fun ilSpanRootType(body: *IlSpanBody, root: *IlSpanRoot): AstXmlNode {
    if (root.typeSlot < 0) {
        return xmlEmptyNode()
    }
    return ilVarType(body.il, root.typeSlot)
}

// ---- the decision -----------------------------------------------------------------

// One root of one loop weighed, as the tree weighs it (`Analyzer.hoistSpanAt`), refusal for
// refusal and in its order.
fun ilSpanDecide(
    body: *IlSpanBody, loop: *IlSpanLoop, root: *IlSpanRoot
): IlSpanDecision {
    // A name the compiler made, the receiver (`this` in the program, `self` in the form -
    // the frame's reserved slot for it), or a file-level variable.
    if (root.field == "@" || root.name.startsWith("_sm_") || root.name == "this"
        || bpStaticNames.has(root.name)
    ) {
        return IlSpanDecision("template, receiver or static", false, "")
    }
    // A name only a closure the loop builds indexes: the lambda is an escape for every name
    // under it (`bpSpanWalk`).
    if (root.closure) {
        return IlSpanDecision("storage not stable in the loop", false, "")
    }
    if (ilSpanUnstable(body, loop, root)) {
        return IlSpanDecision("storage not stable in the loop", false, "")
    }
    if (ilSpanPlaceRead(body, loop, root)) {
        return IlSpanDecision("index read under a deref", false, "")
    }
    var typeNode: AstXmlNode = ilSpanRootType(body, root)
    if (root.address) {
        // The form's pointer, not the program's: the variable's type is one pointer in.
        typeNode = xmlChild(typeNode, AstNodeKind.Inner)
    }
    if (xmlIsEmpty(typeNode)) {
        return IlSpanDecision("type unknown", false, "")
    }
    val conversion: Str = ilSpanConversion(typeNode)
    if (conversion == "") {
        return IlSpanDecision("no span view", false, "")
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    val pointerRoot: Bool = kind == AstNodeCategory.TypePointer
        || kind == AstNodeCategory.TypeReference
    if (pointerRoot && !ilSpanImmobile(body, loop)) {
        return IlSpanDecision("pointer root: loop not immobile (grows call or deref write)", true, conversion)
    }
    return IlSpanDecision("", false, conversion)
}

// ---- the pass ---------------------------------------------------------------------

// The binding's slot, as the tree spells it: `_sm_span<n>`, numbered in the body.
fun ilSpanSlotText(bound: Int): Str {
    return "_sm_span" + bound.toString()
}

// One decision, traced (`--diagnostics spanhoist`) in the tree's three shapes, with the
// line: `hoistSpan refuse <root>: <reason> file=<f> line=<n>`,
// `hoistSpan <root> -> <conversion> bound <slot> file=<f> line=<n>`, and
// `hoistSpan <root> -> <conversion> file=<f> line=<n>`.
fun ilSpanTrace(il: *IlBody, line: Int, text: Str): Unit {
    if (diagOn("spanhoist")) {
        val fileDiag: Str = il.file
        diagTrace("spanhoist", `hoistSpan @text file=@fileDiag line=@line`)
    }
}

// One body: each loop found, each root weighed. Nothing is rewritten yet - the pass finds,
// classifies and traces; its trace against the tree's is what the tree's deletion waits for.
//
// The loops are weighed innermost first, as the tree weighs them (it weighs a nested body
// while the scope around it is still up). What a loop decides of a root is marked on the
// index ops of that root inside it (`rewritten`): a binding or the declaration-free rewrite
// takes them, and the loop around then reads them as the binding's own span - so a loop
// nested in another is weighed on what the inner ones left, which is the tree's order too.
fun ilSpanHoistBody(body: IlSpanBody): Unit {
    val il: *IlBody = body.il
    val loops: List<IlSpanLoop> = ilSpanLoops(il)
    if (loops.size() == 0) {
        return
    }
    var rewritten: List<Int> = List<Int>(il.ops.size(), 0)
    var bound: Int = 0
    // Innermost first: a loop's header stands after the header of every loop around it.
    var i: Int = loops.size() - 1
    while (i >= 0) {
        val loop: *IlSpanLoop = *loops[i]
        if (!ilSpanYields(*body, loop)) {
            val roots: List<IlSpanRoot> = ilSpanRoots(*body, loop, *rewritten)
            var r: Int = 0
            while (r < roots.size()) {
                val root: *IlSpanRoot = *roots[r]
                val decision: IlSpanDecision = ilSpanDecide(*body, loop, root)
                val line: Int = loop.line
                if (decision.refuse != "") {
                    ilSpanTrace(il, line, "refuse " + root.name + ": " + decision.refuse)
                }
                if (decision.refuse == "" || decision.fallback) {
                    var taken: Int = -1
                    if (decision.fallback) {
                        ilSpanTrace(il, line, root.name + " -> " + decision.conversion)
                    } else {
                        bound++
                        taken = bound
                        ilSpanTrace(
                            il, line, root.name + " -> " + decision.conversion + " bound " + ilSpanSlotText(bound)
                        )
                    }
                    // A binding takes the root's index ops, and the loop around reads them as
                    // the binding's own span (`taken`, its number); the declaration-free
                    // rewrite rewrites them in place, and leaves the loop around nothing of
                    // the root (-1).
                    var at: Int = loop.headAt
                    while (at < il.ops.size() && at < rewritten.size()) {
                        if (loop.inside[at] && rewritten[at] == 0 && ilSpanOpReadsRoot(*body, at, root)) {
                            rewritten[at] = taken
                        }
                        at++
                    }
                }
                r++
            }
        }
        i--
    }
}

// `--span-hoist` over one function's bodies: its own, and its lambdas' (a lambda keeps its
// captures in fields of its `self`, as a machine does).
fun ilSpanHoistUnit(unit: *IlUnit, info: *IlFunction): Unit {
    // `--no-borrow` turns the binding off, as it turns the tree's off with the rest.
    if (bpNoBorrow()) {
        return
    }
    // `--diagnostics spandump`: each unit as this pass reads it - as extracted, before the
    // concat fusion, the reference promotion and the pure-call reuse - where
    // `--showLinearRepresentation` shows it after them (impl_specs/linear-il.md).
    if (diagOn("spandump")) {
        val text: Str = printIlUnit(*unit)
        // `eprintln` adds a newline the dump already ends with: drop that byte.
        if (text.size() > 0) {
            eprintln(text.substr(0, text.size() - 1))
        }
    }
    // Nothing is rewritten yet: with the trace's topic off there is nothing else to do.
    if (!diagOn("spanhoist")) {
        return
    }
    // A lambda's, a machine's method's and a task's record has no declaration; a class
    // method's has, and its `this.<field>` is a member chain, not a variable.
    val flattened: Bool = xmlIsEmpty(info.decl)
    val own: IlSpanBody = IlSpanBody(
        *unit.body, ilSpanSelf(*unit.body, flattened), info.stateNames, *unit.lambdas, *unit.closures
    )
    ilSpanHoistBody(own)
    for (*lambda in unit.lambdas) {
        val inner: IlSpanBody = IlSpanBody(
            *lambda, ilSpanSelf(*lambda, true), info.stateNames, *unit.lambdas, *unit.closures
        )
        ilSpanHoistBody(inner)
    }
}
