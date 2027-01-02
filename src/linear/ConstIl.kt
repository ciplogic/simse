// ConstIl.kt: constants and branches on the form - arithmetic, comparison, `toString` and math
// folds, the power-of-two division peephole, and `foldBranch`, one pass over the instruction list to
// a fixed point. A slot written exactly once, with a literal that fits, never handed out, stands for
// that literal at every read that takes a value - not a place (a receiver spelled by address, except
// the `toString` taken whole), not an argument of a call the tables did not place
// (`IlMethod.unplaced`), not a `Pack` element of another type (a `List<Str>` packs a number as its
// text). A label or `goto` clears what is known; deliberately not a dataflow analysis.

package linear

import compiler

import common

import unsafe

// The pool entry of a literal, added when the body has none. A literal operand is negative: it names `pool[-1-n]`.
fun ilLiteral(il: *IlBody, text: Str): Int {
    var i: Int = 0
    while (i < il.pool.size()) {
        if (il.pool[i] == text) {
            return -1 - i
        }
        i++
    }
    il.pool.append(text)
    return -il.pool.size()
}

// The text a literal operand spells, "" when the operand is a slot or names nothing.
fun ilLiteralText(il: *IlBody, operand: Int): Str {
    val index: Int = -1 - operand
    if (operand >= 0 || index < 0 || index >= il.pool.size()) {
        return ""
    }
    return il.pool[index]
}

// The literal kind of a pool text, as the emitter reads it (`ilLiteralNode`): a string keeps
// its quotes, a char its apostrophes; anything else is a number, a float when it holds a dot.
fun ilLiteralKindOfText(text: Str): IlLiteralKind {
    if (text.isEmpty()) {
        return IlLiteralKind.None
    }
    if (text[0] == '"') {
        return IlLiteralKind.Str
    }
    if (text[0] == '\'') {
        return IlLiteralKind.Char
    }
    if (text == "true" || text == "false") {
        return IlLiteralKind.Bool
    }
    var dot: Bool = false
    var i: Int = 0
    while (i < text.size()) {
        if (text[i] == '.') {
            dot = true
        }
        i++
    }
    if (dot) {
        return IlLiteralKind.Float
    }
    return IlLiteralKind.Int
}

// The integer an `Int` literal's text holds, or empty: by its spelling (`0x` prefixes
// hexadecimal), and one that outranks `Int32` is an `Int64` literal and folds nothing.
fun ilLiteralInt(text: Str): Opt<Int> {
    val wide: Opt<Int64> = litParseInt64(text)
    if (!wide.hasValue() || wide.value() > 2147483647) {
        return ()
    }
    val narrow: Int = wide.value()
    return simse_optSome<Int>(narrow)
}

// Whether an operator is one of the simple arithmetic ones.
fun ilArithOp(op: *Str): Bool {
    when (op) {
        "+", "-", "*", "/", "%", "&", "|", "^", "<<", ">>" -> {
            return true
        }
    }
    return false
}

fun ilCompareOp(op: *Str): Bool {
    when (op) {
        "==", "!=", "<", "<=", ">", ">=" -> {
            return true
        }
    }
    return false
}

// The value a binary integer operation folds to, or empty when the fold is unsafe.
fun ilIntOp(op: *Str, a: Int, b: Int): Opt<Int> {
    when (op) {
        "+" -> {
            return (a + b)
        }

        "-" -> {
            return (a - b)
        }

        "*" -> {
            return (a * b)
        }

        "/" -> {
            if (b == 0 || b == -1) {
                return ()
            }
            return (a / b)
        }

        "%" -> {
            if (b == 0 || b == -1) {
                return ()
            }
            return (a % b)
        }

        "&" -> {
            return (a & b)
        }

        "|" -> {
            return (a | b)
        }

        "^" -> {
            return (a ^ b)
        }

        "<<" -> {
            if (b < 0 || b > 31) {
                return ()
            }
            return (a << b)
        }

        ">>" -> {
            if (b < 0 || b > 31) {
                return ()
            }
            return (a >> b)
        }
    }
    return ()
}

fun ilCompareInt(op: *Str, a: Int, b: Int): Opt<Bool> {
    when (op) {
        "==" -> {
            return (a == b)
        }

        "!=" -> {
            return (a != b)
        }

        "<" -> {
            return (a < b)
        }

        "<=" -> {
            return (a <= b)
        }

        ">" -> {
            return (a > b)
        }

        ">=" -> {
            return (a >= b)
        }
    }
    return ()
}

fun ilCompareBool(op: *Str, a: Bool, b: Bool): Opt<Bool> {
    when (op) {
        "==" -> {
            return (a == b)
        }

        "!=" -> {
            return (a != b)
        }
    }
    return ()
}

// The literal operand of a `Bool`.
fun ilBoolLiteral(il: *IlBody, value: Bool): Int {
    var text: Str = "false"
    if (value) {
        text = "true"
    }
    return ilLiteral(il, text)
}

// The string literal an `Int`, a `Bool`, a `Char` or a float literal's `toString` is, in the
// pool's spelling (a string keeps its quotes), or 1 for any other literal. The arithmetic writes
// a negative number as one literal, so the text is read back as its value. A literal riding on
// a `Pack` has no slot, so a float is spelled as the `Float64` it is.
fun ilStringified(il: *IlBody, literal: Int): Int {
    return ilStringifiedAs(il, literal, "")
}

// The string literal a `Pack` item of a literal is (`ilPackRead`, and a literal riding on the
// pack): as `ilStringified`, except a `Char` - an *item* is its character (`"x@c|y"` with `'Z'`
// is `xZy`), where its `toString` is the byte's number. The spelling joins as written: an escape
// is the same in both literals, an apostrophe needs none in a string.
fun ilItemStringified(il: *IlBody, literal: Int): Int {
    val text: Str = ilLiteralText(il, literal)
    if (ilLiteralKindOfText(text) == IlLiteralKind.Char && text.size() >= 2) {
        val inner: Str = text.substr(1, text.size() - 2)
        if (inner.size() == 1) {
            return ilLiteral(il, `"@inner"`)
        }
        return 1
    }
    return ilStringified(il, literal)
}

