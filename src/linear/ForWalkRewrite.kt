// ForWalkRewrite.kt
//
// The for-walk's rewrite (impl_specs/for-walk.md; impl_specs/linear-form-plan.md, step 9) -
// on by default (`--no-for-walk` turns it off): a loop the proof accepts (`ForWalkIl.kt`)
// loses its machine and becomes the counter walk.
//
//     Label H
//     c = c + 1                    the counter, bumped first
//     len = s.len
//     ok = c < len
//     IfFalse ok, E
//     x = s[c]                     (the pointer form: x = s.atPtr(c))
//     ... the body, as it was ...
//     Goto H
//     Label E
//
// The read is the span's `get` operator with its record, as the extraction stamps an index
// syntax: the emitter spells it through the span's pointer where the slot is typed the
// `Span` itself, and the operator's call where an alias typed it (`StrView`) - a raw index
// is not a read of a `Span` in C++. Whether the loop binds the element's place is read off
// what the machine yields - its declaration's `..*T` against `..T`, with the arguments the
// construction bound - which is also where the element's type comes from.
//
// The counter is bumped at the top of the header, where the machine's step stood, and in the
// indexed form it is the template's own: set to -1 before the loop, bumped to the element's
// index, the user's index bound from it after the test, as it was. So a `continue` - and a
// flattened body's resume, which jumps to the header from before it - lands before the bump,
// and no jump is retargeted. A range is the same walk with the value where the element is
// read: `x = from + c`, tested `x <= to`, the index `c` counting iterations from 0.
//
// A body the flattening made keeps what must survive a yield in fields of the state object,
// and a yield is a return. The resume enters at the header, so the header reads what it
// needs on every entry: the indexed form's counter is the template's field, the span comes
// from its field, and a range's address is taken again. The value form's counter is a slot
// of the walk's own; where the loop holds a return it is kept in the field the machine went
// into, read and written on every entry (`ilForRefusal`).
//
// What the rewrite makes is read by the passes after it - the verifier's, the concat fusion,
// the reference promotion, the reuse - like any body the extraction leaves.

package linear

import compiler

import common

import parser

import sema

// The for-walk, on by default; `--no-for-walk` turns it off.
var ilForWalkFlag: Bool = true

fun ilForWalk(): Bool {
    return ilForWalkFlag
}

fun ilSetForWalk(value: Bool): Unit {
    ilForWalkFlag = value
}

// The pool entry holding `text`, added when the body has none.
fun ilForPool(il: *IlBody, text: Str): Int {
    var i: Int = 0
    while (i < il.pool.size()) {
        if (il.pool[i] == text) {
            return i
        }
        i++
    }
    il.pool.append(text)
    return il.pool.size() - 1
}

// A literal's operand for `text`: the negative index of its pool entry.
fun ilForLiteral(il: *IlBody, text: Str): Int {
    return -1 - ilForPool(il, text)
}

// The type table's entry for a type node, found by its text and added when the body has none.
// A text the frame registered with no node behind it - a callee's argument type, a machine's
// class - takes the first node that comes, as the frame's own rule has it (`typeIndex`): the
// slot is declared from the node, and a text alone leaves it `auto`.
fun ilForType(il: *IlBody, node: AstXmlNode): Int {
    val text: Str = ilTypeText(*node)
    var i: Int = 0
    while (i < il.types.size()) {
        if (il.types[i] == text) {
            if (!xmlIsEmpty(*node) && i < il.typeNodes.size() && xmlIsEmpty(*il.typeNodes[i])) {
                il.typeNodes[i] = node
            }
            return i
        }
        i++
    }
    il.types.append(text)
    il.typeNodes.append(node)
    return il.types.size() - 1
}

// `Int`'s node.
fun ilForIntNode(): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypeNamed, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Int"))
    return node
}

// `Int`'s entry.
fun ilForIntType(il: *IlBody): Int {
    return ilForType(il, ilForIntNode())
}

// Whether a name is any slot's.
fun ilForNameTaken(il: *IlBody, name: Str): Bool {
    for (slot in il.vars) {
        if (slot.name == name) {
            return true
        }
    }
    return false
}

// A slot no name of the body's is, with its declaration among `declares`: the body's
// declarations stand ahead of every branch, and these go with them. A walk's slots are
// storage the walk made, not the program's - `_sm_iw` the counter, `_sm_lw` the length,
// `_sm_sw` the span, `_sm_ew` the element, `_sm_fw` and `_sm_tw` a range's bounds.
fun ilForFresh(il: *IlBody, declares: *List<IlOp>, base: Str, type: Int): Int {
    var name: Str = base
    var n: Int = 0
    while (ilForNameTaken(il, name)) {
        n++
        name = base + "_" + n.toString()
    }
    val slot: Int = il.vars.size()
    il.vars.append(IlVar(name, type, IlVarKind.Temp))
    declares.append(IlOp(IlOpKind.Declare, ilOps1(slot)))
    return slot
}

