// optres.kt — `Opt<T>` and `Res<T>` (specs/core-types.md) as `union class`es; storage trivial for
// `Opt<Int>`, managed for `Opt<Str>`. Members carry `simse_` prefixes (a prelude function is bare in
// C++, a local `value` would shadow, so the checker renames); new surface names join `bpIsSurfaceName`.

package rtl

// `Opt<T>` models an optional value - the language's "no value" instead of a null pointer. An empty
// optional builds nothing (the absence is the tag's `None`); `hasValue()` tests it, `value()` reads.
union class Opt<T>(var Value: T) {
    // `o.hasValue()` and `o.isOk()`: the tag is `Value`.
    fun simse_optHasValue(): Bool {
        return this.isOfType(SmOptTypes.Value)
    }

    // `o.value()`: the payload; only valid when `hasValue()`.
    fun simse_optValue(): T {
        return this.Value
    }
}

// `Res<T>` reports a fallible operation: success carries a `T`, failure an error `Str` - there being
// no exceptions. `isOk()` reads the tag, an empty message not being what makes a result ok; access
// unchecked like every RTL access.
union class Res<T>(var Value: T, var Error: Str) {
    // `r.isOk()` and `r.hasValue()`: the payload arm is live.
    fun simse_resHasValue(): Bool {
        return this.isOfType(SmResTypes.Value)
    }

    // `r.value()`: the payload; only valid when `isOk()`.
    fun simse_resValue(): T {
        return this.Value
    }

    // `r.error()`: the message; only valid when the tag says `Error`.
    fun simse_resError(): Str {
        return this.Error
    }
}

// `Opt<T>.some(value)`: the one-arm construction.
fun simse_optSome<T>(value: T): Opt<T> {
    var result: Opt<T> = Opt<T>()
    result.setValue(value)
    return result
}

// `Opt<T>.none()`: the empty one.
fun simse_optNone<T>(): Opt<T> {
    var result: Opt<T> = Opt<T>()
    return result
}

// `Res<T>.ok(value)`: the payload arm.
fun simse_resOk<T>(value: T): Res<T> {
    var result: Res<T> = Res<T>()
    result.setValue(value)
    return result
}

// `Res<T>.err(message)`: the message arm.
fun simse_resErr<T>(message: Str): Res<T> {
    var result: Res<T> = Res<T>()
    result.setError(message)
    return result
}