// The same for a literal that stands for a slot of type `typeName`: a float's text is
// `std::to_string` of the *slot's* width, a `Float32` rounding before it spells - the compiler
// asks its own `toString`, the very function the program would have run, so the folded text is
// what the call would have written.
fun ilStringifiedAs(il: *IlBody, literal: Int, typeName: Str): Int {
    val text: Str = ilLiteralText(il, literal)
    val kind: IlLiteralKind = ilLiteralKindOfText(text)
    var digits: Str = ""
    if (kind == IlLiteralKind.Bool) {
        digits = text
    } else if (kind == IlLiteralKind.Int) {
        digits = ilIntLiteralText(text)
        if (digits == "") {
            return 1
        }
    } else if (kind == IlLiteralKind.Char) {
        digits = ilCharLiteralText(text)
        if (digits == "") {
            return 1
        }
    } else if (kind == IlLiteralKind.Float) {
        digits = ilFloatLiteralText(text, typeName)
        if (digits == "") {
            return 1
        }
    } else {
        return 1
    }
    val quoted: Str = `"@digits"`
    return ilLiteral(il, quoted)
}

// The decimal text of a character literal - what `Char.toString()` writes, the byte *signed*
// (`'\xFF'` is -1): a plain printable byte, a one-letter escape, `\x` hex or octal. Empty for
// anything this cannot say (a `\u` name, a multi-byte character): the literal stays a call.
fun ilCharLiteralText(text: Str): Str {
    if (text.size() < 3 || text[0] != '\'' || text[text.size() - 1] != '\'') {
        return ""
    }
    val inner: Str = text.substr(1, text.size() - 2)
    var byte: Int = -1
    if (inner.size() == 1 && inner[0] >= ' ' && inner[0] <= '~') {
        byte = Int(inner[0])
    } else if (inner.size() == 2 && inner[0] == '\\') {
        val escape: Char = inner[1]
        if (escape == '\\' || escape == '\'' || escape == '\"' || escape == '?') {
            byte = Int(escape)
        } else if (escape == '0') {
            byte = 0
        } else {
            val simple: Int = litEscapeByte(escape)
            if (simple >= 0 && simple <= 13) {
                byte = simple
            }
        }
    } else if (inner.size() > 2 && inner[0] == '\\' && inner[1] == 'x') {
        val digits: Str = inner.substr(2, inner.size() - 2)
        var value: Int = 0
        var ok: Bool = true
        var d: Int = 0
        while (d < digits.size()) {
            if (!litIsHexDigit(digits[d])) {
                ok = false
            }
            value = value * 16 + litHexValue(digits[d])
            d++
        }
        if (ok && value <= 255) {
            byte = value
        }
    }
    if (byte < 0) {
        return ""
    }
    val asByte: Int64 = Int64(Char(byte))
    return asByte.toString()
}

// The text of a float literal as `std::to_string` spells it (`%f`: six decimals), read back by
// the prelude's own `toFloat` (`strtod`, the same read the emitter's `toFloat` gives a program).
// Empty when the spelling does not read back whole: the literal stays a call.
fun ilFloatLiteralText(text: Str, typeName: Str): Str {
    val parsed: Opt<Float64> = text.toFloat()
    if (!parsed.hasValue()) {
        return ""
    }
    if (typeName == "Float32") {
        val narrow: Float32 = Float32(parsed.value())
        return narrow.toString()
    }
    return parsed.value().toString()
}

// The value of an integer literal the width of an `Int64` - what `ilIntLiteralText` accepts - or
// none: for a construction's argument the bits are needed, not the text.
fun ilLiteralInt64(text: Str): Opt<Int64> {
    val parsed: Opt<Int64> = litParseInt64(text)
    if (parsed.hasValue()) {
        return parsed
    }
    if (ilIntLiteralText(text) == "") {
        return simse_optNone<Int64>()
    }
    var digits: Str = text
    var negative: Bool = false
    if (digits.size() > 0 && digits[0] == '-') {
        negative = true
        digits = digits.substr(1, digits.size() - 1)
    }
    // At most nineteen digits (`ilIntLiteralText`'s bound): the last sum cannot pass `INT64_MAX`
    // unwrapped, and `INT64_MIN`'s own magnitude wraps onto itself, which negation keeps.
    var value: Int64 = 0
    var d: Int = 0
    while (d < digits.size()) {
        value = value * 10 + Int(digits[d] - '0')
        d++
    }
    if (negative) {
        value = 0 - value
    }
    return simse_optSome<Int64>(value)
}

// The text of a `toString` whose receiver is a `UInt64` a construction built from one literal -
// the construction the slot's one writer is, spelled by the module's own native
// (`simse_u64_toString`, keyed as `ilMathFold` keys the math wrappers): run here, as
// `ilStringifiedAs` runs the prelude's `toString`. 1 when the receiver is no such construction.
fun ilConstructedText(il: *IlBody, op: IlOp, writerAt: Int): Int {
    val record: Int = op.operands[1]
    if (record < 0 || record >= il.methods.size()) {
        return 1
    }
    val method: IlMethod = *il.methods[record]
    if (method.symbol != "simse_u64_toString") {
        return 1
    }
    if (writerAt < 0 || writerAt >= il.ops.size()) {
        return 1
    }
    val def: IlOp = *il.ops[writerAt]
    if (def.kind != IlOpKind.Call || def.operands.size() != 3 || def.operands[2] >= 0) {
        return 1
    }
    val literal: Str = ilLiteralText(il, def.operands[2])
    if (ilLiteralKindOfText(literal) != IlLiteralKind.Int) {
        return 1
    }
    val bits: Opt<Int64> = ilLiteralInt64(literal)
    if (!bits.hasValue()) {
        return 1
    }
    val text: Str = UInt64(bits.value()).toString()
    return ilLiteral(il, `"@text"`)
}