// One op onto the body being rebuilt.
fun ilForPut(
    ops: *List<IlOp>, lines: *List<Int>, cols: *List<Int>, op: IlOp, line: Int, col: Int
): Unit {
    ops.append(op)
    lines.append(line)
    cols.append(col)
}

// What one rewrite reads and writes.
data class IlForSlots(
    // What the loop iterates, as the walk reads it: the span's value, or the range's slot (a
    // value or a pointer to one).
    var iterated: Int,

    // The counter after its bump. The user's index binds from it in the indexed form.
    var counter: Int,
    var ok: Int,
    var exitLabel: Int,

    // The span: the length's slot; in a flattened body the field the span is read from, and
    // the op that took its address in the old body (-1: none).
    var len: Int,
    var spanObject: Int,
    var spanField: Int,
    var spanFieldAt: Int,

    // A range in a flattened body: the op that took its field's address in the old body,
    // which the top of the header takes again (-1: none), and whether that old one goes.
    var rangeAddrAt: Int,
    var rangeAddrGoes: Bool,

    // A range's bounds.
    var from: Int,
    var to: Int,

    // The element: where it is read - the step's own slot, or a fresh one where that slot
    // stood for a field - and that field (-1: the slot is the element's).
    var elem: Int,
    var elemObject: Int,
    var elemField: Int,

    // The value form's counter in a flattened body where the loop holds a return: the state
    // object and the field it is kept in across the yield - the one its machine went into
    // (-1: the slot is the counter's).
    var counterObject: Int,
    var counterField: Int,

    // The pointer form's `atPtr` record; -1 in the value form.
    var atPtr: Int,

    // The value form's element read: the span's `get` operator as its record, the way the
    // extraction stamps an index syntax (-1: no operator is declared, the built-in spelling).
    var get: Int,

    // The template's own ops in the old body: the bump, at the body's start, and the index
    // binding's last op after it. -1 where the form has none.
    var bumpFrom: Int,
    var bumpTo: Int,
    var bindAt: Int,

    var isSpan: Bool
)

// Every loop of a unit the proof accepts, rewritten; how many. One rewrite moves ops, so the
// body's loops are found again after each, and a loop that was rewritten is not found: its
// step is gone. A pass ends when no loop is left to walk.
fun ilForWalkApply(unit: *IlUnit, facts: *SemFacts): Int {
    var count: Int = ilForWalkBody(*unit.body, *unit.closures, facts)
    for (*lambda in unit.lambdas) {
        count = count + ilForWalkBody(*lambda, *unit.closures, facts)
    }
    return count
}

fun ilForWalkBody(il: *IlBody, closures: *List<IlClosure>, facts: *SemFacts): Int {
    var count: Int = 0
    // The loops the body holds when the pass starts bound the rounds: each round walks one.
    val rounds: Int = ilForLoops(il).size()
    var round: Int = 0
    while (round < rounds) {
        val loops: List<IlForLoop> = ilForLoops(il)
        if (loops.size() == 0) {
            return count
        }
        val jumpers: List<List<Int>> = ilForJumpers(il)
        val labelAt: List<Int> = ilForLabelAt(il)
        val insides: List<List<Bool>> = ilForLoopsInside(il, *loops, *jumpers, *labelAt)
        var cache: Dictionary<Str, List<Str>> = Dictionary<Str, List<Str>>()
        var progress: List<Str> = List<Str>()
        var i: Int = 0
        var walked: Bool = false
        while (i < loops.size() && !walked) {
            val inside: List<Bool> = insides[i]
            val source: IlForSource = ilForSource(il, *loops[i], *cache, *progress)
            val refusal: Str = ilForRefusal(
                il, *loops[i], *inside, closures, *source, *cache, *progress
            )
            if (refusal == "" && source.kind != IlForSourceKind.Other
                && source.kind != IlForSourceKind.Unknown
            ) {
                val kept: Str = ilForRewrite(il, *loops[i], *source, facts, ilForReturns(il, *inside))
                if (kept == "") {
                    count++
                    walked = true
                } else {
                    val fileDiag: Str = il.file
                    val lineDiag: Str = il.lines[loops[i].stepAt].toString()
                    diagTrace("walk", `forWalk kept file=@fileDiag line=@lineDiag @kept`)
                }
            }
            i++
        }
        if (!walked) {
            return count
        }
        round++
    }
    return count
}

// Whether any op but the two named reads `slot`.
fun ilForOthersRead(il: *IlBody, slot: Int, exceptA: Int, exceptB: Int): Bool {
    var i: Int = 0
    while (i < il.ops.size()) {
        if (i != exceptA && i != exceptB && ilOpReadsSlot(il, *il.ops[i], slot)) {
            return true
        }
        i++
    }
    return false
}

