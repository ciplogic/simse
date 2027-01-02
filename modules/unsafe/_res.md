Generated C++
====
The `unsafe` module's C++ - the declarations are modules/unsafe/api.kt. The `u64` section
is `UInt64`'s unsigned surface: the four operations a signed `Int64` cannot answer
directly, written as one `uint64_t` operation each so a program using them compiles to
the same instructions a C++ `uint64_t` row does - no masks, no binary long division
(`bench/README.md`, "The u64 question", is the consumer that cares).

!u64
====
The bodies are templates over the value type, because the generated `UInt64` struct lands
in whatever namespace the program's package layout gave it (`ns2_UInt64` in one program,
`ns5_UInt64` in another); the one thing that is stable is the field name `bits`. An
unreached section is not emitted, and an uninstantiated template costs nothing, so the
section's text reaches a program whole and the linker keeps only what it called.

forward:
```cpp
template <typename U> U simse_u64_shr(const U& self, int32_t count);
template <typename U> U simse_u64_uDiv(const U& self, const U& other);
template <typename U> U simse_u64_uMod(const U& self, const U& other);
template <typename U> Str simse_u64_toString(const U& self);
template <typename U> void simse_u64_appendTo(Str& out, const U& self);
```

bodies:
```cpp
// The logical shift right: `>>` on the unsigned read, 0 past the width (a count at or
// past 64 is undefined in C++, so it is answered rather than shifted).
template <typename U>
U simse_u64_shr(const U& self, int32_t count) {
    U out;
    if (count >= 64) {
        out.bits = 0;
        return out;
    }
    out.bits = (int64_t)(((uint64_t)self.bits) >> count);
    return out;
}

// The unsigned division over the bit patterns: the machine's own `udiv`.
template <typename U>
U simse_u64_uDiv(const U& self, const U& other) {
    U out;
    out.bits = (int64_t)(((uint64_t)self.bits) / ((uint64_t)other.bits));
    return out;
}

// The unsigned remainder over the bit patterns: the machine's own `urem`.
template <typename U>
U simse_u64_uMod(const U& self, const U& other) {
    U out;
    out.bits = (int64_t)(((uint64_t)self.bits) % ((uint64_t)other.bits));
    return out;
}

// The decimal digits of `v`, written backwards from `end` (room for 20), the count answered:
// at most three nine-digit chunks - two constant divisions, each a multiply and a shift, no
// `div` - and every chunk an `int32_t`, so each pair is a 32-bit `/ 100` and two bytes of a
// 200-byte table. The prelude's signed writer (src/rtl/rtl.kt, `strAddIntAt`) is the same
// arithmetic, peeled negatively because the language has no unsigned read.
inline int32_t simse_u64_digits(char* end, uint64_t v) {
    static const char kPairs[] =
        "00010203040506070809101112131415161718192021222324"
        "25262728293031323334353637383940414243444546474849"
        "50515253545556575859606162636465666768697071727374"
        "75767778798081828384858687888990919293949596979899";
    char* p = end;
    if (v >= 1000000000ULL) {
        int32_t top;
        if (v >= 1000000000000000000ULL) {
            const int32_t mid = (int32_t)((v / 1000000000ULL) % 1000000000ULL);
            top = (int32_t)(v / 1000000000000000000ULL);
            v %= 1000000000ULL;
            // `v` is the low chunk: nine exact digits, then the middle chunk the same way.
            for (int32_t i = 0; i < 4; i++) { const int32_t r = (int32_t)(v % 100); v /= 100; *--p = kPairs[r * 2 + 1]; *--p = kPairs[r * 2]; }
            *--p = (char)('0' + (int32_t)v);
            v = (uint64_t)mid;
        } else {
            top = -1;
        }
        if (top < 0) {
            top = (int32_t)(v / 1000000000ULL);
        }
        v %= 1000000000ULL;
        for (int32_t i = 0; i < 4; i++) { const int32_t r = (int32_t)(v % 100); v /= 100; *--p = kPairs[r * 2 + 1]; *--p = kPairs[r * 2]; }
        *--p = (char)('0' + (int32_t)v);
        v = (uint64_t)top;
    }
    while (v >= 100) { const int32_t r = (int32_t)(v % 100); v /= 100; *--p = kPairs[r * 2 + 1]; *--p = kPairs[r * 2]; }
    if (v >= 10) { *--p = kPairs[v * 2 + 1]; *--p = kPairs[v * 2]; }
    else { *--p = (char)('0' + (int32_t)v); }
    return (int32_t)(end - p);
}

// The unsigned decimal spelling of the bit pattern - what C++ prints with `printf("%llu")`.
template <typename U>
Str simse_u64_toString(const U& self) {
    char buf[24];
    char* end = buf + 24;
    const int32_t n = simse_u64_digits(end, (uint64_t)self.bits);
    Str out;
    out.append(end - n, n);
    return out;
}

// The same digits appended to a text in place - `out.appendUInt64(u)`, the unsigned
// sibling of the prelude's `appendInt`, for an emitter loop that reuses one buffer.
template <typename U>
void simse_u64_appendTo(Str& out, const U& self) {
    char buf[24];
    char* end = buf + 24;
    const int32_t n = simse_u64_digits(end, (uint64_t)self.bits);
    out.append(end - n, n);
}
```

!u8
====
`ByteView`'s reads: a view over a text's bytes as *unsigned* bytes, two functions over a
byte pointer - the view itself, `bytesOf` and its indexer are Simse (`api.kt`). What stays
here is the unsigned load and the unsigned store, which the language has no type to spell.

forward:
```cpp
Int simse_u8_at(const Char* bytes, Int64 index);
void simse_u8_put(Char* bytes, Int64 index, Int value);
```
bodies:
```cpp
// The byte at `index`, 0..255: a zero-extending load. `index` is pointer-wide, so the C++ of
// an emitter's offset temporary (`_sm_expr21 = x - 1`, declared `Int64`) meets the pointer
// with no conversion - the shape MSVC's vectorizer takes (bench `blur`).
inline Int simse_u8_at(const Char* bytes, Int64 index) {
    return (Int) (((const unsigned char*) bytes)[index]);
}

// The low byte of `value` stored at `index`, through the borrowed pointer.
inline void simse_u8_put(Char* bytes, Int64 index, Int value) {
    ((unsigned char*) bytes)[index] = (unsigned char) value;
}
```
