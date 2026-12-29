# IL-only body pipeline: last reachability and literal work

Status: implemented 2026-12-29, in two commits after the remainder slice - the lowerer's
records (slice 1) and the reach off the held units (slices 2 to 6, switched in one validated
commit). The plan is kept as written, for what it weighed; what was built, and where it left
the plan's text, is the last section, "What was built". The symbols the map below names are
in git history, not in the tree.

This is the detailed expansion of `impl_specs/linear-form-next-session.md` as that file stood
before the work, section "What is left to reach an IL-only body pipeline".

Read first: `impl_specs/linear-il.md`, `impl_specs/linear-form-next-session.md`,
`ai/contributing.md`.

## Goal

Delete the remaining syntax walks that analyse bodies. After this plan:

- every body analysis (reachability, literal pooling, type reach, for-walk reach counters)
  reads the held units produced by lowering (`Emitter.ilHeldUnits`,
  `ilHeldMachines`, `ilHeldTasks`, `ilHeldStatics`), never the parser's statement tree;
- `collectProgramNames` / `collectNames` and their body-walk helpers are gone;
- `ilConcatPoolLiterals` is gone;
- the remaining AST reads are declarations/types by design: parser, sema, signatures,
  fields, statics, type nodes, and the lowering input itself.

Do not move declarations or the type checker. The target is the body analyses.

## Current syntax work to replace (map)

All line references are to the tree the plan was written on (2026-12-29, before the work);
search git history for the symbols.

| file / function | what it does now |
| --- | --- |
| `src/codegen/CgEmitType.kt:collectProgramNames` | Two-phase reach fixpoint. First `collectNames` over every program `input.module`, then closure rounds over reached prelude bodies and reached prelude native/extension declarations. Seeds `resourcesInstall`, profiler clocks, protocol reach, `initByValue` types; per round adds `Opt`/`Res` helpers from `referencedTypes`, prelude operators whose receiver type is referenced, `res` sections by symbol/name, then calls `collectNames(fn.decl)` for each reached prelude body. |
| `src/codegen/CgEmitType.kt:collectNames` | Walks every node of a declaration/body tree. Pools `ExprStrLit` into `this.literals`; records call names, bare function-name args, `initByValue`; records member-call symbols from receiver types via `reachLocalTypes`/`cgOracleTypeIn`; records `ExprBinary` operator names when an operand may be `Str`/`Span<Char>` (`reachOperandStringy`); records type names via `collectTypeNames`; records `DataClass` base names; `Param`/`Field` into `reachLocalTypes`; inferred local types from initializers (`cgOracleTypeIn`); `cgSpanIndexed` from plain-name `ExprIndex`; for-walk template call counts (`forTemplateCalls`/`forOtherCalls`, `cgForWrapNext`, `cgReachWrapNames`) for `cgForMachineDecl`/`cgForStepCall`/`cgForWrapNameOf`. |
| `src/codegen/CgEmitType.kt:reachOperandStringy`, `reachNameIsStr` | Query `reachLocalTypes`/`cgOracleTypeIn` to over-approximate whether a binary operand may be a string (operator prelude reach). |
| `src/codegen/CgEmitFn.kt:collectTypeNames` | Recursively inserts type-node names into `referencedTypes`; follows prelude type aliases. Used by `collectNames`/`collectProgramNames` and by declaration/signature reach. It stays as a helper for declarations and body `typeNodes`, but the body syntax walk calling it goes. |
| `src/codegen/CgExpr.kt:cgOracleTypeIn` | Semantic oracle query on an AST expression, used only by the reach walk (`reachOperandStringy`, local initializers, member receiver types). Delete when the reach no longer reads expression AST. |
| `src/codegen/CgReach.kt:cgCountForTemplates` | Walks a planned declaration's AST to count `ForTemplate="machine"` wraps and `ForTemplate="step"` calls for `reachAfterWalk`'s `plannedTemplates`; uses `cgForMachineDecl`, `cgForStepCall`, `cgForWrapNameOf`. |
| `src/codegen/CgReach.kt:reachAfterWalk` | Re-collects reach after `planProgramBodies` when the for-walk removed or changed template calls: resets `referencedNames`/`referencedTypes`, seeds from `this.ilCallsSeen`, re-runs `collectProtocolReach` + `collectProgramNames`, then unions kept reach. |
| `src/codegen/IlConcat.kt:ilConcatPoolLiterals` | Walks the concat helper declarations' AST (`strAddInt`/`strCountDigits`/`strBoolView`) to pool their string literals after `ilConcatReachScan` marks the trio reached (the helpers were not lowered yet). |

