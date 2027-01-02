// WidenIndexIl.kt: the index widths on the form. An `Int` slot that nothing reads as a number -
// a compiler-made temporary every read takes as the index of a pointer or a span (`r0[x - 1]`:
// `_sm_expr21 = x - 1`, written by the arithmetic and read by the indexing alone), or the loop's
// counter and its bound - is declared `Int64` instead: the value is the same (every write stored
// an `Int`), and the index the C++ spells is a pointer-wide one. That is what MSVC's
// auto-vectorizer asks of the offsets beside a loop's counter: a 32-bit temporary between the
// counter and the load is its reason 1300, and bench `blur`'s stencil through row views is
// refused for it; with the widths, the same loop vectorizes.
//
// The counter and its bound go with the temporaries. Under whole-program optimization (`/GL`, the
// bench's flags) the function is inlined, its trip count becomes a constant, and the vectorizer
// refuses the loop over a 32-bit counter (reason 1300, "little or no computation") however wide
// the temporaries are; and a counter widened alone is refused again (1302) beside an `Int` bound,
// since the comparison would widen at every iteration. So the rule is one for all of them: an
// `Int` slot the frame owns whose every read is an index of a widened base, an operand of the
// built-in `+`/`-`/`*` writing such a slot, or one side of a built-in comparison whose other side
// is such a slot or a literal. Nothing else moves: a slot any other op reads - as a call's
// argument, in a cast, a pack item, a return - keeps its type, and so does one compared with a
// slot that does. An argument is never one: its type is the signature's. And only what reaches an
// index is widened; a counter nothing indexes with is left as declared.
//
// One comparison is not a counter's: inside a loop, the loop must write one of the two and not
// the other - the counter, against a bound it leaves alone. A bound the loop writes itself is one
// C++ loads at every iteration (a for-walk's `.len`, `while (i < view.len)`), and there the
// widened loop is the worse one: MSVC vectorizes bench `sum`'s scan over a span at the `Int`
// counter (103 ms) and refuses it widened (reason 1302, 140 ms), so such a loop is left as it
// was. The stencil's loop - `x < w - 1`, the bound computed once before the loop - is the one
// that needs the width.

package linear

import common

// The element a widened temporary may index: a scalar, whose pointer C++ indexes with any
// integer width. A `Str`, a `List` or an `Array` takes an `Int` by its own signature, and a
// record is not indexed at all.
fun ilWidenElementOk(text: Str): Bool {
    return text == "Char" || text == "Int" || text == "Int8" || text == "Int16" || text == "Int32"
        || text == "Int64" || text == "Bool" || text == "Float32" || text == "Float64"
}

// The type inside `Span<...>`, or "" for any other spelling.
fun ilWidenSpanElement(text: Str): Str {
    if (text.size() < 7 || !text.startsWith("Span<") || !text.endsWith(">")) {
        return ""
    }
    return text.substr(5, text.size() - 6)
}

// Whether the slot `base` is indexed through a pointer in the C++: a raw pointer to a scalar
// (`*Char`), which the emitter spells `base[i]`, or a span over one (`Span<Char>`, `StrView`),
// which it spells `base.ptr[i]` (`ilIndexText`); or a base with a declared index operator that is
// not one of the containers (`ilWidenContainer`) - unsafe's `ByteView`, whose `get`/`set` are raw
// C++ over a byte pointer and take the temporary as declared.
// The bases a declared index operator indexes by an `Int` in C++: the text and the containers.
// A pointer to one (`(*text)[i]`) is the same.
fun ilWidenContainer(text: Str): Bool {
    var inner: Str = text
    if (inner.size() > 1 && inner[0] == '*') {
        inner = inner.substr(1, inner.size() - 1)
    }
    return inner == "Str" || inner.startsWith("List<") || inner.startsWith("Array<")
        || inner.startsWith("Dictionary<") || inner.startsWith("SmallVector<")
        || inner.startsWith("PList<")
}

fun ilWidenBaseOk(il: *IlBody, op: *IlOp, base: Int): Bool {
    if (base < 0 || base >= il.vars.size()) {
        return false
    }
    val text: Str = ilTypeText(ilVarType(il, base))
    if (op.operands.size() > 3 && op.operands[3] >= 0 && op.operands[3] < il.methods.size()) {
        // A declared index operator: unsafe's `ByteView.get`, raw C++ over a byte pointer whose
        // index is pointer-wide, takes the temporary as declared; a container's narrows it back
        // at the call, to no gain.
        return !ilWidenContainer(text)
    }
    if (text.size() > 1 && text[0] == '*') {
        return ilWidenElementOk(text.substr(1, text.size() - 1))
    }
    if (text == "StrView") {
        return true
    }
    val element: Str = ilWidenSpanElement(text)
    return element != "" && ilWidenElementOk(element)
}

