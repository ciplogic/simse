// IlConcat.kt
//
// The concatenation expansion: the one buffer a `+`/`fmtStr` chain becomes, and what it
// needs declared at the top of a body. `Emitter` extension functions.

package codegen

import compiler

import sema
import common
import io
import linear
import profiling

// What a body's concatenations need declared at its top: whether any chain writes a byte (the
// shared `Char*` cursor), whether any chain is in place (the `at` temporary), and how many
// integer counts the widest chain needs at once. One pass, so the body declares exactly what
// it uses.
data class IlConcatPool(
    var pointer: Bool,
    var at: Bool,
    var counts: Int
)

fun ilConcatPoolOf(il: *IlBody): IlConcatPool {
    var pool: IlConcatPool = IlConcatPool(false, false, 0)
    for (*op in il.ops) {
        if (op.kind == IlOpKind.Concat) {
            val inPlace: Bool = op.operands.size() > 1 && op.operands[1] == ilConcatDst(op)
            var counts: Int = 0
            var j: Int = 1
            while (j < op.operands.size()) {
                val part: Int = op.operands[j]
                if (inPlace && j == 1) {
                    pool.at = true
                } else if (part < 0) {
                    // A char literal writes; an empty string literal is the one part that does not.
                    val text: Str = il.pool[-1 - part]
                    if (text.size() > 0 && (text[0] != '\"' || cgLiteralByteLength(text) > 0)) {
                        pool.pointer = true
                    }
                } else {
                    pool.pointer = true
                    // A `Bool` is written through `strBoolView`, which measures its own
                    // bytes: only a number takes a count of the body's (`ilConcatStatements`),
                    // and a count declared for a bool was one nothing read.
                    val text: Str = ilConcatValueText(il, part)
                    if (ilConcatNumberOk(text) && text != "Bool") {
                        counts++
                    }
                }
                j++
            }
            if (counts > pool.counts) {
                pool.counts = counts
            }
        }
    }
    return pool
}

// Whether a body's ops hold anything the concat fusion could fire on: a `+` writing a
// `Str` slot (the chains MergeConcat builds over `Str`/`Char`/`Bool`/numbers, and any
// declared `plus` the fusion accepts) or an `fmtStr`/`fmtStrWith` call writing one (the
// interpolation lowering's shape). The destination's type is the same rule `plusParts` and
// `fmtParts` apply (`MergeConcat.kt`), so only what fusion actually rewrites counts: a
// machine's expanded `i += 1` - a `+` on an `Int` slot - is not a candidate, and the scan
// no longer drags the trio into a program whose only `+` is arithmetic. Conservative on
// purpose where fusion can still decline: the cost of a yes is three small bodies, while
// the cost of a no the fusion disagrees with is a program that references functions
// nothing emitted.
fun ilConcatCapableBody(body: *IlBody): Bool {
    for (*op in body.ops) {
        if (op.kind == IlOpKind.BinaryOp && op.operands.size() > 1) {
            if (ilPoolText(*body, op.operands[1]) == "+") {
                val dst: Int = op.operands[0]
                if (dst >= 0 && dst < body.vars.size()) {
                    if (ilTypeName(body, body.vars[dst].typeIndex) == "Str") {
                        return true
                    }
                }
            }
        }
        if (op.kind == IlOpKind.Call && op.operands.size() > 1) {
            val record: Int = op.operands[1]
            if (record >= 0 && record < body.methods.size()) {
                val name: Str = body.methods[record].name
                if (name == "fmtStr" || name == "fmtStrWith") {
                    val dst: Int = op.operands[0]
                    if (dst >= 0 && dst < body.vars.size()) {
                        if (ilTypeName(body, body.vars[dst].typeIndex) == "Str") {
                            return true
                        }
                    }
                }
            }
        }
    }
    return false
}

fun ilConcatCapableUnit(unit: *IlUnit): Bool {
    if (ilConcatCapableBody(*unit.body)) {
        return true
    }
    for (*lambda in unit.lambdas) {
        if (ilConcatCapableBody(*lambda)) {
            return true
        }
    }
    return false
}

