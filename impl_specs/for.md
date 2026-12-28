# `for`: a `while` in disguise

`for` is a **syntactic** construct. The parser desugars it, so no stage downstream - sema's
checker, the linear pass, the emitters, the IL - has a `for` statement kind to know about, and
`break`/`continue` are the `while`'s own machinery.

```text
for (v in m) { body }              var _sm_for1 = m.iterValues()
                                   var _sm_item1
                                   while (_sm_for1.tryAdvance(&_sm_item1)) {
                                       val v = _sm_item1
                                       body
                                   }

for ((v, i) in m) { body }         var _sm_for1 = m.iterValues()
                                   var _sm_item1
                                   var _sm_index1: Int = -1
                                   while (_sm_for1.tryAdvance(&_sm_item1)) {
                                       _sm_index1 = _sm_index1 + 1
                                       val v = _sm_item1
                                       val i = _sm_index1
                                       body
                                   }
```

The step is the machine contract's one method, `tryAdvance` (`impl_specs/yield.md`, "A
machine as a receiver": `protocol fun Yieldable<TStateMachine, TItem>
TStateMachine.tryAdvance(current: *TItem): Bool`) - it fills the caller's slot, and the loop
variable binds that slot. Until November 2026 the template stepped with `advance()` and the
body read the machine's `current` field; `advance()`/`current` remain what the lowering
generates (the machine's own step) and what a program may call by hand.

A `*` on the variable is the same template with the *pointer* wrap
(`m.iter()`), whose element type is `*T` - so `v` is the element's place, not a
copy of it ("`iter`" below).

## Where it runs, and why there

`parseFor` (`src/parser/Parser.kt`), reached through `parseStmtInto` - the one statement
slot that can expand to *several* statements, because the machine has to be declared outside
the loop it runs. Everything the template generates carries the `for` token's position, so a
diagnostic - from sema or the C++ compiler - points at the line the user wrote.

- **The step is the loop's condition, and the body starts with the value.** `tryAdvance` is
  the `while` condition, so the loop moves on where the step used to be, and the body's first
  statement binds the slot it filled (`val v = _sm_item1`, scoped to the body for sema, borrow
  analysis and `--for-walk`; then `linMergeForElements` in `linFinishForEmission` folds the
  binding into the out slot once shadowing is resolved, so the emitted loop steps directly into
  `&v` with no copy).
  `continue` jumps to the condition, the machine's own step, so a skipped iteration still moves
  the machine on.
- **The index starts at `-1` and is pre-incremented as the body's first statement**, for the
  same reason: an index incremented at the *end* of the body would miss every `continue`-skipped
  iteration. `-1` makes the pre-increment hand out `0` first.

The index the user names (`i`) is bound per iteration from the counter (`val i = _sm_index1`),
so the loop's variables are fresh per iteration, cannot be assigned, and the counter is the
template's. Its extra increment on the exhausted iteration is never read again.

## The machine's interface, and the one rule sema needed

`..T` is deliberately **not spellable on its own** (`spellable()` refuses a nameless one),
but the type pass *names* the machine at the call site (`semMachineType`): the class is the
creating function's, qualified by its package and prefixed with the receiver's outer type
(`Span_iter_yieldable<T>`), so a binding's declaration spells the class rather than falling
back to `auto`. A name bound to a machine therefore stays `auto`.

So the lowering-time type pass (`src/sema/TypeInfer.kt`) knows the *one* method of a
machine's protocol, and the slot it fills is all the template reads:

| receiver | name | type |
| --- | --- | --- |
| `..T` | `tryAdvance(current: *T)` | `Bool` |

The out slot `_sm_item<n>` is declared with neither a type nor an initializer - its type is
the machine's element, which no parse knows - and the checker and the type pass each give it
one at the declaration: the element of the machine the template names on it (`ForMachine`,
`semaMachineElement`). With that, `_sm_for1` is the machine, `_sm_item1`
is `Int`, `v` is `Int`, and every temporary the linear pass made from them is typed too. The
emitter needs no new IL op for the slot (a frame slot like any local; the call takes its
address at the spelling, `IlPrintCall.kt`), and the machine has no `value()` to
call, so the element is copied *once* into `v` rather than twice (field into the method's
return, return into `v` - `impl_specs/yield.md`, "One protocol"). `TypeKind::Yield` also
substitutes like a pointer does (`substituteBindings`), or a generic function's `..T` loses its
element type before reaching that rule.

**The template's parts are facts on its nodes, not spellings** (2026-12-19). The names
above are still the names - they have to be unique, and `_sm_` is the compiler's - but
nothing decides by them. The parser stamps each part where it makes it
(`ParserStmt.parseFor`; `modules/compiler/astxml.kt`): `ForTemplate` is `machine` on the
machine's declaration, `slot` on the out slot, `binding` on the loop variable's value
binding and `step` on the step call's callee, and `ForMachine` carries the machine's name
on the slot and on the binding. Nine readers asked the prefixes before - the `for`
promotion, the span conversion and the iterable check (`semaIsForMachine`), the element
binding (`semaForElementBinding`, `semaForElementSlot`), the two typing passes, the borrow
pass's provenance and its trusted step, and the two flattenings' "a `for` cannot cross a
yield/suspension" - and the emission did not move by a byte
(`impl_specs/capability-matrix.md`).

The slot is also where the borrow pass reads a loop's reach. For the pointer wrap it holds an
address *into the iterated storage*, so a write through the loop variable is a write into a
by-value parameter: `bpClassifyDecl` gives the slot, at its declaration, the classification
of the machine declared right above it, which is what a read of the machine's `current`
carried by construction (`stress/borrow-for-pointer`).

## What the compiler says about a `for`

The parser cannot tell what a `for` iterates, so sema's checker (`Analyzer::checkForIterable`)
asks the declaration for the template's stamp (`ForTemplate = "machine"`) and reads the
invisible `iterValues()`/`iter()` wrap: a known receiver that is neither a machine, a type
with an `iterValues`, nor a container with a span view (below) is the error - at the `for`,
naming the type the user wrote, not the generated call:

```text
stress/diagnostic-not-iterable/src/main.kt:11:5: a `for` iterates a machine (`..T`)
or a type with an `iterValues`, and Int has neither; iterate a container with `while` and
an index
```

An unknown receiver type stays silent (the C++ compiler gets the last word).

## `iterValues`: what can be iterated

The construct stays two forms - `for (v in x)` and `for ((v, i) in x)` - but *what can be
iterated* is a convention instead of "a machine": the iterated expression is wrapped in an
invisible call to a function named **`iterValues`** (the `*v` forms use **`iter`**, below), so

```kt
for (item in x) { ... }      // is the same program as
for (item in x.iterValues()) { ... }
```

and anything the language can find an `iterValues` for is iterable. The call is a *member* call
(`x.iterValues()`, not `iterValues(x)`): the type pass binds a receiver function's type parameter
from the receiver, which is what types the loop variable.

**The prelude declares exactly one `iterValues` and one `iter`, both on the span**, and a
*container* is rewritten to iterate its span first (`SemaCall.spanForAt`, in sema, on the
desugared `_sm_for<n>`):

| receiver | rewrite | element |
| --- | --- | --- |
| `List<T>` | `spanOf(x)` | `T` |
| `Array<T>` | `spanOfArray(x)` | `T` |
| `Str` | `spanOfStr(x)` | `Char` |
| `Span<T>` / `StrView` | already a span | `T` |

so `for (x in list)`, `for (x in array)` and `for (ch in text)` walk the *same* machine
(`Span<T>.iterValues` below), and a program carries one iterator class *per walk*
(`Span_iterValues_yieldable<T>`, or `Span_iter_yieldable<T>` for the pointer form) rather than
one per container. The lowering hoists the view into a function-scope slot, so
`for (x in makeList())` iterates storage that outlives the loop (`stress/collections`'s
`for-temporary` part).

```kt
fun Span<T>.iterValues<T>(): ..T {
    var i: Int = 0
    val len = this.size();
    while (i < len) {
        yield this[i]
        i = i + 1
    }
}
```

The length is read **once**, before the loop, and lives in a machine field (`len`): the `while`
ends up inside `advance()`, so a `this.size()` in its condition would be a call per element
(re-read on every resume) where the length is a constant of the walk.

**A machine's class carries its receiver's name** (`Span_iterValues_yieldable<T>`, and for a
container the receiver *is* the rewritten span): `semMachineType` builds it from the function
and the receiver's outer type, which is what makes the `_sm_for<n>` slot spellable. The
rewritten call resolves like any other (`Span<T>.iterValues`), so a program that iterates a list
carries the span machine and nothing of the container.

For the rewrite to fire, the checker has to know the iterated expression's type. `exprType`
(`src/sema/SemaCall.kt`) resolves the shapes a loop nest actually reads through: a tracked
binding (with `this`), a literal (`val s = "x"` is a `Str`), a field read (`this.functions`,
`box.items`), a `for`'s out slot (`_sm_item1`, typed as its machine's element), a member call
(`xs.toArray()`,
`words.keys()`), and a construction. A literal in the header is its spelling: `0 until n`
is an `Int`, and `for (ch in "abc")` is a `Str` - the string arm was missing until November
2026, and that loop failed to transpile rather than iterate (`stress/for-string-literal`).
A loop variable binds the slot of the machine it comes
from, so `for (line in lines) for (ch in line.text)` resolves the inner
receiver through the outer variable.

- **A user's own type**, by the same convention (an extension function returning `..T`),
  which is the static-interface idea: iteration is *satisfied* by a function the type's
  author writes (`fun Point.walk(): ..Point`), not by a runtime interface. The machine is
  reified per element type like any other generic function, so the "interface" is the
  *shape* and its witness is a concrete class.
- **A machine**, which is already what `for` wants: `x.iterValues()` on a `..T` receiver is
  the *identity* (no wrapper object, no extra step); the pointer wrap has no machine form.
  `..T` is not a spellable type, so the identity is the compiler's rather than a function's.
- **A range**: landed. `a..b` is sugar for `a.rangeTo(b)` (`specs/built-in-types.md`,
  "Ranges"), a prelude extension returning a `Range` (or `SteppedRange` for the
  `until`/`downTo`/`step` words), and both types declare their own `iterValues` in
  `src/rtl/Range.kt` - one more `iterValues` whose machine holds the two bounds, the shape
  this list proposed. No compiler stage beyond the sugar knows a range: the loop is the
  ordinary `iterValues` convention over the value.

What remains: an iterator for `Dictionary<K, V>` (a `while` over `keys()` walks it; what a
dictionary's element should be - its keys, or a key/value pair - is the open question).

## `iter`: iterating without copying

`iterValues` hands out *values*, so `for (v in xs)` copies each element into `v` - a copy per
iteration for a container of aggregates, where a hand-written `while (i < xs.size())` +
`*xs[i]` loop borrows the element in place. The pointer form closes that gap and takes the
index bookkeeping with it:

```kt
for (*cell in cells) {            // cells: List<Cell>
    cell.value = cell.value + 1   // reads and writes the Cell in the list
}
for ((*cell, i) in cells) { ... }  // the same, plus the iteration index
```

It is one more *wrap*, not a second `for`: `parseFor` sees the `*` and wraps what is iterated
in `iter()` instead of `iterValues()`. Everything downstream is existing machinery, because the
machine is generic over its element type and `..*T` is a `..T` whose element is `*T`:

- the element type is the `..T`'s `Inner` (`Codegen`'s `emitYieldable`), so `..*T` gives
  `*T` for the out slot with no special case;
- the type pass types the slot as that same `Inner`, so the loop
  variable is typed `*T` - a pointer variable the emitter reads *through* (`cell.value` is
  `cell->value`), which is exactly what a `*T` parameter does everywhere else;
- a machine is still the identity for `iterValues`, and has none for `iter`: it
  hands out values, not places, so `for (*v in someMachine)` is a diagnostic;
- sema's gate (`checkForIterable`) takes the wrap *name* from the call the parser wrote,
  so it reports the right one (`hasWrap`).

```kt
fun Span<T>.iter<T>(): ..*T {
    var i: Int = 0
    val len = this.size();
    while (i < len) {
        yield this.atPtr(i)   // the element's place, not a copy
        i = i + 1
    }
}
```

`Array<T>.iterOf()` (`src/rtl/rtl.kt`) is that walk as a source of its own: the same few lines,
so a *pipeline* can start at an array without spelling the span (`arr.iterOf().where(...)`),
while a plain loop can simply use the pointer `for` (`for (*x in arr)`). A chain that starts at
`iterOf` carries `Array_iterOf_yieldable<T>` rather than `Span_iter_yieldable<T>` - one class
per creating function, as always - so it is a named source, not a second span.

A container reaches this one through the same span rewrite its value twin uses, so the
pointer form covers every iterable shape with the one machine. The `linq` module
(`modules/linq/linq.kt`) builds its operators on this machine directly: a
`..*T.select<T, U>` receiver is itself a pointer machine, so a chain copies no element
(`impl_specs/yield.md`, "A machine as a receiver").

`yield *this[i]` is the language's borrow: `*place` is the place's address and it keeps
the place in place (`ExpressionLowering` never binds a `Deref`'s operand to a value
temporary), so the machine hands out `&(*self)[i]` - into the container's storage.

### The two conversions: `toValues` and `toPtrs`

A machine's element crosses the yield as whatever the creating function yielded - a value for
`iterValues`, a place for `iter` - and the prelude's two extension functions change that in the
middle of a pipeline (both `yield`ing themselves, so neither drains anything):

```kt
fun Yieldable<*T>.toValues<T>(): ..T {
    var item: *T
    while (this.tryAdvance(&item)) {
        var value: T = *item
        yield value
    }
}