// Whether operand `j` of `op` is an index position: `GetIndex`'s and `IndexAddr`'s third
// operand, `SetIndex`'s second.
fun ilWidenIndexAt(op: *IlOp, j: Int): Bool {
    if (op.kind == IlOpKind.GetIndex || op.kind == IlOpKind.IndexAddr) {
        return j == 2 && op.operands.size() > 2
    }
    if (op.kind == IlOpKind.SetIndex) {
        return j == 1 && op.operands.size() > 1
    }
    return false
}

// The slot an index op's base names: `GetIndex`'s and `IndexAddr`'s second operand, `SetIndex`'s
// first, or -1.
fun ilWidenBaseOf(op: *IlOp): Int {
    if ((op.kind == IlOpKind.GetIndex || op.kind == IlOpKind.IndexAddr) && op.operands.size() > 2) {
        return op.operands[1]
    }
    if (op.kind == IlOpKind.SetIndex && op.operands.size() > 1) {
        return op.operands[0]
    }
    return -1
}

// The built-in arithmetic a widened slot may be written by: `+`, `-`, `*`, and their compound
// spellings, which the emitter folds to the same binary.
fun ilWidenArithmetic(symbol: Str): Bool {
    return symbol == "+" || symbol == "-" || symbol == "*" || symbol == "+=" || symbol == "-="
        || symbol == "*="
}

// The built-in comparison two widened slots, or a slot and a literal, may stand in.
fun ilWidenCompare(symbol: Str): Bool {
    return symbol == "<" || symbol == "<=" || symbol == ">" || symbol == ">=" || symbol == "=="
        || symbol == "!="
}

// The operator symbol of a built-in binary op (no declared operator answers it), "" for any
// other op.
fun ilWidenSymbol(il: *IlBody, op: *IlOp): Str {
    if (op.kind != IlOpKind.BinaryOp || op.operands.size() < 5 || op.operands[4] != -1) {
        return ""
    }
    if (op.operands[1] < 0 || op.operands[1] >= il.pool.size()) {
        return ""
    }
    return il.pool[op.operands[1]]
}

// Whether operand `j` of `op` is an `Int` literal.
fun ilWidenIntLiteral(il: *IlBody, op: *IlOp, j: Int): Bool {
    if (j >= op.operands.size() || op.operands[j] >= 0) {
        return false
    }
    return ilLiteralKindOfText(ilLiteralText(il, op.operands[j])) == IlLiteralKind.Int
}

// Whether `op` is the arithmetic a widened slot may feed: the built-in `+`, `-`, `*` over two
// `Int`s or literals, writing a candidate - the one shape whose `Int64` spelling is the same
// value whatever the operands were, and so the one read of a slot that is not an index and still
// no use of it as a number.
fun ilWidenWriteOk(il: *IlBody, op: *IlOp): Bool {
    if (op.kind != IlOpKind.BinaryOp || op.operands.size() < 4) {
        return false
    }
    if (!ilWidenArithmetic(ilWidenSymbol(il, op))) {
        return false
    }
    var j: Int = 2
    while (j < 4) {
        val operand: Int = op.operands[j]
        if (operand >= 0) {
            if (operand >= il.vars.size() || ilTypeName(il, il.vars[operand].typeIndex) != "Int") {
                return false
            }
        } else if (ilLiteralKindOfText(ilLiteralText(il, operand)) != IlLiteralKind.Int) {
            return false
        }
        j++
    }
    return true
}

// The slot `op` writes, by the facts' own list (a declaration writes nothing), or -1.
fun ilWidenWritten(facts: IlFacts, at: Int): Int {
    if (at < 0 || at >= facts.writes.size() || facts.writes[at].size() == 0) {
        return -1
    }
    return facts.writes[at][0]
}

// Whether operand `j` of `op` is a slot read: a `Var`/`Value` position naming a slot. A `Text`
// or `Operator` position carries a pool or a method index, which counts as no slot however it
// compares with one - a symbol's pool index is a counter's slot number as often as not.
fun ilWidenReadAt(op: *IlOp, j: Int): Bool {
    if (j <= 0 || j >= op.operands.size() || op.operands[j] < 0) {
        return false
    }
    val kind: IlOperandKind = ilOperandKind(op, j)
    return kind == IlOperandKind.Var || kind == IlOperandKind.Value
}