// The decimal text of an integer literal - what `Int64.toString()` writes for it: by its
// value as `litParseInt64` reads it (a hexadecimal, a decimal up to `Int32`), and a longer
// decimal its own digits while `Int64` holds them. Empty for anything else. A literal
// riding on a `Pack` has no slot to be read through, so any integer literal can ask.
fun ilIntLiteralText(text: Str): Str {
    val wide: Opt<Int64> = litParseInt64(text)
    if (wide.hasValue()) {
        return wide.value().toString()
    }
    var digits: Str = text
    var bound: Str = "9223372036854775807"
    if (digits.size() > 0 && digits[0] == '-') {
        digits = digits.substr(1, digits.size() - 1)
        bound = "9223372036854775808"
    }
    while (digits.size() > 1 && digits[0] == '0') {
        digits = digits.substr(1, digits.size() - 1)
    }
    // Digits only, and no more than `Int64`'s nineteen.
    if (digits.size() == 0 || digits.size() > 19) {
        return ""
    }
    var i: Int = 0
    while (i < digits.size()) {
        if (digits[i] < '0' || digits[i] > '9') {
            return ""
        }
        i++
    }
    if (digits.size() < 19) {
        return text
    }
    // Nineteen: within the bound, digit by digit from the first.
    i = 0
    while (i < 19) {
        if (digits[i] != bound[i]) {
            if (digits[i] > bound[i]) {
                return ""
            }
            return text
        }
        i++
    }
    return text
}

// Whether the literal is a value of the slot's own type, so it may stand for the slot read by value:
// a simple value type of the literal's kind (`ilConstTypeKind`), and a narrow `Int` that can hold it
// (`Int8 = 300` reads 44; a `Char` literal in an `Int` slot is a number the emitter would spell as a character).
fun ilLiteralFits(il: *IlBody, slot: Int, literal: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val typeIndex: Int = il.vars[slot].typeIndex
    if (typeIndex < 0 || typeIndex >= il.types.size()) {
        return false
    }
    val name: Str = ilTypeName(il, typeIndex)
    val text: Str = ilLiteralText(il, literal)
    val kind: IlLiteralKind = ilLiteralKindOfText(text)
    if (kind == IlLiteralKind.None || ilConstTypeKind(name) != kind) {
        return false
    }
    if (kind != IlLiteralKind.Int || name == "Int64") {
        return true
    }
    val value: Opt<Int64> = litParseInt64(text)
    if (!value.hasValue()) {
        return false
    }
    var low: Int64 = -2147483648
    var high: Int64 = 2147483647
    if (name == "Int8") {
        low = -128
        high = 127
    } else if (name == "Int16") {
        low = -32768
        high = 32767
    }
    return value.value() >= low && value.value() <= high
}

// Whether `toString` on the slot folds whole: the kinds the fold reads - a `Bool`, an `Int` of
// any width, a `Char` (its signed byte) and a float of either width (`ilStringifiedAs`).
fun ilToStringFolds(il: *IlBody, slot: Int): Bool {
    if (ilIsNarrowInt(il, slot)) {
        return true
    }
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val typeIndex: Int = il.vars[slot].typeIndex
    if (typeIndex < 0 || typeIndex >= il.types.size()) {
        return false
    }
    val name: Str = il.types[typeIndex]
    return name == "Bool" || name == "Int64" || name == "Char"
        || name == "Float32" || name == "Float64"
}

// Whether a `Pack` item of the slot is its text (`ilPackRead`): everything `toString` folds
// except a `Char`, which an item writes as its byte - `"c=@c"` is `c=!`, never `c=33`.
fun ilPackTextFolds(il: *IlBody, slot: Int): Bool {
    return ilToStringFolds(il, slot) && !ilIsChar(il, slot)
}

fun ilIsChar(il: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val typeIndex: Int = il.vars[slot].typeIndex
    if (typeIndex < 0 || typeIndex >= il.types.size()) {
        return false
    }
    return il.types[typeIndex] == "Char"
}

// How a `Pack` reads an element: 1 as its value (an element of the list's own type), 2 as
// its text (a `List<Str>` packs a number or a bool - the stringification builtins' items,
// `fmtStr("|.|", n)`), 0 not at all: a conversion the literal cannot stand for.
fun ilPackRead(il: *IlBody, op: *IlOp, slot: Int): Int {
    val listType: AstXmlNode = ilVarType(il, op.operands[0])
    val element: AstXmlNode = xmlChildPtr(listType, AstNodeKind.TypeArg)
    val slotType: AstXmlNode = ilVarType(il, slot)
    if (xmlIsEmpty(element) || xmlIsEmpty(slotType)) {
        return 0
    }
    val wanted: Str = ilTypeText(element)
    if (wanted == ilTypeText(slotType)) {
        return 1
    }
    if (wanted == "Str" && ilPackTextFolds(il, slot)) {
        return 2
    }
    return 0
}

// Whether a slot's declared type is an `Int` of a 32-bit width - the widths the arithmetic fold computes in.
fun ilIsNarrowInt(il: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val typeIndex: Int = il.vars[slot].typeIndex
    if (typeIndex < 0 || typeIndex >= il.types.size()) {
        return false
    }
    val name: Str = il.types[typeIndex]
    return name == "Int" || name == "Int8" || name == "Int16" || name == "Int32"
}

// Whether the operand `j` of a call is the one the emitter spells by its address: a method's
// receiver, the first argument.
fun ilIsReceiver(op: *IlOp, il: *IlBody, j: Int): Bool {
    if (j != ilArgBase(op.kind) || op.operands.size() < 2) {
        return false
    }
    if (op.kind != IlOpKind.Call && op.kind != IlOpKind.CallVoid) {
        return false
    }
    // The record is the `Call`'s second operand and the `CallVoid`'s first.
    var record: Int = op.operands[1]
    if (op.kind == IlOpKind.CallVoid) {
        record = op.operands[0]
    }
    if (record < 0 || record >= il.methods.size()) {
        return false
    }
    return il.methods[record].kind == IlMethodKind.Method
}

