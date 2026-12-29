# A typed linear form, one operation at a time

Status: implemented (steps 1, 2, 4 and the buffer hoist are in; the linear-form plan is
done, `impl_specs/linear-form-plan.md`). This is the spec the span-hoist attempt motivated
(2026-10-23), and the method it states is the one still kept. Remaining migration work is
in `impl_specs/linear-form-next-session.md`.

## Why

The optimizations this repo has shipped lately (`for`-promotion, place promotion, the
attempted span hoist) keep hitting the same wall, and it is not their own logic: it is the
linear form's *untyped seams*. A span hoist that rewrites `c[i]` to a bound `*T` pointer's
index is blocked because the extractor synthesizes a receiver slot it cannot type, and the
failure surfaces far away - at C++ emission, as `the slot '_sm_base1' has neither a type nor
an initializer` - after the cause is gone from view. Debugging it by walker-patching is the
loop this spec exists to end: each patch fixes one shape and quietly breaks another,
because nothing checks the IL's well-formedness between the rewrite and the emission.

The reference is **MSIL/CIL minus the stack**: our ops are register (slot) based, but the
property to copy is that *every operand and result is typed by construction, or deducible
from the op*, and a body that does not type is rejected at the IL boundary - not by the C++
compiler reading our output.

## The inventory (what is untyped today)

The live sites, all of them:

- `Unsupported` ops carry a fresh `?` slot (`LinearFormFrame.unsupported`) - a body that
  lowers through any `unsupported(...)` arm continues to emission with a hole in it.