fun Yieldable<T>.toPtrs<T>(): ..*T {
    while (this.advance()) {
        yield *this.current
    }
}
```

`toValues` is how a pointer chain hands out copies (`xs.iter().select(f).toValues()`); the
copy lives in the machine's `value` field, so it is taken once, where the element was
yielded. `toPtrs` goes the other way and points at the receiver's `current` field, so a value
walk feeds the pointer operators (`spanOf(xs).iterValues().toPtrs().where(...)`) without a
`toList` round trip - one element at a time, and the place is valid until the next step.

`toPtrs` is the one authored body still on `advance()`/`current`, by choice. The contract's
`tryAdvance` hands out a *value*; the place `toPtrs` yields is the source's own storage, which
only the two-member surface exposes. Through the one-method form every element would be copied
into a slot of `toPtrs`' machine first - one more copy per element - for a contract that says
nothing about where the value came from.

**The measurement.** The three shapes, on the compiler's own hot loops
(`Linear.kt`'s `declares`/`lowerStmts`/`containsShortCircuit`, release `./simse.exe`
transpiling `--root src`, interleaved A/B, 11 pairs):

| shape | min | median |
| --- | --- | --- |
| `while (i < xs.size())` + `*xs[i]` | 824.3 ms | 839.5 ms |
| `for (*x in xs)` | 826.2 ms | 835.8 ms |
| `for (x in xs)` (the value form) | 810.8 ms | 826.8 ms |

The pointer form is the hand-written loop's cost, without its index - which is why the
compiler's own statement/child walks use it (`stress/collections`' `for-pointer` part
covers the semantics: a write through the loop variable reaches the container, and a
scalar element is read with `*value`).

### Auto-promotion (the value form, where it costs nothing)

The parser picks the wrap before types are known, so the choice is made in sema
(`SemaCall.promoteForLoops`): a `for (x in c)` becomes `iter` when

- the receiver resolves to a `List`/`Array`/`Span` (a container is already its span by this
  point in the pass: the rewrite above runs first) with an `iter` (a machine has none), and
- the element is *deep* - a `Str`, a data class with a `Str` field, or a container of a deep
  element (`List<List<Str>>`, `List<Dictionary<Str, T>>`: `bpDeepElement` recurses through
  `List`/`Dictionary`/`Opt`/`Res`, the containers that own heap storage, over the borrow
  pass's `bpDeepClasses` fixpoint) - and
- the body only reads `x` (`bpLoopReadOnly`, the parameter rule: no write through it, no
  `&`/`*`, no capture, no call the fixpoint cannot trust), and `--no-borrow` is off. A
  built-in scalar conversion (`Int64(x)`, `Char(c)`) and the generic `castAs<T>(x)` are
  conversions, not calls - a value computed from what it is given, no body to prove and no
  write through anything - so a numeric scan promotes like any other read-only walk
  (`stress/for-promote` pins both the promotion and the `&x` refusal).

The **binding form** is the same rule for a place-initialized `val` (`promotePlaceAt`): a
`val it = c[i]` (or a member chain rooted at a name) over a deep element becomes `*(c[i])`
bound at `*T` - the `while` loop's spelling of the read-only walk, which the `for` form
already borrows. The proof covers the binding's name *and the place's root* (a rebind of
the root frees the borrowed storage), and under it a `mutates`-marked callee on any other
named receiver is trusted: the callee moves that receiver's buffer alone, and the borrowed
element lives in the root's storage - so the emit-into-a-buffer loop (`out.appendStr(it.sku)`)
still promotes. The same stress case pins it, appends to the other buffer included.

The gate matters. On `List<Cell>` (a class with a `Str` field) the value form deep-copies — and
allocates — per element; a read-only walk in the harness probe goes **1,255,621 us -> 27,897 us**
(~45x) once promoted. On `List<Small>` (four `Int`s) the two forms are a wash, and on
`List<AstXmlNode>` the table above has the value form slightly *ahead*, so a scalar, a handle, a
view (`Span`/`Array`) and a class of those keep the value wrap - and a container of a deep
element does not, its ownership is the deep copy (`minui`'s per-iteration `List<Attribute>`
copies became `simse_addressOf` places when the recursion landed). A body that writes through
the variable is not promoted (the pointer form would mutate the list). The rewrite is
invisible: the same reads, the same values, one fewer copy. `--no-borrow` disables it with
the rest of the rewrite.

Reach is the same coarse one the parameter rule has: a body that calls something the fixpoint
cannot trust (an `append`, an emitter helper) keeps the value form — conversions used to sit
in that set, which is what kept the strlist benchmark's scan (`Int64(w.size())` per word) on
the copying form; `bpBuiltinType` now names every scalar, so the set is only the calls that
really may write.

## Status

`for (x in source)` is `source.iterValues()` plus the `while` the parser writes (`parseFor`);
the prelude provides `Span<T>.iterValues()` and `Span<T>.iter()` (both `yield`ing functions in
Simse) and a `List`/`Array`/`Str` receiver is rewritten to its span view first (`spanForAt`);
a *machine* is its own identity for `iterValues`, so `for (x in m)` iterates `m` itself.

- The machine's shape and lowering rules are in `impl_specs/yield.md` (`<fn>_yieldable`
  carrying the arguments, `_sm_for<n>` typed by `semMachineType`, the receiver field
  `_sm_self` / `ilMachineReceiverField`, `emitMachineLowered`, the dispatcher's `C2362` placement,
  the kit's `yield` arm in `LinearFormMachine.kt`).
- **the wrap is a member call** (`source.iterValues()`): the type pass binds a receiver function's
  type parameter from the receiver (`memberReturn` -> `bindTypes`), so the loop variable is
  typed; a plain `iterValues(source)` would leave it untyped. `Yield` patterns unify and bind
  like a pointer's pointee (`sema::unifyType`, `bindTypes`).
- **the gate is `Sema.kt`'s** (`checkForIterable`): it asks "is this a machine, a type with
  an `iterValues`, or a container with a span view?", names the receiver's type otherwise
  (`stress/diagnostic-not-iterable`), and compares receiver *names* (`List<T>` takes any
  `List<...>`); an unknown receiver stays silent (the C++ compiler gets the last word). The
  call itself resolves with the full unification in `codegen`.
- **the rewrite runs per scope, before the scope pops** (`promoteForLoops` is called at the
  end of a function body, a lambda body, an `if` arm and a `while` body): resolving
  `val xs = ...; for (x in xs)` needs the binding that a body's own scope holds, so a pass
  that ran only at function level could not see it. The walk also reaches the `Body`,
  `Then` and `Else` children, which is what lets it find a `for` inside an `if` arm.
- **a prelude body is emitted when the program reaches it by name**: a name reachability over
  the calls (a callee is a `Name`, `GenericName` or `Member`), closed over the prelude bodies
  themselves emitted, so a program that never iterates carries none of it.

Still open:

- **other containers**: `Dictionary<K, V>` has no `iterValues` yet (a `while` over `keys()`
  walks it); it is also the one common container with no span view to fall back on.
- **a `for` inside a yielding body**: the machine would have to be a *field*, and a field needs
  a nameable type (`impl_specs/yield.md`).
- **the span machine's flat form**: where the machine is the span's own (a container walk
  that does not yield and is storage-stable), the loop can lower as the flat counter or
  pointer-pair walk the auto-vectorizers flatten - the proposal is
  `impl_specs/for-walk.md` (`--for-walk`, default off; every other iterator - machines,
  generators, user `iterValues` extensions - keeps its machine by contract).