// The walk's first ops, at the top of the header: what a flattened body re-reads on every
// entry - the address of a range's field, the span from its field, the value form's counter
// from its field where the loop holds a return - then the counter's bump, the template's own
// ops in the indexed form, the walk's in the value form, and the counter back into its field.
fun ilForEmitHeaderTop(
    il: *IlBody, slots: *IlForSlots, bump: *List<IlOp>,
    ops: *List<IlOp>, lines: *List<Int>, cols: *List<Int>, line: Int, col: Int
): Unit {
    if (slots.rangeAddrAt >= 0) {
        ilForPut(ops, lines, cols, il.ops[slots.rangeAddrAt], line, col)
    }
    if (slots.spanObject >= 0) {
        ilForPut(
            ops, lines, cols,
            IlOp(IlOpKind.GetField, ilOps3(slots.iterated, slots.spanObject, slots.spanField)),
            line, col
        )
    }
    if (slots.counterObject >= 0) {
        // A resume enters at the header: the slot is the frame's, the field's what was.
        ilForPut(
            ops, lines, cols,
            IlOp(IlOpKind.GetField, ilOps3(slots.counter, slots.counterObject, slots.counterField)),
            line, col
        )
    }
    if (bump.size() > 0) {
        for (*op in bump) {
            ilForPut(ops, lines, cols, *op, line, col)
        }
    } else {
        ilForPut(
            ops, lines, cols,
            IlOp(
                IlOpKind.BinaryOp,
                ilOps5(
                    slots.counter, ilForPool(il, "+"), slots.counter, ilForLiteral(il, "1"), -1
                )
            ),
            line, col
        )
    }
    if (slots.counterObject >= 0) {
        ilForPut(
            ops, lines, cols,
            IlOp(IlOpKind.SetField, ilOps3(slots.counterObject, slots.counterField, slots.counter)),
            line, col
        )
    }
}

// The test, where the step stood: the condition, its answer in the step's own slot. A range
// makes its value here - `from + c` - and tests it against `to`.
fun ilForEmitTest(
    il: *IlBody, slots: *IlForSlots,
    ops: *List<IlOp>, lines: *List<Int>, cols: *List<Int>, line: Int, col: Int
): Unit {
    if (slots.isSpan) {
        ilForPut(
            ops, lines, cols,
            IlOp(IlOpKind.GetField, ilOps3(slots.len, slots.iterated, ilForPool(il, "len"))),
            line, col
        )
        ilForPut(
            ops, lines, cols,
            IlOp(
                IlOpKind.BinaryOp,
                ilOps5(
                    slots.ok, ilForPool(il, "<"), slots.counter, slots.len, -1
                )
            ),
            line, col
        )
        return
    }
    ilForPut(
        ops, lines, cols,
        IlOp(IlOpKind.GetField, ilOps3(slots.from, slots.iterated, ilForPool(il, "from"))),
        line, col
    )
    ilForPut(
        ops, lines, cols,
        IlOp(
            IlOpKind.BinaryOp,
            ilOps5(slots.elem, ilForPool(il, "+"), slots.from, slots.counter, -1)
        ),
        line, col
    )
    ilForPut(
        ops, lines, cols,
        IlOp(IlOpKind.GetField, ilOps3(slots.to, slots.iterated, ilForPool(il, "to"))),
        line, col
    )
    ilForPut(
        ops, lines, cols,
        IlOp(IlOpKind.BinaryOp, ilOps5(slots.ok, ilForPool(il, "<="), slots.elem, slots.to, -1)),
        line, col
    )
}

// The element, after the test (after the index binding, in the indexed form): the span's
// element by value or by its place; a range's value, made in the test, into the loop
// variable; and in a flattened body the loop variable's field.
fun ilForEmitElement(
    il: *IlBody, slots: *IlForSlots,
    ops: *List<IlOp>, lines: *List<Int>, cols: *List<Int>, line: Int, col: Int
): Unit {
    if (slots.isSpan) {
        if (slots.atPtr >= 0) {
            ilForPut(
                ops, lines, cols,
                IlOp(IlOpKind.Call, ilOps4(slots.elem, slots.atPtr, slots.iterated, slots.counter)),
                line, col
            )
        } else {
            ilForPut(
                ops, lines, cols,
                IlOp(IlOpKind.GetIndex, ilOps4(slots.elem, slots.iterated, slots.counter, slots.get)),
                line, col
            )
        }
    }
    if (slots.elemObject >= 0) {
        ilForPut(
            ops, lines, cols,
            IlOp(IlOpKind.SetField, ilOps3(slots.elemObject, slots.elemField, slots.elem)),
            line, col
        )
    }
}

// The declaration of a receiver method `name` whose receiver takes `base`'s type and whose
// arity is `argCount`: the extraction's spelling rule for a call the walk builds itself.
fun ilForMethodDecl(il: *IlBody, facts: *SemFacts, name: Str, base: Int, argCount: Int): Int {
    if (facts == null) {
        return -1
    }
    val named: *List<Int> = facts.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    val baseType: AstXmlNode = ilVarType(il, base)
    if (xmlIsEmpty(baseType)) {
        return -1
    }
    val recv: AstXmlNode = semResolveTypeAlias(semPointee(*baseType), *facts.types)
    if (xmlIsEmpty(recv)) {
        return -1
    }
    for (index in named) {
        val fact: *SemFnFact = *facts.functions[index]
        if (fact.isNative || xmlIsEmpty(semFnReceiverPattern(fact))) {
            continue
        }
        if (fact.paramCount != argCount) {
            continue
        }
        val pattern: AstXmlNode = semResolveTypeAlias(semFnReceiverPattern(fact), *facts.types)
        if (semUnifyType(pattern, recv, fact.templateParams)) {
            return index
        }
    }
    return -1
}

