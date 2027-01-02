// rtl.kt — the prelude: declarations in every program's module scope, so these operations need no
// import. A declaration's C++ is named by its `@SmGen` attribute (`native(symbol)` is the `cpp`
// generator's sugar); one with a body is emitted like any other function.

package rtl

// `for (x in c)` is `for (x in c.iterValues())`: anything with an `iterValues` in scope is iterable
// (impl_specs/for.md). A *container's* `for` is rewritten to iterate its span, so the span's walks
// below are the only iterator machines a program carries - `List`, `Array` and `Str` name none of their own.
fun Span<T>.iterValues<T>(): ..T {
    var i: Int = 0
    val len = this.size();
    while (i < len) {
        yield this[i]
        i++
    }
}

// The pointer form, `for (*x in c)`: the same walk handing out each element's *place* (the short name
// because a pipeline, `modules/linq`, is pointer-typed end to end). The place comes from `atPtr`, not
// `* this[i]`: an index read through `operator get` is a *value*, whose address would be a temporary's.
fun Span<T>.iter<T>(): ..*T {
    var i: Int = 0
    val len = this.size();
    while (i < len) {
        yield this.atPtr(i)
        i++
    }
}

// `array.iterOf()`: the array's walk as a source of its own, the machine
// `spanOfArray(arr).iter()` builds (`for (*x in arr)` spells the same walk). It is the short
// form a *pipeline* starts from, where `spanOfArray(x).iter()` is the long one.
fun Array<T>.iterOf<T>(): ..*T {
    var view: Span<T> = spanOfArray(this)
    var i: Int = 0
    val len: Int = view.size()
    while (i < len) {
        yield view.atPtr(i)
        i++
    }
}

// The machine contract every `yield` body compiles to (`impl_specs/yield.md`): `tryAdvance` steps and
// writes the element through the caller's slot - no `current` field read; a pointer machine's place
// element keeps a chain zero-copy. A protocol, not an interface: no boxing, no vtable.
protocol fun Yieldable<TStateMachine, TItem> TStateMachine.tryAdvance(current: *TItem): Bool

// The element as a *copy*: `..*T.toValues()` is the value machine a `for (x in m)` walks,
// spelled as a pipeline step. The copy lives in the machine's `value` field across the
// yield, so the place the machine hands out is the copy itself.
fun Yieldable<*T>.toValues<T>(): ..T {
    var item: *T
    while (this.tryAdvance(&item)) {
        var value: T = *item
        yield value
    }
}

// `repeat(n) { it }`: the count loop with the iteration index as `it`, the canonical
// trailing-lambda call. `body` is a `(Int) -> Unit` callable: a block whose last statement
// is not a value (a write, a call returning nothing) is the shape a `Unit` result takes.
fun repeat(n: Int, body: (Int) -> Unit): Unit {
    var i: Int = 0
    while (i < n) {
        body(i)
        i++
    }
}

// `xs.forEach { it }`: each element in order, the value form of `for (x in xs)` as a call.
fun List<T>.forEach<T>(f: (T) -> Unit): Unit {
    for (x in this) {
        f(x)
    }
}

fun Array<T>.forEach<T>(f: (T) -> Unit): Unit {
    var i: Int = 0
    val len: Int = this.count()
    while (i < len) {
        f(this[i])
        i++
    }
}

// And back: the place of what a value machine yielded (`this.current`), so a chain that
// needs `..*T` again (`select`, `where`) takes it without a `toList` round trip.
fun Yieldable<T>.toPtrs<T>(): ..*T {
    while (this.advance()) {
        yield *this.current
    }
}

// A machine is already iterable: `x.iterValues()` on one *is* `x`.

@SmGen("res", "listops", "simse_list_append", "mutates", "grows")
fun append<T>(this: List<T>, value: T): Unit

// The list literal: `listOf<Str>("a", "b")` builds one `Pack` in that order, with no call
// emitted. The `*List<T>` parameter is what makes the trailing arguments pack, and
// `List<T>(n, value)` is the count construction rather than a literal (specs/containers.md).
@SmGen("res", "listops", "simse_listOf")
borrow fun listOf<T>(values: *List<T>): List<T>

@SmGen("res", "listops", "simse_list_removeAt", "mutates")
fun removeAt<T>(this: List<T>, index: Int): Unit