The held-unit scan already lowers every non-prelude body, every program static initializer,
and the prelude bodies `reachesPreludeBody` admits (`src/codegen/IlConstScan.kt`). It keeps
the lowerings in `ilHeldUnits` / `ilHeldMachines` / `ilHeldTasks` / `ilHeldStatics`.

## Target architecture

### 1. Lowering records the facts that exist only in the syntax

The lowerer is the only place that sees both the parser node and the IL. Add fields to
`IlBody` (or a small side table on `IlBody`; avoid parallel lists that passes can desync):

- `sourceLiterals: List<Str>` - source `ExprStrLit` texts exactly as the source walk pooled
  them (quoted source text, the same value `collectNames` adds to `this.literals`). Do
  **not** pool lowering-invented constants: `StringTable.spelling` deliberately emits an
  unpooled synthetic literal as `Str("...")`; pooling one changes emitted C++ and goldens.
  Record at every source-string lowering path (`into`/`intoAt`, expression/value lowering,
  default/argument paths), including static initializers and lambdas. The simplest exact
  rule: wherever the extractor lowers an AST node with `xmlKind(node) == ExprStrLit`, call
  `this.noteSourceLiteral(text)` before/after `literalOperand(text)`. Audit every
  `literalOperand`/`ExprStrLit` call site in `src/linear/LinearForm*.kt`.
- `spanIndexed: Bool` - set when lowering an `ExprIndex` whose receiver is a plain
  `ExprName`, or `ExprDeref` of one, matching the old `collectNames` rule exactly. This
  feeds `cgSpanIndexed` / `spanMachineReached` before span hoisting runs.
- `forWraps: Dictionary<Str, Int>` and `forSteps: Dictionary<Str, Int>` (or one
  `ForTemplateCall` list) - count the two parser-stamped template calls at lowering:
  - a `StmtVarDecl` with attribute `ForTemplate == "machine"` -> its initializer call's
    callee name is a wrap (`cgForWrapNameOf` today);
  - an `ExprCall` whose callee carries `ForTemplate == "step"` -> its callee name is a
    step (`cgForStepCall` today).
  The parser stamps these in `src/parser/ParserStmt.kt:parseFor` (around lines 520-570).
  Record them wherever statements/expressions are lowered (`LinearFormStmt.kt` var decl and
  `LinearFormCall.kt`/`LinearFormExpr.kt` call lowering), including calls inside lambdas
  (each lambda has its own `IlBody`). Do not count other calls here; the generic call count
  comes from the IL call ops.