// The `get` operator an index read of the slot's type spells, as its declaration's index
// into the facts' functions - the extraction's rule for an index syntax (`spellingTarget`):
// the first of the name, not native, declared an operator, whose receiver takes the type,
// both through their aliases. -1 when none is.
//
// The emitter spells a span's read through its pointer when the slot's type node is the
// `Span` itself; typed through an alias (`StrView`) it is not, and the read is the
// operator's call, which the record names. Without one the read would be the raw index, and
// `Span<Char>` has none in C++.
fun ilForGetDecl(il: *IlBody, facts: *SemFacts, base: Int): Int {
    if (facts == null) {
        return -1
    }
    val named: *List<Int> = facts.functionsByName.getPtr("get")
    if (named == null) {
        return -1
    }
    val baseType: AstXmlNode = ilVarType(il, base)
    if (xmlIsEmpty(baseType)) {
        return -1
    }
    val recv: AstXmlNode = semResolveTypeAlias(semPointee(*baseType), *facts.types)
    if (xmlIsEmpty(recv)) {
        return -1
    }
    for (index in named) {
        val fact: *SemFnFact = *facts.functions[index]
        if (fact.isNative || xmlIsEmpty(semFnReceiverPattern(fact))) {
            continue
        }
        if (fact.paramCount != 1) {
            continue
        }
        if (xmlAttr(fact.decl, AstNodeAttributeKind.IsOperator) != "true") {
            continue
        }
        val pattern: AstXmlNode = semResolveTypeAlias(fact.receiver, *facts.types)
        if (semUnifyType(pattern, recv, fact.templateParams)) {
            return index
        }
    }
    return -1
}

// What the machine yields at this loop: its declaration's own answer (`..T`, `..*T`) with
// the arguments the construction bound - the element's type as the machine's step writes it,
// wherever the flattening put the variable. Empty where the record names no declaration, or
// the answer is not a machine's.
fun ilForYieldedNode(il: *IlBody, wrap: *IlMethod, facts: *SemFacts): AstXmlNode {
    if (facts == null || wrap.declAt < 0 || wrap.declAt >= facts.functions.size()) {
        return xmlEmptyNode()
    }
    val fact: *SemFnFact = *facts.functions[wrap.declAt]
    val ret: *AstXmlNode = xmlChildPtr(*fact.decl, AstNodeKind.ReturnType)
    if (xmlKind(ret) != AstNodeCategory.TypeYield) {
        return xmlEmptyNode()
    }
    val yielded: *AstXmlNode = xmlChildPtr(ret, AstNodeKind.Inner)
    if (xmlIsEmpty(yielded)) {
        return xmlEmptyNode()
    }
    val machineNode: AstXmlNode = ilTypeNode(il, wrap.returnType)
    val args: List<AstXmlNode> = xmlChildren(*machineNode, AstNodeKind.TypeArg)
    val params: List<Str> = fact.templateParams
    if (args.size() < params.size()) {
        return xmlEmptyNode()
    }
    var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    var i: Int = 0
    while (i < params.size()) {
        bindings.insert(params[i], args[i])
        i++
    }
    return semSubstitute(yielded, *bindings, *params)
}

// The element's type node: what tells a read by value from a read of the element's place,
// and types the slot and the records the read makes. What the machine yields is the first
// word, read off its declaration. Failing that: the step's own slot, where that slot is the
// loop variable's; the step's record, where the slot is not; and in a body the flattening
// made - where the record says `?` and the slot stood for the variable's field - the type
// pass's answer for the field's name (`IlBody.inferredTypes`). Empty where none knows.
fun ilForElemNode(il: *IlBody, loop: *IlForLoop, step: IlOp, recordType: Int, facts: *SemFacts): AstXmlNode {
    if (step.operands.size() < 4) {
        return xmlEmptyNode()
    }
    val slotNode: AstXmlNode = ilVarType(il, step.operands[3])
    if (!xmlIsEmpty(*slotNode)) {
        return slotNode
    }
    val recordNode: AstXmlNode = ilTypeNode(il, recordType)
    if (!xmlIsEmpty(*recordNode)) {
        return recordNode
    }
    if (loop.elementField < 0 || loop.elementField >= il.pool.size()) {
        return xmlEmptyNode()
    }
    val name: Str = il.pool[loop.elementField]
    val found: *AstXmlNode = il.inferredTypes.getPtr(name)
    if (found == null) {
        return xmlEmptyNode()
    }
    return *found
}

