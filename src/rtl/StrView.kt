// StrView.kt — `StrView` is `Span<Char>` under a second name; the text operations below are what the
// name adds (specs/built-in-types.md). The emitted C++ spells `Span<Char>` everywhere (types.hpp keeps
// a `using` for hand-written C++); comparisons are the `memCompare` intrinsic (`std::memcmp`), word loads.

package rtl

typealias StrView = Span<Char>

// The span's own members under the view's names (generated from `src/rtl/Span.kt`): `size`, `isEmpty`,
// `slice`, `at` and `atPtr` are reached through the alias - no passthrough declaration is needed.

// Read-only, so auto-borrow works the parameter: `text` is a `*Str` in the emitted signature
// and the scanner's table lookup passes a pointer into the table, with nothing copied.
fun StrView.startsWith(text: Str): Bool {
    val count = text.size()
    val thisLen = this.len
    if (count > thisLen) {
        return false
    }
    val compareResult = memCompare(this.ptr, 0, strBytes(text), 0, count)
    return compareResult == 0
}

// The index of the first occurrence of `sub`, or -1 (compared in place). `memFindByte`
// (`memchr`) jumps to each candidate first byte and `memCompare` (`memcmp`) confirms the
// rest - the shape `std::string::find` has, which is what this replaces byte-loop by byte-loop.
fun StrView.find(sub: Str): Int {
    val needle = sub.size()
    if (needle == 0) {
        return 0
    }
    val len = this.size()
    if (needle > len) {
        return -1
    }
    val subBytes = strBytes(sub)
    var i = memFindByte(this.ptr, 0, len, subBytes[0])
    while (i >= 0 && i + needle <= len) {
        if (needle == 1 || memCompare(this.ptr, i, subBytes, 0, needle) == 0) {
            return i
        }
        i = memFindByte(this.ptr, i + 1, len - i - 1, subBytes[0])
    }
    return -1
}

// `indexOf` is the other spelling of `find`.
fun StrView.indexOf(sub: Str): Int {
    return this.find(sub)
}

// The view needle: compared in place, so a call site that already has a view copies nothing (`find`'s
// `Str` parameter materializes an owned needle per call). A name of its own, not a second `find`: two
// same-arity overloads leave the emitted call to C++, which does not know the receiver's `Str` was borrowed.
fun StrView.findView(sub: StrView): Int {
    val needle = sub.size()
    if (needle == 0) {
        return 0
    }
    val len = this.size()
    if (needle > len) {
        return -1
    }
    var i = memFindByte(this.ptr, 0, len, sub.ptr[0])
    while (i >= 0 && i + needle <= len) {
        if (needle == 1 || memCompare(this.ptr, i, sub.ptr, 0, needle) == 0) {
            return i
        }
        i = memFindByte(this.ptr, i + 1, len - i - 1, sub.ptr[0])
    }
    return -1
}

fun StrView.indexOfView(sub: StrView): Int {
    return this.findView(sub)
}

// The owned copy of `count` bytes from `from`, clamped like `Str.substr` (`rtl.kt`):
// `from` is clamped to [0, size], and a negative count takes the rest.
fun StrView.substr(from: Int, count: Int): Str {
    val len = this.size()
    var begin = from
    if (begin < 0) {
        begin = 0
    }
    if (begin > len) {
        begin = len
    }
    var take = len - begin
    if (count >= 0 && count < take) {
        take = count
    }
    var out: Str
    if (take > 0) {
        out.setBytes(this.ptr, begin, take)
    }
    return out
}

fun StrView.toString(): Str {
    return this.substr(0, this.size())
}

// `a < b` and its family: the byte compare lives here, not in the C++ header (specs/functions.md).
// The rule is `SmString::compareBytes`'s - the common prefix decides, then the shorter text is
// smaller - and a `Str` operand is read as a view of itself at the call site.
operator fun StrView.compareTo(other: StrView): Int {
    if (this.len <= other.len) {
        val diff = memCompare(this.ptr, 0, other.ptr, 0, this.len)
        if (diff != 0) {
            return diff
        }
        if (this.len == other.len) {
            return 0
        }
        return -1
    }
    val diff = memCompare(this.ptr, 0, other.ptr, 0, other.len)
    if (diff != 0) {
        return diff
    }
    return 1
}

// `a == b`: the lengths must agree and then the bytes (`count == 0` compares nothing,
// which is what makes two empty views equal). Never compares past the shorter text.
operator fun StrView.equals(other: StrView): Bool {
    if (this.len != other.len) {
        return false
    }
    return memCompare(this.ptr, 0, other.ptr, 0, this.len) == 0
}

// `a + b`: one owned `Str` of both views, a block copy each - the first is placed by
// `setBytes`, the second is appended into the tail `resize` made. The result type is what
// an unannotated local infers (`val joined = view + "!"`).
operator fun StrView.plus(other: StrView): Str {
    var result: Str
    result.setBytes(this.ptr, 0, this.len)
    if (other.len > 0) {
        val at = result.size()
        result.resize(at + other.len)
        memCopy(strBytes(*result), at, other.ptr, 0, other.len)
    }
    return result
}

// A view over a string's bytes, borrowing the string (which must outlive the view).
@SmGen("res", "strview", "simse_spanOfStr")
data fun spanOfStr(text: *Str): StrView