// Whether operand `j` of `op` is an argument of a call whose spelling the emitter decides:
// no table places the callee (`IlMethod.unplaced`), or the call carries no record at all
// (the indirect forms). Such an argument may be spelled by the slot's address, so no
// literal stands for the slot there.
fun ilUnplacedArg(op: *IlOp, il: *IlBody, j: Int): Bool {
    val kind: IlOpKind = op.kind
    if (j < ilArgBase(kind)) {
        return false
    }
    // The indirect forms carry no declaration: unknown is not "by value".
    if (kind == IlOpKind.CallIndirect || kind == IlOpKind.CallIndirectVoid) {
        return true
    }
    if (kind != IlOpKind.Call && kind != IlOpKind.CallVoid) {
        return false
    }
    // The record is the `Call`'s second operand and the `CallVoid`'s first.
    val at: Int = ilOperandAt(op.operands, ilReuseArgBase(kind) - 1)
    if (at < 0 || at >= il.methods.size()) {
        return true
    }
    return il.methods[at].unplaced
}

// Whether every read of `slot` takes its value: an operand that takes a value and that no
// callee writes, and not a receiver - but for the `toString` the pass takes whole - and a
// `Pack` element only as the list's own type or as a `Str`'s text (the header).
fun ilReadsByValue(il: *IlBody, facts: *IlFacts, slot: Int): Bool {
    var r: Int = 0
    while (r < facts.readers[slot].size()) {
        val op: *IlOp = *il.ops[facts.readers[slot][r]]
        var seen: Bool = false
        var j: Int = 0
        while (j < op.operands.size()) {
            // Only an operand that names a slot reads one: a call's method record is an
            // index into another table, and one that happens to equal a slot's number is
            // no read of it (`stress/protocols`: `n` in slot 5, the `toString` record 5 -
            // the literal stopped standing for `n`, and its `toString` stayed a call).
            val kind: IlOperandKind = ilOperandKind(op, j)
            if (op.operands[j] == slot && (kind == IlOperandKind.Var || kind == IlOperandKind.Value)) {
                if (kind != IlOperandKind.Value || ilOperandIsOut(il, op, j) || ilUnplacedArg(op, il, j)) {
                    return false
                }
                // A receiver is a place, but for the `toString` the pass takes whole.
                if (ilIsReceiver(op, il, j)
                    && !(j == 2 && ilIsToString(op, il) && ilToStringFolds(il, slot))
                ) {
                    return false
                }
                if (op.kind == IlOpKind.Pack && ilPackRead(il, op, slot) == 0) {
                    return false
                }
                seen = true
            }
            j++
        }
        if (!seen) {
            return false
        }
        r++
    }
    return true
}

// Whether the literal is left out of a division's divisor: a `0` or a `-1` there is `10 / 0`
// in the C++, which it refuses at compile time where the program divided at run time. The fold
// over two literals refuses the same two (`ilIntOp`).
fun ilDivisorRefused(il: *IlBody, op: *IlOp, j: Int, literal: Int): Bool {
    if (op.kind != IlOpKind.BinaryOp || op.operands.size() < 4 || j != 3 || op.operands[1] < 0) {
        return false
    }
    if (op.operands[1] >= il.pool.size()) {
        return false
    }
    val symbol: Str = il.pool[op.operands[1]]
    if (symbol != "/" && symbol != "%" && symbol != "/=" && symbol != "%=") {
        return false
    }
    val text: Str = ilLiteralText(il, literal)
    return text == "0" || text == "0x0" || text == "-1"
}

// `toString` with no arguments, a method.
fun ilIsToString(op: *IlOp, il: *IlBody): Bool {
    if (op.kind != IlOpKind.Call || op.operands.size() != 3) {
        return false
    }
    val record: Int = op.operands[1]
    if (record < 0 || record >= il.methods.size()) {
        return false
    }
    return il.methods[record].kind == IlMethodKind.Method && il.methods[record].name == "toString"
}

// ---- the math folds (was src/parser/FoldMath.kt, a pre-sema tree rewrite) ---------------
//
// The math module's wrappers fold whole on literal arguments, and a float division by an exact power
// of two becomes the multiplication by the reciprocal - both bit-identical rewrites: an identity only
// where the correctly rounded answer is known exactly (a zero keeps its sign, `pow`'s C99 corners),
// a 2^k scaling exact for every input, and never an integer division (it truncates). The tree pass
// gated a *name*; the record gates a *call* - `method.symbol` is the wrapper's, so a program's own
// same-named `sin` never folds and the module's always does.

// Whether `symbol` is the math module's wrapper for `name`: most names own one symbol,
// the float-widened ones two (`simse_math_sin` and `simse_math_sinf`).
fun ilMathSymbol(name: Str, symbol: Str): Bool {
    when (name) {
        "sin" -> {
            return symbol == "simse_math_sin" || symbol == "simse_math_sinf"
        }

        "cos" -> {
            return symbol == "simse_math_cos" || symbol == "simse_math_cosf"
        }

        "tan" -> {
            return symbol == "simse_math_tan" || symbol == "simse_math_tanf"
        }

        "sqrt" -> {
            return symbol == "simse_math_sqrt" || symbol == "simse_math_sqrtf"
        }

        "abs" -> {
            return symbol == "simse_math_fabs" || symbol == "simse_math_fabsf"
        }

        "pow" -> {
            return symbol == "simse_math_pow" || symbol == "simse_math_powf"
        }

        "asin", "acos", "atan" -> {
            return symbol == `simse_math_@name`
        }

        "atan2" -> {
            return symbol == "simse_math_atan2"
        }

        "sinh" -> {
            return symbol == "simse_math_sinh"
        }

        "cosh" -> {
            return symbol == "simse_math_cosh"
        }

        "tanh" -> {
            return symbol == "simse_math_tanh"
        }

        "exp" -> {
            return symbol == "simse_math_exp"
        }

        "log" -> {
            return symbol == "simse_math_log"
        }

        "log2" -> {
            return symbol == "simse_math_log2"
        }

        "log10" -> {
            return symbol == "simse_math_log10"
        }

        "cbrt" -> {
            return symbol == "simse_math_cbrt"
        }

        "floor" -> {
            return symbol == "simse_math_floor"
        }

        "ceil" -> {
            return symbol == "simse_math_ceil"
        }

        "round" -> {
            return symbol == "simse_math_round"
        }
    }
    return false
}