// Whether the loop reads the element's *place*. The machine yields a pointer to what its
// class is parameterized on (the form that binds `*x`), where the value form's machine is
// parameterized on the element itself. So a pointer that *is* the class's own argument - a
// list of pointers, read by value - is the value form, and not this one. Read off the two
// types' texts, no name of the machine's.
fun ilForYieldsPlace(machineNode: AstXmlNode, elemNode: AstXmlNode): Bool {
    if (xmlIsEmpty(*elemNode) || xmlKind(elemNode) != AstNodeCategory.TypePointer) {
        return false
    }
    val elemText: Str = ilTypeText(*elemNode)
    val args: List<AstXmlNode> = xmlChildren(machineNode, AstNodeKind.TypeArg)
    for (*arg in args) {
        if (ilTypeText(arg) == elemText) {
            return false
        }
    }
    return true
}

// One loop rewritten as the counter walk, "" when it is and what is missing when it is not.
// `source` is what it iterates, proved.
//
// The old body is walked once. The machine's construction goes, and with it - in a flattened
// body - the store of the machine into its field, the address of that field, and the slot
// that stood for the loop variable's; the step goes, and the bump leaves the body's start for
// the top of the header. The test stands where the step stood and keeps its answer's slot and
// its exit label, so the exit - and every `break` threaded into it - is as it was.
//
// What a flattened body reads inside the loop is read on every entry to the header, or is a
// field: the resume enters at the header, and anything the preheader put in a slot of the
// step is not there. The span comes from its field, a range's address is taken again, the
// indexed form's counter is the template's own field; the value form's counter is a slot of
// the walk's, which a return in the loop would drop - so there it is kept in the field the
// loop's machine went into, read at the top of the header and written back after the bump
// (`ilForRefusal`, which finds the field recorded or refuses). The verifier says so for
// every slot (`VerifyIl.kt`): a read no write reaches on the resume path fails the
// transpile naming this pass.
//
// `returns`: whether the loop holds a return.
fun ilForRewrite(
    il: *IlBody, loop: *IlForLoop, source: *IlForSource, facts: *SemFacts, returns: Bool
): Str {
    val step: IlOp = il.ops[loop.stepAt]
    val jump: IlOp = il.ops[loop.stepAt + 1]
    if (step.kind != IlOpKind.Call || step.operands.size() < 4
        || jump.kind != IlOpKind.IfFalse || jump.operands.size() < 2
    ) {
        return "shape: the step"
    }
    val stepMethod: *IlMethod = ilMethodOf(il, *il.ops[loop.stepAt])
    if (stepMethod == null || stepMethod.argTypes.size() < 2) {
        return "shape: the step's record"
    }
    // The machine's construction, as the extraction recorded it: what it yields is the
    // element's type.
    val wrap: *IlMethod = ilMethodOf(il, *il.ops[loop.buildAt])
    if (wrap == null || wrap.argTypes.size() < 1) {
        return "shape: the wrap's record"
    }
    val flat: Bool = loop.machineObject >= 0
    val indexed: Bool = ilForIndexed(loop)
    val isSpan: Bool = source.kind == IlForSourceKind.Span
    val exitLabel: Int = jump.operands[1]
    val line: Int = il.lines[loop.stepAt]
    val col: Int = il.cols[loop.stepAt]
    val intType: Int = ilForIntType(il)
    // The element's type decides the read - by value, or the element's place for a pointer -
    // and names the slot and the records the read makes.
    var elemNode: AstXmlNode = ilForYieldedNode(il, wrap, facts)
    if (xmlIsEmpty(*elemNode)) {
        elemNode = ilForElemNode(il, loop, step, stepMethod.argTypes[1], facts)
    }
    if (xmlIsEmpty(*elemNode)) {
        // A range's element is an `Int`, whatever its record says.
        if (source.kind != IlForSourceKind.Range) {
            return "shape: the element's type"
        }
        elemNode = ilForIntNode()
    }
    val elemTyped: Int = ilForType(il, elemNode)
    var declares: List<IlOp> = List<IlOp>()

    // What the loop iterates, as a slot the walk reads the way the test needs it: a span by
    // value - read from its field in a flattened body, and once through a pointer elsewhere -
    // and a range as it stands, a value or a pointer.
    var iterated: Int = loop.source
    var spanObject: Int = -1
    var spanField: Int = -1
    var spanFieldAt: Int = -1
    var spanDeref: Bool = false
    if (isSpan) {
        val srcNode: AstXmlNode = ilVarType(il, loop.source)
        var valueNode: AstXmlNode = srcNode
        if (xmlKind(srcNode) == AstNodeCategory.TypePointer) {
            valueNode = semPointee(*srcNode)
        }
        if (xmlIsEmpty(valueNode)) {
            return "shape: the span's type"
        }
        if (flat) {
            val defAt: Int = ilForLastDef(il, loop.source, loop.buildAt)
            if (defAt < 0) {
                return "shape: the span's field"
            }
            val def: IlOp = il.ops[defAt]
            if (def.kind != IlOpKind.FieldAddr || def.operands.size() < 3) {
                return "shape: the span's field"
            }
            spanObject = def.operands[1]
            spanField = def.operands[2]
            // The address goes only if nothing else reads it.
            if (!ilForOthersRead(il, loop.source, defAt, loop.buildAt)) {
                spanFieldAt = defAt
            }
        }
        if (flat || xmlKind(srcNode) == AstNodeCategory.TypePointer) {
            iterated = ilForFresh(il, *declares, "_sm_sw", ilForType(il, valueNode))
            spanDeref = !flat
        }
    }

    // A range in a flattened body is reached through the address of its field, taken once
    // before the loop. The resume enters at the header, so the address is taken there again,
    // on every entry; the old one goes where nothing else reads it.
    var rangeAddrAt: Int = -1
    var rangeAddrGoes: Bool = false
    if (!isSpan && flat) {
        val defAt: Int = ilForLastDef(il, loop.source, loop.buildAt)
        if (defAt < 0) {
            return "shape: the range's field"
        }
        val def: IlOp = il.ops[defAt]
        if (def.kind != IlOpKind.FieldAddr || def.operands.size() < 3) {
            return "shape: the range's field"
        }
        rangeAddrAt = defAt
        rangeAddrGoes = !ilForOthersRead(il, loop.source, defAt, loop.buildAt)
    }

    // The counter: the template's in the indexed form - where its ops are, at the body's
    // start - and the walk's own in the value form, set to -1 where the machine was built.
    var counter: Int = -1
    var bumpFrom: Int = -1
    var bumpTo: Int = -1
    var bindAt: Int = -1
    if (indexed) {
        if (flat) {
            bumpFrom = loop.stepAt + 2
            bumpTo = loop.stepAt + 4
            counter = il.ops[bumpFrom + 1].operands[0]
            bindAt = ilForBindAt(il, loop, bumpTo)
        } else {
            bumpFrom = loop.stepAt + 2
            bumpTo = loop.stepAt + 2
            bindAt = loop.stepAt + 3
            counter = loop.counter
        }
        if (bumpTo >= il.ops.size() || bindAt >= il.ops.size()) {
            return "shape: the counter's ops"
        }
    } else {
        counter = ilForFresh(il, *declares, "_sm_iw", intType)
    }
    // The value form's counter in a flattened body where the loop holds a return: in the
    // field the machine went into, across the yield (`ilForEmitHeaderTop`).
    var counterObject: Int = -1
    var counterField: Int = -1
    if (flat && !indexed && returns) {
        counterObject = loop.machineObject
        counterField = loop.machineField
    }
    var bump: List<IlOp> = List<IlOp>()
    var b: Int = bumpFrom
    while (b >= 0 && b <= bumpTo) {
        bump.append(IlOp(il.ops[b].kind, il.ops[b].operands))
        b++
    }

    var len: Int = -1
    var from: Int = -1
    var to: Int = -1
    if (isSpan) {
        len = ilForFresh(il, *declares, "_sm_lw", intType)
    } else {
        from = ilForFresh(il, *declares, "_sm_fw", intType)
        to = ilForFresh(il, *declares, "_sm_tw", intType)
    }

    // The element: the step's own slot, or - in a flattened body, where that slot stood for
    // the loop variable's field - a fresh one written on into the field.
    var elem: Int = step.operands[3]
    var elemObject: Int = -1
    var elemField: Int = -1
    if (flat) {
        if (loop.elementObject < 0) {
            return "shape: the element's field"
        }
        elemObject = loop.elementObject
        elemField = loop.elementField
        elem = ilForFresh(il, *declares, "_sm_ew", elemTyped)
    }

    // The pointer form reads the element's place through `atPtr`, as the machine does.
    var atPtr: Int = -1
    if (isSpan) {
        val machineNode: AstXmlNode = ilTypeNode(il, wrap.returnType)
        if (ilForYieldsPlace(*machineNode, *elemNode)) {
            var argTypes: List<Int> = List<Int>()
            argTypes.append(wrap.argTypes[0])
            argTypes.append(intType)
            val atPtrDecl: Int = ilForMethodDecl(il, facts, "atPtr", iterated, 1)
            atPtr = il.methods.size()
            il.methods.append(
                IlMethod(
                    "atPtr", IlMethodKind.Method, 2, wrap.staticBase, elemTyped, elemTyped, argTypes,
                    wrap.packageName, wrap.recvIsValue, "", "", false, "", IlCallSurface.Declared,
                    atPtrDecl, -1, false, false
                )
            )
        }
    }

    // The value form reads the element through the span's `get` operator: its record, built
    // as the extraction builds an index syntax's (`operatorMethod`). The emitter reads the
    // record's declaration; where the slot's type node is the `Span` itself it spells the
    // read through the pointer first, whatever the record says.
    var get: Int = -1
    if (isSpan && atPtr < 0) {
        val at: Int = ilForGetDecl(il, facts, iterated)
        if (at < 0) {
            // No operator is declared: the built-in index spelling, which a span takes only
            // where the emitter sees it as one.
            val readNode: AstXmlNode = ilVarType(il, iterated)
            if (xmlKind(readNode) != AstNodeCategory.TypeGeneric
                || xmlAttr(*readNode, AstNodeAttributeKind.Name) != "Span"
            ) {
                return "shape: the element's read"
            }
        } else {
            val fact: *SemFnFact = *facts.functions[at]
            var recvIsValue: Bool = false
            if (semReceiverParams(*fact.decl) == 0) {
                recvIsValue = true
            } else {
                recvIsValue = !ilIsReceiverRef(semExtensionReceiver(*fact.decl))
            }
            var argTypes: List<Int> = List<Int>()
            argTypes.append(il.vars[iterated].typeIndex)
            argTypes.append(intType)
            get = il.methods.size()
            il.methods.append(
                IlMethod(
                    "get", IlMethodKind.Method, 2, -1, elemTyped, elemTyped, argTypes, fact.packageName,
                    recvIsValue, "", ilWritesOf("get", *argTypes, il, fact.decl),
                    bpGrowsMark(fact.decl), "", IlCallSurface.Declared, at, -1, false,
                    ilCallUnplaced("get", AstNodeCategory.ExprMember, IlCallSurface.Declared)
                )
            )
        }
    }

    val slots: IlForSlots = IlForSlots(
        iterated, counter, step.operands[0], exitLabel,
        len, spanObject, spanField, spanFieldAt, rangeAddrAt, rangeAddrGoes, from, to,
        elem, elemObject, elemField, counterObject, counterField, atPtr, get, bumpFrom, bumpTo,
        bindAt, isSpan
    )

    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    // The machine the construction made, as a slot of the old body.
    val built: Int = il.ops[loop.buildAt].operands[0]
    for (d in declares) {
        ilForPut(*ops, *lines, *cols, d, 0, 0)
    }
    val groupLo: Int = loop.groupAt
    val last: Int = loop.stepAt
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: IlOp = il.ops[i]
        val atLine: Int = il.lines[i]
        val atCol: Int = il.cols[i]
        if (i == loop.buildAt || (flat && i == loop.machineStoreAt)) {
            // The machine's construction and its store: the walk's counter is set where the
            // later of the two stood, and a span behind a pointer is read through once.
            if (i == loop.buildAt && spanDeref) {
                ilForPut(
                    *ops, *lines, *cols, IlOp(IlOpKind.Deref, ilOps2(iterated, loop.source)),
                    atLine, atCol
                )
            }
            if ((flat && i == loop.machineStoreAt) || (!flat && i == loop.buildAt)) {
                if (!indexed) {
                    ilForPut(
                        *ops, *lines, *cols,
                        IlOp(IlOpKind.SetVar, ilOps2(counter, ilForLiteral(il, "-1"))),
                        atLine, atCol
                    )
                    if (counterObject >= 0) {
                        ilForPut(
                            *ops, *lines, *cols,
                            IlOp(
                                IlOpKind.SetField,
                                ilOps3(counterObject, counterField, counter)
                            ),
                            atLine, atCol
                        )
                    }
                }
            }
            i++
            continue
        }
        if (i == spanFieldAt) {
            i++
            continue
        }
        // The range's address, which the top of the header takes.
        if (rangeAddrGoes && i == rangeAddrAt) {
            i++
            continue
        }
        // The machine's own declaration.
        if (!flat && op.kind == IlOpKind.Declare && ilOperandAt(op.operands, 0) == loop.machine) {
            i++
            continue
        }
        // The step's group: in a flattened body the machine field's address and the slot
        // standing for the loop variable's field.
        if (flat && i >= groupLo && i < last) {
            i++
            continue
        }
        // The bump, which the header takes.
        if (indexed && i >= bumpFrom && i <= bumpTo) {
            i++
            continue
        }
        if (i == last) {
            if (loop.headAt < 0) {
                ilForEmitHeaderTop(il, *slots, *bump, *ops, *lines, *cols, line, col)
            }
            ilForEmitTest(il, *slots, *ops, *lines, *cols, line, col)
            i++
            continue
        }
        if (i == last + 1) {
            ilForPut(*ops, *lines, *cols, jump, atLine, atCol)
            // The value form's element, and the indexed form's where no binding stands to
            // take it after itself: the loop variable's field, written before anything of
            // the body reads it.
            if (!indexed || bindAt < 0) {
                ilForEmitElement(il, *slots, *ops, *lines, *cols, line, col)
            }
            i++
            continue
        }
        if (i == loop.headAt) {
            ilForPut(*ops, *lines, *cols, op, atLine, atCol)
            ilForEmitHeaderTop(il, *slots, *bump, *ops, *lines, *cols, line, col)
            i++
            continue
        }
        if (indexed && i == bindAt) {
            ilForPut(*ops, *lines, *cols, op, atLine, atCol)
            ilForEmitElement(il, *slots, *ops, *lines, *cols, line, col)
            i++
            continue
        }
        ilForPut(*ops, *lines, *cols, op, atLine, atCol)
        i++
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
    var left: List<Int> = List<Int>()
    left.append(built)
    left.append(step.operands[2])
    left.append(loop.source)
    ilForDropDeadDeclares(il, *left, flat)
    if (flat) {
        // The machine's field of the state object: nothing reads the machine now. Where the
        // counter is kept there, the field is the counter's.
        val fieldKey: Str = ilForWalkFieldKey(il, *loop)
        ilForWalkDeadFields.insert(fieldKey, true)
        if (counterObject >= 0) {
            ilForWalkCounterFields.insert(fieldKey, true)
        }
    }
    return ""
}

