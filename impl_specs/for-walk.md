# The for-walk: the span machine flattened where it is redundant

Status: landed under `--for-walk` (2026-10-26). The rule the flag states is one line:
**an item that is span-aware iterates directly over its span; anything else keeps the
yieldable machine.** Span-aware is `List`/`Array`/`Str` (through `spanForAt`'s
conversion), a `Span`/`StrView` value, and a `Range` (`a until b`, `a..b` - spelled
through the yieldable machinery, semantically the counter). Not span-aware - a
generator's `..T`, a user type's `iterValues`, a `Dictionary`, a `SteppedRange` (its
machine branches on the step's sign) - keeps the machine, byte for byte. The refusals
that remain are correctness, not preference: a yielding body, a root the loop rebinds.

Since 2026-12-18 the walk is made on the linear form and `--for-walk` runs it ("The
switch", the last section). The sections from "Why" to "The indexed range's index"
describe the tree-level walk that was - kept for what it measured and what it taught.

## Why

`for` over a container is the span machine (`impl_specs/for.md`): the parser's desugar
declares `_sm_for<n>` and loops on the machine's step. When this was measured (October
2026) the step was `while (machine.advance()) { val v = machine.current; ... }` - a
`current` field read behind an `advance()` call; the desugar now steps through the
contract's one method, `tryAdvance(&_sm_item<n>)`, and binds `val v = _sm_item<n>`. On the
compiler's own loops that shape measured at parity with the hand-written walk (`for.md`'s
table: 826 vs 824 ms median) - per-iteration overhead is not the cost. The cost is the
*shape*: the auto-vectorizers do not flatten a state-machine loop into a counted one,
where C++'s range-`for` over flat memory does vectorize. That is where the rows sit after
the span hoist took the while-indexed scans (sum 1.31) past the for-machine scans (words
1.05, particles 1.11, strlist 1.00, blur 0.95) - the machine is the loop tax left on the
flat rows.

The fix is a two-step lowering, and step one already exists: `spanForAt` extracts the span
once (the view hoisted to a function-scope slot). The missing step is to *not* build the
machine over that span - to lower the walk the way a C++ range-`for` lowers, in two
variants (B is the one to build first):

```text
variant B - the counter (the "indexer version")

var _sm_walk1: Span<T> = spanOf(xs)
var _sm_i1: Int = 0
while (_sm_i1 < _sm_walk1.len) {
    val v = _sm_walk1.ptr[_sm_i1]        // value form; the `*v` form binds *_sm_walk1.ptr[_sm_i1]
    _sm_i1 = _sm_i1 + 1
    ... the user body ...
}

variant A - the pointer pair, the counter taken out

var _sm_walk1: Span<T> = spanOf(xs)
var _sm_p1: *T = _sm_walk1.ptr
var _sm_end1: *T = *_sm_walk1.ptr[_sm_walk1.len]   // *p[i]: pointer-plus-offset, never dereferenced
while (_sm_p1 != _sm_end1) {
    val v = *_sm_p1                                // load through the pointer
    _sm_p1 = *_sm_p1[1]                            // the bump: address of the next element
    ... the user body ...
}
```

Read-then-step, both variants: the element is bound *before* the counter moves, or
element 0 is skipped (the sketch this proposal answers bumped first - that reading loses
the first element).

**The measurement** (2026-10-25, `tools/_walkprobe/`, the sum row's flat scan - build 1M
values, scan them eight passes - spelled the three ways, interleaved A/B,
`tools/_bench_ab.mjs`, 11 pairs, two runs; all checksums agree at 3998750656):

| shape | min (run 1 / run 2) | median (run 1 / run 2) |
| --- | --- | --- |
| the machine (`for (x in vals)`) | 9.5 / 9.2 ms | 10.1 / 10.0 ms |
| the counter walk (variant B) | 8.1 / 7.8 ms | 9.1 / 8.9 ms |
| the pointer pair (variant A) | 8.3 / 7.5 ms | 9.3 / 8.9 ms |

The counter walk takes ~15% off the machine at the min and ~10% at the median - the
auto-vectorizers do flatten it where they do not flatten the machine. The pointer pair is
parity with the counter at best, exactly the MSVC expectation, so variant A is closed: no
emitter work, no `RawPtrT<T>` surface owed. The pair leg's spelling also settled a
limitation the sketch had assumed away: `at != end` on two `*T` lowers as a *value*
comparison through the pointers (`*(at) != *(end)` - an out-of-bounds read at `end`), so
the address comparison variant A needed was never spellable at the source level; only the
pointer-vs-`null` case compares addresses. If a future pass ever wants the pair shape, a
typed raw pointer with address `==`/`!=` is the surface to design for it - not a
for-walk prerequisite. The pair leg stands as raw C++ (`tools/_walkprobe/pair_raw.cpp`),
the shape variant A would have had to emit, so the claim here is checkable.

## The contract: real iterators keep their machine

The walk is a lowering of *the span's own* machine, never a bypass of somebody's
iteration. The compiler reifies one machine per walk and knows the span machine's body -
it is the prelude's own `while (i < len) { yield this[i] }` (`for.md` quotes it); the walk
is that body inlined at the loop, under the same stability proof the span hoist uses. A
generator's `..T` has no such body to inline. The decision table, evaluated after
`spanForAt` has run (so a container receiver is already its span):

| the `for` | lowers as |
| --- | --- |
| receiver is a `Span<E>`/`StrView` (a container the span rewrite reached, or a span value), body does not yield, body storage-stable, `--for-walk` on | **the walk** |
| a machine receiver (`..T` - `iterValues` is the identity on it; a generator) | the machine |
| a user type's own `iterValues`/`iter` (`Point.walk()`, `Range`, `iterOf()`, a linq chain) | the machine |
| `Dictionary` (no span view) or an unknown receiver | the machine |
| any body containing `yield` | the machine |
| a body that is not storage-stable for the root | the machine |
| `--for-walk` off | the machine - and the emission is byte-identical to today's |

The yield row is not stylistic: the suspension machinery (`--showAsync`'s coloring,
`impl_specs/yield.md`'s machine lowering) keys on the machine structure, and `for.md`
still lists a `for` inside a yielding body as its own open problem - the walk adds nothing
there and must not perturb it.

## The gates (all existing functions)

- the receiver is a plain name (`ExprName`) whose type resolves - place chains widen later;
- after `spanForAt`, the wrap's receiver type is `Span<E>`/`StrView` (either
  `spanConversion` named the conversion, or the source iterated a span outright);
- `semaBodyYields(body)` is false;
- `bpSpanStableNode(cond, body, root)` holds - no rebind of the root, no escape, no
  mutating call on it (a `mutates` callee on another named receiver is trusted, the
  place-promotion relaxation). Element writes through the walk are stable - they write
  *through* the buffer, they do not move it;
- the wrap is `iterValues` or `iter` - both are covered, and `promoteForAt` has already
  made its value/place decision before the walk runs; the walk honors it (value form
  copies the element, pointer form binds the place).

## The lowering's own rules

- **The step precedes the body** - `for.md`'s own `continue` lesson, verbatim: an index
  moved at the *end* of the body misses every `continue`-skipped iteration. The element
  binds at `i`, then `i = i + 1`, then the user body, so `continue` lands after the step.
  The parser's `-1`-and-pre-increment template counter disappears: the walk's counter
  *is* the index, starting at 0.
- **The indexed form gets cheaper for free**: `for ((v, i) in xs)` drops the separate
  `_sm_index<n>` counter entirely - `i` binds from the walk's own, which is also why
  variant B is the first to build: loops that need the index are not a special case.
- **Declarations stand where the machine stood**: `var _sm_walk<n>` (and the counter, or
  the pointer pair) replaces `var _sm_for<n>` in its statement slot - correct by
  construction, no block injection, so the placement and slot-merge hazards below cannot
  arise. The value form's counter takes over the template's out slot (`_sm_item<n>`, the
  statement right after the machine) in place, and the indexed form drops that slot and
  renames its own `_sm_index<n>`: since the template grew the slot (November 2026) the
  walk inserts no statement at all, and answers 0, or -1 when it drops one.
- **Variant B needs no emitter work**: span reads and writes already spell `.ptr[i]`
  directly (the `spanDirect` guards, landed with the span hoist). Variant A's pieces are
  existing spellings too (`*p[i]` as pointer-plus-offset is `Span.slice`'s own idiom,
  `Span.atPtr` is the source-level name for the element's address, and pointer `!=` is
  the same comparison `RawPtr` null checks use); the empty span is the `p == p` case -
  the pair compares equal and the loop never runs - but the end address over a null
  pointer must be *computed*, never dereferenced, which the first flag-on case pins.

## AST hygiene (the v3 lessons, as requirements)

Every synthetic node carries its role name (`Receiver`, `Index`, `Target`, `Callee`,
`Arg`) and the `for` token's line/column. A role-less child is invisible to
`xmlChildPtr`, and the extractor drops it silently - that was the entire "toArray typing
edge" the span hoist stalled on. A fresh node per site; the tree shares nothing between
uses. No `StmtBlock` injection of any kind - the v2-era block transparency in
`LinLowerer` merged shadow-renamed slots across scopes, and its removal is a precondition
this proposal inherits.

## The flag, and how both paths validate

`--for-walk`, default off while the flag existed - it is on by default since 2026-12-21,
the last section; this is the record of the flag's time:

- **off (the default)**: the desugar is exactly today's, byte for byte - the checked-in
  emission goldens, the published bootstrap chain and the fixed point are untouched;
- **on**: the walk's own stress cases carry the flag in their `compiler-args` with their
  expected outputs - `for-walk` (value and indexed forms), `for-walk-pointer`
  (the `*v` form, a write through the loop variable reaches the container), and
  `for-walk-yield` pinning the *keep-the-machine* side of the contract: a generator
  receiver and a yielding body must come out unchanged by the pass; `for-template`
  carries it with an emission golden;
