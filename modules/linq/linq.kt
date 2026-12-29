// A LINQ-style pipeline over pointer machines (impl_specs/for.md, impl_specs/yield.md): the
// operators are extensions on `..*T` (a chain copies no element), each itself a machine stepped
// by hand - a `for` machine cannot live across an operator's own yield yet. `where`, not `when`.

package linq

// A list as the pointer machine the operators take: the same walk a container's `for` rewrites to
// (`spanOf(xs).iter()`, impl_specs/for.md), spelled as an extension so a pipeline can start here.
fun List<T>.iter<T>(): ..*T {
    var i: Int = 0
    val len = this.size()
    while (i < len) {
        yield * this[i]
        i++
    }
}

// `select`: each element through `f`, lazily, as a *pointer* machine: the mapped value lives in a
// machine field across the yield and the machine hands out its place (`..*U`), so the chain stays
// pointer-typed end to end. The place is valid until the next advance.
fun Yieldable<*T>.select<T, U>(f: (*T) -> U): ..*U {
    var item: *T
    while (this.tryAdvance(&item)) {
        var mapped: U = f(item)
        yield *mapped
    }
}

// `where`: the elements `keep` accepts, lazily.
fun Yieldable<*T>.where<T>(keep: (*T) -> Bool): ..*T {
    var item: *T
    while (this.tryAdvance(&item)) {
        if (keep(item)) {
            yield item
        }
    }
}

// `take`: at most `count` elements. The count is checked *before* the step, so the
// source is not consumed one element past what was handed out.
fun Yieldable<*T>.take<T>(count: Int): ..*T {
    var item: *T
    var taken: Int = 0
    while (taken < count) {
        if (!this.tryAdvance(&item)) {
            break
        }
        yield item
        taken++
    }
}

// `skip`: the elements after the first `count`.
fun Yieldable<*T>.skip<T>(count: Int): ..*T {
    var item: *T
    var skipped: Int = 0
    while (this.tryAdvance(&item)) {
        if (skipped < count) {
            skipped++
        } else {
            yield item
        }
    }
}

// `toList`: drain the chain, copying each element once. The one operator that is not
// lazy, and the one that reads the element's *value* (`*this.current`).
fun Yieldable<*T>.toList<T>(): List<T> {
    var item: *T
    var out: List<T> = List<T>()
    while (this.tryAdvance(&item)) {
        out.append(*item)
    }
    return out
}

// `forEach`: the effect terminal - elements handed to `action`, nothing collected. The lambda
// captures by value, so an accumulator it writes is captured as a pointer (`&target`).
fun Yieldable<*T>.forEach<T>(action: (*T) -> Unit): Unit {
    var item: *T
    while (this.tryAdvance(&item)) {
        action(item)
    }
}

// `splitIter`: `Str.split` as a source machine - each part a `StrView` into the receiver (no
// allocation; `toString()` copies; the views borrow the receiver, which must outlive the chain).
// The rule is `split`'s (`simse_str_split`, src/rtl/_res.md): an empty separator yields the whole
// string as one part, and an empty part is yielded like any other (`"a,,b,"` is four parts).
fun Str.splitIter(separator: StrView): ..*StrView {
    var source: StrView = spanOfStr(this)
    if (separator.size() == 0) {
        var whole: StrView = source
        yield *whole
        return
    }
    var pos: Int = 0
    while (true) {
        var rest: StrView = source.slice(pos, source.size() - pos)
        var found: Int = rest.findView(separator)
        if (found < 0) {
            yield *rest
            return
        }
        var head: StrView = rest.slice(0, found)
        pos = pos + found + separator.size()
        yield *head
    }
}

// The byte-separator form: one byte compare per position instead of `findView`'s windowed compare.
// The two overloads are two machine classes, so each has its own separator field
// (`semMachineParamSuffix`).
fun Str.splitIter(separator: Char): ..*StrView {
    var source: StrView = spanOfStr(this)
    var len: Int = source.size()
    var pos: Int = 0
    while (true) {
        var end: Int = pos
        while (end < len && source[end] != separator) {
            end++
        }
        var part: StrView = source.slice(pos, end - pos)
        if (end >= len) {
            yield *part
            return
        }
        pos = end + 1
        yield *part
    }
}