// The zero-preserving functions: `f(+-0)` is that same zero, sign included.
fun ilMathKeepsZero(name: Str): Bool {
    when (name) {
        "sin", "tan", "asin", "atan", "sinh", "tanh", "cbrt" -> {
            return true
        }
    }
    return false
}

// The functions that answer one at zero.
fun ilMathOneAtZero(name: Str): Bool {
    when (name) {
        "cos", "cosh", "exp" -> {
            return true
        }
    }
    return false
}

// The functions that answer zero at one (the logarithms' principal values).
fun ilMathZeroAtOne(name: Str): Bool {
    when (name) {
        "log", "log2", "log10" -> {
            return true
        }
    }
    return false
}

// Every character is a `0` digit; "" qualifies (an absent fraction).
fun ilAllZeros(part: Str): Bool {
    var i: Int = 0
    while (i < part.size()) {
        if (part[i] != '0') {
            return false
        }
        i++
    }
    return true
}

// Every character is a digit 0-9 ("" does not qualify).
fun ilAllDigits(part: Str): Bool {
    if (part.size() == 0) {
        return false
    }
    var i: Int = 0
    while (i < part.size()) {
        val code: Int = Int(part[i])
        if (code < 48 || code > 57) {
            return false
        }
        i++
    }
    return true
}

// A literal's text is a zero: an optional sign, then digits that are all `0`, an
// optional all-zero fraction, and never an exponent (`0`, `0.0`, `-0.0`, `0.000`).
fun ilIsZeroText(text: Str): Bool {
    var body: Str = text
    if (body.size() > 0 && (body[0] == '-' || body[0] == '+')) {
        body = body.substr(1, body.size() - 1)
    }
    if (body.size() == 0 || body.find("e") != -1 || body.find("E") != -1) {
        return false
    }
    var dot: Int = body.find(".")
    var intPart: Str = body
    var fracPart: Str = ""
    if (dot != -1) {
        intPart = body.substr(0, dot)
        fracPart = body.substr(dot + 1, body.size() - dot - 1)
    }
    return ilAllZeros(intPart) && ilAllZeros(fracPart)
}

// A literal's text is a positive one: `1` with an optional all-zero fraction.
fun ilIsOneText(text: Str): Bool {
    if (text.size() == 0 || text.find("e") != -1 || text.find("E") != -1) {
        return false
    }
    var dot: Int = text.find(".")
    var intPart: Str = text
    var fracPart: Str = ""
    if (dot != -1) {
        intPart = text.substr(0, dot)
        fracPart = text.substr(dot + 1, text.size() - dot - 1)
    }
    return intPart == "1" && ilAllZeros(fracPart)
}

// A zero text spelled as a float: "0" becomes "0.0" and "-0" becomes "-0.0", so the
// replacement of a float-returning call is always a float literal; a text that already
// carries a dot stands as written, its sign travelling with it.
fun ilZeroAsFloat(text: Str): Str {
    if (text.find(".") != -1) {
        return text
    }
    if (text.size() > 0 && text[0] == '-') {
        return "-0.0"
    }
    return "0.0"
}

