// ConstIl.kt
//
// Constants and branches on the form: the statement optimizer's `foldConst`, `foldAll` (the
// arithmetic, the comparison and the `toString` folds) and `foldBranch` as one pass over the
// instruction list, to a fixed point.
//
//   t = 5;  u = t + 1;      ->   u = 6;          (a slot written once, with a literal)
//   t = 4 * 5;              ->   t = 20;
//   t = 3 > 2;              ->   t = true;
//   t = 42.toString();      ->   t = "42";
//   t = limit;              ->   t = 10;         (a file-level constant, `ConstGlobals.kt`)
//   if (true) goto L;      ->   goto L;          if (false) goto L;  ->  (gone)
//
// A slot the body writes exactly once, with a literal, and never hands out, stands for that
// literal at every read after the write - in an operand that takes a value, never a place: an
// address, a receiver a store goes through - until a label or a `goto` clears it, since a jump
// may land between the write and the read. Deliberately not a dataflow analysis, as the
// statement pass was not.
//
// "Never hands out" is read more exactly than the statement pass could read it. The facts
// count every argument of a call as handed out, since a callee may write what it is given;
// but the call's record says which positions it writes, and the emitter says which it spells
// by an address. A slot whose every read is an operand that takes a value that no callee
// writes is not handed out at all - so a local handed to a call by value stands for its
// literal there (`out += text`, which is `plusAssign(out, text)` on the form and was not a
// call yet when the statement pass read it), and so does a temporary the extractor made of a
// literal argument (`println(10)` is `t = 10;  println(t)`).
//
// Three kinds of read are not that, and each stopped the corpus at a `List<Str>{5}` that
// is not a C++ value:
//
//   - a method's receiver, which the emitter spells by its address, a place the literal is
//     not - except the one call the pass takes whole, `toString` with no arguments on a
//     number or a bool, where the receiver is never spelled;
//   - an argument of a call the tables did not place (`IlMethod.unplaced`): no declaration
//     says whether the emitter spells it by value or by the slot's address - a task factory
//     picks the overload that borrows (`tellTask(s, xs)`, `stress/task-spawn-copy`) - and a
//     literal has no storage to lend;
//   - an element of a `Pack` that is not of the list's own type: a `List<Str>` packs a
//     number or a bool as its text (the stringification builtins' items, `"n is $n"`), so the
//     literal stands there as a string literal, and any other conversion is left alone;
//   - a slot the literal is not a value of: a narrow `Int` wraps what does not fit (`Int8`
//     holds 300 as 44), so a literal stands for its slot only in range and of its type
//     (`ilLiteralFits`).
//
// An operation over literals is its value: `Int` only for the arithmetic (a `Float64` fold
// needs a spelling that parses back to the same bits), and only into a slot of an `Int`'s
// width - the statement pass computed in `Int` whatever the destination was, which an `Int64`
// destination would read wrong. A division or a remainder by 0 or -1, or a shift past 31, is
// left alone: those are undefined, not values. A comparison of two `Int` or two `Bool`
// literals is the `Bool`. `toString` on an `Int` or a `Bool` literal is the constant's text.
// A branch on a literal is the `goto` it always takes, or nothing.
//
// The rules feed one another in the order the statement passes ran in a round: a constant
// global is a literal, a slot written once with a literal stands for it at its reads, and
// what that leaves between literals folds. What a fold writes - a literal into a slot written
// once - is available to the reads after it in the same walk, and the walk runs again until
// nothing moves.

package linear

import compiler

import common

// The pool entry of a literal, added when the body has none. A literal operand is negative:
// it names `pool[-1-n]`.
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

// The string literal an `Int` or a `Bool` literal's `toString` is, in the pool's spelling
// (a string keeps its quotes), or 1 for any other literal. The arithmetic writes a negative
// number as one literal, so the text is read back as its value.
fun ilStringified(il: *IlBody, literal: Int): Int {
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
    } else {
        return 1
    }
    val quoted: Str = `"@digits"`
    return ilLiteral(il, quoted)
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

// Whether the literal is a value of the slot's own type, so that it may stand for the slot
// where the slot is read by value: the slot is of a simple value type of the literal's kind
// (`ilConstTypeKind`), and a narrow `Int` can hold it. An `Int8` wraps what does not fit -
// `Int8 = 300` reads 44 - and a `Char` literal in an `Int` slot is a number the emitter would
// spell as a character.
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