// The state object's fields the rewrite leaves dead, as keys (`<class>|<field>`): in a
// flattened body a loop's machine went into a field, and a loop walked puts nothing there.
// The prototype pass leaves each out of the class it writes (`Emitter.cgWalkedFieldDead`),
// so that a machine no form builds any more is not named by a struct that stays. Filled
// with the walk on, from the planning stage on (`planProgramBodies`, which starts it
// empty); a body written again appends what it appended.
var ilForWalkDeadFields: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// The state object's fields the rewrite keeps a counter in, as the same keys: a flattened
// body's value-form loop that holds a return keeps its counter in the field its machine
// went into - dead as a machine's - across the yield. The prototype pass writes the field
// an `Int` there (`Emitter.cgWalkedCounterField`). The record is the planning stage's: it is
// the first walk over a body and the only one before the state class is written, and after
// it the field is there exactly when it was recorded (`ilForRefusal`).
var ilForWalkCounterFields: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// Whether the planning stage has had every body it takes (`ilForWalkPlanEnd`). Until then a
// walk records what it needs; from then on it finds it or refuses.
var ilForWalkPlanned: Bool = false

fun ilForWalkPlanBegin(): Unit {
    ilForWalkDeadFields = Dictionary<Str, Bool>()
    ilForWalkCounterFields = Dictionary<Str, Bool>()
    ilForWalkPlanned = false
}