// Whether operand `j` of `op` hands its slot to a callee to write (`Out`): a slot widened would
// be written through a pointer of the type it had.
fun ilWidenHandsOut(op: *IlOp, j: Int): Bool {
    if (j <= 0 || j >= op.operands.size() || op.operands[j] < 0) {
        return false
    }
    return ilOperandKind(op, j) == IlOperandKind.Out
}

// Whether some instruction inside `loop` writes `slot`.
fun ilWidenWrittenIn(loop: IlSpanLoop, writers: *List<List<Int>>, slot: Int): Bool {
    if (slot < 0 || slot >= writers.size()) {
        return false
    }
    for (at in writers[slot]) {
        if (at >= 0 && at < loop.inside.size() && loop.inside[at]) {
            return true
        }
    }
    return false
}

// Whether the candidates at `j` and its far side may stand in the comparison `op` at `at`: a
// counter against its bound. Outside every loop, any two may. Inside one, the loop must not
// write both - a bound the loop writes is a bound C++ loads at every iteration (a for-walk's
// `.len`, `while (i < view.len)`), and MSVC refuses the widened loop over it (reason 1302)
// where the `Int` counter's loop it vectorizes: the loop is left as it was.
fun ilWidenBoundHeld(
    loops: *List<IlSpanLoop>, loopOf: *List<Int>, writers: *List<List<Int>>, at: Int, a: Int, b: Int
): Bool {
    val loop: Int = loopOf[at]
    if (loop < 0) {
        return true
    }
    val inside: IlSpanLoop = loops[loop]
    return !(ilWidenWrittenIn(inside, writers, a) && ilWidenWrittenIn(inside, writers, b))
}