- the loop (`bun tools/iterate.js --full` - the dotnet twin's pool) validates the default
  path, and since 2026-11-27 the flag path too: the whole corpus once more with
  `--for-walk`, comparing what each program prints and no golden (`stress.js`:
  `--compiler-arg`, `--work-sub`, `--no-emission-golden`; the twin's `walk` step). Its
  first whole run was 163 of 164 - "The indexed range's index", below.
- `for-walk-form` carries the flag with `--verify-il` and an expected output by hand: every
  form the rewrite makes and the shapes around a loop.

## Measurement and acceptance

1. **Before any code**: the machine tax in isolation - one bench row's flat scan spelled
   three ways (machine, counter walk, pointer pair), interleaved A/B with
   `tools/_bench_ab.mjs`; the rows to watch are sum, strlist, words, particles, blur, and
   the compiler's own self-transpile (`for.md`'s table is the baseline to beat or fail
   against). **Done** - the table above; the counter walk moves, the pair does not.
2. Variant B lands green under the flag; the A/B then decides whether variant A exists at
   all - **it does not**: parity with the counter, and its comparison was never spellable.
3. **The flag-on rows, measured twice (interleaved off/on, `bench/run.js` vs the
   `--for-walk` twin `bench/run-walk.js`, medium sizes, reps 3; simse column, ms):**

   | row | off (r1 / r2) | on (r1 / r2) | verdict |
   | --- | --- | --- | --- |
   | sum (flat Int scan, value form) | 93 / 99 | 80 / 95 | the walk wins (~10-15% at the min) - the counted loop vectorizes, the machine does not |
   | strlist | 156 | 146 | the walk, slightly |
   | words | 687 | 749 | noise (cpp0 moved the same way) |
   | particles (struct walk, `*p` form) | 215 / 223 | 251 / 238 | **the walk pays ~8-15%** |
   | blur (no container `for`; the hoist's rows) | 164 | 154 | noise |
   | **the self-transpile** (the compiler's own 1091 walk sites: ranges, `this.x` chains, value scans) | 2681 / 2694 | **2584 / 2622** | **the walk wins ~4%** |

   **The particles cost is understood, not mysterious.** The machine's inner loop, once
   MSVC inlines `advance`, SROA's the machine struct and emits its canonical counted loop:
   one base register with constant offsets, paired loads/stores (LDP/STP), ~6 memory ops
   per particle. The walk's counter-over-`atPtr` compiles to the scaled index kept live
   (`umull` per iteration) and register-offset addressing per field with per-field bases -
   ~13 single memory ops, no pairing. Three direct spellings were tried to reproduce the
   machine's form (the counter, a running pointer, a `current` slot the loop bumps - the
   machine's own memory shape); each costs 1-3 extra instructions per iteration in a
   different way (`tools/_walkptr/`, the A/B and the asm listings). The machine's
   `while (advance()) { p = m.current }` shape matches an MSVC loop-optimization pattern
   the direct forms do not. On flat scalar scans the addressing form dominates and the
   walk wins; on the struct walk the pattern-match does.

   The contract stands as stated: span-aware iterates the span, everything else the
   machine, and the ledger above is what the rule costs and buys per shape. The flag
   stayed default off while its flip waited for the Linux twin (2026-12-21: the walk is
   on by default, the last section).
4. The honest failure clause is answered: the machine was not free (sum, the
   self-transpile), and the walk is not free either (particles) - the table is the answer
   to both.
5. The default flip (Linux first), then the flag's deletion - done 2026-12-21, by the
   owner's word on Linux ("The flip: the walk is on by default", the last section).

## Order of work

1. The measurement (above) - done, pinned above.
2. `forWalkAt` beside `spanForAt`/`hoistSpanAt` (`src/sema/SemaCall.kt`, inside
   `promoteForLoops`' per-scope walk, after `promoteForAt`): variant B, both wraps, the
   range arm, and member-chain receivers - the receiver expression extracted once into
   the walk slot before the loop (the slot *is* the hoist; `bpSpanStableNode` guards it
   against a loop that rebinds the borrowed field, extended to see `this.items = ...`
   member writes, which the hoist never needed - its roots are containers, and containers
   have no writable fields).
3. The three stress cases and both-path validation.
4. ~~Variant A, only if the A/B asks for it~~ - closed by the measurement: parity with the
   counter, and `*T != *T` compares values, not addresses.
5. The default flip (Linux first), then the flag's deletion - done 2026-12-21.

## Risks

- **A body that moves the buffer mid-loop** - the stability gate is the same
  `bpSpanStableNode` the span hoist shipped under; the corpus's `place-reuse` shape (an
  element address reused across a call) is the adjacent hazard.
- **The suspension machinery** keys on machine structure - the yield gate keeps it whole,
  and `for-walk-yield` is the tripwire.
- **Blast radius under the flag** is the point of the flag: golden movement stays inside
  the new cases.
- **Vectorization is a hypothesis until measured** - see acceptance 4.

## The span binding: the buffer derived once (2026-10-28)

Status: **landed**. The probes are `tools/_spanprobe/` (raw C++ A/B, the `_walkprobe`
template; run by hand, never by the loop). Landed measurements, old-compiler vs
new-compiler binaries of the same program interleaved (`tools/_bench_ab.mjs`): the blur
row (pointer-root stores; its loads are helper-call-spelled, so only the store binds)
152/164 -> 147/151 ms, the probes' predicted ~7%; an index-spelled read scan (build 4M,
scan 8 passes) 27/29 -> 18/19.5 ms - **1.5x on the program**, the generation half
unchanged. `stress/span-binding` pins the four shapes with an emission golden.

**Where it is made now (2026-12-20).** The tree-level pass this section describes is
deleted: the binding is made on the linear form (`src/linear/SpanHoistIl.kt`, run from
`emitBodyAt`), and what this section says of the proof is what the form's classifier
reads off the body's ops. The form's own record is in this file's last sections, from
"The span binding on the form: the classifier, traced"; the measurements below are the
tree pass's, at its landing.

**The measured fact.** The span hoist's declaration-free rewrite bets on the C++
optimizer: `spanOf(c)` planted at every `c[i]`, LICM expected to hoist the derivation
out of the loop. The probes say the bet loses, three ways over (the blur kernel,
W=2048, one interleaved batch per row - the machine's session drift is why rows from
different batches are not comparable, only each batch's pair):

| the kernel's spelling | one batch | reading |
| --- | --- | --- |
| as emitted today (loads via helper calls, store via in-loop `spanOf` + `set`) | 147/153 vs 137/142 | hoisting just the store's span by hand: -7% |
| helper calls vs inline `(*src)[j]` loads | 135/142 vs 133/141 | the *call* is not the cost; the deref spelling is |
| a per-iteration derived span (today's name-root read shape) vs one bound span | 93/97 vs 69/73 | even one derivation per iteration survives LICM |
| today's emission vs the bound shape | 113/116 vs 71/73 | **the optimization: ~1.6x on the kernel** |
| the bound shape vs flat `uint8_t*` (the tuned row) | 89/93 vs 89/94 | parity - the mask is not the vectorizer's blocker |

The recalculated thing is the string's internal span: `SmString::operator[]` ->
`raw()`, the inline-or-heap branch, per access. MSVC neither CSEs nine of them through
a deref spelling nor hoists even one per-iteration derivation. Bind the span once and
the masked loads reach the tuned row's speed on their own.

**The rule.** A loop the span hoist accepts gets the container's span *bound once in
the loop's preheader*: `var _sm_span<n> = <conversion>(<root>)` inserted before the
`while` - the for-walk's container insert, the same `shift` bookkeeping - and every
`root[i]` in the condition and body reads and writes through the slot. The per-access
`spanOf(root)` derivation disappears.

**The gates.**

- *Name roots* (`c: Str` / `List<T>`): the existing storage-stability proof
  (`bpSpanStableNode`) is exactly the soundness a pre-loop binding needs - it refuses
  the rebind, the escape (`*c` / `&c`), and the mutating call on the root; nothing else
  can move a value's buffer (a second name is a copy, `&c` boxes a copy).
- *Pointer roots* (`p: *Str` / `*List<T>` - `semaReceiverOuter` already strips the
  pointer for the conversion, which is why `dst[i] = v` fires today): aliasing through
  a raw pointer is invisible, so the binding is sound only when nothing in the loop can
  move *any* buffer:
  1. every call must already pass the stability walk (unknown calls refuse, as today);
  2. no call names a **growing** callee - the new `grows` table - whatever receiver it
     is on;
  3. no statement writes through a deref (`*x = ...` rebinds a pointee and drops the
     buffer it had).
  A pointer root that fails the extra gates keeps today's per-access rewrite: no
  regression, just no binding.

**The `grows` fact.** The write-signature table cannot express this: `mutates` and the
signatures name *what is written*, not whether the write **moves the buffer**. The new
author's mark is a trailing `"grows"` argument on the `@SmGen` list, seeded on the RTL
mutators that can change a container's capacity or replace its buffer - the append
family (`simse_list_append`, `simse_str_append`, `simse_str_appendStr`,
`simse_str_appendStrPtr`, both `simse_str_plusAssign`, `simse_list_plusAssign`),
`simse_str_reserve`, `simse_str_initByValue`, `simse_str_resize`,
`simse_str_setBytes` - and *not* the buffer-preserving mutators (`removeAt`,
`removeRange`, `sort`, the `Dictionary` names, which no span views). The borrow pass
grows the set transitively - a proved body whose events call a growing name carries
`grows` - into `bpGrowsNames`, which the span gate reads beside `bpMutatesNames`.

**History, respected.** The v2 buffer hoist was a *body-prepend* binding and
miscompiled gzip (`impl_specs/typed-il.md`'s Status); the declaration-free rewrite was
the retreat. The binding specified here is a **preheader sibling** - the insert shape
the for-walk already does safely (its counter declaration) - and the v3 lessons carry
verbatim: synthetic nodes carry their role names and positions; span reads and writes
spell `.ptr[i]` through the `spanDirect` guards.

## The indexed range's index (2026-11-27)

The walk's first whole run over the corpus miscompiled one program: `for ((v, index) in
7..9)` printed `77` where `70` was owed (`stress/ranges`). Over a range the walk's counter
starts at the range's first bound and *is* the element, and the indexed form bound the
user's index to that counter - where over a span the counter starts at 0, so the two are
the same number. The walk's own indexed range (`stress/for-walk`) started at 0, which is
why no case saw it.

The index is the counter's distance from the bound now, `_sm_i - walk.from`
(`forWalkAt`): the language's index counts iterations from 0 whatever the range
(`specs/functions.md`). That is one subtraction per iteration and one temporary per loop -
`stress/for-template`'s golden moved by exactly that, and nothing else. `stress/for-walk`
pins `3..6` as `0:3 1:4 2:5 3:6`, seen printing `3:3 4:4 5:5 6:6` on the published
compiler.

## The walk on the form: the finding and the proof, traced (2026-12-09)

Status: **the finding and the proof are in, under `--diagnostics walk`; nothing is
rewritten.** This is `impl_specs/linear-form-plan.md` step 9's second commit, first
half: the walk read off the body's ops instead of the syntax, so that the tree-level
twin (`forWalkAt`, `bpSpanStableNode`, the `_sm_for` prefix) can go. The flag
`--for-walk` still runs the tree-level walk, and the emission is byte-identical to
before this landed - every stress case, with its own compiler arguments.

`src/linear/ForWalkIl.kt` runs where the extraction ends, on every body - a function's,
a machine's, a flattened one's, a closure's - and prints one line per loop:

```text
[diagnostics:walk] forWalkIl file=... line=... walked kind=span form=indexed placement=fields root= self.xs
[diagnostics:walk] forWalkIl file=... line=... refused call: unplaced append kind=span form=value placement=slots root= vals
```

**What it finds.** The step as the loop's first op: a `Call` of two arguments whose
callee writes its second, right before the jump on its answer. The machine is what the
call that defines it built from what is iterated (one argument: the span, the range).
No name is read. The template comes in two placements, both found by the same ops:

- *slots* - a plain body: `SetVar c, -1` (indexed), `Label`, `Call ok, tryAdvance, m,
  x`, `IfFalse ok, exit`;
- *fields* - a body the flattening made (`impl_specs/yield.md`, `async.md`), where
  every named local is a field of the state object: the machine is a field, read
  through its address each step (`FieldAddr m, self, "_sm_forN"`); the counter is a
  field (read, bumped, written back); the step fills the loop variable's field through
  a `GetField` slot that stands for it (`x` is `self->x`).

The indexed form is recognized in both, a body that always leaves has no header label,
and an `if` whose then-branch ends in the loop puts the loop's exit label past the
else-branch - all three were wrong in a first cut.

**What it proves.** The storage the span borrows, as a key: a slot (`5`), a field of one
(`5.items`), an element (`5.items.[]`), a file-level variable (`@name`). Two storages
overlap when one is a place inside the other. So `total = ...` in a flattened body
(`SetField self, "total"`) is no write of `self.xs`, and a loop over `box.items`
survives `box.other = 7`: the tree-level's root for either is the whole object, which
is the one place the op-level is deliberately *less* strict. The key is found through
the chain that bound the span - the conversion's address, a copy, a store into a field
- so a flattened body's `_sm_expr<n>` field leads back to what it borrows.

The gates, each refusal naming its op: the storage defined or written; a field of it
written; a store through an address of it; an element of its container written
(`grid[i] = v` under a loop over `grid[i]`); a call no record names; **a callee no
table places** (`IlMethod.unplaced`); a written position holding it; a closure
capturing it; an address or a handle of it kept. Element writes through the storage
itself are stable, as above.

**The callee no table places is the finding this half rests on.** The tree-level's
`bpSpanStableNode` refuses a call whose callee is in none of `bpTrustedNames`,
`bpMutatesNames` and `bpWritesNames`, and that looked like noise: an op-level reader has
each call's record, with its write mask. It is not noise. A callee in no table can
write a file-level variable that is the loop's root - the compiler's own
`sourceGenEmit` iterates `sourceGenState.requests` while its callees append to it - or
mutate a value parameter no mask names. So the record carries the fact
(`IlMethod.unplaced`, `impl_specs/linear-il.md`), and the proof refuses such a callee
whatever its operands. The machine's own step is in no table either, and is placed by
what it is: the contract at the call site.

**The ops that are the loop.** Which ops the gates read, cost the most to get right,
because a flattened body is not a plain one:

- the ops *reached forward from the header* - fall-through and the jumps that stay
  inside the loop's extent, a `return` a stop. Code the header never reaches is not
  read, though it stands between the header and the exit label (the else-branch
  above);
- together with the ops that *reach a jump back to the header* - the natural loop.

A yield is a `return`. The body's part before one is reached from the header and never
reaches the back edge; the part after it - the label the next call resumes at - reaches
the back edge and is never reached from the header inside the function; and a resume
jumps to the header from *before* it, which is the back edge itself when the yield was
the body's last statement. Either set alone left loops traced "walked" with none of
their ops proved; the plain span from header to exit label swept else-branches in.
The extent is the exit label's op, or - where the exit is threaded into an enclosing
loop's header, the loop being the last thing that loop's body does - the enclosing
loop's exit label. A loop with no op named past its header keeps its machine. A part
after a yield that only leaves the loop is in neither set, by design: nothing of the
loop runs after it.

**The two walks, traced on the same sources** (decisions paired by file and line; the
numbers and the hazards are listed under step 9 of the plan):

| | walked by both | refused by both | neither | tree-level alone | op-level alone |
| --- | --- | --- | --- | --- | --- |
| the compiler's own tree, 824 loops | 480 | 332 | 7 | 5 refused | 0 |
| the stress corpus, 195 cases | 128 | 13 | 58 | 22 refused | 1 refused |

No loop is walked on the form that the tree-level refuses for a stability reason. The
tree-level's 5 on the tree are `this.<field>` roots with a sibling call or another
field appended to - precise storages, and records that are final where the tree-level
asks its tables before the borrow fixpoint fills them. Its 22 in the corpus are
`body-empty-or-yields`: the tree-level's rewrite runs before the flattening and cannot
run on a body that yields, where the form reads the flattened loop like any other. The
op-level's one is a `suspend fun` calling one inside its loop - two names the lowering
makes up (`<f>Task`, `<f>_smResult`) that no table places yet.

**What is owed next:** the rewrite itself, under its own flag, in both placements - a
`continue`, and a resume that jumps to the header, go to the counter's step; the two
synthesized callees placed; the two walks' emission read against each other where both
walk; then the twin and the prefix go, and the decision table's yield row is re-read.

## The walk on the form: the rewrite (2026-12-18)

Status: **each loop the proof accepts is rewritten, under `--for-walk-il`.** The second
half of the plan's step 9 (`src/linear/ForWalkRewrite.kt`). The flag stands beside the
syntax's `--for-walk`, not in its place: the two are read against each other below, and
the syntax's goes in the next commit. With the flag off the emission is byte-identical
to the compiler before it.

**What a loop becomes.** The machine and its step go; what is left is the counter walk:

```text
    c = -1                      the value form's counter, a slot of the walk's
Label H
    c = c + 1                   bumped first, where the step stood
    ok = c < s.len
    IfFalse ok, E
    x = s[c]                    (the pointer form: x = s.atPtr(c))
    ... the body, as it was ...
    Goto H
Label E
```

The counter is bumped at the *top* of the header, so a `continue` - a jump to the
header label - lands before the bump, and no jump is retargeted. The test stands where
the step stood and keeps its answer's slot and its exit label, so every `break`
threaded into that label is as it was. A body that always leaves has no header: the
bump, the test, the element, the body, once. In the indexed form the counter is the
template's own (`_sm_index<n>`, set to -1 before the loop, bumped to the element's
index) and the user's index binds from it after the test, as it did. A `Range` is the
same walk with the value made where the element is read: `x = from + c`, tested
`x <= to`, the index counting iterations from 0.

**The element read.** It is the span's `get` operator with its record, as the extraction
stamps an index syntax (`ilForGetDecl`: the first `get` that is not native, is declared
an operator, and whose receiver takes the span's type, both through their aliases). The
emitter spells it through the span's pointer where the slot is typed the `Span` itself,
and the operator's call where an alias typed it: `for (ch in "abc")` iterates a
`StrView`, and a raw `[` is not a read of a `Span` in C++ (the first cut emitted
`_sm_expr1[_sm_iw]` for it, and six corpus cases did not compile). Whether the loop
binds the element's *place* is read off what the machine yields, not off a name: the
declaration's `..*T` against `..T`, with the arguments the construction bound
(`ilForYieldedNode`). A list of pointers read by value is the value form, since there
the pointer *is* the machine's own argument (`ilForYieldsPlace`). The pointer form
reads through `atPtr`, by a record built like the extraction builds one.

**A body the flattening made.** A yield is a return, and the next call resumes at a
label: at the header when the yield was the body's last statement, or inside the body.
So nothing the loop reads inside the header may live in a slot the preheader filled:

- the indexed form's counter is the template's *field* - read, bumped and written back
  at the top of the header;
- the span is read from its field at the top of the header, on every entry;
- a range is reached through the address of its field, and the address is taken again
  at the top of the header;
- the value form's counter is a slot of the walk's own, which a resume would find
  unset: the proof refuses that form in a flattened body while the loop holds a return
  (`counter: no field to keep it across the loop's yield`; 28 loops in the corpus's
  traces). A loop that completes before its yield is walked like any other.

The state object keeps the machine's field and the span's field, written once and never
read again. The slots the machine left - the machine, the address of its field, the
address of the span's field - lose their declarations.

**Three things the form taught the rewrite, each a wrong emission first.**
*The element's type is not where the step's record says.* In a plain body the step's
slot has it. In a flattened body the record says `?`, and the slot that stood for the
variable's field has none; the type pass's table has it for a generator, and for a task
nothing does - a task's state class is synthesized, and is not a declared type. What
the machine yields is the first word now, and it holds in every placement. *A type's
text can be in the table with no node behind it* - `Int`, first named by a callee's
argument type in a body that declares no `Int` - and a slot typed by that index alone
is declared `auto`: the walk's `ilForType` gives the text its first node, as the
frame's own rule has it. *The verifier's blocks were only the labels*, so the
flattened range above passed `--verify-il` and failed at run time; a block ends after
every jump and return now (`impl_specs/capability-matrix.md`).

**`stress/for-walk-form`** runs every form and the shapes around a loop. Its expected
output is by hand, and it is what the machine path prints too. The value and the indexed
form with `continue` and `break`; the pointer form, plain and indexed, writing through;
`until`, `..`, the indexed range, an empty one and one element; nested loops, an empty
list and a one-element list, loops that always break, a loop ending an `if` arm; a
generator with the loop before the yield, a yield inside an indexed loop, an indexed
range with one, the indexed pointer form with one, a `continue` before a yield, and the
value form with one inside (refused); a `suspend fun` with an indexed loop; a span
behind a pointer. On the compiler before the commit it fails on the flag, which that
compiler does not know.

**The two walks, read against each other.** The same loop from each:

```text
_sm_walk1 = simse_spanOf(&vals);       _sm_expr3 = simse_spanOf(&vals);
_sm_i1 = 0;                            _sm_iw = -1;
L3:;                                   L3:;
_sm_expr3 = _sm_walk1.len;             _sm_iw = _sm_iw + 1;
_sm_expr1 = _sm_i1 < _sm_expr3;        _sm_expr1 = _sm_iw < _sm_expr3.len;
if (!(_sm_expr1)) goto L4;             if (!(_sm_expr1)) goto L4;
_sm_expr3 = (_sm_walk1.ptr[_sm_i1]);   x = (_sm_expr3.ptr[_sm_iw]);
_sm_i1 = _sm_i1 + 1;                   total = total + x;
total = total + _sm_expr3;             goto L3;
goto L3;                               L4:;
L4:;
```

Left, the syntax's walk; right, the walk on the form. One span, one counter, the length
read in the header, the element through the span's pointer - the shape the measurement
was taken on. The new walk bumps at the top and copies no span. The three programs
written for the syntax's walk (`for-walk`, `for-walk-pointer`, `for-walk-yield`) give
their expected output under `--for-walk-il`, and `for-walk-form` gives its own under
either walk and under both.

**The numbers, on the final build.** The corpus's own programs, 196 cases: **232** loops
the walk reads - **137** rewritten (99 value and 26 indexed in a plain body, 6 value and
6 indexed in a flattened one), **30** refused (28 the counter across a yield, 2 a call
no table places), **65** not its shape, **0** kept by the rewrite. The compiler's own
sources: 836 - **489** rewritten, 335 refused (334 a call, 1 an escape), 12 not its
shape. Verified: `bun tools/stress.js` - **202/202** with the emission goldens, then
**202/202 with the syntax's walk and the verifier on**, then **202/202 with
`--for-walk-il --verify-il`**; the emission byte-identical to the landed compiler with
the walk off, on all 196 cases and on the compiler's own sources.

**What is owed next:** the switch - `--for-walk` runs this walk, the twin and the prefix
go, and the walk's cases are re-pinned (the switch is in: the next section; the prefix
went after it, `impl_specs/for.md`); then the measurement on the new form, which is
what decides whether the walk is ever a default. Left open, so it is not found twice:
the value form's counter in a flattened body would need a field of the state object to
cross a yield; and the two names a call to a `suspend fun` is spelled through
(`<f>Task`, `<f>_smResult`) are in no table, so a loop that makes one is refused.

## The switch: `--for-walk` is the walk on the form (2026-12-18)

Status: **in.** There is one walk. `--for-walk` runs the one on the form - the finding
and the proof (`src/linear/ForWalkIl.kt`) and the rewrite of what they accept
(`src/linear/ForWalkRewrite.kt`) - and `--for-walk-il`, which kept the two apart, is
gone. The tree-level walk is deleted with it: `forWalkAt`, its flag, the id helper, its
node builders and its call in `promoteForLoops`, 613 lines of `src/sema/SemaCall.kt` -
and the compiler's own C++ is 1,098 lines shorter. The helpers it shared with the span
hoist and the name simplifier stay (`semaForElementBinding`, `semaForElementSlot`,
`semaStmtInsertBefore`, `semaTraceLine`, `semaPromoRefuse`), and the ones that carried
"walk" in their name say what they do (`semaRenameNode`, `semaRenameAll`,
`semaPosAttrs`, `semaNameExpr`). `--diagnostics sema` traces no walk; `--diagnostics
walk` traces the one there is, as `forWalk ...`.

**With the flag off the emission is byte-identical** to the compiler before the switch:
the 131 corpus cases that emit, each with its own compiler arguments, and the reports of
the 71 that do not.

**The golden that moved, read.** One case carries the flag with an emission golden,
`stress/for-template`, and it moved as the sections above say it must: each of its five
walked loops is the counter walk - the counter set to -1, bumped at the top of the
header, tested against the span's length, the element through the span's pointer, a
`continue` jumping to the label before the bump - and the refused loop (the body grows
what it iterates) keeps its machine. The case's comment described the old walk's slots
and says what the walk does now; the golden was copied over by hand from what was read.

**What the reading found: the machine is still emitted.** In the same file the pointer
form's machine - `Span_iter_yieldable`, its `advance`, `tryAdvance` and `iter`, 52 lines -
stands though nothing builds it. The tree-level walk removed the call from the syntax;
the emitter's reach is a fixpoint over the syntax (`collectProgramNames`) and it runs
before the body pass, where the walk on the form is. So a machine every loop of which is
walked stays in the file - and a name reaches its whole family: `stress/task-chain` has
one loop, walked, and keeps three machines it no longer builds - `Range`'s,
`SteppedRange`'s and `Span`'s, all named `iterValues` - with their `advance`,
`tryAdvance`, `size` and `simse_lenOf`. Over the corpus's 131 cases that emit, with the
walk on: the tree-level walk stood 1,976 lines under the walk off; this one stands 189
over. The walk's own shape is a small part of that - a walked loop in the value form has
three lines where the machine had two, the counter's start, its bump and the test (the
indexed form keeps the template's own counter) - the rest is what was left behind. On the
compiler's own sources, where 335 loops are refused and keep the machine, the walk takes
1,588 lines out and puts 2,361 in. **Owed next: the emitter's reach has to see the walked
form.**

**Measured on the form** - the step's accept (`impl_specs/linear-form-plan.md`, step 9).
`bench/run.js` against the walk's twin, medium sizes, reps 3, two rounds each,
interleaved by whole runs; the tree-level walk is main's compiler at the commit before,
through the same twin. The simse column, ms:

| row | off (r1 / r2) | the tree-level walk | the walk on the form |
| --- | --- | --- | --- |
| sum (flat Int scan, value form) | 200 / 213 | 126 / 159 | 154 / 129 |
| push (a struct walk, `*p`, then an indexed scan) | 127 / 125 | 127 / 129 | 140 / 143 |
| strlist | 226 / 275 | 230 / 223 | 237 / 231 |
| records | 348 / 357 | 352 / 349 | 353 / 360 |
| words | 1081 / 1015 | 1033 / 971 | 1084 / 1136 |
| particles (struct walk, `*p`) | 405 / 495 | 393 / 386 | 393 / 409 |
| blur (no container `for`) | 263 / 272 | 254 / 294 | 280 / 257 |
| **the self-transpile** (nine triples, medians) | 6,008 | 5,857 | **5,845** |

- **The walk on the form wins where the tree-level one won.** `sum` by 23-39% (that one:
  25-37%); the self-transpile by 2.7% (that one: 2.5%) - faster than the walk off in all
  eighteen runs, nine pairs and nine triples (the pairs alone: 5,946 against 5,775).
- **It does not pay where that one paid.** Particles, the old ledger's cost (8-15%), is
  parity or better here: 405 / 495 against 393 / 409.
- **The rest is noise.** Strlist, records, words and blur move both ways, and the C++
  rows with them.
- **`push` in the table is not a cost.** Its two rounds read 140 / 143 against 127 /
  129, and were read before they were believed. The same program emitted three ways and
  built with the harness's flags, run interleaved twelve rounds at the row's size:
  **176.5 / 179 / 177 ms** (off, the tree-level walk, this walk) - parity. The row is
  the harness's noisiest: run through it alone three times, one binary gave 115, 151
  and 161. Nor is the counter's shape what a loop pays for: its two loops changed by
  hand into the tree-level walk's shape - 0 before the loop, the bump after the read -
  give 178.5, 178 and 179. (A hand probe takes the size line with it - the harness
  rewrites `// BENCH_N`; a first probe kept 1,000,000 and timed loops sixteen times
  smaller.)

**The verdict.** The ledger is the tree-level walk's or better on every row read. The
flag stayed off by default, for two reasons that were not speed: the flip was pending
the Linux twin, and while the machine was still emitted a default-on walk would make
every program bigger, not smaller. Both are owed - the reach first (the next section),
then the twin (the flip, the last section).

**What is owed next:** the span binding on the form (`ilSpanHoist`); the suspension's two
synthesized callees placed. The `_sm_for` prefix is paid (2026-12-19): the template's parts
are facts on its nodes now, and no reader decides by a name's spelling (`impl_specs/for.md`,
`impl_specs/capability-matrix.md`). The reach is paid too (2026-12-19, the next section): a
walked loop's machine is no longer emitted, and the flip waits for the Linux twin alone.

## The reach over the walked form (2026-12-19)

**What was wrong** is the switch's reading, above. The emitter's reach is a fixpoint over the
*syntax* (`collectProgramNames`) and it ran before the body pass, where the walk is: a loop
the walk rewrote still named its machine's wrap and step - `iterValues`/`iter`, then
`tryAdvance` - and a name reaches its whole family. The reach is asked again now, of the
forms (`src/codegen/CgReach.kt`), under `--for-walk` only. With the walk off nothing of it
runs: the emission is byte for byte what it was, on the 134 corpus cases that emit, on the
reports of the 73 that do not, and on the compiler's own sources.

**The plan.** Before anything depends on the reach - before the types are decided - the
program's ordinary definitions are written once, into a capture. `Sections` keeps every
write a definition makes: its text, and what it writes to a named section - a closure's
class - kept with the section's name, in the order made (`impl_specs/generators.md`,
"`Sections`"). The bodies pass performs them where the definition stands (`replayPlanned`),
so the file is the one it was. That the plan is byte-neutral was measured first on its own,
before the reach was touched: the plan made unconditionally, the 207 corpus files identical
with the walk off and on, and the compiler's own sources both ways. The plan as it stands,
before the types, shows in the read below - with the walk on, no file gained a line. What is
planned is a program function with a body that takes `emitFunction`'s ordinary definition
path (`planTakesDefinitionPath`) - not a native's, a union's generated member, a destructor,
a task, a machine's factory, a bodyless declaration, or a prelude body. In the compiler's own
sources, 1,922 of 2,164.

**What the forms still call.** While the plan runs, every call the planned forms' IL still
makes is counted by callee (`ilCountUnitCallsTo`), after the last pass - the for-walk
included.

**What the syntax calls.** The first reach counts, by name, the two calls that are a `for`
template's own: the machine's wrap, which is its declaration's initializer, and the step,
whose callee is stamped (`ForTemplate`). Every other call is counted apart
(`collectNames`), and the same two are counted over each planned declaration
(`cgCountForTemplates`). A call of the *source's* - `spanOf(xs)`, `0 until n` - is not the
template's: the walk evaluates the source as the machine did, and keeps its calls.

**The second collection** (`reachAfterWalk`). A template's name is *gone* when three counts
come to nothing together: its wraps and steps outside the planned declarations, its calls in
the planned forms, and its other calls. If no name is gone, nothing is touched. Otherwise the
reach is collected from the syntax again, with a gone name's template calls left out and no
literal pooled (the string table was written from the first collection), seeded by what the
forms' IL calls; then what had joined the reach after the first collection is put back - the
concat trio's scan and the coloring run once, and what the planned emission reached is the
program's own. The types are collected again with the names, so a machine's class goes with
its functions.

**Read on the corpus** - the 134 cases that emit, each with its own arguments, the walk on;
main's compiler at `4983e84` against this one.

- *With the walk on, 21 files are smaller and none is larger*: no file gained a line. The
  walk-off total is 222,771 lines; the walk on by main's compiler stood 222,960, 189 over;
  it stands 221,037 now, 1,734 under.
- `stress/task-chain`, one loop, walked: 1,552 to 1,372. Its three machines - `Range`'s,
  `SteppedRange`'s and `Span`'s, all named `iterValues` - go with their `advance`,
  `tryAdvance`, `size` and `simse_lenOf`. (`Range` the type stays there, the program naming
  it; in `escape-viral` and `borrow-mutates-sort`, where only the machines named it, the
  type goes with them.)
- `stress/for-template`: 1,549 to 1,497. The pointer form's machine goes - the class, its
  `advance`, `tryAdvance` and `iter` - every pointer-form loop being walked. The refused
  loop keeps `iterValues`, and with the name `Range`'s machine and the `advance` and
  `tryAdvance` of it. One golden moved, this case's: two hunks, both deletions, read and
  copied over by hand.
- *The compiler's own sources are identical both ways.* Nothing is gone there: every wrap
  and step stands in a planned declaration, and the loops the walk refuses keep all three
  names - the forms still build 83 machines under `iterValues` and 261 under `iter`, and
  call `tryAdvance` 346 times.

**What stays, and why.**

- *A refused loop kept the whole family.* The rule was by name. `for-template`'s refused
  loop builds `Span_iterValues_yieldable`, so `iterValues` stayed reached, and reached
  every `iterValues` whose receiver's type is named - `Range`'s too - with the `advance`
  and `tryAdvance` of the name. The receiver half of `reachesPreludeBody` still told a
  machine no type names any more: the pointer form's `tryAdvance` went though the name
  `tryAdvance` stayed. *Paid by the next section:* a wrap is reached per machine.
- *What is not planned keeps its machines*: a prelude body's own loops, a file-level
  initializer's (written after the plan), a destructor's, a task's. Their wraps and steps
  count as outside the plan - and the walk does rewrite those loops where it can, in the
  bodies pass, so their forms build less than their syntax says. *Owed:* the same plan for
  them.
- *The walk's own callee.* The pointer form spells `atPtr(...)`, which no syntax names; it
  was reached only through the machine's `advance`. That is why what the forms call is a
  seed of the second collection. On the corpus it changed nothing: the first reading without
  it took `atPtr` out of `for-template` with the machine, and the seed put it back; the
  trace that names a seed nothing else reached (`--diagnostics codegen`) printed no line
  over the corpus.
- *The profiler.* Under the walk the program's definitions are written before the
  prototypes, the initializers and the prelude bodies, so the profiler's indices - given at
  first emission - follow that order; its names table is written from the same list, so a
  `--profile` build is consistent with itself. No corpus case builds with the profiler; a
  probe with a walked loop, a captured lambda and a file-level initializer did, both ways.
- *Two errors in one program* may be reported the other way round under the walk: the
  definitions are written before the types and the initializers now.
- *`--diagnostics time`* banks the plan under the bodies, where the work would have been.

**The trace.** `--diagnostics codegen` prints one line per template's name - `for-walk:
'iterValues' - 0 outside the plan, 1 in the planned forms, 0 other - kept` - and the second
collection's size; `--diagnostics walk` prints each planned body that still calls a
template's name.

**Measured.** The self-transpile is at parity, in nine alternating pairs each way, main's
compiler first in a pair: with the walk off, minimum 3,853 ms against 3,699 and median
3,961 against 3,879; with the walk on - the plan writing 1,922 of the compiler's 2,164
definitions into captures, and no name gone - minimum 3,813 against 3,797 and median 4,016
against 3,965.

**Owed next:** the plan for the prelude bodies' and the initializers' own loops; then the
flip, with the Linux twin. The family rule is paid (the next section).

## The wrap per machine (2026-12-19)

**What stayed too long.** The reach above keeps a template's name while anything makes it,
and a name reached its whole family: `for-template`'s refused loop builds
`Span_iterValues_yieldable`, and kept `Range`'s machine with it - the class, its `advance`,
`tryAdvance` and the factory - though no loop builds one.

**The rule.** A machine's wrap is reached per machine when the forms say exactly which: every
wrap call of the name stood in a planned declaration, and nothing else calls the name. The
IL counter reads then, off each wrap call the planned forms still make, the type of the
call's destination - the machine built - and its class joins `cgReachMachines`. In the
second collection `reachesPreludeBody` answers for such a wrap by the machine: a wrap's
prelude body is reached only when the class it lowers to (`yieldClassName`) is one of those.
One call outside the plan, or one that is not a wrap's, keeps the name's rule as it was. A
step (`tryAdvance`) is not a wrap; it was already kept by its receiver, a machine no type
names any more being out.

**Read on the corpus** - main's compiler at `6c0aad0` against this one, the walk on; with
the walk off, byte-identical everywhere: the 134 corpus cases that emit, the reports of the
73 that do not, and the compiler's own sources.

- *With the walk on, 8 files are smaller and none is larger*: by 43 to 103 lines. Over the
  134 cases the walk stands at 220,487 lines against 222,771 with it off - 2,284 under,
  where the reach alone stood 1,734 under.
- `stress/for-template`: 1,497 to 1,454. `Range`'s machine goes; the refused loop's own
  stays. The golden moved again, two hunks of deletions, read and copied over by hand.
- *The compiler's own sources, with the walk on:* 123,896 to 123,789. `Range`'s and
  `SteppedRange`'s machines go; the forms build `Span`'s two and one of the program's own
  (`where`'s).

**Measured.** The self-transpile is at parity, in nine alternating pairs each way: with the
walk off, minimum 3,930 ms against 3,847 and median 3,973 against 3,878; with the walk on,
3,959 against 3,947 and 4,035 against 4,027.

**What stays, by rule:** a wrap with one call outside the plan keeps its family, and the
loops of what is not planned - prelude bodies, file-level initializers, destructors, tasks -
keep their machines. *Owed next:* that plan; the flip, with the Linux twin.

## The index nothing reads (2026-12-19)

**What was wrong** - under `--for-walk` only, since the second commit's second half. In a
flattened body the rewrite found the index binding by its offset: the two ops after the
write-back, `bindAt = stepAt + 6`, and put the element after them. The finding makes the
indexed form there by the counter alone - the template's field, read, bumped and written
back - which stands whether or not the syntax's index is read; and the flattening leaves no
binding to an index nothing reads. So the element went wherever the fifth op after the step
stood:

- after the body's first read of the loop variable, a step late - a task summing `1 2 3` and
  adding `1` answered `4` for `7`, a generator `0 1 2` for `1 2 3`; `--verify-il` says
  nothing there, its finding being of slots;
- past an inner loop's label, which a resume jumps to: a read of the walk's slots after the
  return had dropped them - a generator with a `while` in its body crashed, and this one the
  verifier names (`'_sm_sw' is read where no write reaches it on every path`).

Found while placing the suspension's callees (owed in this step), which lets the walk into
loops a suspension stands in: neither shape needs one.

**The rule.** The binding is asked for by what it is (`ilForBindAt`): the counter's field
read into a slot again and stored on into a field of the same object, the two ops right
after the write-back. Found, the element follows it, as before. Not found, the element
follows the test itself - nothing of the body stands before it, and the loop variable's
field is written as the step wrote it, before anything reads it. A plain body does not
change: its counter is found through its binding (`ilForCounter`), so a loop whose index
nothing reads is the value form there, with the walk's own counter - three lines more, and
right.

**Read on the corpus** - main's compiler at `8f9eb98` against this one: with the walk off,
byte-identical everywhere - the 134 corpus cases that emit, the reports of the 73 that do
not, and the compiler's own sources; with the walk on, no case moved: no corpus case has a
flattened loop whose index nothing reads but the new one.

**The case, `stress/for-walk-index`:** a generator with a `while` in its body and the yield
inside it; a generator over a range; one with the index read, the element after the binding,
as before; a plain body, the value form; a task reading the variable first; a task with an
inner loop. Each expectation by hand. On the compiler before, it fails at the verifier's two
findings.

**Owed:** a verifier finding for a field read before its write on a resume's path.

**Measured.** The self-transpile is at parity, in nine alternating pairs each way: with the
walk off, minimum 3,903 ms against 4,040 and median 3,959 against 4,104; with it on, 3,946
against 4,076 and 4,009 against 4,139.

## The suspension's callees (2026-12-19)

**What was wrong.** The task lowering spells a suspending call as `<f>Task(args)`, then
`tasksSuspendAt(handle, at)`, a `return`, a resume label and `<f>_smResult(handle)`, and
`tasksFinish` and `tasksReleaseHandle` beside them (`Task.kt`, `rtl/tasks.kt`). None of the
names is a declaration's and none is in the borrow fixpoint's tables, every call's IL record
said `unplaced`, and the proof refused each loop a suspension stood in - `call: unplaced
oneTask`.

**The rule** (`src/linear/TaskCallees.kt`). They are placed where they are made, in a table
by name (`tskCalleeWrites`), which the proof reads for a record that says `unplaced`
(`ilForOpRefusal`). The factory is placed as its callee is, by the three tables a call's
record reads and in their order (`ilCallUnplaced`, `ilWritesOf`): the mask the fixpoint
proved of `f`, nothing for a callee proved to write nothing, the receiver for one marked
`mutates`. It runs `f`'s body with the arguments as the borrow rewrite left them, so what it
writes is what `f` writes. A callee no table places leaves the factory unplaced, as the
tables leave its own call, and the proof refuses the loop as before. The result reader takes
the handle by value and writes nothing. A protocol call writes a task - the one it is handed
through its handle, position 0, or the current one - and the run loop's own state; nothing
of the program's. The calls' records are as they were: the emitter spelled these calls by
them before the table existed, and what they write is the proof's question alone.

**A loop with a suspension in it now** is walked or refused as the same call would be
without `suspend`. Walked: a callee taking nothing, one reading the walked list through a
pointer, one suspending itself, one taking the index by value. Refused: a callee writing an
element of the walked list (`setFirstTask writes a position holding it`); a callee the
fixpoint could not place - one whose body only calls a mutator - and, with it, a callee that
only calls that one (`unplaced`). The value form keeps its machine: its counter would be a
slot of the walk's own, which the suspension's `return` drops.

**Why a walked step is right across the resume.** What a resume needs is in fields - the
template's counter, the span, the loop variable - and the header re-reads the span from its
field on every entry; a resume jumps to the header, so nothing it reads is missing. The
first probe of this found the unread index (the section before): the element stood inside an
inner loop, past the label a resume jumps to. A `continue`, a `break` and a `return` around a
resume were probed each on its own, with an inner loop, two suspensions in an iteration and
a source that suspends.

**The case, `stress/for-walk-suspend`:** seven steps walked - the callee taking nothing, one
reading the walked list, an inner `while` with the suspension inside it, `break`,
`continue` and `return` around a resume, two suspensions in an iteration with the index
passed on - and two refused, with their machines. Its golden is the emission: the answers
are the machine form's, which is the point. It fails on the compiler before, at the first
walked step's first line.

**Read on the corpus** - main's compiler at `8616dcc` against this one. With the walk off,
byte-identical everywhere: the 136 corpus cases that emit, the reports of the 73 that do
not, and the compiler's own sources. With the walk on, one case moved, the new one (2,822
to 2,823 lines, +49 -48), and none other: the corpus's suspending loops are the value form's
in flattened bodies - `yield-for:118` and `:127` - refused before by the unplaced callee and
now by the counter's rule, so their files are as they were. Over the 136 cases the walk
stands at 225,593 lines against 227,872 with it off.

**A callee in no table, placed by its body (2026-12-22).** The last refusal above - a callee the
fixpoint could not place, one whose body only calls a mutator - said less than the proof could,
since the factory runs `f`'s body with the arguments as the rewrite left them: what the body's
calls write is what it writes. `bpBodyWritesOf` (`src/parser/BorrowParams.kt`) derives that one
level deep from the facts the fixpoint last weighed: every call of the body placed by the same
three tables, each written position mapped through the slot the fixpoint's classification recorded
for the call, nothing for a trusted callee, the receiver for a `mutates` mark. It refuses unless
every declaration of the name has a fact (a native has none), nothing writes through what the body
cannot attribute (`hasWrite` - a file-level `var` is one), and no call is opaque or unplaced:
there the proof's refusal stands. The fixpoint could not answer it itself: its signatures grow
only from `bpWritesNames`, where a mark lands through the author's seeds, so a name one of whose
declarations it refused drops out of the table whole. `tskPlaceFactory` asks here before it leaves
a factory unplaced. `stress/for-walk-suspend-callee` pins it: its own recursive `sort` shares the
prelude's mutates-marked name, so `shrink` is the shape the record names - no table carries it and
every call in its body is placed. The loop handing the callee another list is walked (before:
`call: unplaced shrinkTask`), the loop handing it the walked list is refused for exactly what the
factory writes (`call: shrinkTask writes a position holding it`), a callee writing a file-level
`var` stays unplaced, and so does one a level above a refused callee. Both compilers print the
same answers: the proof's precision moved, the behavior did not.

**What keeps a prelude machine in the file with the walk on** - 24 of the 209 cases, by
three reasons, each read off the walk's trace (`--diagnostics walk`), the reach's
(`--diagnostics codegen`) and the emitted file:

- *A loop the proof refuses* - 45 loops in 14 cases. 27 are the value form in a flattened
  body, `counter: no field to keep it across the loop's yield` (`yield-for` 12,
  `yield-span` 8, `task-machine` 4, `for-walk-form` 2, `for-walk-suspend` 1); 16 call a
  callee no table places - `shr`, `layoutNode`, `moveNode`, `xmlMapElement`, and `f`, a
  function value, which is `forEach`'s own loop; 2 call a callee that writes the storage.
