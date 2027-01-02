# Next investigations: what this cycle left open

Status: plan only (2027-01-02). Ideas from the simple-loops and index-widths work
(`impl_specs/simple-loops-plan.md`, `impl_specs/linear-il.md`), ranked by what the
measurements here suggest. Each carries its own cheap experiment and gate; none is
committed to. Read `impl_specs/simple-loops-plan.md` first for the measurement
discipline this cycle paid for.

## 1. Hoist the header's bound load, and the widened for-walk loops may vectorize

The index widths stop at the held-bound rule: a counter whose bound is *loaded inside
the loop* (`_sm_lw = span.len` in a for-walk's header) stays `Int`, because MSVC
vectorizes that loop at 32 bits and refuses it widened (bench `sum`, 103 against
140 ms). But the refusal is about the load, not the width: LICM (`src/linear/LicmIl.kt`)
already hoists header reads whose slots the loop does not write, and a `.len` load
qualifies - the loop writes neither the span nor the length. Hoisted, the bound becomes
a preheader value, the header holds only the compare, and the widened loop may be taken
(reason 1302 was reported against exactly this shape). The payoff: bench `blur`-like
stencils written as plain `for (x in 1 until w - 1)` take the widened widths without a
tuned ByteView port.
Experiment, text first: hand-hoist the bound load in the generated C++ of two or three
ports, `/Qvec-report:2` and time. Gate: the widened loop vectorizes and wins; then the
compiler change is one LICM case with its stress cases.

## 2. Attribute the for-shape deltas per loop, not per row

The for-shape gate failed on row totals (`impl_specs/simple-loops-plan.md`, step 0) -
but the rows are sums of unlike phases. `bintrees` (-5.0%) and `graph` (-1.8%) liked
the shape, `blur` (+2.7%) and `words` (+2.0%) did not, and `sum`'s kernel-only rewrite
gave -4% while the same row's all-loops rewrite gave -1%: the non-kernel rewrites
(setup, checksum, prelude) are inside every number. Phase-time the ports the way
`build/vecprobe/blur-u8t` does (setup / kernel / sum) and re-run the rewrite per phase.
Gate: if some phase consistently gains 5% or more, the emitter change becomes "shape
the loops of phase X" and step 0 re-runs with that scope; if none does, the branch is
rightly dead.

## 3. The pointer form, still unmeasured

The one shape the plan named and nothing tested: `for (T* p = s.ptr, *e = p + s.len;
p != e; ++p)` over a span walk, next to the index form. MSVC's strength-reduction may
already produce it from the index form (the disassembly would say - `lea`/`inc` against
`movsxd`+load); if it does not, the pointer form removes the widening question entirely.
Experiment: same method as step 0, one script, three shapes per walk. Gate: a phase or
row wins 5%, else record and move on.

## 4. Why did the widened-loop refusal reason say do-while?

MSVC reported reason 1302 for the widened `sum` loop; the documented meaning of 1302 is
"loop is a do-while", but the loop is test-at-top. Either the reason codes are
misattributed in this MSVC version or the goto form reads as do-while to its
classifier - and the `for` form of the *widened* loop was refused 1302 as well while
the `Int` form vectorized. A short study (rewrite the widened loop in every legal C++
shape, record which give which reason) would say what the vectorizer actually keys on.
Gate: a shape where the widened loop vectorizes that the compiler can emit; that would
relax the held-bound rule without LICM.

## 5. Nothing is measured past SSE2

Every number this cycle (blur's 4-pixel `movd`/`punpck`/`paddd` loop included) is the
MSVC default target. `/arch:AVX2` doubles the lanes and the bench sets no `/arch`.
Experiment: build the bench rows with `/arch:AVX2` (and the C++ rows the same) once,
`run.js --filter blur --filter sum --filter particles`. Gate: if the ratios move, the
bench's flags are a decision worth making deliberately (`bench/README.md` records the
flags); if the ratios stand, record that too.

## 6. Pin the widened counter's overflow story

The index widths change an index-only counter's arithmetic from `Int` (32-bit wrap) to
`Int64`. The pass's argument is that every read is an index or feeds one, and an index
that wrapped would already be a broken program - but that argument deserves its stress
case, not just its comment: a counter multiplied and masked inside the loop
(`c = c * 2 + 1` then `& 0xFFFF` style), a compare against another widened slot, and
the same program compiled with `--no-index-widths`. Gate: one `stress/index-widths-*`
case whose stdout is identical both ways, with the reasoning written in its source
comment; if the two disagree, the pass has a real hole to fix.

## 7. The harness: phase timing and a load guard

Two tooling gaps cost this cycle real time. First, `bench/run.js` times whole
processes, so a kernel change hides behind a setup change (idea 2 exists because of
it); a `--phases` mode that prints the port's own setup/kernel/sum split next to the
wall time would make every future A/B attributable. Second, three runs this cycle were
invalidated by background load (base `sum` 466 ms against 112 ms quiet, deltas
compressed into noise, a false gate verdict nearly recorded): a load guard - pin the
quiet base rows in the repo, refuse to print ratios when a run's base drifts 10% - is
twenty lines and would have caught all three. Gate: none, it is tooling; the value is
every measurement after it.

## 8. The bootstrap refresh's flaky copy

`tools/bootstrap.js --quick --write` failed twice with `EUNKNOWN` (errno -4094) on
`copyFileSync` into the sibling checkout - a transient lock, cleared by a retry or a
copy-by-hand. A retry loop (or temp-file-plus-rename) in the tool closes it. Gate:
none; one command less to redo by hand each refresh.

## Not worth it, on this cycle's evidence

- The `for`-shape emitter change itself (step 0's gate failed; see
  `impl_specs/simple-loops-plan.md`).
- Widening the for-walk loops without first doing idea 1 or 4 - the refusal is
  measured, not guessed.
