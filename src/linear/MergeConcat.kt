// MergeConcat.kt
//
// The IL's n-ary concatenation (impl_specs/linear-il.md, "Concat"): a `+` chain over `Str` and
// an `fmtStr` (or an `fmtStrWith` whose separator is a literal) become *one* `Concat`
// instruction over every part, which the emitter expands into one length sum, one `resize`
// and one slot write per part, through a pointer
// that advances (src/rtl/_res.md's `strcat` section). The language's `+` is binary, so the lowerer
// leaves `a + b + c` as two instructions with a `Str` temporary between them, and an `fmtStr` call
// re-scans its format at run time; merging both back lets the emitter sum the lengths once, allocate
// once and write each part once.
//
// Three shapes are rewritten, and each *refuses* rather than guesses:
//
//   t = a + b                       (a `Str` temp, read exactly once)
//   s = t + c            ->   s = Concat(a, b, c)
//
//   t = n.toString()                (a number's text, read exactly once)
//   s = t + c            ->   s = Concat(n, c)
//
//   Pack   base, item...            (the `*List<Str>` an `fmtStr`/`fmtStrWith` argument packs into)
//   Deref  list, base
//   Call   s, fmtStr, "<fmt>", list
//   Call   s, fmtStrWith, '<sep>', "<fmt>", list
//                        ->   s = Concat(piece0, item0, ..., pieceN)
//
// A *part* is what the emitter can append: an owned `Str`, a `Char`, a `StrView` from the program's
// *pool* (a literal), or - only from a fold - a number or a bool (`ilConcatPartText`,
// src/codegen/IlCodeGen.kt). A `StrView` *slot* refuses the chain, because a view may look into
// the very `Str` the concat writes into, and so does a `+` operand that is a number: `s + n` in C++
// appends `(char) n`, one byte, and that must stay - only a fold may turn a number into its digits.
// A `Char` and a float fold are refused too: `Char`'s C++ type is `Int8`, so "one character" and "a
// number" would be one part kind, and a float's length is only known by formatting it.
//
// The *destination* is what the emitter writes into where the instruction stands, so it has to be a
// slot with a declaration of its own (a slot without one is declared by the instruction that assigns
// it, and this instruction is not one assignment any more), and the chain may read it at most once,
// as its *first* part: that is `s = s + x`, where the bytes already there are exactly what the rest
// is appended to, so the emitter need not clear and copy them.
//
// A call the fusion declines is answered by the runtime's `fmtStr`, which reads the `Pack`'s
// list - and that list holds `Str`s, whoever fills it: an item of a type the concatenation
// appends, left standing as it was, reached C++ as `List<Str>{n}`, a *count* and not a
// string. So after the fusion every such item of a pack into a `List<Str>` is made its text,
// one `Concat` of the item alone (`ilPackItemsText`), spelled by the expansion that writes
// it inside a fused chain. A literal number or bool never comes that far - the constants
// pass makes it a string (`ilStringified`, ConstIl.kt) - and an item of any other type is
// its `toString` before there is a pack at all (`ilStringItem`, LinearFormExpr.kt).

package linear
import compiler

import common

// The C++ symbol every fused body reaches, and the name the emitter records as reached: the
// `strcat` section's primitives are reached by it alone (src/rtl/rtl.kt), because the
// emitter writes those symbols itself and no program names one.
fun ilConcatSymbol(): Str {
    return "strAddInt"
}

// The slot an instruction writes, or -1 when it writes memory or jumps instead.
fun ilConcatDst(op: *IlOp): Int {
    if (!ilWritesDestination(op.kind) || op.operands.size() == 0) {
        return -1
    }
    return op.operands[0]
}