- Add IL helper functions in `src/linear/` (near `LinearFormSig.kt`/`ilBodyValueUses`):
  - `ilUnitBodies(unit)` / iteration over `unit.body` and every `unit.lambdas` body
    (closures themselves carry types; inspect `IlClosure.captureTypes`/`paramTypes`/
    `returnType` in `src/linear/LinearForm.kt`).
  - `ilBodySourceLiterals(body, out)`.
  - `ilBodyReachTypes(body, out, types)` - collect type names from `body.typeNodes`,
    `IlBody.types` fallback parsing (head/generic/pointer names, resolve aliases as
    `collectTypeNames` does), `body.inferredTypes`, `IlMethod.returnType/valueType/argTypes`,
    `IlVar.typeIndex`, `IlClosure` types, and `CallCtor`'s type operand.
  - `ilBodyReachCalls(body, names, symbols)` - iterate `body.ops`:
    - `Call` / `SpanOf`: record operand `1`; `CallVoid`: record operand `0`; read
      `IlMethod` via `ilMethodOf` (`src/linear/LinearFormSig.kt`), add `method.name`, and
      `method.symbol` when nonempty; `method.packageName` is carried by the record/name
      tables where needed. `CallIndirect`/`CallIndirectVoid` have no method record: look at
      the callee slot's name and `ilNamedCallee` so a function value called through a local
      still records its name if the old walk did; a slot name that answers no declaration is
      harmless (`reachAfterWalk` already filters by `functionsByName`).
    - `CallCtor`: collect the construction's type from the type operand/body types.
    - add `body.namePackages.keys()` and `body.nameSymbols.keys()` (the value names the old
      bare-name and explicit-generic walk recorded), plus symbols from `nameSymbols`.
    - when a call's `method.name == "initByValue"`, mark `"initByValue"` reached (the
      existing `initByValueTypes.has(name)` rule in `collectNames`).
  - `ilBodyHasTemplateCall` / count helpers using `forWraps`/`forSteps`; `ilBodyCallCounts`
    for `forOtherCalls` (count call ops whose name is not in the body's wrap/step tables,
    plus bare value-name uses from `namePackages`/`nameSymbols` to match the old count's
    "bare name in an argument position" rule; only zero/nonzero matters to
    `reachAfterWalk`).
  - `ilBodyForTemplateCounts` returns the pair; `ilUnitForTemplateCounts` sums body and
    lambdas.

These helpers must be pure reads of the held unit; no pass runs before reach, so held
units are still pre-optimizer/pre-for-walk copies. Do not run the optimizer on them.

### 2. Reach from held units (replacement for `collectProgramNames`)

Write a new function, e.g. `Emitter.collectReachFromHeld(facts: *SemFacts)` in a new or
existing codegen file (keep `CgEmitType.kt` for declaration rules). It must reproduce the
existing reach fixpoint's observable outputs:

- `this.referencedNames`
- `this.referencedTypes`
- `this.literals` (only `sourceLiterals`, plus resource/concat literals as today)
- `this.forTemplateCalls`, `this.forOtherCalls`, `cgReachWrapNames`
- `cgSpanIndexed`
- `this.reachLocalTypes` disappears (see Slice 6).

Order inside the new reach pass:

1. `collectInitByValueTypes()` (declaration-only; keep).
2. Seed generated reach as `collectProgramNames` does today: `resourceStored` ->
   `resourcesInstall`, `profEnabled()` -> the three clocks, `collectProtocolReach()` (it
   reads function/protocol declarations, not bodies).
3. Lower the program bodies/static initializers that do not depend on reach, using the
   existing `ilConstScanFunction` / `ilConstScanStaticsGroup` logic. Collect their unit
   contributions into reach (`referencedNames`, `referencedTypes`, `literals`, template
   counters, `spanIndexed`). Keep the existing save/restore of `failed`/`error` around a
   lowering so an unsupported body is reported later at emission, not by the scan.
4. Fixpoint loop until no new name/type/held body appears:
   - apply the existing declaration-only closure rules from `collectProgramNames`:
     - `Opt`/`Res` helper names when `referencedTypes` has the type,
     - prelude `operator` declarations whose receiver type is referenced,
     - `res` section reach by symbol/name and its sibling section declarations
       (`reachedSections`),
     - reached prelude native/extension declarations: collect their signature type names
       (`collectTypeNames` on receiver/return/parameter type nodes - declarations, not
       bodies) and their symbols,
     - any other rule currently in `collectProgramNames`'s `while (changed)` body.
   - for every prelude function with a body that is `reachesPreludeBody(fn)` and is not yet
     lowered, lower it with the same `ilConstScanFunction` path and fold its unit's reach
     contributions in; mark it lowered so a function is lowered once.
   - lower newly reached prelude `static` initializer groups (`staticReached`) similarly.
   - `cgSpanIndexed` comes from the lowered units' `spanIndexed` flags.