- *A loop not of the walk's shape* - 68 in 8 cases: a stepped range (`0 until 10 step 2`,
  `1..9 step 3`), `downTo`, a string's.
- *A loop outside the plan* - 116 wraps in 15 cases, of three kinds. The prelude's own
  bodies: `resourcesGet` and `resourcesHas` are walked and keep `Span_iterValues_yieldable`
  in every case that reaches them, their wraps counting outside - `resources` and
  `resources-binary` 8 each, `resources-compileonly` 4, `strings` 3, every loop in them
  walked; `forEach`'s loop is refused, by its callee. A generator's (`for-walk-form` 9,
  `yield-span` 6, `for-walk-index` 3) and a task's (`for-walk-form` and `for-walk-suspend`
  10 each, `for-walk-index` 5): walked where the proof accepts them, and the machine's class
  is written with the prototype all the same.

**Owed next:** the prelude bodies' plan first - the smallest of the three, and every program
that reaches the resource table pays for it now; then a generator's and a task's. The value
form's counter a field in a flattened body. A verifier finding for a field read before its
write on a resume's path.

**Measured.** The self-transpile is at parity, in nine alternating pairs each way: with the
walk off, minimum 3,705 ms against 3,852 and median 3,892 against 4,037; with it on, 4,038
against 4,185 and 4,101 against 4,223.