// The body with its index-only counters and temporaries widened; whether any was.
fun ilWidenIndex(il: *IlBody): Bool {
    if (il.vars.size() == 0 || il.ops.size() == 0) {
        return false
    }
    val facts: IlFacts = ilFactsOf(il)
    // A candidate: an `Int` slot the frame owns (a local, a compiler-made temporary), with every
    // read one of the positions below. What writes it need not be a shape: the frame typed the
    // slot `Int`, so every write stores an `Int` value, which the wider slot holds as it is - a
    // field read (`range.to`, `view.len`), a call's answer, a copy, the arithmetic. One pass over
    // the ops drops what another had accepted - a compare falls with either of its operands, and
    // a temporary fed by a slot falls with it - so the ops are read until nothing drops.
    var candidate: List<Bool> = List<Bool>(il.vars.size(), false)
    var slot: Int = 0
    while (slot < il.vars.size()) {
        if (il.vars[slot].kind != IlVarKind.Argument
            && ilTypeName(il, il.vars[slot].typeIndex) == "Int"
        ) {
            candidate[slot] = true
        }
        slot++
    }
    // The loops, the innermost one each instruction is in (-1 outside them all), and the
    // instructions writing each slot: what the comparison rule below reads.
    val loops: List<IlSpanLoop> = ilSpanLoops(il)
    var loopOf: List<Int> = List<Int>(il.ops.size(), -1)
    var l: Int = 0
    while (l < loops.size()) {
        var at: Int = 0
        while (at < il.ops.size()) {
            if (loops[l].inside[at]) {
                loopOf[at] = l
            }
            at++
        }
        l++
    }
    var writers: List<List<Int>> = List<List<Int>>(il.vars.size(), List<Int>())
    var w: Int = 0
    while (w < facts.writes.size()) {
        for (writtenIn in facts.writes[w]) {
            if (writtenIn >= 0 && writtenIn < writers.size()) {
                writers[writtenIn].append(w)
            }
        }
        w++
    }
    // What each instruction is, read once for both rounds below: whether it is the arithmetic a
    // candidate may feed, whether a built-in comparison, whether its base is one whose index is
    // spelled pointer-wide, and the slot it writes.
    val count: Int = il.ops.size()
    var arithmetic: List<Bool> = List<Bool>(count, false)
    var comparison: List<Bool> = List<Bool>(count, false)
    var baseOk: List<Bool> = List<Bool>(count, false)
    var writtenBy: List<Int> = List<Int>(count, -1)
    var at: Int = 0
    while (at < count) {
        val op: *IlOp = *il.ops[at]
        arithmetic[at] = ilWidenWriteOk(il, op)
        comparison[at] = ilWidenCompare(ilWidenSymbol(il, op))
        val base: Int = ilWidenBaseOf(op)
        baseOk[at] = base >= 0 && ilWidenBaseOk(il, *op, base)
        writtenBy[at] = ilWidenWritten(facts, at)
        at++
    }
    var changed: Bool = true
    while (changed) {
        changed = false
        var i: Int = 0
        while (i < count) {
            val op: *IlOp = *il.ops[i]
            // Every operand position that names a candidate: an index of a widened base; an
            // operand of the arithmetic writing a candidate; one side of a built-in comparison
            // whose other side is an `Int` literal or a candidate the loop holds apart
            // (`ilWidenBoundHeld`). A read of any other kind, or a position that hands the slot
            // to a callee to write, takes it off the list.
            val written: Int = writtenBy[i]
            val feeds: Bool = arithmetic[i] && written >= 0 && written < candidate.size()
                && candidate[written]
            val compare: Bool = comparison[i]
            var j: Int = 1
            while (j < op.operands.size()) {
                val operand: Int = op.operands[j]
                if (operand >= 0 && operand < candidate.size() && candidate[operand]
                    && (ilWidenReadAt(op, j) || ilWidenHandsOut(op, j))
                ) {
                    val asIndex: Bool = ilWidenIndexAt(op, j) && baseOk[i]
                    // The other side of the comparison (the operands are 2 and 3).
                    var other: Int = 2
                    if (j == 2) {
                        other = 3
                    }
                    val farSide: Int = op.operands[other]
                    val asCompare: Bool = compare && (j == 2 || j == 3)
                        && (ilWidenIntLiteral(il, op, other)
                            || (farSide >= 0 && farSide < candidate.size() && candidate[farSide]
                                && ilWidenBoundHeld(*loops, *loopOf, *writers, i, operand, farSide)))
                    if (ilWidenHandsOut(op, j) || (!asIndex && !feeds && !asCompare)) {
                        candidate[operand] = false
                        changed = true
                    }
                }
                j++
            }
            i++
        }
    }
    // What is widened: the candidates that reach an index - read as one, or feeding (through
    // the arithmetic, or as the other side of a compare) a candidate that does. One that reaches
    // none (a dead temporary, or a counter nothing indexes with) keeps its type: nothing is
    // gained, and the type is left as it was declared.
    var connected: List<Bool> = List<Bool>(il.vars.size(), false)
    changed = true
    while (changed) {
        changed = false
        var i: Int = 0
        while (i < count) {
            val op: *IlOp = *il.ops[i]
            val written: Int = writtenBy[i]
            val feeds: Bool = arithmetic[i] && written >= 0 && written < connected.size()
                && connected[written]
            val compare: Bool = comparison[i]
            var j: Int = 1
            while (j < op.operands.size()) {
                val operand: Int = op.operands[j]
                if (operand >= 0 && operand < candidate.size() && candidate[operand]
                    && !connected[operand] && ilWidenReadAt(op, j)
                ) {
                    val asIndex: Bool = ilWidenIndexAt(op, j) && baseOk[i]
                    var other: Int = 2
                    if (j == 2) {
                        other = 3
                    }
                    val beside: Bool = compare && (j == 2 || j == 3)
                        && op.operands[other] >= 0 && op.operands[other] < connected.size()
                        && connected[op.operands[other]]
                    if (asIndex || feeds || beside) {
                        connected[operand] = true
                        changed = true
                    }
                }
                j++
            }
            i++
        }
    }
    var widened: Bool = false
    slot = 0
    while (slot < il.vars.size()) {
        if (candidate[slot] && connected[slot]) {
            il.vars[slot].typeIndex = ilForType(il, ilNamedTypeNode("Int64"))
            widened = true
        }
        slot++
    }
    return widened
}

// The unit's body and every lambda's, widened.
fun ilWidenIndexUnit(unit: *IlUnit): Bool {
    var widened: Bool = ilWidenIndex(*unit.body)
    for (*lambda in unit.lambdas) {
        if (ilWidenIndex(lambda)) {
            widened = true
        }
    }
    return widened
}

// The index widths, on by default; `--no-index-widths` turns them off - the escape hatch if a
// widened slot is ever wrong, as `--no-for-walk` is.
var ilIndexWidthsFlag: Bool = true

fun ilIndexWidths(): Bool {
    return ilIndexWidthsFlag
}

fun ilSetIndexWidths(value: Bool): Unit {
    ilIndexWidthsFlag = value
}
