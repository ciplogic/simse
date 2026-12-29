# The linear form: what is left

Status: steps 1–13 of the old-code removal are done. Their records remain in git history
and in `impl_specs/capability-matrix.md`; this file lists only what is still open.

The linear form is the only codegen. Every body is lowered by `LinearFormLower.kt` (with
the kits in `LinearFormMachine.kt` and `LinearFormTask.kt`), the optimizer/const/escape/
async/concat/fresh-handle/sret analyses read the held units' ops, and the spelling is
`IlPrint.kt`/`IlEmit.kt`. The parser, sema's names/checks, and declaration/type emission
remain syntax-based by design.

Detailed implementation plan: `impl_specs/il-only-plan.md`.

## What is left to reach an IL-only body pipeline

### 1. The reachability walk (`collectProgramNames` / `collectNames`)

`src/codegen/CgEmitType.kt` is the last large syntax walk over bodies. It walks every
program module and every reached prelude body's declaration tree and fills:

- **String literals**: `ExprStrLit` nodes are added to `this.literals` during the walk
  because the string table is sorted/written before the body pass. `collectResourceLiterals`
  also adds resource literals; `literals.sort()` and `emitStringTable()` then run.
- **Reached names**: calls (`ExprCall`), bare function names in argument positions,
  operator names synthesized from `ExprBinary` when either operand is stringy
  (`reachOperandStringy`), `initByValue` names, member-call native symbols resolved from
  receiver types (`staticCallSymbol` + `reachLocalTypes` / `cgOracleTypeIn`), and
  `cgSpanIndexed` from an `ExprIndex` over a plain name.
- **Reached types**: `collectTypeNames` over type nodes; base names from the `DataClass`
  attribute; a `Param`/`Field` local-type map; inferred local types from `cgOracleTypeIn`
  over initializer expressions.
- **For-walk reach**: `forTemplateCalls` / `forOtherCalls`, wrap names
  (`cgForMachineDecl`, `cgForWrapNameOf`, `cgForStepCall`, `cgForWrapNext`), the planning
  counter `cgCountForTemplates` (`CgReach.kt`), and the second collection
  (`reachAfterWalk`). This part runs because planned forms are not known until
  `planProgramBodies` dry-runs the declarations; `reachAfterWalk` re-collects from syntax
  and adds the planned forms' IL call names as seeds.

Related helpers that go with this move:

- `cgOracleTypeIn` (`src/codegen/CgExpr.kt`, ~208-line file with the type predicates) is
  used by the reachability walk for AST expression types; once the walk reads held units it
  should have no body-expression caller.
- `reachOperandStringy`, `collectTypeNames`' body/declaration walk, `reachLocalTypes`, and
  `cgSpanIndexed` are reachability-only.
- `CgReach.kt`'s `cgCountForTemplates` walks declaration AST for template call counts; the
  planned lowering already knows its calls, so it can replace the syntax count.

**Entanglements to resolve first:** the constant scan (`ilConstScanForm`) filters prelude
bodies by `reachesPreludeBody`, while reachability should read the held units those bodies
produce; the reach also runs before `collectAsync` (task runtime reach), `ilReachTaskRuntime`,
the string table and the resources table. The plan needs an order where lowering every
needed body does not depend on the reach that the call graph is supposed to decide (e.g.
lower prelude candidates or split declaration facts from bodies, then fixpoint the reach
over held units).
`collectProtocolReach` also inserts reach facts before `collectProgramNames` and reads the
protocol declarations; it stays declaration-based but must run before the reach fixpoint.

### 2. `ilConcatPoolLiterals`

`src/codegen/IlConcat.kt` still walks the concat helper declarations' AST
(`ilConcatPoolLiterals`) to add their string literals to the pool. The helper units are not
lowered yet when `ilConcatReachScan` runs (the scan runs after `ilConstScanForm`), so the
replacement is either to lower/keep the helper units and take their literals from the form,
or to record literals in the body as they are lowered (`IlBody` pool / literal table).

### 3. Open gaps not about syntax walks

- **`EscapeIl` overloaded operator operands**: a declared `plus`/`get`/`set`/`compareTo`
  receives operands through a `BinaryOp`/`GetIndex`/`SetIndex`/`IndexAddr` record, and the
  scan does not treat those operands as events (it is name-keyed). The real fix is a row
  per declaration using the record's `declAt`, not a name-keyed patch.
- **Dot-form generics** (`fun List.firstOr<T>`): refused inside the body and at the call
  (parser receiver/unifier hole).
- **For-walk coverage**: 105 loops are not of the walk's shape (stepped ranges, a machine's
  own iteration); a real iterator's machine stays a contract (`for-walk.md`).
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