// The multiplication the division peephole spells: the symbol operand is a *positive*
// pool index (a `Text` operand, not a literal's encoded negative), so the texts go in by this add-or-find.
fun ilPoolEnter(il: *IlBody, text: Str): Int {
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

// The reciprocal of a power-of-two float literal's text, as another exact float spelling; "" when
// the text is not an exact power of two (or not a plain decimal). The integer-significand family
// answers `"0." + 5^k padded to k digits` (2^-4 is 0.0625); the fraction family (the fraction 5^k in
// exactly k digits) answers `2^k + ".0"`. A sign travels; an exponent form declines.
fun ilPow2Reciprocal(text: Str): Str {
    if (text.size() == 0 || text.find("e") != -1 || text.find("E") != -1) {
        return ""
    }
    var sign: Str = ""
    var body: Str = text
    if (body[0] == '-') {
        sign = "-"
        body = body.substr(1, body.size() - 1)
    } else if (body[0] == '+') {
        body = body.substr(1, body.size() - 1)
    }
    var dot: Int = body.find(".")
    var intPart: Str = body
    var fracPart: Str = ""
    if (dot != -1) {
        intPart = body.substr(0, dot)
        fracPart = body.substr(dot + 1, body.size() - dot - 1)
    }
    if (!ilAllDigits(intPart) || (fracPart.size() > 0 && !ilAllDigits(fracPart))) {
        return ""
    }
    if (ilAllZeros(fracPart)) {
        // 2^k for some k: peel twos, declining an odd value above one.
        val parsed: Opt<Int64> = litParseInt64(intPart)
        if (!parsed.hasValue()) {
            return ""
        }
        var v: Int64 = parsed.value()
        if (v < 1) {
            return ""
        }
        var k: Int = 0
        var ok: Bool = true
        while (v > 1) {
            if (v % 2 != 0) {
                ok = false
                break
            }
            v = v / 2
            k++
        }
        if (!ok || k > 27) {
            return ""
        }
        if (k == 0) {
            return sign + "1.0"
        }
        var p: Int64 = 1
        var i: Int = 0
        while (i < k) {
            p = p * 5
            i++
        }
        var digits: Str = p.toString()
        var frac: Str = ""
        var z: Int = k - digits.size()
        while (z > 0) {
            frac = frac + "0"
            z--
        }
        return sign + "0." + frac + digits
    }
    // The fraction family: `0.<5^k>` where the fraction has exactly k digits and no
    // leading zero (`0.5`, `0.25`, `0.125` - deeper powers carry a leading zero, like 0.0625, and decline here).
    if (!ilAllZeros(intPart) || fracPart.size() == 0 || fracPart[0] == '0') {
        return ""
    }
    var f: Int64 = 5
    var k: Int = 1
    while (k <= 3) {
        if (fracPart == f.toString()) {
            var r: Int64 = 1
            var j: Int = 0
            while (j < k) {
                r = r * 2
                j++
            }
            return sign + r.toString() + ".0"
        }
        f = f * 5
        k++
    }
    return ""
}

// The math identity one call folds to, as the float literal's pool entry (the argument's
// own when the answer is that argument, `pow(x, 1)`); 1 when it does not fold. The
// arguments are the operands from `from` on, literals by the time the round asks (a
// literal-valued operand was substituted in).
fun ilMathFold(il: *IlBody, name: Str, symbol: Str, operands: List<Int>, from: Int): Int {
    if (!ilMathSymbol(name, symbol)) {
        return 1
    }
    val argc: Int = operands.size() - from
    if (ilMathKeepsZero(name)) {
        if (argc == 1) {
            val text: Str = ilLiteralText(il, operands[from])
            if (text != "" && ilIsZeroText(text)) {
                return ilLiteral(il, ilZeroAsFloat(text))
            }
        }
        return 1
    }
    if (ilMathOneAtZero(name) || ilMathZeroAtOne(name)) {
        if (argc == 1) {
            val text: Str = ilLiteralText(il, operands[from])
            var hit: Bool = ilIsZeroText(text)
            var answer: Str = "1.0"
            if (ilMathZeroAtOne(name)) {
                hit = ilIsOneText(text)
                answer = "0.0"
            }
            if (text != "" && hit) {
                return ilLiteral(il, answer)
            }
        }
        return 1
    }
    if (name == "sqrt") {
        if (argc == 1) {
            val text: Str = ilLiteralText(il, operands[from])
            if (text != "") {
                if (ilIsZeroText(text)) {
                    return ilLiteral(il, ilZeroAsFloat(text))
                }
                if (ilIsOneText(text)) {
                    return ilLiteral(il, "1.0")
                }
            }
        }
        return 1
    }
    if (name == "abs") {
        if (argc == 1) {
            val text: Str = ilLiteralText(il, operands[from])
            // A float literal only (`ilLiteralKindOfText`): `abs(-2)` is the integer's own and stays.
            if (ilLiteralKindOfText(text) == IlLiteralKind.Float && text.size() > 0 && text[0] == '-') {
                return ilLiteral(il, text.substr(1, text.size() - 1))
            }
        }
        return 1
    }
    if (name == "pow") {
        if (argc == 2) {
            val exponent: Str = ilLiteralText(il, operands[from + 1])
            if (exponent != "" && ilIsZeroText(exponent)) {
                // C99: pow(x, +-0) is 1 for every x, NaN included.
                return ilLiteral(il, "1.0")
            }
            val baseAt: Int = operands[from]
            val base: Str = ilLiteralText(il, baseAt)
            if (exponent != "" && ilIsOneText(exponent)
                && ilLiteralKindOfText(base) == IlLiteralKind.Float
            ) {
                // pow(x, 1) is x; the argument stands in the call's place only when it
                // is already a float literal, so the call's type never moves.
                return baseAt
            }
            if (base != "" && ilIsOneText(base)) {
                // C99: pow(+1, y) is 1 for every y, NaN included.
                return ilLiteral(il, "1.0")
            }
        }
        return 1
    }
    if (name == "atan2") {
        if (argc == 2) {
            val yText: Str = ilLiteralText(il, operands[from])
            val xText: Str = ilLiteralText(il, operands[from + 1])
            if (yText != "" && xText != "" && ilIsZeroText(yText) && ilIsOneText(xText)) {
                return ilLiteral(il, ilZeroAsFloat(yText))
            }
        }
        return 1
    }
    return 1
}

// The instruction a branch on a literal becomes: taken is whether it always jumps. Empty for a
// branch on a slot, or for any other instruction.
fun ilBranchTaken(op: *IlOp, il: *IlBody): Opt<Bool> {
    if ((op.kind != IlOpKind.IfTrue && op.kind != IlOpKind.IfFalse) || op.operands.size() < 2) {
        return ()
    }
    val text: Str = ilLiteralText(il, op.operands[0])
    if (ilLiteralKindOfText(text) != IlLiteralKind.Bool) {
        return ()
    }
    var taken: Bool = text == "true"
    if (op.kind == IlOpKind.IfFalse) {
        taken = !taken
    }
    return simse_optSome<Bool>(taken)
}

// The instruction an operation over literals folds to - the arithmetic, the comparison,
// `toString` on a constant, a constant global's read - or empty when it folds nothing.
fun ilFoldOp(il: *IlBody, op: *IlOp): Opt<IlOp> {
    if (op.operands.size() == 0 || op.operands[0] < 0 || op.operands[0] >= il.vars.size()) {
        return ()
    }
    val dst: Int = op.operands[0]
    if (op.kind == IlOpKind.BinaryOp && op.operands.size() >= 4) {
        val symbolAt: Int = op.operands[1]
        if (symbolAt < 0 || symbolAt >= il.pool.size()) {
            return ()
        }
        val symbol: Str = il.pool[symbolAt]
        val left: Str = ilLiteralText(il, op.operands[2])
        val right: Str = ilLiteralText(il, op.operands[3])
        if (left == "" || right == "") {
            return ()
        }
        val leftKind: IlLiteralKind = ilLiteralKindOfText(left)
        val rightKind: IlLiteralKind = ilLiteralKindOfText(right)
        if (leftKind == IlLiteralKind.Int && rightKind == IlLiteralKind.Int) {
            val a: Opt<Int> = ilLiteralInt(left)
            val b: Opt<Int> = ilLiteralInt(right)
            if (!a.hasValue() || !b.hasValue()) {
                return ()
            }
            if (ilArithOp(*symbol)) {
                // Into a slot of the width the fold computes in; an `Int64` destination is left to the C++.
                if (!ilIsNarrowInt(il, dst)) {
                    return ()
                }
                val value: Opt<Int> = ilIntOp(*symbol, a.value(), b.value())
                if (!value.hasValue()) {
                    return ()
                }
                val text: Str = value.value().toString()
                return (IlOp(IlOpKind.SetVar, ilOps2(dst, ilLiteral(il, text))))
            }
            if (ilCompareOp(*symbol)) {
                val value: Opt<Bool> = ilCompareInt(*symbol, a.value(), b.value())
                if (!value.hasValue()) {
                    return ()
                }
                return (IlOp(IlOpKind.SetVar, ilOps2(dst, ilBoolLiteral(il, value.value()))))
            }
            return ()
        }
        if (leftKind == IlLiteralKind.Bool && rightKind == IlLiteralKind.Bool) {
            val value: Opt<Bool> = ilCompareBool(*symbol, left == "true", right == "true")
            if (!value.hasValue()) {
                return ()
            }
            return (IlOp(IlOpKind.SetVar, ilOps2(dst, ilBoolLiteral(il, value.value()))))
        }
        // The division peephole: `x / <an exact power of two>` is `x * <the reciprocal>`,
        // bit-identical for every input (the header). A float spelling only - an integer
        // division truncates - and the built-in spelling only: a division a declared operator implements is that call.
        if (symbol == "/" && op.operands.size() >= 4
            && (op.operands.size() < 5 || op.operands[4] < 0)
        ) {
            val right: Str = ilLiteralText(il, op.operands[3])
            if (ilLiteralKindOfText(right) == IlLiteralKind.Float) {
                val reciprocal: Str = ilPow2Reciprocal(right)
                if (reciprocal != "") {
                    // The two operands spell differently: the symbol is a `Text` operand
                    // (a positive pool index), the reciprocal a literal `Value` (the encoded negative).
                    var times: IlOp = ilWithOperand(*op, 3, ilLiteral(il, reciprocal))
                    times = ilWithOperand(*times, 1, ilPoolEnter(il, "*"))
                    return (times)
                }
            }
        }
        return ()
    }
    if (op.kind == IlOpKind.Call && op.operands.size() >= 3) {
        // `toString` with no arguments, a method, on an `Int` or a `Bool` literal.
        val record: Int = op.operands[1]
        if (record < 0 || record >= il.methods.size()) {
            return ()
        }
        if (il.methods[record].kind != IlMethodKind.Method || il.methods[record].name != "toString") {
            // The math identities: a call whose record names one of the module's wrappers,
            // its arguments literal, is the answer the correctly rounded function gives
            // (`ilMathFold`'s table). A free call's arguments start at operand 2, the destination and the record before them.
            val method: IlMethod = *il.methods[record]
            if (method.kind == IlMethodKind.Function
                && ilMathSymbol(method.name, method.symbol)
            ) {
                val answer: Int = ilMathFold(il, method.name, method.symbol, op.operands, 2)
                if (answer != 1) {
                    return (IlOp(IlOpKind.SetVar, ilOps2(dst, answer)))
                }
            }
            return ()
        }
        val quoted: Int = ilStringified(il, op.operands[2])
        if (quoted == 1) {
            return ()
        }
        return (IlOp(IlOpKind.SetVar, ilOps2(dst, quoted)))
    }
    if (op.kind == IlOpKind.GetStatic && op.operands.size() > 1) {
        val name: Int = op.operands[1]
        if (name < 0 || name >= il.pool.size()) {
            return ()
        }
        val globals: *Dictionary<Str, IlConstGlobal> = getIlConstGlobals()
        val found: *IlConstGlobal = globals.getPtr(il.pool[name])
        if (found == null) {
            return ()
        }
        val entry: IlConstGlobal = * found
        if (diagOn("codegen")) {
            val foldName: Str = il.pool[name]
            diagTrace("codegen", `const global: folded '@foldName'`)
        }
        return (IlOp(IlOpKind.SetVar, ilOps2(dst, ilLiteral(il, entry.text))))
    }
    return ()
}

// One round over the body: the reads of a slot written once with a literal become the literal,
// then every operation folds, then a branch on a literal. Answers whether anything moved.
fun ilFoldConstantsRound(il: *IlBody): Bool {
    val count: Int = il.ops.size()
    val slots: Int = il.vars.size()
    if (count == 0 || slots == 0) {
        return false
    }
    val facts: IlFacts = ilFactsOf(il)

    // The slots written exactly once, with a literal that is a value of their type and that
    // nothing hands out: the literal each stands for (1 - an operand no literal has - when none).
    var writes: List<Int> = List<Int>(slots, 0)
    var literalOf: List<Int> = List<Int>(slots, 1)
    // The one instruction that writes a slot, for a construction the fold reads back.
    var writerOf: List<Int> = List<Int>(slots, -1)
    var i: Int = 0
    while (i < count) {
        val op: IlOp = il.ops[i]
        if (facts.writes[i].size() == 1) {
            val slot: Int = facts.writes[i][0]
            writes[slot] = writes[slot] + 1
            writerOf[slot] = i
            if (op.kind == IlOpKind.SetVar && op.operands.size() > 1 && op.operands[1] < 0
                && ilLiteralFits(il, slot, op.operands[1])
            ) {
                literalOf[slot] = op.operands[1]
            }
        }
        i++
    }
    i = 0
    while (i < slots) {
        if (writes[i] != 1 || (facts.escapes[i] && !ilReadsByValue(il, *facts, i))) {
            literalOf[i] = 1
        }
        i++
    }

    var available: Dictionary<Int, Int> = Dictionary<Int, Int>()
    var ops: List<IlOp> = List<IlOp>()
    var lines: List<Int> = List<Int>()
    var cols: List<Int> = List<Int>()
    var changed: Bool = false
    i = 0
    while (i < count) {
        val op: IlOp = il.ops[i]
        // A jump may land here from anywhere, so nothing written before is certain.
        if (op.kind == IlOpKind.Label || op.kind == IlOpKind.Goto) {
            available = Dictionary<Int, Int>()
        }
        var current: IlOp = op
        var j: Int = 0
        while (j < op.operands.size() && available.size() > 0) {
            val slot: Int = op.operands[j]
            if (slot >= 0 && slot < slots && ilOperandKind(*current, j) == IlOperandKind.Value
                && !ilOperandIsOut(il, *current, j) && !ilIsReceiver(*current, il, j)
            ) {
                val found: *Int = available.getPtr(slot)
                if (found != null) {
                    // A `Pack` element of another type is the literal's text (`ilPackRead`).
                    var value: Int = * found
                    if (ilDivisorRefused(il, *current, j, value)) {
                        value = 1
                    }
                    if (current.kind == IlOpKind.Pack) {
                        value = 1
                        if (ilPackRead(il, *current, slot) == 2) {
                            value = ilStringifiedAs(il, * found, ilTypeName(il, il.vars[slot].typeIndex))
                        }
                    }
                    if (value != 1) {
                        current = ilWithOperand(*current, j, value)
                        changed = true
                    }
                }
            }
            j++
        }
        // A literal `Int` or `Bool` riding on a `Pack` into a `List<Str>` is its text as well
        // (`ilPackRead`'s rule for a slot's literal): no slot stands for it to be read
        // through, so `"x${5}y"` carried the number to a list C++ read as a count.
        if (current.kind == IlOpKind.Pack && ilPackElement(il, *current) == "Str") {
            var k: Int = 1
            while (k < current.operands.size()) {
                val riding: Int = current.operands[k]
                var quoted: Int = 1
                if (riding < 0) {
                    quoted = ilItemStringified(il, riding)
                }
                if (quoted != 1) {
                    current = ilWithOperand(*current, k, quoted)
                    changed = true
                }
                k++
            }
        }
        var gone: Bool = false
        val taken: Opt<Bool> = ilBranchTaken(*current, il)
        if (taken.hasValue()) {
            changed = true
            if (taken.value()) {
                current = IlOp(IlOpKind.Goto, ilOps1(current.operands[1]))
            } else {
                gone = true
            }
        } else {
            // `toString` on a slot a literal stands for: the call goes whole, spelled with the
            // literal's text - at the slot's own width (`ilStringifiedAs`). A slot a `UInt64`
            // construction built from a literal is spelled by that native, run here.
            var receiverLit: Int = 1
            var receiverSlot: Int = -1
            if (ilIsToString(*current, il) && current.operands[2] >= 0
                && current.operands[2] < slots
            ) {
                receiverSlot = current.operands[2]
                val found: *Int = available.getPtr(receiverSlot)
                if (found != null) {
                    receiverLit = * found
                }
            }
            var text: Int = 1
            if (receiverSlot >= 0) {
                if (receiverLit < 0) {
                    text = ilStringifiedAs(il, receiverLit, ilTypeName(il, il.vars[receiverSlot].typeIndex))
                } else {
                    text = ilConstructedText(il, *current, writerOf[receiverSlot])
                }
            }
            if (text != 1) {
                current = IlOp(IlOpKind.SetVar, ilOps2(current.operands[0], text))
                changed = true
            } else {
                var offered: IlOp = current
                if (receiverLit < 0) {
                    offered = ilWithOperand(*current, 2, receiverLit)
                }
                val folded: Opt<IlOp> = ilFoldOp(il, *offered)
                if (folded.hasValue()) {
                    current = folded.value()
                    changed = true
                }
            }
        }
        if (!gone) {
            ops.append(current)
            lines.append(il.lines[i])
            cols.append(il.cols[i])
            // The slot's one write, with a literal: it stands for it from here on.
            if (current.kind == IlOpKind.SetVar && current.operands.size() > 1
                && current.operands[1] < 0 && current.operands[0] >= 0 && current.operands[0] < slots
                && literalOf[current.operands[0]] == current.operands[1]
            ) {
                available.insert(current.operands[0], current.operands[1])
            }
        }
        i++
    }
    if (!changed) {
        return false
    }
    il.ops = ops
    il.lines = lines
    il.cols = cols
    return true
}

// The instruction with operand `j` replaced.
fun ilWithOperand(op: IlOp, j: Int, value: Int): IlOp {
    var operands: List<Int> = List<Int>()
    for (k in 0 until op.operands.size()) {
        if (k == j) {
            operands.append(value)
        } else {
            operands.append(op.operands[k])
        }
    }
    return IlOp(op.kind, operands)
}

// The body with its constants folded, to a fixed point. Answers whether it changed.
fun ilFoldConstants(il: *IlBody): Bool {
    var changed: Bool = false
    var again: Bool = true
    var round: Int = 0
    while (again && round < 16) {
        round++
        again = ilFoldConstantsRound(il)
        if (again) {
            changed = true
        }
    }
    return changed
}

// Every body of a unit - the function and the lambdas it constructs.
fun ilFoldConstantsUnit(unit: *IlUnit): Bool {
    var changed: Bool = ilFoldConstants(*unit.body)
    for (*lambda in unit.lambdas) {
        if (ilFoldConstants(lambda)) {
            changed = true
        }
    }
    return changed
}