## The prelude bodies (2026-12-19)

**What stayed too long.** The plan left prelude bodies out, and the survey with the
suspension's callees showed what it cost: the resource table is read by `resourcesGet` and
`resourcesHas`, each a loop over the entries, and both are walked - yet every program that
reaches them kept `Span_iterValues_yieldable` with its `advance`, `tryAdvance` and factory,
their wraps counting outside the plan. The prelude has four loops: these two, `forEach`'s
and `toLower`'s.

**Two things stood in the way, and the first alone changed nothing.**

- *The refusal.* A prelude body was never planned (`planTakesDefinitionPath`). It is now, as
  the bodies pass emits it: only where the program reaches it (`reachesPreludeBody`), which
  is asked again there - a body the second collection leaves unreached is not replayed.
- *The unit.* With that alone `resources` still read `8 outside the plan` where the plan
  counted two. The first collection returns to every reached prelude body on each round of
  its closure - the rounds are for the names - and the template-call counters are not reset
  per round: a prelude loop counted once per round, four there, against the plan's one per
  declaration. A body's template calls are counted on the round that first reaches it now
  (`cgReachHoldCount`); its names are still collected on every round.

**Read on the corpus** - main's compiler at `5b6100a` against this one. With the walk off,
byte-identical everywhere: the 137 corpus cases that emit, the reports of the 73 that do
not, and the compiler's own sources. With the walk on, six files are smaller and none is
larger. Five lose the whole of `Span_iterValues_yieldable` - the class, `advance`,
`tryAdvance`, the prototype and the factory, 52 lines: `resources`, `resources-binary`,
`resources-compileonly`, `strings` and the new case. `escape-callable` loses 107 lines:
`Range`'s and `SteppedRange`'s machines, whose prelude loops are walked now that they stand
in the plan; `Span`'s stays there, kept by `forEach`'s loop, refused. Over the 137 cases the
walk stands at 226,664 lines against 229,361 with it off - 367 under where it stood. The
compiler's own sources are identical both ways: their refused loops keep every name.

*The seeds.* 149 cases are planned now, and in 36 the second collection is seeded with
`bitWidth64` - a `data fun` the planned prelude forms call and the first collection had not
named; the emitter spells it inline, and no file changed for it.

**The case, `stress/for-walk-prelude`:** two resources, read and tested, and a loop of
program's own over two keys; the golden is the emission, with no machine in it. It fails on
the compiler before at the machine's class.

**Owed next:** a generator's and a task's, whose state class still declares the machine's
field, typed by the machine.

**Measured.** The self-transpile is at parity, in nine alternating pairs each way: with the
walk off, minimum 3,878 ms against 3,989 and median 3,902 against 4,032; with it on, 3,946
against 4,101 and 4,008 against 4,149.

## A field read before its write on a resume's path (2026-12-19)

**What was owed** by "The index nothing reads". The verifier's finding is of slots
(`src/linear/VerifyIl.kt`), and a body the flattening made keeps its named locals in
*fields* of its state object. The rewrite wrote the loop variable's field a step late -
after the body's first read of it - and a generator answered `0 1 2` for `1 2 3` with
nothing said: a `GetField` read before a `SetField` is no finding of a slot.

**Why a field is not tracked as a slot is.** The first walked loop would report. The rewrite
reads the span from its field at the top of the header, on every entry, and a resumption
enters there from the entry's dispatch: on that path no write of the field reaches the read,
though the preheader that wrote it ran - in the call before the yield. A slot is gone after
the return, which is why its path ends there; a field is not, and what the path to the yield
wrote is what the resumption starts from.

**The rule.**

- *The dispatcher is read off the ops* (`ilVerifyDispatch`). After the hoisted storage - the
  `Declare` ops, which a jump may not cross - a chain of tests of one field of one slot:
  `GetField b, O, F`, `BinaryOp e, "==", b, <literal>`, `IfTrue e, L`, two at least, the
  end's and the first resumption's - the one shape both lowerings make
  (`LinearFormMachine.kt`, `Task.kt`). A plain body's `if (o.f == 1)` stands alone - its label follows its jump, or
  its branch's ops do, so a second test's read cannot - and a task with nothing to suspend
  has the one test and nothing to resume. No name is read, and the label a test jumps to is
  wherever the lowering left it: a loop's own header, a trampoline threaded away.
- *Where the chain is, the state object's fields are storages after the slots*
  (`IlVerifyFields`): each field the body reads or writes on that slot, and for each slot the
  field it *stands for* - made by one op alone, and from the field: an untyped slot a
  `GetField` filled, which cannot hold a copy and is spelled the field's own place where it
  is used (`&self->x` at the step), or the address a `FieldAddr` took.
- *At a join the two read different edges.* A slot's are every edge's. A field's leave the
  dispatcher's jumps out, and take each return's edge to the label its own literal resumes
  at (`ilVerifyResumes`): the literal the op before the return ends with - the branch a yield
  stores, the number a suspension hands the runtime. A return that ends with no tested
  literal, a task's completion, resumes nowhere.
- *What reads and what defines.* A `SetField` defines. A `GetField` reads, unless its slot
  stands for the field: then the read is wherever that slot is read, and the write wherever a
  callee fills it, at a position its record says it writes, or a store goes through its
  address. A `FieldAddr` reads nothing.

The finding is the slots' - a read no write reaches on every path, against the form's own as
extracted, a pass named for the one it adds:

    verify-il: 'ns1_usedIndex_yieldable::advance' line 41: 'self.x' is read where no write
    reaches it on every path - first after the for-walk

**Seen catching it.** The seventh commit's bug built again, in a probe compiler - in a
flattened body the element follows one op later than it should, after the test or the index
binding - and run with the walk and the verifier on:

| Case | The verifier before | Now |
| --- | --- | --- |
| `for-walk-index` | nothing | 2: `self.v` in `rangeUnread`, `self.x` in `usedIndex` |
| `for-walk-form` | 1, a slot's - `_sm_x_3`, the crash shape | 4: that one, and `self.v` in three generators |
| `for-walk-suspend` | nothing | nothing: the probe's one-op delay lands before the body's read there |

**Read on the corpus** - main's compiler at `7109ff3` against this one. The emission does not
move: the analysis runs under `--verify-il` alone and rewrites no op. With the walk off the
137 corpus cases that emit and the reports of the 73 that do not are byte-identical, and so
are the compiler's own sources; with the walk on no case moves, and the walk stands where it
did, 226,664 lines against 229,361. `--verify-il` reports nothing over the corpus with the
walk off and with it on - 210/210 each - nor over the compiler's own sources, either way.

**What a flattened body carries of its own** - the form's findings, which no pass is blamed
for. 148 bodies of the corpus read a dispatch (93 of them distinct), and carry 506 findings
among their fields - 337 the dispatch's own reads of `branch`, 98 an extension's receiver
field, the rest a parameter's - beside 203 of slots. In every generator each return resumes
(the yield's, and a `return`'s to the end); in every task as many resume as it has
suspensions - one fewer than its tests - and the rest end the path.

**The trace.** `--diagnostics il` prints one line per such body, beside its findings:
`verify-il: 'ns1_usedIndex_yieldable::advance' keeps 7 field(s) in its state object; 2
test(s) dispatch, 2 return(s) resume, 0 end the path`.

**Not asked.** A field of any object but the state one - a `box.parts` reached through a
pointer field is not a storage here - and a callee that reads a field through an address it
is handed at a position its record does not mark as written.

**Measured.** The analysis runs under the flag alone. The self-transpile is at parity, in
nine alternating pairs each way, main's compiler first in a pair: with the walk off, minimum
3,916 ms against 4,024 and median 3,963 against 4,105; with it on, 4,053 against 4,163 and
4,100 against 4,250. Under `--verify-il`, in seven pairs each way - where the 13 flattened
bodies of the compiler's own sources are read - 4,055 against 4,030 and 4,109 against 4,197
with the walk off, 4,182 against 4,338 and 4,246 against 4,354 with it on.

**Owed next:** a generator's and a task's plan, whose state class still declares the
machine's field - the piece this guards, working where that bug lived; the value form's
counter a field in a flattened body; the span binding as `ilSpanHoist`, its stability proof a
dataflow.

## The seed is a name the first collection had (2026-12-19)

**What was wrong** - under `--for-walk` only, and invisible until the next piece's
experiment. The second collection (`reachAfterWalk`, `src/codegen/CgReach.kt`) was seeded
with every name the planned forms' IL calls. A form planned calls `size` and `simse_lenOf`
too, which the emitter spells inline where they stand: seeded, their prelude bodies were
reached and emitted, and nothing in the file calls them - `task-chain` gained 21 lines once
a task's body stood in the plan. And in 36 cases the seed was `bitWidth64` ("The prelude
bodies"), harmless only because its body is spelled inline as well.

**The rule.** The seed is for a name the first collection had and the second would lose: one
that only a gone machine's body reached - `atPtr`, through the machine's `advance`. So a name
is seeded when a declaration answers it *and the first collection had it*
(`cgReachAfterNames`); what joined after the first collection is put back, as before. A name
the forms call that the program never reached is not the program's.

**Read on the corpus** - main's compiler at `e32b54e` against this one: byte-identical
everywhere. With the walk off, the 137 corpus cases that emit, the reports of the 73 that do
not, and the compiler's own sources; with it on, no case moves, and the walk stands where it
did - 226,664 lines against 229,361. The seed is 19 names in `for-template` and 16 in
`resources`, where `bitWidth64` was seeded before.

**The trace.** The second collection's line counts them: `for-walk: the reach again without
1 name(s), 1 wrap(s) per machine, 19 seed(s): 73 name(s), 42 type(s)`. The line that named a
seed nothing else reached is gone - none is possible now.

**Measured.** The self-transpile is at parity, in nine alternating pairs each way, main's
compiler first in a pair: with the walk off, minimum 3,859 ms against 3,963 and median 3,927
against 3,992; with it on, 4,030 against 4,086 and 4,087 against 4,141.

**Owed next:** a generator's and a task's bodies in the plan, the piece this was the second
of its three things.

## A generator's and a task's bodies in the plan (2026-12-19)

**What was wrong.** The plan took a program's ordinary definitions and its reached prelude
bodies, and not the flattened: `planTakesDefinitionPath` refused a suspending function and a
yielding one. Their loops were walked in the bodies pass all the same, but their wraps
counted outside the plan, so the machine's name stayed reached and its class was written -
and the state object kept, typed by that class, the field the template's machine went into.
`for-walk-index` and `task-spawn-copy` each kept a whole `Span_iterValues_yieldable` for
that reason alone, after every loop in them was walked.

**The experiment first** - the two refusals deleted and nothing else, on `3031bec`: the five
cases shrank by 51 to 103 lines, and with the walk forced over the corpus 26 of 210 did not
compile. Three things stood in the way.

**1. A generator's machine is not the plan's to write.** `emitYieldable` writes a machine
once, on whichever call first meets it, under `emittedYieldables`. The plan's call came
first, with the bodies pass's flag: the class went into the capture and was replayed in the
bodies section, after every function before it - `collections` ' `main` declared a local of
a class written 1,300 lines later - and `for-template`'s golden moved. *The rule* is the
task path's, where the struct is the prototype pass's, computed again there. In the plan
(`Sections.dry`) the machine writes nothing - its class, its methods, its closures' classes
- and marks nothing: `emittedYieldables` stays unset and the dry closures are not marked, so
the prototype pass writes the class where it did and the bodies pass replays the factory
alone. What the plan wanted of the machine is found before the spelling: `emitBodyAt`
returns after the for-walk and the IL counter. A task was right already, `emitTask` writing
its struct on the prototype pass only.

**2. The seed** is the previous section's, and was not the whole of it. With a name seeded
only when the first collection had it, `task-chain` still gained its 21 lines: the caller of
`size` and `simse_lenOf` was `Span_iterValues_yieldable::advance`, the prelude generator
`iterValues`'s own machine - planned, because the first collection reached the wrap, and
its calls seeded, because the first collection had them by the machine's route. Every loop
in `task-chain` walked, the wrap was gone and the machine never written, but its callees'
bodies were. *A prelude generator is not planned:* its body is a machine, written where the
program reaches it, and a machine no form builds would reach its callees from a body that is
not in the file. The program's own generators are always emitted, so theirs count.

**3. The state class declared the machine's field.** A task's struct and a generator's class
hold the template's machine in a field, typed by the machine's class, and the walk left the
field unused - `Span_iterValues_yieldable<Int> _sm_f3{};` in eight of `for-walk-suspend`'s
tasks, a class gone from the file. *The rule:* the rewrite records the field it leaves dead
(`ilForWalkDeadFields`, keyed by the class and the field, the class being the IL symbol's
head), and the prototype pass, which stands after the plan, leaves it out of the class it
writes - a task's struct, a machine's class - and out of what waits for a machine. The class
is registered whole still: the methods' extraction reads the store the rewrite then takes
out.

**Read on the corpus** - main's compiler at `d65613b` against this one, the corpus 211 cases
with the new one. *With the walk off, byte-identical everywhere*: the 138 cases that emit,
each with its own arguments, the reports of the 73 that do not, and the compiler's own
sources. *With it on, six files are smaller and none larger*, every change a deletion - 477
lines:

| Case | Lines | What went |
| --- | --- | --- |
| `task-spawn-copy` | 1,859 to 1,755 | the whole machine, 104 lines, and its field |
| `for-walk-index` | 2,283 to 2,183 | the whole machine, 100 |
| `for-walk-plan`, new | 2,163 to 2,064 | two machines, 99: `Range`'s and `Span`'s |
| `for-walk-form` | 3,577 to 3,516 | 61 |
| `for-walk-suspend` | 2,823 to 2,764 | `Range`'s machine, the `Range` type and eight fields: 59 |
| `yield-for` | 3,115 to 3,061 | 54 |

Over the 138 cases the walk stands at 228,350 lines against 231,522 with it off - 3,172
under, where it stood 2,695 under. The compiler's own sources are identical both ways, its
tasks and generators keeping their refused loops. `for-template`'s and `for-walk-prelude`'s
goldens, which the experiment moved, stand still.

**The case, `stress/for-walk-plan`:** a generator in the indexed form with the yield in the
loop, a generator over a range, a task with the suspension after its loop and one with it
inside; each expectation by hand. Its golden is the emission, with no machine in it - no
`Span_iterValues_yieldable`, no `Range_iterValues_yieldable`, with their `advance`,
`tryAdvance` and factories - and it fails on the compiler before at `Range`'s machine. One
golden moved, `for-walk-suspend`'s: 59 deletions, read hunk by hunk - `Range` forward and
whole, nothing naming it once its machine is gone; `Range_iterValues_yieldable`, the class
with `advance`, `tryAdvance` and the prototype; the eight tasks' `_sm_f3`; the factory.

**What keeps a prelude machine now** - 17 of the 211 cases. By the walk's trace, each loop
of a file and line counted once: 332 read, 188 walked, 97 another machine's, 47 refused.

| Reason | Loops | Cases |
| --- | --- | --- |
| The value form in a flattened body, a return in the loop - `counter: no field to keep it across the loop's yield` | 29, 27 of them in cases that emit | `yield-for` 12, `yield-span` 8, `task-machine` 4, `for-walk-form` 2, `for-walk-suspend` 1 |
| A callee no table places - `f`, a function value; `layoutNode`, `moveNode`, `xmlMapElement`; `shr` | 16 in 10 | `escape-callable`, `generic-callable`, `trailing-lambda`, `linq`, `yieldable-receiver`; `minui-dispatch`, `minui-layout`, `minui-xml`; `gzip`, `zip` |
| Not of the walk's shape - a stepped range, a machine's own iteration | 97 | `ranges`; beside the others in `linq`, `yieldable-receiver`, `yield-for`, `yield-span`, `task-machine`, `for-walk-form` |
| A callee writing the walked storage | 2 | `for-template` (`append`), `for-walk-suspend` (`setFirstTask`) |