@SmGen("res", "listops", "simse_list_removeRange", "mutates")
fun removeRange<T>(this: List<T>, start: Int, end: Int): Unit

// Empties the list, keeping its capacity (the storage's own `clear`): a walk rebuilt
// between rounds starts from an empty list without dropping the buffer it grew.
@SmGen("res", "liststorage", "simse_list_clear", "mutates")
fun clear<T>(this: List<T>): Unit

// Pre-allocates the storage for a run of `append` (the hint `Str.reserve` is): the count
// is not a length, and the list keeps its size.
@SmGen("res", "liststorage", "simse_list_reserve", "mutates", "grows")
fun reserve<T>(this: List<T>, count: Int): Unit

@SmGen("res", "dictops", "simse_list_contains")
borrow fun contains<T>(this: List<T>, value: T): Bool

// The `in` operator's other receivers (`x in c` is `c.contains(x)`, the parser's sugar):
// a byte walk for the `Char` test (no temporary built), the view search for a `Str` inside
// a `Str`, and the span walk a `Span`/`StrView` and (through it) an `Array` take.
fun Str.contains(value: Char): Bool {
    var i: Int = 0
    val len: Int = this.size()
    while (i < len) {
        if (this[i] == value) {
            return true
        }
        i++
    }
    return false
}

fun Str.contains(value: Str): Bool {
    return this.indexOf(value) != -1
}

fun Span<T>.contains<T>(value: T): Bool {
    var i: Int = 0
    val len: Int = this.size()
    while (i < len) {
        if (this[i] == value) {
            return true
        }
        i++
    }
    return false
}

fun Array<T>.contains<T>(value: T): Bool {
    return spanOfArray(this).contains(value)
}

// A dictionary tests its keys: `k in dict` is key membership, the Kotlin reading of `in`
// on a map.
fun Dictionary<K, V>.contains<K, V>(key: K): Bool {
    return this.has(key)
}

// In-place sort. The comparator takes its two elements *by pointer* (`(*T, *T) -> Bool`): `std::sort`
// hands each element as a `T&`, so a pointer reads it where it lives - a by-value comparator copies
// both elements per comparison, a heap copy per compare for a `Str`. `compareLessThan` is the `Str` case.
@SmGen("res", "dictops", "simse_list_sort", "mutates")
fun sort<T>(this: List<T>, less: (*T, *T) -> Bool): Unit

// The `Str` ordering for `sort` (`specs/containers.md`): the two strings compared as *views*,
// in place, so `keys.sort(compareLessThan)` copies nothing per comparison.
fun compareLessThan(left: *Str, right: *Str): Bool {
    return spanOfStr(left) < spanOfStr(right)
}

// `Array<T>` is a fixed-length, ref-counted block: the allocation holds the element count first (specs/
// built-in-types.md); the empty array is a null block, no allocation. `toArray`/`toList` convert between
// the fixed and growable sequence, and the `mutates` mark lets `toList`'s appends land on the body's list.
fun arrayEmpty<T>(): Array<T> {
    var out: Array<T>
    return out
}

// `count` stays native: it reads the block header through a possibly-null handle (an empty
// array holds no block at all), which is the C++'s own null test.
@SmGen("res", "listops", "simse_array_count")
data fun count<T>(this: Array<T>): Int

// `lenOf`: the read-only length operation the language cannot otherwise spell for a `Str` or a `List`.
// `data` tells the optimizer a repeated call on an unchanged value is one call, no name whitelist
// (`linear/ReusePure.kt`); the receiver is borrowed (`simse_lenOf` takes it by reference, src/rtl/_res.md).
@SmGen("res", "lenops", "simse_lenOf")
data fun size(this: Str): Int

@SmGen("res", "lenops", "simse_lenOf")
data fun size<T>(this: List<T>): Int

// The `borrow` mark carries the result-provenance promise the fixpoint cannot prove (it proves writes,
// not what a result aliases): read-only parameters, and a result derived from them - a fresh block
// here, never a view of a static or a caller's storage the body did not build.
borrow fun List<T>.toArray<T>(): Array<T> {
    val count: Int = this.size()
    if (count == 0) {
        return arrayEmpty<T>()
    }
    var out: Array<T> = Array<T>(count)
    var i: Int = 0
    while (i < count) {
        out[i] = this[i]
        i++
    }
    return out
}

