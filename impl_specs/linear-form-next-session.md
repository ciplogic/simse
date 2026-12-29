# The linear form: what is left

Status: steps 1–13 of the old-code removal are done, and so is the plan that followed them,
`impl_specs/il-only-plan.md` (2026-12-29): no body analysis reads the parser's tree. Their
records remain in git history and in `impl_specs/capability-matrix.md`; this file lists only
what is still open.

The linear form is the only codegen. Every body is lowered by `LinearFormLower.kt` (with
the kits in `LinearFormMachine.kt` and `LinearFormTask.kt`), the reach and the
optimizer/const/escape/async/concat/fresh-handle/sret analyses read the held units, and the
spelling is `IlPrint.kt`/`IlEmit.kt`. The parser, sema's names/checks, and
declaration/type emission remain syntax-based by design: what still reads the parser's tree
is declarations - signatures, fields, bases, statics' types, type nodes - and the lowering
itself.

## What is left

- **`EscapeIl` overloaded operator operands**: a declared `plus`/`get`/`set`/`compareTo`
  receives operands through a `BinaryOp`/`GetIndex`/`SetIndex`/`IndexAddr` record, and the
  scan does not treat those operands as events (it is name-keyed). The real fix is a row
  per declaration using the record's `declAt`, not a name-keyed patch.
- **Dot-form generics** (`fun List.firstOr<T>`): refused inside the body and at the call
  (parser receiver/unifier hole).
- **For-walk coverage**: 105 loops are not of the walk's shape (stepped ranges, a machine's
  own iteration); a real iterator's machine stays a contract (`for-walk.md`).
- **A converted range-for keeps machines in the program around it** (found by the
  token-diet branch, deferred): a `while (i < n)` counting loop converted to
  `for (i in 0 until n)` in code that is compiled *into* a program - the prelude
  (`src/rtl/resources.kt`'s `resourcesInstall`) or a module - moved every corpus golden
  whose program walks a `0 until` loop to its machine form (`Range` and `until` emitted,
  the loop counting through the machine's fields), with `--diagnostics walk` traces
  identical between the two compilers. The suspicion is the lowered range-for's `until`
  call entering `IlReachFacts.calls` as an other-call, so the second reach's gone-template
  logic keeps the machine - but the traces say the walk decided the same both ways, so the
  channel is not found. Those loops stay `while` until it is. Conversions inside the
  compiler's own `src` (not compiled into corpus programs) are unaffected.
- **Small:** the machine's two speeds (cause not found); the compiler's time is quadratic
  in a body's nesting depth; the Linux run has not been taken (`docs/building-on-linux.md`).

## How a slice is validated

- `bun build.js --fast`
- corpus, goldens on: `bun tools/stress.js --jobs 8 --keep-going --compiler-arg --verify-il --quiet`
- corpus, walk off: `bun tools/stress.js --jobs 8 --keep-going --compiler-arg --verify-il --work-sub nowalk --no-emission-golden --compiler-arg --no-for-walk --quiet`
- self-compile under the verifier: `bun build/s2/self.mjs ./simse.exe build/s13/self.cpp --verify-il` (0 stderr bytes)
- fixed point: copy `self.cpp` to `build/s2/e1.cpp`, `bun build.js --fast --cpp build/s2/e1.cpp --exe build/s2/e1.exe`, then `bun build/s2/self.mjs build/s2/e1.exe build/s2/e2.cpp --verify-il`; `cmp -s build/s2/e1.cpp build/s2/e2.cpp`
- full loop: `bun tools/iterate.js --full --quiet` (both corpus passes under `--verify-il`)

Validate one change at a time. Every `.kt`/doc source is CRLF; write scripts with
`newline=''` or run `python build/flip/crlf.py <files>`. Read changed goldens and classify
them before re-pinning; do not `--update` blindly. Do not run two validations concurrently.
Refresh the bootstrap at a working milestone (`bun build.js --bootstrap --no-compile`,
`bun tools/bootstrap.js --quick`, commit in `../simse_bootstrap` as
`Bootstrap refresh: <subject> (with the source commit <hash>)`).

## Leave alone

- `git stash list` shows `stash@{0}: On main: wip: in-place simplifier (F1)`. Not this
  work's; do not apply or drop it.
- Worktrees `build/probes/review/wt`, `build/probes/review2/wt`, `C:/tmp/old_ring` are not
  this work's.
- Never weaken the fixed point, and never hand-edit the published bootstrap
  (`ai/contributing.md`).