No wrap stands outside the plan any more.

**Measured.** The self-transpile is at parity, in nine alternating pairs each way, main's
compiler first in a pair: with the walk off, minimum 3,967 ms against 4,019 and median 4,026
against 4,097; with it on, minimum 8,153 ms against 8,146 and median 8,407 against 8,591.
That series ran with the machine at about half its speed - a self-transpile of 8.5 s where
the walk-off series took 4.1, its cause not found - both compilers of a pair alike, so the
pair compares.

**Owed next:** the value form's counter a field in a flattened body, which this unlocks - 29
loops; the callees no table places; the span binding as `ilSpanHoist`, its stability proof a
dataflow; then the flip, with the Linux twin.
## The value form's counter is a field in a flattened body (2026-12-19)

**What was wrong.** A flattened body - a task's `run`, a generator's `advance` - keeps what
must cross a yield in fields of its state object, and the walk's counter in the value form
is a slot of its own, `_sm_iw`: a return in the loop drops it. `ilForRefusal` refused every
such loop, `counter: no field to keep it across the loop's yield`, and the machine stayed -
`Span_iterValues_yieldable`, `Range_iterValues_yieldable` - in `yield-for`, `yield-span`,
`task-machine`, `for-walk-form` and `for-walk-suspend`. The twelfth commit's table counted
29; three of them were a loop over a machine of its own (`for (v in inner(xs))`), refused by
the counter first and not of the walk's shape either way. Twenty-six.

**The probe first** - the refusal deleted and nothing else, on `yield-for`: with
`--verify-il` eleven findings,
`'_sm_iw' is read where no write reaches it on every path - first after the for-walk`, in
each generator's `advance` and each task's `run`; without it, a program that compiles and
never ends.

**The rule.** Where a flattened body's value-form loop holds a return, the counter is kept
in the field the loop's machine went into - the field the walk leaves dead, under the same
key. `IlForSlots` takes `counterObject` and `counterField`; `ilForEmitHeaderTop` reads the
field before the bump and writes it back after, on every entry, as the indexed form does
with the template's own; the init stores -1 there where the machine was built. A loop
without a return keeps its slot.

**Who says the field is there.** The state class is the prototype pass's: a generator's
before its methods are walked again, a task's before the bodies pass replays `run()`. So the
record is the plan's (`ilForWalkCounterFields`), the plan being the first walk over a body:
it is open from `ilForWalkPlanBegin` to `ilForWalkPlanEnd`, a walk records what it needs
while it is open, and after it finds the field recorded or keeps the refusal. A body the
plan does not take - a prelude generator's - is refused as before. The prototype pass writes
the field an `Int` where it skips a dead one (`Emitter.cgWalkedCounterField`): to the
extraction it is the machine's class, whose store the rewrite takes out; in the file, a
counter.

**Read on the corpus** - main's compiler at `2b7a2ed` against this one, the corpus 212 cases
with the new one. *With the walk off, byte-identical everywhere*: the 139 cases that emit,
the reports of the 73 that do not, and the compiler's own sources. *With it on, five files
move and no other*:

| Case | Lines | Machine classes |
| --- | --- | --- |
| `yield-for` | 3,061 to 3,020 | 13 to 11 |
| `yield-span` | 2,218 to 2,169 | 12 to 10 |
| `task-machine` | 3,178 to 3,135 | 13 to 12 |
| `for-walk-form` | 3,516 to 3,432 | 10 to 8 |
| `for-walk-suspend` | 2,764 to 2,768 | 1 to 1 |

A program's own generators are machines too, and stay; `for-walk-suspend`'s last one is its
loop that calls `setFirstTask`, refused for that. Over the 139 cases of the ledger the walk
stands at 230,503 lines against 233,945 with it off - 3,442 under, where it stood 3,172
under. By the walk's trace, over the 211 cases before its own, 332 loops are read: 214
walked, 100 another machine's, 18 refused - 16 a callee no table places, 2 a callee writing
the storage. No loop is refused for its counter. 13 of the 212 cases keep a prelude machine,
from 17.

**The case, `stress/for-walk-counter`:** a generator over a list, one over a range and a
generic one, each `for (x in xs) yield f(x)`; one with two loops and one with a loop in a
loop, each with its yield; a task with its suspension inside the loop. Each expectation is
by hand, with a count beside each sum - a counter that came back wrong after a resume
repeats or skips a value. Its golden is the emission, no machine in it; on the compiler
before it carries `Span_iterValues_yieldable` and `Range_iterValues_yieldable`. One golden
moved, `for-walk-suspend`'s, one hunk: the field `Int _sm_f3{}` where the machine's class
stood, the counter's -1 stored into it, the header's read, bump and write-back.

**Read once more.** The change was reviewed for a path where a field's record and the class
written could disagree, and none is open. No walk runs before the plan: `ilForWalkApply` has
the one caller, `emitBodyAt`, reached only after it. A generic body is one template, emitted
once, its key the same in each walk of it - which the case's generic generator pins, its
class writing `Int _sm_for3{}` where the machine's field stood. And two loops of one class
cannot share the field: the flattening names a state field by the local's source name, but
an author's local cannot hold a wrap's machine -
`suspend: the local 'm' has no type to make a field of` - so only the template's loops do,
named from one running id.

**Measured.** The self-transpile is at parity, in nine alternating pairs each way, main's
compiler first in a pair: with the walk off, minimum 6,281 ms against 6,388 and median 6,358
against 6,517; with it on, minimum 6,233 ms against 6,297 and median 6,423 against 6,568.

**Owed next:** the callees no table places - 16 loops in 10 cases; the span binding as
`ilSpanHoist`, its stability proof a dataflow; then the flip, with the Linux twin.
## `shr` places: the three u64 arithmetic natives are marked `borrow` (2026-12-19)

**What was wrong.** The walk's proof asks of every call in a loop what the callee writes,
and refuses the loop as `call: unplaced <name>` when no table places the callee. Sixteen
loops in ten cases were refused so - five names with three causes, read from the sources:

| Callee | Loops | Why no table places it |
| --- | --- | --- |
| `shr` | 2: `gzCrc32`'s `for (byte in bytes)`, in `gzip` and in `zip` | Four declarations share the name. Three have pure bodies; `UInt64.shr` is a body-less native with no mark, and one unmarked body-less declaration blocks the whole name (`bpBlockedNames`, `src/parser/BorrowParams.kt`), so the three never commit. |
| `f` | 5: `List.forEach`'s `for (x in this) { f(x) }` and the linq operators' loops | A callable parameter: nothing is declared as `f`. |
| `layoutNode`, `moveNode`, `xmlMapElement` | 3 each: each function's own `for (kid in kids)` | Recursive, and a proof needs its own entry. They write through `f: *Frame`: placed, their loops would be refused still. |