// The same promise as `toArray` above: read-only receiver, a fresh list built from it.
borrow fun Array<T>.toList<T>(): List<T> {
    var out: List<T> = List<T>(0)
    val count: Int = this.count()
    out.reserve(count)
    var i: Int = 0
    while (i < count) {
        out.append(this[i])
        i++
    }
    return out
}

// The construction convention: `initByValue` is an *extension* on the instance - it sets the receiver
// and returns nothing; `return (x)` (src/parser/Parser.kt) and `var y = T(x)` (src/linear/LinearForm.kt)
// build a `T` and call this on it. `Opt`/`Res` declare it through their union class bodies (optres.kt).

// `Str`'s two constructions. The empty one is an empty method - the receiver is already the
// default (empty) `Str`, so there is nothing to set and `Str`'s own default construction is
// the RTL's. The copy sets it from `value`.
fun Str.initByValue(): Unit {
}

@SmGen("res", "strops", "simse_str_initByValue", "mutates", "grows")
fun initByValue(this: Str, value: Str): Unit

// `Dictionary<K, V>` is a value type; keys and values come back in its iteration order,
// which is unspecified - sort for determinism.
@SmGen("res", "dictops", "simse_dictionaryOf")
fun dictionaryOf<K, V>(): Dictionary<K, V>

// `getPtr` reads the value's *place*: nothing is copied, and `null` answers "absent". The place is the
// dictionary's own storage, valid until the next `insert`, `remove` or `clear`. `get` copies the value
// out; `has` is `getPtr` with the pointer tested.
@SmGen("res", "dictops", "simse_dict_getPtr")
borrow fun getPtr<K, V>(this: Dictionary<K, V>, key: K): *V

// `d.get(key)`: the value for `key`, or an empty `Opt` when absent - a copy out of the place `getPtr`
// reads. A body, not a native: a section's text is spelled whole, and an `Opt` signature here would
// spell the Opt machinery into every program reaching `dictops` at all (this form resolves at call sites).
fun get<K, V>(this: Dictionary<K, V>, key: K): Opt<V> {
    val place: *V = this.getPtr(key)
    if (place == null) {
        return simse_optNone<V>()
    }
    return simse_optSome<V>(*place)
}

@SmGen("res", "dictops", "simse_dict_has")
borrow fun has<K, V>(this: Dictionary<K, V>, key: K): Bool

@SmGen("res", "dictops", "simse_dict_insert", "mutates")
fun insert<K, V>(this: Dictionary<K, V>, key: K, value: V): Unit

@SmGen("res", "dictops", "simse_dict_remove", "mutates")
fun remove<K, V>(this: Dictionary<K, V>, key: K): Unit

@SmGen("res", "dictops", "simse_dict_size")
data fun size<K, V>(this: Dictionary<K, V>): Int

@SmGen("res", "dictops", "simse_dict_keys")
borrow fun keys<K, V>(this: Dictionary<K, V>): List<K>

@SmGen("res", "dictops", "simse_dict_values")
borrow fun values<K, V>(this: Dictionary<K, V>): List<V>

@SmGen("res", "dictops", "simse_dict_clear", "mutates")
fun clear<K, V>(this: Dictionary<K, V>): Unit

// `Str` is a byte string, so `append` takes a Char.
@SmGen("res", "listops", "simse_str_append", "mutates", "grows")
fun append(this: Str, value: Char): Unit

// In-place append of a whole `Str`: `out = out + text` copies the accumulated buffer.
@SmGen("res", "listops", "simse_str_appendStr", "mutates", "grows")
fun appendStr(this: Str, value: Str): Unit

// `out += value`: the compound assignment resolved as the in-place append (specs/functions.md's
// operator conventions; the emitter prefers this declaration and falls back to `out = out + value`).
// Both spellings share one C++ symbol, C++ picking the overload - safe here because they agree.
@SmGen("res", "listops", "simse_str_plusAssign", "mutates", "grows")
operator fun plusAssign(this: Str, value: Str): Unit

@SmGen("res", "listops", "simse_str_plusAssign", "mutates", "grows")
operator fun plusAssign(this: Str, value: Char): Unit

