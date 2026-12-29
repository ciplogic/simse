// CgStringTable.kt — The program's string literals: one pool, one index, one spelling; `sort`
// puts the pool in canonical order, so the table is order-independent (impl_specs/rtl-abi.md).
// Include order matters: this file must sort before `Codegen.kt` - `Emitter` embeds the table.

package codegen

// A hexadecimal digit. How many bytes a string literal's source text (quotes included)
// denotes; escapes whose length is a *run* (`\xHH...`, octal) are counted as C++ counts them.
// The decoder is `common`'s (`litByteLength`): the parser's `when` lowering reads the same counts.
fun cgLiteralByteLength(text: *Str): Int {
    return litByteLength(text)
}

// `{0,-142,40}`: the one-line form an index array is written in. The values are small by
// construction, so one line holds the array.
fun cgIntListText(values: *List<Int>): Str {
    var text: Str = "{"
    var first: Bool = true
    for (value in values) {
        if (!first) {
            text.append(',')
        }
        text.appendStr(value.toString())
        first = false
    }
    text.append('}')
    return text
}

// The absolute value of one index number, for the width check.
fun cgMagnitudeOf(value: Int): Int {
    if (value < 0) {
        return 0 - value
    }
    return value
}

// Run-length encodes one index series: the length, then alternating blocks of *non-repeating*
// values (a count, then the values) and of *runs* (a count, then `times, value` pairs). The
// mostly-0 differences are what collapses.
fun cgRunLengthEncode(values: *List<Int>): List<Int> {
    val count: Int = values.size()
    var stream: List<Int> = List<Int>()
    stream.append(count)
    var i: Int = 0
    while (i < count) {
        var literals: List<Int> = List<Int>()
        while (i < count && !(i + 1 < count && values[i] == values[i + 1])) {
            literals.append(values[i])
            i++
        }
        stream.append(literals.size())
        for (literal in literals) {
            stream.append(literal)
        }
        if (i >= count) {
            break
        }
        var runs: List<Int> = List<Int>()
        while (i + 1 < count && values[i] == values[i + 1]) {
            var j: Int = i
            while (j < count && values[j] == values[i]) {
                j++
            }
            runs.append(j - i)
            runs.append(values[i])
            i = j
        }
        stream.append(runs.size() / 2)
        for (value in runs) {
            stream.append(value)
        }
    }
    return stream
}

data class StringTable(
    // The pooled texts, in canonical order once `sort` has run.
    var entries: List<Str>,

    // Each text's index in `entries`. Provisional until `sort` rebuilds it; only `spelling`
    // and the emission read it, and both run after the sort.
    var indexAt: Dictionary<Str, Int>
) {

    // Pools `text` unless it is already there.
    fun add(text: *Str): Unit {
        if (this.indexAt.has(text)) {
            return
        }
        this.indexAt.insert(text, 0)
        this.entries.append(text)
    }

    fun count(): Int {
        return this.entries.size()
    }

    fun entry(index: Int): Str {
        return this.entries[index]
    }

    // Canonical order, and the index rebuilt from it: an entry's index is its position. A
    // `Str` is never its own length *and* its own text, so the order is total and the
    // non-stable sort is still deterministic.
    fun sort(): Unit {
        this.entries.sort((left: *Str, right: *Str) -> (left.size() > right.size())
        || ((left.size() == right.size()) && (spanOfStr(left) < spanOfStr(right))))
        this.indexAt = Dictionary<Str, Int>()
        for (i in 0 until this.entries.size()) {
            this.indexAt.insert(this.entries[i], i)
        }
    }

    // The emitted spelling of `text`: its pool entry when the walk pooled it; for a literal
    // the *lowering* invented after the table was written (the optimizer's constants,
    // src/linear/ConstIl.kt), a `Str` built from it - a bare literal is a `const char*`,
    // which `println` reads as a `bool`. Concat fusion's pieces never come here.
    fun spelling(text: Str): Str {
        if (!this.indexAt.has(text)) {
            return `Str(@text)`
        }
        val indexOfText: Str = this.indexOf(text).toString()
        return `__sm_stringTable[@indexOfText]`
    }

    // The pool index of `text`, or -1 when the walk never pooled it: the raw number, for a
    // writer that needs it rather than a site's spelling (`Emitter.emitResourceTable`).
    fun indexOf(text: *Str): Int {
        val index: *Int = this.indexAt.getPtr(text)
        if (index == null) {
            return -1
        }
        return * index
    }
}