// Whether `toString` on the slot folds whole: the two kinds the fold reads, a `Bool` and an
// `Int` of a 32-bit width.
fun ilToStringFolds(il: *IlBody, slot: Int): Bool {
    if (ilIsNarrowInt(il, slot)) {
        return true
    }
    return slot >= 0 && slot < il.vars.size() && ilTypeName(il, il.vars[slot].typeIndex) == "Bool"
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
    if (wanted == "Str" && ilToStringFolds(il, slot)) {
        return 2
    }
    return 0
}

// Whether a slot's declared type is an `Int` of a 32-bit width - the widths the arithmetic
// fold computes in.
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
// The math module's wrappers (`modules/math/api.kt`, `@SmGen("res", "libm", ...)`) fold
// whole when their arguments are literals, and a float division by an exact power of two
// becomes the multiplication by the reciprocal. Both are bit-identical rewrites: an
// identity only where the correctly rounded function's answer is known exactly (a zero
// keeps its sign, `pow`'s C99 corner answers), never an evaluated approximation; and a
// scaling by 2^k, exact in both directions for every input - signs, zeros, infinities,
// NaNs and subnormals included - with the reciprocal's decimal spelling round-tripping
// because powers of two are finite decimals. An integer division never qualifies: it
// truncates, and `x / 2` is not `x * 0.5`.
//
// The tree pass gated a *name* ("every declaration of it is the module's wrapper"); the
// record gates a *call* - `method.symbol` is the wrapper's for its name, so a program's
// own same-named `sin` never folds and the module's always does, whatever else the
// program declares.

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
// pool index (a `Text` operand, not a literal's encoded negative), so the texts go in by
// this add-or-find.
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

// The reciprocal of a power-of-two float literal's text, as another exact float
// spelling; "" when the text is not an exact power of two (or not a plain decimal).
// The integer-significand family (`2.0`, `4.0`, `1024.0`) answers `"0." + 5^k padded
// to k digits` (2^-4 is 0.0625); the fraction family (`0.5`, `0.25`, `0.125` - the
// texts whose fraction is 5^k in exactly k digits) answers `2^k + ".0"`. A sign
// travels; an exponent form or a non-power-of-two declines.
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
    // leading zero (`0.5`, `0.25`, `0.125` - deeper powers carry a leading zero, like
    // 0.0625, and decline here).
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
            // A float literal only (`ilLiteralKindOfText`): `abs(-2)` is the integer's
            // own and stays.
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
                // Into a slot of the width the fold computes in; an `Int64` destination is
                // left to the C++.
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
        // division truncates - and the built-in spelling only: a division a declared
        // operator implements is that call.
        if (symbol == "/" && op.operands.size() >= 4
            && (op.operands.size() < 5 || op.operands[4] < 0)
        ) {
            val right: Str = ilLiteralText(il, op.operands[3])
            if (ilLiteralKindOfText(right) == IlLiteralKind.Float) {
                val reciprocal: Str = ilPow2Reciprocal(right)
                if (reciprocal != "") {
                    // The two operands spell differently: the symbol is a `Text` operand
                    // (a positive pool index), the reciprocal a literal `Value` (the
                    // encoded negative).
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
            // (`ilMathFold`'s table). A free call's arguments start at operand 2, the
            // destination and the record before them.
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
    // nothing hands out: the literal each stands for (1 - an operand no literal has - when
    // none).
    var writes: List<Int> = List<Int>(slots, 0)
    var literalOf: List<Int> = List<Int>(slots, 1)
    var i: Int = 0
    while (i < count) {
        val op: IlOp = il.ops[i]
        if (facts.writes[i].size() == 1) {
            val slot: Int = facts.writes[i][0]
            writes[slot] = writes[slot] + 1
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
                            value = ilStringified(il, * found)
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
                    quoted = ilStringified(il, riding)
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
            // `toString` on a slot a literal stands for: the call goes whole, so the receiver
            // is spelled with the literal only where nothing spells it.
            var receiverLit: Int = 1
            if (ilIsToString(*current, il) && current.operands[2] >= 0
                && current.operands[2] < slots
            ) {
                val found: *Int = available.getPtr(current.operands[2])
                if (found != null) {
                    receiverLit = * found
                }
            }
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
    var k: Int = 0
    while (k < op.operands.size()) {
        if (k == j) {
            operands.append(value)
        } else {
            operands.append(op.operands[k])
        }
        k++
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