// `parts += item`: the list's in-place append under the same convention.
@SmGen("res", "listops", "simse_list_plusAssign", "mutates", "grows")
operator fun plusAssign<T>(this: List<T>, value: T): Unit

// The same append for a borrowed text (`*Str`): nothing is copied on the way.
@SmGen("res", "listops", "simse_str_appendStrPtr", "mutates", "grows")
fun appendStrPtr(this: Str, value: *Str): Unit

// The format text with each `|` replaced, in order, by one item - `fmtStr("|:|", a, b)`. The shape
// must have one `|` per item and the items must all be present; a call whose counts do not line up
// gets the format back, unfilled. `fmt` is a `StrView`, so a literal format is taken without a copy.
fun fmtStr(fmt: StrView, items: *List<Str>): Str {
    if (items == null) {
        return fmt
    }
    var points: Int = 0
    var i: Int = 0
    while (i < fmt.size()) {
        if (fmt[i] == '|') {
            points++
        }
        i++
    }
    if (points != items.size()) {
        return fmt
    }
    var out: Str = ""
    out.reserve(fmt.size())
    var used: Int = 0
    i = 0
    while (i < fmt.size()) {
        val ch: Char = fmt[i]
        if (ch == '|') {
            out.appendStr(items[used])
            used++
        } else {
            out.append(ch)
        }
        i++
    }
    return out
}

// `fmtStr` with the placeholder taken as a parameter - `fmtStrWith('@', "@=@", a, b)` - for a template
// whose *output* needs a `|` of its own. Literals are fused into the same one-buffer shape `fmtStr`
// gets (src/linear/MergeConcat.kt); a non-literal or a count mismatch is answered here, as `fmtStr` does.
fun fmtStrWith(separator: Char, templateText: StrView, items: *List<Str>): Str {
    if (items == null) {
        return templateText
    }
    var points: Int = 0
    var i: Int = 0
    while (i < templateText.size()) {
        if (templateText[i] == separator) {
            points++
        }
        i++
    }
    if (points != items.size()) {
        return templateText
    }
    var out: Str = ""
    out.reserve(templateText.size())
    var used: Int = 0
    i = 0
    while (i < templateText.size()) {
        val ch: Char = templateText[i]
        if (ch == separator) {
            out.appendStr(items[used])
            used++
        } else {
            out.append(ch)
        }
        i++
    }
    return out
}

// The emitter's own concatenation: a `+` chain over `Str` and a literal-format `fmtStr` fuse into one
// `Concat` instruction (impl_specs/linear-il.md) that the emitter expands; these bodies are what an
// expansion calls, no program names them. The digits peel *negatively*, so `INT64_MIN` needs no unsigned arithmetic.

// The digit count of `value`, sign included, exact for every width: a compare tree over the powers of
// ten - five comparisons at most, no loop and no table. The magnitude is held *negated* (a non-positive
// `Int64`), so `INT64_MIN` is itself and its 19 digits need no unsigned arithmetic.
fun strCountDigits(value: Int64): Int {
    var rest: Int64 = value
    if (rest > 0) {
        rest = 0 - rest
    }
    var digits: Int = 0
    if (rest > -100000000) {
        if (rest > -10000) {
            if (rest > -100) {
                if (rest > -10) {
                    digits = 1
                } else {
                    digits = 2
                }
            } else {
                if (rest > -1000) {
                    digits = 3
                } else {
                    digits = 4
                }
            }
        } else {
            if (rest > -1000000) {
                if (rest > -100000) {
                    digits = 5
                } else {
                    digits = 6
                }
            } else {
                if (rest > -10000000) {
                    digits = 7
                } else {
                    digits = 8
                }
            }
        }
    } else {
        if (rest > -10000000000000000) {
            if (rest > -1000000000000) {
                if (rest > -10000000000) {
                    if (rest > -1000000000) {
                        digits = 9
                    } else {
                        digits = 10
                    }
                } else {
                    if (rest > -100000000000) {
                        digits = 11
                    } else {
                        digits = 12
                    }
                }
            } else {
                if (rest > -100000000000000) {
                    if (rest > -10000000000000) {
                        digits = 13
                    } else {
                        digits = 14
                    }
                } else {
                    if (rest > -1000000000000000) {
                        digits = 15
                    } else {
                        digits = 16
                    }
                }
            }
        } else {
            if (rest > -100000000000000000) {
                digits = 17
            } else {
                if (rest > -1000000000000000000) {
                    digits = 18
                } else {
                    digits = 19
                }
            }
        }
    }
    if (value < 0) {
        digits++
    }
    return digits
}