fun ilForWalkPlanEnd(): Unit {
    ilForWalkPlanned = true
}

// A flattened loop's machine field of the state object, as the tables' key.
fun ilForWalkFieldKey(il: *IlBody, loop: *IlForLoop): Str {
    return ilForWalkClassOf(il.symbol) + "|" + ilPoolText(il, loop.machineField)
}

// Whether the planning stage recorded the counter's field for this loop.
fun ilForWalkCounterField(il: *IlBody, loop: *IlForLoop): Bool {
    return ilForWalkCounterFields.has(ilForWalkFieldKey(il, *loop))
}

// The class a flattened body is a method of: its symbol's head, before `::`.
fun ilForWalkClassOf(symbol: Str): Str {
    val at: Int = symbol.find("::")
    if (at < 0) {
        return symbol
    }
    return symbol.substr(0, at)
}

// Whether `slot` is one of `left`.
fun ilForLeftHas(left: *List<Int>, slot: Int): Bool {
    for (item in left) {
        if (item == slot) {
            return true
        }
    }
    return false
}

// The index binding of a flattened body: the counter's field read into a slot again and
// stored on into a field of the same object, the two ops right after the write-back - asked
// by what they are, not by where they stand. The template makes a binding for the syntax's
// index (`for ((x, i) in xs)`), and the flattening leaves none to an index nothing reads: the
// counter is still the template's field there, so the loop is the indexed form all the same,
// and the answer is -1 - the element follows the test itself, where nothing of the body
// stands before it. (Read by its offset instead, the binding was whatever came fifth after
// the step: a generator's first read of the loop variable, answered a step late; an inner
// loop's label, and the element inside that loop - a read of the walk's slots after a resume
// had dropped them.) The slot form's binding is the finding's own (`ilForCounter` reads it
// right after the bump, and no binding there is no counter: the value form, with its own).
fun ilForBindAt(il: *IlBody, loop: *IlForLoop, bumpTo: Int): Int {
    val readAt: Int = bumpTo + 1
    if (readAt + 1 >= il.ops.size()) {
        return -1
    }
    val read: IlOp = il.ops[readAt]
    if (read.kind != IlOpKind.GetField || read.operands.size() < 3
        || read.operands[1] != loop.counterObject || read.operands[2] != loop.counterField
    ) {
        return -1
    }
    val write: IlOp = il.ops[readAt + 1]
    if (write.kind != IlOpKind.SetField || write.operands.size() < 3
        || write.operands[0] != loop.counterObject || write.operands[2] != read.operands[0]
    ) {
        return -1
    }
    return readAt + 1
}

// The declarations, in a flattened body, of the slots the machine left - the machine the
// flattening built, the address of its field, and the address of the span's field - once
// nothing reads them. A declaration nothing reads is harmless and is not the program's: it
// goes, so the walk leaves no slot of the machine's behind.
fun ilForDropDeadDeclares(il: *IlBody, left: *List<Int>, flat: Bool): Unit {
    if (!flat) {
        return
    }
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: IlOp = il.ops[i]
        if (op.kind == IlOpKind.Declare && op.operands.size() >= 1
            && ilForLeftHas(left, op.operands[0])
            && !ilForOthersRead(il, op.operands[0], -1, -1)
        ) {
            i++
            continue
        }
        ops.append(op)
        lines.append(il.lines[i])
        cols.append(il.cols[i])
        i++
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
}