**The rule, for `shr`: an author's mark.** `UInt64.shr`, `uDiv` and `uMod` are one
`uint64_t` operation each, writing only the result (`modules/unsafe/_res.md`, the `u64`
section's bodies). They are `borrow fun` now (`modules/unsafe/api.kt`), as `listOf` and
`memCompare` are. A body-less declaration takes the mark (`src/parser/ParserDecl.kt`), and
`bpCollectDecls` seeds a marked declaration's name as trusted, body or not: blocked no more,
`shr` is trusted with an empty mask, and the two loops walk.

**What the mark moves with the walk off.** Not the two loops only. `borrow` is also the
reference promotion's word that a callee does not retain its arguments
(`src/linear/PromoteRefs.kt`): with it the proof carries through `gzCrc32` and its callers,
whose `List` and `Str` parameters are passed by reference where they were copied -
`void ns2_gzCrc32(ns3_UInt32* _sm_out, List<Int>* bytes)`. So the emission moves in `gzip`
(+222 -190), in `zip` (+111 -108) and in the compiler's own sources, which carry the gzip
module (+727 -724; 124,560 lines, from 124,557). Read, and behaviour kept: the harness's
213, `gzip`'s and `zip`'s outputs among them.

**Read on the corpus** - main's tree at `d1e6a3b` against the worktree's, each compiler in
its own, since the prelude and the modules are read from the tree a compiler runs in
(`all19.sh`). *With the walk off, byte-identical* in the other 137 cases that emit, in the
new one, and in the reports of the 73 that do not. *With it on, two files move*: `gzip`
4,724 to 4,705 and `zip` 5,514 to 5,466 - each loses its last prelude machine. Over the 140
cases of the ledger the walk stands at 232,423 lines against 236,034 with it off - 3,611
under, where it stood 3,493 under. By the walk's trace, 346 loops are read over the 213
cases: 225 walked, 105 another machine's, 16 refused - 14 a callee no table places, 2 a
callee writing the storage. 11 cases keep a prelude machine: `escape-callable`,
`for-template`, `for-walk-suspend`, `generic-callable`, `linq`, `minui-dispatch`,
`minui-layout`, `minui-xml`, `ranges`, `trailing-lambda`, `yieldable-receiver`.

**The case, `stress/for-walk-callee`:** `gzCrc32`'s shape, reduced to the call - a plain
function's `for (byte in bytes)` whose body shifts a `UInt32` right - with three
expectations by hand: 16777214, 65532 and 0. On the compiler before, the loop is refused at
its line and `Span_iterValues_yieldable` is in the file; its golden is the emission without
it.

**Measured.** Each compiler in its own tree, in nine alternating pairs each way, main's
first in a pair: with the walk off, minimum 3,811 ms against 3,858 and median 3,849 against
3,917; with it on, minimum 3,922 ms against 3,981 and median 3,950 against 4,000 - a little
ahead, as fewer copies would make it.

**Owed next:** `f`, a callable parameter, placed where its record is made - five loops in
five cases, none with a golden; the three recursive functions gain no loop; the span binding
as `ilSpanHoist`, its stability proof a dataflow; then the flip, with the Linux twin.
## The span binding on the form: the classifier, traced (2026-12-20)

**Status: the finding and the eight refusals are in, under `--span-hoist`; nothing is
rewritten at this commit** - the rewrite is the next section's. The pass is
`src/linear/SpanHoistIl.kt`, run from `emitBodyAt` before the for-walk. On the flag the
tree-level pass answers nothing - `hoistSpanAt` returns at once - so at this step a program
compiled with `--span-hoist` gets no span binding: the step's work is the classification,
and its proof is that the two decision traces are the same sets.

**What was wrong.** The binding ran on the syntax alone (`SemaCall.kt`, `hoistSpanAt`), and
nothing could say whether its proof reads the same loop off the ops: a `while` whose
condition holds the index reads, a pointer or a reference root, a flattened body's loops, a
root that only a lambda built in the loop indexes. The tree's two outcome lines carried no
line, so a decision could not be paired with the form's.

**The flag.** `--span-hoist` (`src/compiler/Driver.kt`) sets `semaSpanHoistIlFlag`
(`SemaCall.kt`: the switch stands in sema because linear reads it and sema does not import
linear). `--diagnostics spanhoist` is the form's trace, in the tree's three shapes and with
the line on all three - the tree's two outcome lines gained theirs.
`--diagnostics spandump`, with the flag, prints each unit as the pass reads it.

**The reading.**

- *Loops* by the back edge: every label an op after it jumps to (`ilSpanLoops`). The extent
  is the for-walk's (`ilSpanLoopEnd`) - the condition's exit; a `while (true)`'s the lowest
  label a `break` inside names, or the body's end; an exit threaded into an enclosing loop's
  header names that loop's end. The ops are the for-walk's forward and backward walks to a
  fixed point (`ilSpanInside`): a suspension is a return, the part after it is reached from
  the header by no path, and a block that ends in a return of its own is in neither walk
  once.
- *Roots*, in the order the index ops first read them: the bases of `GetIndex`, `SetIndex`
  and `IndexAddr` that are named slots, a static's temporary, or a field of `self` read in a
  flattened body (`ilSpanRootOf`); and the names a closure built in the loop indexes
  (`ilSpanClosureRoots`) - the tree's collector walks a lambda's body, and the lambda is an
  escape for every name under it. An inner loop is weighed first, and what it binds or
  rewrites is marked on the ops (`rewritten`), so the loop around reads `_sm_span<n>` - a
  template's name - as the tree does.
- *The eight refusals*, in the tree's order (`ilSpanDecide`): the template, the receiver or
  the static; the stability (`ilSpanUnstable` - a rebind, a field of the root written, an
  escape, a call the tables do not place: `bpSpanWalk`'s rule with its tables, and
  `tskCalleeWrites` for a callee the task lowering placed); the place context
  (`ilSpanPlaceRead`); the type unknown; no span view; a pointer or a reference root in a
  loop not immobile (`ilSpanImmobile`) - then the fallback.
- *A flattened body*: its variables are fields of `self`, named through
  `IlFunction.stateNames` - new: a task's fields by the names the program wrote them as. A
  yield in the loop is the machine's: nothing, and no trace.

**The body as extracted.** The pass reads the body before the concat fusion, the reference
promotion and the pure-call reuse, as the for-walk does; `--showLinearRepresentation` shows
it after them - and shows every body now, a task's `run`, a machine's method and a lambda's
with the plain ones. Three readings came of the difference. An element read twice is two
reads: `c[i].size()` and `c[i][k]` are two `IndexAddr`s with a temporary each, and the inner
read's base is a temporary, not a place. An element read *into a name the program wrote*
(`var loop = loops[i]`) is a copy, and what the name is put to later is not the read's
place. And a call's out operand is a use: a `mutates` method's receiver
(`c[i].kids.append(x)`) is no read to `ilOpReadsSlot`, but the address is handed to the
callee.

**What is the lowering's and not the program's.** A `FieldAddr` is never the program's `&`
(`&c[i].field` boxes the field's value): it is a chain's place - `c[i].field[0] = v`,
`c[i].field.append(x)`, a method's receiver - or the place promotion's binding (`val name:
Str = c[i].field` is `*(place)` in the tree, an index under a deref, and is read as one: the
field's address copied into a name). An `Addr` or a `Box` handed to a callee is the callee's
question, not an escape: a value argument borrowed for a pointer parameter (`f(c)` for
`f(xs: *List<Int>)`) is that address, and the tree asks the callee's written positions of
it.

**Read on the corpus**, the two traces as sets, a slot's number not compared. *The corpus's
own files:* 213 of 213 cases identical - 59 lines in 22 - with the for-walk off and with it
on. *The prelude and the modules:* 74 of 74 lines, each way. *The compiler's own sources:*
665 lines of the tree's and 682 of the form's, 658 in both. The other 24 are four families,
each read to its op:

| The family | The tree | The form | Lines |
| --- | --- | --- | --- |
| An element's address handed to a callee - `f(*c[i])`, `f(*c[i].field[j])`: a read under a deref, a place the tree's rewrite cannot spell | "index read under a deref" | The ops do not tell it from the receiver of the element's own method (`c[i].size()`) or an argument borrowed for a pointer parameter (`f(c[i])`): the call's rule weighs it, and the place is addressable through the span - bound, or the pointer root's fallback | `JsonGen.kt:198`, `ConstParams.kt:260`, `ForWalkIl.kt:397`, `403`, `IlSlot.kt:552` |
| A declaration the place promotion bound by reference - `val spec: Str = signature.operands` is `*Str` on the form | bound: the tree read the type as written | a pointer root: the loop's immobility is asked, and the fallback taken where a growing call stands | `LinearFormSig.kt:436` |
| An index through an explicit deref, `(*p)[i]`: a plain name on the form, the pointer being the base of the index op; the tree's collector wants an `ExprName` receiver | nothing | weighed by the form's rules - a pointer root, immobile or the fallback | `PromoteRefs.kt:219` (six roots), `LinearFormExpr.kt:482` |
| A template's body the program never instantiates, `Array<T>.forEach` | weighed in sema | never emitted, never seen | `rtl.kt:96` |

The first two are the form's being coarser where the tree's syntax was finer, each on the
side that is sound: a callee asked instead of a `*` read, immobility asked of a pointer the
form has. They stay as the form's rules when the tree's pass is deleted.

**A shape corpus**, `build/probe13/p32` (untracked): one small loop per shape the two can
read apart - a field read, stored, read as a chain, stored to and called on; the address of
a chain, the element's address, an argument borrowed; the place promotion of an element and
of a field; a copy the block writes; a method on the element; `&c[i]`; the element's
element; a loop over the element; a closure over the root, a closure's parameter spelled
like the root; the root's name declared in the loop; a pointer root with a growing call,
with an unknown call, immobile. `cmp.sh` runs both traces: 25 lines are both's, and the
nine others are the first family.

**The emission does not move.** With the flag off the two compilers - main's and this one -
emit the same bytes: the 213 corpus cases, each with its own arguments, the walk off and the
walk on under `--verify-il`, and the compiler's own sources, 127,906 lines (3,346 more,
nearly all the pass). With the flag on the tree's pass is off and the form rewrites
nothing: the corpus passes, 213 of 213, every output kept, its emission the unhoisted one.

**Measured.** The self-transpile, three runs each in `tools/bootstrap.js` on the same
sources: 3,981 ms at best and 3,983 at median against main's 4,085 and 4,105 - a little
ahead, as three runs each can say.

**Owed next:** the rewrite under the flag - a fresh slot and a `SpanOf` before the loop's
header, the index ops' base replaced, the fallback's `SpanOf` at each access, a flattened
body's binding a field of its state across a suspension - the shape corpus a stress case;
then the tree-level pass and what only it uses go.
## A counted reference to a container is read through (2026-12-20)

**What was wrong.** The span conversions take a raw pointer - `spanOf(items: *List<T>)`,
`spanOfStr(text: *Str)` - and a `&T` argument is not read through for a `*T` parameter
(`specs/memory-model.md`, "Automatic dereference": a `*T` parameter takes a `T` argument's
address). The `for` promotion (`spanForAt`) and the span hoist (`semaSpanBuffer`) wrote
`spanOf(c)` whatever `c`'s type was, so a `for` over `c: &List<T>`, and any `while`
indexing one - a `&Str` too - did not compile: `cannot infer type parameter 'T' of
'spanOf': no argument names it`, whether the loop would have bound or taken the fallback.
`--no-borrow` compiled it. Found while the span binding's classifier was read against the
tree's trace, on a shape corpus written for it: its reference root did not compile.

**The rule.** The spelling is the spec's own: `*a` on a `&T` is the box's raw pointer
("Expression semantics"), so the conversions' argument is `*c` when the container's type
is a reference. One builder makes the node (`semaDerefOf`: the parser's shape, an
`ExprDeref` over an `Operand`), and `semaSpanArgument` answers the argument for a
container's type. `spanForAt` reads it off the receiver's, the span hoist off the root's -
`semaSpanBuffer` and `semaSpanRewrite` carry a `reference` flag from `hoistSpanAt`.
Nothing else moves: a pointer root's spelling is as it was, and a value's.

**The case, `stress/span-reference`:** a `for` over a `&List<Int>` and one over a `&Str`; a
`while` indexing a `&List<Int>`, bound, and one indexing a `&Str`; and a loop with a
growing call, which keeps the per-access rewrite. Each expectation is by hand - 7, 7, 1, 7,
and 0 for the caller's list, a by-value parameter being the callee's own. Its golden is
the emission, read where the spans are: `simse_spanOf((items).get())` for the `for`,
`Span<Int> _sm_span5` bound once from `(c).get()`, `Span<Char> _sm_span6` from
`(s).get()`, and in `noisy` the per-access `simse_spanOf((c).get())`. On the compiler
before, the case does not compile.

**The emission does not move elsewhere.** With the walk off the two compilers - main's at
`e8d33f8` and this one - emit the same bytes for the 213 cases before the new one, with
the walk on under `--verify-il` too, and for the compiler's own sources: 127,960 lines,
the published bootstrap's compiler and this one agreeing byte for byte. The corpus is 214
cases, 51 with an emission golden.

**Measured.** The self-transpile, three runs each in `tools/bootstrap.js` on the same
sources: 3,993 ms at best and 4,009 at median against main's 4,056 and 4,121.

**Owed next:** the rewrite on the form, where a reference root's `SpanOf` takes the same
raw pointer; then the tree-level pass and what only it uses go.
## An index that is a base stays on the container when a loop's span is bound (2026-12-20)

**What was wrong.** The span binding rewrote every `c[i]` of a bound loop to the span's
index, and an index read on a span is the getter's *value* (`specs/functions.md`,
"operator get"; the place is `atPtr`). So `c[i].tag = v`, once `_sm_span[i].tag = v`, was
extracted `GetIndex t, _sm_span, i; SetField t, "tag", v` - a store into a copy of the
element, lost. A field read through the element (`c[i].name.size()`) copied the element
first, and `*c[i]` handed a callee the copy's address. The pass's refusal for an index
under a deref ("index read under a deref") covered the third shape when the author wrote
the `*`; a member's or an index's base is a place the extractor addresses with no `*` on
the tree (`receiverOf`, `src/linear/LinearFormStmt.kt`), and that the pass did not see.
The binding landed 2026-10-28 (`0f1f696`). The compiler miscompiled its own
`semInferLambdaParams` (`src/sema/LambdaInfer.kt`): three stores through `params[i]` -
`refused`, `agreed`, `dead` - went into copies, and the function answered right only
because a `refused` flag that never resets withdraws the same parameters after the eight
rounds. Found by running the classifier's shape corpus one shape at a time, for a stress
case of it.

**The rule.** An index whose address is taken stays on the container. In `semaSpanRewrite`
(`src/sema/SemaCall.kt`) a child in a base role - the `Receiver` of a member or of an
index, the `Operand` of a deref - is not rewritten; a *read* (an argument, an operand of an
operator, an assigned value) keeps its index and has its receiver become the span. The
rewrite answers how many receivers it replaced, and a loop whose every read is a base binds
nothing: the proof held, and the span would be dead. The trace still says `bound` there:
it is the decision's, which the form's classifier equals; the form's rewrite binds such a
loop for real, an index address on a span being the element's there. The per-access
fallback takes the same rule. On the IL as extracted the binding is: `Addr` (for a value
root) and `SpanOf` before the loop's header, the whole-element reads `GetIndex v,
_sm_span, i`, every place still `IndexAddr t, c, i` on the container.

**The case, `stress/span-place`:** a field stored through the element; one loop over two
lists, where the span binds for the one read whole and not for the one written through; a
member chain stored; a method on a chain (not bound: a growing call); a callee writing
through `*c[i]`; fields read through the element; a pointer root; a reference root (the
caller's list is not the one written: a value argument is boxed as a copy); a generator's
loop and a suspending function's. The expectations are by hand; the golden is the
emission, read where the span is - one binding, `twoLists`' `Span<Int> _sm_span6 =
simse_spanOf(&values)`, and `(simse_addressOf(cells[i]))->value = …` beside it. On the
compiler before, the first three lines answer 3, 10 and 4 for 10, 21 and 11.

**What moved in the emission.** Two goldens, each read: `minui-layout`'s and `strings`'
bound loops copied a `Str` out of the span per access (`_sm_base7 = (_sm_span6.ptr[i]);
toInt(simse_addressOf(_sm_base7))`) and borrow the element now. With the walk off, main's
compiler at `627ff6f` and this one emit the same bytes for 206 of the 215 cases and differ
in 9 - `gzip`, `linq`, `minui-dispatch`, `minui-layout`, `minui-xml`, `read-lines`,
`strings`, `zip` and the new one - each a copy become a borrow or a dead span gone, the
walk on under `--verify-il` the same 9; no case's output moves. In the compiler's own
emission (main's sources, the two compilers) the span copies are 201 → 173 and the stores
through one 3 → 0. The tree's decisions over the corpus did not move: the baseline's 213
cases have the same 59 lines.

**Measured.** The self-transpile, three runs each in `tools/bootstrap.js` on the same
sources: 3,972 ms at best and 3,980 at median against the published compiler's 4,258 and
4,280. The compiler's own C++ is 127,973 lines, 4.37 MB.

**Owed next:** the shape corpus as a stress case; the rewrite on the form, which binds the
places too (an `IndexAddr` on a span base, spelled `&(span.ptr[i])`), then the tree-level
pass and what only it uses go.
## A call's argument stays on the container too (2026-12-20)

**What was left.** The rule before kept an index that is a base on the container; an index
that is a *call's argument* was still rewritten to the span's, and an argument a `*T`
parameter takes the address of (`convertArgument`, `src/linear/LinearFormExpr.kt`: `*T`
from `T` is the place's address) was then a copy's. `takesRow(c[i])` with `p: *Row` was
emitted `ns1_Row _sm_base3; _sm_base3 = (_sm_span9.ptr[i]); takesRow(&_sm_base3)`: the
callee read a copy of the element and held a pointer that dies with the iteration - right
only while the callee neither writes through the pointer (one that does is refused,
"storage not stable in the loop") nor keeps it. No case answered wrong: the copy was a
copy, and the pointer a temporary's. Read on the classifier's shape corpus, run one shape
at a time.

**The rule.** A call's `Arg` child is a base role too (`semaSpanRewrite`): an argument read
whole is a copy from the container as from the span, so nothing is lost by leaving it.
What the tree's binding rewrites is thus one thing: an element read in an expression -
into a sum, a condition, an assigned value, a `return`, a `yield`.

**The case.** `stress/span-place` takes an eleventh line: `peek(c[i])` with
`peek(p: *Cell)`, whose golden shows the element's own address,
`(simse_addressOf(c[i]))`, and no span in that loop.

**What moved in the emission.** 32 goldens, each read by classification: a removed line is
the span's declaration, binding, a read through it or its operator `get`; a line of a
function the new emission no longer has; or it comes back with another temporary's number -
and no line is anything else. The functions are the prelude's: its own loops hand their
elements to calls (`out.append(reversed[i])`), which were the last use of the Span
operator `get` and its neighbours in a program, so some 175 lines leave most programs'
emission. With the walk off, main's compiler at `6bd9209` and this one differ in 93 of the
215 cases and agree in 122 - the walk on under `--verify-il` the same - and no case's
output moves. In the compiler's own emission (main's sources, the two compilers) the span
copies are 158 → 90, the copies whose address is handed on 37 → 9, the bound spans
71 → 49. The tree's decisions over the corpus did not move.

**Measured.** The self-transpile, three runs each in `tools/bootstrap.js` on the same
sources: 3,714 ms at best and 3,753 at median against the published compiler's 3,875 and
3,894. The compiler's own C++ is 127,748 lines, 4.36 MB.

**Owed next:** the shape corpus as a stress case; the rewrite on the form, which reaches
every index op through the span - an `IndexAddr` on a span base included - then the
tree-level pass and what only it uses go.
## An assignment's target stays on the container too (2026-12-20)

**What was left.** Two commits kept an index that is a base, and one a call takes as an
argument, on the container. An element *written whole* was still rewritten to the span's:
`text[i] = 'y'` became `SetIndex _sm_span, i, 'y'`, which the emitter spells through the
span's pointer only when the base's type node reads `Span<T>` - and a `Str`'s span is typed
`StrView`, the alias (`src/rtl/StrView.kt`) - so it fell to the operator call
`set(&span, i, 'y')`, a template whose `T` the receiver (`Char`, `std::int8_t`) and the
literal (`char`) did not agree on. A `Str` element assigned a character literal in a `while`
over the string did not compile: `error C2664: cannot convert argument 1 from 'T *' to
'Str *'` - on main since the binding landed, whenever the loop was bound. A value of the
element's own type (`Char(33)`, a `Char` name) compiled, which is what the corpus had.
Found by the shape corpus as a stress case, shape 39.

**The rule.** An assignment's `Target` child is a base role too: the write is in place on
the container, and the span bought it nothing. The rewrite's `set` branch went with it - no
parser-written `c.set(i, v)` reaches the rewrite. What the tree's binding rewrites is one
thing: an element read in an expression.

**The case.** `stress/span-place` takes a twelfth line and a thirteenth: a `Str` element
assigned a character literal in a loop that also reads (so the loop is bound), and a list's
element assigned through a read of itself. On the compiler before, the first does not
compile.

**What moved in the emission.** Two goldens, each read: `minui-layout`'s wrote through
`_sm_span1.ptr[i]` and `span-binding`'s carried the Span operators its bound writes
reached (91 lines); both write on the container now. With the walk off, main's compiler at
`4371935` and this one differ in 16 of the 215 cases and agree in 199, the walk on under
`--verify-il` the same; no case's output moves. In the compiler's own emission (main's
sources, the two compilers) the element writes through a span's pointer are 65 → 0 and the
bound spans 49 → 43. The tree's decisions over the corpus did not move.

**Measured.** The self-transpile, three runs each in `tools/bootstrap.js` on the same
sources: 3,935 ms at best and 3,964 at median against the published compiler's 4,000 and
4,074. The compiler's own C++ is 127,632 lines, 4.35 MB.

**Owed next:** the shape corpus as a stress case; the rewrite on the form, then the
tree-level pass and what only it uses go. The emitter's span check reads the type node and
not through an alias (`IlEmit.kt`, the `SetIndex` spelling): found, not fixed.
## The shape corpus is a stress case, `stress/span-shapes` (2026-12-20)

**What it is.** The classifier's shapes were a probe under `build/probe13`, compiled for its
trace and never run. They are a case now: fifty `while` loops, each one shape, `main`
printing one line per shape with its number. Shapes 1 to 31 are the classifier's, on a list
of two rows: a field read and stored through an element, a member chain read, stored and
called on, an element's own address and a field's handed to a callee, an argument a `*Row`
parameter takes, the place promotion of an element and of a field, a copy the block writes,
an explicit `&`, the element's element, a `for` over a field, closures over the root, a
growing and a shrinking call in a chain, a pointer root immobile and not, a reference root,
the root's name declared in the loop, a closure's parameter spelled like the root, the
condition's read, a generator's two loops and a suspending function's. Shapes 32 to 50
take an element *whole*, on every root a span can be taken of and with every decision the
tree makes: a plain name, a pointer, a reference, a `Str`, a pointer to a `Str`; bound and
the fallback; an element written whole and compounded; an argument and a read beside it;
two roots; a root read through a field and one read whole; a loop in a loop; the
condition's read; a read after the loop; a generator's and two suspending functions'
bodies, one with the suspension inside the loop. The expectations are by hand (one was
wrong when written - shape 43's - and is by hand again).

**What the golden shows, shape by shape.** Three outcomes:

- *A span bound once before the loop, the reads through it* - 11, 29, 30, 31, 32, 33, 34,
  36, 37, 38, 41, 42, 43, 46 (two spans), 47 (one of two roots), 49, 50.
- *`bound` in the trace and no span in the emission* - every read of the root is a base, an
  argument or a target, which stay on the container: 1, 2, 3, 4, 8, 12, 14, 19, 22, 23, 24,
  28, 39, 40, 44. (15's `while` is one of these too; the `for` inside it takes its own
  span, the for-promotion's.)
- *Refused:* "storage not stable in the loop" - 5, 13, 16, 17, 26, 27, 45; "index read under
  a deref" - 6, 7, 9, 10, 21, 25; "pointer root: loop not immobile" - 18 and 35, whose read
  takes the per-access conversion (the fallback); 48's outer loop, "template, receiver or
  static". Shape 20 has no decision: its root is not indexed.

A read through a bound span has three spellings in the golden: `(_sm_span23.ptr[i])` on a
plain function's slot; `get(simse_addressOf(_sm_span4), i)` for a `Str`'s span - it is
typed `StrView`, and the emitter's direct spelling reads a `Span<T>` type node, not through
the alias; and the same call in a flattened body, where the span is a field of the state -
a generator's `self->_sm_span20`, a task's `this->_sm_f4` - bound before the loop's header
in `advance`/`run` and living across a suspension (42). A binding's number counts every
decision before it, the ones that bind nothing included.

**What running it found.** One shape at a time, on the compiler at `627ff6f`: shape 2 answered 3
for 1 and shape 4 the like (a store through an element lost - the seventeenth commit); shape 8
handed a callee a copy's address (the eighteenth); shape 39 did not compile (the nineteenth).
Found on the way, not fixed then - both closed since, the `val` at `ae7e211` and the member call
on 2026-12-22 (`stress/diagnostic-member-undeclared`): `List.insert` is not declared, and a call
to it compiles to the C++ container's own `insert` - shape 17 first used it and aborted
(0xC0000409), and uses `removeAt` now; a `val` nothing reads, initialised with `listOf`, does not
lower (`internal: the body of 'main' is not expressible in the IL`, the prelude's line 120 printed
under the caller's file name).

**No compiler change.** The corpus is 216 cases, 53 with an emission golden.
## The span binding is made on the form (2026-12-20)

**Status: under `--span-hoist` the form's pass binds - a loop the proof accepts reads one
span bound before it - and the tree's pass is the default path until it is deleted.** The
rewrite is `ilSpanApply` (`src/linear/SpanHoistIl.kt`), run where the classifier is
(`emitBodyAt`, before the for-walk) and checked like a pass: under `--verify-il` what it
adds is its own against the extraction's (`ilVerifyStage`, "the span binding"). With the
flag off the emission does not move: main's compiler and this one give the same bytes for
the 144 corpus cases that emit, and the same reports from the 73 that do not, the walk
off and on.

**What was wrong.** The classifier answered and nothing was rewritten: a program compiled
with the flag got no binding at all. The rewrite was written to the reading above and then
corrected one finding at a time, each by a probe - the shape corpus compiled one shape at a
time, two small probes (`build/probe13/h3`, `h4`: a pointer, a value and a reference root, a
`Str`, a pointer to one, an array), and the compiler's own sources under `--verify-il`:

- a pointer root bound nothing: the span's type was looked for on the pointer (`xs:
  *List<Int>`) and is under it (`ilSpanOuterType`);
- a read's operator record: a `GetIndex` carries the operator's record as its last operand -
  -1 for the built-in index - asked once at the extraction. The base replaced, the record
  still named the container's, and for a `Str` none: the emitter spelled a raw index, which
  `Span<Char>` has no `operator[]` for in C++. The record is the `get` the span's type
  declares now (`ilSpanGetRecord`, built as the walk builds its own);
- the conversion's declaration was not emitted (`simse_spanOfStr: identifier not found`): a
  call the syntax never wrote has no node for the first collection. The record is built from
  the facts as the extraction builds a plain call's (`ilSpanMethod`: the declaration, its
  package, a native's symbol), and the reach is recorded where it is spelled (`ilCallNode`),
  the rule the indexers follow;
- a temporary's declaration landed after its use: it was put after the body's last
  `Declare`, and in a flattened body the later ones stand in the blocks they belong to - a
  declaration is storage a jump may not cross. Everything the pass declares goes into the
  hoisted storage the body opens with (`ilSpanStorageEnd`);
- a loop whose header is the join label of an `if` before it (`if (c) { i = 0 }` ahead of
  `while (i < xs.size())`, and the `&&` of a condition the same way): the jump into the
  branch enters the loop past a conversion standing before the label. The verifier said so
  on the compiler's own sources - three loops, `_sm_span60 is read where no write reaches it
  on every path`. The header is split now (`ilSpanEnter`): the conversion after the label, a
  label of the form's own after it, and every back edge jumping to that one instead.
  `stress/span-join` pins it; without the split its first line answers `3 0` for `1 0`.

**What it makes.** The tree's binding rewrites one thing, an element read whole in an
expression (the seventeenth to nineteenth commits), and the rewrite keeps step with it
(`ilSpanReadTaken`): a place, an argument's read and a write stay on the container, and a
loop with no read to take binds nothing, its number spent as the tree's is (not spent
since the twenty-fifth commit, this file's last section). One read the
form keeps that the tree does not: a read whose value feeds an element write of its own
root. A compound assignment's old value has that shape on the form, and so has
`c[i] = c[i] * 2`, which the tree reads as a target on one side and an expression on the
other and rewrites (`span-place`'s 13, `elementDouble`); the two are the same ops here, and
both stay. For a loop that binds:

- a fresh local `_sm_span<n>` typed as the conversion answers - `Span<T>` for a `List<T>`
  or an `Array<T>`, `Span<Char>` for a `Str` - declared among the hoisted declarations where
  the tree's stood, ahead of the first temporary the loop's header made for an expression,
  and the conversion before the header label, over what the root is: the slot for a pointer
  root; a value's address (`Addr`); a counted reference read through (`Deref`); in a
  flattened body the field of `self`, read into a temporary with no type, which the emitter
  spells as the field's own place. Of two roots of one loop the later decided stands first,
  as the tree's insertion order made them;
- each read's base replaced by the slot, its record by the span's `get`;
- the read's own base dropped, where the extraction had made a temporary from a field of
  `self` for that read alone, with its declaration once nothing reads it: its load would
  have stayed in the loop for nothing;
- the fallback's conversion before each read, into a temporary of the form's own.

**A flattened body.** The tree's binding keeps the span in a field of the state - written
before the loop's header, read at each access through the field - so it lives across a
suspension. The form has no field to add: the class is the prototype pass's, and the walk's
counter needed a planning stage for its own. A loop that does not suspend inside binds a
local, sound because the method is entered at the loop only through the back edges; one that
does (`tasksSuspendAt` inside) takes the conversion before each read. The state's fields are
then the unbound program's, not the tree's: the place promotion ran on a tree without the
binding. A field of the state is owed - and is the next section's.

**The reach, read to its rules.** Two findings here were the tree's binding's accidents
showing.

- *A `Str`'s span.* The tree types it `StrView`; the emitter reads the slot's type node and
  not through the alias, and spells each read as the operator's call,
  `get(simse_addressOf(_sm_span), i)` - a prelude body, and a prelude body is decided before
  a program's is spelled: a program that bound only `Str` roots never got it, and the first
  emission of the shape corpus did not compile. Typed `Span<Char>` the read goes through the
  pointer, `(_sm_span.ptr[i])`, and no operator is reached for it.
- *The type.* The tree's binding put a `Span<T>` declaration in the syntax, and the first
  collection marked the type reached with it: every operator of the `Span` by name, and by
  those names the resource sections that hold bodies of the same names. Marking it for the
  form wherever a plain name is indexed - the first try - cost a program that binds nothing
  34 functions (`ref-promote`: 39 in its golden, 85 with the type marked), and marking it
  after the collection's fixpoint left a range's machine in every emission that iterates a
  span. The form needs the type for one thing: the rule that tells a prelude extension from
  the one it shares a name with (`reachesPreludeBody`), by which the span's iterator is told
  from a range's. The type is not marked: the two rules read it as named for a *machine* on
  the span and for nothing else (`spanMachineReached`, for a program that indexes a plain
  name - `cgSpanIndexed`, noted by the reach walk). The conversion's own record, at its
  spelling (`ilCallNode`), had marked the type with its name at first: dead with the flag
  alone, the prelude's bodies being decided before a program's is spelled, and under the
  walk a function spent - the planning stage spells the program's bodies before the reach is
  taken again and keeps what joined (`json`: the operator `set`, which nothing calls). It
  marks the name and a native's symbol only. A program that only binds, then, reaches no
  `Span` operator and none of the sections their names carry (`json`: nine functions fewer
  than its golden); one that iterates a span reaches them as the tree's binding does. What a
  bound loop costs over the same loop with no element read (`ref-promote` with one added, a
  control each): four functions by the tree's binding, two by the form's.
- *The number.* One counter over the compilation, as the tree's, every decided binding
  spending one. It counts the bodies as they are emitted - a machine's methods, then the
  prelude's, then the program's - where the tree's walked every declaration, the prelude's
  unreached ones too. The numbers are not the tree's, and are not read below.

**Read against the golden.** `stress/span-shapes`, the tree's emission, compared function by
function with the spans' numbers and the temporaries' names normalised per function
(`build/probe13/cmpform.py`): 208 functions each way and none only in one's, 199 equal. The
nine: the four tasks' `run` and the two generators' `advance` - a local or a per-access
conversion where the tree's has a field of the state, among the unbound program's fields;
the fallback's shape, where the tree's per-access span is an expression slot the temporaries
after it are numbered past, and the form's is a `_sm_base` temporary; the two `Str` shapes,
the read's spelling.

Over the corpus's 53 goldens the flag's emission is 5,722 functions to the tree's 5,733, and
5,657 functions are equal after the normalising. Of the 49 that are not: nine are the
shapes'; twelve are the spellings and the fallback's temporary in seven cases (`startsWith`,
`endsWith`, `jsonQuoted`, `xmlEscape`, `noisy`, `elementWrite`, and `elementDouble` above);
the rest are in the cases that iterate, where the flag's emission has no range machine
(`for-promote`, `machines`), has the `get` the golden has not (`yield-block`,
`yield-lambda`: the golden carried the range machine in its place), or has none of the
`Span` operators the golden reached by name (`json`).

**The traces.** Over the corpus the form's decisions are the tree's as sets on 216 of 217
cases; `span-shapes` differs in the recorded family, four loops the tree refuses as an index
read under a deref - three the form binds and the fourth it gives the per-access conversion.
On the compiler's own sources, 296 are bound each way, and 295 are the same decisions -
root and line, the prelude's four among them - spelled by their own file there
(`src/rtl/rtl.kt`) and by their root directory here (`src/rtl`). The tree's one other is
`spec` (`LinearFormSig.kt:436`), bound there and a pointer root's fallback here; the form's
one other is `groups` (`IlSlot.kt:552`), bound in the trace with nothing taken - its reads
are a call's arguments. The whole traces differ in the families on record above: 754 lines
of the tree's and 771 of the form's.

**A compiler built from its own span-bound emission** passes the corpus with the goldens on,
217 of 217, and transpiles the sources under the flag to the same bytes as the compiler
built from the tree's binding does: the fixed point holds both ways.

**Measured.** The compiler's own emission, `src` and `modules`, under the flag: 120 spans
bound to the tree's 123, 151 reads through the pointer to its 101, 2 by the operator to its
56; its file is 622 bytes less (137,458 lines to 137,447). The self-transpile is at 3,889 ms
at best and 3,893 at median, the published bootstrap's 3,949 and 3,954. The corpus is 217
cases, 53 with an emission golden. Verified: `bun tools/stress.js` - **217/217** with the
emission goldens, **217/217** with `--for-walk --verify-il`, **217/217** under
`--span-hoist`, its emission goldens off, and **217/217** under the flag with the walk and
the verifier; the self-compile under the verifier, each flag, no finding.

**Found on the way, not fixed.** A `toString()` called on an enum value is not refused, and
the emitted C++ does not compile (`error C2228`).

**Owed next:** a flattened body's span a field of the state, written by the prototype pass
as the walk's counter is; the places through the span as a commit of their own (an
`IndexAddr` on a span base, `&(span.ptr[i])`); then the tree's pass and what only it uses
deleted. All three are in: the next two sections', and the file's last section's.
## A task's span across a suspension is a field of its state (2026-12-20)

**Status: under `--span-hoist` a loop of a task that suspends inside reads one span bound
before it, kept in a field of the task's state - as the tree's binding keeps it.** The
twenty-first commit's first cut took the conversion before each read in such a loop, because
a local does not live across a suspension. The tree's binding declares a `val` before the
loop, and the lowering lifts it into the state.

**Why it is not one line.** The task's class is the prototype pass's (`emitTask`,
`src/codegen/CgTask.kt`) and its type is registered on the body pass - each before that pass
walks the body, where the binding reads the loops. The for-walk met the same order for its
counter and took a planning stage; none is needed here. The task's emitter has the lowered
body in hand on both passes, and it reads the body once, before either (`ilSpanReadTask`):
on the prototype pass with the walk off, in the for-walk's planning stage with it on - the
two that come before `ilForWalkPlanned`. The reading is the frame as the body pass makes it,
the unit as `emitBodyAt` extracts it, and the pass over that in its reading mode
(`ilSpanReading`), which records and does nothing else - no trace, no number, no rewrite.
What it records is the field each suspending loop needs (`ilSpanStateFields`: the class, the
method, the line and the root - the same body, extracted twice, decides the same). The
emitter appends those to the lowering's fields (`taskSpanFields`), so the struct carries
them and the registered type names them. The reading opens the class's record where it finds
nothing too: a body pass keeps a span in a field only of a class that was read, and every
other body takes the conversion before each read.

**What it makes.** For a loop that suspends inside and has a field: the conversion into a
temporary of the hoisted storage and the field written from it before the header label
(`SetField`), where the local's conversion stands; and before each read the field read into
a temporary with no type (`GetField`), which the emitter folds into the read (`ilFolded`).
The read's receiver is then the member itself, its type read off the registered class, and
the emitter's own spelling goes through the span's pointer:
`this->_sm_span_xs_43.ptr[this->_sm_f3]`. The verifier learns the field from the ops, as it
learns the lowering's. No emitter change: the tree's read through a field's address is the
operator's call (`get(simse_addressOf(this->_sm_f4), i)` - found item 7's second half) only
because its extraction spells the base as a borrow of the member.

**A loop that does not suspend keeps a local**, a generator's included. The tree's binding
keeps a field in every flattened body, by the lowering's habit; a field is what a suspension
needs. A machine's method never suspends inside a loop: a yield there is no candidate, and
without one the loop is run out within one call of the method.

**`stress/span-task`** pins three shapes of the field, none of them in `span-shapes`: two
roots in one suspending loop, a field for each - the second a root the loop's condition
never reads; a header that is the join label of an `if` before the loop, split, the field
written after the label; and a loop in a loop, the inner one suspending, a field for each
loop. The expectations are by hand (`1 76`, `2 0`, `3 16`, `4 30`). The output was right on
the compiler before too: the case is for the shapes, and it was this program, a probe, that
found the last two below.

**Found on the way.** Three.

- *The walk's order.* The first cut read the body on the prototype pass only, and under the
  walk the planning stage is a body pass: the type was registered before the reading, the
  read's type did not resolve, and the emitter fell to the operator's call - which ran, by
  the walk's reach, and was not the walk-off spelling. The reading stands before both now,
  once, and the walk on and off give the same body.
- *The verifier's key.* A field's findings are keyed by the field and its line, and the
  form's own are passed over. A task's parameter fields are the form's own unwritten reads -
  the frame writes no field, the factory does - so the conversion's read of a second root at
  the loop's line, where the form first read it a line later, was reported as creating one:
  `self._sm_f2 is read where no write reaches it on every path - first after the span binding`,
  on the probe's two-root task and its loop in a loop. A field the body never writes is read
  unwritten wherever it is read: such a one has a star for its line in the baseline now
  (`ilVerifyNeverWritten`, `src/linear/VerifyIl.kt`), and a pass's read of it is the form's
  own. A field the form writes somewhere keeps its findings by line: there a line is a path,
  and a path can be new.
- *The dead base's declaration.* The first cut dropped a taken read's dead base - the
  temporary the extraction made from a field of `self` for that read alone - "with its
  `Declare`", and its record says so. The definition went and the declaration stayed:
  `ilSpanDeadBases` answered the two unsorted, and the insertion reads its list in order. A
  declared, never-named temporary in every flattened body with a taken read since the
  twenty-first commit - sound, and `C4101` from cl.exe on each, found on the probe's. Sorted
  now, and no task body of `span-shapes` declares one.

**Read against the golden** (`stress/span-shapes`, function by function, with a splitter
that finds `X::run()` - the corpus comparer files those under "between"): the two tasks that
suspend inside their loops (31, 42) are the golden's in every op but three - the field's
name (`_sm_f4` there, `_sm_span_<root>_<line>` here), the order of the temporaries'
declarations, and the read's spelling, the operator's call there and the pointer's here. The
two that do not (30, 41) keep a local where the golden has a field, and read through the
pointer.

**Measured.** Over the corpus, the compiler before against this one: the walk off and on,
the 145 cases that emit identical; under the flag, and under it with the walk, 142 identical
and three moved: `span-shapes`, `task-condition` and `span-task`. The compiler's own sources
keep no span across a suspension: no field of theirs stands in its emission. The
self-transpile is at 3,942 ms at best and 3,949 at median, the published bootstrap's 3,983
and 4,013, three runs each. The corpus is 218 cases, 53 with an emission golden. Verified:
`bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
`--for-walk --verify-il`, **218/218** under `--span-hoist`, its emission goldens off,
**218/218** under the flag with the walk and the verifier; the self-compile under the
verifier, each flag, no finding; the bootstrap fixed point holds with the flag on too.
## A place goes through the span (2026-12-20)

**Status: under `--span-hoist` an element's place in a bound loop goes through the span, as
a read does - its address for a member's base, a field of the element, the receiver of its
own method, an inner index's base, or an argument a `*T` parameter takes.** The first cut
kept every place on the container, as the tree's binding does. This is the binding's second
cut, the plan's third line for this step: every index op through the span.

**Why the tree keeps a place, and the form need not.** By the spec an index on a span is the
getter's value (`specs/functions.md`): `&span[i]` is a temporary's address, and a store
through it is lost - found item 8. The tree's binding spells a read through the operator
(`get(simse_addressOf(span), i)`), so through it a place does not exist. The emitter spells
a span's index through its pointer where the receiver's type node reads `Span<T>`
(`ExprIndex`, `src/codegen/CgCall.kt`), an lvalue; an element's address is the `ExprDeref`
over it, `simse_addressOf((_sm_span.ptr[i]))` - the element's own, the address the
container's spelling gave, without the container's deref. A `Str`'s span is typed
`Span<Char>` on the form, so its places go through the pointer too. No emitter change.

**What the rule is.** `ilSpanReadTaken` (`src/linear/SpanHoistIl.kt`) answers for an
`IndexAddr` on the root: taken whole. The classifier weighed the place before it
(`ilSpanPlaceRead`), as it did the first cut's loops: a read dereferenced or stored through,
and a field's address the place promotion binds to a name, are refused as an index read
under a deref and stay on the container. `ilSpanApply` is the same code - an `IndexAddr`'s
operands are in a `GetIndex`'s positions: the base replaced by the slot, the operator record
by the span's `get`. The field of the state takes a place as it takes a read: before the
place the field read into a temporary with no type, which the emitter folds into it. The
fallback puts the conversion before the place as before each read: the same address the
container's spelling gives, taken where the place is. An argument's read and a write stay on
the container, and the proof is untouched: a bound loop does not move its storage, so the
address through the span is the address through the container. A loop that holds only places
binds now, where it bound nothing and spent its number.

**`stress/span-task`** gains a fourth shape, the corpus's one place in a loop that suspends:
a task's suspending loop stores an element's field through its address and hands the address
to a callee (`rows[i].tag = v`, `readsTag(rows[i])` for a `*PlaceRow` parameter), both
through the field - `this->_sm_span_rows_67.ptr[this->_sm_f3]` twice, after the resume
label. The expectation is by hand (`5 6`), and right on the compiler before. The shape
corpus's header said this of the form already - a base or an argument, "which the form's
rewrite reaches through the span and the tree leaves on the container" - and it is true now;
its golden is the tree's, where those shapes keep the container.

**Read against the golden** (`stress/span-shapes`, function by function): 208 functions each
way, 179 equal and 29 different - the twenty-second commit's nine and twenty more, the
places': `fieldRead`, `fieldStore`, `chainRead`, `chainStore`, `chainAddress`,
`elementAddress`, `borrowed`, `elementMethod`, `elementElement`, `loopOverField`,
`pointerUnknown`, `chainElementAddress`, `referenceBound`, `referenceUnknown`,
`pointerImmobile`, `conditionIndexes`, `nestedWhole`, `mixedPlaceAndWhole`, `pointerGrowing`
and `pointerChainAddress` (the last two the fallback's). Over the 53 goldens 5,722 functions
to the tree's 5,733, 5,626 equal and 80 different - 31 more than the twenty-second commit's
49, the places': the twenty here, eight in `span-place`, two in `minui-layout` and one in
`strings`. The places' shapes are the golden's but for the conversion before the loop and
the base of each place: `simse_addressOf(c[i])` there, `simse_addressOf((_sm_span5.ptr[i]))`
here.

**Measured.** By the units as the pass read them before this (`build/probe13/places31.py`,
the dump against the trace): a place stood in a loop that had decided to bind its root 22
times (2 more in the fallback's loops); in the compiler's own sources, 64 times (23 more in
the fallback's). In the emission under the flag, `span-shapes` makes 36 conversions into a
slot, 17 before, and 21 places through the span - 19 through a slot, 2 through the
fallback's temporary - where 36 places stood on the container before and 15 do now; the
compiler's own, the conversions into a slot are 122 to 165 and 81 places go through the span
(56 through a slot, 25 through the fallback's temporary), the reads through the pointer
still 153 and by the operator 2. Its decisions are 299 bound to the tree's 304, 294 the
same. The five others are three loops in two functions - `ilVerifyFindings`' two over
`preds` and `fieldPreds`, `ilSpanInsert`'s over `ordered` - where every op on the root is a
place an inner loop holds: the inner binding takes it now, and the outer is left with the
compiler's own name for the span, refused as a template's. The tree's trace answers bound
for the outer and its emission makes nothing there, a place being nothing it takes. The file
is 3,081 bytes the larger, for the loops that bind for a place alone (138,808 lines to
138,228). Over the corpus, the compiler before against this one: with the flag off the 145
cases that emit are byte-identical, the walk off and on; under the flag, and under it with
the walk, 132 identical and 13 moved - `gzip`, `linq`, `minui-dispatch`, `minui-layout`,
`minui-xml`, `read-lines`, `span-place`, `span-shapes`, `span-task`, `strings`,
`xml-module`, `xml-parse` and `zip`. The self-transpile is at 4,869 ms at best and 4,934 at
median against the published bootstrap's 5,063 and 5,120, three runs each - the machine at
its slower speed for this run (the twenty-second commit's: 3,942 and 3,949 against 3,983 and
4,013). The corpus is 218 cases, 53 with an emission golden. Verified: `bun tools/stress.js`
- **218/218** with the emission goldens, **218/218** with `--for-walk --verify-il`,
**218/218** under `--span-hoist`, its emission goldens off, **218/218** under the flag with
the walk and the verifier; the self-compile under the verifier, each flag, no finding; the
bootstrap fixed point holds with the flag on too.
## The tree's pass is deleted: the binding is the form's alone (2026-12-20)

**Status: the span binding is made in one place, on the form (`src/linear/SpanHoistIl.kt`,
run from `emitBodyAt`), for every compile. The tree-level pass (`hoistSpanAt`,
`src/sema/SemaCall.kt`), its proof (`BpSpan`, `bpSpanWalk`, `bpSpanStableNode`,
`src/parser/BorrowParams.kt`) and the flag `--span-hoist` are deleted.** The plan's fourth
line for this step, and its condition kept: the two traces were compared as sets before,
on 217 of the 218 corpus cases the same, the one that differs the family on record (the
classifier's section's table). What the form's rules keep is the tree's, refusal for
refusal, and the record of where they differ is above.

**What went, and what stayed for another's sake.** With the pass: its numbering, the flag
and its switch, `semaSpanBinding`, `semaSpanBindingName`, `semaSpanRewrite`,
`semaSpanBuffer`, `semaSpanPlaceContext`, `semaSpanCollectIndexRoots`, `semaSpanImmobile`,
`semaBodyYields`, and two helpers only it read - a statement insert (`semaStmtInsertBefore`)
and a named expression (`semaNameExpr`). `promoteForLoops` loses the container it took for
the insert and the count it kept of them. Stayed: `spanConversion`, `semaSpanArgument` and
`semaDerefOf`, which a `for` over a container reads to iterate its span; `placeRootName`,
which the place promotion reads. The gates of `semaSpanHoistIl()` are gone from
`emitBodyAt`, the emitter's typing of an index, `emitTask` and the reach walk's note of a
program that indexes a plain name; the driver's flag is gone, and a compile that passes it
fails on it as on a file that is no source. `--no-borrow` turns the binding off with the
rest of the rewrites, as it turned the tree's. In all, 627 lines of Simse fewer.

**What the default path is now.** The compiler without the pass, on every corpus case with
its own arguments, gives what the flag gave - 218 of 218, the bytes of the 145 that emit and
the reports of the 73 that do not, plain and with the walk and the verifier: the deletion
moved nothing that the flag had not moved already. The self-compile under `--verify-il`
passes with the walk off and on, no finding; its roots there are every module, `minui`'s
bodies included, as the readings' are, and the walk moves that emission by 692 lines
(136,948 to 137,640) - the walk was still off by default then (the last section).

**The goldens.** Thirteen of the 53 change in content - not the eight that hold a `_sm_span`
alone. Eight change within their functions and five in the number of them: 21 functions gone
and 10 new - the range machine's three in `for-promote`, `machines`, `yield-block` and
`yield-lambda`, `json`'s nine `Span` operators, the span machine's five in the last two -
the families the first cut put on record. Within a function 60 moved, the most in
`span-shapes` (34 of its 205), `span-place` (10 of 152) and `minui-layout` (5 of 351) Each
was rewritten from the harness's output after the case passed (`ai/contributing.md`:
`--update` never touches one), and read: function by function, every line that moved is of a
known kind - the tree's place on the container, gone, and the form's through the span; a
read through the pointer for one through the operator; a span declared in the hoisted
storage for the tree's temporary; the tree's spelling of a state's field (`this->_sm_f<n> =
_sm_base<n>`, its `get(simse_addressOf(this->_sm_f<n>), i)`), gone for the form's through
the field's own pointer; a place's temporary declared, or one fewer of them. The other 40
goldens are the same in content; a checkout's line endings had said otherwise. The first
classification left 52 lines out, and every one was read: all of those kinds.

**Found on the way.** Two. *A golden that carries a line number.* A field of a task's state
is named by its loop's line (`_sm_span_<root>_<line>`), so `stress/span-shapes`' golden does
not survive a line added to the case's source or cut from it - a comment's line included.
Its header, rewritten for this commit, is wrapped to the line count it had; a later edit of
the case's lines above its tasks rewrites the golden with them. *An option the driver does
not know is taken for a source* - `--span-hoist` now fails as `--span-hoist:1:1: error:
expected 'package' declaration` - and the report should name the option.

**Measured.** The compiler's own C++ is 128,621 lines and 4.38 MB, 117 lines more than the
compiler before's emission of these sources (128,504). In its own emission, every module a
root as the readings take it: 165 conversions into a slot, 81 places through the span (56
through a slot, 25 through the fallback's temporary), 209 reads and places through a slot's
pointer (153 reads, 56 places), two calls that hand the span's address to the operator's
family (`equals`, in `ilLiteralNode`), as at the twenty-third commit, and no field of a
state. Over the corpus's 145 cases that emit: 111 conversions into a slot, 41 places through
a span, nine fields of a state, 240,635 lines. The self-transpile is at 4,282 ms at best and
4,284 at median against the published compiler's 4,378 and 4,419, three runs each. The
corpus is 218 cases, 53 with an emission golden. Verified: `bun tools/stress.js` -
**218/218** with the emission goldens, **218/218** with `--for-walk --verify-il`; the
self-compile under the verifier, the walk off and on, no finding; the bootstrap fixed point
holds.
## A loop that takes nothing is not bound (2026-12-20)

**Status: a decided root of which the loop holds no read the rewrite takes binds nothing,
and the trace says `nothing taken`; a number is spent only on a binding that takes a read.**
The tree's habit, kept to the twenty-fourth commit so that the two traces could be compared,
went with it: there is nothing left to compare.

**What was wrong.** The classifier weighs a root and the proof accepts it; the rewrite then
takes the loop's reads of it - an element read whole in an expression, an element's address
(`ilSpanReadTaken`). A root may be accepted of which the loop holds no such read: every read
of it in the loop is an argument a call takes by value, an element write, or a value that
feeds one - the three the rewrite keeps on the container. For such a root the pass made
nothing (`ilSpanApply` skips a binding with no reads) but spent a number and traced
`bound _sm_span<n>`: on the compiler's own sources at the twenty-fourth commit the trace
answered `bound` 299 times and 165 of the numbers reached the emission - 134 said bound
where nothing was bound, nine of every twenty.

**The rule.** In `ilSpanHoistBody` the reads a decided root takes are found first; a root
with a read taken is numbered, traced `bound`, and its reads marked; a root with none is
traced `<root> -> <conversion> nothing taken`, numbered not at all, and appended to the
bindings with no reads, as before. The fallback answers the same: its bare conversion is
traced where there is a read to put it before, `nothing taken` where there is none (17 of
the compiler's own had none). The reading before a task's class is written marks and traces
as the body pass does, and spends no number, as before. The classifier is not touched: the
proof says whether a span *could* be bound, and what the loop leaves to take is the
rewrite's to count. `ai/building.md` names the trace's fourth shape.

**Read.** The compiler at `9fe250a` against this one on every corpus case with its own
arguments, the slots' numbers set aside (`_sm_span<n>` to `_sm_span`): the 145 that emit are
byte-identical; with the numbers, 15 are renumbered and the rest the same. The trace on the
compiler's own sources: bound 167, `nothing taken` 151, refused 434, the fallback 47 (64
before: 17 of them with nothing to take). Of the numbers bound, one names a slot the
emission does not make under that name - `ilSpanSourceName`'s, which the emitter's later
passes rename to a temporary (`_sm_expr1`), read by the operator's call.

**The goldens.** Five of the 53 change, 152 lines, each in a `_sm_span`'s number and nothing
else: `span-shapes` (101 lines), `span-place` (31), `minui-layout` (13), `strings` (4),
`objects` (3). Each was rewritten from the harness's output after the corpus passed with the
goldens off, and read by that rule: with the numbers set aside, the golden and the emission
are the same text. The other three that hold a `_sm_span` are untouched: no loop that takes
nothing stands before a bound one in them.

**Measured.** The compiler's own C++ is 128,660 lines and 4.38 MB (4,384,305 bytes, 147
fewer than the compiler before's emission of these sources, the numbers being the shorter).
In its own emission, every module a root: 166 conversions into a slot, 210 reads and places
through a slot's pointer, 81 places through the span, no field of a state. Over the corpus's
145 cases that emit the trace answers bound 120 times and nothing taken 147, refused 376,
the fallback 15: 111 conversions into a slot in their emission, 240,635 lines. The walk
moves the compiler's own emission from 136,987 to 137,679 lines, every module a root, and
from 128,660 to 129,379 by its own roots; the fixed point holds both ways. The
self-transpile is at parity (11,541 ms at best and 11,564 at median against the published
compiler's 11,520 and 11,747, three runs each), the machine at its slow speed for this run:
the same reading was 4,282 against 4,378 the commit before. The corpus is 218 cases, 53 with
an emission golden. Verified: `bun tools/stress.js` - **218/218** with the emission goldens,
**218/218** with `--for-walk --verify-il`; the self-compile under the verifier, the walk off
and on, no finding; the bootstrap fixed point holds, the walk off and on.

## The flip: the walk is on by default (2026-12-21)

**Status: the for-walk runs for every compile.** `--for-walk` is gone - refused by name, as any
option the driver does not know is - and `--no-for-walk` turns the walk off: the escape hatch if a
walk is ever wrong, as `--no-borrow` is for a borrow. The plan's step 9 is in; the flip was its
last piece ("Order of work", the fifth; "Measurement and acceptance", the fifth).

**Why now, and what was read first.** The flip waited for two readings: the corpus with the walk
on by the twin on Linux, and the walk's cost in transpile time at the machine's fast speed. The
Linux run has not been made - this machine has no WSL - and by the owner's decision the flip does
not wait for it: Linux is taken to work as it does with the walk off, and the twin's run with the
walk on is the reading this record does not carry. The time was read on the published compiler
(`f02c204`'s), by the compiler's own roots, nine alternating pairs, twice: at the machine's slow
speed (12 to 15 s a run) the self-transpile is 14,887 ms at the median with the walk off and
15,325 with it on, best 3,646 against 12,432; at its fast speed, 5,266 against 5,375, best 4,092
against 4,236. The walk costs two to three per cent of the median, within a pair's spread.

**What moved.** `ilForWalkFlag` is `true` and the driver's arm is `--no-for-walk`; the usage line
says so, and the comments that named the flag say what they mean. The eleven cases that carried
`--for-walk` in their `compiler-args` do not: `for-walk`, `for-walk-pointer`, `for-walk-yield` and
`for-template` carry none now, the other seven `--verify-il` alone (`for-walk-callee` its
`--module` too). **The loop** (`tools/iterate.js`, the twin's `tools/iterate/Iterate.cs`): its
first corpus pass runs under `--verify-il`, the goldens compared, and its second is the corpus
with the walk off (`--no-for-walk --verify-il`, writing `stress/.work/nowalk/`), comparing what
each program does and no golden. Before the flip the second pass was the walked corpus, so no pass
verified the default path's IL; now each pass verifies its own form. `ai/building.md`,
`ai/status.md` and `stress/README.md` say the loop as it is.

**The default path is what the flag's was.** The new compiler's emission equals the published
compiler's under `--for-walk`, byte for byte - `for-walk-form`, `for-walk-suspend`, `task-chain`,
`linq` and `strings`, each with its own arguments - and under `--no-for-walk` it equals that
compiler's default (`collections`, `strings`, `task-chain`, `linq`). Over the corpus's 145 cases
that emit, with the walk on: 238,062 lines and 15,505 definition heads (a column-0 signature
ending in `) {`) - the ledger of the twenty-fourth commit, to the line. The compiler's own C++ is
129,397 lines and 4.39 MB (4,386,717 bytes) by its own roots, against 128,678 with the walk off: a
refused loop keeps its machine, and a walked one gains the counter.

**The goldens.** Eleven of the 53 move, 30,728 to 30,072 lines, all smaller but
`yieldable-receiver` (2,157 to 2,163): `minui-layout` (10,580 to 10,534), `span-shapes` (3,798 to
3,747), `collections` (3,011 to 2,935), `strings` (2,767 to 2,667), `span-place` (2,363 to 2,311),
`machines` (1,691 to 1,639), `yield-lambda` (1,264 to 1,198), `for-promote` (1,144 to 1,042),
`yield-block` (1,009 to 943), `span-reference` (944 to 893). Each was rewritten from the harness's
output after the corpus passed with the goldens off, and read hunk by hunk; every line that moved
is of the walk's kinds: a machine's class, its `advance` and `tryAdvance`, its wrap and its
prototypes gone - the largest hunks, 90 lines each in `collections`, `for-promote` and `strings`,
hold both span machines whole; a loop's machine local gone and its header the counter walk's, the
counter set to -1, the bump at the top of the header, the test against the span's `len`, the read
through its pointer (`collections`: 28 of its 30 loops); a declaration line regrouped as a counter
joins it or a temporary leaves it; the span's `get` and `set` operators gone where nothing reaches
them; and in `span-shapes` two `_sm_span` numbers, 22 and 23 down to 21 and 22, a loop before them
no longer numbering one. The other 42 goldens are the same.

**Verified.** With the new compiler: `bun tools/stress.js` with the verifier on and the goldens
off, **219/219**; the 53 goldens then compared with the harness's output, 53 the same; the corpus
with the walk off and the verifier on, **219/219**. The self-compile under the verifier, the walk
on and off, no finding, and the verifier does not move the emission. The bootstrap fixed point
holds with the walk on: a compiler built from the walk's own emission transpiles to the same
bytes. The self-transpile is a little behind (3,881 ms at best and 4,129 at median against the
published compiler's 3,949 and 4,017, five alternating pairs) - the walk's cost, as the reading
above has it.

## The reach is read off the held units (2026-12-29)

**What moved** is where the two collections read. The first reach counted a template's two
calls over the *syntax* - the walk's `collectNames` over every body, `cgCountForTemplates` over
each planned declaration - and the second asked the syntax again. The lowerer stamps the two as
it meets the parser's marks now (`IlBody.forWraps` and `forSteps`); the reach folds a unit's
stamps into the first collection's counters (`forTemplateCalls`, `cgReachWrapNames`) and takes
the unit's facts (`IlReachFacts`, `src/linear/ReachIl.kt`) for the second, and
`planProgramBodies` sums the stamps of the functions it plans (`ilReachTemplates`) instead of
walking their declarations. A template's name is *gone*, as before, when its wraps and steps
outside the planned declarations, its calls in the planned forms and its other calls come to
nothing together - and the other calls are the ops' count of the name less the stamps
(`IlReachFacts.otherCalls`), a read of the name as a value beside: a walked loop and an ordinary
call of the same name in one program keep the name reached. The round rule above
(`cgReachHoldCount`, a prelude loop counted once per round of the closure) is not needed on the
form - a body's facts are folded on the round that first reaches it, and not again.

**Two things the move found.** The second collection starts from the sets the first left,
seeded with the forms' calls (`ilCallsSeen`) - and the first build of the reach off the held
units reset them in the second collection too: `yield-for` did not compile, `atPtr` missing, a
name only the walk spells. The reset is the first collection's alone now. And a prelude function
handed by name (`sort(compareLessThan)`) was reached by the walk as a bare name: the lowerer
records it under the empty package (`noteValueName`), and the reach reads that.

**Read on the corpus:** 244/244 under `--verify-il` with the goldens on, and 244/244 with the
walk off; 53 goldens re-pinned, each net smaller, all of the reach's own and none of the
walk's (the record: `impl_specs/capability-matrix.md`, the 2026-12-29 reach entry). The names
the sections above spell - `collectProgramNames`, `collectNames`, `cgCountForTemplates`,
`cgReachHoldCount` - are in git history, not the tree; `cgReachWrapNames` is still the set,
filled from the stamps.