// The digits of `value` written into the `count` bytes `target` owns from `at` (`strCountDigits`'s answer,
// sign included), walking *back* from the least significant: no second buffer. The magnitude peels
// *negatively* (`INT64_MIN` stays itself), nine digits at a time - each chunk an `Int`, so the pairs
// divide by 100 as a 32-bit multiply and the pair itself is two bytes of a 200-byte table; one 64-bit
// division per chunk, not per digit.
fun strAddIntAt(target: *Char, at: Int, value: Int64, count: Int): Unit {
    var rest: Int64 = value
    if (rest > 0) {
        rest = 0 - rest
    }
    val pairs: StrView = "00010203040506070809101112131415161718192021222324252627282930313233343536373839404142434445464748495051525354555657585960616263646566676869707172737475767778798081828384858687888990919293949596979899"
    // `end` is one past the last digit written so far; a sign takes the first byte.
    var end: Int = at + count
    if (value < 0) {
        target[at] = '-'
    }
    while (rest <= -1000000000) {
        var chunk: Int = 0 - Int(rest % 1000000000)
        rest = rest / 1000000000
        var i: Int = 0
        while (i < 4) {
            val pair: Int = chunk % 100
            chunk = chunk / 100
            end = end - 2
            target[end] = pairs[pair * 2]
            target[end + 1] = pairs[pair * 2 + 1]
            i++
        }
        end--
        target[end] = Char('0' + chunk)
    }
    // The top chunk, 0..999999999: pairs while two digits remain, then a pair or the one digit - no
    // leading zero.
    var top: Int = 0 - Int(rest)
    while (top >= 100) {
        val pair: Int = top % 100
        top = top / 100
        end = end - 2
        target[end] = pairs[pair * 2]
        target[end + 1] = pairs[pair * 2 + 1]
    }
    if (top >= 10) {
        end = end - 2
        target[end] = pairs[top * 2]
        target[end + 1] = pairs[top * 2 + 1]
    } else {
        end--
        target[end] = Char('0' + top)
    }
}

// The digits of `value` written straight into the `count` bytes `target` owns - the concatenation
// expansion's call (`ilConcatStatements`, src/codegen/IlConcat.kt), the cursor at the first byte.
fun strAddInt(target: *Char, value: Int64, count: Int): Unit {
    strAddIntAt(target, 0, value, count)
}

// The digits of `value` appended to the text in place - the building block an emitter loop wants
// (`out.appendInt(n)`), where `out.appendStr(n.toString())` would make a text of the digits first.
// One `resize` makes the room, the write fills it.
fun appendInt(this: Str, value: Int64): Unit {
    val count: Int = strCountDigits(value)
    val at: Int = this.size()
    this.resize(at + count)
    strAddIntAt(strBytes(*this), at, value, count)
}

// The two texts a bool can be, as views over the string pool - the same table shape the
// literals themselves have, so a bool part of a concatenation is just another text part.
fun strBoolView(value: Bool): StrView {
    if (value) {
        return "true"
    }
    return "false"
}

// Pre-allocates the buffer for a run of `append`/`appendStr`: a *hint*, not a length - the
// string keeps its size, and a longer run grows it as usual.
@SmGen("res", "listops", "simse_str_reserve", "mutates", "grows")
fun reserve(this: Str, count: Int): Unit

// The first index at or after `from` where `sub` occurs, or -1 (the language's spelling of npos), over
// the machine intrinsics: `memFindByte` (`memchr`) jumps to each candidate first byte, `memCompare`
// (`memcmp`) confirms the rest. An empty `sub` occurs at a legal `from`, as `std::string` answers too.
fun Str.findFrom(sub: Str, from: Int): Int {
    val len: Int = this.size()
    val needle: Int = sub.size()
    if (needle == 0) {
        if (from > len) {
            return 0 - 1
        }
        return from
    }
    if (needle > len || from > len - needle) {
        return 0 - 1
    }
    val bytes: *Char = strBytes(this)
    val subBytes: *Char = strBytes(sub)
    var i: Int = memFindByte(bytes, from, len - from, subBytes[0])
    while (i >= 0 && i + needle <= len) {
        if (needle == 1 || memCompare(bytes, i, subBytes, 0, needle) == 0) {
            return i
        }
        i = memFindByte(bytes, i + 1, len - i - 1, subBytes[0])
    }
    return 0 - 1
}