// The concat trio's reach, decided before `emitFunctions` runs: fusion itself happens while
// bodies are extracted - after the reached-name rule - so the names it records
// (`ilFuseConcatUnit`) arrive too late for the prototype pass. This scan walks the emitted
// functions' held units (`ilHeldUnits`/`ilHeldMachines`) for what fusion could fire on and
// marks the trio reached up front; the late insertion stays as the belt-and-suspenders half.
// A program whose bodies hold no `+` and no `fmtStr` carries none of the three.
// The literal half of the reach (`collectReach`), for the trio: it became reached after the
// reach ran, and its string literals still have to be pooled, or the emission spells a raw
// C++ literal where the table entry belongs (a `return "true"` into a `Span<Char>` - which is
// exactly how small programs first caught this). A helper the reach lowered already pooled
// its literals with everything else it reached; one it did not is lowered here for the
// literals alone, as the walk over the syntax read them - not held, so the passes that read
// the held units (the escape table among them, name-keyed) see the same bodies they did.
fun Emitter.ilConcatReachScan(facts: *SemFacts): Unit {
    var i: Int = 0
    while (i < this.functions.size()) {
        val fn: *CgFn = *this.functions[i]
        val at: Int = i
        i++
        if (fn.prelude && !this.reachesPreludeBody(fn)) {
            continue
        }
        val unitPtr: *IlUnit = this.ilHeldUnitOf(at)
        if (unitPtr == null) {
            continue
        }
        if (ilConcatCapableUnit(unitPtr)) {
            this.referencedNames.insert("strAddInt", true)
            this.referencedNames.insert("strCountDigits", true)
            this.referencedNames.insert("strBoolView", true)
            this.ilConcatPoolHelperLiterals(facts)
            return
        }
    }
}

fun Emitter.ilConcatPoolHelperLiterals(facts: *SemFacts): Unit {
    var i: Int = 0
    while (i < this.functions.size()) {
        val helper: *CgFn = *this.functions[i]
        val at: Int = i
        i++
        if (!helper.prelude || !helper.hasBody) {
            continue
        }
        if (helper.name != "strAddInt" && helper.name != "strCountDigits"
            && helper.name != "strBoolView"
        ) {
            continue
        }
        if (this.ilReachAttempted.has(at)) {
            continue
        }
        this.ilReachAttempted.insert(at, true)
        val lowered: IlScanBody = IlScanBody(false, ilEmptyUnit())
        if (!this.ilLowerHolding(-1, helper, facts, *lowered)) {
            continue
        }
        val reached: IlReachFacts = ilReachOfUnit(*lowered.unit)
        for (*literal in reached.literals) {
            this.literals.add(*literal)
        }
    }
}

// The concatenation storage a body needs, at its top: declared where a jump cannot skip it, so
// one `Char*` cursor serves every chain (`ilConcatStatements` recycles it on each `resize`) and
// the counts are one line. Nothing here collides across bodies - each has its own scope.
fun Emitter.ilConcatPreamble(il: *IlBody, out: *Str, level: Int): Unit {
    val pool: IlConcatPool = ilConcatPoolOf(il)
    if (pool.pointer) {
        this.ilLine(out, level, "Char* __sm_catP;")
    }
    if (pool.at) {
        this.ilLine(out, level, "Int __sm_catAt;")
    }
    if (pool.counts > 0) {
        var names: List<Str> = List<Str>()
        var c: Int = 0
        while (c < pool.counts) {
            names.append(`__sm_catC@c`)
            c++
        }
        val cgJoinText: Str = cgJoin(names, ", ")
        this.ilLine(out, level, `Int @cgJoinText;`)
    }
}