// How many operand positions read each slot: the same rule `ilAnalyze` counts with, so a
// slot this pass consumes is one the codegen would fold or declare.
fun ilConcatUseCounts(il: *IlBody): List<Int> {
    var counts: List<Int> = List<Int>()
    var i: Int = 0
    while (i < il.vars.size()) {
        counts.append(0)
        i++
    }
    i = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind != IlOpKind.Declare && op.kind != IlOpKind.DeclareInit) {
            val dst: Int = ilConcatDst(op)
            var j: Int = 0
            while (j < op.operands.size()) {
                var read: Bool = true
                if (j == 0 && dst >= 0) {
                    read = false
                }
                val kind: IlOperandKind = ilOperandKind(op, j)
                if (kind != IlOperandKind.Var && kind != IlOperandKind.Value) {
                    read = false
                }
                if (read) {
                    val operand: Int = op.operands[j]
                    if (operand >= 0 && operand < counts.size()) {
                        counts[operand]++
                    }
                }
                j++
            }
        }
        i++
    }
    return counts
}

// Whether a format text is one the fusion may split: a string literal. Escapes are fine,
// because the split never decodes: the pieces are the source's own substrings re-pooled as
// written (so each decodes exactly as the whole literal would have), and the item count is
// checked against the *source's* separator bytes - an escape cannot hide one, since the
// bytes of `\x7C` are not a `|` byte, and a template whose source and decoded counts could
// disagree is one whose separators were never spelled as separators at all.
fun ilConcatSplittable(text: *Str): Bool {
    if (text.size() < 2 || text[0] != '\"' || text[text.size() - 1] != '\"') {
        return false
    }
    return true
}

// Whether a type node is a handle (`*T`/`&T`) rather than a value: what a `toString` reads
// its receiver through when the receiver is a field.
fun ilConcatIsHandle(typeNode: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(typeNode)
    return kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference
}

// The type of the *value* a slot holds, its handle peeled away: what an append writes, and
// what decides which `simse_str*` pair spells it (the emitter's `ilConcatStatements`).
fun ilConcatValueText(il: *IlBody, operand: Int): Str {
    if (operand < 0 || operand >= il.vars.size()) {
        return ""
    }
    val typeNode: AstXmlNode = ilVarType(il, operand)
    if (xmlIsEmpty(typeNode)) {
        return ""
    }
    if (!ilConcatIsHandle(*typeNode)) {
        return ilTypeText(*typeNode)
    }
    val inner: AstXmlNode = xmlChild(typeNode, AstNodeKind.Inner)
    if (xmlIsEmpty(inner)) {
        return ""
    }
    return ilTypeText(*inner)
}

// The kinds a number or a bool part can be: the ones the `strcat` section has a *count* and
// a *write* for. A number part is a folded `toString` receiver or a `fmtStr` item; a bool is
// always such a receiver (its `toString` is folded too, and written as a `StrView`).
fun ilConcatNumberOk(text: Str): Bool {
    return text == "Int8" || text == "Int16" || text == "Int32" || text == "Int64"
            || text == "Int" || text == "Bool"
}

// Whether a concatenation appends a value of a type as a part: a `Str`, a `Char`, or one of
// the numbers and the bool. What an `fmtStr`/`fmtStrWith` item may stand as (`ilStringItem`
// leaves it, LinearFormExpr.kt); any other type is the item's `toString` there.
fun ilConcatAppends(text: Str): Bool {
    return text == "Str" || text == "Char" || ilConcatNumberOk(text)
}

// Whether a `+` operand may be a part *without* a fold: a literal, or a `Str`/`Char` value.
// A `StrView` value is refused (it could look into the destination) and so is a number
// (`s + n` appends `(char) n`, which is not the same as its digits).
fun ilConcatOperandOk(il: *IlBody, operand: Int): Bool {
    if (operand < 0) {
        return ilConcatConstantOk(il, operand)
    }
    if (operand >= il.vars.size()) {
        return false
    }
    val typeNode: AstXmlNode = ilVarType(il, operand)
    if (xmlIsEmpty(typeNode) || ilConcatIsHandle(typeNode)) {
        return false
    }
    val text: Str = ilTypeText(typeNode)
    return text == "Str" || text == "Char"
}

