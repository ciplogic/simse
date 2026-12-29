// literals.kt — string-literal decoding shared by three callers that must agree: the emitter's
// byte length (pool length index, concat expansion), the parser's `when` lowering, and the
// interpolation desugar (`litTextDenotes`); escapes are the language's own (specs/built-in-types.md).

package common

fun litIsHexDigit(ch: Char): Bool {
    return (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F')
}

// How many bytes a string literal's source text (quotes included) denotes - what the length
// index carries. The pool stores the texts adjacent and C++ decodes them, so this only has to
// agree about escape cost: one byte each for the language's set, a run for the rest.
fun litByteLength(text: *Str): Int {
    if (text.size() < 2 || text[0] != '\"') {
        return text.size()
    }
    var count: Int = 0
    val end: Int = text.size() - 1
    var i: Int = 1
    while (i < end) {
        if (text[i] != '\\') {
            count++
            i++
            continue
        }
        i++
        if (i >= end) {
            break
        }
        val escape: Char = text[i]
        i++
        if (escape == 'x') {
            while (i < end && litIsHexDigit(text[i])) {
                i++
            }
        } else if (escape >= '0' && escape <= '7') {
            var digits: Int = 1
            while (digits < 3 && i < end && text[i] >= '0' && text[i] <= '7') {
                i++
                digits++
            }
        }
        count++
    }
    return count
}

// Whether a literal's source text (content, escapes as written) denotes the byte `wanted`
// anywhere - the same walk as `litByteLength`, asked of the byte. An escape it cannot decide
// (`\u`, an out-of-range run) counts as denoting it: the caller needs a *free* byte, and a maybe is not free.
fun litTextDenotes(text: *Str, wanted: Char): Bool {
    val target: Int = wanted
    val end: Int = text.size()
    var i: Int = 0
    while (i < end) {
        val ch: Char = text[i]
        if (ch != '\\') {
            if (ch == wanted) {
                return true
            }
            i++
            continue
        }
        i++
        if (i >= end) {
            return false
        }
        val escape: Char = text[i]
        i++
        var value: Int = litEscapeByte(escape)
        if (escape == 'x') {
            var run: Int = 0
            var digits: Int = 0
            while (i < end && litIsHexDigit(text[i])) {
                if (run <= 4095) {
                    run = run * 16 + litHexValue(text[i])
                }
                digits++
                i++
            }
            value = -1
            if (digits > 0 && run <= 255) {
                value = run
            }
        } else if (escape >= '0' && escape <= '7') {
            var run: Int = escape - '0'
            var digits: Int = 1
            while (digits < 3 && i < end && text[i] >= '0' && text[i] <= '7') {
                run = run * 8 + (text[i] - '0')
                i++
                digits++
            }
            value = run
        }
        if (value < 0 || value == target) {
            return true
        }
    }
    return false
}

// The byte a single-character escape denotes, -1 for one this cannot say. The literal is emitted
// as written, so C++ decodes it; `\u`/`\U` are C++'s universal names, which the language does not
// have and which may denote any byte, so they say nothing.
fun litEscapeByte(escape: Char): Int {
    when (escape) {
        'n' -> {
            return 10
        }
        't' -> {
            return 9
        }
        'r' -> {
            return 13
        }
        'a' -> {
            return 7
        }
        'b' -> {
            return 8
        }
        'f' -> {
            return 12
        }
        'v' -> {
            return 11
        }
        'u', 'U' -> {
            return -1
        }
    }
    return escape
}

// The `'c'` a string literal's first byte can be read as, or "" when it cannot be spelled as a
// character literal (a control byte, a byte of a longer character, non-printable ASCII). A
// spelling here lets the `when` lowering test a first byte directly instead of comparing the
// whole string; only printable ASCII is spelled, so no value ever leaves `Char`'s range.
fun litCharSpelling(text: *Str): Str {
    if (text.size() < 2 || text[0] != '\"') {
        return ""
    }
    val end: Int = text.size() - 1
    if (1 >= end) {
        return ""
    }
    if (text[1] != '\\') {
        val ch: Char = text[1]
        if (ch < ' ' || ch > '~') {
            return ""
        }
        return litSpellChar(ch)
    }
    // A one-character escape whose byte is itself a printable ASCII character. The others
    // (`\n`, `\t`, `\0`, `\xNN`, octal) denote bytes no character literal should carry.
    if (2 >= end) {
        return ""
    }
    val escape: Char = text[2]
    if (escape == '\\' || escape == '\'' || escape == '\"') {
        return litSpellChar(escape)
    }
    return ""
}

// The quoted spelling of a backtick string (specs/built-in-types.md): its token text is the whole
// backtick run, and the string pool needs an ordinary C++ string literal, so backslash and double
// quote are escaped and every line ending (CRLF or lone CR) becomes one newline escape.
fun litRawString(text: *Str): Str {
    var out: Str = "\""
    val end: Int = text.size() - 1
    var i: Int = 1
    while (i < end) {
        val ch: Char = text[i]
        if (ch == '\\' || ch == '\"') {
            out.append('\\')
            out.append(ch)
        } else if (ch == '\r') {
            if (i + 1 < end && text[i + 1] == '\n') {
                i++
            }
            out.append('\\')
            out.append('n')
        } else if (ch == '\n') {
            out.append('\\')
            out.append('n')
        } else {
            out.append(ch)
        }
        i++
    }
    out.append('\"')
    return out
}

fun litSpellChar(ch: Char): Str {
    var out: Str = "'"
    if (ch == '\'' || ch == '\\') {
        out.append('\\')
    }
    out.append(ch)
    out.append('\'')
    return out
}

// A hexadecimal digit's value (the caller has checked `litIsHexDigit`).
fun litHexValue(ch: Char): Int {
    val v: Int = ch - '0'
    if (v >= 0 && v <= 9) {
        return v
    }
    if (ch >= 'a' && ch <= 'f') {
        return ch - 'a' + 10
    }
    return ch - 'A' + 10
}

// An integer literal's value in `Int64` (`0x`/`0X` hexadecimal, else decimal - the scanner has
// already refused what neither spells), magnitude only since the sign is the unary operator's;
// none when the text is malformed or the value outranks `Int64`'s own range.
fun litParseInt64(text: Str): Opt<Int64> {
    if (text.size() > 2 && text[0] == '0' && (text[1] == 'x' || text[1] == 'X')) {
        var value: Int64 = 0
        var overflow: Bool = false
        var i: Int = 2
        while (i < text.size()) {
            val ch: Char = text[i]
            if (!litIsHexDigit(ch)) {
                return simse_optNone<Int64>()
            }
            if (!overflow) {
                value = value * 16 + litHexValue(ch)
                if (value < 0) {
                    // The accumulate wrapped past `Int64`'s top: no literal there.
                    overflow = true
                }
            }
            i++
        }
        if (overflow) {
            return simse_optNone<Int64>()
        }
        return simse_optSome<Int64>(value)
    }
    val parsed: Opt<Int> = text.toInt()
    if (!parsed.hasValue()) {
        return simse_optNone<Int64>()
    }
    val widened: Int64 = parsed.value()
    return simse_optSome<Int64>(widened)
}

// Whether an integer literal's magnitude outranks `Int32` (an `Int64` literal): decimal
// by digit count against "2147483647", hexadecimal by value against 0x7FFFFFFF. A value
// past even `Int64` is the widest literal there is.
fun litIntLiteralIsInt64(text: Str): Bool {
    if (text.size() > 2 && text[0] == '0' && (text[1] == 'x' || text[1] == 'X')) {
        val parsed: Opt<Int64> = litParseInt64(text)
        if (!parsed.hasValue()) {
            return true
        }
        return parsed.value() > 2147483647
    }
    val digits: Int = text.size()
    if (digits < 10) {
        return false
    }
    if (digits > 10) {
        return true
    }
    return text > "2147483647"
}