5. Run `ilConcatReachScan()` against the lowered units. When it marks the trio reached,
   run the prelude-lowering fixpoint again so `strAddInt`/`strCountDigits`/`strBoolView`
   helper units are lowered and their `sourceLiterals` pool; the helper bodies' other
   reach contributions fold in as well.
6. Call `ilConstGlobalsBuild()` only after all bodies that the reach will lower are
   lowered (so the constant-global table is whole). Then leave literals sorting/string
   table emission to the existing later code (`collectResourceLiterals`,
   `literals.sort`, `emitStringTable`).

**Circularity and ordering.** Today `ilConstScanForm` filters prelude bodies by
`reachesPreludeBody`, while reach wants those bodies' calls. The fixpoint above resolves
the circle by lowering prelude bodies only when they become reached, in rounds, and never
lowering an unreached prelude body. The scan must happen early enough that the reach is
known before every consumer:

- `preludeText()` and `emitNativeDeclarations()` do not read reach (verify before moving);
  `sections.begin("includes")` is just section ordering. Move the const-scan/reach block
  before them (or keep includes before it if the emission stays byte-identical), then
  `ilReachTaskRuntime()` after reach, then profiles/strings/resources as now.
- `ilReachTaskRuntime`, `emitStringTable`, `emitResourceTable`, `computeEmittedTypes`,
  `emitStatics`, `emitFunctions`, `collectAsync`, `ilScanTasks`, `collectFreshHandles`,
  `ilEscapeScan`, `collectSretFns` all read reach/held units; keep them after reach.
- `collectAsync` seeds from declared `suspend` and uses `reachesPreludeBody`, so it runs
  after the initial reach exactly as today.
- `ilScanTasks` clears a task's plain held unit into `ilHeldTasks`; capture per-function
  for-walk template counts before `ilScanTasks` or store them on `Emitter` keyed by function
  index, so `planProgramBodies` can still ask them.

**Parity before deletion (recommended).** Add a temporary diagnostic-only mode (or a
`build/` probe script) that runs both the old `collectProgramNames` and the new
`collectReachFromHeld` on the same tree and compares the four sets/counters (and
`cgSpanIndexed`, `literals` entries) over the corpus and the compiler's own sources. Keep
the old code while parity is being fixed; delete it only after the comparison is empty
(or every difference is understood and classified). Do not ship both paths.

### 3. For-walk reach from IL metadata

`forTemplateCalls` and `forOtherCalls` today are filled by `collectNames`. Replace them:

- In the held-unit reach pass, aggregate every lowered body's `forWraps`/`forSteps` into
  `this.forTemplateCalls` (as the old reach did: only template call names are in
  `forTemplateCalls`; every other call/bare use in `forOtherCalls`). Record `cgReachWrapNames`
  from the `forWraps` keys.
- Store a per-function template count table while lowering (e.g. on `Emitter` keyed by
  function index) or fill a new `Emitter.functionTemplateCalls` dictionary. In
  `planProgramBodies`, replace `cgCountForTemplates(*fn.decl, *plannedTemplates)` with the
  sum of that table for the planned function indices. The lowering counts include lambdas
  and task/machine source bodies, matching the syntax walk's subtree.
- `reachAfterWalk`: replace the second `collectProgramNames()` with a reach pass over the
  already-held units that:
  - resets `referencedNames`/`referencedTypes` as now,
  - seeds from `this.ilCallsSeen` as now,
  - re-runs `collectProtocolReach` + the declaration closure rules,
  - walks held units and skips template calls whose name is in `cgReachGone`. Because a body
    may call the same name both as a template call and an ordinary call, use the recorded
    per-body `forWraps`/`forSteps` counts to drop at most that many occurrences per name;
    ordinary calls of the same name still reach. `cgReachRecounting` gates this exactly as
    today.
  - does not re-lower bodies; all reached prelude bodies were lowered in the first reach.