// A literal part: the pool's own first character says which kind it is.
fun ilConcatConstantOk(il: *IlBody, operand: Int): Bool {
    val index: Int = -1 - operand
    if (index < 0 || index >= il.pool.size()) {
        return false
    }
    val text: Str = il.pool[index]
    if (text.size() == 0) {
        return false
    }
    return text[0] == '\"' || text[0] == '\''
}

// Whether a *part* may be appended, as the emitter must spell it: a literal, a `Str`/`Char`
// value, or a number/bool (a value, or a handle a `toString` read through - a field's
// receiver - which has no text of its own to alias).
fun ilConcatPartOk(il: *IlBody, operand: Int): Bool {
    if (operand < 0) {
        return ilConcatConstantOk(il, operand)
    }
    if (operand >= il.vars.size()) {
        return false
    }
    val text: Str = ilConcatValueText(il, operand)
    if (text == "Str" || text == "Char") {
        return !ilConcatIsHandle(ilVarType(il, operand))
    }
    return ilConcatNumberOk(text)
}

// Whether a `toString` receiver may be folded into its digits: a number or a bool (see the
// header for why a `Char` and the floats are not).
fun ilConcatFoldOk(il: *IlBody, operand: Int): Bool {
    return ilConcatNumberOk(ilConcatValueText(il, operand))
}

// The destination may not be read by the parts - the fresh shape clears it, and the
// in-place one appends to it - except as the *first* part of the in-place shape
// (`s = s + x`), whose bytes are exactly what the rest is appended to.
fun ilConcatDstOk(dst: Int, parts: *List<Int>): Bool {
    var seen: Int = 0
    var first: Bool = false
    var i: Int = 0
    while (i < parts.size()) {
        if (parts[i] == dst) {
            seen++
            if (i == 0) {
                first = true
            }
        }
        i++
    }
    if (seen == 0) {
        return true
    }
    return seen == 1 && first && parts.size() >= 2
}