fun Str.find(sub: Str): Int {
    return this.findFrom(sub, 0)
}

// `indexOf` is the other spelling of `find`.
fun Str.indexOf(sub: Str): Int {
    return this.findFrom(sub, 0)
}

// The last index of `sub`, or -1; an empty `sub` is found at the end, as `rfind` answers.
fun Str.lastIndexOf(sub: Str): Int {
    val len: Int = this.size()
    val needle: Int = sub.size()
    if (needle == 0) {
        return len
    }
    if (needle > len) {
        return 0 - 1
    }
    val bytes: *Char = strBytes(this)
    val subBytes: *Char = strBytes(sub)
    var i: Int = len - needle
    while (i >= 0) {
        if (bytes[i] == subBytes[0]
            && (needle == 1 || memCompare(bytes, i, subBytes, 0, needle) == 0)
        ) {
            return i
        }
        i--
    }
    return 0 - 1
}

// `Str.substr(start, len)` clamps `start` to [0, size]; a `len` of -1 (or one running
// past the end) takes the rest. One block copy (`setBytes`), not a per-byte append.
fun Str.substr(start: Int, len: Int): Str {
    var begin = start
    if (begin < 0) {
        begin = 0
    }
    if (begin > this.size()) {
        begin = this.size()
    }
    var count = this.size() - begin
    if (len >= 0 && len < count) {
        count = len
    }
    var out: Str
    if (count > 0) {
        out.setBytes(strBytes(this), begin, count)
    }
    return out
}

// The byte at `index`, as the indexer: `s[i]` is `get(s, i)` through the operator convention
// (specs/functions.md), the same route `Span`'s `[]` takes. The symbol keeps its old `charAt` name
// (reach is by symbol, so the shared `get` name cannot drag the section anywhere).
@SmGen("res", "strops", "simse_str_charAt")
borrow operator fun get(this: Str, index: Int): Char

// The byte at `index`, written: `s[i] = ch`. One byte through the borrowed pointer, the
// same write `Span.set` spells; a run of them still wants `setBytes` (one resize, one
// block copy).
operator fun Str.set(index: Int, value: Char): Unit {
    val bytes: *Char = strBytes(this)
    bytes[index] = value
}

fun Str.startsWith(prefix: Str): Bool {
    val count = prefix.size()
    if (count > this.size()) {
        return false
    }
    var i = 0
    while (i < count) {
        if (this[i] != prefix[i]) {
            return false
        }
        i++
    }
    return true
}

fun Str.endsWith(suffix: Str): Bool {
    val count = suffix.size()
    val len = this.size()
    if (count > len) {
        return false
    }
    var i = 0
    while (i < count) {
        if (this[len - count + i] != suffix[i]) {
            return false
        }
        i++
    }
    return true
}

// `Str.replace(from, to)`: every occurrence of `from` becomes `to`; an empty `from` leaves the string
// alone (no position to insert at, the C++ answer too). Written in the language: a body that builds its
// result proves borrow-clean, the `mutates` mark saying its calls write only their receiver.
fun Str.replace(from: Str, to: Str): Str {
    if (from.size() == 0) {
        return this
    }
    var out: Str = ""
    out.reserve(this.size() + to.size())
    var pos: Int = 0
    while (true) {
        val found: Int = this.findFrom(from, pos)
        if (found < 0) {
            out.appendStr(this.substr(pos, 0 - 1))
            break
        }
        out.appendStr(this.substr(pos, found - pos))
        out.appendStr(to)
        pos = found + from.size()
    }
    return out
}