// A concatenation as the statements the emitter expands it into (src/linear/MergeConcat.kt,
// impl_specs/linear-il.md, "Concat"): every part's *exact* length is summed, one `resize` makes
// the whole buffer, and then each part is written straight into the slot it owns while one
// `char*` advances by that part's length - the shape Java 9's `StringConcatFactory` has, with
// the C++ compiler seeing the straight-line form. So a chain of n parts touches the allocator
// once, computes each part once and copies each part once.
//
//   * a literal part contributes its own byte count as a compile-time integer and is copied
//     with a constant-size `std::memcpy` (one register or vector store) - a one-byte literal
//     as a `Char` write, and an empty one with nothing at all;
//   * a `Str` part contributes `.size()` and is copied with a runtime `memcpy`;
//   * an integer part contributes `simse_strCountDigits` (a bit scan) and is written by
//     `simse_strAddInt`; the count is kept in a temporary, because the sum and the pointer's
//     advance both read it. A `Char` is one byte; a `Bool` is a `StrView` over a two-entry
//     table (MergeConcat's `ilConcatNumberOk`); a float is never a part - its `toString` is not
//     folded, so it is a `Str` part.
//
// The expansion is its own C++ block: the temporaries it names cannot be jumped into, and they
// need no place in the function's declaration group.
//
// The destination is written *in place* exactly when the fusion left it as the first part
// (`s = s + x`, MergeConcat's `ilConcatDstOk`): then the bytes already there are the chain's
// prefix and every other part is written after them. No part may read the destination - the
// fusion refuses that - so the fresh chain needs no `clear`: one `resize` and the writes cover
// every byte the new value has.
//
// `out` receives the statements, at `level`; `false` leaves it untouched and `ilWhy` says why.
fun Emitter.ilConcatStatements(il: *IlBody, frame: *IlFrame, op: *IlOp, level: Int, out: *Str): Bool {
    val dst: Int = ilConcatDst(op)
    if (dst < 0 || dst >= il.vars.size()) {
        this.ilWhy = "a concatenation with no destination"
        return false
    }
    if (this.ilFolded(il, frame, dst)) {
        this.ilWhy = "a concatenation into a slot with no storage"
        return false
    }
    val name: Str = il.vars[dst].name
    // The first part is the destination exactly when the instruction is `s = s + ...`: the one
    // shape whose chain keeps the bytes that are already there.
    val inPlace: Bool = op.operands.size() > 1 && op.operands[1] == dst
    // The cursor and the counts are the *body's* names (`ilConcatPreamble` declares them at the
    // top): a `Char*` is a cursor every `resize` recycles, and a chain's counts are dead before
    // the next chain starts, so one set per body serves them all. A chain can sit in a block the
    // crossing logic opened, which is why they cannot be declared per chain.
    val atName: Str = "__sm_catAt"
    val pName: Str = "__sm_catP"
    // Three things the expansion is made of, in the order it writes them: the compile-time byte
    // count, the runtime count terms, and the writes.
    var counts: Int = 0
    var fixed: Int = 0
    var sums: List<Str> = List<Str>()
    var prelude: List<Str> = List<Str>()
    var writes: List<Str> = List<Str>()
    var i: Int = 1
    while (i < op.operands.size()) {
        val part: Int = op.operands[i]
        if (inPlace && i == 1) {
            // The destination's own bytes: the prefix `at` measures, never a write.
        } else if (part < 0) {
            val text: Str = il.pool[-1 - part]
            if (text.size() == 0) {
                this.ilWhy = "a part of a concatenation"
                return false
            }
            if (text[0] == '\'') {
                fixed++
                writes.append(`*@pName = (char) (@text);`)
                writes.append(`@pName = @pName + 1;`)
            } else if (text[0] == '\"') {
                val len: Int = cgLiteralByteLength(text)
                fixed = fixed + len
                if (len == 1) {
                    // One byte: a `Char` write is what a one-byte copy folds to, spelled so
                    // it stays a byte store even where `memcpy` is a call. The literal's inner
                    // text becomes a character literal - the one shape that would not is a raw
                    // apostrophe, which a string may spell unescaped.
                    val inner: Str = text.substr(1, text.size() - 2)
                    var ch: Str = `'@inner'`
                    if (inner == "'") {
                        ch = "'\\''"
                    }
                    writes.append(`*@pName = (char) (@ch);`)
                    writes.append(`@pName = @pName + 1;`)
                } else if (len > 1) {
                    writes.append(`std::memcpy(@pName, @text, @len);`)
                    writes.append(`@pName = @pName + @len;`)
                }
                // An empty literal contributes nothing: no count, no write - just the
                // `resize` that every chain needs, and the part is done.
            } else {
                this.ilWhy = "a part of a concatenation"
                return false
            }
        } else {
            val kind: Str = ilConcatValueText(il, part)
            val value: Str = this.ilConcatPartText(il, frame, part)
            if (value == "") {
                this.ilWhy = "a part of a concatenation"
                return false
            }
            if (kind == "Str") {
                sums.append(`@value.size()`)
                writes.append(`std::memcpy(@pName, @value.data(), @value.size());`)
                writes.append(`@pName = @pName + @value.size();`)
            } else if (kind == "Char") {
                fixed++
                writes.append(`*@pName = (char) (@value);`)
                writes.append(`@pName = @pName + 1;`)
            } else if (kind == "Bool") {
                sums.append(`strBoolView(@value).len`)
                writes.append(`std::memcpy(@pName, strBoolView(@value).ptr, strBoolView(@value).len);`)
                writes.append(`@pName = @pName + strBoolView(@value).len;`)
            } else if (ilConcatNumberOk(kind)) {
                val count: Str = `__sm_catC@counts`
                counts++
                prelude.append(`@count = strCountDigits(@value);`)
                sums.append(count)
                writes.append(`strAddInt(@pName, @value, @count);`)
                writes.append(`@pName = @pName + @count;`)
            } else {
                this.ilWhy = "a part of a concatenation"
                return false
            }
        }
        i++
    }
    if (op.operands.size() < 2) {
        this.ilWhy = "a concatenation with no part"
        return false
    }
    // The length sum: the constant part first, then the runtime terms.
    var rest: Str = ""
    if (fixed > 0 || sums.size() == 0) {
        rest = ilIntText(fixed)
    }
    for (sum in sums) {
        if (rest == "") {
            rest = sum
        } else {
            val sumsText: Str = sum
            rest = `@rest + @sumsText`
        }
    }
    // Every part is expressible, so the buffer is written where the instruction stands: a slot
    // with no type node has no declaration of its own (its `Declare` prints nothing).
    if (!this.ilDeclaredAtTop(il, dst)) {
        var declared: Str = this.ilDeclTypeText(il, dst)
        if (declared == "") {
            declared = "Str"
        }
        this.ilLine(out, level, `@declared @name;`)
    }
    // The last write's advance is dead - nothing reads the cursor after it - so it goes.
    if (writes.size() > 0) {
        writes.removeAt(writes.size() - 1)
    }
    for (file in prelude) {
        this.ilLine(out, level, file)
    }
    // `at` reads the destination's size *before* the one `resize` moves it, and the counts read
    // only the parts, so the order is: the counts, `at`, the resize, the pointer, the writes.
    if (inPlace) {
        this.ilLine(out, level, `@atName = @name.size();`)
        this.ilLine(out, level, `@name.resize(@atName + @rest);`)
        if (writes.size() > 0) {
            this.ilLine(out, level, `@pName = simse_str_data(&@name) + @atName;`)
        }
    } else {
        this.ilLine(out, level, `@name.resize(@rest);`)
        if (writes.size() > 0) {
            this.ilLine(out, level, `@pName = simse_str_data(&@name);`)
        }
    }
    for (write in writes) {
        this.ilLine(out, level, write)
    }
    return true
}