- `operandOf`/`into` fall back to `freshSlotText("?")` for an expression whose type the
  rules cannot name (the extractor's unknown-expression arm, the type-name-in-value arm).
- `nameOf`'s static fallback: a name that is neither frame slot nor known static becomes a
  `GetStatic` into a slot typed from `exprType` - empty when inference missed, so `?`.
- `SetVar_Null` materializes `null` untyped on purpose (the destination decides), and
  `receiverOf`'s place path can build an address slot whose element type is `?` when the
  base's inference missed - the exact shape that stalled the span hoist.

The `unsupported(...)` categories are few: `expression` (twice), `statement`,
`expression statement`, `type name in a value position`, `assignment target`,
`compound assignment target`, `a cast with no destination`, `constructor call with no
destination`, `structured statement reached the IL`. That list is the migration's
worklist.

## The method: inline, one operation at a time

No wholesale rewrite, no second bytecode kept alive beside the first. Take **one** untyped
shape, define it as a typed operation category, rewrite just it, validate with the loop
(`dotnet run --project tools/iterate -- --full`), commit. The reduced-case discipline this
session used is the template: one small program that spells the shape, red before, green
after, pinned as a stress case.

**Every step was to land under a flag** (`--typed-il`, default off - the `--no-borrow`/
`--no-escape` convention), so that a broken step never poisoned the bootstrap chain or
needed the two-build recovery dance. No such flag was ever built: each step landed on the
default path instead, small enough to be one commit and green in the loop before it was
made - one shape, one rule, the corpus and the fixed point after it. That is the method the
steps that remain keep (`impl_specs/linear-form-plan.md`). A flag comes back only for a
step too large to be one commit, and `--for-walk` (`impl_specs/for-walk.md`) is what that
looks like.

Each step is one of:

1. **Type an existing op.** E.g. `GetIndex` over a pointer-typed base names its element
   type from the pointee - the receiver slot is typed `*T`, so the result is `T`, and the
   `?` fallback in that path is deleted, not papered over.
2. **Define a missing op.** Where a source shape has no typed lowering, add one - the
   candidate the span hoist needs is a **`Span<T>` concept in the bytecode**: a
   `SpanOf(list)` op whose result slot is `Span<T>` (a pointer-and-length register pair),
   and index/read/store ops over it, so "hoist the buffer" is a typed `SpanOf` outside the
   loop instead of a synthesized declaration the walkers must survive.
3. **Turn an `Unsupported` into a diagnostic.** The arms above become type errors at the
   IL boundary (below) instead of holes that reach cl.exe.

## The verifier

A stage after linearization (and after every optimization pass - it is the passes' test
harness too) that walks each body's ops and checks: every slot read is typed, every op's
result type matches what the op defines, every jump target exists. A failure errors out
with the op, the slot, and the source line - *before* emission, so "the slot has neither a
type nor an initializer" is a compile-time diagnostic naming the responsible op, not a
post-mortem on generated C++. The verifier starts permissive (it only rejects `?` slots
that survive to emission) and tightens as ops gain types; when it is strict, the
`Unsupported` op kind can be deleted.

## Status

- **Step 1 (the verifier) is in** (`315dda1`): jump targets checked before emission; the
  slot-without-type failure names its line.
- **Step 2 (typed pointer indexing) is in** (`ba0304c`): `ps[i]` over a `*Cell` types as
  `Cell`, below the container shapes.
- **Step 4 (the null-materialization and static-fallback slots) is in** (the November
  2026 series, `8ad8c1c`..`8ca5445`). Measured first on the self-transpile: 342 `?`
  slots in the linear form, 320 of them `SetVar_Null`. A null is typed by the position
  it stands in - the other side of an `==`/`!=`, the parameter it is passed to, the
  field it is written to, the declared return it answers - and a function *name* in a
  callable argument position by the parameter's callable type. The emission bridge is
  `ilFolded`'s typed exception: a temp whose single definition *is* its spelling
  (`SetVar_Null`, `GetStatic`) folds at its use, typed or not, so the type serves the
  passes while the C++ keeps the inline `nullptr` / `compareLessThan` /
  `SmOptTypes::Value` - and dropped a declared temp per single-use static on the way
  (the published bootstrap lost ~4,300 lines). The slot residue reached **0** with the
  element rules (`List<Step>(4, twice)` - the fill argument takes the constructed type's
  element; `table[i] = plusOne` - the stored value takes the receiver's;
  `stress/callable-table` pins both with an emission golden), the one shape left being the
  *receiver* of an extension over a machine pattern (`fun ..*T.toList<T>()` in
  `modules/linq` typed `self` as `*?`) - closed with the **protocol receiver**:
  `fun Yieldable<*T>.toList<T>()` names the machine contract (`protocol fun
  Yieldable<TStateMachine, TItem> TStateMachine.tryAdvance(current: *TItem): Bool`, the
  prelude - `advance(): Bool` when this step landed, before the one-method surface),
  normalizes
  to the pattern in place, and the IL carries `Yieldable<*T>` (`ilReceiverTypeText`)
  where the bare sigil read `*?`; the table's *node* stays the pointer-over-pattern the
  emitter mints `_SmIter*` from, so no spelling path meets a name it cannot resolve
  (`modules/linq` and the prelude's `toValues`/`toPtrs` converted;
  `stress/yieldable-receiver` pins the byte-identical emission). Two measurement fixes
  came first and are what made the residue countable:
  the promotion walk visits each loop once, in the scope that declares its locals
  (`78d6670` - 168 phantom `type unknown` refusals were echoes of a second, out-of-scope
  walk), and every span-hoist refusal names the gate that actually failed (`f4c5992` -
  the syntactic gates run before the type question, and a body-local root is the rebind
  it is). `hoistSpan ... type unknown` is zero on the self-transpile.
- **A typed temporary folds at its use** (step 5 of
  `impl_specs/linear-form-plan.md`): the type is for the passes and the use already knows
  the C++, so a typed single-use temporary of a scalar or a handle type with a pure
  definition is inlined where it is read (`ilTypedTempFolds`, `src/codegen/IlSlot.kt`) -
  12,635 at emission on the compiler's tree, whose temporary assignments fell from 34,049
  to 26,163. Inlined, the value carries its slot's declared type (`IlVal.typed`), which the
  printer reads before its own rule where it would answer nothing - a closure's captured
  field - or something else. A record's copy stays a named object: folding it
  moved bench `graph` by 15% on this machine's fast cores and by nothing on its slow ones
  (`impl_specs/capability-matrix.md`). A run of inlined links nests one level each, and the
  printer spells it to `ilFoldDepth` (twenty-four): a link that would stand at the bound
  stays a named slot, and the links that read it start again from its name (2026-12-21;
  `impl_specs/linear-form-plan.md`, step 5, "The bound").
- **The buffer hoist is in (v3, landed)**: the stability walker (`bpSpanStableNode`) and
  the declaration-free rewrite (`hoistSpanAt`: every `c[i]` in a storage-stable loop
  becomes `spanOf(c)[i]`, the emitter spelling the span index through its pointer; no
  injected declarations, so no placement or reordering hazard - the v2 body-prepend
  miscompiled gzip exactly that way). The stashed v3 turned out to be one AST bug, not a
  typing edge: the rewritten index's new receiver carried no `Receiver` role name, so the
  extractor saw an index with no receiver at all and manufactured the `?` slots (the
  reported `toArray` failure in a generic body was this, surfaced at the write target);
  and the v2-era `StmtBlock` transparency in `LinLowerer` - unneeded once the rewrite is
  declaration-free - merged shadow-renamed slots across scopes (`line` and the for-loop's
  `_sm_line_2` in `asyncDump`, the later `*Str` typing then breaking the earlier `Str`
  writes). Both fixed; the full self-transpile, the corpus (133 cases, gzip included),
  and the two-way fixed point hold. Mechanics learned on the way, all in the stash:
  synthetic AST nodes need their role names (`Callee`, `Receiver`) and positions or the
  extractor drops them; `LinLowerer` descends into `StmtBlock` (blocks are transparent);
  and operator get/set are templates whose declarations can trail uses, so span reads
  and writes spell `.ptr[i]` directly (the `spanDirect` guards).
- A span named through its `typealias` is a span to both guards (2026-12-22). They asked
  the type node for `Span` and so missed a `StrView`, which *is* `Span<Char>`
  (`src/rtl/StrView.kt`): a read through one was the operator's call, and a write went out
  as `set` against the alias, which cl.exe refused (`C2664`) - a right program that did
  not build. Both resolve the alias first (`CgCall.kt`'s `ExprIndex`, `IlEmit.kt`'s
  `spanDirect`). `stress/span-alias-write` pins an element write and three reads through
  a view, with its golden; thirteen corpus cases move by the one spelling,
  `get(simse_addressOf(v), i)` to `(v.ptr[i])`, five of them goldens, and the compiler's
  own emission moves by it too.

## Order of work

Steps 1, 2 and 4 are in (Status, above), and this section now lives in
`impl_specs/linear-form-plan.md`, which carries the two that remain - `SpanOf` as an op (its
step 9) and the remaining `unsupported` categories (its step 2) - together with everything
the measurements found once the form was typed: the calls still resolved by name, the type
rule written in three places, the operands a callee writes but the table calls reads.

The one method this spec stated is the method the plan keeps: **inline, one operation at a
time** - no wholesale rewrite, no second bytecode kept alive beside the first. Take one
shape, define it as a typed operation, validate with the loop, commit; one small program
that spells the shape, red before and green after, pinned as a stress case.