// Leading and trailing space bytes stripped, one block copy of what is left.
fun Str.trim(): Str {
    var begin = 0
    var end = this.size()
    while (begin < end) {
        val ch: Char = this[begin]
        if (!ch.isSpace()) {
            break
        }
        begin++
    }
    while (end > begin) {
        val ch: Char = this[end - 1]
        if (!ch.isSpace()) {
            break
        }
        end--
    }
    var out: Str
    if (end > begin) {
        out.setBytes(strBytes(this), begin, end - begin)
    }
    return out
}

// `Str.split(separator)` splits on every occurrence; an empty separator returns the whole
// string as a single element. Same proof shape as `replace` above: the mutators write the
// list the body built, never the receiver.
fun Str.split(separator: Str): List<Str> {
    var parts: List<Str> = List<Str>(0)
    if (separator.size() == 0) {
        parts.append(this)
        return parts
    }
    var pos: Int = 0
    while (true) {
        val found: Int = this.findFrom(separator, pos)
        if (found < 0) {
            parts.append(this.substr(pos, 0 - 1))
            break
        }
        parts.append(this.substr(pos, found - pos))
        pos = found + separator.size()
    }
    return parts
}

// The byte-separator form: the part count is known before the walk, so the list reserves once.
fun Str.split(separator: Char): List<Str> {
    var parts: List<Str> = List<Str>(0)
    val bytes: *Char = strBytes(this)
    val len: Int = this.size()
    var count: Int = 0
    var i: Int = 0
    while (i < len) {
        if (bytes[i] == separator) {
            count++
        }
        i++
    }
    parts.reserve(count + 1)
    var pos: Int = 0
    while (true) {
        val found: Int = memFindByte(bytes, pos, len - pos, separator)
        if (found < 0) {
            parts.append(this.substr(pos, 0 - 1))
            break
        }
        parts.append(this.substr(pos, found - pos))
        pos = found + 1
    }
    return parts
}

// ASCII/byte case folding (the string type is a byte string).
fun Str.toUpper(): Str {
    var out: Str
    out.reserve(this.size())
    var i = 0
    while (i < this.size()) {
        var ch = this[i]
        if (ch >= 'a' && ch <= 'z') {
            ch = ch - 32
        }
        out.append(ch)
        i++
    }
    return out
}

fun Str.toLower(): Str {
    var out: Str
    out.reserve(this.size())
    for (ch in this) {
        if (ch >= 'A' && ch <= 'Z') {
            out.append(ch + 32)
        } else {
            out.append(ch)
        }
    }
    return out
}

// Written in the language, not C++. Note the receiver spelling (impl_specs/rtl-abi.md): a body writes
// the receiver type before the name (`Str.isEmpty`), marking it an extension resolved at a member
// call, where a body-less declaration writes it as the explicit first parameter (`this: Str`).
data fun Str.isEmpty(): Bool {
    return this.size() == 0
}

// Whole-string parse of a signed 32-bit integer; malformed, trailing remainder or out-of-range yields
// `Opt.none()`. The semantics are `std::from_chars`'s (optional `-` only, no whitespace, whole string
// consumed, overflow refused); the digits accumulate *negated* in an `Int64` to form `INT32_MIN` safely.
fun Str.toInt(): Opt<Int> {
    val len: Int = this.size()
    if (len == 0) {
        return simse_optNone<Int>()
    }
    val bytes: *Char = strBytes(this)
    var i: Int = 0
    var negative: Bool = false
    if (bytes[0] == '-') {
        negative = true
        i = 1
    }
    if (i == len) {
        return simse_optNone<Int>()
    }
    var value: Int64 = 0
    var overflow: Bool = false
    while (i < len) {
        val ch: Char = bytes[i]
        if (ch < '0' || ch > '9') {
            return simse_optNone<Int>()
        }
        if (!overflow) {
            if (value < 0 - 214748364) {
                overflow = true
            } else {
                val digit: Int = ch - '0'
                value = value * 10 - digit
            }
        }
        i++
    }
    if (overflow) {
        return simse_optNone<Int>()
    }
    if (!negative && value < 0 - 2147483647) {
        return simse_optNone<Int>()
    }
    if (negative) {
        val small: Int = value
        return simse_optSome<Int>(small)
    }
    val big: Int = 0 - value
    return simse_optSome<Int>(big)
}

