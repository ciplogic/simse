// SpanHoistIl.kt
//
// The span binding, made on the linear form. A `while` loop whose condition or body reads
// `c[i]` with a plain-name `c` - a parameter, a local, a file-level variable, a flattened
// body's field - may read one span bound before the loop instead of the container at each
// access (impl_specs/for-walk.md, "The span binding"). The loop is found by its back edge
// and the root by its index ops; the proof was the tree-level pass's own
// (`Analyzer.hoistSpanAt`, src/sema/SemaCall.kt, with its stability `bpSpanWalk`,
// src/parser/BorrowParams.kt), read off the ops, refusal for refusal and in its order, and
// the two traces were compared as sets before that pass was deleted - the same on 217 of the
// 218 corpus cases, `span-shapes` in the family on record. The names the comments below give
// for the tree's rules are that pass's, kept as the rules' origins.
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
// The rewrite (`ilSpanApply`) takes what the tree's does, an element read whole in an
// expression (`ilSpanReadTaken`, which says of the one read the tree takes and the form
// keeps), and one thing more: a place, an element's address (`IndexAddr`). The tree keeps
// every place on the container, because by the spec a span's index is the getter's value; the
// emitter spells a span's index through its pointer, an lvalue whose address is the element's
// own, so the place goes through the span (impl_specs/for-walk.md, "A place goes through the
// span"). An argument's read and a write stay on the container. A loop with nothing to take
// binds nothing, and its number is spent as the tree's is. What it makes:
//
// - a fresh local typed as the conversion's answer - `Span<T>` for a `List<T>` or an
//   `Array<T>`, `Span<Char>` for a `Str` (the tree types that one through its alias,
//   `StrView`, which the emitter reads as no span: its read is the operator's call, and the
//   form's goes through the pointer) - declared at the loop's line among the hoisted
//   declarations, and the conversion before the header label, over what the root is: the
//   slot for a pointer root, its address for a value, read through for a counted reference,
//   the field of `self` in a flattened body;
// - each taken op's operator record: the `get` the span's type declares, where the
//   extraction's named the container's;
// - a header that is the join label of an `if` before the loop - entered by a jump, which
//   would skip the conversion - split: the conversion after the label, a label of its own
//   for the back edges (`ilSpanEnter`);
// - the fallback: the conversion before each read and each place, into a temporary;
// - a loop of a task that suspends inside: the span in a field of the task's state
//   (`ilSpanStateFields`), written before the header and read through the field at each
//   access, as the tree's binding keeps it. (The tree declares a `val` before the loop and
//   the lowering lifts it into the state, for every loop of a flattened body. The form's
//   class is the prototype pass's and its type is registered on the body pass, each before
//   that pass walks the body - so the task's emitter reads the body before either, once
//   (`ilSpanReadBody`), and adds the fields it needs to the lowering's. A loop that does not
//   suspend keeps a local, a machine's included: a yield inside a loop makes it no candidate,
//   and without one the loop is run out within one call of the method. A lambda's state has
//   no field to add, and a body the emitter has not read takes the conversion before each
//   read.)
// - the taken op's own base, a temporary the extraction made from a field of `self` for that
//   read or place alone, dropped with its declaration once nothing reads it.
//
// The conversion's reach - its name and, for a native, the symbol its declaration spells -
// is recorded where it is spelled (`ilCallVal`), as an index operator's is: a call the
// syntax never wrote has no node for the first collection. The `Span` type is not marked
// for it - the tree's binding named it in the syntax, and by that name every operator of the
// span was reached - but the rules of a prelude body's reach read it as named for a machine
// on the span (`spanMachineReached`), for a program the reach walk found indexing a plain
// name (`cgSpanIndexed`): the span's iterator is told from the one it shares a name with.
//
// Where the two traces differ, and why each difference stands: impl_specs/for-walk.md, "The
// span binding on the form". `--diagnostics spanhoist` is the trace, `spandump` the units as
// the pass reads them and, changed, as they leave it.

package linear

import compiler

import common

import parser

