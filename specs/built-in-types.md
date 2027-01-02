# Built-in types

Status: design baseline — built-in types for the first implementation.

## Scalar types

| Type | Representation | Notes |
| --- | --- | --- |
| `Char` | signed 8-bit integer | Exactly equivalent to `Int8` |
| `Int8` | signed 8-bit integer | Range is `-128..127` |
| `Int16` | signed 16-bit integer | |
| `Int32` | signed 32-bit integer | |
| `Int64` | signed 64-bit integer | |
| `Float32` | 32-bit IEEE-754 floating point | |
| `Float64` | 64-bit IEEE-754 floating point | |

`Char` is not a Unicode scalar type: it has the same representation, range, layout, and
arithmetic behavior as `Int8`.

`Int` is the default integer type and is an alias of `Int32`.

### Integer literals

An integer literal is a run of decimal digits, or `0x`/`0X` followed by at least one
hexadecimal digit - the spelling a flag or mask constant wants (`SQLITE_OPEN_READWRITE`
is `0x00000002`). The sign is the unary operator's, never the literal's. A magnitude that
does not fit `Int32` makes the literal an `Int64`, exactly as a long decimal does (the
binding's destination may still narrow it back); `0x` with no digit after it is the
decimal `0` beside the name that follows. Hexadecimal has no fractional spelling - a `.`
after one begins a member operation.

### `Bool`

Status: required for the first implementation.

`Bool` is a built-in type with exactly two values, `true` and `false`.
`true` and `false` are reserved keywords rather than ordinary identifiers.

### Character literals

Status: required for the first implementation.

`'c'` denotes a `Char` (`Int8`) value. The supported escapes are
`\n`, `\r`, `\t`, `\0`, `\\`, `\'`, and `\"`. An unknown escape is an error.

### String literals

Status: implemented (`stress/raw-strings`).

`"..."` is a string literal. Its escapes are the character literals' set, plus `\xNN`
with any run of hex digits and an octal escape of up to three digits; each denotes one
byte (`src/common/literals.kt` is the one decoder).

A **backtick string** is the same value written raw:

```kt
val text: Str = `first line
second "line" with a \ backslash`
```

There is no escape: the next backtick ends the string, so a
backtick cannot appear inside, and every byte between the two backticks is the content -
a real newline included, which is what lets a string span lines. A line ending is
normalized to one `\n` (CRLF and a lone CR both), so a source file's line endings do not
change the value. A `"` and a `\` are written as they stand; that - and the multi-line
form - is what makes a backtick string the way to hold another language's source text
verbatim (the profiler's emitted C++, `src/profiling/Profiling.kt`).

**Interpolation** has two spellings. `@name` - the value of `name`, as text - is the raw
string's, and `$name` / `${expr}` - Kotlin's form, so a copied Kotlin string works as it
stands - is the ordinary string's; `${expr}` holds one expression, any the language takes
(a string literal excepted: the string token ends at the first quote, so an item cannot
hold one - bind it to a name outside).

A raw string with no `@name` (or `@(name)`) in it is a plain literal, `@`s and all
(`50% @2` holds them); once a raw string interpolates, every `@` must start a name - one
followed by anything else, or by nothing, is an error - and there is no escape yet, so a
literal `@` next to an interpolation goes in a `"..."` string (or another raw string with
no interpolation) and is concatenated. A name ends where the identifier does, so one
followed by another identifier byte - the `_` that separates a generated name's parts -
takes the parenthesized spelling `@(name)`, whose `)` ends it: in `` `_sm_@(x)_@(n)` ``
the items are `x` and `n` and the `_` between them is text. An ordinary string is the
looser one: a `$` that starts no item is a literal dollar (`100% done` needs nothing), and
`\$` is the escaped literal dollar for the case where the next byte would start an item
(`\$5` is `$5`, not the item `5`). The parser rewrites the literal into one `fmtStrWith`
call before sema (`src/parser/ParserInterp.kt`): the template is the content with each
item reduced to a placeholder byte, and the items are the names or expressions, in order -
one placeholder per item always holds. The raw string's separator is always `@`; the
ordinary string's is *chosen*, because its text may hold a literal `@` (an email address)
where a raw string's may not - the first byte the literal's text does not denote, escapes
decoded (a `\x40` is an `@` there and hides none), `@`
first, then `|`, `~`, `^`, `%` and `\x01`; a literal whose text denotes all six is an error
(`no separator byte is free in the template`). So `` `a=@x b=@y` ``
is `fmtStrWith('@', "a=@ b=@", x, y)` and `"a=$x b=$y"` is `fmtStrWith('@', "a=@ b=@", x, y)`,
and the concatenation fusion turns either into one buffer exactly as for a hand-written
call (`src/linear/MergeConcat.kt`). The split is on the template's own placeholder bytes
and the pieces are re-pooled as written, so a template with escapes fuses too (`"x\ty $n"`
is one buffer). An item is its text whichever way the call is answered, by the fusion or by
the runtime (`fmtStr(tpl, n)` with a template read from a name): a number, a `Bool` or a
`Char` as the fusion writes it (a `Char` as its byte), an enum as its value - what `println`
prints for it - any other type through its
`toString()` - a float as `std::to_string` spells it - and a type that has none is an error
at the item (`List<Int> has no method 'toString'`), not a list the call reads.

Both forms are one entry in the program's literal pool, and at a site a `StrView` into
it, exactly alike (`impl_specs/rtl-abi.md`): a backtick string is spelled as the
ordinary `"..."` literal denoting the same bytes, so nothing downstream distinguishes
them.

A string a literal is compared against is tested as a view of it, not a copy: the parser
wraps a *place* operand of a comparison with a literal (`name == "Int"`) in `spanOfStr`
(`src/rtl/StrView.kt`, `Parser.kt`'s `parseExpr`), so the comparison reads the bytes in
place - a `*Str` operand is not read through, and a `Str` one is not copied - and the
comparisons resolve to the view operators. A call's or an operation's result is materialised
anyway, so it is left as it stands. `when` over string literals does the same for its tests
(`specs/functions.md`).

## Operators

Status: required for the first implementation.

The binary operators, loosest first (each row binds tighter than the one above it):

| Operators | Note |
| --- | --- |
| `\|\|` | logical or, short-circuit |
| `&&` | logical and, short-circuit |
| `==` `!=` `in` | equality, on any comparable pair; `in` is membership - `x in c` is `c.contains(x)`, `x !in c` its negation |
| `<` `>` `<=` `>=` | ordering |
| `\|` `^` `&` | bitwise or, xor, and - integers (and `Bool`, where they are the non-short-circuit forms) |
| `<<` `>>` `..` | shifts - integers; `..` builds a range - `a..b` is `a.rangeTo(b)` |
| `+` `-` | additive; `+` also concatenates - with a text on either side, see "`Str`" below |
| `*` `/` `%` | multiplicative |

All of them are left-associative and none is an assignment. `!` negates a `Bool`; `~`
(bitwise not) and the unsigned shifts are not implemented.

The bitwise pair binds tighter than a comparison (Python's and Rust's order, not C's),
and the shifts sit between `+` and `&`. `..` shares the shift level and `in` the equality
level, so `x in 1..n + 1` reads as Kotlin does - `x` tested against the range
`1..(n + 1)`; neither reaches the emitter as an operator, because the parser turns both
into the member call named beside them. That call resolves like any other, so a type with
its own `rangeTo`/`contains` extension takes the syntax over for that type
(`specs/functions.md`, "Operator functions").

## Ranges

Status: implemented; sugar over prelude extension methods (`src/rtl/Range.kt`).

`a..b` is an inclusive ascending range of `Int` - `1..5` is 1, 2, 3, 4, 5 - and the three
Kotlin range words spell the variations:

| Sugar | Call | Meaning |
| --- | --- | --- |
| `a..b` | `a.rangeTo(b)` | ascending, both ends inclusive (`Range`) |
| `a until b` | `a.until(b)` | ascending, `b` excluded (`Range`) |
| `a downTo b` | `a.downTo(b)` | descending, both ends inclusive (`SteppedRange`) |
| `r step n` | `r.step(n)` | the same bounds, `n` at a time (`SteppedRange`) |

`step` keeps the direction it is given, so `5 downTo 1 step 2` walks 5, 3, 1. The words
are *identifier* operators, contextual like `borrow`: they bind at the `..` level, only in
operator position and on their own line, and the names stay usable as ordinary names.

A range is a value: `Range(from, to)` and `SteppedRange(from, to, step)` are plain data
classes with those fields, so `val r = 1..4` binds one, `r.from`/`r.to` read it, and it
passes like any value. Both types carry an `iterValues`, so a range is iterable by the
`for` convention (`impl_specs/for.md`): `for (i in 1..5)` and the indexed
`for ((v, i) in 1..5)` walk it. `x in 1..5` is the membership test - `contains` on the
range (`in` above). Only `Int` bounds are sugar; `Char` and `Int64` ranges are not spelled
yet.

### Compound assignment and the step operators

`x op= v` for every binary operator whose operation is a value (`+=`, `-=`, `*=`, `/=`,
`%=`, `&=`, `|=`, `^=`, `<<=`, `>>=`), plus the step forms `i++` and `i--`: the target's
*place* is located once, read, folded and written back through it, so nothing is copied
and a receiver or an index with an effect runs once. `specs/memory-model.md` owns the
rule; there is no `&&=`, `||=`, or relational compound form.

## `List<T>`

`List<T>` is a mutable value type over the inline `SmallVector<4, T>` buffer, with
deep-copy semantics (`containers.md`). Copying copies its elements and storage; `&List<T>`
boxes a copy, `*List<T>` borrows existing storage. Elements can be read and assigned, and
the sequence grown, cleared, inserted into, and removed from; mutating one list value does
not mutate a copy.

## `Str`

`Str` is `SmallVector<24, Char>` with a reserved trailing zero byte: 23 characters inline,
spilling to a NUL-terminated heap buffer for C interop. `Char` is signed 8-bit, so `Str` is a
mutable byte string (`std::string`-like): characters can be read and assigned, and the string
appended to, cleared, resized, or have ranges modified. Copying deep-copies its characters
and storage; the terminating NUL is not part of the logical length (`containers.md`,
`core-types.md`).

### Minimal `Str` API

Status: required for the first implementation.

`Str()` constructs an empty string. The minimally supported operations are:

- `size(): Int`;
- indexing `s[i]`, for both reading and assignment;
- `append(ch: Char)` and `append(s: Str)`;
- `clear()`;
- `resize(n: Int)`; and
- `data()`, which returns a NUL-terminated buffer for C interop.

`reserve` and the two in-place appends are also on the emitted surface
(`src/rtl/rtl.kt`):

- `reserve(count: Int)` grows the buffer once for a run of appends. A hint, not a length:
  the string keeps its size, and appends past the reservation grow it as usual.
- `appendStr(s: Str)` appends in place (`out = out + s` rebuilds the whole buffer);
  `appendStrPtr(s: *Str)` is the same for a text the caller only borrows.
- `appendInt(value: Int64)` appends a number's decimal digits in place: the digit count is
  found first (a comparison tree over the magnitude), the buffer grows once, and the digits
  are written two at a time from a 200-byte pair table (`"0001...9899"`), nine at a pass.
  An `Int` widens to the argument. `unsafe` adds `appendUInt64(value: UInt64)` in the same
  shape. Every text the compiler builds from a number - `n.toString()`, `"n=" + n`, an
  item - is written this way.

`+` concatenates when either operand is a text - a `Str`, a `StrView` or a `Span<Char>` -
and takes each operand's text as an interpolation item does: a number, a `Bool` or a `Char`
as written (a `Char` as its byte), a text as itself, any other value through its
`toString()`. A chain of `+` over texts is one buffer, as `fmtStr`'s is, and so is a lone
`n.toString()` on a number or a `Bool`. An operand the compiler can evaluate is its text in
the program: an `Int` of any width, a `Bool`, a `Char` (its byte), a `Float64` or `Float32`
literal, a `UInt64` built from a literal, or the `toString()` of one of those - `"n=" + 7`
is built with the literal `"7"` at hand and `(2.5).toString()` *is* the literal `"2.500000"`
- and two literal neighbors in one concatenation are one literal (`"a" + "b"` is `"ab"`).

`fmtStr(fmt: StrView, items: *List<Str>): Str` writes one template whole, replacing its
`|` characters in order with one item each. The format is a `StrView` because a format is
almost always a literal, which already is a view. The trailing arguments pack into the
`*List<Str>` (`fmtStr("| |", "a", "b")`), and an item of another type is its text (see
"Interpolation" above); a lone argument is the list itself only while it is a list of
`Str`s. The result length is known up front, so it is
assembled in one buffer with no `reserve`. A string interpolation is rewritten to an
`fmtStrWith('@', ...)` call before sema (see "Interpolation" above), so the same fusion
applies to both.

`fmtStrWith(separator: Char, templateText: StrView, items: *List<Str>): Str` is the same
with the placeholder taken as a parameter, for a template whose own text needs a `|`:
`fmtStrWith('@', "|@|", a)` replaces each `@` and leaves the `|` alone. A literal
separator and template are fused exactly as `fmtStr`'s are; a separator or template that
is a variable is answered at run time.

A fixed shape means one item per placeholder: a call whose points and items do not line up
gets the format back, unfilled, rather than a half-filled result.

Indexing and member calls are permitted directly on a `&Str` and on a `*Str`,
with automatic dereference (see `memory-model.md`).

### Search and substring operations

Status: required for the first implementation.

The bootstrap RTL also provides these `Str` operations (native extensions):

- `find(sub: Str): Int` / `indexOf(sub: Str): Int` - the index of the first
  occurrence of `sub`, or `-1` when absent (the language's spelling of C++
  `npos`);
- `lastIndexOf(sub: Str): Int` - the index of the last occurrence, or `-1`;
- `substr(start: Int, len: Int): Str` - a substring; `start` is clamped to
  `[0, size]` and `len` may run to the end;
- `charAt(index: Int): Char` - the byte at `index` (unchecked);
- `startsWith(prefix: Str): Bool`;
- `endsWith(suffix: Str): Bool`;
- `replace(from: Str, to: Str): Str` - replaces every occurrence of `from`;
- `trim(): Str` - strips leading and trailing whitespace (space, tab, newline,
  carriage return);
- `split(separator: Str): List<Str>` - splits on every occurrence; an empty
  separator yields the whole string as a single element;
- `toUpper(): Str` / `toLower(): Str` - ASCII/byte case folding; and
- `isEmpty(): Bool`.

### Views: `Span<T>` and `StrView`

Status: implemented in the bootstrap RTL (`src/rtl/Span.kt`, `src/rtl/StrView.kt`;
`Span<T>` is generated from the declaration, the alias is spelled as its target in generated
code and types.hpp keeps the `using` for hand-written C++).

A `Span<T>` is a borrowed view over a contiguous run of `T`: a `*T` pointer plus a
length, nothing else. It copies and owns nothing, so it is valid only while its source is
alive and unchanged; a view over a buffer a stream owns is valid until that stream is
read again. `slice` stays a view; `substr` and `toString` are the owned copies.
`spanOf(items: *List<T>)` spans a list's elements and borrows the list, which must
outlive the span.

`Span<T>` is uniform over `T`:

- `size(): Int`;
- `isEmpty(): Bool`;
- `at(index: Int): T` (also `span[index]`) - the element as a *value*;
- `atPtr(index: Int): *T` - the element as a *place* (the address of the same element):
  nothing is copied, and a write through it reaches the span's source;
- `slice(start: Int): Span<T>` - from `start` to the end (unchecked); and
- `slice(start: Int, count: Int): Span<T>` - `count` elements from `start`
  (unchecked).

`StrView` is the view a string's bytes are read through, and it is a `Span<Char>`:
`typealias StrView = Span<Char>` (`src/rtl/StrView.kt`; the alias is a language-level name -
generated C++ spells `Span<Char>`, and types.hpp carries the `using` for hand-written C++).
It is
what `FileStream.readLineView()` hands back and what `spanOfStr(text: *Str): StrView`
builds (borrowing the string). `spanOfStr` is total over the two spellings of its subject:
a `Str`'s bytes are borrowed, and a `StrView` is returned as it stands (the identity), so
a caller needs no view type in hand - which is how the `when`-over-strings lowering takes a
view of its subject without knowing whether it is a `Str` or a `StrView`
(`specs/functions.md`). `size`/`isEmpty`/`at`/`slice`/`atPtr` are the span's own,
reached through the alias; it adds the byte surface below:

- `charAt(index: Int): Char` - the byte at `index` (unchecked);
- `find(sub: Str): Int` / `indexOf(sub: Str): Int` - the index of the first
  occurrence of `sub`, or `-1` (compared in place);
- `startsWith(text: Str): Bool` - the prefix test; the parameter is read-only,
  so auto-borrow emits it as `*Str` and a table scan copies nothing;
- `substr(from: Int, count: Int): Str` - the owned copy, with `from` clamped to
  `[0, size]` and `count` allowed to run to the end, like `Str.substr`;
- `toString(): Str` - the owned copy of the whole view; and
- `compareTo`/`equals`/`plus` (`specs/functions.md`, "Operator functions") - the six
  comparison operators compare the bytes in place and `+` builds the owned `Str`; a `Str`
  operand is read as a view of itself (`spanOfStr`), so a mixed comparison copies nothing.

### String parsing

Status: required for the first implementation.

Parsing an entire string returns `Opt` and never throws:

- `toInt(): Opt<Int>`; and
- `toFloat(): Opt<Float64>`.

A string that is empty, malformed, or has trailing characters yields
`Opt.none()`.

## Character predicates and numeric conversions

Status: required for the first implementation.

`Char` is a signed 8-bit integer. It provides the predicates `isDigit()`,
`isAlpha()`, `isAlphaOrDigit()`, and `isSpace()` (space, tab, newline, or
carriage return).

Every scalar has a `toString(): Str`:

- `Int`, `Int8`, `Int16`, `Int32` and `Int64` spell their decimal digits through the
  runtime's digit writer (the one `appendInt` uses, "Minimal `Str` API" above - the same text
  `std::to_string` gives); `Float32`, `Float64`, and `Char` (as its integer value) use the
  corresponding `std::to_string` conversion; and
- `Bool.toString()` yields `"true"` or `"false"`.

The numeric builtins `min(a, b)` and `max(a, b)` return the smaller/larger of two
numeric values of the same type.

## `RawArray<T>`

`RawArray<T>` is a spelling alias for `*T`: an unmanaged pointer to the first element of a
contiguous region of `T`. It carries no element count, does not participate in reference
counting, and does not keep the allocation alive. Pointer indexing requires the caller to
know the valid bounds. A null or dangling `RawArray<T>` may be carried, but reading or
writing through it is unchecked undefined behavior.

`RawArray<T>` is intended for FFI, allocators, and low-level runtime code. It is
not interchangeable with `Array<T>`.

## `Array<T>`

`Array<T>` is a heap-backed, reference-counted contiguous array: the variable stores a
counted reference to one allocation, assignment copies the reference and increments its
count, and the allocation is freed when the last reference is dropped. Elements are not
copied by assignment. The allocation holds the common ref-counted header
(`[reference count][typeId]`) and the element count followed by the elements, in one
contiguous block (`ref-counted-layout.md`); the header and elements are allocated
together, and an implementation must not allocate a separate element buffer. The `typeId`
is unused for dispatch or casting.

`Array<T>` is already a reference type. `&Array<T>` is not allowed, and
`*Array<T>` is a raw pointer to the array allocation/header. Use indexing on
`Array<T>` for normal element access. A null `Array<T>` handle is permitted;
use `Opt<Array<T>>` when absence should be explicit.

The array count is immutable after construction. The elements themselves are mutable
through indexing or other element-update operations. An array cannot be grown or shrunk;
`List<T>` is the resizable sequence type.

### Minimal `Array<T>` API

The minimally supported `Array<T>` operations are:

- `count(): Int`, the element count stored at the front of the allocation;
- indexing `array[i]`, for reading and for element assignment, with unchecked
  bounds (indexing a `List<T>` or an `Array<T>` is the same operation);
- `arrayEmpty<T>(): Array<T>`, the **shared** empty array of `T`: every call
  returns the same zero-length array, so an empty array never allocates, and a
  defaulted `Array<T>` is that array rather than a null handle;
- `Array<T>.toList(): List<T>`, the growable copy - an array is fixed length, so adding an
  element goes through a list, and
- `List<T>.toArray(): Array<T>`, the fixed-length copy of a list
  (`specs/containers.md`).

Both conversions copy the elements; only the allocation is shared (assignment of an
array copies the handle, not the elements).

## Relationship between containers

| Type | Storage | Copy/assignment behavior | Owns lifetime? |
| --- | --- | --- | --- |
| `List<T>` | Inline buffer, spills to heap | Deep copy | Yes, as a value |
| `Str` | Inline byte buffer, spills to heap | Deep copy | Yes, as a value |
| `RawArray<T>` | Raw `T*` | Pointer copy only | No |
| `Array<T>` | Ref-counted header plus contiguous elements | Shared allocation | Yes, through reference count |