// One part's value, spelled the way its operand is (`ilOperandVal`/`ilValText`): a pooled literal
// becomes its table entry, a lowering-invented piece the literal itself, and a slot its name.
// A *handle* slot is dereferenced: a `toString` the fusion folded away reads its receiver
// through `*T`/`&T` (a field's address, MergeConcat's `ilConcatValueText`), and what the part
// writes is that value, never the pointer.
fun Emitter.ilConcatPartText(il: *IlBody, frame: *IlFrame, part: Int): Str {
    val v: IlVal = this.ilOperandVal(il, frame, part, 0)
    if (v.kind == IlValKind.Empty) {
        return ""
    }
    var text: Str = this.ilValText(il, frame, v, 0, xmlEmptyNode())
    if (part >= 0) {
        var typeNode: AstXmlNode = ilVarType(il, part)
        if (this.isHandleType(*typeNode)) {
            text = `(*@text)`
        }
    }
    // The expansion appends `.data()` and `.size()` to this text, so it has to be one
    // operand. A slot's name is; an expression inlined at its use (step 5) is not - `*x`
    // followed by `.data()` reads as `*(x.data())` - and anything but a bare name is
    // wrapped.
    if (!cgIsBareName(text)) {
        return `(@text)`
    }
    return text
}

// Whether `text` is a bare identifier: a name, nothing to parenthesize before a suffix.
fun cgIsBareName(text: Str): Bool {
    if (text.size() == 0) {
        return false
    }
    var i: Int = 0
    while (i < text.size()) {
        val ch: Char = text[i]
        val ok: Bool = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
            || (ch >= '0' && ch <= '9') || ch == '_'
        if (!ok) {
            return false
        }
        i++
    }
    return true
}