// The pool index of `text`, appending it when the pool does not hold it yet: a split piece
// is a literal the program never wrote, so it is usually a new entry (the emitter then
// spells it as the literal itself - `StringTable.spelling`).
fun ilConcatPoolIndex(il: *IlBody, text: Str): Int {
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

// One body's rewrite, in place: `ops`/`lines` are the working copy the pass writes, and
// `replaced` names the slots whose definition it merged away, so the `Declare` that
// belongs to such a slot can go with it.
data class IlConcatFuser(
    var il: *IlBody,
    var uses: List<Int>,
    var ops: List<IlOp>,
    var lines: List<Int>,
    var cols: List<Int>,
    var replaced: Dictionary<Int, Bool>,
    var changed: Bool,
    // The instructions a rewrite has taken off the end of the walk but not yet committed to:
    // a refusal puts them back (`rollback`), a commit drops them (`emitConcat`). Last taken
    // first, so restoring walks them backwards.
    var taken: List<IlOp>,
    var takenLines: List<Int>,
    var takenCols: List<Int>
) {

    fun keep(op: *IlOp, line: Int, col: Int): Unit {
        this.ops.append(*op)
        this.lines.append(line)
        this.cols.append(col)
    }

    fun emitConcat(dst: Int, parts: *List<Int>, line: Int, col: Int): Unit {
        var operands: List<Int> = List<Int>()
        operands.append(dst)
        for (part in parts) {
            operands.append(part)
        }
        this.ops.append(IlOp(IlOpKind.Concat, operands))
        this.lines.append(line)
        this.cols.append(col)
        this.taken = List<IlOp>()
        this.takenLines = List<Int>()
        this.takenCols = List<Int>()
        this.changed = true
    }

    // Takes the last instruction the walk kept, off it: what a refusal has to put back and a
    // commit has already folded into a part.
    fun take(): IlOp {
        val last: IlOp = this.ops[this.ops.size() - 1]
        val line: Int = this.lines[this.lines.size() - 1]
        val col: Int = this.cols[this.cols.size() - 1]
        this.ops.removeAt(this.ops.size() - 1)
        this.lines.removeAt(this.lines.size() - 1)
        this.cols.removeAt(this.cols.size() - 1)
        this.taken.append(last)
        this.takenLines.append(line)
        this.takenCols.append(col)
        return last
    }

    // Puts back what a refused rewrite had already consumed. A consume only ever *removes*
    // the last instruction, so cutting the lists back is not enough: the taken instructions
    // go back in the order they were taken from (`taken` is the reverse).
    fun rollback(opsAt: Int, linesAt: Int, colsAt: Int): Unit {
        if (this.ops.size() > opsAt) {
            this.ops.removeRange(opsAt, this.ops.size())
        }
        if (this.lines.size() > linesAt) {
            this.lines.removeRange(linesAt, this.lines.size())
        }
        if (this.cols.size() > colsAt) {
            this.cols.removeRange(colsAt, this.cols.size())
        }
        var t: Int = this.taken.size() - 1
        while (t >= 0) {
            this.ops.append(this.taken[t])
            this.lines.append(this.takenLines[t])
            this.cols.append(this.takenCols[t])
            t--
        }
        this.taken = List<IlOp>()
        this.takenLines = List<Int>()
        this.takenCols = List<Int>()
    }

    // Drops the previous instruction and hands its parts back, in order.
    fun absorb(parts: *List<Int>): Unit {
        val last: IlOp = this.take()
        this.replaced.insert(ilConcatDst(*last), true)
        var i: Int = 1
        while (i < last.operands.size()) {
            parts.append(last.operands[i])
            i++
        }
    }

    // Drops a `toString` call the fold absorbed: the *receiver* becomes the part, so the
    // digits are written into the concatenation instead of a `Str` of their own.
    fun absorbToString(receiver: Int): Unit {
        val last: IlOp = this.take()
        this.replaced.insert(ilConcatDst(*last), true)
    }

    // The receiver of a `toString` call this pass may fold, or -1: a method whose only
    // argument is its receiver, named `toString`, on a number or a bool.
    fun foldReceiver(op: *IlOp): Int {
        if (op.kind != IlOpKind.Call || op.operands.size() != 3) {
            return -1
        }
        val methodAt: Int = ilOperandAt(*op.operands, 1)
        if (methodAt < 0 || methodAt >= this.il.methods.size()) {
            return -1
        }
        val method: IlMethod = this.il.methods[methodAt]
        if (method.kind != IlMethodKind.Method || method.argCount != 1) {
            return -1
        }
        if (method.name != "toString") {
            return -1
        }
        val receiver: Int = ilOperandAt(*op.operands, 2)
        if (!ilConcatFoldOk(this.il, receiver)) {
            return -1
        }
        return receiver
    }

    // One `+` operand as parts: a sub-concat the previous instruction built (absorbed), a
    // `toString` the fold absorbs (its receiver becomes the part), or a leaf part.
    fun appendOperand(operand: Int, parts: *List<Int>): Bool {
        if (operand >= 0 && operand < this.uses.size() && this.uses[operand] == 1
            && this.ops.size() > 0
        ) {
            val last: IlOp = this.ops[this.ops.size() - 1]
            if (last.kind == IlOpKind.Concat && ilConcatDst(*last) == operand) {
                // The list itself, not a copy of it: `absorb` appends the parts it hands back.
                this.absorb(parts)
                return true
            }
            if (ilConcatDst(*last) == operand) {
                val receiver: Int = this.foldReceiver(*last)
                if (receiver >= 0) {
                    this.absorbToString(receiver)
                    parts.append(receiver)
                    return true
                }
            }
        }
        if (!ilConcatOperandOk(this.il, operand)) {
            return false
        }
        parts.append(operand)
        return true
    }

    // `dst = lhs + rhs` where `dst` is a `Str`: the parts, or an empty list when the
    // instruction is not that shape or an operand cannot be a part. The merged call stands
    // where the *consumer* stands, and the instructions it folds are the ones just before
    // it, so nothing can have written a part in between.
    fun plusParts(op: *IlOp): List<Int> {
        var parts: List<Int> = List<Int>()
        if (op.kind != IlOpKind.BinaryOp || op.operands.size() < 4) {
            return parts
        }
        if (ilPoolText(this.il, ilOperandAt(*op.operands, 1)) != "+") {
            return parts
        }
        val dst: Int = ilConcatDst(op)
        if (dst < 0 || dst >= this.il.vars.size()) {
            return parts
        }
        if (ilTypeName(this.il, this.il.vars[dst].typeIndex) != "Str") {
            return parts
        }
        // A slot with no type node has no declaration of its own for the emitter to assign
        // (`ilDeclaredAtTop`), which the expansion needs; the instruction stays as it is.
        val dstType: AstXmlNode = ilVarType(this.il, dst)
        if (xmlIsEmpty(dstType)) {
            return parts
        }
        val opsAt: Int = this.ops.size()
        val linesAt: Int = this.lines.size()
        val colsAt: Int = this.cols.size()
        if (!this.appendOperand(ilOperandAt(*op.operands, 2), *parts)
            || !this.appendOperand(ilOperandAt(*op.operands, 3), *parts)
        ) {
            this.rollback(opsAt, linesAt, colsAt)
            return List<Int>()
        }
        if (!ilConcatDstOk(dst, *parts)) {
            this.rollback(opsAt, linesAt, colsAt)
            return List<Int>()
        }
        return parts
    }

    // The `Pack`/`Deref`/`Call` shape of `fmtStr("<literal>", item...)` and of
    // `fmtStrWith('<separator>', "<literal>", item...)`: the parts, or an empty list.
    // Consumes the two instructions the call's list took, so it runs only once every check
    // has passed.
    fun fmtStrParts(op: *IlOp): List<Int> {
        return this.fmtParts(op, false)
    }

    fun fmtStrWithParts(op: *IlOp): List<Int> {
        return this.fmtParts(op, true)
    }

    fun fmtParts(op: *IlOp, withSeparator: Bool): List<Int> {
        var parts: List<Int> = List<Int>()
        if (op.kind != IlOpKind.Call) {
            return parts
        }
        val methodAt: Int = ilOperandAt(*op.operands, 1)
        if (methodAt < 0 || methodAt >= this.il.methods.size()) {
            return parts
        }
        val method: IlMethod = this.il.methods[methodAt]
        // `fmtStrWith` carries the separator as its first argument, so its template and list
        // operands sit one place later than `fmtStr`'s.
        var wanted: Str = "fmtStr"
        var argCount: Int = 2
        var templateAt: Int = 2
        var listAt: Int = 3
        var separator: Char = '|'
        if (withSeparator) {
            wanted = "fmtStrWith"
            argCount = 3
            templateAt = 3
            listAt = 4
        }
        if (method.kind != IlMethodKind.Function || method.argCount != argCount) {
            return parts
        }
        if (method.name != wanted) {
            return parts
        }
        if (op.operands.size() < listAt + 1) {
            return parts
        }
        val dst: Int = ilConcatDst(op)
        if (dst < 0 || dst >= this.il.vars.size()) {
            return parts
        }
        if (ilTypeName(this.il, this.il.vars[dst].typeIndex) != "Str") {
            return parts
        }
        // A slot with no type node has no declaration of its own for the emitter to assign.
        val dstType: AstXmlNode = ilVarType(this.il, dst)
        if (xmlIsEmpty(dstType)) {
            return parts
        }
        // The separator must be a char literal the pass can read: `'X'`, one byte, no escape
        // (an escape could stand for any byte, and this pass does not decode literals).
        if (withSeparator) {
            val sepOperand: Int = ilOperandAt(*op.operands, 2)
            if (sepOperand >= 0) {
                return parts
            }
            val sepIndex: Int = -1 - sepOperand
            if (sepIndex < 0 || sepIndex >= this.il.pool.size()) {
                return parts
            }
            val sepText: Str = this.il.pool[sepIndex]
            if (sepText.size() != 3 || sepText[0] != '\'' || sepText[2] != '\'') {
                return parts
            }
            separator = sepText[1]
        }
        // The template must be a literal: a value the emitter can split at compile time.
        val fmtOperand: Int = ilOperandAt(*op.operands, templateAt)
        val listOperand: Int = ilOperandAt(*op.operands, listAt)
        if (fmtOperand >= 0 || listOperand < 0) {
            return parts
        }
        val fmtIndex: Int = -1 - fmtOperand
        if (fmtIndex < 0 || fmtIndex >= this.il.pool.size()) {
            return parts
        }
        val fmt: Str = this.il.pool[fmtIndex]
        if (!ilConcatSplittable(*fmt)) {
            return parts
        }
        // The argument list: the `Pack` and the `Deref` that took its address, adjacent.
        if (this.ops.size() < 2) {
            return parts
        }
        val deref: IlOp = this.ops[this.ops.size() - 1]
        val pack: IlOp = this.ops[this.ops.size() - 2]
        if (deref.kind != IlOpKind.Deref || pack.kind != IlOpKind.Pack) {
            return parts
        }
        val derefDst: Int = ilConcatDst(*deref)
        val packDst: Int = ilConcatDst(*pack)
        if (listOperand != derefDst || ilOperandAt(*deref.operands, 1) != packDst) {
            return parts
        }
        if (derefDst < 0 || packDst < 0 || derefDst >= this.uses.size() || packDst >= this.uses.size()) {
            return parts
        }
        if (this.uses[derefDst] != 1 || this.uses[packDst] != 1) {
            return parts
        }
        // One separator per item is the count the runtime itself checks; the split has to agree.
        var pipes: Int = 0
        var i: Int = 1
        while (i < fmt.size() - 1) {
            if (fmt[i] == separator) {
                pipes++
            }
            i++
        }
        val items: Int = pack.operands.size() - 1
        if (pipes != items) {
            return parts
        }
        // Every item is a part too, and the whole answer is all-or-nothing.
        i = 1
        while (i < pack.operands.size()) {
            if (!ilConcatPartOk(this.il, pack.operands[i])) {
                return parts
            }
            i++
        }
        // Build the parts first - the literal's own pieces around the items, an empty
        // piece dropped - so nothing is consumed before the answer is known.
        var start: Int = 1
        var item: Int = 0
        i = 1
        while (i <= fmt.size() - 1) {
            if (i == fmt.size() - 1 || fmt[i] == separator) {
                val piece: Str = fmt.substr(start, i - start)
                if (piece.size() > 0) {
                    parts.append(-1 - ilConcatPoolIndex(this.il, `"@piece"`))
                }
                start = i + 1
                if (i < fmt.size() - 1) {
                    parts.append(pack.operands[item + 1])
                    item++
                }
            }
            i++
        }
        if (parts.size() == 0) {
            // No piece at all: one empty part, which is the empty `Str` the runtime answers.
            parts.append(-1 - ilConcatPoolIndex(this.il, "\"\""))
        }
        if (!ilConcatDstOk(dst, *parts)) {
            return List<Int>()
        }
        // The call's list took two instructions, and they are the two before it.
        this.take()
        this.take()
        this.replaced.insert(derefDst, true)
        this.replaced.insert(packDst, true)
        return parts
    }

    // Walk the body's instructions in order, keeping each one the fusion does not consume.
    // In order is what makes an instruction's own `Concat` the *previous* instruction for
    // the next one, so a chain of any length folds in a single pass.
    fun run(): Unit {
        var i: Int = 0
        while (i < this.il.ops.size()) {
            val op: *IlOp = *this.il.ops[i]
            val line: Int = this.il.lines[i]
            val col: Int = this.il.cols[i]
            if (op.kind == IlOpKind.Call) {
                val fmtParts: List<Int> = this.fmtStrParts(op)
                if (fmtParts.size() > 0) {
                    this.emitConcat(ilConcatDst(op), *fmtParts, line, col)
                    i++
                    continue
                }
                val withParts: List<Int> = this.fmtStrWithParts(op)
                if (withParts.size() > 0) {
                    this.emitConcat(ilConcatDst(op), *withParts, line, col)
                    i++
                    continue
                }
            }
            if (op.kind == IlOpKind.BinaryOp) {
                val parts: List<Int> = this.plusParts(op)
                if (parts.size() > 0) {
                    this.emitConcat(ilConcatDst(op), *parts, line, col)
                    i++
                    continue
                }
            }
            this.keep(op, line, col)
            i++
        }
    }
}

// The slots the *kept* instructions write: a `Declare` for a slot with none of these is
// dead storage and goes (`ilDeclGroups` would otherwise print a variable nothing assigns).
fun ilConcatWrittenSlots(ops: *List<IlOp>, count: Int): List<Bool> {
    var written: List<Bool> = List<Bool>()
    var i: Int = 0
    while (i < count) {
        written.append(false)
        i++
    }
    i = 0
    while (i < ops.size()) {
        val op: *IlOp = *ops[i]
        if (op.kind != IlOpKind.Declare && op.kind != IlOpKind.DeclareInit) {
            val dst: Int = ilConcatDst(op)
            if (dst >= 0 && dst < written.size()) {
                written[dst] = true
            }
        }
        i++
    }
    return written
}

// The element of the list a `Pack` builds, spelled: "" when its type names none.
fun ilPackElement(il: *IlBody, op: *IlOp): Str {
    if (op.operands.size() == 0) {
        return ""
    }
    val listType: AstXmlNode = ilVarType(il, op.operands[0])
    val element: AstXmlNode = xmlChildPtr(listType, AstNodeKind.TypeArg)
    if (xmlIsEmpty(element)) {
        return ""
    }
    return ilTypeText(*element)
}

// Whether an item of a `Pack` into a `List<Str>` is the `Str` the list holds already. A
// literal is by its first character: a string is itself, and a char is a byte the expansion
// appends, so that one is not.
fun ilPackItemIsStr(il: *IlBody, item: Int): Bool {
    if (item < 0) {
        val index: Int = -1 - item
        return index >= 0 && index < il.pool.size() && il.pool[index].size() > 0
            && il.pool[index][0] == '\"'
    }
    if (item >= il.vars.size()) {
        return false
    }
    val typeNode: AstXmlNode = ilVarType(il, item)
    return !xmlIsEmpty(typeNode) && !ilConcatIsHandle(*typeNode) && ilTypeText(typeNode) == "Str"
}

// The items of a `Pack` into a `List<Str>` are `Str`s. The fusion takes a pack whole when it
// fires; when it declines - a template or a separator read from a name, a count that does
// not line up - the runtime's `fmtStr` reads the list, and an item of a type the
// concatenation appends stood there as it was: the emitter spelled `List<Str>{n}`, and C++
// read the number as the list's *count* - the item gone, the template printed unfilled
// (`x|y` for `x14y`). Such an item is its text now: one `Concat` of the item alone, written
// where the pack stands and spelled by the expansion that writes the same item inside a
// fused chain, so a fused call and a declined one answer alike. What is left alone is a
// `Str` already: a literal number or bool, which the constants pass makes a string
// (`ilStringified`, ConstIl.kt), and an item of any other type, which the extractor made its
// `toString` (`ilStringItem`, LinearFormExpr.kt). The new slots are declared with the
// body's own, ahead of every branch, as the for-walk's are.
fun ilPackItemsText(il: *IlBody, fuser: *IlConcatFuser): Bool {
    var declares: List<IlOp> = List<IlOp>()
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    var changed: Bool = false
    var i: Int = 0
    while (i < fuser.ops.size()) {
        val op: IlOp = fuser.ops[i]
        if (op.kind != IlOpKind.Pack || op.operands.size() < 2 || ilPackElement(il, *op) != "Str") {
            ilForPut(*ops, *lines, *cols, op, fuser.lines[i], fuser.cols[i])
            i++
            continue
        }
        var operands: List<Int> = List<Int>()
        operands.append(op.operands[0])
        var j: Int = 1
        while (j < op.operands.size()) {
            val item: Int = op.operands[j]
            var text: Int = item
            if (!ilPackItemIsStr(il, item) && ilConcatPartOk(il, item)) {
                text = ilForFresh(il, *declares, "_sm_tx", ilForType(il, yldNamedType("Str")))
                ilForPut(
                    *ops, *lines, *cols, IlOp(IlOpKind.Concat, ilOps2(text, item)),
                    fuser.lines[i], fuser.cols[i]
                )
                changed = true
            }
            operands.append(text)
            j++
        }
        ilForPut(*ops, *lines, *cols, IlOp(IlOpKind.Pack, operands), fuser.lines[i], fuser.cols[i])
        i++
    }
    if (!changed) {
        return false
    }
    var body: List<IlOp> = List<IlOp>()
    var bodyLines: List<Int> = List<Int>()
    var bodyCols: List<Int> = List<Int>()
    for (d in declares) {
        ilForPut(*body, *bodyLines, *bodyCols, d, 0, 0)
    }
    i = 0
    while (i < ops.size()) {
        ilForPut(*body, *bodyLines, *bodyCols, ops[i], lines[i], cols[i])
        i++
    }
    fuser.ops = body
    fuser.lines = bodyLines
    fuser.cols = bodyCols
    return true
}

// The body's instruction list, with every fusable concatenation merged and every item of a
// pack the runtime reads made its text. Answers whether the body changed; a body with
// nothing to fuse is left exactly as it was.
fun ilFuseConcat(il: *IlBody): Bool {
    // `--no-concat`: the pass's own switch, so one binary produces both shapes and the two
    // can be measured against each other - the same program, the same compiler, one flag.
    // No chain is fused. The items of a pack the runtime reads are their text all the same:
    // that is no fusion but the list's own type, and without it such a program answers
    // wrong. Under the flag the walk below reads the body as it stands.
    var fuser: IlConcatFuser = IlConcatFuser(
        il, ilConcatUseCounts(il), List<IlOp>(), List<Int>(), List<Int>(),
        Dictionary<Int, Bool>(), false,
        List<IlOp>(), List<Int>(), List<Int>()
    )
    if (ilNoConcat()) {
        fuser.ops = il.ops
        fuser.lines = il.lines
        fuser.cols = il.cols
    } else {
        fuser.run()
    }
    val texted: Bool = ilPackItemsText(il, *fuser)
    if (!fuser.changed && !texted) {
        return false
    }
    // A declaration whose slot the fusion left with no writer at all: drop it, so the
    // emitted C++ does not carry a variable nothing assigns.
    val written: List<Bool> = ilConcatWrittenSlots(*fuser.ops, il.vars.size())
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    var i: Int = 0
    while (i < fuser.ops.size()) {
        val op: IlOp = fuser.ops[i]
        if (op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit) {
            val slot: Int = ilOperandAt(*op.operands, 0)
            if (slot >= 0 && slot < written.size() && !written[slot] && fuser.replaced.has(slot)) {
                i++
                continue
            }
        }
        ops.append(op)
        lines.append(fuser.lines[i])
        cols.append(fuser.cols[i])
        i++
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
    return true
}

// `--no-concat`: skip the fusion, keeping the shape the lowering gave (see `ilFuseConcat`).
// Off by default: the fusion is a pure optimization and this only removes it.
var ilNoConcatFlag: Bool = false

fun ilNoConcat(): Bool {
    return ilNoConcatFlag
}

fun ilSetNoConcat(value: Bool): Unit {
    ilNoConcatFlag = value
}