- Delete `cgCountForTemplates`, `cgForMachineDecl`, `cgForStepCall`, `cgForWrapNameOf`,
  and `cgForWrapNext` once no caller remains (`cgForWrapNext` is solely the syntax walk's
  state).

### 4. Concat helper literals

`ilConcatReachScan` currently inserts the trio's names after the scan, then
`ilConcatPoolLiterals` walks the helpers' AST. With the fixpoint above, after the concat
scan re-runs the prelude lowering loop, the helpers are in `ilHeldUnits`; pool their
`sourceLiterals` like any other lowered body. Delete `ilConcatPoolLiterals`. Verify the
concat cases whose strings are only in the helpers (`stress/span-reference`,
`stress/interp-*`, compiler's own sources) have the same string table as before.

### 5. Types and span flag details

- `referencedTypes` from held units: type names must match what `collectTypeNames` inserts
  (the head name of every type node, recursively; alias targets through `this.types`).
  Do not insert only the full type text `"List<Int>"`; consumers test `has("List")`,
  `has("Str")`, `has("Opt")`, `has("Res")`, and operator receiver names
  (`outerTypeName`). Use `typeNodes` when present; for nodes the lowerer stored as empty,
  add a fallback that parses identifier names out of `IlBody.types` and resolves aliases.
- Declaration types: keep walking declaration `AstXmlNode` fields for function signatures,
  `DataClass` fields/bases, statics and prelude native/extension signatures. That is not a
  body walk and stays.
- `spanIndexed`: set from the lowering flag across program and reached prelude units; do
  not mark `Span` itself in `referencedTypes` (the old rule deliberately did not).
- `initByValue`: include `initByValue` when a held unit calls a method named `initByValue`
  (or carries it in method records); `collectInitByValueTypes` stays declaration-based.
- Calls into `Str` operators: the IL carries the resolved operator record in
  `BinaryOp`/`GetIndex`/`SetIndex` (`operands[4]` / operator operand) and method records for
  explicit calls; verify by comparing reach over the corpus. If any spelling invokes a
  prelude body without a method record (the old `reachOperandStringy` gap), record that name
  at the spelling site (the pattern already used by `ilFuseConcatUnit`, `appendSymbol`,
  `IlPrintCall` reach inserts) or add an explicit operator-reach field to the body. Do not
  resurrect `cgOracleTypeIn`.

## Implementation slices

Each slice is one validated commit. Keep the tree green after every slice.

### Slice 1 - lowering metadata and IL read helpers (no behaviour change)

Files: `src/linear/LinearForm.kt`, `src/linear/LinearForm*.kt` (lowerer recording),
`src/linear/LinearFormSig.kt` or a new `src/linear/ReachIl.kt` for pure helpers.

- Add `sourceLiterals`, `spanIndexed`, `forWraps`, `forSteps` to `IlBody`; initialize in
  `ilEmptyBody` and the body factory (`LinearForm.kt:526`); preserve them if any body copy
  exists (grep `IlBody(`; only the empty/factory constructors exist today, but check).
- Hook lowering: source string literals, `ExprIndex` plain/deref receiver flag, and
  `ForTemplate` machine/step calls (including lambdas and static initializers).
- Add pure IL helper functions (`ilBodyReachTypes`, `ilBodyReachCalls`,
  `ilBodySourceLiterals`, `ilBodyForTemplates`, `ilBodyOtherCallCounts`) and unit wrappers
  over `unit.body` + `unit.lambdas` + `unit.closures`.
- Add a temporary dump under `--diagnostics codegen` or a probe to print the recorded
  metadata; no reach change yet.
- Validate: build, corpus both passes, `--verify-il`, self-compile, fixed point. Emission
  must be byte-identical.

### Slice 2 - held-unit reach in parallel, parity proof

Files: new reach code in `src/codegen/` (e.g. `IlReach.kt` or `CgEmitType.kt`), `CgTask.kt`
diagnostic/probe only; do not switch consumers yet.

- Implement `ilReachUnit`/`collectReachFromHeld` and the prelude-lowering fixpoint over
  held units, including generated seeds and declaration closure rules.
- Add a temporary parity check (before deleting anything): run old `collectProgramNames` and
  new reach over the corpus and self-compile; compare `referencedNames`, `referencedTypes`,
  `literals.entries`, `forTemplateCalls`, `forOtherCalls`, `cgSpanIndexed`, and the set of
  prelude bodies lowered. Fix every difference until the sets match (or document why a
  deliberate difference; expected: none).
- Validate both paths individually; emission unchanged (new path not yet driving emission).

### Slice 3 - switch the emitter to held-unit reach, delete `collectProgramNames`/`collectNames`

Files: `src/codegen/CgTask.kt` (order), `CgEmitType.kt`, new reach file, `IlConstScan.kt`,
`IlConcat.kt`.

- Split `ilConstScanForm` into "lower program bodies/statics + const scan" and
  "lower prelude body on demand" pieces; run reach before `ilReachTaskRuntime`/tables, with
  `ilConcatReachScan` + second prelude pass before literal sort/string table. Keep
  `ilConstGlobalsBuild` after all reach-driven lowerings.
- Move the scan/reach block to the earliest order that keeps includes/prelude/native
  emission identical (verify; if `emitNativeDeclarations` writes reach-dependent text, keep
  that text after reach and move only the constant-body scan; document the chosen order in
  `CgTask.run`).
- Pool literals from `sourceLiterals` of every lowered unit instead of `collectNames`.
- Switch `reachAfterNames` and first reach to the held-unit implementation; ensure
  `collectProtocolReach`, `Opt`/`Res`, operator/type closure, section reach, native
  signature types all still run in the fixpoint.
- Delete `collectNames`, `reachOperandStringy`, `reachNameIsStr`; keep `collectTypeNames`
  for declaration/type-node reach. Remove `reachLocalTypes` once unused.
- Validate: corpus with goldens on and walk off under `--verify-il`; expect byte-identical
  emission. Compare outputs by classification if any golden moves; do not pin until the
  difference is understood. Self-compile, fixed point, iterate full.

### Slice 4 - for-walk reach from IL metadata

Files: `src/codegen/CgReach.kt`, `src/codegen/CgTask.kt`, `src/linear/ForWalkIl.kt` /
lowerer metadata, `Codegen.kt` fields.

- Fill `forTemplateCalls`/`forOtherCalls`/`cgReachWrapNames` from held units; store
  per-function template counts at scan time.
- Replace `cgCountForTemplates` in `planProgramBodies` with the per-function table.
- Make `reachAfterWalk` re-collect over held units with `cgReachGone` skipping only template
  calls (using per-body wrap/step counts), seed `ilCallsSeen`, run protocol/declaration
  closure, keep `cgReachPrecise`/machines behavior.
- Delete `cgCountForTemplates`, `cgForMachineDecl`, `cgForStepCall`, `cgForWrapNameOf`,
  `cgForWrapNext`, and the for-walk branches of the old walk.
- Validate both walk and `--no-for-walk` corpus passes; use `--diagnostics walk` to compare
  the template reach decisions on cases like `for-walk-*`, `yield-*`, `tasks` before/after.

### Slice 5 - concat helper literals from held units

Files: `src/codegen/IlConcat.kt`, reach/scan ordering.

- After `ilConcatReachScan` marks the trio, run the prelude-lowering pass so helper units
  exist; pool their `sourceLiterals`.
- Delete `ilConcatPoolLiterals`; no AST literal walk remains in `IlConcat.kt`.
- Validate concat/interp goldens and `stress/span-reference` (its only `+` is arithmetic
  and must still not pull the trio).

### Slice 6 - cleanup and remaining gaps

- Remove dead fields/helpers: `reachLocalTypes`, `cgOracleTypeIn` (and its `cgSemFacts`
  plumbing if no other caller; grep first), any syntax-only for-walk helpers, dead
  comments mentioning `collectNames`/`cgOracleTypeIn`.
- Confirm `grep -rn "collectProgramNames\|collectNames\|cgOracleTypeIn\|reachOperandStringy\|ilConcatPoolLiterals" src`
  returns nothing (except historical comments if you keep them; prefer updating them).
- Optional follow-ups (not required for the syntax-walk goal):
  - `EscapeIl` overloaded operator operands: per-declaration rows using the operator
    record's declaration instead of name-keyed rows.
  - Dot-form generics (`fun List.firstOr<T>`) in parser/unifier.

## Validation commands (per slice)

- `bun build.js --fast`
- corpus, goldens on: `bun tools/stress.js --jobs 8 --keep-going --compiler-arg --verify-il --quiet`
- corpus, walk off: `bun tools/stress.js --jobs 8 --keep-going --compiler-arg --verify-il --work-sub nowalk --no-emission-golden --compiler-arg --no-for-walk --quiet`
- self-compile: `bun build/s2/self.mjs ./simse.exe build/s13/self.cpp --verify-il` (0 stderr bytes)
- fixed point: `cp build/s13/self.cpp build/s2/e1.cpp`, `bun build.js --fast --cpp build/s2/e1.cpp --exe build/s2/e1.exe`, `bun build/s2/self.mjs build/s2/e1.exe build/s2/e2.cpp --verify-il`, `cmp -s build/s2/e1.cpp build/s2/e2.cpp`
- full loop: `bun tools/iterate.js --full --quiet`

Emission must stay byte-identical for Slices 1-5 unless a difference is classified and
intentional; a reach difference that changes goldens is a red flag until explained. All
files are CRLF; scripts must read/write CRLF (`newline=''` or `build/flip/crlf.py`). Never
run two validations concurrently. Refresh the bootstrap at a working milestone and commit
it in `../simse_bootstrap` with `Bootstrap refresh: <subject> (with the source commit
<hash>)`.

## Pitfalls to plan for

- **Literals:** only source literals pool. `StringTable.spelling` emits unpooled synthetic
  literals as `Str("...")`; pooling a lowering-invented literal changes C++. Keep the
  source-vs-synthetic distinction in `IlBody.sourceLiterals`.
- **Reach is used before tables:** `referencedNames`/`referencedTypes` decide prelude body
  emission, `computeEmittedTypes`, statics, resource sections, task runtime and
  `collectAsync`. Switch the reach source in one validated slice and keep the emission
  order that produced the old bytes.
- **Prelude lowering must stay lazy:** do not lower every prelude body; the fixpoint lowers
  only bodies `reachesPreludeBody` admits, matching today's scan and avoiding unreachable
  refusals/compile time.
- **Task/machine held units:** tasks are rewritten after reach (`ilScanTasks`), and
  machines are in `ilHeldMachines`; preserve per-function template counts and source
  literals captured at scan time before `ilScanTasks` replaces a unit.
- **Second reach (`reachAfterWalk`):** held units are pre-for-walk; skip only template
  calls whose names are in `cgReachGone`, not ordinary calls of the same name, and seed
  from `ilCallsSeen`/`cgReachMachines` as the current code does.
- **`spanIndexed`:** do not derive it loosely from any index op; record the exact plain-name
  / deref-name receiver condition at lowering (`spanMachineReached` affects which prelude
  `Span` machine body is emitted).
- **Failure state:** lowerings during scan save/restore `failed`/`error` /
  `ilRefusalError` / positions; keep that discipline so an unsupported body reports at its
  later emission, not during reach.

## What was built (2026-12-29)

Two commits: *The lowerer records what only the syntax says* (slice 1 - `IlBody.sourceLiterals`,
`forWraps`, `forSteps`, `spanIndexed`, and `src/linear/ReachIl.kt`; emission byte-identical) and
*The reach reads the held units* (slices 2 to 6, one commit: the reach was switched in one
validated step and the walk deleted with it; its record is the 2026-12-29 entry of
`impl_specs/capability-matrix.md`).

**The bar moved, by the owner's word, from byte parity to the same class of analysis.** The
reach off the form is the same *kind* of conservative analysis - a body reaches what its ops
call, name and construct, and what those reach through the prelude's declarations - not a
mirror of the walk. Emission may differ either way so long as the corpus is green and nothing
regresses catastrophically; what a missing transformation costs can be added later. So slice
2's strict parity harness (both reaches run, their sets compared) was dropped once every
difference over the corpus was classified, and the "byte-identical" asked of slices 3 to 5
was met in behaviour instead: 53 goldens re-pinned, each net smaller, no program's output
changed.

Where the build left the plan's text:

- **Names.** `collectReach` (`src/codegen/IlReach.kt`) is `collectReachFromHeld`;
  `ilReachOfUnit`/`ilReachOfBody` (`src/linear/ReachIl.kt`) are the `ilBodyReach*` helpers,
  and their result is a per-unit `IlReachFacts` (`Emitter.ilReachFacts`, `ilReachStatics`) -
  the "per-function template count table" and the second reach's input alike.
  `ilConstScanForm` became `ilConstScanBegin` plus the lowering the reach runs itself, and
  every lowering by a scan goes through `ilLowerHolding` (the save-and-restore of
  `failed`/`error`).
- **The operator rule is gone.** The plan carried "prelude operators whose receiver type is
  referenced" into the fixpoint. That was the walk's over-approximation - an index site was
  invisible to it, so it reached every operator of a named type - and on the form it pulled
  `Span.get`/`set` and a `strops` section into programs that spell neither. The records
  carry the operators exactly (the `IlMethod` riding a `BinaryOp`, a `GetIndex`, a
  `SetIndex`).
- **A `this:`-form extension has a receiver.** `reachesPreludeBody` and `preludeReceiverNamed`
  read the receiver through `cgReceiverPattern`, so `get` reached for a span's operator no
  longer carries `Dictionary.get`, `Resources.get` and the `Opt`/`Res` union machinery with
  it: 28 goldens, 356 to 591 lines each.
- **The trio's helpers are lowered for their literals alone**
  (`ilConcatPoolHelperLiterals`, through `ilLowerHolding`): not held, nothing else folded -
  so the fusion's and the escape table's inputs stay as they were, and the plan's "re-run the
  prelude lowering fixpoint" was not needed.
- **The second reach resets nothing.** `reachAfterWalk` empties the sets and seeds them with
  the forms' calls before it asks the reach again, so `collectReach` resets its sets on the
  first reach only. (The first build reset in both, and `yield-for` did not compile: `atPtr`
  is a name only the walk spells.)
- **A gone template's name is kept where a body calls it as its own**: the "other calls" are
  the ops' count of the name less the stamps (`IlReachFacts.otherCalls`), a value read
  beside.
- **A prelude function read as a value** (`sort(compareLessThan)`) is recorded by the
  lowerer under the empty package (`noteValueName`); the reach reads it, where the walk saw
  a bare name.
- **`cgSemFacts` stays**: the oracle over an expression node (`cgOracleTypeIn`) is gone with
  its last caller, and the printer's own type questions keep the facts.

The second commit's validation: the corpus 244/244 with the goldens under `--verify-il` and
244/244 with `--no-for-walk --verify-il`; the self-compile under `--verify-il` clean; the
fixed point at 4,087,603 bytes (from 4,079,978); the full iterate loop green.