// Parses the whole text into `*out`, answering whether it parsed; failure or a trailing remainder
// answers false and writes nothing. `std::strtod` - libstdc++ shipped floating-point `from_chars` only
// at GCC 14 and the language builds on GCC 12 (docs/building-on-linux.md). No `Opt` in the signature.
@SmGen("res", "strops", "simse_str_tryToFloat")
borrow fun tryToFloat(this: Str, out: *Float64): Bool

// `Str.toFloat()`: the `Opt`-returning parse, a body over `tryToFloat` - reached (and spelling its `Opt`
// return) only where a program actually parses a float. The receiver is the dot form, the extension
// bodies'; the `this:` form is the natives' declaration.
fun Str.toFloat(): Opt<Float64> {
    var value: Float64 = 0
    if (this.tryToFloat(value)) {
        return simse_optSome<Float64>(value)
    }
    return simse_optNone<Float64>()
}

// The `Char` predicates, written in the language: each is a byte-range test, so the borrow-cleanliness
// is *proved* from the body (impl_specs/escape-analysis.md) and no `borrow` mark is needed. A byte
// test, not the C locale's `isspace`: form feed and vertical tab do not count.
fun Char.isDigit(): Bool {
    return this >= '0' && this <= '9'
}

fun Char.isAlpha(): Bool {
    return (this >= 'a' && this <= 'z') || (this >= 'A' && this <= 'Z')
}

fun Char.isAlphaOrDigit(): Bool {
    return this.isAlpha() || this.isDigit()
}

fun Char.isSpace(): Bool {
    return this == ' ' || this == '\t' || this == '\n' || this == '\r'
}

// The decimal spelling of a signed 64-bit value, `INT64_MIN` included: the digit count sizes one
// text and `strAddInt` fills it in place - no reversed temporary (the concat trio is the same pair of
// bodies, `strCountDigits`/`strAddInt`). A plain function, not an extension, on purpose - an extension
// additionally requires its receiver's type named somewhere (src/codegen/CgProtocol.kt).
fun intToStr(value: Int64): Str {
    var out: Str = ""
    val count: Int = strCountDigits(value)
    out.resize(count)
    strAddInt(strBytes(*out), value, count)
    return out
}

fun Int.toString(): Str {
    return intToStr(this)
}

fun Int16.toString(): Str {
    return intToStr(this)
}

fun Int64.toString(): Str {
    return intToStr(this)
}

// A `Char` stringifies as its *numeric* value (the byte, signed): `'A'` is `"65"`.
fun Char.toString(): Str {
    val value: Int64 = this
    return intToStr(value)
}

// The two alias spellings a body cannot declare (`Int8` ≡ `Char` and `Int32` ≡ `Int` are one
// C++ type each, where two bodies would define one function twice): natives over the shared
// template, whose numeric output is the `intToStr` body's, byte for byte.
@SmGen("res", "strops", "simse_num_toString")
borrow fun toString(this: Int8): Str

@SmGen("res", "strops", "simse_num_toString")
borrow fun toString(this: Int32): Str

// The floats keep `std::to_string` of themselves: a different format (`%f`-style), which is
// what the corpus pins.
@SmGen("res", "strops", "simse_num_toString")
borrow fun toString(this: Float32): Str

@SmGen("res", "strops", "simse_num_toString")
borrow fun toString(this: Float64): Str

@SmGen("res", "strops", "simse_bool_toString")
borrow fun toString(this: Bool): Str

fun min<T>(a: T, b: T): T {
    if (a < b) {
        return a
    }
    return b
}

fun max<T>(a: T, b: T): T {
    if (a > b) {
        return a
    }
    return b
}

// Milliseconds since an arbitrary fixed point, monotonic (never goes backwards).
@SmGen("res", "timeops", "simse_nowMillis")
fun nowMillis(): Int64

// The same clock in microseconds: what the instrumented profiler measures with.
@SmGen("res", "timeops", "simse_nowMicros")
fun nowMicros(): Int64

// The pointer-sized-integer escape hatch a P/Invoke layer needs: the constants a C API spells as
// addresses (`SQLITE_TRANSIENT` is `((void*)-1)`) and the untyped slots a declaration passes NULL
// through. The bits travel as they are; what the pointee means is the library declaration's business.
@SmGen("res", "rawptr", "simse_rawPtr")
fun rawPtr(address: Int64): RawPtr
