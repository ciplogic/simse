# The for-walk: the span machine flattened where it is redundant

Status: landed under `--for-walk` (2026-10-26). The rule the flag states is one line:
**an item that is span-aware iterates directly over its span; anything else keeps the
yieldable machine.** Span-aware is `List`/`Array`/`Str` (through `spanForAt`'s
conversion), a `Span`/`StrView` value, and a `Range` (`a until b`, `a..b` - spelled
through the yieldable machinery, semantically the counter). Not span-aware - a
generator's `..T`, a user type's `iterValues`, a `Dictionary`, a `SteppedRange` (its
machine branches on the step's sign) - keeps the machine, byte for byte. The refusals
that remain are correctness, not preference: a yielding body, a root the loop rebinds.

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

`--for-walk`, default off:

- **off (the default)**: the desugar is exactly today's, byte for byte - the checked-in
  emission goldens, the published bootstrap chain and the fixed point are untouched;
- **on**: new stress cases carry the flag in their `compiler-args` with their own
  `expected.cpp.out` goldens - `for-walk` (value and indexed forms), `for-walk-pointer`
  (the `*v` form, a write through the loop variable reaches the container), and
  `for-walk-yield` pinning the *keep-the-machine* side of the contract: a generator
  receiver and a yielding body must come out unchanged by the pass;
- the loop (`bun tools/iterate.js --full` - the dotnet twin's pool) validates the default
  path, and since 2026-11-27 the flag path too: the whole corpus once more with
  `--for-walk`, comparing what each program prints and no golden (`stress.js`:
  `--compiler-arg`, `--work-sub`, `--no-emission-golden`; the twin's `walk` step). Its
  first whole run was 163 of 164 - "The indexed range's index", below.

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
   stays default off (the Linux twin has not confirmed a flip), a program opts in per
   build.
4. The honest failure clause is answered: the machine was not free (sum, the
   self-transpile), and the walk is not free either (particles) - the table is the answer
   to both.
5. The default flip (Linux first), then the flag's deletion - pending the twin.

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
5. The default flip (Linux first), then the flag's deletion.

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
