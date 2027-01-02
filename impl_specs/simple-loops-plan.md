# Simple loops: recognize them, and give the backend the shape it iterates fastest

Status: plan only (2027-01-02). Nothing here is implemented; the branch `perf/simple-loops`
holds this file for the session that does the work. Code references are to `main` at
`a800552`.

## Why

MSVC's auto-vectorizer is picky about a loop's *shape*, not only its widths. The emitter
writes every loop in the goto form (`L:; test; if (!(t)) goto Lend; body; step; goto L;`),
and the same loop compiled by hand as a C++ `for` ran 25% faster on bench `sum` (103 to
77 ms, either counter width; `/O2 /Ob3 /GL`, the bench's flags). The index widths
(`impl_specs/linear-il.md`, "The index widths") were chased through the same maze: a
widened loop is refused over a bound temp in the header (reason 1302), a 32-bit counter
under `/GL` over a known trip count (1300), and the `for` shape takes both widths.

Evidence, all on bench `sum`'s inner scan (`for (x in vals) total += Int64(x) ^ Int64(p)`),
medium size, medians of 5 interleaved runs:

| the loop as emitted | counter | MSVC | ms |
| --- | --- | --- | ---: |
| goto, bound read inline (today) | `Int` | vectorized | 103 |
| goto, bound through a temp, test in a Bool temp | `Int64` | refused, 1302 | 140 |
| goto, bound inline, test in a Bool temp | `Int64` | refused, 1302 | - |
| goto, bound inline, `if (!(i < len))` directly | `Int64` | vectorized | 105 |
| `for (i = 0; i < span.len; i++)` | either | vectorized | 77 |

Two separate effects: the widened *bound temp* costs 35%, and the `for` shape gains 25%
independently of widths. The second is the larger, and the untuned bench rows all sit in
the goto form.

## What a simple loop is

A loop the form can name by its parts, so that the emitter may print it as
`for (init; cond; step) { body }` with the same meaning:

- **One counter slot** `c`, written once before the header on every path to it (`c = k`,
  any initializer), stepped exactly once in the latch by the built-in `+`/`-` with a
  literal (`c = c + 1`, `c += n`, `c--`), and written nowhere else in the loop.
- **One condition** in the header block (label to first jump): a built-in comparison of
  `c` against a literal or a slot the loop does not write (`<`, `<=`, `>`, `>=`, `!=`),
  feeding the header's exit jump - directly or through a `Bool` temporary whose only read
  is that jump.
- **One entry** (the preheader's fall-through; no other jump to the header), **one exit**
  (the condition's jump), the latch the last op of the body, and no jump either way across
  the loop's edge: nothing outside jumps into the body, nothing inside jumps out but the
  exit (a `return` inside is fine - it means the same in a `for`).
- **A derived counter**: the for-walk's range shape is `iw = -1; L:; iw = iw + 1;
  p = from + iw; p <= to`. With `iw` read nowhere but that sum, `p` is the counter
  (`p = from`, step 1) and `iw` is not printed. `ilSpanLoops` (`SpanHoistIl.kt`) already
  finds the loops; `facts.writes`/`readers` and `ilForJumpers` give the rest.

Three shapes cover the corpus and the bench: the for-walk's span walk
(`iw < span.len`, bound loaded in the header), the for-walk's range walk (above), and the
hand-written `while (c < bound) { ...; c++ }` where the bound sits before the loop.

## Design

**Keep the IL goto-based; derive a loop table at emission.** Every pass reads one
instruction at a time (`impl_specs/linear-il.md`), and none may learn about scopes. A
recognition step after the for-walk - where the loops are final - builds, per body, the
list of simple loops: counter, init op, condition op, step op, header label, latch op,
exit target. The emitter (`IlEmit.kt`, a forward walk over ops) consults it: at the init
op it prints `for (init; cond; step) {`, skips the header's label, condition and exit
jump and the latch's step and back-jump, indents the body, and closes the brace at the
latch. `--showLinearRepresentation` and `--verify-il` stay as they are (the table is
derived, nothing is rewritten), and `--no-for-shape` is the hatch.

What goes in the condition text: the comparison itself, with a loop-invariant bound read
inline (`i < span.len`) as the `Int` emitter folds it today. Header statements that feed
the test and must run every iteration (a bound temp the loop writes, `p = from + iw`) are
either eliminated by the derived-counter rule or spelled in the condition as a comma
expression - the prototype decides which, by measuring; a comma condition is legal C++ and
may be exactly what MSVC refuses.

The for-walk could mark the loops it makes instead of leaving them to recognition; it
knows `from`, `to`, step and inclusivity. Prefer recognition first: one rule for every
loop, the walk included, and the mark can follow if recognition misses.

**Alternative, rejected for now:** rewriting the IL into a structured loop instruction.
It touches every pass and the verifier for the same emitted bytes.

**Beyond `for`:** for a span walk, the pointer form (`for (T* p = s.ptr, *e = p + s.len;
p != e; ++p)`) beside the flat counter walk the for-walk makes (`impl_specs/for-walk.md`).
Measure it in the prototype next to the index form; take it only where it wins.

## Steps, each with its gate

0. **Prototype on text, before any compiler change.** A script over the bench ports'
   generated C++ (`bench/run.js` transpiles them) rewrites the three shapes into `for`
   and times all sixteen rows, with `/Qvec-report:2` for the verdicts. Gate: at least
   three rows gain 5% or more and none loses; otherwise stop here with the table.
1. **The recognition step, printing only.** The table, and `--showLinearRepresentation`
   printing it per loop (accepted, or the first refused condition). No emitted byte
   moves. Gate: the corpus byte-identical, 251 cases.
2. **Emission behind `--no-for-shape`, default off.** Gate: the corpus with the shape on
   passes every case's stdout (`--compiler-arg`), goldens untouched.
3. **Default on.** Every golden with a simple loop moves - most of the 58. Review them
   with a script that normalizes both forms to one token stream and must report no
   difference, then by eye on the rest. Bench (`run.js`, and `run-linux.js` under g++
   and clang++: they must not lose either), self-host, the bootstrap fixed point.
4. **Re-measure the index widths on the `for` shape.** `sum` vectorized at both widths
   there; if the `for` shape makes MSVC take the widened for-walk loops, the held-bound
   rule relaxes and bench `blur`-like stencils written as `for (x in 1 until w - 1)`
   gain too. Each relaxation is its own commit with its own A/B.

## Risks

- **Mis-recognition changes meaning.** A jump into a loop from outside (a preheader the
  LICM or the for-walk made), two exits, a counter written under an `if`, a nested loop
  sharing the outer header as its exit (`sum`'s inner loop does). Each refusal gets a
  stress case that pins the goto form (`stress/for-shape-*`), beside the cases that pin
  each accepted shape.
- **MSVC's taste is not a specification.** The Bool temporary alone turned 105 into
  "refused" in one shape and cost nothing in another. Keep the hatch, and record every
  measured shape in `impl_specs/linear-il.md` as the index widths do.
- **Other backends.** g++ and clang++ like the goto form well enough that nothing may
  move there; that is acceptable, but a loss is not.

## Not in this plan

LICM hoisting a header's bound load into a preheader (it would change the held-bound
picture on its own), and anything on the vectorizer's 32-bit index temporaries beyond
what the index widths already do.

## Step 0 verdict (2027-01-02, this branch): GATE NOT MET - stopped with the table

`tools/proto-loops.mjs` is finished: it transpiles each port, recognizes the shapes above
in the emitted C++, rewrites them into `for` (a nested walk exits with `goto` to the
enclosing header; header bound reads hoist once; refused: a second `goto` to the header -
a continue - any label in the body, a step that is not the body's last statement - a
decrement-first loop, which one rewrite turned into an empty `for` - and header work the
body writes), builds both with the bench's flags and times interleaved; a row whose
output disagrees is dropped. Fifteen ports rewrite and agree; `calc` drops its
decrement-first scan loop and, with the adjacency rule, keeps it goto.

The quiet-machine gate over all sixteen (5 interleaved reps, base rows at their quiet
levels): **no row gained 5% or more, nine lost 1-5%** (`bintrees` -5.0% the largest
gain, `blur` +2.7% and `words` +2.0% the larger losses). The kernel-only check on `sum`
- only the span walk rewritten, the rest of the port untouched - gave 119 against
124 ms, -4%, where the same shape had measured -25% the day before (103 to 77 ms). That
earlier number did not reproduce; on this evidence the `for` shape is neutral to
slightly negative whole-process, and the emitter change is not worth it. The branch
stops here; the tool stays for whoever picks the question up again.