// The right-hand side of one instruction, as C++: the computed expression, or - for an
// aggregate construction - the brace form, which the printer spells as a call's callee.
fun Emitter.ilValueText(il: *IlBody, frame: *IlFrame, opIndex: Int, expected: *AstXmlNode): Opt<Str> {
    if (opIndex < 0 || opIndex >= il.ops.size()) {
        return ()
    }
    val op: *IlOp = *il.ops[opIndex]
    if (op.kind == IlOpKind.CallCtor) {
        val boxed: Opt<Str> = this.ilBoxedCtorText(il, frame, op)
        if (boxed.hasValue()) {
            return boxed
        }
    }
    if (op.kind == IlOpKind.Concat) {
        // The fusion expands a concatenation where it *writes* it (`ilConcatStatements`), and a
        // destination is always a slot with a type of its own, so this cannot be reached.
        this.ilWhy = "a concatenation in a value position"
        return ()
    }
    if (op.kind == IlOpKind.Cast) {
        // `h.getAs<T>()`: the destination's type *is* the cast's target - the extractor set it
        // from the type argument (LinearForm.kt, `IlCallNode`'s sibling in `IlExtractor.call`) -
        // so `RawPtr` to `*T` is one `reinterpret_cast` and the IL needs no type operand.
        val dst: Int = this.ilOpOperand(op.operands, 0)
        val dstType: AstXmlNode = ilVarType(il, dst)
        if (xmlIsEmpty(dstType)) {
            this.ilWhy = "a cast with no target type"
            return ()
        }
        val operand: IlVal = this.ilOperandVal(il, frame, this.ilOpOperand(op.operands, 1), 0)
        if (operand.kind == IlValKind.Empty) {
            this.ilWhy = "a cast with no operand"
            return ()
        }
        val typeText: Str = this.type(dstType)
        val exprText: Str = this.ilValText(il, frame, operand, 0, xmlEmptyNode())
        return (
                `reinterpret_cast<@typeText>(@exprText)`
                )
    }
    if (op.kind == IlOpKind.Pack) {
        // `List<T>{v1, v2, ...}`: `List` is `SmallVector<T, 4>`, so a short list stays
        // inline and allocates nothing - which is why a pack builds a `List`, not an `Array`.
        val slot: Int = this.ilOpOperand(op.operands, 0)
        val slotType: AstXmlNode = ilVarType(il, slot)
        if (xmlIsEmpty(slotType)) {
            return ()
        }
        var values: List<Str> = List<Str>()
        var j: Int = 1
        while (j < op.operands.size()) {
            val value: IlVal = this.ilOperandVal(il, frame, op.operands[j], 0)
            if (value.kind == IlValKind.Empty) {
                return ()
            }
            values.append(this.ilValText(il, frame, value, 0, xmlEmptyNode()))
            j++
        }
        val typeText2: Str = this.type(slotType)
        val cgJoinText2: Str = cgJoin(values, ", ")
        return (`@typeText2{@cgJoinText2}`)
    }
    if (op.kind == IlOpKind.CallCtor) {
        val typeAt: Int = this.ilOpOperand(op.operands, 1)
        if (typeAt >= 0 && typeAt < il.types.size()) {
            val found: *Str = this.closureTypes.getPtr(il.types[typeAt])
            if (found != null) {
                val closureType: Str = *found
                var captured: List<Str> = List<Str>()
                var j: Int = 2
                while (j < op.operands.size()) {
                    val arg: IlVal = this.ilOperandVal(il, frame, op.operands[j], 0)
                    if (arg.kind == IlValKind.Empty) {
                        return ()
                    }
                    captured.append(this.ilValText(il, frame, arg, 0, xmlEmptyNode()))
                    j++
                }
                val cgJoinText3: Str = cgJoin(captured, ", ")
                return (`@closureType{@cgJoinText3}`)
            }
        }
    }
    val v: IlVal = this.ilOpVal(il, frame, opIndex, 0)
    if (v.kind == IlValKind.Empty) {
        return ()
    }
    return (this.ilValText(il, frame, v, 0, expected))
}

// `&Ctor(args)`: the box built in place, `makeRef<C>(args...)` - the extractor gives the
// construction the `&C` slot as its destination (LinearForm.kt, `ExprRef`). Empty for a
// construction whose destination is a value, which is spelled its own way.
fun Emitter.ilBoxedCtorText(il: *IlBody, frame: *IlFrame, op: *IlOp): Opt<Str> {
    val dst: Int = this.ilOpOperand(op.operands, 0)
    if (dst < 0 || dst >= il.vars.size()) {
        return ()
    }
    val dstType: AstXmlNode = ilVarType(il, dst)
    if (xmlIsEmpty(dstType) || xmlKind(dstType) != AstNodeCategory.TypeReference) {
        return ()
    }
    val inner: *AstXmlNode = xmlChildPtr(dstType, AstNodeKind.Inner)
    if (xmlIsEmpty(inner)) {
        return ()
    }
    var args: List<Str> = List<Str>()
    var i: Int = 2
    while (i < op.operands.size()) {
        val arg: IlVal = this.ilOperandVal(il, frame, op.operands[i], 0)
        if (arg.kind == IlValKind.Empty) {
            return ()
        }
        args.append(this.ilValText(il, frame, arg, 0, xmlEmptyNode()))
        i++
    }
    val typeText3: Str = this.type(inner)
    val cgJoinText4: Str = cgJoin(args, ", ")
    return (`makeRef<@typeText3>(@cgJoinText4)`)
}