import sema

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
// builds (`ilSpanClosureBody`). `className` is the class the emitter gives the state, where
// the body's record carries it - a task's and a machine's do; by it a span a suspending loop
// needs is kept in a field of the state, for a class the emitter has read
// (`ilSpanStateFields`).
data class IlSpanBody(
    var il: *IlBody,
    var self: Int,
    var stateNames: *Dictionary<Str, Str>,
    var lambdas: *List<IlBody>,
    var closures: *List<IlClosure>,
    var className: Str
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
        while (at < il.ops.size() && ( * il.ops[at]).kind == IlOpKind.Label) {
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
// emitted `_sm_f_`-prefixed (`ilMachineFieldName`).
fun ilSpanStateName(body: *IlSpanBody, field: Str): Str {
    val named: *Str = body.stateNames.getPtr(field)
    if (named != null) {
        return * named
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
            return * body.lambdas[k]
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
        signature = * proved
    } else {
        val placed: *Str = tskCalleeWrites.getPtr(name)
        if (placed == null) {
            return false
        }
        signature = * placed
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
                && ilPoolText(il, ilOperandAt(op.operands, 1)) == ilMachineBranchField()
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

// One decision, traced (`--diagnostics spanhoist`) with the line, in four shapes:
// `hoistSpan refuse <root>: <reason> file=<f> line=<n>`;
// `hoistSpan <root> -> <conversion> bound <slot> file=<f> line=<n>`, a span bound once before
// the loop; `hoistSpan <root> -> <conversion> file=<f> line=<n>`, the fallback's, a
// conversion before each read; and `hoistSpan <root> -> <conversion> nothing taken
// file=<f> line=<n>`, a root the proof accepts of which the loop holds no read the rewrite
// takes - nothing is made for it. The first three were the tree's shapes.
fun ilSpanTrace(il: *IlBody, line: Int, text: Str): Unit {
    // The reading before the class is written leaves the trace to the body pass.
    if (ilSpanReading) {
        return
    }
    if (diagOn("spanhoist")) {
        val fileDiag: Str = il.file
        diagTrace("spanhoist", `hoistSpan @text file=@fileDiag line=@line`)
    }
}

// ---- the rewrite -----------------------------------------------------------------

// The binding's number: one counter for the whole compilation, and a decided binding that
// takes a read spends one. One that takes none binds nothing and spends none - the tree's
// `semaSpanHoistId` numbered and traced those too, `bound`, and its emission made nothing
// for them. It counts the bodies as they are emitted; the tree's counted in its own walk's
// order, over prelude bodies too that no emission reaches, so the numbers are not the tree's.
var ilSpanBoundId: Int = 0

// What the pass makes of one decided root: the loop, the ops whose base becomes a span, the
// binding's number (the fallback's is -1), and the field of the state the span is kept in
// where the loop suspends inside ("" - a local, or the conversion before each read).
data class IlSpanBind(
    var loop: IlSpanLoop,
    var root: IlSpanRoot,
    var conversion: Str,
    var number: Int,
    var fallback: Bool,
    var reads: List<Int>,
    var field: Str
)

// Ops to insert at one position of a body, with the position they report.
data class IlSpanEdit(var at: Int, var ops: List<IlOp>, var line: Int, var col: Int)

// The loops in the order the tree numbers them: the ones nested in a loop before it, and
// siblings as their headers stand (`promoteForLoops` walks a statement list, and a nested
// body is weighed while the scope around it is still up).
fun ilSpanPostOrder(loops: *List<IlSpanLoop>): List<IlSpanLoop> {
    var out: List<IlSpanLoop> = List<IlSpanLoop>()
    ilSpanPostOrderRange(loops, 0, loops.size(), *out)
    return out
}

fun ilSpanPostOrderRange(loops: *List<IlSpanLoop>, from: Int, to: Int, out: *List<IlSpanLoop>): Unit {
    var i: Int = from
    while (i < to) {
        val loop: IlSpanLoop = loops[i]
        var j: Int = i + 1
        while (j < to && loops[j].headAt < loop.endAt) {
            j++
        }
        ilSpanPostOrderRange(loops, i + 1, j, out)
        out.append(loop)
        i = j
    }
}

// Whether the index op at `at` is one the binding takes - an element's place, or an element
// read whole in an expression.
//
// A place (`IndexAddr`) is taken whole: the element's address for a member's base, an
// element's own field, the receiver of its method, an inner index's base, or an argument a
// `*T` parameter takes. The tree keeps every place on the container, because by the spec an
// index on a span is the getter's value (specs/functions.md). The emitter spells a span's
// index through its pointer, an lvalue, and its address is the element's own
// (`simse_addressOf((_sm_span.ptr[i]))`) - the container's, reached without its deref. The
// classifier has weighed the place already (`ilSpanPlaceRead`): the shapes it refuses are no
// binding's, and the ones it lets through are these.
//
// A read is taken when it is an element read whole in an expression. Not an element write
// (`SetIndex`), not an argument a call takes by value (a copy from the container is the copy
// from the span), and not a read whose value feeds an element write of the same root. The
// tree keeps the first two on the container, and the rewrite keeps step with it. The third is
// the form's own: a compound assignment's old value has that shape, and so has
// `c[i] = c[i] * 2`, which the tree reads as a place's target on one side and an expression
// on the other and rewrites; on the form the two are the same ops, and both stay.
fun ilSpanReadTaken(body: *IlSpanBody, at: Int, root: *IlSpanRoot): Bool {
    val il: *IlBody = body.il
    val op: *IlOp = *il.ops[at]
    if (op.kind == IlOpKind.IndexAddr) {
        return true
    }
    if (op.kind != IlOpKind.GetIndex) {
        return false
    }
    val value: Int = ilOperandAt(op.operands, 0)
    // Into a name the program wrote: the element is kept there, a read.
    if (value < 0 || ilSpanNamed(il, value)) {
        return true
    }
    if (ilSpanHandedToCall(il, at, value, 0)) {
        return false
    }
    return !ilSpanFeedsWrite(body, at, value, root, 0)
}

// Whether the value of the read at `at` reaches, through the arithmetic and the copies into
// other temporaries, an element write of the same root: the target's own read.
fun ilSpanFeedsWrite(body: *IlSpanBody, at: Int, slot: Int, root: *IlSpanRoot, depth: Int): Bool {
    if (depth > 8) {
        return false
    }
    val il: *IlBody = body.il
    val j: Int = ilSpanNextMention(il, at, slot)
    if (j < 0) {
        return false
    }
    val op: *IlOp = *il.ops[j]
    if (op.kind == IlOpKind.SetIndex) {
        return ilSpanIsRoot(body, j, ilOperandAt(op.operands, 0), root)
    }
    if (op.kind == IlOpKind.BinaryOp || op.kind == IlOpKind.UnaryOp || op.kind == IlOpKind.SetVar) {
        val carried: Int = ilOperandAt(op.operands, 0)
        if (carried >= 0 && !ilSpanNamed(il, carried)) {
            return ilSpanFeedsWrite(body, j, carried, root, depth + 1)
        }
    }
    return false
}

// Whether a task suspends inside the loop (`tasksSuspendAt`): the method returns there and
// is entered again at a label past the header, so a binding made before the header would not
// live to the read - the per-access conversion does.
fun ilSpanSuspends(body: *IlSpanBody, loop: *IlSpanLoop): Bool {
    val il: *IlBody = body.il
    var at: Int = loop.headAt
    while (at < il.ops.size() && at < loop.inside.size()) {
        if (loop.inside[at]) {
            val op: *IlOp = *il.ops[at]
            if (ilSpanIsCall(op)) {
                val method: *IlMethod = ilSpanMethodOf(il, op)
                if (method != null && method.name == "tasksSuspendAt") {
                    return true
                }
            }
        }
        at++
    }
    return false
}

// The root's type through the pointer or the reference it is reached by - the type the
// conversion borrows (`spanOf(items: *List<T>)` takes the list, not the pointer): what is
// under every pointer and reference layer, as `ilSpanConversion` reads it.
fun ilSpanOuterType(rootType: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = rootType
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
    return node
}

// The type a binding's slot is declared with: the conversion's own type - `Span<T>` for a
// `List<T>` or an `Array<T>` - or empty when the element's type cannot be named (the tree
// then keeps the per-access rewrite). A `Str`'s span the tree types through its alias
// (`StrView`), and the emitter, reading the slot's type node and not through the alias,
// spells each read as the operator's call; typed as the `Span<Char>` it is, the read goes
// through the pointer, and no operator's body is reached for it.
fun ilSpanTypeNode(rootType: *AstXmlNode): AstXmlNode {
    val empty: AstXmlNode = xmlEmptyNode()
    if (xmlIsEmpty(*rootType)) {
        return empty
    }
    val name: Str = xmlAttr(*rootType, AstNodeAttributeKind.Name)
    var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    if (name == "Str") {
        attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Span"))
        var strNode: AstXmlNode = AstXmlNode(
            AstNodeKind.Type, AstNodeCategory.TypeGeneric, attrs, Array<AstXmlNode>()
        )
        var charAttrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
        charAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Char"))
        var charNode: AstXmlNode = AstXmlNode(
            AstNodeKind.Type, AstNodeCategory.TypeNamed, charAttrs, Array<AstXmlNode>()
        )
        charNode.name = AstNodeKind.TypeArg
        xmlAddChild(strNode, charNode)
        return strNode
    }
    if (name != "List" && name != "Array") {
        return empty
    }
    val element: AstXmlNode = xmlChild(*rootType, AstNodeKind.TypeArg)
    if (xmlIsEmpty(element)) {
        return empty
    }
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Span"))
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypeGeneric, attrs, Array<AstXmlNode>()
    )
    var argNode: AstXmlNode = element
    argNode.name = AstNodeKind.TypeArg
    xmlAddChild(node, argNode)
    return node
}

// A slot no name of the body's is, with its declaration among `declares` (`ilForFresh`).
fun ilSpanFresh(il: *IlBody, declares: *List<IlOp>, name: Str, type: Int, kind: IlVarKind): Int {
    val slot: Int = il.vars.size()
    il.vars.append(IlVar(name, type, kind))
    declares.append(IlOp(IlOpKind.Declare, ilOps1(slot)))
    return slot
}

// A temporary's name in the body's own family: `_sm_base<n>`, the first number not taken.
fun ilSpanTempName(il: *IlBody): Str {
    var n: Int = 1
    var name: Str = "_sm_base" + n.toString()
    while (ilForNameTaken(il, name)) {
        n++
        name = "_sm_base" + n.toString()
    }
    return name
}

// The conversion's record: the body's own one for these types, else one built as the
// extraction builds a plain call's (`LinearFormCall.kt`) - the declaration the facts hold for
// the name, a function of one argument, with its package and its native symbol.
fun ilSpanMethod(il: *IlBody, facts: *SemFacts, conversion: Str, returnType: Int, argType: Int): Int {
    var m: Int = 0
    while (m < il.methods.size()) {
        val method: *IlMethod = *il.methods[m]
        if (method.name == conversion && method.kind == IlMethodKind.Function && method.argCount == 1
            && method.argTypes.size() == 1 && method.argTypes[0] == argType
            && method.returnType == returnType
        ) {
            return m
        }
        m++
    }
    var argTypes: List<Int> = List<Int>()
    argTypes.append(argType)
    var packageName: Str = ""
    var symbol: Str = ""
    var writes: Str = ""
    var grows: Bool = false
    var declAt: Int = -1
    if (facts != null) {
        val named: *List<Int> = facts.functionsByName.getPtr(conversion)
        if (named != null) {
            for (index in named) {
                val fact: *SemFnFact = *facts.functions[index]
                // A plain function - no receiver, not a native extension's `this` - of one argument.
                if (fact.isExtension || !xmlIsEmpty(fact.receiver) || fact.paramCount != 1) {
                    continue
                }
                declAt = index
                packageName = fact.packageName
                if (fact.isNative) {
                    // The symbol the declaration names, without its quotes (`ilNativeSymbolOf`).
                    val text: Str = xmlAttr(fact.decl, AstNodeAttributeKind.NativeSymbol)
                    symbol = text
                    if (text.size() >= 2 && text[0] == '\"' && text[text.size() - 1] == '\"') {
                        symbol = text.substr(1, text.size() - 2)
                    }
                }
                writes = ilWritesOf(conversion, *argTypes, il, fact.decl)
                grows = bpGrowsMark(fact.decl)
                break
            }
        }
    }
    il.methods.append(
        IlMethod(
            conversion, IlMethodKind.Function, 1, -1, returnType, returnType, argTypes, packageName, true, symbol,
            writes,
            grows, "", IlCallSurface.Declared, declAt, -1, false
        )
    )
    return il.methods.size() - 1
}

// The record of the `get` operator a read through the span spells, built as the extraction
// builds an index syntax's (`indexOperatorRecord`) and as the walk builds its own
// (`ForWalkRewrite.kt`): the operator the slot's type declares, with the span and the index
// for its argument types. -1 where none is - the built-in indexing, which the emitter takes
// for a span only where the slot's type node is the `Span` itself.
fun ilSpanGetRecord(il: *IlBody, facts: *SemFacts, span: Int, at: Int, indexType: Int): Int {
    val op: IlOp = il.ops[at]
    val atDecl: Int = ilForGetDecl(il, facts, span)
    if (atDecl < 0) {
        return -1
    }
    val fact: *SemFnFact = *facts.functions[atDecl]
    var recvIsValue: Bool = false
    if (semReceiverParams(*fact.decl) == 0) {
        recvIsValue = true
    } else {
        recvIsValue = !ilIsReceiverRef(semExtensionReceiver(*fact.decl))
    }
    var argTypes: List<Int> = List<Int>()
    argTypes.append(il.vars[span].typeIndex)
    argTypes.append(indexType)
    il.methods.append(
        IlMethod(
            "get", IlMethodKind.Method, 2, -1, il.vars[op.operands[0]].typeIndex, il.vars[op.operands[0]].typeIndex,
            argTypes, fact.packageName,
            recvIsValue, "", ilWritesOf("get", *argTypes, il, fact.decl),
            bpGrowsMark(fact.decl), "", IlCallSurface.Declared, atDecl, -1,
            ilCallUnplaced("get", AstNodeCategory.ExprMember, IlCallSurface.Declared)
        )
    )
    return il.methods.size() - 1
}

// What the conversion takes for the root, and the ops that make it: the slot itself for a
// pointer root; the address of a value (`Addr`); a counted reference read through (`Deref`,
// the box's raw pointer - `semaDerefOf`); and in a flattened body the field of `self`, read
// as the body reads it at the index ops (`GetField`, or `FieldAddr` when the field's address
// is what the body takes) - into a temporary with no type, which the emitter spells as the
// field's own place where the conversion reads it (`ilFolded`).
data class IlSpanSource(var slot: Int, var ops: List<IlOp>)

fun ilSpanSource(body: *IlSpanBody, root: *IlSpanRoot, declares: *List<IlOp>, ptrType: Int): IlSpanSource {
    val il: *IlBody = body.il
    var ops: List<IlOp> = List<IlOp>()
    if (root.slot >= 0) {
        val kind: AstNodeCategory = xmlKind(ilVarType(il, root.slot))
        if (kind == AstNodeCategory.TypePointer) {
            return IlSpanSource(root.slot, ops)
        }
        val temp: Int = ilSpanFresh(il, declares, ilSpanTempName(il), ptrType, IlVarKind.Temp)
        if (kind == AstNodeCategory.TypeReference) {
            ops.append(IlOp(IlOpKind.Deref, ilOps2(temp, root.slot)))
        } else {
            ops.append(IlOp(IlOpKind.Addr, ilOps2(temp, root.slot)))
        }
        return IlSpanSource(temp, ops)
    }
    val fieldAt: Int = ilForPool(il, root.field)
    val temp: Int = ilSpanFresh(
        il, declares, ilSpanTempName(il), ilForType(il, xmlEmptyNode()), IlVarKind.Temp
    )
    if (root.address) {
        ops.append(IlOp(IlOpKind.FieldAddr, ilOps3(temp, body.self, fieldAt)))
    } else {
        ops.append(IlOp(IlOpKind.GetField, ilOps3(temp, body.self, fieldAt)))
    }
    return IlSpanSource(temp, ops)
}

// The edits applied together, and the ops dropped (`dropped`): every position was taken
// before any moved.
fun ilSpanInsert(il: *IlBody, edits: *List<IlSpanEdit>, dropped: *List<Int>): Unit {
    // In order of position - a small list, so the simple sort, steady where positions meet.
    var ordered: List<IlSpanEdit> = List<IlSpanEdit>()
    var e: Int = 0
    while (e < edits.size()) {
        var at: Int = ordered.size()
        while (at > 0 && ordered[at - 1].at > edits[e].at) {
            at--
        }
        var shifted: List<IlSpanEdit> = List<IlSpanEdit>()
        var k: Int = 0
        while (k < at) {
            shifted.append(ordered[k])
            k++
        }
        shifted.append(edits[e])
        while (k < ordered.size()) {
            shifted.append(ordered[k])
            k++
        }
        ordered = shifted
        e++
    }
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    var n: Int = 0
    var d: Int = 0
    var i: Int = 0
    while (i <= il.ops.size()) {
        while (n < ordered.size() && ordered[n].at == i) {
            var o: Int = 0
            while (o < ordered[n].ops.size()) {
                ops.append(ordered[n].ops[o])
                lines.append(ordered[n].line)
                cols.append(ordered[n].col)
                o++
            }
            n++
        }
        if (i < il.ops.size()) {
            while (d < dropped.size() && dropped[d] < i) {
                d++
            }
            if (d >= dropped.size() || dropped[d] != i) {
                ops.append(il.ops[i])
                lines.append(il.lines[i])
                cols.append(il.cols[i])
            }
        }
        i++
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
}

// The ops that make a span of the root in `span`: what the conversion reads of the root
// (`ilSpanSource`), then the conversion itself.
fun ilSpanConvert(
    body: *IlSpanBody, root: *IlSpanRoot, declares: *List<IlOp>, span: Int, method: Int, ptrType: Int
): List<IlOp> {
    val source: IlSpanSource = ilSpanSource(body, root, declares, ptrType)
    var ops: List<IlOp> = source.ops
    ops.append(IlOp(IlOpKind.SpanOf, ilOps3(span, method, source.slot)))
    return ops
}

// The end of the body's hoisted storage: the declarations it opens with. A flattened body's
// are ahead of the dispatcher's tests, and one made later stands in the block it belongs to
// - a declaration is storage a jump may not cross - so nothing is added after those.
fun ilSpanStorageEnd(il: *IlBody): Int {
    var i: Int = 0
    while (i < il.ops.size() && il.ops[i].kind == IlOpKind.Declare) {
        i++
    }
    return i
}

// Where a binding's slot is declared, as the tree declares it: the tree binds right before
// the loop statement and the loop's own header is lowered after it, so the slot stands among
// the hoisted declarations ahead of the first temporary the lowering made for an expression
// from the loop's line on - and, where there is none, at the storage's end.
fun ilSpanDeclareAt(il: *IlBody, loop: *IlSpanLoop): Int {
    val end: Int = ilSpanStorageEnd(il)
    var i: Int = 0
    while (i < end) {
        val slot: Int = ilOperandAt(il.ops[i].operands, 0)
        if (il.lines[i] >= loop.line && slot >= 0 && slot < il.vars.size()
            && il.vars[slot].kind == IlVarKind.Expression
        ) {
            return i
        }
        i++
    }
    return end
}

// Where a loop's conversions go, and the label its back edges jump to afterwards (`label`,
// -1 where the header is not split). A header nothing jumps to from before it is the loop's
// own label, and the conversions go ahead of it. A header something jumps to from before is
// the join label of an `if` the loop follows (`ilSpanLoopLine`), and that jump enters the
// loop - a conversion before the label would be skipped: the conversions go after it, a
// label of their own follows them, and every back edge jumps to that one instead.
data class IlSpanEntry(var at: Int, var label: Int)

fun ilSpanLabelTaken(il: *IlBody, name: Str): Bool {
    for (taken in il.labels) {
        if (taken == name) {
            return true
        }
    }
    return false
}

fun ilSpanEnter(il: *IlBody, loop: *IlSpanLoop, jumpers: *List<List<Int>>): IlSpanEntry {
    val head: *IlOp = *il.ops[loop.headAt]
    val label: Int = ilOperandAt(head.operands, 0)
    var entered: Bool = false
    if (label >= 0 && label < jumpers.size()) {
        for (j in jumpers[label]) {
            if (j < loop.headAt) {
                entered = true
            }
        }
    }
    if (!entered) {
        return IlSpanEntry(loop.headAt, -1)
    }
    var n: Int = 1
    while (ilSpanLabelTaken(il, "L" + n.toString())) {
        n++
    }
    val fresh: Int = il.labels.size()
    il.labels.append("L" + n.toString())
    // A jump's label is its last operand.
    for (j in jumpers[label]) {
        if (j > loop.headAt) {
            val jump: IlOp = il.ops[j]
            jump.operands[jump.operands.size() - 1] = fresh
            il.ops[j] = jump
        }
    }
    return IlSpanEntry(loop.headAt + 1, fresh)
}

// The ops of the reads' own bases that no op reads any more: a temporary the extraction
// made from a field of `self` for the read alone is dead once the read goes through the
// span, and its load would stay in the loop for nothing. Its declaration goes with it where
// nothing else names the slot.
fun ilSpanDeadBases(body: *IlSpanBody, bases: *List<Int>): List<Int> {
    val il: *IlBody = body.il
    var dropped: List<Int> = List<Int>()
    for (base in bases) {
        var used: Bool = false
        var defs: Int = 0
        var j: Int = 0
        while (j < il.ops.size() && !used) {
            used = ilOpReadsSlot(il, il.ops[j], base)
            if (ilOpDefines(il, *il.ops[j], base)) {
                defs++
            }
            j++
        }
        if (used || defs != 1) {
            continue
        }
        val defAt: Int = ilForLastDef(il, base, il.ops.size())
        if (defAt < 0 || dropped.contains(defAt)) {
            continue
        }
        val def: *IlOp = *il.ops[defAt]
        if (def.kind != IlOpKind.GetField && def.kind != IlOpKind.FieldAddr) {
            continue
        }
        if (ilOperandAt(def.operands, 1) != body.self) {
            continue
        }
        dropped.append(defAt)
        var d: Int = 0
        while (d < ilSpanStorageEnd(il)) {
            if (il.ops[d].kind == IlOpKind.Declare && ilOperandAt(il.ops[d].operands, 0) == base) {
                dropped.append(d)
                break
            }
            d++
        }
    }
    // In order of position, as the insertion reads them: a declaration stands before its
    // definition, and a list unsorted dropped the first of its entries only.
    var ordered: List<Int> = List<Int>()
    for (at in dropped) {
        var k: Int = ordered.size()
        while (k > 0 && ordered[k - 1] > at) {
            k--
        }
        var shifted: List<Int> = List<Int>()
        var m: Int = 0
        while (m < k) {
            shifted.append(ordered[m])
            m++
        }
        shifted.append(at)
        while (m < ordered.size()) {
            shifted.append(ordered[m])
            m++
        }
        ordered = shifted
    }
    return ordered
}

// ---- the state's field -------------------------------------------------------------

// A span the binding keeps in a field of a task's state, because the loop suspends inside and
// a local does not live across a suspension. The tree's binding has the field for free - a
// `val` before the loop, which the lowering lifts into the state. The form's class is the
// prototype pass's and its type is registered on the body pass, each before the body pass
// walks the body, so the task's emitter reads the body before either (`Emitter.ilSpanReadTask`
// → `ilSpanReadBody`) - once, wherever that comes first: the prototype pass with the walk
// off, the for-walk's planning stage with it on - and adds what the reading needs to the
// lowering's fields (`Emitter.taskSpanFields`). The reading opens the class's record here,
// with a field or without one: a body pass keeps a span in a field only of a class that was
// read, and every other body - a machine's method, a lambda's - takes the conversion before
// each read. The key is the method, the loop's line and the root: the same body, extracted
// twice, decides the same, and nothing else is carried from the reading.
data class IlSpanStateField(var key: Str, var name: Str, var typeNode: AstXmlNode)

var ilSpanStateFields: Dictionary<Str, List<IlSpanStateField>> = Dictionary<Str, List<IlSpanStateField>>()

// The pass's run before the class is written (`ilSpanReadUnit`): it records and nothing
// else - no trace, no number, no rewrite; the unit is thrown away, and the body pass, over
// the same ops, does all three.
var ilSpanReading: Bool = false

// The fields recorded for a class, in the order they were.
fun ilSpanStateFieldsOf(className: *Str): List<IlSpanStateField> {
    val fields: *List<IlSpanStateField> = ilSpanStateFields.getPtr(*className)
    if (fields == null) {
        return List<IlSpanStateField>()
    }
    return * fields
}

// The field of the state a binding of this loop keeps its span in: the one recorded, else -
// in the reading - one recorded now; "" where the class was read and has none for it (the
// conversion before each read stands), was never read, or the body has no class of its own.
fun ilSpanStateField(body: *IlSpanBody, loop: *IlSpanLoop, root: *IlSpanRoot): Str {
    if (body.className == "") {
        return ""
    }
    val il: *IlBody = body.il
    val key: Str = il.symbol + "|" + loop.line.toString() + "|" + root.name
    var fields: List<IlSpanStateField> = ilSpanStateFieldsOf(body.className)
    var f: Int = 0
    while (f < fields.size()) {
        if (fields[f].key == key) {
            return fields[f].name
        }
        f++
    }
    // A class the emitter never read has no record: nothing of it can be added.
    if (!ilSpanReading || ilSpanStateFields.getPtr(body.className) == null) {
        return ""
    }
    // The root's own state field and the loop's line: the same in the reading and on the body
    // pass, where the binding's number is another.
    var name: Str = "_sm_span_" + root.name + "_" + loop.line.toString()
    var taken: Int = 2
    f = 0
    while (f < fields.size()) {
        if (fields[f].name == name) {
            name = "_sm_span_" + root.name + "_" + loop.line.toString() + "_" + taken.toString()
            taken++
            f = 0
            continue
        }
        f++
    }
    val outer: AstXmlNode = ilSpanOuterType(ilSpanRootType(body, *root))
    fields.append(IlSpanStateField(key, name, ilSpanTypeNode(*outer)))
    ilSpanStateFields.insert(body.className, fields)
    return name
}

// A state field's name in the body's pool, -1 where the binding keeps none.
fun ilSpanFieldAt(il: *IlBody, field: Str): Int {
    if (field == "") {
        return -1
    }
    return ilForPool(il, field)
}

// The pass over a unit in its reading mode (`ilSpanReading`), before a state class is
// written: it records what the body needs of the class. Nothing else of the unit is kept.
fun ilSpanReadUnit(unit: *IlUnit, info: *IlFunction): Unit {
    val saved: Bool = ilSpanReading
    ilSpanReading = true
    ilSpanHoistUnit(*unit, info)
    ilSpanReading = saved
}

// The reading over a body the task's emitter has lowered: the unit as `emitBodyAt` extracts
// it, then the pass over that (`Emitter.ilSpanReadTask`).
fun ilSpanReadBody(info: *IlFunction, body: *List<AstXmlNode>, file: *Str): Unit {
    if (bpNoBorrow()) {
        return
    }
    val unit: IlUnit = ilExtractUnit(info, body, file)
    ilSpanReadUnit(*unit, info)
}

// The rewrites made, each where it was decided. A binding: a fresh local, the conversion
// and what it reads before the loop's header label, the taken ops' base replaced by the slot
// - their operator record by the span's own. Where the loop suspends inside and the state has
// a field for it (`IlSpanBind.field`): the conversion into a temporary and the field written
// from it before the header, and before each taken op the field read into a temporary with no
// type, which the emitter folds into it - through the field's own pointer. A loop with
// nothing to take binds nothing - the number is spent, as the tree's is. The fallback, and a
// loop that suspends where the state has no field: a conversion before each read and each
// place, into a temporary of its own.
fun ilSpanApply(body: *IlSpanBody, binds: *List<IlSpanBind>, facts: *SemFacts): Bool {
    val il: *IlBody = body.il
    if (binds.size() == 0) {
        return false
    }
    // The temporaries' declarations, at the end of the body's hoisted storage.
    var late: List<IlOp> = List<IlOp>()
    var edits: List<IlSpanEdit> = List<IlSpanEdit>()
    // A loop's bindings, in the order they were decided. The tree binds each right before
    // the loop statement, so of two roots of one loop the later decided stands first; these
    // are applied in reverse to make the same order.
    var owns: List<IlSpanEdit> = List<IlSpanEdit>()
    var heads: List<IlSpanEdit> = List<IlSpanEdit>()
    var bases: List<Int> = List<Int>()
    // Each loop's entry, found once for its roots (`ilSpanEnter`).
    val jumpers: List<List<Int>> = ilForJumpers(il)
    var entries: List<IlSpanEntry> = List<IlSpanEntry>()
    var entryHeads: List<Int> = List<Int>()
    val indexType: Int = ilForIntType(il)
    var b: Int = 0
    while (b < binds.size()) {
        val bind: *IlSpanBind = *binds[b]
        if (bind.reads.size() > 0) {
            // The root's type through the pointer or the reference it is reached by.
            val outer: AstXmlNode = ilSpanOuterType(ilSpanRootType(body, *bind.root))
            val spanNode: AstXmlNode = ilSpanTypeNode(*outer)
            if (!xmlIsEmpty(spanNode)) {
                val spanType: Int = ilForType(il, *spanNode)
                val ptrType: Int = ilForType(il, *ilPointerNode(*outer))
                val method: Int = ilSpanMethod(il, facts, bind.conversion, spanType, ptrType)
                // The field of the state the span is kept in, in the body's pool (-1: none).
                val fieldAt: Int = ilSpanFieldAt(il, *bind.field)
                val perAccess: Bool =
                    bind.fallback || (fieldAt < 0 && body.self >= 0 && ilSpanSuspends(body, *bind.loop))
                var span: Int = -1
                var get: Int = -1
                var r: Int = 0
                var step: Int = 1
                if (perAccess) {
                    r = bind.reads.size() - 1
                    step = -1
                }
                while (r >= 0 && r < bind.reads.size()) {
                    val at: Int = bind.reads[r]
                    if (perAccess) {
                        span = ilSpanFresh(il, *late, ilSpanTempName(il), spanType, IlVarKind.Temp)
                        edits.append(
                            IlSpanEdit(
                                at, ilSpanConvert(body, *bind.root, *late, span, method, ptrType),
                                il.lines[at], il.cols[at]
                            )
                        )
                    } else {
                        if (span < 0) {
                            var own: List<IlOp> = List<IlOp>()
                            if (fieldAt >= 0) {
                                // A field of the state: the conversion into a temporary of the
                                // hoisted storage, and the field written from it with the conversion.
                                span = ilSpanFresh(il, *late, ilSpanTempName(il), spanType, IlVarKind.Temp)
                            } else {
                                span = ilSpanFresh(
                                    il, *own, ilSpanSlotText(bind.number), spanType, IlVarKind.Local
                                )
                                val declareAt: Int = ilSpanDeclareAt(il, *bind.loop)
                                owns.append(IlSpanEdit(declareAt, own, il.lines[declareAt], il.cols[declareAt]))
                            }
                            var entryAt: Int = entryHeads.size() - 1
                            while (entryAt >= 0 && entryHeads[entryAt] != bind.loop.headAt) {
                                entryAt--
                            }
                            val first: Bool = entryAt < 0
                            if (first) {
                                entryAt = entries.size()
                                entryHeads.append(bind.loop.headAt)
                                entries.append(ilSpanEnter(il, *bind.loop, *jumpers))
                            }
                            val entry: IlSpanEntry = entries[entryAt]
                            var converting: List<IlOp> =
                                ilSpanConvert(body, *bind.root, *late, span, method, ptrType)
                            if (fieldAt >= 0) {
                                converting.append(IlOp(IlOpKind.SetField, ilOps3(body.self, fieldAt, span)))
                            }
                            // Of a split header the first-decided root's conversion is the last
                            // to stand once the order is reversed below, and the label the back
                            // edges jump to follows it.
                            if (first && entry.label >= 0) {
                                converting.append(IlOp(IlOpKind.Label, ilOps1(entry.label)))
                            }
                            heads.append(
                                IlSpanEdit(entry.at, converting, bind.loop.line, il.cols[entry.at])
                            )
                        }
                    }
                    if (get < 0) {
                        get = ilSpanGetRecord(il, facts, span, at, indexType)
                    }
                    val op: IlOp = il.ops[at]
                    if (!ilSpanNamed(il, op.operands[1]) && !bases.contains(op.operands[1])) {
                        bases.append(op.operands[1])
                    }
                    if (fieldAt >= 0) {
                        // The field read into a temporary with no type, which the emitter folds
                        // into the read (`ilFolded`): through the field's own pointer.
                        val read: Int =
                            ilSpanFresh(il, *late, ilSpanTempName(il), ilForType(il, xmlEmptyNode()), IlVarKind.Temp)
                        var reading: List<IlOp> = List<IlOp>()
                        reading.append(IlOp(IlOpKind.GetField, ilOps3(read, body.self, fieldAt)))
                        edits.append(IlSpanEdit(at, reading, il.lines[at], il.cols[at]))
                        op.operands[1] = read
                    } else {
                        op.operands[1] = span
                    }
                    op.operands[3] = get
                    il.ops[at] = op
                    r += step
                }
            }
        }
        b++
    }
    var o: Int = owns.size() - 1
    while (o >= 0) {
        edits.append(owns[o])
        o--
    }
    var h: Int = heads.size() - 1
    while (h >= 0) {
        edits.append(heads[h])
        h--
    }
    if (late.size() > 0) {
        val at: Int = ilSpanStorageEnd(il)
        if (at >= il.ops.size()) {
            edits.append(IlSpanEdit(at, late, il.lines[il.ops.size() - 1], il.cols[il.ops.size() - 1]))
        } else {
            edits.append(IlSpanEdit(at, late, il.lines[at], il.cols[at]))
        }
    }
    val dropped: List<Int> = ilSpanDeadBases(body, *bases)
    if (edits.size() == 0 && dropped.size() == 0) {
        return false
    }
    ilSpanInsert(il, *edits, *dropped)
    return true
}

// One body: each loop found, each root weighed and - where the proof accepts it - bound.
// Whether the body changed.
//
// The loops are taken in the tree's order (`ilSpanPostOrder`): the ones nested in a loop
// before it. What a loop decides of a root is marked on the reads it takes (`rewritten`,
// the binding's number): the loop around then reads them as the binding's own span, a name
// the compiler made - so a loop nested in another is weighed on what the inner ones left,
// which is the tree's order too. The ops a binding does not take - an argument's read, a
// write - stay the root's for the loop around, as they are the tree's.
fun ilSpanHoistBody(body: IlSpanBody, facts: *SemFacts): Bool {
    val il: *IlBody = body.il
    val loops: List<IlSpanLoop> = ilSpanLoops(il)
    if (loops.size() == 0) {
        return false
    }
    var rewritten: List<Int> = List<Int>(il.ops.size(), 0)
    var binds: List<IlSpanBind> = List<IlSpanBind>()
    val ordered: List<IlSpanLoop> = ilSpanPostOrder(*loops)
    var i: Int = 0
    while (i < ordered.size()) {
        val loop: *IlSpanLoop = *ordered[i]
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
                    // The reads the binding takes are found first. A decided root may have
                    // none to take: every read of it in the loop an argument a call takes by
                    // value, an element write, or a value that feeds one - which the rewrite
                    // keeps on the container (`ilSpanReadTaken`). That root binds nothing, and
                    // spends no number: its slot is never made. The tree traced such a root
                    // `bound` and numbered it, and its emission made nothing there either.
                    var reads: List<Int> = List<Int>()
                    var at: Int = loop.headAt
                    while (at < il.ops.size() && at < rewritten.size()) {
                        if (loop.inside[at] && rewritten[at] == 0 && ilSpanOpReadsRoot(*body, at, root)) {
                            if (ilSpanReadTaken(*body, at, root)) {
                                reads.append(at)
                            }
                        }
                        at++
                    }
                    var taken: Int = -1
                    if (reads.size() > 0) {
                        // The reading (`ilSpanReadBody`) leaves no trace and spends no number:
                        // the body pass, over the same ops, does both.
                        if (!ilSpanReading) {
                            if (decision.fallback) {
                                ilSpanTrace(il, line, root.name + " -> " + decision.conversion)
                            } else {
                                ilSpanBoundId++
                                taken = ilSpanBoundId
                                ilSpanTrace(
                                    il, line,
                                    root.name + " -> " + decision.conversion + " bound " + ilSpanSlotText(taken)
                                )
                            }
                        }
                        var r: Int = 0
                        while (r < reads.size()) {
                            rewritten[reads[r]] = taken
                            r++
                        }
                    } else if (!ilSpanReading) {
                        ilSpanTrace(il, line, root.name + " -> " + decision.conversion + " nothing taken")
                    }
                    // A loop of a state the emitter gives a class to, suspending inside: the span
                    // in a field of it where there is one to keep it in (`ilSpanStateField`).
                    var field: Str = ""
                    if (!decision.fallback && reads.size() > 0 && ilSpanSuspends(*body, loop)) {
                        field = ilSpanStateField(body, loop, root)
                    }
                    binds.append(
                        IlSpanBind(*loop, *root, decision.conversion, taken, decision.fallback, reads, field)
                    )
                }
                r++
            }
        }
        i++
    }
    // The reading decides and records; the body pass rewrites.
    if (ilSpanReading) {
        return false
    }
    return ilSpanApply(*body, *binds, facts)
}

// `--diagnostics spandump`: a unit the pass changed, again as it leaves the pass - the
// conversion and the slot it made, the reads' new base and record, the op it dropped.
fun ilSpanDumpAfter(body: *IlBody) {
    if (!diagOn("spandump")) {
        return
    }
    val text: Str = printIlBody(body)
    // `eprintln` adds a newline the dump already ends with: drop that byte.
    if (text.size() > 0) {
        eprintln(text.substr(0, text.size() - 1))
    }
}

// The span binding over one function's bodies: its own, and its lambdas' (a lambda keeps its
// captures in fields of its `self`, as a machine does).
fun ilSpanHoistUnit(unit: *IlUnit, info: *IlFunction): Unit {
    // `--no-borrow` turns the binding off with the rest of the rewrites.
    if (bpNoBorrow()) {
        return
    }
    // `--diagnostics spandump`: each unit as this pass reads it - as extracted, before the
    // concat fusion, the reference promotion and the pure-call reuse - where
    // `--showLinearRepresentation` shows it after them (impl_specs/linear-il.md). A unit the
    // pass changes follows again, as it leaves the pass (`ilSpanDumpAfter`). The reading
    // before the class is written dumps nothing: the body pass reads the same ops.
    if (diagOn("spandump") && !ilSpanReading) {
        val text: Str = printIlUnit(*unit)
        // `eprintln` adds a newline the dump already ends with: drop that byte.
        if (text.size() > 0) {
            eprintln(text.substr(0, text.size() - 1))
        }
    }
    // A lambda's, a machine's method's and a task's record has no declaration; a class
    // method's has, and its `this.<field>` is a member chain, not a variable. A task's and a
    // machine's carry their class as `selfDecl` (`ilTaskMethod`, `ilMachineFor`). The
    // reading opens its class's record (`ilSpanStateFields`): a body pass keeps a span in a
    // field only of a class that was read.
    val flattened: Bool = xmlIsEmpty(info.decl)
    var className: Str = ""
    if (flattened && !xmlIsEmpty(info.selfDecl)) {
        className = xmlAttr(info.selfDecl, AstNodeAttributeKind.Name)
    }
    if (ilSpanReading && className != "" && ilSpanStateFields.getPtr(className) == null) {
        var none: List<IlSpanStateField> = List<IlSpanStateField>()
        ilSpanStateFields.insert(className, none)
    }
    val own: IlSpanBody = IlSpanBody(
        *unit.body, ilSpanSelf(*unit.body, flattened), info.stateNames, *unit.lambdas, *unit.closures, className
    )
    if (ilSpanHoistBody(own, info.facts)) {
        ilSpanDumpAfter(*unit.body)
    }
    for (*lambda in unit.lambdas) {
        val inner: IlSpanBody = IlSpanBody(
            *lambda, ilSpanSelf(*lambda, true), info.stateNames, *unit.lambdas, *unit.closures, ""
        )
        if (ilSpanHoistBody(inner, info.facts)) {
            ilSpanDumpAfter(*lambda)
        }
    }
}
