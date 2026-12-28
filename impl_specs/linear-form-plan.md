# The linear form: what to fix next

Status: done (2026-12-22) - the decisions are taken (2026-11-27), and steps 0 to 7 are in
(6b was measured and not kept); step 8 is seven parts in (the record and its stamp; the
declaration a member call spells, declared or native; the operator an operation spells;
a protocol's dispatch no longer resolves to a concrete declaration; a list literal at file
level; the static initializer, as step 14). What is left is ordered under "The order of work" (2026-12-06) - step 13, 14 and 9.
The first two are in (2026-12-09), and 9 is in (2026-12-21): twenty-five commits, then
the flip, the walk on by default, and the found items closed (2026-12-22); what is left
now, none of it this plan's, is in `linear-form-next-session.md`.
It began with the two miscompiles that were on record and not rejected, both closed by
step 10's two commits (a view yielded from a literal is repaired, with a third miscompile fixed
beside it; a task's returned view is refused at the `return`), with the right program that
did not build, closed by step 11 (a container argument to a `suspend fun`), and with step 12,
seven commits: four right programs that did not build (a machine in a task, a linq call on
one it holds, a spawned child's container, a pack), its two wrong programs - the compiler's
reports - and a stale record pinned. The typed IL
is done as a typing exercise - the compiler's own output has no untyped slot and no `auto` -
and what the measurements show now is not a missing type but the shape around the types.
This plan continues `typed-il.md`: its steps 1, 2 and 4 are in, and its steps 3 and 5 are
steps 9 and 2 here. Its "Order of work" section points back to this one.

Every number below was measured on this tree; the last section says how to take each one
again. The first draft left three decisions open, and six of its statements do not hold
against the code; both are settled below ("What reading the code corrected", then
"Decisions"). Where a step disagrees with those two sections, they are right.

## Where it stands

| | |
| --- | --- |
| corpus | 229 cases, emission goldens on 54; the bootstrap fixed point holds |
| the compiler's own IL | 1,988 bodies, 130,998 ops, 31 op kinds - 1,800 of them `SpanOf` (the `--showLinearRepresentation` dump, December 2026, after step 9's first commit; 1,984 bodies, 130,780 ops and 30 kinds after step 14; 1,945 bodies before it on the same sources, the 39 init bodies being the difference; 1,905 bodies, 127,372 ops and 29 kinds when the plan was written); **0** `?` slots, **0** `-> ?`, **0** `*?` receivers |
| the compiler's own C++ | **0** `auto`; 4.43 MB, 130,568 lines (December 2026, after the emitter's span rule reads a span through its alias; 4.43 MB, 130,564 lines after a store or an address an index read would lose is refused; 4.42 MB, 130,396 lines after an enum's member report names the way its value prints; 4.42 MB, 130,396 lines after a member call no declaration of the receiver's type takes is refused; 4.41 MB, 130,143 lines after a suspending callee's effect is derived from what its body calls; 4.40 MB, 129,896 lines after a suspend fun's name no longer colors a prelude extension of it; 4.40 MB, 129,673 lines after an unused val initialised with listOf compiles; 4.39 MB, 129,527 lines after a literal to a counted-reference parameter is boxed from a slot; 4.39 MB, 129,504 lines after a prelude that is not there is refused by name; 4.39 MB, 129,480 lines after a link past the fold's depth is a named slot; 4.39 MB, 129,397 lines after the walk is on by default; 4.39 MB, 128,678 lines after the driver refuses an unknown option; 4.38 MB, 128,660 lines after a loop that takes nothing is not bound; 4.38 MB, 128,621 lines after the tree's pass is deleted; 4.42 MB, 129,784 lines after a place goes through the span; 4.42 MB, 129,776 lines after a task's span across a suspension is a field of its state; 4.40 MB, 129,119 lines after the span binding is made on the form; 4.35 MB, 127,632 lines after an assignment's target stays on the container too; 4.36 MB, 127,748 lines after an index read that is a call's argument stays on the container too; 4.37 MB, 127,973 lines after an index that is a base stays on the container when a loop's span is bound; 4.37 MB, 127,960 lines after a counted reference to a container is read through; 4.36 MB, 127,906 lines after the span binding's classifier on the form; 4.07 MB, 124,560 lines after `shr` places, the u64 arithmetic natives marked `borrow`; 4.07 MB, 124,557 lines after the value form's counter is a field in a flattened body; 4.06 MB, 124,402 lines after a generator's and a task's bodies are planned; 4.06 MB, 124,278 lines after the second collection's seed is a name the first collection had; 4.06 MB, 124,286 lines after the verifier reads a state object's fields; 4.03 MB, 123,428 lines after a reached prelude body is planned; 4.03 MB, 123,407 lines after the suspension's two synthesized callees are placed; 123,309 lines after the walked loop's element reaches the loop variable before the body reads it; 4.03 MB, 123,240 lines after a machine's wrap is reached per machine; 4.02 MB, 123,104 lines after the emitter's reach over the walked form - 993 of them the reach's: the plan, the capture and the second collection, run under `--for-walk` only; 3.99 MB, 122,111 lines after the checker reports a local used before its declaration; 121,783 lines, 3.98 MB, after a local became visible only from its declaration onward; 121,724 lines, 3.97 MB, after the `for` template's parts became facts on its nodes; 121,747 lines after the oracle infers a binary expression's operands once; 121,754 lines after step 9's third commit - the tree-level for-walk's 1,098 lines gone; 4.21 MB and 122,852 lines after its second, second half; 121,257 lines after the verifier's blocks; 121,211 and 4.15 MB after its second, first half; 3.88 MB and 118,380 lines after step 9's first commit; 3.87 MB and 118,193
lines after step 14; 118,069 after the fold walk's commit; 118,108 after the constant-global fix; 118,145 after step 13's fourth commit; 117,925 after its third; 117,701 after its second; 117,631 after its first; 117,421 after step 12's seventh commit; 117,265 after its sixth; 117,149 after its fifth; 117,099 after its fourth; 3.82 MB and 116,736 lines after its second, 116,720 after its first; 116,417 after step 11; 3.80 MB and 116,019 lines after step 10's second commit, 3.77 MB and 114,947 lines after its first, 3.75 MB and 114,233 lines before either, after the enum conversion's two fixes, the lowering's settling guard, the two slot-to-field rules and the yielded view's; 3.70 MB and 112,705 lines before those, 4.07 MB and 118,039 lines when the plan was written) |
| the finishing | the largest of a body's stages, and its cost is read by the `time` topic now (step 13's first commit). Three byte-identical commits since take it down by about a third: the outer loop runs a stage again only when what it reads moved or its guard stopped it (second; -17%), `linOptimizeBody` runs each pass again only when a pass that wrote what it reads moved (third; -15%), and the expression folds read a statement before they rebuild it (fourth; the optimizer -22%, the finishing -10%). Its fifth candidate ended by the stop rule (the flattening's whole jump-name collection is 1.2% of the finishing). Step 14 adds the static initializers' bodies to the count (one per file, 39 on the tree) at parity. The machine has fast and slow cores and the readings differ by 1.7x between them, so each commit's record keeps its own pairs |
| typing refusals | **0** - no span hoist is refused for an unknown type |
| the bench suite | 16 Simse rows; the `for` template's new step shape measured at parity with the old |

`--showLinearRepresentation` prints every body's ops; `--diagnostics sema` traces every
promotion decision.

## What the measurements say

### 1. The compiler decides by name

| measured | count | where |
| --- | --- | --- |
| a call, member or function name compared with a string | **94** | sema 42, codegen 50, linear 2 |
| the names most keyed | `Res` 7, `Opt` 6, `initByValue` 5, `SmallVector` 5, `value` 4, `tryAdvance` 4, `error` 4, `Dictionary` 4, `toInt`/`size`/`fromInt`/`current`/`advance` 3 each | |
| literals of a reserved `_sm_` prefix | 34 | `startsWith("_sm_for")` 5, `startsWith("_sm_")` 2, `_sm_ctor`/`_sm_expr`/`_sm_item` 1 each |
| attributes compared with `"true"`/`"false"` | 87 | of 113 attribute kinds |

The cause is in the emitter. "The emitter emits from the IL and from nothing else" is the
rule, and it holds - but the IL emitter spells a call by *rebuilding syntax*: twelve
reconstructors in `IlSlot.kt` (`ilCallNode`, `ilOpValueNode`, `ilSlotNode`, `ilBorrowNode`,
...) turn ops back into nodes, and `IlEmit.kt` hands them to the old emitter 21 times
(`this.expr(...)`, 15 of them in `IlEmit.kt`). `CgCall.kt` then resolves the callee **by
name again** - `findExtensionFn`, `findNativeExt`, `protocolCall`, `staticCallSymbol`, and
the special cases for `iterValues`, `getAs`, `tryAdvance`. So the 50 name-keyed sites in
codegen exist to serve a call the IL has already resolved. The syntax emitter is also the
larger half: `Cg*.kt` is 6,615 lines against `Il*.kt`'s 3,101.

This session paid for it three times. A `step` local shadowed the prelude's `Range.step`
because resolution was by name. `tryAdvance(&slot)` is accepted as a raw address only
because the extractor and the emitter each match the callee's name (CgCall's rule for `&x`
is "a counted reference"; a user writes an out-parameter as `*slot`). And the `for`
template's slot needed its own prefix because five predicates tell a machine from its name.

### 2. The same type rule is written two to six times

| rule-set | function | lines | expression kinds it answers for |
| --- | --- | --- | --- |
| checker | `Analyzer.exprType`, `Analyzer.iteratedType` | 97, 102 | 8 each |
| type pass | `SemInfer.infer`, `memberReturn`, `callReturn` | 295, 136, 34 | all 17 |
| emitter | `Emitter.inferType` | 258 | all 17 |

There are 17 expression kinds, and **not one is typed by a single implementation**. A member
read is typed by six functions, a name by five, a call, a deref and a reference by four each.
The same rule went into two files three times in this session: `tryAdvance`'s result
(`TypeInferCall.kt` and `CgExpr.kt`, the same three lines), the packed element type (the type
pass and the checker), and seeing an alias through a local (the emitter only - the type pass
already did). `semPointeeOf` is `semPointee`. A rule that lands in one and not the other is
not a typo waiting to happen; it is a wrong answer with a source position.

### 3. The IL cannot say "the callee writes this"

The signature table (`LinearFormSig.kt`) gives every operand one role: `Var` (the first one
is where the value goes), `Value` (read), `Text`, `Label`, `Method`, `Type`. A slot the
*callee* fills is a `Value`. A scan that believes the table, over the compiler's own IL,
finds **1,859 reads before any write**:

| the callee that wrote the slot | slots |
| --- | --- |
| `tryAdvance` - the `for` step's out slot | 739 |
| `initByValue` - the union construction's receiver | 122 |
| `appendStr`, `append`, `appendStrPtr` - builders grown from an empty one | 97 |
| `NamedSection`, `setBytes`, `reserve`, `setValue`, ... | 40 |

then 858 later reads of those slots (735 of them the loop variable bound off a step's slot),
and 3 that are closure captures read in the lambda's body. Nothing else.

Three consequences, all paid for already. A strict verifier is impossible: it would report
these 1,859. No pass can reason about when such a slot is defined, so the `for` loop keeps a
slot and a copy per iteration that it does not need (below). And two patches are keyed on a
name because the table cannot carry the fact: `ilPromoteInitReceiver` tests for
`initByValue`, and the `tryAdvance(&slot)` rule has a twin in `CgCall`.

### 4. `&` and `*` each mean two things

`&x` is a counted reference (a box, `Ref<T>`) or the address of `x`; `*x` is a read through
a pointer or the address of `x`. Which one is decided by the operand's type. So a
pointer-typed local has **no spelling for its own address** - `*p` where `p: *T` is a
deref, and `&p` is a `Ref<T*>` - which is why the out argument is spelled `&slot` and
special-cased. In the surface `&x` is otherwise always a box of a copy
(`specs/memory-model.md`), so that `&slot` is an exception two sites make by name; and the
hole itself has one cause: `convertArgument` (`src/linear/LinearFormExpr.kt`) returns a
pointer-typed argument untouched - the *same shape* as a pointer parameter - before it
compares the pointees, so `p: *T` never reaches the address row of a `*(*T)` parameter.
It took three attempts to emit `&(self->item)` for a machine field in the
last stage: a `Deref` op reads a pointer-typed field *through*, and a `FieldAddr` borrows
one. The borrow machinery has the same gap - its rule for a callee that writes through a
fresh local is "the local stays fresh", which is right for a value and wrong for an address
the callee derives from elsewhere; the `for` template is the one caller that does that, and
it needed its own rule (`stress/borrow-for-pointer`).

### 5. A typed temporary never folds

`ilFolded` inlines a temporary at its use only when it is **untyped** and has one definition
and one use; a typed one is declared, assigned and read (two typed exceptions were added
this month, for `null` and a static name). In the compiler's own IL, of 29,404 compiler-made
temporaries, **1,138 have exactly one definition and one use, and all 1,138 are typed** - so
none folds. 635 of them are a pure read or copy (a field read 255, a copy 253, an index
read 54, arithmetic 64); 499 are a call's result. One `&self->mapped` in `select`'s step is
three pointer temporaries. Typing the form removed the `?`s, and with them the folding;
nobody chose that.

*Corrected (2026-12-02):* those counts do not reproduce. By the recipe under "Re-taking the
measurements" (`tools/_foldscan.mjs`, the frame's own counting over the dumped bodies), the
compiler's tree has 28,744 compiler-made slots and **20,069 typed single-use** ones: 3,736
the two that always folded, 5,494 a call's result or an aggregate, and **10,839 a pure read
or a computation** - 6,884 of a handle type, 1,486 a scalar, 2,469 a record. The paragraph
above stays as it was written; what was built on it is under step 5.

### 6. The C++ compiler is the type checker

Thirteen small mistakes, one program each:

| what the author wrote | what the compiler says |
| --- | --- |
| an argument of the wrong type, an unknown member, `"a"` initializing an `Int`, a missing field, a member on an `Int` | **nothing** - the transpile succeeds |
| `x + 1;` as a statement, `yield` inside a lambda, a member on a bare type parameter, a cast as a statement | `unsupported: expression statement` (and three more like it), **at the enclosing declaration** - three on its first line, the fourth at the lambda's call |
| a wrong arity, a `for` over an `Int`, assigning a `val`, an untyped lambda parameter | the right line and the right message |

Five of the thirteen are left to `cl.exe`, and all five are ordinary type errors. What the
author sees is `out.cpp(964): error C2440: '=': cannot convert from 'Span<Char>' to 'Int'`
(a generated file and line, and an internal type where `Str` was written), or a path into
`src/rtl/containers.hpp` naming `SmallVector<Int,4>` for a `List<Int>`, or an error on the
multiplication *inside the callee* for a wrong argument at the call. Every such report also
opens with three `C4244` warnings from the prelude's `Int.toString`. The language is
statically typed and its compiler checks none of assignability; the rules that would
(`semUnifyType`, `convertArgument`) compute the types and decline to compare them.

### 7. A report points where it can

An op carries a line and no column, and a body carries one file. A node the reconstructors
build carries no position at all, so `Emitter.fail` falls back to the declaration - which is
why the four `unsupported:` reports above land on the enclosing declaration. The extractor
has eleven refusal sites, in nine messages: `expression` (twice),
`statement`, `expression statement`, `type name in a value position`, `assignment target`,
`compound assignment target`, `a cast with no destination`, `constructor call with no
destination`, `structured statement reached the IL`.

### 8. The dump misreports, and the walk is not in the measurement

198 bodies carry a dead `?` entry in their type table (none has a live one), so a grep for
`?` overstates the untyped by 198. 104 ops print a wrong operand in their comment
(`SetIndex bytes, index, value  # index[value] = ?p0`); the op line is right. And
`--for-walk` is opt-in: the first equivalence checks of the new `for` template ran with it
off and proved nothing about the pass whose statement arithmetic had changed.

### 9. Optimizations live at two levels

Sixteen files under `src/optimizations/` fold and clean *lowered statements* (AST with
gotos), each pass with its own walk, and `UseDefs.kt` is a use-def for that level; four
passes in `src/linear/` (`PromoteRefs`, `ReuseExprs`, `ReusePure`, `MergeConcat`) work on
*ops*, and the emitter's `IlFrame` is a second use-def. Five proofs in the checker rewrite
the tree *before* the type pass has run (`spanForAt`, `promoteForAt`, `promotePlaceAt`,
`hoistSpanAt`, `forWalkAt`, all in `src/sema/SemaCall.kt`; the `sema` trace calls them
`spanFor`, `promoteFor`, `promotePlace`, `hoistSpan`, `forWalk`), which is why the checker
needs its own typing (section 2). On the
self-transpile, in the default configuration, place promotion is refused 4,315 times as
"not a place" and 233 as "not deep": types no longer block a promotion, the structure of
the proofs does.

## What reading the code corrected

Read against the tree before the first step (2026-11-27). Each correction is folded into
the step it changes.

- **The type pass does not see every statement.** `SemInfer.stmt`
  (`src/sema/TypeInferExpr.kt`) visits declarations and blocks only, never infers an
  initializer that has a declared type, and has no expected type. The comparison the first
  draft called declined is in the extractor: `convertArgument` computes both types and
  returns the operand "not the same type" (`src/linear/LinearFormExpr.kt`).
- **No flag exists for it.** `--typed-il`, `--verify-il` and `--check-types` are names in
  documents, not in `Driver.kt`. The verifier does exist (`ilVerifyBody`,
  `src/codegen/IlEmit.kt`): unflagged, run at emission only, and jump targets are all it
  checks.
- **Fourteen refusal sites, not eleven.** Three more carry messages of their own - a
  lambda's ambiguous overload, a union-class construction, a type parameter that cannot be
  inferred. All of them go through `IlExtractor.unsupported`
  (`src/linear/LinearFormFrame.kt`), whose op already records its line; the report is what
  never reads it.
- **The `?p0` in a store's comment is the printer's bug** (`ilOpComment`,
  `src/linear/LinearFormPrint.kt`): the `SetField` and `SetIndex` arms read a load's
  layout, so the comment shows the fourth operand of a three-operand op. The op line is
  right, as said.
- **Step 3's acceptance asked more than the step.** `initByValue` is the union
  construction's declared extension, named at about twenty sites that are the construction
  rule itself. What can stop naming it is the write accounting.
- **The five proofs have other names** (section 9): the first draft used their trace labels.

## The order of work

One step at a time, each measured before and after, pinned by a stress case, and green in
the loop before the next. A step that moves emission re-pins its goldens after reading them;
one that can reject a program lands report-only first. Sizes: S is a rule, M is a pass, L is
a subsystem. Each step is one validated commit, pushed, and the published bootstrap is
refreshed in the sibling checkout whenever the emitted C++ moves. Where a step forks, the
default is one rule: non-breaking before breaking, measured before kept, report-only before
enforced. Every default a step took is written under it.

*What was left, in order (2026-12-06; each is its section below).* Steps 13, 14, then 9 -
all in by 2026-12-21; steps 10 to 12 were in already:

1. **13. The finishing's loop.** Compile time only, emission byte-identical. It is in: its
   first four commits (the `time` topic reads the loop; the outer schedule, 17% off; the
   optimizer's reads/writes table and inner schedule, 15% more off; the expression folds read
   before they rebuild, the optimizer 22% off), and its fifth candidate ended by the stop rule
   (the flattening's jump-name collection: under 1% of the finishing to be had).
   - **After it, and not byte-identical: the fold walk writes back every statement's folds.**
     Built once as part of the fourth commit and set aside when it moved the emission (under
     the fourth commit's record). One commit; its gate is the corpus twice and every line it
     moves, read - as step 14's is.

     *Landed (2026-12-09).* `foldExprsUnder` answers for one visit now: on return
     `state.changed` says whether *that* subtree folded, and the parent reads it before it
     visits the next child - the latch is gone, and one run folds everything the list holds
     (`stress/fold-walk`: `return 0 - 1` in a block of its own emitted `_sm_expr5 = -1; return
     _sm_expr5;`, and `return 8 | 16 | 32` emitted `24; _sm_expr8 | 32`; both fold now, and the
     golden pins it - the previous compiler fails the case on its first `return -1;`).
     *What moved, and why:* 12 places on the tree with the compiler's own roots and 13 with
     every module (40 and 43 lines, 10 and 11 fewer) - `Str.findFrom`, `Str.lastIndexOf`,
     `Str.toInt`, `uiHitTestNode` and the two pass tables - and every one is a literal that
     arrived after a merge. The old walk folded one statement a round, and `mergeLocals` runs
     later in the same round: it merged a temp into another *before the constant the temp held
     was folded*, and a name written twice is out of `foldConst`'s reach for good - so
     `return 0 - 1` stayed a temp assigned `-1` and returned, and `value < (0 - 2147483647)`
     stayed `value < digit`. With the whole body folded in round one, `foldConst` sees every
     temp while it is still written once. The one body that reached the optimizer's guard
     (`uiKey`) no longer does: with every module the optimizer runs 2,658 times for 2,659.
     *Goldens:* six moved - `collections`, `lambda-infer`, `minui-layout`, `objects`,
     `plain-ext-call`, `strings` - and every line of them is one of those two prelude shapes;
     no case's own code moved. *Time:* within the noise of a machine in use (seven pairs; the
     finishing 2,827 to 3,199 ms against 2,388 to 3,477), and no count of the outer loop moved.
     *Verified:* `bun tools/stress.js` - **200/200**, then **200/200 with the walk and the
     verifier on**.

     *Found, and left:* a constant the lowering spells over three statements can still stop at
     two (`mask`'s last block in the case: `_sm_expr3 = 14; _sm_expr14 = _sm_expr3 | 16`).
     `foldConst` folds a temp's read into the next statement, which leaves an operation between
     literals that only `foldAll`'s *next* round folds - and `mergeLocals` runs before that
     round, over the two statements' temps while their values are still `6 | 8`; merged, the
     name is written twice. Deferring `mergeLocals` until the folds settle would fold more,
     and it is another commit's: it moves the emission too. After the holes, because a wrong
     answer outweighs it; before 14, because 14 moves goldens, and a byte-identical change is
     cheapest to read beside one that does not. (*It is done, 2026-12-22, by the merge's move
     onto the form*: `src/linear/MergeSlotsIl.kt` stands after the folds, last of all the
     passes, and the statement pass is deleted - `impl_specs/linear-il.md`, "The optimizer on
     the form".)
2. **14. The static initializer goes through the IL.** Step 8's last part. *In
   (2026-12-09); the record is under the step.*
3. **9. `SpanOf`, and the proofs on the form.** *In (2026-12-21): twenty-five commits to
   the twenty-fifth, then the flip, the walk on by default; the record is under the step.*

*Step 12 is in, seven commits (2026-12-05 and 06), in the order's rule:* a machine in a task
(and a generator over a later one) - a struct goes after the structs its fields name by
value; the linq call on a machine the task holds; the stale record pinned; a container
handed to a spawned task - a copy the child owns; a member call on a machine that resolves
to nothing - the compiler's report; a `suspend fun` named as a value - the compiler's
report; a pack to a `suspend fun` - the list made in a field of the caller. *Found on the
way and left open, by the same rule:* a plain `main` that awaits a task which spawns and
then drains, which never returns (a task-runtime question, its cause unread); the empty
pack; a lambda kept across a suspension, refused readably; a view *inside* what a task
returns.

The rule for the order is: a wrong answer; then a right program that does not build; then a
wrong program the wrong compiler refuses; then the compile's own time; then the structure.

*How a step is worked*, the same for all of them: read the step and the pages it names; take
its first move - a count, a probe, a reading - and write what it answered under the step
before anything is built; pin what is wrong with a stress case whose expectation is computed
by hand and which fails on the previous compiler (a refusal is pinned by
`expected.transpile-error`, a substring of the report); make the change; `bun tools/iterate.js
--full`; read every golden that moved; refresh the bootstrap in the sibling checkout when the
emitted C++ moved; record the step's numbers under it; commit and push (`ai/contributing.md`).
Where a first move answers differently from this plan, the plan is corrected before the step
is built, as "What reading the code corrected" did for the first draft. And a number this
plan rests on is re-taken by whoever works the step: the first reading here of the schedule
compared a fast build with a release one and read 18%.

### 0. Make the measurement true (S)

Type a `null` where it is created, so no body carries a dead `?`; fix the comment column
of `SetIndex`/`SetField`; give the `sema` trace a line number for every refusal (the
`hoistSpan` and `forWalk` refusals name a file and a template, not a line). Run the corpus a
second time with `--for-walk` in `iterate --full` (it is 11 s; one case exercises the walk
with a golden today).

*Accept:* `grep -c '?'` on a dump equals the count of untyped slots; every refusal line
names a line.

*Default:* the dump's type table lists only the entries something still names (a slot, an
operand, a method record), and a `?` interned for a slot that is typed later is typed
where it is created. The second pass is one `stress.js` step with three options of its own
- `--compiler-arg <text>`, `--work-sub <name>` (it writes `stress/.work/<name>/`, so the
two passes do not overwrite each other) and `--no-emission-golden` (the walk changes
emission by design) - the same step in the C# twin and in both of `iterate.js`'s step
arrays.

*Landed (2026-11-27).* Type tables with a `?`: 198 to 0, untyped slots 0 before and after;
store comments showing `?p<n>`: 105 to 0; refusal lines without a line: 0 of 5,266. A bare
`grep -c '?'` over the dump cannot reach 0 - the compiler's own source holds `?` inside
literals - so the type table is what the measurement reads. The second pass had never run
whole, and was 163 of 164: an indexed `for` over a range bound the index to the walk's
counter, which starts at the range's first bound (`for ((v, index) in 7..9)` printed 77).
Fixed in `forWalkAt` and pinned by `stress/for-walk`; one golden moved
(`stress/for-template`). The record is `impl_specs/capability-matrix.md`.

### 1. Type checks, report-only (M)

The type pass does not see every statement (above), so each comparison goes where its two
types already are. *An argument against its parameter:* in `convertArgument`, whose reach
test becomes one named predicate that the conversion and the check both read. *An
initializer against a declared type, a value against its assignment's target, a return
against the declared return:* new arms in `SemInfer.stmt`, which infers the value where a
type is declared. *A member against its receiver's class:* where the extractor meets the
member read - the class's fields (`semAllFields`), a declaration of that name, the type
pass's `memberReturn` - and a construction's arguments against the class's fields. The
conversions
the language already applies are the allowed list (`convertArgument` is the definition): a
borrow, a read through a handle, a derived value where its base is wanted, `null` for a
handle, a string literal where a view is wanted, a lambda where a callable is. A type the
rules cannot name reports nothing. Under `--check-types` first.

*Accept:* the corpus and the self-transpile report nothing; the five mistakes of section 6
are reported at their own line with both types in the language's names (`Str`, not
`Span<Char>`). *Risk:* a false positive on a shape the rules name imprecisely - that is what
the report-only mode is for, and each one found is a typing bug worth its own commit.

*Default:* reports go to a sink of their own (`src/sema/TypeCheck.kt`), rendered by
`diagRender` with `semaTypeText` after a one-line banner, and the emitted C++ does not
change.

*Landed (2026-11-27).* The corpus with the flag: 165 transpiled, 0 reports; the
self-transpile: 0 reports. The five cl.exe-reported mistakes report at their own line in
the language's names. The exemptions the tree taught: compound assignments, the
stringification builtins, the body's own class's fields, the `Opt`/`Res` surface, and a
parameter naming a type nothing declares. One bug found on the way: the const-params fold
moved a wrong-typed literal into the callee's body - it now declines a literal that does
not reach the parameter, so the mistake reports at the call. The record is
`impl_specs/capability-matrix.md`.

### 1b. Errors by default (S)

The commit after: the checks run for every program and a report fails the transpile,
`--no-check-types` is the escape hatch (the `--no-borrow` convention), the five programs
are `stress/diagnostic-type-*`, and the flip is a release note.

*Accept:* the five cases fail at their own line; the corpus and the self-transpile do not
move.

*Landed (2026-11-27).* Seven `stress/diagnostic-type-*` cases, one per shape - argument,
initializer, assignment, return, member read, member call, scalar member - each failing at
its own line; the escape hatch verified (`--no-check-types` transpiles a wrong program);
the corpus 172/172 and the self-transpile clean. One lesson: the slot hoisting turns an
initialized declaration into a bare declaration plus an assignment before the IL, so the
initializer comparison is the assignment's - there is no separate "initializer" wording.

### 2. Positions on ops, then the refusals (M)

An op carries a column as well as a line; the reconstructors stamp the op's position on
every node they build; a report with no position is an `internal:` diagnostic naming the op,
never a user diagnostic on the declaration. Then typed-IL step 5: each of the fourteen
refusals becomes a diagnostic with a position and a hint (`expression
statement` becomes "an expression statement must be a call"). Also the three `C4244`s: the
prelude's `Int.toString` narrows `Int64` to `Int` three times, in every program ever built.

*Accept:* the four misplaced reports point at their statement; one case per message; a
hello-world builds without a warning.

*Default:* none becomes a typed op. Six are the author's, each with a hint - `expression
statement` ("an expression statement must be a call"), `assignment target`, `compound
assignment target`, `type name in a value position`, `a cast with no destination`,
`constructor call with no destination`; three are the compiler's and stay `internal:` -
`statement`, `structured statement reached the IL`, `expression`. The `Unsupported` marker
is deleted in step 4, and only if nothing produces it then. The `C4244`s are `intToStr` and
`Str.addInt` (`src/rtl/rtl.kt`): each narrowing is spelled as the scalar conversion it is.
One helper appends an op with its line and its column, and every pass goes through it.

*Landed (2026-11-27).* Columns ride through the four passes and the hoist; the
reconstructors stamp; the six author's refusals report at their statement with hints (four
pinned, one per shape), the compiler's three keep the `internal:` wrap, and two refusal
sites proved unreachable (a bare `Point` and a statement construction both build) - left
in place, unpinned. The `C4244`s are spelled as the scalar conversions they are, and a
hello-world builds with zero warnings; 32 goldens moved by exactly that spelling, audited.
The record is `impl_specs/capability-matrix.md`.

### 3. The `Out` role (M)

The signature table gains a role for an operand the callee writes. The facts exist: the
borrow pass already infers which positions a callee writes (`bpInferWrites`, the author's
`mutates` marks and the fixpoint's proofs in one table), and `tryAdvance` and `initByValue`
are known at extraction. They flow into `IlMethod` as a write mask. Then delete
`ilPromoteInitReceiver`'s name test and both `tryAdvance(&slot)` special cases, and give
`&`/`*` one meaning each in the IL - an `Addr` op is an address, a `Box` op is a reference.

*Accept:* the scan of section 3 reports the 3 captures and nothing else;
`ilPromoteInitReceiver` and both `tryAdvance(&slot)` sites are gone (`initByValue` is the
union construction's declared extension and keeps its other sites). *Risk:* the address-of
spellings - the machine-field case is pinned by `stress/yieldable-receiver`, the parameter
case by `stress/borrow-for-pointer`.

*Default, two commits.* *3a:* `IlOperandKind.Out`, and `IlMethod` carries `writes` - the
argument positions the callee writes, the receiver at 0 - filled once in `methodIndex` from
the borrow pass's table and otherwise by one rule: a handle parameter is written unless the
callee is `data`, `borrow` or proved borrow-clean, and `mutates` narrows that to the
receiver. ReusePure and PromoteRefs read the mask. *3b:* `Addr dst, src` is the address of a
slot and `Deref` keeps only read-through, with the emission byte-identical. The out
argument follows "Decisions" below - `&place` bound to a `*P` parameter, by signature - in
`convertArgument`, which retires the extractor's rule and the `&slot` half of `CgCall`'s;
the receiver half joins `advance`'s twin as one rule keyed on the receiver's type.

*Landed (2026-11-27, 3a and 3b).* 3a: `IlMethod` carries `writes` and `grows`;
`IlOperandKind.Out` names the argument; `ilPromoteInitReceiver` is deleted; the scan
(`tools/_outscan.mjs`) reads 0 over 1,938 bodies. 3b: the interceptor is deleted - the
place rule lives in `convertArgument`, gated on the mask, running before the parameter
question (the machine step resolves no declaration); `CgCall`'s two machine arms are one,
keyed on the receiver's `..T` type and on resolving to no declaration; `Addr` is an
opcode (4,565 over the compiler's tree); the recorded place and the mask's position both
gate the emitter's `&` spelling (slot indices are reused by the passes). Emission
byte-identical, no golden moved. The typing twins in `CgExpr.kt`/`TypeInferCall.kt` stay
for steps 7 and 8. The record is `impl_specs/capability-matrix.md`.

### 4. The verifier goes strict (M)

With `Out` in the table the permissive verifier can check what it was meant to: every read
is preceded by a write on every path that reaches it (the CFG is the labels), every operand agrees with
its role, every call's arguments agree with its method record, every jump has a label.
`--verify-il` first, then after every pass in a debug build.

*Default:* `ilVerifyBody` moves to `src/linear/VerifyIl.kt` and always checks an operand
against its role, a call's arity against its method record, and every jump's label. Under
`--verify-il` - a new flag; there is none today - a forward must-be-defined dataflow over
the labels (an intersection at every join; an `Addr` that feeds an `Out` argument defines
the slot it addresses) reports `<slot> read before a write`, after every op-level pass in
`emitBodyAt` and `dumpIl`, naming the pass. The flag joins the corpus's second pass.

*Landed (2026-11-28) - with two changes from this default, both learned the hard way.*
The checks are **differential**: the language default-constructs a declared slot, so an
unwritten read is a value - the compiler's own tree carries 11 bodies with them (`trim`'s
bare `var out: Str`, returned empty when there is nothing to trim) - and "zero" was the
wrong target. The findings are taken on the form as extracted, each pass answers for what
it adds, and a finding a pass added fails the transpile naming the pass. And the analysis
is the **greatest** fixed point, every block starting full: iterated upward from nothing it
computes the least one, which cannot justify a slot defined before a loop and read inside
it - 11,006 false findings on the compiler's own tree, first read as the form's shape. Seen
catching two deliberately broken passes (the promotion: 3 findings; the fusion: 35), each
built by a healthy compiler; 0 reports on the tree and the corpus; about a second over
1,949 bodies. The walk also found a real read-before-write in a trace line
(`fn  lowers as a task`, no name). The dry run (`dumpIl`) verifies nothing: only the
emitted path does. The flag runs in the commit loop's second pass beside `--for-walk`.
The record is `impl_specs/capability-matrix.md`.

*Accept:* zero reports on the corpus and the self-transpile. *Why here:* every later step
is a rewrite, and this is what makes a rewrite that breaks a body name the pass that broke
it - in the last stage a miscompile took the compiler itself down, and the only tool left
was the published bootstrap.

*Corrected (2026-12-18) - the blocks are not only the labels.* The analysis split a
body at its labels, and a jump inside a block took the block's end state to its target,
so a flattened body's dispatch - a jump from the top of its first run - saw the
preheader's writes, which stand below it in the same run. The for-walk's rewrite found
it (step 9): a `Range` loop in a generator read its range through a slot the resume
never set, `stress/for-walk-form` answered `20` for `20 31 42`, and the verifier was
silent. A block ends after every jump and return now, and each block keeps its own
predecessors. Seen catching that rewrite before its fix; 0 reports over the corpus and
the tree otherwise; the form as extracted gains two unwritten reads on the tree,
`prettySymbol`'s bare `digits`, and none in the corpus; the time is unchanged (medians
13.6 s and 13.5 s, five interleaved runs). The record is in
`impl_specs/capability-matrix.md`.

*Added (2026-12-19) - the state object's fields, on a resume's path.* The analysis tracked
slots only, and a body the flattening made keeps its named locals in fields of its state
object: the for-walk's seventh commit wrote a loop variable's field a step late, and
`--verify-il` was silent. Where a body's first ops are a dispatcher - after the hoisted
storage, a chain of tests of one field of one slot against literals, two at least - the
state object's fields are storages after the slots, and at a join they read other edges than
the slots do: the dispatcher's jumps are left out, and each return hands its state to the
label its own literal resumes at. Over the corpus and the tree it reports nothing, and it
names the seventh commit's bug built again in a probe. The record is `impl_specs/for-walk.md`,
"A field read before its write on a resume's path".

### 5. Fold typed single-use temporaries (S-M)

`ilFolded` folds a typed temporary too when its one definition is pure and its one use is in
the same basic block. A call's result stays declared.

*Accept:* 1,138 falls to about 500; the goldens shrink, read and re-pinned; the bench rows
do not move.

*Default:* kind `Temp` or `Expression`, one definition, one use, a pure definition
(`GetField`, `GetIndex`, `GetStatic`, `SetVar`, `CopyValue`, `BinaryOp`, `UnaryOp`), no
`Label` between the definition and the use, a spellable type, no closure; the slot's
`Declare` goes with it.

*Landed (2026-12-02) - with one narrowing this default did not have, and two gates the first
cut taught.* `ilTypedTempFolds` (`src/codegen/IlSlot.kt`) decides once per body, after the
counts: a compiler-made slot of kind `Temp` or `Expression`, one definition, one read, a
pure definition (`ilFoldPureKind` - reads, copies, addresses, arithmetic), and between the
two nothing but other such definitions and a `Declare` (a label ends it, and so does a
call, a store or a jump), none of them writing a slot the definition reads; and the read is
a read - not an `Out` argument, not the slot's address (an `Addr`, a `Deref` over a value),
not the place a store writes through. **The two gates.** A `SetVar` from a literal never
folds: a pool entry is a view and an integer literal is 32-bit, so a call would resolve
against another overload. And where the emitter can infer a type for the built expression,
it must be the slot's - a temporary declared `*Base` over a derived value keeps the
`reinterpret_cast` its definition applied (`ilFoldTypeAgrees`). Where it can infer nothing -
a closure's captured field, rebuilt as an expression - the slot's declared type travels with
the expression (`IlSlotType`, the first thing `inferType` reads). **The fold exposed three
weaknesses in the emitter, each fixed:** `inferType` over `copy(x)` answered the handle
where the type pass says the pointee; a concatenation part that is an expression had
`.data()` appended outside it; and a member access on a rebuilt expression guessed `.`
or `->`. **The bench moved one row, and the fold was narrowed.** `graph` read +12% in
both interleaved rounds. Pinned to one fast core it was 896 against 1,041 ms, the same on
another fast core and *nothing on a slow one* (6 slow and 12 fast logical processors, 1.65x
apart); the image base was not it; the machine code was - 132 of 133 functions
byte-identical, `main` scheduled differently in its BFS loop. The fold's sites in that one
function, put back by hand a group at a time: all of them restored the row; the build
loop's changed nothing; all five of the BFS's restored it; **only the three that copy a
record** (`_sm_base14 = (_sm_span5.ptr[c]); _sm_w_2 = _sm_base14.to`) restored it; only
the two scalar ones changed nothing. So a record's copy stays a named object
(`ilIsScalarOrHandle`): 12,635 of the 14,398 the full fold inlined at emission, and the
row is the step-4 compiler's within 1%, pinned and unpinned. **Reading 39 goldens was made
mechanical first** - structure (only a temporary's assignment goes, a declaration line
changes, a use line changes in place), skeleton (a changed use line is the old one with a
temporary's name grown), definition (what grew is what the temporary was defined as, in
the same function): 1,944 temporaries' assignments gone, 692 changed, 717 use lines, and
1,085 of 1,085 grown names confirmed. *On the compiler's own tree:* 122,691 to 112,782
lines, 34,049 to 26,163 temporary assignments, 101,337 to 77,675 temporary-name mentions;
`stress/by-value-copy` pins the by-value boundary the fold's argument inlining was read
against. The record is `impl_specs/capability-matrix.md`.

*The bound (2026-12-21) - a link past the fold's depth is a named slot.* Found while probing the
note that the compiler's time is square in a body's nesting depth (to 160 levels of nested `if`s,
calls, loops and sums, it is not): a member chain of twenty-six links read whole, twenty-five in a
comparison, twenty-four as a call's argument, was refused -
`internal: the body of 'ns1_f' is not expressible in the IL ('GetField' cannot be expressed yet)` -
by the published compiler, under every flag. The spelling rebuilds an inlined slot's value by
recursion (`ilSlotNode`, `ilOpValueNode`), one level per link, and asked deeper than twenty-four it
answered an empty node; the second question builds a link's expression from the link down, so it
never saw the level the statement adds above it. `ilFoldDepth` names the bound, and
`ilDecideTypedFolds` asks a second question, between the first and the third: read in definition
order, a link's depth is one more than the deepest inlined link it reads, and a link that would
stand at the bound stays a named slot, typed or not (`IlFrame.deepNamed`, which `ilFolded` reads
before either rule) - the links that read it start again from depth one. So a chain of two hundred
links is eight lines of twenty-five reads each (`stress/deep-member-chain`, its expectation by hand;
the previous compiler refuses it at its first chain). No other program's emission moves: the 145
corpus cases that emit are byte-identical to the flip compiler's, and the compiler's own emission
too - none of its chains reaches the bound. The compiler's own C++ is 129,480 lines and 4.39 MB. The
self-transpile is at parity (4,218 ms at best and 4,428 at median against the flip compiler's 4,179
and 4,333, five alternating pairs). Verified: `bun tools/stress.js` - **220/220** with the emission
goldens under `--verify-il`, **220/220** with the walk off; the self-compile under the verifier, no
finding; the bootstrap fixed point holds.

*The rest of the step (2026-12-25) - an expression slot folds at its read, and a call's result
where C++ sequences it.* The first question above was asked of every compiler-made slot, but
`ilFolded` let only kind `Temp` take the answer, so the lowering's own expression slots - the
many - never folded; and "a call's result stays declared" was the whole rule. Three changes,
each a value's kind on the form: an `Expression` slot folds on the answer taken for it; a call
between the built-in scalar types (`Int64(x)`, `Char(n)`, `ilScalarConversionOp`) is a pure value
- named like a scalar is not enough, `UInt64(12345)` under `import unsafe` builds that module's
class; and any other call's result folds into the very op that follows it, and only where
C++17 sequences the call first (`ilCallBearingFolds`): a `return`, a branch, a unary operator,
the right-hand side of a store, a call's one argument or its receiver, an operand of a binary
operator beside a literal. Everywhere else C++ leaves the order of two operands to the
compiler, where the form's is explicit, so a loop's `i < c.size()` stays two lines. A chain that
carries a call - its definition is one, or it reads a slot that does - is asked the same at its
own read, in a pass between the first question and the depth (`ilDecideTypedFolds`). The
compiler's own C++ 130,553 to 128,217 lines; the corpus's emission 3.0% fewer; 53 goldens
re-pinned, read by classification; the bench rows do not move, every checksum the same. The
record is `impl_specs/capability-matrix.md`.

*Read again with the compiler's own count (2026-12-26), and the second rule.*
`--diagnostics il` prints, with the measurement, one count per reason a compiler-made slot
does not fold (`ilFoldRefusals`): the reading a rule is ranked by, taken in the compiler. (A
scan of the dump had ranked a rule worth 21 sites first - it counted a slot's own `Declare`
as a read.) Over the compiler's tree: 5,267 a record stays a named object, 4,077 not defined
exactly once, 1,542 read more than once, 1,174 an address with a call between it and its
read, 701 a call in its expression read where C++ does not sequence it first; over the
sixteen benchmarks the last is 183 and the shape that matters. A call's result folded only
where C++ sequences the call first, because everywhere else C++ chooses the order of two
operands - and the order is the form's whenever the other operand observes nothing a call
can change (`ilInertOperand`): a literal, or a named slot of a scalar or a handle type that
nothing in the body addresses (`ilAddressedSlots`). So `i < c.size()` and
`substr(self, 0, size(self))` fold; a concatenation's part still does not, being spelled
three times. The compiler's own C++ 128,217 to 128,006 lines; the corpus's emission 659
fewer; 31 goldens re-pinned, every hunk classified; the bench rows do not move. The record
is `impl_specs/capability-matrix.md`.

### 6. The element lands in the loop variable (S, after 3 and 5)

The `for` binding (`val v = _sm_item<n>`) becomes the step's own out argument: `v` is
assigned nowhere else, and the slot has no other use. In the compiler's own IL that is 739
steps, 734 copies and 750 slots, in 471 bodies. The out slot stops being a name-keyed
template part and becomes what it is: a temporary a pass can forward.

*Accept:* no `SetVar v, _sm_item<n>` remains in a dump.

*Default:* the template declares the loop variable as the out slot itself, and its
declaration carries the template's id as an attribute; `forItemMachine`, the checker's
val-ness rule, `bpClassifyPlace` and `forWalkAt` read that attribute where they read a
`_sm_item` name today. Assigning to a loop variable stays the diagnostic it is.

*Landed (2026-12-02) - with a change from this default, and a latent step-3b bug fixed on the
way.* Declaring the loop variable outside the `while` in `parseFor` leaks the name into the
enclosing scope (`val x = 1; for (x in xs) {}; println(x)` and sequential `for (x in ...)`
loops) unless wrapped in a `StmtBlock` that sema, borrow analysis and `forWalkAt` do not
handle. Instead, `parseFor` keeps the binding scoped inside the loop body - preserving
scoping, the `cannot assign to val` check, `bpClassifyPlace` and `--for-walk` unchanged -
and `linMergeForElements` (`src/linear/SimplifyNames.kt`) folds every machine-form binding
(`semaForElementSlot`, `src/sema/SemaCall.kt`) into its out slot inside
`linFinishForEmission`, right after `linRenameShadowed` has given every declaration a unique
name and before hoisting and IL extraction. **The step-3b bug this exposed:** `IlBody.outPlaces`
recorded out-place slots by slot index alone, which worked only while `_sm_item<n>` was never
passed to another callee. Once a pointer loop variable (`for (*lambda in unit.lambdas)`) became
the out slot itself and was passed to a mutating call (`ilReuseExprs(lambda, pure)`),
`ilCallNode` wrapped it in `ExprRef` (`makeRef<...>(lambda)`). `IlBody.outPlaces` is deleted
and replaced by `IlMethod.places` (comma-separated argument positions on the call record, keyed
in `methodIndex`), so `&slot` applies only at the call site and argument position where
`convertArgument`'s place rule fired. *On the compiler's own tree:* `2,770` `_sm_item<n>` lines
and `762` `SetVar ..., _sm_item<n>` copies in the IL dump drop to **0** and **0** (`1,259`
`tryAdvance` steps); the amalgamated C++ drops `113,158` to `112,128` lines on the same source
tree (`112,127` lines, `3.67 MB`). Nine emission goldens moved (`55` copies gone), audited
mechanically (7 clean; the 4 remaining hunks in `collections` and `minui-layout` are storage
reuse no longer aliasing the out-slot loop variable, two unused `Char` loop variables keeping
their source names, and one newly fused `strCountDigits`/`strAddInt` in `collections`).
`stress/diagnostic-for-val` pins `cannot assign to val 'v'`. Bench (P-core pinned, interleaved,
3 reps): `particles` `0.989`, `sum` `1.003`, `records` `1.012`, `graph` `0.981`, `strlist`
`0.994`, `words` `1.002`. The record is `impl_specs/capability-matrix.md`.

### 6b. The machine writes through its out slot (M, measured)

The machine-side twin of step 6. Today `tryAdvance(self, out)` is a wrapper generated over
the step (`src/codegen/IlMachine.kt`): the step writes the `current` field and the wrapper
copies it out, on every element of every loop. The step takes the `out` parameter itself -
each suspend point writes `*out` (`yldExpandSuspend`, `src/linear/Yield.kt`) - and
`advance(self)` is what gets generated, as `tryAdvance(self, &self->current)`.

*Accept:* no `current` store on a suspend; `stress/machines` and the `yield*` goldens read
and re-pinned; the bench rows interleaved, `particles` among them (the machine's step is
the shape MSVC pattern-matches there, `impl_specs/for-walk.md`). If no row moves, the
number is recorded here and the fold is not kept.

*Measured and not kept (2026-12-02).* Built and verified through stage 2 self-hosting and
179/179 stress cases (`yldExpandSuspend` writing `*out`, `linLowerYield` lowering
`tryAdvance`, `IlMachine` generating `advance(self)` as `tryAdvance(self, &self->current)`;
zero `self->current` stores on suspend; `-52` lines on the compiler's own C++). Measured
interleaved on a pinned fast core (`cpu 10`, 3 reps) across all 12 `for`-using benchmarks:
`particles` `0.944`, `sum` `0.973`, `push` `0.958`, `strlist` `1.001`, `records` `0.991`,
`tree` `0.972`, `interp` `1.013`, `graph` `0.992`, `words` `0.971`, `sexp` `0.992`, `scene`
`1.004`, `blur` `1.009`. The four rows that looked slightly faster were re-measured over 7
interleaved reps on another fast core (`cpu 12`) to strip cold first-run warmup: `particles`
`261` vs `259` ms (`0.995`, min `259` vs `257`), `push` `90` vs `91` ms (`1.010`), `sum`
`152` vs `153` ms (`1.010`), `words` `829` vs `859` ms (`1.036`, min `787` vs `779`). No
row moves - MSVC `/O2 /Ob3 /GL` already inlines `advance(self)` into `tryAdvance(self, out)`
and folds the intermediate `self->current` store/copy away - so per D1 the fold is reverted
and not kept. The record is `impl_specs/capability-matrix.md`.

### 7. One type oracle (L)

The frame has a type for every slot. The emitter stops deriving: it reads a name's type
from the frame, then a reconstructed node's from the op that produced it, and the arms of
`Emitter.inferType` are deleted as they stop firing (a trace counter says which still do).
When the emitter has none left, the checker's are asked what they are for - the five
proofs of section 9 that run before the type pass - and either move after it or keep only
what they need. `semPointeeOf` goes with them.

*Accept:* 17 expression kinds, each typed by one function.

*Default:* `SemInfer.infer` is the oracle - it is the rule-set that covers all 17 and left
no `?`. The emitter's reconstructed nodes carry their slot and `inferType` answers from the
frame first; a counter per arm under `--diagnostics codegen` says which arms still fire, and
each is deleted at zero. The checker's `exprType`/`iteratedType` keep their scope bindings
and ask `semTypeOfExpr` for every type, so the five proofs stay where they run.

*Landed (2026-12-02 and 2026-12-04, two commits) - with one rule moved into the oracle,
and a compile-time cost recorded.* **7a, the emitter.** The counters said every arm still fired, so nothing
could be retired one at a time: instead every slot the reconstructors build is stamped
(`IlSlotType` - each unfolded name, not only a folded one), and `Emitter.inferType` is the
stamp, then the oracle (`semTypeOfExpr`, over the program's facts). Its 17 arms and
`functionReturn`/`memberCallReturn` are deleted: on the compiler's tree 75,545 questions
read the stamp and 58,841 asked the oracle. Three goldens moved - the oracle substitutes a
generic field and sees through a generic alias where the emitter's copy could not, so five
more single-use temporaries fold. **7b, the checker.** `exprType` and `iteratedType` are
the kinds each question asks about, and nothing else: each is typed by the oracle against
the checker's own scopes (`oracleType`, the frame flattened once per scope change). Eight
helpers that were a second copy of the call, member and literal rules are deleted (314
lines), `unionArgType`'s literal arms too, and `semPointeeOf` - it was `semPointee`.
*One rule had lived only in the checker* - a container's wrap, `xs.iterValues()` as the
machine over its span's element - because the checker asks before `spanForAt` rewrites the
receiver; it is the oracle's now (`semWrapElement`). *The facts the checker hands the
oracle had to be the emitter's*: each function's package (a machine's class is qualified by
it - the self-build refused `ilDecideTypedFolds` until it was) and a native extension as an
extension. *Equivalence, by the recipe below:* on the corpus the decision sets differ in
one case - `json-read`, where two bindings in `jsonnode.kt` are now promoted to a place
(`node`, `text`) and three refusals name the gate that decides them; on the tree the same,
plus two in `Scanner.kt`. No `spanFor`, `promoteFor`, `forWalk` or `hoistSpan` decision
moved; the 42 goldens are byte-identical, and the 16 bench rows' C++ differs only in its
path comments. *The cost is the checker's questions going through overload resolution:*
the self-transpile reads 3,622 against 3,726 ms (min of seven alternating runs), **+2.9%**
- 6.2% before the frame was cached. The compiler's own C++ is 110,730 lines (3.63 MB).
The record is `impl_specs/capability-matrix.md`.

*Found while debugging, and fixed (2026-12-19) - the oracle asked the same question again
per rule.* A concatenation of k pieces took time exponential in k: 246 ms at six, 72 s at
nine, and a ten-piece one did not finish in nine minutes. The stage was the emitter's
collection (`--diagnostics time`: 7,406 of 7,422 ms at eight pieces): its reach walk asks
at every `+` whether an operand is a string (`reachOperandStringy`), and the oracle's rule
for `a + b` inferred the left operand's type three times and the right one's again per
operator candidate - once to find a declared operator, again for the wider numeric type,
again for the result. Each operand is inferred once now (`operatorBinaryReturn` takes the
types). `stress/concat-pieces` pins it: over 120 s before, 153 ms after; eight, nine, ten
and sixteen pieces at about 150 ms, where the compiler before took 7.5 s, 72 s and more
than nine minutes; and the other nested shapes probed - calls in calls, a right-nested
sum, a chain of call results - take under 200 ms at depths 16 and 24. The emission is
byte-identical: every corpus case, with the walk off and on, and the compiler's own
sources.

### 8. Calls are spelled from a record (L)

`IlMethod` carries what the extractor resolved: the symbol, the package, the kind, the
template arguments and each argument's conversion. `ilCallNode` stops rebuilding syntax and
the emitter spells the call from the record. Then the 50 name-keyed sites in codegen lose
their input and retire one call kind at a time - construction, extension, native,
protocol, static, machine step.

*Accept:* a call resolves once; no `calleeText ==` remains in `src/codegen/`.

*Default:* `ilCallNode` is replaced by `ilCallText`, spelled from the record, and the
name-keyed sites retire one call kind per commit: construction, extension, native, protocol
(`Opt`/`Res`, `toInt`, `size`), static, machine step.

*Corrected (2026-12-04, before starting) - the count, and two shapes the default did not
see.* The 50 name-keyed sites are 17, and only 8 are calls: in `CgCall.kt`, `iterValues`
on a machine (the identity), the two enum conversions (`toInt`, `fromInt`) and the four
`Opt`/`Res` arm builders (`some`, `none`, `ok`, `err`); in `IlConcat.kt`, the two
stringification builtins. The other 9 are not call resolution at all - 7 name the bodies
of the `union class`'s generated methods in `CgEmitType.kt` (a table of generated names,
which a record cannot replace unless the generator stamps the kind on what it generates),
and 2 are a type's spelling (`SmallVector`). **Two shapes stand in the default's way.**
*A static initializer is spelled from syntax, with no IL* (`emitStaticInit` calls `expr` on
the initializer directly), so a call in one reaches the emitter unstamped: deleting the
name tests from `CgCall` breaks `val x: Opt<Int> = Opt<Int>.some(1)` at file level until
that path goes through the IL or keeps a syntax-only fallback. *And the machine identity
is not a no-op*: `x.iterValues()` on a machine answers `x`, but as a value the call
copies it - `var _sm_forN = src.iterValues()` steps a copy and leaves `src` where it was
- so resolving the identity at extraction (the `getAs` precedent, `IlOpKind.Cast`) would
make the loop step the caller's own machine. It is a copy that must stay a copy, spelled
from the record as one. *Revised order:* the record and its stamp first (byte-identical),
with the emitter reading the stamp where there is one; then one call kind per commit
among those 8; the static-initializer path last, since it is what keeps a name test
alive.

*Landed (2026-12-04, part 1) - the record and its stamp; emission byte-identical.* The
seven `calleeText ==` tests in `CgCall.kt` are gone. `IlMethod` carries `surface`
(`IlCallSurface`: `Declared`, or what the call is when no declaration answers it -
`MachineIdentity`, `EnumToInt`, `EnumFromInt`, `ArmBuilder`), decided once at extraction
by the one rule (`src/linear/CallSurface.kt`) from the facts the emitter spelled by: the
receiver slot's type, the receiver as a type name. `ilCallNode` stamps the rebuilt call
with its record (`AstNodeAttributeKind.IlCallRecord`, the index into the body's
`methods`), and the emitter reads the stamp; a call spelled from syntax - a static
initializer, which has no IL - asks the same rule with its own tables, which is the path
that keeps the rule in the emitter until the last part. *Checked before it was trusted:*
with the old name rule left beside the stamp on every IL-built call, nowhere did the two
disagree - on the corpus 90 calls carry a surface other than `Declared` (`iterValues` 22,
`toInt` 63, `fromInt` 5), on the tree 12, and an arm builder once in a probe (it needs
`return (Opt<Int>.some(x))`, the shape the checker's rewrite does not visit; the authored
spellings never reach it). The 42 goldens are byte-identical, and so is the whole
compiler tree compiled by the step-7b compiler and by this one (110,992 lines). The
self-transpile reads 3,666 against 3,662 ms (min of seven alternating runs) - parity.
*One table fewer:* the four arm builders' names were spelled in the checker
(`expandResOptCtor`) and again in the emitter; they are `semArmBuilder` now, read by the
rewrite, by the rule and by the spelling. *The eighth site stays, and here is why:*
`IlConcat.kt`'s reach scan is not a resolution. It runs over a declaration's syntax before
anything is extracted, so there is no record for it to read, and `fmtStr` is a prelude
function authored code calls too (the `express` examples), not only the shape the parser
makes; it asks the fusion's own shape by name, and the acceptance is met as written.

*Landed (2026-12-04, part 2) - a member call names the declaration it spells; emission
byte-identical.* The emitter resolved every member call a second time, at each spelling:
`findExtensionFn` walked the name's declarations for the first whose receiver unifies with
the receiver's type at the call's arity. The extractor asks that rule once
(`spellingTarget`) and the record carries the answer (`IlMethod.declAt`, an index into the
function facts, which the emitter fills from its own `functions` list in order); the
member arm and `ilSretKey` read it. *It is a second question from `callTarget`, on
purpose.* Measured with both answers beside each other on every member call (15,227
spellings, tree and corpus): the extractor's *conversion* target and the emitter's lookup
disagreed on 86 - the conversion target declines an ambiguity the spelling must still
name (`toJson`, `splitIter`, the generated `initByValue`), and with a single same-named
candidate it never looks at the receiver, so a protocol's dispatch (`T.countItems()`)
resolved to the one concrete `Crate.countItems`. The spelling target, asked by the
emitter's own rule, disagreed on 3. *The record is preferred, not trusted blindly:* a
record that names none falls back to the lookup, which keeps the two shapes the extraction
cannot see spelled as before - `counts[0].value()`, whose name only the emitter renames
(`resOptMemberName`), and a `ref class` field receiver (`this.id.toString()`). The 42
goldens are byte-identical, and so is the whole compiler tree under the part-1 compiler
and under this one (111,171 lines); the self-transpile reads 3,718 against 3,699 ms (min
of seven) - parity.

*Landed (2026-12-04, part 3) - a native extension from the record; emission
byte-identical.* The largest share of what still looked a name up was a native's member
(`xs.append(x)`, 6,350 spellings): `findNativeExt` walked the name's native overloads for
the first that takes the call's arity and whose receiver unifies. The extractor asks that
rule once too (`nativeSpellingTarget`), and only when no declared function answers - the
one case in which the emitter reads on; `IlMethod.nativeAt` is the index into the name's
native overloads, which the emitter's facts fill from its own table in order (the fact
needed the arity for this: `SemExtFact.argCount`). A record that names a native extension
is known not to name a declared one, so `findExtensionFn` is not asked. *Measured as
before:* on every member call the record and `findNativeExt` agreed - 6,348 found in both,
53 none in both, 0 apart. The record is preferred with the lookup as the fallback, as in
part 2. The 42 goldens are byte-identical, and so is the whole compiler tree under the
part-2 compiler and under this one (111,314 lines); the self-transpile reads 3,726 against
3,724 ms (min of seven) - parity (asked for both rules on every call, it read +1.9% on the
median; the native rule runs only when no declared function answers). *What is left of
this step:* both lookups now run only for a record that names neither - 56 of the 15,227
spellings by the measurement: a native declared *inside* a class (`List.reserve`, spelled
as a C++ member access), a machine's step, a protocol's dispatch, and the three receivers
the extraction cannot type; then `attachMachineCallArgs` (the same rule against the raw
slot type), the by-name lanes for a receiver whose type is unknown, a call through a type
name, a plain call's package, and the static initializer, spelled from syntax.

*Landed (2026-12-04, part 4) - an operation names the operator it spells; emission
byte-identical.* A `BinaryOp` carried an operator text and nothing else, so the emitter
resolved `a + b`, `a == b` and `x[i]` again at every spelling (`operatorBinaryFn`,
`operatorFn`: `findExtensionFn`, then the string-view fallback for a `Str` operand). The
four operations now carry the answer: `BinaryOp`, `GetIndex`, `SetIndex` and `IndexAddr`
end with an `Operator` operand - the operator function's record (`plus`, `equals`,
`compareTo`, `get`, `set`), or -1 for the built-in spelling - on a new operand kind that
no analysis reads as a slot. The extractor asks the emitter's whole rule once
(`operatorRecord`, `indexOperatorRecord`), the view fallback included, and the rebuilt
node carries it under the same stamp a call does; the emitter reads the stamp and does
not look the operator up again. The verifier checks the operand like any other (the
always-on structural check is what would catch a pass dropping it), and the dump names
the operator in its operand column - on the compiler's own IL `equals` on 1,486
operations, `get` on 371, `set` on 43, `compareTo` on 5 - where `-` is the built-in.
*Measured before it was trusted, on every spelling:* the record and the lookup disagreed
nowhere - 13,841 binary spellings (1,835 to a declared operator, 12,006 built-in) and
2,702 index spellings (332 declared, 2,370 built-in), tree and corpus. So this record is
trusted where it is stamped, with no fallback; the lookup remains for a node spelled from
syntax, for the compound fold (`x += y`, which the emitter re-spells as `x + y`), and on
the error path of an index write. The 42 goldens are byte-identical, and so is the whole
compiler tree under the part-3 compiler and under this one (111,898 lines). The
self-transpile was not measured when this landed (a local model server held the machine);
measured after, it cost about 1% - the note below says where that went.

*Measured (2026-12-05) - what part 4's 1% was; the signature tokens are split once.* On a
quiet machine the self-transpile read 4,036 against 3,999 ms (mean of fifteen alternating
runs; the minimum 4,001 against 3,946), and a layout perturbation of the same source moved
it 0.14%, so the 1% was work. Timers in both compilers, on the same input: the operator
resolution costs what the emitter's lookup used to - so moving it was a wash, and a memo of
it, built and measured, recovered nothing and was dropped - while the concat fusion read
1.21 times and the structural check 1.12. Neither asks about operators. Both ask
`ilOperandKind` for every operand of every instruction, and it split the opcode's signature
string on every question - a token list built character by character - so a `BinaryOp`
with a fifth operand asked a fifth time and split a longer spec each time. (`ReusePure`
had grown a private copy of this cache, with a comment saying why.) The tokens are one
table now (`ilOperandTokenTable`: a row per opcode, split once beside the signature
table), read by `ilOperandKind`, the structural check and the dump; the private copy is
gone, and so is a split the dump printer made and never read. Emission is byte-identical
(the tree under the previous compiler and this one, 112,093 lines, and the 42 goldens);
the self-transpile read 8,127 against 7,875 ms, **-3.1%**, in fifteen alternating runs on
a loaded machine (a local model server held about half of it) - 1.9% under the part-3
compiler. One cost of the fifth operand is left as it is: `List<T>` is `SmallVector<T, 4>`,
so a five-operand instruction allocates when it is built and when a pass copies it.

*Measured (2026-12-05, the structural check) - and what the wall time cannot say.* The
check had the same habits in its own loop: a copied `IlOp` (which allocates for a
five-operand instruction), and a formatted line and a formatted opcode per instruction,
all for a finding that almost never comes. It reads the op through its pointer now and
spells nothing until it has a finding; the messages are unchanged, checked against the
previous check on 1,167 corrupted bodies (twelve corruptions, cycling by body - every
finding path but "an op with no signature", which no opcode reaches). *Timers, both
compilers on the same input, alternating runs:* the fusion 93 against 20 ms, the
structural check 44 against 9, emission 620 against 475, the five phases together 1,399
against 1,144. *The wall time, though, cannot settle a change this size:* fix 1's binary
read 3,961 ms and this one 4,079 (ten alternating runs each), and the same two sources
with two functions moved within one file - the same code, another layout - read 3,949 and
3,918. The best layout of this tree is 0.8% under the best of fix 1's, as its timers say;
the binary it builds as written is 3% slower than the previous commit's, by layout alone.
So every wall number in this file - the parities, "costs 2.9%", part 4's 1% - is inside
that spread unless the timers behind it say otherwise, and a change under a few per cent
is settled by the timers now (`--diagnostics time`, below, and the last section). Source
is not reordered to buy a layout: one build per layout is not evidence.

*Where the self-transpile's time goes (2026-12-05; `--diagnostics time`, a quiet machine,
about 4.0 s).* The compile's stages: reading and parsing 276 ms, generators 24, the
rewrites before the analysis 292, the analysis 357, the emission 3,039. The emission's
steps: collection 106, tables 0, types 2, statics 0, prototypes 18, initializers 0, the
body pass 2,905, generators and rendering 2. A body's stages: lowering 564, type inference
94, **finishing 1,329**, extraction 436, concat fusion 14, reference promotion 11,
pure-call reuse 25, spelling 361 - and 68 outside them (closures, signatures, twins).
So the body pass is three quarters of the compile, and inside it `linFinishForEmission`
- the shadow renaming, the use-def cache and its rewrite loop over the lowered syntax
(`src/linear/SimplifyNames.kt`) - is a third of the whole, more than the entire IL after
it (847 ms). This plan has been working on the smaller part of that pass; what the
finishing spends its second and a third on is the next measurement to take.

*Measured (2026-12-05, the finishing) - what the second and the third are spent on.* Timers
around each stage of `linFinishForEmissionInner` (`src/linear/SimplifyNames.kt`) and around
each pass of `linOptimizeBody` (`src/optimizations/Optimize.kt`), one build, `--root src
--root modules`, 2,056 bodies; a throwaway instrumentation, restored after the reading. The
finishing's 1,383 ms: **the linear optimizer 752** (54%), the block flattening 270 (20%),
the peephole 140 (10%), the shadow renaming 106 (8%), the hoisting 99 (7%). Its loop ran
4,545 rounds. Round 1 for every body; round 2 for 1,975 - as many as had a declaration to
hoist in round 1, and the loop is kept alive by that one-time event (hoisting changes
again in no body); in round 2 what changes is the peephole in 512 bodies and the optimizer
in 2; round 3 (514 bodies) changes nothing. Rounds 2 and 3 cost 421 ms of the loop's 1,262
and buy those 514 changes. Inside the optimizer: 8 passes over 6,105 rounds - 48,840 pass
runs, 2,426 of which find anything (5%). `foldAll` is the dearest (234 ms, 119 hits in 6,105
runs), then `mergeLocals` (192 ms, 1,329 hits), `deadLocals` (103 ms, 32 hits), `foldConst`
(99 ms, 28), `deadStores` (68 ms, 32), `foldBranch` (29 ms, 28); `threadJumps`,
`foldLabels` and the use-def walks (6,058 of them) cost 74 ms together. Each round also
rebuilds the statement list four times - the hoisting, the peephole's two passes, the
flattening (which copies every statement) - over 45,196 statements coming in: 207,000
visits by the hoisting, 242,000 by the peephole, 239,000 by the flattening, 280,000 by the
optimizer. So the finishing is not one dear pass: it is four stages and eight passes run
again and again to almost no effect, on lists rebuilt from scratch each time. What that
suggests, in order of what it can save: a stage runs again only when something upstream of
it moved (the loop's rounds 2 and 3 are the bound - 421 ms - and the needed part of them
is small); a pass asks of each statement the one question that lets it skip the walk
(`foldAll` costs 38 µs a run and finds something 119 times in 6,105); and the lists share
nodes instead of copying them. A `--profile` call tree of the same compile was taken and
not read (`impl_specs/profiling.md`). *The numbers are one build on a machine that was
loaded, and are ratios rather than times:* a second run of the same binary read the
finishing 1,307 against 1,391.

*Landed (2026-12-27, part 5) - the rebuilt node goes; emission byte-identical.* The
spelling no longer rebuilds a syntax node for an operand to print it with the expression
printers: a value printer spells the ops (`src/codegen/IlPrint.kt`, `IlPrintCall.kt` - a
call from its record, the indexers and the operators from theirs), its text and its type
both read off the form. Gone with the node: the sixteen builders and the two stamp globals
(`IlSlot.kt`), `CgCall.kt`, the expression printers of `CgExpr.kt` and `CgResolve.kt`,
`cgPrecedence`, the `IlSlotType` and `IlCallRecord` stamps, and `Emitter.inferType` - so
the oracle is not asked at emission for anything the form spells (step 7's bridge is gone
with it; `cgOracleTypeIn` stays for what is still a node, reachability and a static
initializer's expressions). The record grew one field for it: `IlMethod.valueType`, the
type the call *answers* where that is not the destination's (`returnType` was the
destination's all along). The lookups the node printers made by name it makes by name -
`findFunction`, `nativeSymbols`, `functionPackage`, `dataClassNames`, the receiver and
native lanes - so nothing moved; the check was the corpus (156 cases that emit) and main's
whole tree under the compiler before and under this one, byte for byte, and a second
agent's probes, one of which moved and was closed: an index value the extraction had not
asked about (a store's span-direct target) answers a declared `operator get` first, as the
oracle does. The reading, the numbers and an open find (a span write into what a by-value
`get` returns) are in `impl_specs/linear-form-next-session.md`, "Step 2's record".

*Sized (2026-12-04, after part 3; operators landed in part 4) - what is left, by what it
costs.* The compiler's own IL has 19,141 calls, 1,389 constructions, 7,701 binary
operators and 772 index reads.

- *Operators and index reads* were the one class left that was resolved twice, and the
  one the inventory never counted: not `calleeText ==` sites, which is why the count of
  17 missed them. Part 4 carries them (above). One copy of the rule still lives in the
  extractor: `isOperatorIndex` decides whether an index is a *place* or an operator's
  value before any slot exists, by its own walk of the same declarations.
- *Constructions* (1,389) are decided by name tables - `dataClassNames`, `typePackage`,
  the union flag - with no overload to choose; *a static call's symbol* is the first
  native extension of the name on that type (`staticCallSymbol`), a handful of calls.
  Lookups, not resolutions; cheap to move onto the record, and little to gain.
- `attachMachineCallArgs` asks `findExtensionFnByType` against the *raw* slot type, which
  differs from `declAt` for a pointer-to-machine receiver (no template arguments are
  attached there today), so it cannot read `declAt`. *Corrected (2026-12-05, step 12):* for a
  pointer-to-machine receiver arguments *were* attached - the pointer itself, as `_SmIter`
  (`C2664`); the slot type is read through the pointer now, as `ilCallNode` reads it.
- *Fixed (2026-12-04, part 5).* `callTarget` checked the receiver only to break a tie:
  with a single same-named candidate it never looked, so a protocol's dispatch
  (`value.countItems()` on a `T` with `T: Countable`) resolved to the one concrete
  `Crate.countItems` as the declaration the arguments convert against - right in the C++
  (the emitter's own lookup refuses) and wrong in the record. The receiver now narrows a
  single candidate too when it is a bare type parameter of the enclosing body: a concrete
  declaration is dropped, one made on a type parameter of its own is still reached. It
  applies in exactly three places, all in `stress/protocols` (measured with a probe over
  the tree and the corpus); the compiler tree and that case's C++ are byte-identical, so
  only the extractor's answer moved.
- *The static initializer*, spelled from syntax (`emitStaticInit` calls `expr` on the
  initializer): the path that keeps the by-name chain alive in the emitter. Routing it
  through the IL is the last part. *Its known symptom is closed in the meantime
  (2026-12-04, part 6):* `listOf(...)` did not compile at file level - the syntax path
  spelled a call to the literal's native, which is not a call - and that path now spells
  the literal the way the extraction's `Pack` does (`List<Int>{1, 2}`, the type from the
  variable's declaration or the call's argument), typed by the extraction's own rule
  (`ilListOfType`): the argument the call wrote, else its first element - a literal
  nested in another expression, `listOf(10, 20).size()`, has no declaration to take a type
  from, and the first cut missed it. `stress/statics-list` pins it; the compiler tree is
  byte-identical (it has no such initializer), and the corpus is 180 cases. An initializer
  still gets none of the lowering a body gets: a lambda in one is `unsupported: a lambda
  outside a closure construction`.
  *Closed (2026-12-09, step 14):* the initializer is a body, and with the syntax path go
  part 6's spelling of the literal and the emitter's second ask of the rule.
- *A consumer waiting on each argument's conversion* (`yldAddressedSlots`,
  `src/linear/Yield.kt`): the yield and task rewrites decide which lowering slots become
  fields of the machine, and read an address off a call's shape - the receiver of a member
  call, an argument that is a name or `&name` - because they run on the lowered syntax,
  before the extraction resolves the call. A bare `Int` name is addressed into a `*Int`
  parameter too, so nothing less would do: the rule keeps the `Int` count that `slice` takes
  by value, as a field of `Str.splitIter`'s machine. The conversion on the record would tell
  it (`impl_specs/yield.md`, "The instance: which slots are fields"). A `yield` is read as the
  definition of the machine's `current` now too (`yldStoredName`, `stress/yield-span`),
  which keeps a view yielded out of a lowering slot. Two shapes near it are not the walk's
  to answer: a view yielded from a *literal* - the storage is the IL frame's
  (`_sm_base<n>`), made after the rewrite - and, for a task, anything the result field
  views (the caller releases the task before it reads). Step 10 settled both from the tree
  while this step waits: the literal's argument is bound to a declared local before the
  rewrite, on a prediction of the frame's shape read from the callee's signature, and the
  task's returned view is refused (the record is under step 10). The prediction is what
  this step's form makes a fact.

### 9. `SpanOf`, and the proofs on the form (L)

typed-IL step 3: `spanOf(c)` as an op whose result is `Span<T>`, with typed load and store
over it, so the span hoist and the for-walk are rewrites of ops on a verified form instead
of tree edits before types exist. The last of the 94 names and 34 prefixes go with it: a
template part is an operand, not a spelling.

*Accept:* `--for-walk` measured on the new form before it is considered for a default.
*Met (2026-12-21): the flip, this step's last paragraph.*

*Default, three commits:* `SpanOf dst, src` first, spelled as today's `spanOf` call, with a
span-typed base for index load and store; then the for-walk as an op-level pass that finds
the loop by its ops, with no `_sm_for` prefix; then the span binding as `ilSpanHoist`, its
stability proof a dataflow. Each tree-level twin is deleted when its decision traces match
as sets. `--for-walk` stayed off by default until its flip was measured on the new form,
not assumed (2026-12-21, this step's last paragraph).

Known, and waiting for this step: `yield spanOfStr("wxyz")`. The base the IL frame makes for
a literal handed to a borrowed parameter is a local of the step, and the consumer of the
machine reads it after the step returned (`impl_specs/yield.md`, "The slots that become
fields"); the tree-level walk cannot see it, because the storage does not exist yet.

*Corrected by step 10's first commit (2026-12-05):* the shape is right, and by a tree-level
binding after all - one of the literal's argument, made on the tree before the rewrite, where
a declared local is a field (the record is under step 10). So this step does not own the
repair; it owns what that binding and the rules beside it still *predict*.

*Acceptance items from the correctness review (2026-12-05), with step 10:* the rewrites
that decide a machine's fields stop predicting an argument's conversion from a call's shape
(`yldHeldSlots`: the receiver of a member call, an argument that is a name or `&name`;
`yldArgumentAddressed`: a literal in a position some declaration of the callee's name takes
as a pointer), which keeps more than is needed and, in the week before, kept less twice. The
record does not exist when they run today, so that means the decision moves to where it does -
after the extraction, as `linMergeForElements` moved into the finishing - or the extractor
publishes the conversions before the rewrite runs; the step says which when it is sized. A
task's result that views the
task's own storage stays refused: that is the borrow rule (`src/rtl/Span.kt`), not a slot
question.

*The first move, the count (2026-12-09) - before anything was built.* By the IL
(`--showLinearRepresentation`, the compiler's roots): the three span conversions were
**1,799 `Call` ops** - `spanOf` 867, `spanOfStr` 808, `spanOfArray` 124 - 11% of the
compiler's 16,340 calls, each on an address of what
it borrows (4,276 `Addr` and 149 `GetStaticAddr` in all); index reads were **835** and
writes **87**, their span-ness read off the base slot's type at the spelling. And **nine
places decide by a template's name prefix**: `_sm_for` at seven (the parser's id, and the
recognition of it in `Sema.kt`, `SemaCall.kt`, `BorrowParams.kt`, `Yield.kt` and
`Task.kt`), `_sm_walk` and `_sm_span` one each. So the first commit is the op alone:
`SpanOf dst, method, src`, laid out as the `Call` it replaces and spelled as that call -
the emission is byte-identical and the corpus's goldens are the proof - and what it adds
is that the opcode says the borrow, which a pass reads without the callee's name.

*The first commit is in (2026-12-09) - `SpanOf`, emission byte-identical.* The op's
operands are the `Call`'s: the destination, the conversion's record, its one argument.
`ilIsSpanConversion` reads the shape off the resolved declaration, not its name or its
package - a `borrow` or a `data` function, one pointer parameter, a span answered - and
the emitter spells the op through the arm `Call` takes (`ilCallNode`). *The IL:* on the
compiler's roots all 1,800 conversions are `SpanOf` ops and none is a `Call` (1,799
before the commit; one stands in the commit's own code); the dump
prints each as the call it spells (`_sm_expr3 = spanOf(_sm_base1)`). *"Byte-identical" is
three readings*, each pair `cmp`-equal against the landed compiler on the same sources:
the compiler's own tree, plain and with the walk (118,380 lines); the emission of the 130
corpus cases that emit; the reports of the 71 that do not. The 45 goldens did not move.
*What the op cost:* the passes that read a call's record or its arguments ask `ilCallLike`
now - both reuse passes, the reference promotion, the verifier's argument count, the dump -
and treat the conversion as the call it is spelled as, so nothing is reused or promoted
that was not before; the opcode's own uses are the next two commits. *The always-on
structural check states the op's fact* - one argument, an address; a span for the
destination - and it fired once while the commit was built, on a shape the first cut had
wrong: `spanOfStr(v)` on a `v: StrView` is the *identity* (an overload that answers the
view itself), not a borrow of storage, so it stays the call (`ilSpanBorrowsStorage`); and
a literal source (`spanOfStr("a")`) is an operand and not a slot, which the check reads no
type off. *Verified:* `bun tools/stress.js` - **201/201** with the emission goldens, then
**201/201 with the walk and the verifier on**. The bootstrap is 118,380 lines.

*The second commit's first move, the trace (2026-12-09) - the decisions the tree-level
walk makes today, which an op-level twin has to answer for as sets* (`--for-walk
--diagnostics sema`). *The walk:* the corpus's own programs walk **130** loops and refuse
**94** - `receiver-neither-range-nor-span` 56, `body-empty-or-yields` 22,
`span-unstable-body` 13, `receiver-type-unknown` 3; the compiler's own tree walks **483**
and refuses **345** - `span-unstable-body` 338, `receiver-neither-range-nor-span` 7. *The
binding* (`hoistSpan`): the corpus's own programs bind **88** spans and refuse **120** (a
template, the receiver or a static 61, a pointer root whose loop is not immobile 25,
storage not stable in the loop 24, no span view 6, an index read under a deref 4); the tree
binds **274** and refuses **597** (348, 44, 180, 1, 24). *Counted as the second commit's
first half recounted them (2026-12-09): each decision line once, the prelude's left out,
on the sources as of that commit. The count the first move wrote down - 687 walked and 277
refused in the corpus, 799 spans bound - took the prelude's four decisions again for every
case: each case's trace repeats `src/rtl/resources.kt:66,77` and
`src/rtl/rtl.kt:88,733`.* *What a `for` is as ops* - what the twin
finds the loop by, with the walk off: the preheader `Addr`, `SpanOf`, `Call m, iterValues,
span`; then `Label`, `Call ok, tryAdvance, m, x`, `IfFalse ok, exit`, the body, `Goto`
back, the exit label. `continue` is a jump to the header label and `break` one to the exit
label, and the walk moves neither: the counter's `SetVar 0` replaces the `iterValues` call,
and `len`, the comparison, the element's `GetIndex` and the step replace `tryAdvance`. The
indexed form adds `SetVar c, -1` before the label and `c = c + 1`, `at = c` at the body's
start; a range's machine is built from a slot typed `Range`, with no span under it. *The
gate that is the work:* `span-unstable-body` is 337 of the tree's 344 refusals, and it is
`bpSpanStableNode` - a walk of the *syntax* against name tables (`bpTrustedNames`,
`bpMutatesNames`, `bpWritesNames`) that refuses a call it cannot place. An op-level twin
reads the same facts off each call's record (`writes`, `grows`), so it can be at least as
strict; that the two answer the same for every loop is the set the twin is deleted on.
*The order it is built in:* find and classify with no rewrite, until the found sets match;
the gates, until the refused sets match; the rewrite under its own flag, until its emission
reads as the tree-level walk's; then the twin and the prefix go. *Corrected by the first
half (2026-12-09):* "at least as strict" needed one fact the record did not carry - that
no table places the callee at all - and "the refused sets match" is not the bar: the two
differ where the op-level is the more careful reader (below).

*The second commit, first half (2026-12-09) - the walk on the form finds each loop and
proves it, and rewrites nothing.* `src/linear/ForWalkIl.kt` runs where the extraction
ends (`emitBodyAt`), on every body a function's, a machine's, a flattened one's or a
closure's, under `--diagnostics walk`: one line per loop - where it stands, what it
iterates, the form, and the decision, every refusal naming its op. *What it finds:* the
step as the loop's first op - a `Call` of two arguments that writes its second, right
before the jump on its answer - and the machine built from what is iterated by the call
that defines it. No name is read. The template comes in **two placements**. In a plain
body the machine, the counter and the loop variable are slots. A body the flattening made
keeps every named local in a field of the state object: the machine is a field, read
through its address each step (`FieldAddr`), the counter is a field (read, bumped,
written back), and the step fills the loop variable's field through a `GetField` slot
standing for it. Both are found by the same ops, and the indexed form (`for ((v, i) in
xs)`) in both: the counter is what the template set to -1 before the header and the body's
first ops bump. A body that always leaves has no header label. *What it proves:* the
storage the span borrows, and nothing else - as a key: a slot (`5`), a field of one
(`5.items`), an element (`5.items.[]`), a file-level variable (`@name`); two overlap when
one is a place inside the other. So `total = ...` in a flattened body (`SetField self,
"total"`) is no write of `self.xs`, and a loop over `box.items` survives `box.other = 7`:
the tree-level's root for either is the whole object. The key is found through the chain
that bound the span - the conversion's address, a copy, a store into a field - so a
flattened body's `_sm_expr<n>` field leads to what it borrows. The gates: the storage
defined or written, a field of it written, a store through an address of it, an element of
its container written; a call no record names; **a callee no table places**; a written
position holding it; a closure capturing it; an address or a handle of it kept. *The
record says which callees are unplaced* (`IlMethod.unplaced`, `ilCallUnplaced`) - the
finding the first half is built on: the tree-level's "a callee in no table - refuse" is
not noise. A callee in no table can write a file-level variable that is the loop's root
(`sourceGenEmit` iterates `sourceGenState.requests` while its callees append to it), or
mutate a value parameter no mask names; and of the tree's own 404 refusals by a call,
213 are plain callees and 166 member callees in no table. The op-level refuses them
whatever their operands, as the syntax did. *The ops that are the loop* cost the most to
get right, and three cuts were wrong in ways a hazard caught: (1) the ops that reach a
jump back - the natural loop - is not the loop in a flattened body. A yield is a return,
so the body's part before one never reaches the back edge, and a resume jumps to the
header from before it, which is the back edge when the yield was the body's last
statement: loops were traced "walked" with none of their ops proved. (2) The span from
the header to the exit label is complete and not precise: a `for` that ends a
then-branch has its exit label past the else-branch, which it swept in. So both sets -
those reached forward from the header (a return a stop) and those that reach a jump back
- and the extent is the exit label's op, or the enclosing loop's where the exit is
threaded into its header. (3) The exit label's lookup stopped at the step, so a threaded
exit read as the body's end. A loop with no op named past its header keeps its machine.
A part after a yield that only leaves the loop is in neither set, by design: nothing of
the loop runs after it. *Two smaller findings:* a binary operator's text is a pool index
and not a literal, so the bump was never matched and every indexed loop read as the
value form (261 loops in the corpus's traces, all "value") - invisible while nothing
read the counter, and wrong for every `for ((v, i) in xs)` the moment the rewrite did;
and a flattened body writes `box.other = 7` through `&self.box` - an address of the
root's container, refused as kept, which the tree-level refuses too. *The two walks
traced on the same sources* (the tree-level: `--for-walk --diagnostics sema`; decisions
paired by file and line): **the compiler's own tree - 824 in both: 480 walked by both,
332 refused by both, 7 neither, 5 refused by the tree-level and walked here, 0 the other
way.** The 5 are `CgEmitType.kt`'s loops over `this.<field>` that call a sibling method
or append to another field - precise storages, and records that are final (the tree-level
asks its tables before the borrow fixpoint fills them). Four are the prelude's, analyzed
and not emitted as plain bodies; five are `modules/linq/linq.kt`'s generic loops, which
the tree-level never decided. **The corpus - 195 cases: 128 walked by both, 13 refused by
both, 58 neither, 22 refused by the tree-level alone and 1 by the op-level alone.** The
22 are `body-empty-or-yields`: the tree-level's rewrite runs before the flattening and
cannot run on a body that yields, where the op-level reads the flattened loop like any
other. The 1 is `stress/yield-for:127`, a `suspend fun` calling one inside its loop: the
lowering spells the call as `<f>Task` and `<f>_smResult(handle)`, two names it makes up
(`Task.kt`) that no table places. **Hazards, each expectation by hand:** 16 in a plain
body - 5 walked by both, 9 refused by both, 2 refused by the tree-level and walked here
(`box.other = 7` under a loop over `box.items`; `byRef(&vals)`, whose ops are the
implicit `byRef(vals)`'s and whose callee is proved to write nothing); 11 in flattened
bodies - 5 walked by both, 6 refused by both; 23 around a yield inside the loop - the 11
safe ones walked, the 12 hazardous ones refused, a rebind before a yield, after one and
inside an `if` before one included. *Still owed before the twin goes:* the rewrite, under
its own flag, in both placements (a `continue`, and a resume that jumps to the header,
go to the counter's step); the suspension's two synthesized callees placed; and the two
walks' emission read against each other where both walk.

*The second commit, second half (2026-12-18) - the walk on the form rewrites each loop it
proves, under `--for-walk-il`* (`src/linear/ForWalkRewrite.kt`; the shapes are under
`impl_specs/for-walk.md`, "The walk on the form: the rewrite"). A pass like the three
after it, and checked like one: the verifier's findings are compared with the form's own
after it. *The counter is bumped at the top of the header*, where the step stood, so a
`continue` - and a flattened body's resume, which jumps to the header - lands before the
bump and no jump is retargeted; in the indexed form it is the template's own counter.
The test keeps its answer's slot and its exit label. *The element's type is what the
machine yields* - its declaration's `..*T` against `..T`, with the arguments the
construction bound - which tells a read by value from a read of the element's place with
no name read, and is the only word that holds in every placement: in a flattened body
the step's record says `?` and the slot that stood for the variable's field has no type,
and a task's state class is synthesized, not a declared type to read a field's type
from. *The read is the span's `get` operator with its record*, as an index syntax's is: a
`StrView` is not a `Span` to the emitter's direct rule, and a raw `[` on one is not C++.
*What a flattened body taught, each a wrong emission first:* (1) A type's text can be in
the table with no node behind it - `Int`, first named by a callee's argument - and a slot
typed by that index alone is an `auto`; the walk gives the text its first node. (2) The
verifier's blocks were only the labels, so a slot the preheader filled read as written
after a resume: an indexed `Range` loop in a generator answered `20` for `20 31 42` under
`--verify-il`, silent. A block ends after every jump now (step 4's correction), and the
header reads on every entry what it needs - the span from its field, a range's address
taken again. (3) The value form's counter is a slot of the walk's own, so a flattened
body walks that form only while the loop holds no return: 28 loops in the corpus's
traces, which the syntax's rewrite leaves to the machine as well (it refuses a body
that yields). *Read against the syntax's walk:* the
same loop - one span, one counter, the length in the header, the element through the
pointer; this one bumps at the top and copies no span. The syntax's three cases give
their expected output under this walk, and the new case under either and under both.
*The numbers, on the final build:* the corpus's own programs, 196 cases - 232 loops read,
**137** rewritten (125 in a plain body, 12 in a flattened one), 30 refused, 65 not its
shape, 0 kept by the rewrite; the compiler's own sources - 836, **489** rewritten, 335
refused, 12 not its shape. *The case, `stress/for-walk-form`:* every form and the shapes
around a loop, its expectation by hand and the machine path's. Its five flattened shapes
were added after a first validation pass had said the corpus was green - the first of
them is the one that was wrong. Verified: `bun tools/stress.js` - **202/202** with the
emission goldens, **202/202** with the syntax's walk and the verifier, **202/202** with
`--for-walk-il --verify-il`; the emission byte-identical to the landed compiler with the
walk off, on 196 cases and on the compiler's own sources. *Still owed before the twin
goes:* the switch itself - the walk's cases re-pinned, and the measurement on the new
form - and the suspension's two synthesized callees placed.

*The third commit (2026-12-18) - `--for-walk` is the walk on the form, and the tree-level
walk goes* (`impl_specs/for-walk.md`, "The switch"). `--for-walk-il`, which kept the two
apart, goes with it, and deleted with it: `forWalkAt`, its flag, the id helper, its node
builders and its call in `promoteForLoops` - 613 lines of `src/sema/SemaCall.kt`, 1,098
of the compiler's own C++. The helpers it shared with the span hoist and the name
simplifier stay, the ones named for it renamed (`semaRenameNode`, `semaRenameAll`,
`semaPosAttrs`, `semaNameExpr`). With the flag off the emission is byte-identical: the
131 corpus cases that emit and the reports of the 71 that do not. *One golden moved,*
`for-template`'s, the one case that carries the flag with a golden: five walked loops in
the shape above and one refused, read hunk by hunk and copied over by hand. *What the
reading found:* the machine is still emitted. The tree-level walk removed the call from
the syntax, and the emitter's reach is a fixpoint over the syntax
(`collectProgramNames`), run before the body pass, where the walk on the form is. A
machine every loop of which is walked stays in the file, and a name reaches its whole
family (`stress/task-chain`: one loop, walked, three machines kept). Over the corpus's
131 cases that emit, with the walk on: the tree-level walk
1,976 lines under the walk off, this one 189 over - three lines a value-form loop where
the machine had two, and the machines left behind. *The step's accept - `--for-walk` measured on the
new form - is taken:* the bench suite twice each way with the tree-level walk run through
the same twin, and the self-transpile in nine triples. `sum` 200 / 213 off, 126 / 159 and
154 / 129 walked; particles 405 / 495, 393 / 386, 393 / 409 - the old ledger's cost is
not there; the self-transpile 6,008 ms off, 5,857 and 5,845 walked, faster than off in
all eighteen runs. `push` read +12% in the table and is parity by a controlled probe
(the record is in `impl_specs/for-walk.md`). The walk stays off by default: the flip
waits for the Linux twin, and for the reach - a default-on walk would make every program
bigger while the machines stay. *Still owed in this step:* the emitter's reach over the
walked form (next commit); the `_sm_for` prefix (the fourth commit, below); the span
binding as `ilSpanHoist`, its stability proof a dataflow; the suspension's two synthesized
callees placed.

*The fourth commit (2026-12-19) - a template part is a fact on the node, not a spelling.*
The `for` desugar's parts were recognized by the spellings of the names the parser made
for them - `_sm_for<n>`, `_sm_item<n>` - at nine places: the `for` promotion, the span
conversion and the iterable check (`semaIsForTemplateName`), the element binding
(`semaForElementBinding`, `semaForElementSlot`, through `forItemMachine`), the checker's
and the type pass's typing of the slot, the borrow pass's provenance (`bpClassifyPlace`,
by the slot's name) and its trusted step (`bpMachineStep`, by the receiver's prefix), and
the two flattenings' "a `for` cannot cross a yield or a suspension". The parser stamps
each part where it makes it now (`ForTemplate`: `machine`, `slot`, `binding`, `step`;
`ForMachine`: the machine's name on the slot and the binding), and every reader asks the
node; the slot's provenance is its machine's *at its declaration* (`bpClassifyDecl`),
where it was read off the name at each use. The names stay - unique, and `_sm_` the
compiler's - and `forItemMachine` and `semaIsForTemplateName` are gone. Of step 1's 34
prefix literals four remain, each asking whether a name is the compiler's own at all
(`_sm_` twice: the span hoist's roots, a place's names; `_sm_expr`; `_sm_ctor`), and the
94 names are step 8's. *Emission byte-identical:* the 133 corpus cases that emit, with the
walk off and with it on, the reports of the 71 that do not, and the compiler's own sources
both ways. Verified: `bun tools/stress.js` - **204/204** with the emission goldens,
**204/204** with `--for-walk --verify-il`.

*The fifth commit (2026-12-19) - the emitter's reach over the walked form*
(`impl_specs/for-walk.md`, "The reach over the walked form"). The reach is a fixpoint over
the syntax, and it ran before the body pass, where the walk is: a loop the walk rewrote
still named its machine's wrap and step, and a name reaches its whole family. Under
`--for-walk` the program's ordinary definitions are written once before anything depends on
the reach - before the types are decided - into a capture `Sections` keeps whole, its text
and its writes to named sections alike, which the bodies pass performs where each
definition stands: the file is the one it was. With the forms known, a template's name that
nothing makes any more - no wrap or step outside the planned declarations, none in the
planned forms' IL, no other call - is left out of a second collection of the reach, names
and types, seeded by what the forms call and keeping what joined after the first. *With the
walk off the emission is byte-identical:* the 134 corpus cases that emit, each with its own
arguments, the reports of the 73 that do not, and the compiler's own sources. *With the walk
on, 21 files are smaller and none larger:* over the 134 cases the walk stood 189 lines over
the walk off (222,960 against 222,771) and stands 1,734 under it (221,037); `task-chain`
loses its three machines, 180 lines. The compiler's own sources are identical both ways -
nothing is gone there, its refused loops keeping every name. *One golden moved,*
`for-template`'s: the pointer form's machine, two hunks of deletions, read and copied over
by hand. *Found by the reading:* the pointer form's walk spells `atPtr`, which no syntax
names - it was reached only through the machine's `advance`, and went with the machine until
the forms' own calls were made seeds of the second collection. *What stays is by rule, not by
accident:* a refused loop keeps the name's whole family, and what is not planned - prelude
bodies, file-level initializers, destructors, tasks - keeps its machines. The self-transpile
is at parity (minimum 3,853 ms against 3,699 ms in nine alternating pairs, the walk
off; 3,813 against 3,797 with it on). Verified: `bun tools/stress.js` - **207/207**
with the emission goldens, **207/207** with `--for-walk --verify-il`. *Still owed in this
step:* the reach per name *and receiver type*; the plan for the prelude bodies' and the
initializers' own loops; the span binding as `ilSpanHoist`, its stability proof a dataflow;
the suspension's two synthesized callees placed.

*The sixth commit (2026-12-19) - a machine's wrap is reached per machine, not by its name's
family* (`impl_specs/for-walk.md`, "The wrap per machine"). The reach above kept a
template's name while anything made it, and a name reaches its whole family:
`for-template`'s one refused loop builds `Span_iterValues_yieldable` and kept `Range`'s
machine with it. Under `--for-walk`, when every wrap call of a name stood in a planned
declaration and nothing else calls the name, the IL counter reads the type of each wrap
call's destination - the machine built - and in the second collection a wrap's prelude body
is reached only by the machine it lowers to. One call outside the plan keeps the name's
rule. *With the walk off the emission is byte-identical* - the 134 corpus cases that emit,
the reports of the 73 that do not, and the compiler's own sources; *with the walk on, 8
files are smaller by 43 to 103 lines and none larger* against the commit before: over the
134 cases the walk stands at 220,487 lines, 2,284 under the walk off's 222,771
(`for-template` 1,497 to 1,454). The compiler's own sources, with the walk on: 123,896 to
123,789, `Range`'s and `SteppedRange`'s machines gone. One golden moved again,
`for-template`'s, two hunks of deletions. The self-transpile is at parity (minimum 3,930
ms against 3,847 in nine alternating pairs, the walk off; 3,959 against 3,947 with it on).
Verified: `bun tools/stress.js` - **207/207** with the emission goldens, **207/207** with
`--for-walk --verify-il`. *Still owed in this step:* the plan for the prelude bodies' and
the initializers' own loops; the span binding as `ilSpanHoist`, its stability proof a
dataflow; the suspension's two synthesized callees placed.

*The seventh commit (2026-12-19) - the element reaches the loop variable before the body reads
it* (`impl_specs/for-walk.md`, "The index nothing reads"). Found while placing the
suspension's callees: in a flattened body the rewrite read the index binding by its offset -
the two ops after the write-back - and the finding makes the indexed form there by the
counter alone, which stands whether or not the index is read. An index nothing reads has no
binding, and the element went wherever the fifth op after the step stood: after the body's
first read of the loop variable, a step late (a task answered `4` for `7`; a generator `0 1
2` for `1 2 3`, which the verifier does not see - its finding is of slots), or past an inner
loop's label, into a read of the walk's slots after a resume (a crash; this one the verifier
names). The binding is asked for by what it is now (`ilForBindAt`), and with none the
element follows the test itself. *With the walk off the emission is byte-identical*, and
with it on no corpus case moved: `stress/for-walk-index` is the first with the shape, and it
fails on the compiler before. The self-transpile is at parity (minimum 3,903 ms against
4,040 in nine alternating pairs, the walk off; 3,946 against 4,076 with it on). Verified:
`bun tools/stress.js` - **208/208** with the emission goldens, **208/208** with
`--for-walk --verify-il`. *Still owed in this step:* the suspension's two synthesized callees
placed (next commit); the plan for the prelude bodies' and the initializers' own loops; the
span binding as `ilSpanHoist`, its stability proof a dataflow; a verifier finding for a field
read before its write on a resume's path.

*The eighth commit (2026-12-19) - the suspension's two synthesized callees placed*
(`impl_specs/for-walk.md`, "The suspension's callees"). The task lowering spells a
suspending call as `<f>Task(args)`, `tasksSuspendAt`, a `return`, a resume label and
`<f>_smResult(handle)`, and the protocol's three natives beside them - names no table
placed, each call's record `unplaced`, every loop a suspension stood in refused. They are
placed where they are made now (`TaskCallees.kt`), and the proof reads the table for a
record that says `unplaced`: the factory by the three tables a call's record reads, so what
it writes is what `f` writes; the reader writes nothing; a protocol call writes its task. A
loop with a suspension in it is walked or refused as the same call would be without
`suspend`; the value form keeps its machine, its counter being a slot the `return` drops. A
walked step is right across the resume because its header re-reads the span from its field
and the counter is the template's field - and the first probe of it found the seventh
commit's shape. *With the walk off the emission is byte-identical*, and with it on one case
moved, the new one: `stress/for-walk-suspend`, seven steps walked and two refused, its
golden the emission. The corpus's suspending loops are the value form's in flattened bodies,
refused now by the counter's rule as before by the unplaced callee. *Surveyed with it:* 24
of the 209 cases keep a prelude machine with the walk on - 45 refused loops in 14, 68 not of
the walk's shape in 8, and 116 wraps outside the plan in 15, among them the prelude's own
`resourcesGet` and `resourcesHas`, walked, their machine kept in every case that reaches
them. The self-transpile is at parity (minimum 3,705 ms against 3,852 in nine alternating
pairs, the walk off; 4,038 against 4,185 with it on). Verified: `bun tools/stress.js` -
**209/209** with the emission goldens, **209/209** with `--for-walk --verify-il`. *Still owed
in this step:* the prelude bodies' plan first, then a generator's and a task's; the value
form's counter a field in a flattened body; the span binding as `ilSpanHoist`, its stability
proof a dataflow; a verifier finding for a field read before its write on a resume's path.

*The ninth commit (2026-12-19) - a reached prelude body is planned, and counted once*
(`impl_specs/for-walk.md`, "The prelude bodies"). The survey with the eighth commit showed
the resource table read by `resourcesGet` and `resourcesHas`, two prelude loops that are
walked, and every program that reaches them keeping `Span_iterValues_yieldable`: the plan
left prelude bodies out. Two things stood in the way. A prelude body is planned now as the
bodies pass emits it, only where the program reaches it. And with that alone nothing moved:
the first collection returns to every reached prelude body on each round of its closure,
and the template-call counters are not reset per round - a prelude loop counted four times
in `resources` to the plan's one. A body's template calls are counted on the round that
first reaches it now. *With the walk off the emission is byte-identical*; *with it on, six
files are smaller and none larger*: five lose the whole machine (52 lines) and
`escape-callable` two of its three (107); over the 137 cases the walk stands at 226,664
lines, 367 under where it stood. `stress/for-walk-prelude` is new, its golden the emission.
The self-transpile is at parity (minimum 3,878 ms against 3,989 in nine alternating pairs,
the walk off; 3,946 against 4,101 with it on). Verified: `bun tools/stress.js` - **210/210**
with the emission goldens, **210/210** with `--for-walk --verify-il`. *Still owed in this
step:* a generator's and a task's plan, whose state class still declares the machine's
field; the value form's counter a field in a flattened body; the span binding as
`ilSpanHoist`, its stability proof a dataflow; a verifier finding for a field read before
its write on a resume's path.

*The tenth commit (2026-12-19) - the verifier's finding for a field read before its write on
a resume's path* (`impl_specs/for-walk.md`, "A field read before its write on a resume's
path"). The seventh commit's bug was silent to `--verify-il`, its finding being of slots
while a flattened body keeps its named locals in fields. A field is not tracked as a slot
is - the first walked loop reads the span from its field at the header, where a resumption
enters from the dispatch, on whose path nothing wrote it - so the dispatcher is read off the
body's first ops (`ilVerifyDispatch`: after the hoisted storage, a chain of tests of one
field of one slot against literals, two at least), the state object's fields become storages
after the slots, and at a join they leave the dispatcher's jumps out and take each return's
edge to the label its own literal resumes at. A slot standing for a field - the step's
untyped `GetField`, spelled `&self->x` where the callee fills it - is read where the slot is
read and written where the callee fills it. *Seen catching the seventh commit's bug built
again in a probe:* 2 findings on `for-walk-index`, which the verifier before left silent, and
4 on `for-walk-form` beside its one of a slot. *The emission does not move*, the analysis
running under the flag alone: with the walk off the 137 corpus cases that emit, the reports
of the 73 that do not, and the compiler's own sources are byte-identical, and with it on no
case moves. *`--verify-il` reports nothing over the corpus with the walk off and with it on*
- 210/210 each - *nor over the compiler's own sources*; a flattened body carries of its own
the dispatch's reads of `branch` and the fields the factory fills, which no pass is blamed
for. The self-transpile is at parity (minimum 3,916 against 4,024 ms in nine alternating
pairs, the walk off; 4,053 against 4,163 with it on). Verified: `bun tools/stress.js` -
**210/210** with the emission goldens, **210/210** with `--for-walk --verify-il**, and once
more **210/210** with `--verify-il` alone. *Still owed in this step:* a generator's and a
task's plan, whose state class still declares the machine's field (next); the value form's
counter a field in a flattened body; the span binding as `ilSpanHoist`, its stability proof
a dataflow.

*The eleventh commit (2026-12-19) - the second collection's seed is a name the first
collection had* (`impl_specs/for-walk.md`, "The seed is a name the first collection had").
The reach's second collection seeded every name the planned forms' IL calls, and a form
planned calls `size` and `simse_lenOf` too, which the emitter spells inline: seeded, their
bodies were emitted and nothing called them. Found by the next piece's experiment, where a
task's and a generator's bodies stand in the plan. The seed is for a name only a gone
machine's body reached (`atPtr`), so a name is seeded when a declaration answers it and the
first collection had it. *Byte-identical everywhere*, with the walk off - the 137 corpus
cases that emit, the reports of the 73 that do not, and the compiler's own sources - and
with it on, no case moving. The self-transpile is at parity (minimum 3,859 against 3,963 ms
in nine alternating pairs, the walk off; 4,030 against 4,086 with it on). Verified: `bun
tools/stress.js` - **210/210** with the emission goldens, **210/210** with `--for-walk
--verify-il`. *Still owed in this step:* a generator's and a task's plan (next); the value
form's counter a field in a flattened body; the span binding as `ilSpanHoist`, its stability
proof a dataflow.

*The twelfth commit (2026-12-19) - a generator's and a task's bodies in the plan*
(`impl_specs/for-walk.md`, of that name). The plan refused the flattened bodies; their loops
were walked in the bodies pass, but their wraps counted outside it, and the state class kept
the machine's field, typed by a class that stayed in the file. Three things stood in the way
once the refusals were deleted. A generator's machine is not the plan's to write: in the
plan (`Sections.dry`) it writes nothing and marks nothing, the prototype pass writes the
class as it did, and the bodies pass replays the factory; a task's struct was the prototype
pass's already. The seed was not the whole of `task-chain`'s 21 lines - the caller was a
prelude generator's own machine, planned and never written - so a prelude generator is not
planned. And the rewrite records the state object's field it leaves dead
(`ilForWalkDeadFields`), which the prototype pass leaves out of the class it writes. *With
the walk off the emission is byte-identical* - the 138 corpus cases that emit, the reports
of the 73 that do not, and the compiler's own sources; *with it on, six files are smaller by
54 to 104 lines and none larger*, 477 lines of deletions over the 138 cases, where the walk
stands at 228,350 against 231,522 with it off. `stress/for-walk-plan` is new - a generator
in the indexed form, one over a range, a task with its suspension after the loop and one
inside it - its golden the emission with no machine in it; one golden moved,
`for-walk-suspend`'s, 59 deletions. 17 of the 211 cases keep a prelude machine now: 29
loops of the value form in a flattened body, 16 of a callee no table places, 97 not of the
walk's shape, 2 of a callee writing the storage. The self-transpile is at parity (minimum
3,967 ms against 4,019 and median 4,026 against 4,097, the walk off; minimum 8,153 ms
against 8,146 and median 8,407 against 8,591 with it on, a series the machine ran at about
half its speed, both of a pair alike). Verified: `bun tools/stress.js` - **211/211** with
the emission goldens, **211/211** with `--for-walk --verify-il`. *Still owed in this step:*
the value form's counter a field in a flattened body (next: the plan stands before the
prototype pass now, so the rewrite can ask the state class for a field); the callees no
table places; the span binding as `ilSpanHoist`, its stability proof a dataflow; the flip,
with the Linux twin.
*The thirteenth commit (2026-12-19) - the value form's counter is a field in a flattened
body* (`impl_specs/for-walk.md`, of that name). In a flattened body the walk's counter in
the value form was a slot of its own, which a return in the loop drops, so `ilForRefusal`
refused those loops - 26 in the corpus - and their machines stayed. Where the loop holds a
return the counter is kept now in the field the machine went into, the one the walk leaves
dead: read at the top of the header on every entry and written back after the bump. The
field is the plan's to record (`ilForWalkCounterFields`), the plan being the first walk over
a body and the only one before the state class is written; the prototype pass writes it an
`Int`. *With the walk off the emission is byte-identical* - the 139 corpus cases that emit,
the reports of the 73 that do not, and the compiler's own sources; *with it on, five of the
older cases move and no other*, 213 lines under in all, and 26 loops more are walked: 214 of
332. 13 of the 212 cases keep a prelude machine, from 17; none is refused for its counter.
`stress/for-walk-counter` is new - a generator over a list, one over a range and a generic
one, each with the yield in the loop, one with two loops and one with a loop in a loop, a
task with its suspension inside the loop - its golden the emission with no machine in it;
one golden moved, `for-walk-suspend`'s, one hunk. The self-transpile is at parity (minimum
6,281 ms against 6,388 and median 6,358 against 6,517, the walk off; minimum 6,233 ms
against 6,297 and median 6,423 against 6,568 with it on). Verified: `bun tools/stress.js` -
**212/212** with the emission goldens, **212/212** with `--for-walk --verify-il`. *Still
owed in this step:* the callees no table places (next); the span binding as `ilSpanHoist`,
its stability proof a dataflow; the flip, with the Linux twin.
*The fourteenth commit (2026-12-19) - `shr` places: the three u64 arithmetic natives are
marked `borrow`* (`impl_specs/for-walk.md`, of that name). Of the 16 loops refused for a
callee no table places, two were `shr`: four declarations share the name, and `UInt64.shr`,
a body-less native with no mark, blocked it. `UInt64.shr`, `uDiv` and `uMod` - one
`uint64_t` operation each, writing only the result - are `borrow fun` now, as `listOf` is;
the name is trusted with an empty mask, and `gzCrc32`'s loop walks in `gzip` and in `zip`.
*The mark moves the walk-off emission too, and more than the two loops*: it is the reference
promotion's word that a callee does not retain its arguments, so `gzCrc32`'s and its
callers' `List` and `Str` parameters are passed by reference where they were copied - in
`gzip` (+222 -190), in `zip` (+111 -108) and in the compiler's own sources, which carry the
gzip module (+727 -724); everything else with the walk off is byte-identical, and the
harness's outputs are kept. With the walk on the two lose their last prelude machine; 346
loops are read over the 213 cases, 225 walked, 16 refused; 11 cases keep a prelude machine.
`stress/for-walk-callee` is new, `gzCrc32`'s shape reduced to the call, its golden the
emission without the machine. The self-transpile, each compiler in its own tree, is a little
ahead (minimum 3,811 ms against 3,858 and median 3,849 against 3,917, the walk off; minimum
3,922 ms against 3,981 and median 3,950 against 4,000 with it on). Verified:
`bun tools/stress.js` - **213/213** with the emission goldens, **213/213** with
`--for-walk --verify-il`. *Still owed in this step:* `f`, a callable parameter, placed where
its record is made (next); the span binding as `ilSpanHoist`, its stability proof a
dataflow; the flip, with the Linux twin.
*The fifteenth commit (2026-12-20) - the span binding's classifier on the form, under
`--span-hoist`* (`impl_specs/for-walk.md`, "The span binding on the form: the classifier,
traced"). The binding ran on the syntax alone; its finding and its eight refusals are read
off the body's ops now - the loops by the back edge, a flattened body's included, the roots
from the index ops and from the closures a loop builds, the tree's proof with the borrow
tables - and nothing is rewritten yet: on the flag the tree-level pass answers nothing and
the form's classifies and traces. *The two decision traces are the same sets*: over the
corpus's own files 213 of 213 cases (59 lines in 22), over the prelude and the modules 74 of
74 lines, the for-walk off and on; over the compiler's own sources 658 of the tree's 665
lines are among the form's 682, the rest four families read to their ops - an element's
address handed to a callee, a `*` the tree reads and the ops do not; a declaration the place
promotion bound by reference, a pointer on the form; an index through an explicit deref, a
plain name on the form; a template the program never instantiates.
`--showLinearRepresentation` dumps every body now, a task's, a machine's and a lambda's with
the plain ones. *With the flag off the emission is byte-identical* - the 213 corpus cases
with the walk off and with it on under `--verify-il`, and the compiler's own sources,
127,906 lines, the published bootstrap's compiler and this one agreeing byte for byte. With
the flag on the corpus passes, its outputs kept. The self-transpile is at parity (3,981 ms
at best and 3,983 at median against 4,085 and 4,105, three runs each - a little ahead).
Verified: `bun tools/stress.js` - **213/213** with the emission goldens, **213/213** with
`--for-walk --verify-il`, **213/213** under `--span-hoist`, its emission goldens off. *Still
owed in this step:* the rewrite on the form, then the tree-level pass deleted (next); the
flip, with the Linux twin.
*The sixteenth commit (2026-12-20) - a counted reference to a container is read through
before a span conversion* (`impl_specs/for-walk.md`, of that name). The span conversions
take a raw pointer, and a `&T` argument is not read through for a `*T` parameter; the `for`
promotion and the span hoist wrote `spanOf(c)` whatever `c`'s type was, so no `for` over
`c: &List<T>` and no loop indexing one - a `&Str` too - compiled:
`cannot infer type parameter 'T' of 'spanOf'`. The argument is `*c` now, the box's raw
pointer, the spec's own spelling (`semaDerefOf`, `semaSpanArgument`). Found while the
classifier was read against the tree's trace. `stress/span-reference` is new - a `for` and a
bound `while` over a reference to a list and to a string, a loop that keeps the per-access
rewrite - its expectations by hand, its golden the emission. With the walk off the emission
is byte-identical everywhere else - the 213 cases before it, the walk on under `--verify-il`
too, and the compiler's own sources, 127,960 lines. The corpus is 214 cases, 51 with an
emission golden. The self-transpile is at parity (3,993 ms at best and 4,009 at median
against 4,056 and 4,121, three runs each). Verified: `bun tools/stress.js` - **214/214**
with the emission goldens, **214/214** with `--for-walk --verify-il`, **214/214** under
`--span-hoist`, its emission goldens off. *Still owed in this step:* the span binding's
rewrite on the form, then the tree-level pass deleted (next); the flip, with the Linux twin.
*The seventeenth commit (2026-12-20) - an index that is a base stays on the container when a
loop's span is bound* (`impl_specs/for-walk.md`, of that name). The span binding rewrote
every `c[i]` of a bound loop to the span's index, and an index read on a span is the
getter's value, so `c[i].tag = v` stored into a copy and was lost - in the compiler's own
`semInferLambdaParams` too, where it answered right by luck. A base - a member's or an
index's receiver, the operand of a deref - is not rewritten now, and a loop whose every read
is a base binds nothing; the trace still says `bound`, the decision the form's classifier
equals. `stress/span-place` is new, its golden the emission; two goldens move, each read. In
the compiler's own emission the span copies are 201 → 173 and the stores through one 3 → 0;
its C++ is 127,973 lines. The self-transpile is ahead (3,972 ms at best and 3,980 at median
against the published compiler's 4,258 and 4,280, three runs each). The corpus is 215 cases,
52 with an emission golden. Verified: `bun tools/stress.js` - **215/215** with the emission
goldens, **215/215** with `--for-walk --verify-il`, **215/215** under `--span-hoist`, its
emission goldens off. *Still owed in this step:* the shape corpus as a stress case; the span
binding's rewrite on the form - which binds the places too, an `IndexAddr` on a span base -
then the tree-level pass deleted (next); the flip, with the Linux twin.
*The eighteenth commit (2026-12-20) - an index read that is a call's argument stays on the
container under the span binding* (`impl_specs/for-walk.md`, of that name). A base stayed on
the container since the commit before; an index that is a call's argument was still
rewritten to the span's, and an argument a `*T` parameter takes the address of was a copy's
- the callee read a copy and held a pointer that dies with the iteration, right only while
it neither wrote through nor kept it. A call's `Arg` is a base role now. `stress/span-place`
takes an eleventh line; 32 goldens move, each read by classification: the prelude's own
loops hand their elements to calls, so its Span operator `get` is no longer reached in most
programs. With the walk off main's compiler and this one differ in 93 of the 215 cases and
agree in 122, no case's output moving. In the compiler's own emission the span copies are
158 → 90 and the bound spans 71 → 49; its C++ is 127,748 lines. The self-transpile is ahead
(3,714 ms at best and 3,753 at median against the published compiler's 3,875 and 3,894,
three runs each). Verified: `bun tools/stress.js` - **215/215** with the emission goldens,
**215/215** with `--for-walk --verify-il`, **215/215** under `--span-hoist`, its emission
goldens off. *Still owed in this step:* the shape corpus as a stress case; the span
binding's rewrite on the form - which reaches every index op through the span, an
`IndexAddr` on a span base included - then the tree-level pass deleted (next); the flip,
with the Linux twin.
*The nineteenth commit (2026-12-20) - an assignment's target stays on the container under
the span binding* (`impl_specs/for-walk.md`, of that name). An element written whole was
still rewritten to the span's, and a `Str` element assigned a character literal did not
compile: the emitter spells the write through the span's pointer only for a type node that
reads `Span<T>`, a `Str`'s span is typed `StrView`, and the operator call it fell to has a
`T` the receiver and the literal disagree on. The write is on the container now - the third
shape, with a base and a call's argument, of one rule: the tree's binding rewrites an
element read in an expression and nothing else. `stress/span-place` takes two lines; two
goldens move, each read. In the compiler's own emission the writes through a span's pointer
are 65 → 0. Its C++ is 127,632 lines. The self-transpile is at parity (3,935 ms at best and
3,964 at median against the published compiler's 4,000 and 4,074, three runs each).
Verified: `bun tools/stress.js` - **215/215** with the emission goldens, **215/215** with
`--for-walk --verify-il`, **215/215** under `--span-hoist`, its emission goldens off. *Still
owed in this step:* the shape corpus as a stress case; the span binding's rewrite on the
form - which reaches every index op through the span, an `IndexAddr` on a span base included
- then the tree-level pass deleted (next); the flip, with the Linux twin.
*The twentieth commit (2026-12-20) - the span binding's shape corpus is a stress case,
`stress/span-shapes`* (`impl_specs/for-walk.md`, of that name). The classifier's shapes were
a probe compiled for its trace and never run; they are fifty loops in a case now, the
classifier's thirty-one and nineteen that take an element whole on every root a span can be
taken of. The expectations are by hand, the golden the tree's emission, read shape by shape:
where a span is bound once, where the per-access conversion stands, where no span is, and
the three spellings a read through a bound span takes - a plain function's slot, a `Str`'s
span through the operator `get` (it is typed `StrView`), a flattened body's field of the
state. No compiler change. The corpus is 216 cases, 53 with an emission golden. Verified:
`bun tools/stress.js` - **216/216** with the emission goldens, **216/216** with
`--for-walk --verify-il`, **216/216** under `--span-hoist`, its emission goldens off. *Still
owed in this step:* the span binding's rewrite on the form - which reaches every index op
through the span, an `IndexAddr` on a span base included - then the tree-level pass deleted
(next); the flip, with the Linux twin.
*The twenty-first commit (2026-12-20) - the span binding is made on the form*
(`impl_specs/for-walk.md`, of that name). The classifier answered and nothing was rewritten:
on the flag a program got no binding at all. `ilSpanApply` binds now, on the body's ops - a
loop the proof accepts reads one span bound before it, by a fresh local in the hoisted
storage, the conversion before the header's label, the header split where a jump enters the
loop past it, each read's base and record replaced by the span's; a loop that suspends
inside takes the conversion before each read. The rewrite keeps step with the tree's - a
place, an argument's read and a write stay on the container - and keeps on it one read more
than the tree's: one whose value feeds an element write of its own root. A `Str`'s span is
typed `Span<Char>`, not `StrView`: the read goes through the pointer and no operator body is
needed. The `Span` type is not marked, and a program that only binds reaches no `Span`
operator (`json`: nine functions fewer than its golden). With the flag off the emission is
byte-identical to main's - the 144 cases that emit and the reports of the 73 that do not,
the walk off and on; the form's decisions are the tree's as sets on 216 of the 217 cases
(`span-shapes`, in the family on record) and on 295 of the 296 decisions of the compiler's
own sources. `stress/span-join` pins the split header. In the compiler's own emission under
the flag the spans bound are 120 to the tree's 123 and the reads through the pointer 151 to
its 101; its C++ is 129,119 lines. The self-transpile is ahead (3,889 ms at best and 3,893
at median against the published compiler's 3,949 and 3,954, three runs each). Verified:
`bun tools/stress.js` - **217/217** with the emission goldens, **217/217** with
`--for-walk --verify-il`, **217/217** under `--span-hoist`, its emission goldens off,
**217/217** under the flag with the walk and the verifier; the self-compile under the
verifier, each flag, no finding; the bootstrap fixed point holds with the flag on too.
*Still owed in this step:* a flattened body's span a field of the state, written by the
prototype pass; the places through the span, a commit of their own (an `IndexAddr` on a span
base); then the tree-level pass and what only it uses deleted (next); the flip, with the
Linux twin.
*The twenty-second commit (2026-12-20) - a task's span across a suspension is a field of its
state* (`impl_specs/for-walk.md`, of that name). A loop of a task that suspends inside had
the conversion before each read, a local not living across a suspension. The task's class is
the prototype pass's and its type is registered on the body pass, each before the body is
walked: the task's emitter reads the body once, before either (`ilSpanReadTask`) - the pass
in a reading mode, recording the field each suspending loop needs - and appends the fields
to the lowering's; the body pass finds them, and makes the conversion and a `SetField`
before the header, each read through the field and folded into the pointer's own spelling. A
loop that does not suspend keeps a local. No planning stage and no emitter change.
`stress/span-task` pins three shapes of the field. Found on the way, each closed: the
reading must precede the type's registration under the walk too; the verifier keyed a
field's findings by line, and a pass's read of a parameter field at a new line was reported
as an unwritten read - a field the body never writes has a star for its line now; and the
first cut's dead base lost its definition but kept its declaration, in every flattened body
with a taken read - sorted now. With the flag off the emission is byte-identical to main's
for the 145 cases that emit, the walk off and on. In the compiler's own emission under the
flag the spans bound are 304 to the tree's 304, 299 the same decisions, and the reads
through the pointer 153 to its 103, by the operator 2 to its 56; its C++ is 129,776 lines.
The self-transpile is at 3,942 ms at best and 3,949 at median, the published bootstrap's
3,983 and 4,013, three runs each. Verified: `bun tools/stress.js` - **218/218** with the
emission goldens, **218/218** with `--for-walk --verify-il`, **218/218** under
`--span-hoist`, its emission goldens off, **218/218** under the flag with the walk and the
verifier; the self-compile under the verifier, each flag, no finding; the bootstrap fixed
point holds with the flag on too. *Still owed in this step:* the places through the span, a
commit of their own (an `IndexAddr` on a span base); then the tree-level pass and what only
it uses deleted (next); the flip, with the Linux twin.
*The twenty-third commit (2026-12-20) - a place goes through the span*
(`impl_specs/for-walk.md`, of that name). The first cut kept every place on the container,
as the tree's does - by the spec an index on a span is the getter's value. The emitter
spells a span's index through its pointer, an lvalue, so on the form an element's address
through the span is the element's own: `ilSpanReadTaken` takes an `IndexAddr` on the root
now, the same `ilSpanApply` over the same operands, through a slot, the field of the state
or the fallback's temporary. The classifier's refusals stand; an argument's read and a write
stay on the container; a loop that holds only places binds now. No emitter change.
`stress/span-task` gains a place in a suspending loop, through the field. With the flag off
the emission is byte-identical to main's for the 145 cases that emit, the walk off and on;
under the flag, and under it with the walk, 13 cases moved - `gzip`, `linq`,
`minui-dispatch`, `minui-layout`, `minui-xml`, `read-lines`, `span-place`, `span-shapes`,
`span-task`, `strings`, `xml-module`, `xml-parse` and `zip`. In the compiler's own emission
under the flag the conversions into a slot are 122 to 165, 81 places go through the span,
and its decisions are 299 bound to the tree's 304, 294 the same - the five others an outer
loop around an inner one that takes the places now; its C++ is 129,784 lines. The
self-transpile is at 4,869 ms at best and 4,934 at median against the published bootstrap's
5,063 and 5,120, three runs each - the machine at its slower speed for this run (the
twenty-second commit's: 3,942 and 3,949 against 3,983 and 4,013). Verified:
`bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
`--for-walk --verify-il`, **218/218** under `--span-hoist`, its emission goldens off,
**218/218** under the flag with the walk and the verifier; the self-compile under the
verifier, each flag, no finding; the bootstrap fixed point holds with the flag on too.
*Still owed in this step:* the tree-level pass and what only it uses deleted (next); the
flip, with the Linux twin.
*The twenty-fourth commit (2026-12-20) - the tree's pass is deleted: the binding is the
form's alone* (`impl_specs/for-walk.md`, of that name). The tree-level pass (`hoistSpanAt`),
its proof in `BorrowParams.kt`, the flag `--span-hoist` and the gates of `semaSpanHoistIl()`
are gone; `spanConversion`, `semaSpanArgument`, `semaDerefOf` and `placeRootName` stay, for
the `for`'s span and the place promotion. The default path is what the flag's was, byte for
byte: 218 of the 218 corpus cases against the compiler before under the flag, plain and with
the walk and the verifier. Thirteen goldens change in content, each rewritten and read:
eight within their functions and five in the number of them - the range and the span
machine's functions, and `json`'s nine `Span` operators. The compiler's own C++ is 128,621
lines, 4.38 MB - 117 more than the compiler before's emission of these sources; in its own
emission, 165 conversions into a slot and 81 places through the span, as at the twenty-third
commit. The self-transpile is at 4,282 ms at best and 4,284 at median against the published
compiler's 4,378 and 4,419, three runs each. Verified: `bun tools/stress.js` - **218/218**
with the emission goldens, **218/218** with `--for-walk --verify-il`; the self-compile under
the verifier, the walk off and on, no finding; the bootstrap fixed point holds. *The step is
worked through but for the flip:* the walk on by default, when the twin of the loop can run
the corpus on Linux, measured on the new form and not assumed.
*The twenty-fifth commit (2026-12-20) - a loop that takes nothing is not bound*
(`impl_specs/for-walk.md`, of that name). A decided root of which the loop holds no read the
rewrite takes - every read of it an argument a call takes by value, an element write, or a
value that feeds one - was traced `bound` and numbered, and its emission made nothing: on
the compiler's own sources 299 trace lines to 165 slots. The reads are found first now; such
a root is traced `nothing taken` and spends no number, the tree's habit going with the tree.
The corpus's emission is byte-identical with the slots' numbers set aside; five goldens are
renumbered, 152 lines, each read. The compiler's own C++ is 128,660 lines, 4.38 MB; in its
own emission, 166 conversions into a slot and 81 places through the span. The self-transpile
is at parity (11,541 ms at best and 11,564 at median against the published compiler's 11,520
and 11,747, three runs each), the machine at its slow speed for this run: the same reading
was 4,282 against 4,378 the commit before. Verified: `bun tools/stress.js` - **218/218**
with the emission goldens, **218/218** with `--for-walk --verify-il`; the self-compile under
the verifier, the walk off and on, no finding; the bootstrap fixed point holds, the walk off
and on.
*The flip (2026-12-21) - the walk is on by default* (`impl_specs/for-walk.md`, "The flip: the walk
is on by default"). `--for-walk` is gone, refused by name, and `--no-for-walk` turns the walk off.
The Linux run the flip waited for has not been made and is not waited for, by the owner's word; the
walk's cost in transpile time was read on the published compiler, nine alternating pairs at each of
the machine's two speeds: 14,887 ms at the median with the walk off against 15,325 with it on at its
slow speed, 5,266 against 5,375 at its fast one. The default emission is what the flag's was, byte
for byte; the compiler's own C++ is 129,397 lines, 4.39 MB; eleven goldens are rewritten and read,
30,728 to 30,072 lines. The loop's first corpus pass verifies under `--verify-il` and its second is
the corpus with the walk off. The self-transpile is a little behind (3,881 ms at best and 4,129 at
median against the published compiler's 3,949 and 4,017, five alternating pairs). Verified:
`bun tools/stress.js` - **219/219** with the walk on and the verifier, **219/219** with the walk
off; the self-compile under the verifier, each way, no finding; the bootstrap fixed point holds with
the walk on. *The step is in, and with it the plan's order of work.*
### 10. The two views that outlive their storage (S; two commits)

Two programs compile and read a frame that is gone. Both are on record as known and not
rejected - `impl_specs/yield.md` ("Status"), `impl_specs/async.md` ("Known restrictions") and
the user-facing `docs/state-of-the-field.md` - and the rule those pages set is to diagnose,
not to miscompile.

- **A view yielded from a literal.** A generator `fun words(): ..StrView` whose body is
  `yield spanOfStr("wxyz")`, read by `for (v in words())`: `4`, then whatever is in the
  frame, where the source says `wxyz`. The rewrite has no slot to keep - the storage is made
  after it, by the IL's frame, as a local of the step: `Str _sm_base6; _sm_base6 =
  __sm_stringTable[2]; _sm_expr1 = simse_spanOfStr(&_sm_base6); self->current = _sm_expr1;`.
  Inside a loop (`for (i in 0 until n) { yield spanOfStr("wxyz") }`) it is the same.
- **A `suspend fun` that returns a view of its own storage.** `suspend fun view(n: Int):
  Span<Int> { return spanOf(listOf<Int>(n, n + 1)) }`, read as `view(7)`: `0 24` for `7 8`.
  The caller copies the result out of the task and releases the task, so in whatever field
  the task kept its storage, the view is dead on arrival.

Both as the tree's compiler answers (2026-12-05), on the default path and with `--for-walk`.

*Accept, corrected before the step was built:* the yield's shape is repaired and the task's is
refused. `stress/yield-span` holds the literal at every spelling the risk below names - at
the top of a body, inside a loop, two loops deep behind a condition, through a declared local
of the view, and bound by hand, which is what `yield.md` told the programmer to do - and
`stress/yield-for` a view of the literal held across a suspension; every expectation is
computed by hand and fails on the previous compiler, in both configurations. The task's shape
is pinned by five diagnostic cases - a folder under `stress/` with `src/main.kt` and
`expected.transpile-error`, whose text is a substring of the report (`stress/README.md`;
`tools/stress.js` reads it): a view of a list made in the `return`, of a list the body
declared, of a literal, of a view stored into a list of views through a method, and of one
handed to a callee by value. The report is the compiler's own, at the `return`, and names the
two ways out: return the owner, or view the caller's storage through a pointer parameter.
`stress/task-view` is the control: nine tasks that answer a view and are right - the owner
returned, a view of the caller's list directly, held across a suspension, and through a copy
of the pointer, a view handed in and handed back, a view of a static, a view built in the
`return` itself, and one out of a list of views, or a data class, the task made from the
caller's. The three pages' "known" entries move to where their repaired and refused shapes
are.

*Default, as planned - and what corrected it.* The plan was **both are refused, and neither
is repaired here.** No slot rule can keep the task's result - that half stands, and it is the
second commit. The yield's looked like one binding - what `yield.md` tells the programmer to
do by hand - and was probed twice (2026-12-05, throwaway) as a top-level declaration of the
*slot's* definition, since top-level locals are what become fields. So made, it repairs the
plain shape (`4`, `wxyz`, both configurations; an over-broad binding left the corpus at 184
of 184 twice and the tree transpiling) - and in the loop shape it breaks the step: the
extraction declares the yield's two slots inside a scope around the loop's setup, and the C++
does not compile (`C2065`). The review's probe of the same idea, made differently, was refused
by the extraction (`internal: the body ... is not expressible in the IL`). A name the rewrite
mints after the extraction is not a name the rest of the pipeline knows, and making it one is
step 9's work.

What the first commit's first move asked, then, is where the storage is and who makes it -
and the answer moved the binding to the other side of the rewrite. The frame makes it for
*one* shape of an argument, a literal bound to a pointer-typed parameter
(`convertArgument`), and the callee's declaration spells which positions those are. So the
binding is made on the tree, before the fields are collected: the literal's **argument**
becomes a declared local ahead of the statement that holds the call - not the value the
yield stores, and not a slot. A declared local is a field wherever it is declared, so nothing
is hoisted, no name is minted that the pipeline does not know, and the loop's shape is right.
The hole is wider than the bullet above wrote it, for the same reason: the store reads its
value through copies, so the literal through a declared local of the view (`val v: StrView =
spanOfStr("wxyz")`, then `yield v`) and a view of it held across a suspension in a `suspend
fun` were as dead as the literal itself - so the binding is made wherever the literal's
statement is, in both rewrites.

*Landed (2026-12-05, the first commit) - with the default corrected, as above, and a third
miscompile found because the repair reached it.* The test is by signature
(`yldArgumentAddressed`, `src/linear/Yield.kt`): some declaration of the callee's name takes
the position as a pointer, or nothing declares the name - and it asks for no type, so nothing
in it needs to know what a view is. Both rewrites bind first (`yldBindAddressedLiterals`,
`_sm_yld<n>`), then run the machinery that makes a declared local a field. *The third
miscompile:* `stress/spawn` failed under the binding, and the previous compiler fails the same
way with no literal anywhere - `val k: Int = 3; tasksSpawn(workTask(k))` answers `1 2 0
done`. The lowering's slot for a factory's handle had no type (the factories are declared
after the program's facts are collected, so the type pass cannot name what they answer),
kept its initializer - `auto` needs one at the declaration - and was hoisted above the
dispatcher with it, so the call ran at the top of every entry. The slot takes the factory's
type (`tskFactoryHandleType`) and is split the way the finishing splits a typed slot. *The
trace:* `--diagnostics lowering` traces a body that becomes a machine or a task now, which it
did not. *Pinned, each computed by hand and each failing on the previous compiler in both
configurations:* `stress/yield-span` ten shapes, `stress/yield-for` thirteen,
`stress/spawn` a local's value. *Verified:* `./build.bat --release`; `bun tools/stress.js` -
184/184; the corpus again with `--for-walk --verify-il` - 184/184; no golden moved; on the
compiler's whole tree the previous compiler and this one emit the same bytes, with the walk
as without. *Not done, and owed when the commit reaches `main`:* the published bootstrap. The
amalgamation is 114,947 lines against the published 114,233, so the file moves as with any
change to the compiler's source; it was not refreshed from the branch that held the work (the
main checkout and the sibling checkout were another session's), and the fixed point is
checked both ways after the refresh there. *It was:* both commits landed on `main`
together, `bun tools/iterate.js --full` refreshed the published file and the fixed point held
both ways (`simse_bootstrap` 1668df7).

*Landed (2026-12-05, the second commit) - the task's half of the default, with its rule made
precise before it was built.* A `return` that hands out a view of the task's own storage is
the compiler's report, at the `return` (`TskMachinery.returnedViewsOwn`, `src/linear/Task.kt`).
The first cut read every local of the task as its storage whole, and a probe found what that
costs: `val box = Box(spanOf(xs)); return box.view`, `xs` a pointer parameter, is right - `1
2` on the previous compiler - and was refused, because the view is *held* by a local and looks
into the caller's list. So the rule was corrected rather than shipped: what tells a part of a
place that is a view from a part that is stored there is its **type**, and the type pass
answers that for one expression (`semTypeOfExpr`). Every value is read by the type the pass
gives it: a value holding an indirection - a view, a pointer, a handle, out of a name or out
of a part of one - reaches storage of its own, and where it points is asked of the name's
definitions; anything else is where the place is, and a callee reading through it is lent
that storage. Three readings the first cut could not make came with it: a view handed to a
callee by value is read (the first cut read a bare name alone - `return wrap(spanOf(*ys))`
read a dead frame under it); a store into a name through a method with arguments is read by
those arguments (`parts.append(spanOf(*ys))` is refused, `parts.append(v)` of the caller's
view is not); and a callee the name is handed to by address, or a method of a class the
program declares, is a store the walk cannot read. Two repairs to the signature test came
with it (`yldArgumentAddressed`, `src/linear/Yield.kt`): a call's result at a pack position
is read as taken by address, not as copied, and arguments packed beyond the parameter are by
value whatever the pack rule says of the parameter itself. A construction's arguments are by
value (its callee is a type, not a declared function).

*Measured, before and after, on thirty-seven throwaway shapes* - each transpiled, compiled
and run under the previous compiler and this one: **seventeen** that read a dead frame are
refused at their `return` (a literal; a view of a list the task made, kept in a list of views
and handed back by index; through a copy of a pointer; through a helper's pointer parameter;
in a loop; in a branch; a parameter the body writes, a list parameter whose address it takes,
and a `Str` one; a list stored inside the task's list; a pointer to the task's list in a list
of pointers; a method's store; an index assignment; a callee handed the list by address; a
method loading its own object's storage; by value; and `spanOf(*ys).slice(1)` built in the
`return` itself), **thirteen** that were right build and answer what they did (a list of
views of the caller's list, by index and chained; one appended clean; a `size()` read in
between; by value; a data class made from the caller's view; through a local across a
suspension; a static; a `var` assigned in two branches, from a static and from a pointer
parameter; a list of pointers; built in the `return`; the string form; and the box), and
**seven** are another question's. *The seven, said plainly.* A view *inside* what a
task returns (`Opt<Span<Int>>`, a data class's field) reads the dead frame it read before -
the declared return type is not a view - and a plain function returning a view of its own
local is the same hole: the borrow rule's, in every function, recorded under "Known
restrictions" (`impl_specs/async.md`) and not closed here. A `for` over a generator cannot be
written in a `suspend fun` (an older refusal), so the most natural string shape does not
exist. Where a callee makes the views from a local of the task the walk is conservative - a
method called on a local is read as lending it that local's storage - and that program does
not build today for a reason of its own, found here: **a machine kept in a local of a
`suspend fun`** (declared, or only in a lowering's slot) is a field of the task by value, the
task's struct is emitted before every machine's, and C++ refuses the class it names before it
exists (`C3646`; three shapes, both compilers). A right program that does not build, which is
step 11's rank; it is step 12's to close, and it moves goldens. *Pinned:* five diagnostic
cases (`stress/diagnostic-task-view`, `-local`, `-literal`, `-stored`, `-by-value`), each
failing on the previous compiler because the program transpiled; and `stress/task-view`
nine shapes, all of which answer the same under the previous compiler. *Verified:*
`./build.bat --release`; `bun tools/stress.js` - 190/190; the corpus again with `--for-walk
--verify-il` - 190/190; no golden moved; on the compiler's whole tree the previous compiler
and this one emit the same bytes, with the walk as without. *The bootstrap:* as the first
commit's - the amalgamation is 116,019 lines (3.80 MB; 1,072 of them this walk's), and the
refresh was made where the commits landed.

*Risk:* two rules, each with a way to be too wide. The binding's: it keeps every literal a
call takes by address in a body that becomes a machine or a task, whether or not the callee
keeps the address - a field per such literal, more than is needed and never less, which is
the rule `yldAddressedSlots` already follows; the cost is not measured. The compiler's own
tree and the corpus's 42 golden cases mint none - their emission did not move under the
change - and the rest of the corpus was not counted. The refusal's: "a view" is the value's
type after the type pass (a `Span<T>`, a `StrView`), never a callee's name; "its own storage"
is the root the walks already find (`yldRootName`, `src/linear/Yield.kt`) - a task field is
the task's, a pointer parameter the caller's, a static nobody's to release. The controls are
what pins the difference - and they did: the first cut of the rule refused three of the nine,
and is not what landed. A refusal is a program that compiled yesterday, and read garbage; it
is a release note, as step 1b's was. And a rule must see every spelling of the literal - at
the top of a body, inside a loop, behind a condition - which is why `stress/yield-span` holds
all three.

### 11. A container argument to a `suspend fun` (M)

On record (`impl_specs/async.md`) and pinned by no case - and sharper than the record, as
small programs on the tree's compiler show (2026-12-05). The factory **borrows** a container
parameter the callee only reads: `ns1_sizeOfTask(Str* text)` keeps the address
(`task->_sm_f1 = text;`), and the task's `run()` reads through it when the task runs,
`(*this->_sm_f1)`. A parameter the callee **writes** is taken by value
(`ns1_overwriteTask(Str text)`, `task->_sm_f1 = text;` from a value: a copy at the call). And
the call passes a value either way. So a parameter the callee only reads does not build
unless its argument is a literal - a literal is not passed at all (`ns1_sizeOfTask()`, the
callee reads it where it stands): `sizeOf(s)`, `sizeOf(makeStr())`, `lenOf(ys)` and
`lenOf(make())` are all `C2664`. A parameter the callee writes builds and is right when its
argument is a name or a call's result (`overwrite(s)` answers `abc 5`, `drain(ys)` `3 0`,
`drain(make())` `0`), and is refused by the compiler itself when its argument is a literal
(`overwrite("abc")`: `cannot assign to val 'text'` - though the parameter is the callee's own
copy whatever the argument is - see the acceptance). A pointer parameter is the control (`totalOf(*ys)`), and a
scalar parameter is fine. So a right program does not build, another is refused, and the
workaround is the programmer's.

*Accept, as met:* `stress/task-argument` passes a `Str` and a `List<Int>` by value to `suspend
fun`s that only read them - from a declared local, a call's result, a field of a suspending
caller's own task, a static, and after an await of the callee's own - and answers what the
source says, in both configurations; on the previous compiler it does not build. The same case
has callees that *write* their parameter, and they keep building: the caller's variable is
what the language says a by-value parameter leaves it, a copy (`abc 5`; the caller's three
elements after a `drain`), and the expectation is written from that rule. The literal to a
writing callee is the copy any other argument is, and the fold's shape in a plain function is
pinned with it. `stress/diagnostic-task-pack` pins the pack's report.

*The first move, a reading (2026-12-05) - which corrected this step's default.* Three
questions were asked of the code, and thirteen small programs run on the tree's compiler.

*Where the factory's parameter is chosen:* `Emitter.addTaskHelpers` (`src/codegen/CgTask.kt`)
copies the callee's `Param` nodes, as the borrow rewrite left them, into a function it
registers in the emitter's own table.

*Where the call's arguments are spelled:* `TskMachinery.suspension` (`src/linear/Task.kt`)
builds `<f>Task(args)` from the suspension's argument nodes as they stand - and converts
nothing. So the hole has one cause and three faces: never the address a pointer parameter
wants (`C2664`; seven shapes), never a pack (`C2660`: `totalOf(1, 2, 3)` to a callee taking
`List<Int>` by value), never a copy.

*Why:* every conversion is made per call, from the callee's *declaration* - `convertArgument`'s
table and `packArguments`, `src/linear/LinearFormExpr.kt` - and the factory has none the
lowering can read. The facts are collected before it exists (`collectFacts` runs before
`collectAsync`), the extractor's lookup by name finds nothing, and the call falls through to
the syntax emitter verbatim.

Two things the default assumed, which the code answered differently. The task rewrite *already*
treats a suspension's arguments as held: a lowering's slot named in one is made a field
(`collectHeldSlots`, `yldHeldSlots`' `retained`). The argument was a field all along, and
`_sm_base7 = this->_sm_f1` is the IL materialising a field read as a value for a callee whose
parameter it cannot see. And an ordinary borrowed call inside a task already takes a **field's
own address** - `_sm_base5 = simse_addressOf(this->_sm_f1); ns1_sizeOfBorrowed(_sm_base5)`,
and a call's result is hoisted into a slot that is a field (`this->_sm_f5`) - never a local's.
So "the rule that already makes one" gives a field's address in every shape; the factory call
was the one call that never asked it.

*A line the default did not draw.* The borrow outlives the call, and whether the caller is
alive for it is the runtime's to say. An awaited child "holds the caller (counted)"
(`Task::suspendOn`, `src/rtl/_res.md`) and resumes it only once it has finished, so the
caller's fields are alive for exactly as long as the child reads them. A spawned child is "a
fresh, parentless task" (`tasksSpawn`, `src/rtl/tasks.kt`): nothing keeps the spawner alive for
it, so a container it reads has to be a copy. `tasksSpawn(sizeOfTask(s))` spells the factory
call itself and is no suspension of the rewrite's; it stays refused (`C2664`), and that is the
sound side. It is recorded under step 12, with its reason.

*The literal:* sound today by another mechanism. A callee whose one call site passes a literal
has its parameter folded away entirely (`ns1_sizeOfTask()`, the body reading the string table;
`impl_specs/const-params.md`). A callee that *writes* that parameter was refused its own
assignment - `cannot assign to val 'text'` - because the fold had made it a `val`: the fold's
own rule ("where that approximation is not good enough the pass *declines*"), with one case
missed.

*Landed (2026-12-05).* The task rewrite converts the arguments where it builds the factory
call (`TskMachinery.factoryArgument`). A pointer parameter gets the address of a place whose
storage outlives the step - one rooted at a field of the caller's task, through `this`, or at
a static (`placeOutlivesStep`) - and anything else is copied into a field of its own first
(`_sm_arg<n>`), so the one address that must not be passed, that of a local of the step, is not
one the rewrite can spell. By value, the argument stays the callee's copy; an argument that
already is an address, or a handle, goes as written. A pack is the compiler's report at the
call (`tskCallPacks`), not a half-built list. And the fold declines a parameter the body writes
(`cpParamWritten`, `src/parser/ConstParams.kt`). *Read in the emitted C++, since the risk was
a repair that builds and is wrong:* a local's, a call result's, a member's and an element's
address are each `simse_addressOf(this->_sm_f<n>)`; a static's is `&ns1_staticList`; three
bodies with two or three suspensions number their branches and labels 1, 2, 3 in step.
*Twenty-four throwaway shapes* answered their source - the thirteen above, and eleven around
the new paths (a member and an element of a field, a value made in the argument, a container
beside a scalar, two calls in one body, a pointer passed on, a static, a suspending caller
handing its borrowed parameter down, a field changed after the call, three awaits down a
chain, a generic callee - which is refused as before, a restriction of its own).
*A slip caught before it landed:* the argument loop's index was first called `at`, the
suspension's number's own name a few lines below. The language allows the shadowing, so the
resume branch and its label were numbered by the *argument count* - right by coincidence for
a call with one argument, and `--verify-il` refused every other ("a jump to `LT1`, which the
body never defines"). It is `position` now, with a comment. *The trace:* `--diagnostics
lowering` prints a fourth stage for a task, the body as the rewrite leaves it (`after
linLowerAsync`); it is what showed the slip. *Not done:* a pack to a `suspend fun` (a list
would have to be made in a field), and a spawned child's container argument (a copy the
factory would have to take) - both recorded under step 12. *Verified:* `./build.bat --release`;
`bun tools/stress.js` - 192/192; the corpus again with `--for-walk --verify-il` - 192/192; no
golden moved - no program the change alters could build before; and the compiler's whole tree
emits the same bytes under `main`'s compiler and this one, with the walk as
without. *The bootstrap:* the amalgamation is 116,417 (3.82 MB) lines; it was refreshed where
the commit landed, as step 10's was (`simse_bootstrap` 09f1f67; the fixed point held both ways).

*Risk:* a repair that builds and is wrong. Any patch that gives the factory the address of
what the call passes now compiles and miscompiles, and nothing in the corpus would say so.
The case's call-result shape is what pins it: a callee reads its parameter when its task
runs, after the caller's step has returned, so the address of a local of that step is dead
by then whatever the callee does. The other side is a copy where a borrow was meant: a large
list passed to a `suspend fun` that only reads it would be copied per call under the
fallback - a cost, pinned by no bench, and the reason the borrow is repaired before it is
dropped. *Both met:* the corpus says nothing here, so the emitted C++ was read instead - and
the borrow is what landed, the copy only where no field holds the value yet.

### 12. The refusals that are the C++ compiler's (S in the plan; nine commits)

Two wrong programs are refused by the wrong compiler, and one entry on record is no longer
true.

**A member call on a machine that resolves to nothing.** `flags(xs).toList()`, where `flags`
hands out a `..Bool` machine: `toList` is declared on `Yieldable<*T>` alone
(`modules/linq/linq.kt`), so on this receiver it resolves to nothing - and the emitter's arm
for a machine receiver whose callee resolves to nothing *is* the generated surface
(`src/codegen/CgCall.kt`: `xmlKind(receiver) == AstNodeCategory.TypeYield && declared < 0`).
The arm never looks at the name; no arguments mean the step, so it writes `ys =
advance(&_sm_expr2);` and C++ refuses (`C2679`: a `Bool` where a list is expected). The same
shape from a program's own generator (found 2026-12-05, on `main`'s compiler):
`fun early(xs: List<Int>): ..Int`, then `early(xs).toList()` - `T=Bool` in what C++ deduces,
`C2672` - for the same reason: a generator the program declares yields by value, and the linq
methods are declared for `Yieldable<*T>`, a machine that yields through a pointer. Declared
`..*Int` and yielding `*x`, it takes the call.

*Default:* the arm is for the surface's own names and nothing else. Its first move is a
count - a print in the arm, over the tree and the corpus in both configurations - of the
callee names that reach it. If they are the generated surface's and no others, the record
says so once at extraction, as every other surface does: a new `MachineStep` member joins
`IlCallSurface` (`src/linear/LinearForm.kt`), decided beside the other surfaces
(`src/linear/CallSurface.kt`), and the emitter reads the stamp. A machine receiver whose
callee is none of those, and resolves to nothing, is reported - *no member `toList` on a
`..Bool` machine*. That is the "a machine's step" of step 8's "Sized" list, and the spellings
still resolved by name are counted again with it.

*The first move, the count (2026-12-06)* - a print in the arm, over the tree and the whole
corpus, in both configurations (`build/probe12/count12d.mjs`, throwaway): two names reach
it, and no others. `advance` with no argument, seven times; `tryAdvance` with one, 1,044
times and 464 with the walk - the surface the `for` lowering writes. So the arm is the
generated surface's and nothing else's, as the default supposed, and a member call on a
machine that resolves to anything *else* is a program no reader was ever told about: the
shape found the day before - `early(xs).toList()` with `early` a `..Int` generator, `T=Bool`
in what C++ deduces - is one, on `main`'s compiler too.

*Landed (2026-12-06), step 12's fifth commit.* `MachineStep` joins `IlCallSurface`, decided
in `ilCallSurface` by name and by the receiver being a machine - `advance`, `tryAdvance` -
for a call built from the IL and for one spelled from syntax alike, since the emitter asks
the one rule for both. The arm requires the stamp, and what has none is the compiler's
report at the call: *no member `toList` on a machine that yields `Bool` (a machine's own
members are `advance` and `tryAdvance`; the linq methods take one that yields through a
pointer, `..*T`)*. *Pinned:* `stress/diagnostic-machine-member` (the chained shape,
`flags(xs).toList()`, the plan's own) and `stress/diagnostic-machine-member-local` (the
generator's machine in a declared local); both reached C++ before (`C2679` by the record
above, `C2672` by the probe).
*Numbers:* the corpus **197**; no golden moved; the tree byte-identical under both
compilers (117,149 lines). *Verified:* `./build.bat --release`; `bun tools/stress.js` -
197/197; the corpus again with `--for-walk --verify-il` - 197/197.

**An indirect call that could reach a suspension.** `applyIndirect(leaf, 7)`, with `fun
applyIndirect(f: () -> Int, n: Int)` and a `suspend fun leaf()`: the call has no name for the
coloring to reach (`impl_specs/async.md`: "the graph is name-level"), which is why that page
asks for a diagnostic "rather than a silent miss". There is none: the program transpiles, and
C++ refuses (`C2065: 'ns1_leaf': undeclared identifier`) - a `suspend fun` is lowered to a
task, and no function of its name is left to call.

*Default:* the coloring reports an indirect call in a body it colors as suspending, at the
call, naming the way out (call the function by name). Its first move is a count of the
indirect calls in suspending bodies, on the tree and the corpus: a report that fired on a
program that runs today would be a step 1b, and wants its release note.

*Done (2026-12-06), step 12's sixth commit - and the default was misdirected.* The plan's
own example has the indirect call in a *plain* body (`applyIndirect` calls `f()`, and
nothing colors it): a report on "an indirect call in a suspending body" would not have
fired on it. What is wrong is one step earlier - a `suspend fun` *named where a value is
expected* - and that is where no indirect call can be hidden. `collectAsync` walks the
program once the suspending names are known and refuses such a name that is not a call's
callee (`asyncRefuseAsValue`), unless the type pass gives it another type - a local that
shadows the name. The count is in the run: no program of the tree, the corpus or the two
task examples names a suspending function as a value, and a shadowing local is a probe's
control. *Pinned:* `stress/diagnostic-task-value` - `main.kt:17:42`, at `leaf`; it was
`C2065`. *Numbers:* the corpus **198**; no golden moved; the tree and both task examples
byte-identical under both compilers (117,265 lines). *Verified:* `./build.bat --release`;
`bun tools/stress.js` - 198/198; the corpus again with `--for-walk --verify-il` - 198/198.

**A suspension in a condition - the record is stale.** `impl_specs/async.md` says `while (i +
one() <= n)` is rejected with a report pointing into the prelude. On the tree's compiler the
program builds and answers `15` for `total(6)` (2026-12-05). *Default:* pin it, as
`stress/task-condition` with the expectation from the source, and correct the page - with
whichever of the two commits lands first. *Done (2026-12-05), a small commit of its own, after
the first two:* `stress/task-condition` - a suspension in a `while`'s condition and in an
`if`'s - answers `total: 21` (i from 0, the sum of 1 to 6; the probe's 15 was another body)
and `firstBig: 7`, from the source; the page and the field page's row are corrected. No
compiler change, so no golden and not the bootstrap moved.

**A machine in a task - found by step 10's probes (2026-12-05), and first of the three by the
order's rule: a right program that does not build.** `val m = text.splitIter('\n')` in a
`suspend fun` - declared and read after a suspension, read before any, or only in a lowering's
slot as the receiver of `.toList()` - is a field of the task by value, and the field *is*
typed (`ns1_Str_splitIter_yieldable_Char _sm_f2{};`). But every task's struct is emitted
before every machine's, so C++ refuses the class it names before it exists (`C3646`), on the
tree's compiler: the sibling of the field page's "a generator over a later generator", with
no way out in the source, the machine being a module's. The way out that runs is to collect
in a plain function and hand the task the list. *Default:* the repair is emission's - a task's
struct goes after the machines its fields name - and it moves goldens, so its first move is a
count: the task fields whose type is a machine, over the tree and the corpus, and the goldens
that would move.

*The first move, the count (2026-12-05)* - read from the emitted C++ of the tree and of the
123 emissions of the corpus (a throwaway scan of `build/probe12/count.mjs`: every top-level
struct, its by-value fields, and a stable dependency order over them). *The tree* (the
compiler's own roots, `tools/roots.mjs`): 143 structs, 13 of them machines and none a task;
no field of any names a later struct by value.
*The corpus:* 34 task structs; 23 task fields of machine type, all in `stress/yield-for` (a
`for` over generators in a suspending `main`), each naming a machine written *before* its
task. No file has a field that names a later struct - it would not compile - and the
dependency order prints every one of them as it stands. So the repair moves no golden and not
a byte of the tree: the only emissions it changes are the ones C++ refuses today, and the
default holds. Two things the probes added beside the count. The sibling is the same hole:
`overMachine` declared before the `inner` it loops over is `ns1_inner_yieldable _sm_for1{};`
before the class (`C3646`, and `C2065` in the `advance` body written under the struct), so one
rule serves both - *a struct goes after the structs its fields name by value*, a task's or a
machine's. And a lambda kept across a suspension never reaches emission: the compiler refuses
it, readably (`suspend: the local 'f' has no type to make a field of`), which is another
question's - the yield rewrite stamps a lambda's class for a machine (`yldStampClosures`), and
the task rewrite has no such stamp.

*Landed (2026-12-05), step 12's first commit.* The rule lives in the prototypes pass
(`Emitter.structWaits`, `src/codegen/CgEmitFn.kt`): each function writes its struct where it
stands - a task's, or a machine's with the methods under it - and one whose machine a *later*
function writes waits. The function joins a list and is written once the function that makes
the machine has been, lowered anew as a task is on each pass, and again while one written is
what another waits for: `chain` for `outer`, `outer` for `inner`, the emitted order `inner`,
`outer`, `chain_task`. What waits at the pass's end names a machine the pass never writes; it
is written there, in function order, for C++ to refuse by name as it would have. Nothing can
come out wrong that compiles: either the struct follows its machines, or C++ says which it
does not. *Pinned:* `stress/task-machine` - a module's machine in a `for`'s slot, one declared
in a local and read before and after a suspension, one declared before its task (the order as
it stood), the chain, and a generator declared before the one it loops over; `chain: 307`,
`genlater: 101 102 103`, from the source, and `C3646` on the previous compiler. *Read in the
emitted C++:* the diff against that compiler's file is three struct entries moved, and nothing
else. *Numbers:* the corpus **193**, no golden moved; the tree byte-identical under both
compilers (116,720 lines, 4.01 MB); the `prototypes` step 18 to 22 ms against 19 to 23, of an
emission of 3.3 s. *Verified:* `./build.bat --release`; `bun tools/stress.js` - 193/193; the
corpus again with `--for-walk --verify-il` - 193/193.

**And the next right program, found by the case's first cut - it read its machines with
`.toList()`.** With the order repaired, a linq call on a machine the task *holds* is refused
one step later, by C++: `val m = ptrGen(ys)`, a suspension, `m.toList()` gives
`ns1_toList<Int, M*>(simse_addressOf((*simse_addressOf(this->_sm_f2))))` - the receiver's class
arrives at the call a pointer deep, where the template wants the class (`C2664`) - and in a
plain function the same call builds (`ns1_toList<Int, M>(simse_addressOf(m))`). *Default:* the
receiver's slot type is read through the field's address, and what the call attaches
(`attachMachineCallArgs`) is that pointer; its first move is a reading of how the slot's type
is stamped for a `this->` field. First by the order's rule after the spawn shape. *And what is
not a right program:* `toList()` on a `..Int` machine (`fun early(xs): ..Int`, then
`early(xs).toList()`, on `main`'s compiler too) is the "resolves to nothing" shape below - the
linq methods are declared for `Yieldable<*T>`, a machine that yields through a pointer - and
is that item's report to make; a generator declared `..*T` and yielding `*x` takes linq calls
today.

*The first move, a reading (2026-12-05).* The receiver of a member call is a slot, typed as
the slot is (`ilSlotTypeNode`). A field reached through `this` is the field's *address*, so the
slot is typed a pointer to the machine, `M*`. `ilCallNode` knows the shape and reads through it
for the argument - "a machine behind a pointer (`this` in a machine-receiver function): the
call wants the machine itself" - which is the
`simse_addressOf((*simse_addressOf(this->_sm_f2)))` of the emission. `attachMachineCallArgs`,
a few functions below, attaches that same slot's type as the call's `_SmIter` argument
without reading through it: `M*`, where the template takes the class, `M`. *Default:* it reads
through as `ilCallNode` does. No program that compiled can have met it - the argument is
spelled explicitly, so a concrete machine behind a pointer was `C2664` - and nothing moves.

*Landed (2026-12-05), step 12's second commit.* `attachMachineCallArgs` reads the slot type
through a pointer whose pointee is a machine, as `ilCallNode` does - the condition is its own.
*Pinned:* `stress/task-machine`'s `held` (`val m = ptrGen(ys)`, a suspension, `m.toList()`:
`held: 4`) and `slotLinq` (the machine a module's function made, in a lowering's slot:
`slotLinq: 3`); on the previous compiler `C2664`. *Read in the emitted C++:*
`ns1_toList<Int, ns2_ptrGen_yieldable>(simse_addressOf((*simse_addressOf(this->_sm_f2))))` -
the class for `_SmIter`, on the argument as before. *Numbers:* the corpus **193**, no golden
moved; the tree byte-identical under both compilers (116,736 lines, 4.01 MB). *Verified:*
`./build.bat --release`; `bun tools/stress.js` - 193/193; the corpus again with `--for-walk
--verify-il` - 193/193. *The bootstrap, for both commits:* 116,720 lines after the first
(`simse_bootstrap` 9695731; the fixed point held both ways), 116,736 after the second, each
refreshed where it landed.

**A container handed to a spawned task - found by step 11's reading (2026-12-05), the second
right program.** `tasksSpawn(sizeOfTask(s))`, with `suspend fun sizeOf(text: Str)`: the
factory call is spelled by the program, so it is no suspension of the task rewrite's, and
step 11's conversion does not reach it; C++ refuses it (`C2664`). It must *not* be repaired by
passing an address: `tasksSpawn` hands the loop a parentless task, so nothing keeps the spawner
alive for it, and a container the child reads has to be a copy. *Default:* the factory takes a
copy for a spawned child - either a second factory per callee, or the one factory copying a
borrowed parameter into a field the child owns - and the awaited call keeps the borrow. Its
first move is a count of the source-level factory calls over the tree and the corpus, to see
what moves.

*The first move, the count (2026-12-05).* Ten source-level factory calls in six files -
`workTask(1)`, `workTask(k)`, `workTask(i)`, `handleTask(conn)`, `handleTask(conn, *app)`, in
`stress/spawn`, `stress/task-lifetime`, `stress/task-array` and the async-server and express
examples - and every one passes a scalar, or a pointer the program wrote itself. None hands a
container by value: the shape exists in no program, so nothing can move by *using* the repair.
No emission golden has a task struct in it, and the tree has none. *Which settles the default:*
a second factory per callee - a twin overload of `<f>Task` that takes the borrowed containers
by value and copies each into a field the child owns (`_sm_own<n>`), the borrowed field pointed
at the copy. C++ picks the twin for a call by value and the original for a call by address,
which is the programmer's own pointer. The twin is written only for a factory the program
spells itself - `referencedNames` holds the callee's name before any rewrite runs - so an
awaited call, which never spells it, is emitted as it stands, struct included.

*Landed (2026-12-05), step 12's fourth commit.* The twin is the factory's own overload
(`Emitter.emitTaskTwin`, `src/codegen/CgTask.kt`): for each parameter that is a pointer to a
container owning its storage - `Str`, `List`, `Array`, `Dictionary`; never a view, whose copy
still looks into the original's - the task gains a field the copy lives in (`_sm_own<n>`),
and the twin stores the argument there and points the borrowed field at it. *Pinned:*
`stress/task-spawn-copy` - a plain function enqueues a child with a `Str` and a `List` on a
compute queue and returns, so its locals are a dead frame by the time the child runs, and the
child answers from its copies (`child: alpha 6`); on the previous compiler, `C2664`. *Read in
the emitted C++:* the struct's two owned fields beside the borrowed pointers, the twin's
copies and the addresses taken from them, and the source's call resolving to the twin. The
corpus's five task cases emit the same bytes as before, and no golden has a task struct.
*Numbers:* the corpus **195**; the tree byte-identical under both compilers (117,099 lines,
4.03 MB). *Verified:* `./build.bat --release`; `bun tools/stress.js` - 195/195; the corpus
again with `--for-walk --verify-il` - 195/195. *Found on the way, and left with its cause
unread:* a *plain* `main` that awaits a task calling `tasksSpawn(childTask(n))`, then
`tasksDrain()`, never returns - on the compiler before this change too, and with a scalar in
the container's place. The same program with a suspending `main` runs, and so does a plain
function that enqueues and drains. A task-runtime question - a parked task and a plain
caller's drain - recorded on the field page, after the two reports.

**A pack to a `suspend fun`.** `totalOf(1, 2, 3)` is the compiler's report since step 11, and
was `C2660`: a right program with a readable refusal, which wants the fresh list made in a
field of the caller (`stress/diagnostic-task-pack` pins the report; the record is under step
11).

*Done (2026-12-06), step 12's seventh commit.* *The reading:* the rewrite already hands a
*field's* value to a factory (`factoryArgument`, step 11 - the borrow for a pointer
parameter, the callee's copy for a value one), so a pack needs only the list made in a field
of the caller's before the factory call: `this->_sm_arg<n> = listOf(elements...)`, a
statement shape the rewrite emits for every declared local. The elements are lowered like
any argument (a name is the field it became); the list's type is the callee's own parameter
(the pointee of a pointer one). One slip caught in the emitted C++ before it landed: the
list's place was first handed to `factoryArgument`, which lowers its argument once more -
and a `this` member node is the rewrite's final shape, so it came out `this->._sm_f6`
(`C2059`). The place is used as `factoryArgument` ends now, not through its front door.
*Pinned:* `stress/task-pack` replaces the diagnostic case - a pack of literals, one of a
declared local and expressions, one inside a suspending caller, one to a callee that writes
its list, and a list passed whole as the control: `6`, `9`, `9`, `9`, `18`, from the source;
on the previous compiler, the report. *Read in the emitted C++:*
`this->_sm_f9 = _sm_base13; _sm_base15 = simse_addressOf(this->_sm_f9);` - the field's
address, never the step's local. *Not done:* the empty pack (`totalOf()`), which has no
element to type the list by, and is `C2660` as before. *Numbers:* the corpus **198** (one
case replaced), no golden moved; the tree and the four task cases byte-identical under both
compilers (117,421 lines). *Verified:* `./build.bat --release`; `bun tools/stress.js` -
198/198; the corpus again with `--for-walk --verify-il` - 198/198.

*Accept, as met (2026-12-06):* the two wrong programs are refused by the compiler, with the
reports above, each
pinned by a diagnostic case (`stress/diagnostic-machine-member` and `-local`;
`stress/diagnostic-task-value`); the three right ones build and answer what their sources say
(all three do: `stress/task-machine`, `stress/task-spawn-copy`); `stress/linq`,
`stress/machines` and every task case
unchanged; the 42 goldens byte-identical, and no struct of the tree moved.

*Risk:* a name that reaches the arm today and is not on the list - a program that compiled
yesterday. The count comes first for that reason. A name that is neither declared nor the
surface's is what this step closes: on evidence it joins the surface, otherwise it is
reported. For the indirect call the risk is the mirror image: the coloring is by name and
colors conservatively, so a report keyed on it may fire where no suspension is reachable;
the count is what says how many, and a report-only topic comes before an error if it is many.

**A local that shadows what the body names before it** (found 2026-12-19, on `main`'s
compiler, while reading how a local's name is bound). `specs/declarations.md` ("Hoisting"):
*a local is visible only from its declaration onward*. The emitted C++ declares every local
at the top of its function, so the compiler has to keep two declarations of one name apart
before anything reads the body by name - and it did it too late and by the wrong rule:
`SimRenamer.inList` named a whole statement list before walking it, so a use that stood
before a shadowing local was renamed along with it. Three right programs answered wrong, each
read from its source: `fun shadow(count: Int): Int { val count: Int = count + 1; return count }`
at `shadow(10)` printed `1`, the uninitialized local plus one (11); a block's `val total = 40`
after an outer `total` of 30 printed `2 40 30` for `30 40 30`, the outer constant folded
under the wrong name; a file-level `val N: Str` read before a local `N: Int` was *rejected*
(eight reports, `Int has no method 'toString'` among them), and so was a function passed by
name - `twice(inc, 4)` with a local `inc` declared later: *the argument is an Int and the
parameter wants a (Int) -> Int*. The lowering's rounds fold by name as well, so the rename had
to stand before them.

*Landed (2026-12-19), step 12's eighth commit.* The renamer walks a list in order: a
declaration answers from where it stands, its own initializer is rewritten first, and a name
used where no declaration of it is in scope counts as used from there on - which is what
makes the later declaration give way. The rename runs at the front of `linLowerForEmission`
(it takes the reserved names now; the seven places a body enters the pipeline pass them) and
once more at the head of the finishing. Which of two declarations carries the suffix is the
file's order, as before (`SimRenameScope.declared`). *Pinned:* `stress/local-scope` - nine
lines from the source: the file-level val, the local after it, the function by name, the
parameter in its own initializer, the block's local and the outer one after the block; eight
errors on the compiler before. *One slip, caught by the next build:* the first version wrote a
scope's mapping into the value it had appended to the renamer's stack - a copy, since an
aggregate in a list is one - so a declaration was renamed and its uses were not, and the new
compiler could not compile its own `CgCall.kt` (35 reports); the scope is written where it
sits in the stack. *Emission:* the 133 other corpus cases that emit are byte-identical with
the walk off and with it on, and the 71 reports are the same; the compiler's own sources
move in 19 hunks, all in three functions, where the numbers of renamed locals swap between
sibling scopes (`_sm_attrs_7` for `_sm_attrs_8`). *A use before its declaration of a local
that nothing else answers for* - a program the language refuses - is no longer bound to the
hoisted slot in silence: the name is left as written and `cl.exe` reports it
(`C2065`); the compiler's own report for it is the ninth commit's, right after. *Numbers:*
the corpus **205**; the bootstrap 121,783 lines (3.98 MB). *Verified:* `./build.bat
--release`; `bun tools/stress.js` - **205/205** with the emission goldens, **205/205** with
`--for-walk --verify-il`.

*Landed (2026-12-19), step 12's ninth commit - the report.* A local read before its
declaration, or after its block, is the checker's report now: *'b' is used before its
declaration: a local is visible only from its declaration onward*, and *'z' is not in scope
here: the block that declares it has ended*. The checker's walk is the pass that can tell -
it keeps scopes and walks a body in order - so the rule lives there
(`src/sema/SemaLocals.kt`): when a body's walk begins, every local the body declares at any
depth is collected and counted as one the walk has not reached; a declaration the walk meets
is the scopes' to answer from there on; a scope that pops leaves its locals out of scope;
and a name used where no scope binds it is reported when the body declares it elsewhere -
unless the module answers for the name (a function, a file-level val, a type), since that is
what the use says then, and the eighth commit's rename keeps the local apart. *Pinned:*
`stress/diagnostic-use-before-declaration` (an initializer, a plain read, a read inside an
`if`, an assignment) and `stress/diagnostic-use-after-block` (an `if`'s local and a loop's
variable, each after its block); the compiler before accepted both - the first failed in
`cl.exe`, the second ran on the stale value. *One noise, caught by the comparison:* the
three destructuring cases the checker already refuses (a count mismatch, a generic class, a
union class) gained a second report on their next line, since a refused bind declares no
binders; the binders are marked reached when the walk meets the declaration, refused or not. *Time:*
at parity - the self-transpile in nine alternating pairs reads a minimum of 3,766 ms
against 3,807 ms for the compiler before (medians 3,774 and 3,842).
*Not reported, as before:* a name that no local of the body shares anywhere - a truly
unknown name - is still C++'s to refuse. *Emission:* byte-identical - the 134 corpus cases
that emit, with the walk off and with it on, and the compiler's own sources both ways.
*Numbers:* the corpus **207**; the bootstrap 122,111 lines (3.99 MB). *Verified:* `./build.bat
--release`; `bun tools/stress.js` - **207/207** with the emission goldens, **207/207** with
`--for-walk --verify-il`.

### 13. The finishing's loop (S-M; compile time only)

The finishing is the largest of a body's stages - 1,403 to 1,443 ms of a compile of about
4,300, more than every stage after it together (the extraction, the concat fusion, the
reference promotion, the pure-call reuse and the spelling: about 920) - and its loop is four
stages and eight passes run again and again to almost no effect ("Measured (2026-12-05, the
finishing)", under step 8). What was measured on it since (2026-12-05): a throwaway
instrumentation on the tree's sources, restored after each reading; `--root src --root
modules`, 2,046 bodies; release builds on both sides; the compilers alternating on one input.

- **Rounds 2 and 3 find nothing, for the optimizer.** Per pass, whether its hits fall in a
  body's first optimizer call or in a later one: over 2,492 later calls - 19,936 pass runs -
  the eight passes find **one** thing (`foldAll`, once), and seven find none after their
  first call. The same with the walk on.
- **Each stage is its own fixed point, and a stage that runs again only when what it reads
  moved is byte-identical.** The `time` topic's `finishing=` reads 1,403 to 1,443 ms under the
  tree's compiler, 1,191 to 1,240 under the scheduled one, and 1,181 to 1,214 under a
  scheduled one that treats the flattening like the other two (five runs each, alternating;
  the review's three pairs read 16.9 to 18.2%) - 15% and 16%. The body's stages together:
  -6.6% and -7.3%. The loop's rounds 4,524 to 3,996 (three at the most); the optimizer's
  calls 4,524 to 2,560; the peephole's 4,524 to 3,483; the hoisting's 4,524 to 2,046; the
  flattening's 3,996 to 3,395. The tree is identical under the two compilers - 122,540
  lines, 123,493 with the walk - and the corpus is 184 of 184 twice, under either schedule.
- **The copies are not the cost.** The loop rebuilds the statement list at every stage, but
  an `Array<T>` is a reference-counted block that assignment *shares*
  (`src/rtl/containers.hpp`): a copy of a body re-makes its top-level statements and shares
  all that is under them. One costs 1.2 to 2.4 µs; all of them together, about 50 ms of
  1,200. *Dropped, before it was a step:* "the lists share nodes instead of copying them."
- **What is left is inside the first call.** The optimizer now runs about 4,800 rounds of
  eight passes, by its time. A round is 120 µs - `foldAll` 37, `mergeLocals` 31,
  `deadLocals` 16, `foldConst` 16, `deadStores` 11, `foldBranch` 5, `threadJumps` and
  `foldLabels` 4 together (the pass timers of the baseline build). In first calls `foldAll`
  finds something 100 times in 3,574, `foldConst` 26, `deadLocals` 30, `deadStores` 30 and
  `foldBranch` 28 - and `mergeLocals` 1,328. (3,574 and not 2,046: a machine's methods are
  optimized one at a time, each a first call of its own.) `deadLocals` finds something only
  in a round after the first, 30 times of 30. The flattening changes 1,341 bodies in the
  first round and runs 66 µs a run; it collects the jump names of every item before it knows
  whether any block is to be judged.

*Accept:* every commit's emission is byte-identical - the tree under the previous compiler
and under the new one, with the walk as well as without, and the 42 goldens - and its own
number moves: the stage timers of the `time` topic, three runs of each compiler at the least
alternating on one input, both release builds (the last section). The loop is green in both
configurations, and the fixed point holds.

*Default, five commits, each measured before it is kept:*

1. **The `time` topic reads the loop (S).** Under `--diagnostics time` only, beside a body's
   eight stages: the loop's rounds over its bodies, and the most one body took; each stage's
   runs, and the runs that changed something; the five stages in milliseconds. A gate a fresh
   agent cannot read is not a gate, and the probes behind the numbers above patch functions
   by text - two of them missed their anchor on the day they were written.

   *Landed (2026-12-06), step 13's first commit.* `linFinishReport`, beside the lowering's
   rounds in the `time` line: the loop's rounds over its bodies and the most one body took;
   each stage's runs and the runs that changed something; the stages' time - four, the
   loop's own (the hoisting, the peephole, the flattening, the optimizer). *Read on this
   tree, the compiler's own roots:* **4,361 rounds over 1,949 bodies, the most 3; hoisting
   4,361 runs and 1,889 of them moved, peephole 4,361 / 523, flattening 4,361 / 1,319,
   optimizer 4,361 / 1,322; hoisting 102 ms, peephole 146, flattening 266, optimizer 737.**
   With every module, 4,669 rounds over 2,108 bodies - the same 2.2 rounds a body as the
   4,524 over 2,046 measured above. Every stage runs once per round in today's loop, which
   is the count the schedule moves. The counters are unconditional and cost nothing to see;
   the clocks run only under the topic, and the finishing reads 1,600 to 1,631 ms under
   either compiler. *Verified:* the emission byte-identical under both compilers, with the
   walk as without (117,631 and 118,680 lines); the corpus 198/198 twice.
2. **The schedule (S).** `linFinishForEmissionInner` (`src/linear/SimplifyNames.kt`):

   ```
   the hoisting, once - it moves declarations, and nothing after it makes one
   the peephole, the flattening, the optimizer
   while the last round changed something, or a stage stopped at its guard:
       the peephole,   if the flattening or the optimizer moved since it last ran, or it
                       stopped at its guard
       the flattening, if the peephole or the optimizer moved since it last ran, or it
                       stopped at its guard
       the optimizer,  if the peephole or the flattening moved since it last ran, or it
                       stopped at its guard
   ```

   Every stage runs at least once, and the hoisting's own change does not keep the loop
   alive. No pass and no peephole builds a declaration or a block (every node they build is a
   statement rebuilt in its own kind, or a literal), which is the whole of the hoisting's
   case. Both inner loops must say when the guard ended them: `linOptimizeBody` answers
   `changed`, which is true both for "moved and settled" and for "still moving at the
   sixteenth round", and a stage that stopped at its guard is not a fixed point - it runs
   again, it alone. Without that, one body loses a fold (`uiKey`, in `modules/minui`: `0 - 1`
   where the tree's compiler writes `-1`). A three-valued answer - unchanged, settled,
   bounded - is the shape, for `LinSimplifier.run` as well. *The other callers, which the
   new answer reaches too:* `emitMachine` (`src/codegen/IlMachine.kt`) runs `linOptimizeBody`
   and `linSimplifyBody` in its own loop over a machine's methods, up to eight rounds, and
   reads both answers as `Bool`; and the lowering's own loop (`linLowerForEmissionInner`,
   `src/linear/Linear.kt`) runs the peephole in each of its rounds and the flattening once
   after them. Both are updated with it (bounded means *again*), and both stay as they are
   otherwise: this commit changes the finishing's loop alone.

   *In the tree, not of it:* a stashed `wip: in-place simplifier` (2026-12-05) makes the
   peephole rebuild its lists only when it drops something, at all three callers and with the
   same change of answer. On its base, five runs alternating, it is within the noise, as the
   copy's cost says it must be. Whoever works on this commit settles it first - applied, or
   dropped - so that the two do not change one signature twice.

   *Landed (2026-12-08), step 13's second commit.* The hoisting runs once, and each of the
   other three runs again only when another moved since it last ran, or its own guard stopped
   it. `LinProgress` (`src/linear/Linear.kt`): `Unchanged`, `Settled` (it moved and settled on
   its own) and `Bounded` (the guard stopped it while it was still moving - not a fixed point,
   so it runs again, it alone). `linOptimizeBody` answers it (`src/optimizations/Optimize.kt`),
   and `LinSimplifier.run` through `LinSimplified` (`body`, `progress`). The two other callers
   read it as *again* (`emitMachine`, in its loop of at most eight rounds; the lowering's own
   loop), and changed in nothing else. *The stash:* `wip: in-place simplifier` was read, not
   applied and not dropped - it makes the peephole rebuild its lists only when it drops
   something, and replaces `LinSimplifier.run`'s answer by a `Bool`, which is the answer this
   commit changed. It is left to its owner, with this note: applied as it stands, it would not
   build, since three callers read `LinSimplified`. *Read, both release builds, alternating on
   one input:* the compiler's own roots - the loop 4,362 rounds over 1,949 bodies to 3,356, the
   most 3 to 2; hoisting 4,362 runs to 1,949, peephole 4,362 to 3,356, flattening 4,362 to
   3,271, optimizer 4,362 to 2,473; the finishing 2,229 to 2,247 ms to **1,858 to 1,871** (five
   pairs), the body's stages together 4,757 to 4,814 to 4,391 to 4,421; the stages in ms:
   hoisting 161 to 162 to 113 to 114, peephole 235 to 240 to 191, flattening 445 to 452 to
   411 to 422, optimizer 1,192 to 1,204 to 935 to 946. With every module - the loop 4,670
   rounds over 2,108 bodies to 3,597, the most 3; hoisting 4,670 to 2,108, peephole 4,670 to
   3,597, flattening 4,670 to 3,508, optimizer 4,670 to 2,645 - the finishing 2,340 to
   2,361 ms to **1,948 to 1,957** (three pairs), the stages in ms: hoisting 169 to 171 to 117
   to 120, peephole 245 to 248 to 197 to 200, flattening 464 to 465 to 430 to 434, optimizer
   1,257 to 1,274 to 990 to 996. The emission is byte-identical under the previous compiler and
   this one - the compiler's own roots 117,701 lines and with the walk 118,750, every module
   126,007 and 126,990 - and so is every golden; `uiKey` (`modules/minui/tree.kt`) still folds
   its `0 - 1` to `-1` under either. *Verified:* `./build.bat --release`, `bun tools/stress.js` - **198/198**, then
   **198/198 with the walk and the verifier on**.
3. **The optimizer's rounds run what moved (S-M).** Inside `linOptimizeBody` every round
   runs all eight passes, and about half of its rounds are there to confirm. A pass runs
   again only when a pass that writes what it reads has moved since it last ran - the rule
   of (2), one level down. It needs each pass's reads and writes written first (a table in
   `Optimize.kt`: which kinds of node a pass reads, and what it removes, renames or builds)
   and the same honesty about the guard. *Bound:* in the rounds after the first, five passes
   never find anything - `foldBranch`, `foldConst`, `foldLabels`, `deadStores`,
   `mergeLocals`, 65 µs of the 120 - about 2,200 rounds, so up to about 150 ms. The same
   table, read one level up, says which of the optimizer's changes the flattening has to see:
   it re-runs after 1,349 of them today and finds nothing in any of them - its 1,341 changes
   all fall in the first round - which is what the tree does, and not yet why. A pass that
   only renames (`mergeLocals`) is the candidate to spare it; a pass that moves a jump does
   not qualify by that number.

   *Probe and landed (2026-12-08), step 13's third commit.* The probe (throwaway instrumentation
   on the 13.2 compiler, restored after the reading) timed every pass in round 1 vs later rounds
   and recorded, per later-round run, the bitmask of passes that moved since it last ran: on the
   compiler's own roots round 2+ took **158 ms** of 1,094 ms finishing (14.4%, well past the 3%
   stop rule), and on every module **181 ms** of 1,173 ms (15.4%) - driven by `mergeLocals`
   moving last in round 1 (1,307/2,499 calls on compiler roots, 1,379/2,671 on all modules) and
   triggering a full round 2 of all eight passes with zero hits on `mergeLocals`-only bodies. The
   probe also exposed why `uiKey` (`modules/minui/tree.kt`) hits the 16-round guard:
   `foldExprsInList` (`FoldExprs.kt`) keeps one `FoldState` for the whole statement list and
   `foldExprsUnder` rebuilds a node only when `state.changed` moved across its visit - so after
   the first fold of a run the flag stays `true` and nothing visited later is rebuilt: the walk
   folds one statement's expressions a round, and a body with more folds than it has rounds
   (sixteen a call) reaches the guard. `uiKey` does, once; its second call settles, and its
   emission holds no `0 - 1` (kept byte-identical here, and candidate 4's to settle). *The rule:* `Optimize.kt` carries the reads/writes bitmask table for
   all eight passes (`EXPR`, `USE`, `DEF`, `JUMP`, `LABEL`, `STMT`, `RENAME`) and `linOptimizeBody`
   runs a pass again only when a pass that wrote what it reads moved since it last ran, returning
   `LinOptResult(progress, written)`. `MergeLocals.kt` records whether any dropped bare `VarDecl`
   stood after a non-declaration statement (`linMergeDroppedInBody`): drops confined to the
   leading declaration prefix write `RENAME` only (sparing `peephole`, `flattening`, `foldLabels`
   and `threadJumps`), while a drop later in the body also writes `STMT`. One level up,
   `linFinishForEmissionInner` wakes `peephole` on `JUMP | LABEL | STMT` and `flattening` on
   `JUMP | LABEL`. *Read, both release builds alternating on one input:* compiler roots (five
   pairs, 1,953 bodies) - finishing 1,813 to 1,858 ms to **1,557 to 1,582** (-14.8%, median
   -273 ms), optimizer 913 to 941 to **667 to 675** (-27.6%), flattening runs 3,279 to **2,576**
   (-703), peephole/rounds 3,364 to **3,291**, body stages together 4,284 to 4,409 to 4,046 to
   4,100 (-6.2%). With every module (three pairs, 2,112 bodies) - finishing 1,968 to 2,049 ms to
   **1,655 to 1,671** (-15.7%, median -310 ms), optimizer 999 to 1,017 to **717 to 720** (-29.1%),
   flattening runs 3,516 to **2,760**, rounds 3,605 to **3,519** (the most 3 to 2: under the
   old loop `uiKey` alone took a third round - its second call settles while moving, which woke
   the peephole and the flattening to confirm nothing; a trace of the 13.2 loop shows 538 bodies
   at two rounds and `uiKey` the only one at three). *Verified:* emission byte-identical
   under the 13.2 compiler and this one across all four configurations (compiler roots 117,925 and
   118,974 lines; every module 126,231 and 127,214 lines); `bun tools/stress.js` - **198/198**,
   then **198/198 with the walk and the verifier on**.
4. **The expression folds read before they rebuild (S-M).** `foldAll` and `foldConst` return
   every node they visit by value (`foldExprsUnder`, `src/optimizations/FoldExprs.kt`), so a
   body they cannot fold pays for a rebuild of every expression in it. A read-only walk over
   the same nodes, answering "there is something to fold", lets each rebuild only where it
   folds. *Bound:* the two are 53 µs of a round, about 250 ms of the optimizer's 580; what
   the read-only walk itself costs is the first number the commit's probe takes.

   *Probe and landed (2026-12-08), step 13's fourth commit.* *The rule:* each rule is two
   functions now - its condition, read without building (`foldGlobalFolds`, `foldArithValue`,
   `foldCompareResult`, `foldToStringFolds`, `foldConstReadFolds`), and the node it builds once
   the condition holds. `foldHasWork` (`FoldExprs.kt`) walks a statement through pointers asking
   the conditions, and `foldExprsInList` and `linFoldConstBody` send through `foldExprsUnder` -
   the walk that returns every node by value - only a statement with something to fold. The read
   answers exactly whether the walk would change something: a rule folds a node only for the
   literals that node already holds, and the walk is bottom-up, so a node that folds during the
   walk folds before it. *Read* (a throwaway instrumentation, restored after): on the compiler's
   own roots `foldAll` reads **179,949 statements in 43 to 45 ms and rebuilds 57 of them** (0 ms),
   and `foldConst` reads 179 statements and rebuilds 26; with every module 197,025 reads in 53 ms
   and 436 rebuilds in 2 ms, and `foldConst` 205 and 31. *Both release builds, seven pairs
   alternating on one input, 1,961 bodies* - the first two on the machine's slow cores, the last
   five on its fast ones: the optimizer 1,500 to 1,576 ms to 1,164 to 1,215 and 414 to 428 to
   **319 to 337** (-22%); the finishing 3,499 and 3,676 to 3,330 and 3,207, and 964 to 1,046 to
   869 to 905 (-9.6, -7.7, -6.1, -15.3 and -13.7% a pair, the median -9.6%); the hoisting, the
   peephole and the flattening within the noise; and no count moved (3,302 rounds, the most 2;
   the optimizer 2,487 runs and 1,329 moves). *Verified:* the emission byte-identical under the
   third commit's compiler and this one, the four configurations (118,145 and 119,194 lines;
   126,451 and 127,434); `bun tools/stress.js` - **198/198**, then **198/198 with the walk and
   the verifier on**.

   *Found while building it, and set aside:* the walk's one `FoldState` for a whole list (under
   the third commit's record) is the same latch `impl_specs/fold-math.md` learned to make fresh
   per child. With each statement's folds written back the tree is not byte-identical: a dozen
   places in the compiler's own emission move, 10 lines fewer, and every one is a fold the old
   order lost - `return -1;` where `_sm_expr5 = -1; return _sm_expr5;` stood, and
   `_sm_expr1 = value < -2147483647;` where `mergeLocals` had merged the temp into `digit`
   (`Str.toInt`) before its literal existed, which made the store one of two and hid it from
   `foldConst`. All of it is better code and none of it is this step's, whose gate is
   byte-identity: it is the commit named in the order above.
5. **The flattening collects jump names for a block it has to judge (S).** `flattenPass`
   (`src/linear/Simplify.kt`) fills `itemJumps` for every item of every list; only
   `linSpliceIsSafe` reads it, after it has found a declaration in the block. *Bound:* a
   fifth of the flattening by the call-tree profile - which flatters a function called
   459,000 times - so 50 ms at the most.

   *Probe (2026-12-09), and the candidate ends by the stop rule.* A throwaway instrumentation
   on the tree as the fourth commit and the fold fix left it: the whole collection costs **36
   to 46 ms** on the compiler's own roots - 383,704 items in 37,563 lists - and 46 ms with
   every module (403,294 items). That is 4% of the flattening and 1.2% of the finishing at the
   machine's slow reading (the finishing read 2,788 to 3,451 ms there), and a lazy collection
   would still need 102,303 of the items, 27% - so at most about 29 ms are to be had, about 12
   ms where the finishing reads 900 ms: under 1% of it, where the stop rule is 3%. Not built.
   (The probe's first reading said `0 ms`: its counter was a file-level variable written from a
   data class's member, which the compiler folded to its initial literal - the hole below.)

   *Found by (5)'s probe, and closed first (2026-12-09):* a file-level variable was folded to
   its initial literal at every read when only a class's *member function* wrote it, shadowed
   its name, or took it through a pointer parameter - the analysis that decides which names
   are constant (`FoldGlobals.kt`) walked a module's top-level functions alone. The probe's own
   counter read `0` where the source said `linProbeFlUs + ...`. Three shapes answered wrong on
   the compiler before the fix (`0` for `2`, `6` and `3` for `14` and `50`, `0` for `5`);
   `stress/statics-member` pins them, the walk covers the whole module now, and the compiler's
   own emission is byte-identical under the fix - its sources never hit the hole. The corpus is
   **199** (200 after the commit that follows the step).

*Stop rule:* (3) to (5) are candidates with bounds, and none of them was built. Each is one
commit whose first reading is its own probe; a probe that shows less than 3% of the
finishing (about 35 ms) ends its candidate, and it is recorded here as 6b was. The bounds
add up to about a third of the finishing; what each probe shows is the number to trust.

*Risk:* a fixed point that is not the old one. Two loops over the same stages can stop at
different fixed points, which is why byte-identity - and not "the tests pass" - is the gate,
on the tree in both configurations and on the corpus, for (2) and for (3) alike. The rule
assumes a stage answers the same on the same body; one that does not would defeat it without
a word, and the gate is what would catch it. *Found, and recorded rather than fixed:* the one
body that keeps the optimizer moving for sixteen rounds (`uiKey`, `modules/minui/tree.kt`,
which spells `0 - 1` for `-1` in its source) - by `Optimize.kt`'s own comment a bug, since
every pass only removes or renames. *Why*, found by the third commit's probe: no pass
oscillates - the fold walk rebuilds one statement's expressions a run (one `FoldState` for a
whole list, under the third commit's record), so the folds still left are what keep `foldAll`
answering "moved" until the guard; the body was settled and fully folded by its second call.
On the compiler's own roots no body reached it: the finishing takes two rounds at the most,
the lowering three (`--diagnostics time` and `lowering`). *Fixed after the step* (the commit
the order names): the walk answers for one visit, no body reaches the guard, and the folds the
latch lost to a merge are back - which is also why the fix was not the step's: it moves the
emission.

### 14. The static initializer goes through the IL (M)

Step 8's last part, as its "Sized" list has it: a file-level variable's initializer is
spelled from syntax (`emitStaticInit`, `src/codegen/CgEmitType.kt`, calls `expr` on it; there
is no IL), which keeps a by-name rule alive in the emitter - `ilCallSurface` is asked a
second time there, with the emitter's own tables, for a call that has no record
(`src/linear/CallSurface.kt`) - and an initializer gets none of the lowering a body gets: a
lambda in one is `unsupported: a lambda outside a closure construction`.

*Accept:* a file-level variable whose initializer builds a closure builds and answers what
its source says (a stress case; the previous compiler refuses it); the emitter asks
`ilCallSurface` in one place, the extraction's; and every initializer still runs before
`main`'s body - which is all the language promises: the relative order of two initializers is
not specified, and a program must not depend on it (`specs/statics.md`, "Initialization"), so
no case may. What the change must keep is "before `main`, in one order"; a case whose answer
needed a particular order would be pinning a bug.

*Default:* one body per translation unit, holding its file-level initializers as statements
in today's order, extracted and finished like any other, and spelled as the function the
startup calls where the inline initializers run now. The commit's first move is a count: the
file-level initializers of the tree and of the corpus, and how many hold a call, a
construction or a lambda. If initializers with no call in them are cheaper left as they are
spelled today, they stay, and what goes through the IL is the ones that need it - the count
decides.

*Risk:* the emission moves for every program with a file-level variable. Each golden that
moves is re-pinned after being read against its previous lines ("The order of work"). And
today's order of initialization is a property of the emitted C++ - the file's order, in one
amalgamation - with storage that starts empty (`specs/statics.md`). The language promises no
order between two initializers, so nothing may pin one; a case that answers differently after
the change was depending on it, and its reading says so.

*Landed (2026-12-09) - the count answered differently from the default's guess, and the pin
opened three holes behind the one the step named.*

*The first move, the count* (by text: a `val`/`var` at column 0, its initializer joined over
lines until its brackets balance): the compiler's own roots hold **97** file-level
initializers - 55 with a call or a construction, 38 literals, 4 other (a name, an enum
member, `nullptr`) - and the corpus **42** - 17, 17 and 8. *No initializer in either holds a
lambda.* The default guessed the ones with no call in them might be cheaper left as they are
spelled; the reading is the other way round. An initializer with no call in it is spelled
*identically* from the IL - a literal and a name read the same
(`ns1_title = __sm_stringTable[0];`) - so leaving it saves nothing; one with a call grows by
two lines and a copy, because a call's result stays a declared temporary (step 5). Leaving
*those* spelled from syntax would keep `expr` on them, and with it the second ask of
`ilCallSurface`, which is this step's own item. So all of them go through.

*The build.* `emitStaticInit` (`src/codegen/CgEmitType.kt`) makes each initializer the
statement `name = initializer` (`cgStaticInitStmt`) and gives each **file's** statements to
`cgStaticInitBody`: the stages `emitFunction` runs, in its order - the lowering, the type
pass, the finishing, `emitBodyAt` - on a declaration made for the body (no parameters, no
receiver, at the file's first initializer; the destructor's is the precedent), spelled in a
block of its own inside `simse_initStatics()`. *Corrected:* the default's "one body per
translation unit" is one body per file - a program is one translation unit, and a body's
file is what its report names. **The block is load-bearing.** A first cut spelled the
bodies into the function's own scope, and the compiler could not compile itself: each body
is extracted on its own and numbers its temporaries from the first, so `Bool _sm_base1` met
`List<Str> _sm_base1` (39 bodies on the tree). Today's order stands: the pass's 98 stores on
the tree are in the order they were.

*What moved, on the tree* (main's compiler against this one, the same sources, the
compiler's roots): 44 hunks, 144 lines out and 341 in. The pass: 100 to 282 lines - 39
blocks, 43 stores byte-identical, 55 through a declared temporary. And **15 functions an
initializer calls now take the out-parameter ABI** (`void ns10_makeReservedWords(List<Str>*
_sm_out)`; `makeIlSignatures`, `linFinishCounters`, `foldAllRules` among them):
`collectSretFns` kept every name an initializer mentions by value because the by-name
spelling could not spell the other, and the marking is gone with the path. No corpus golden
moved for it.

*The pin, and the holes behind it.* `stress/statics-init` - a lambda, a union class's
construction, a call, a data class's construction and a literal as initializers - is refused
by the previous compiler at the lambda, `unsupported: a lambda outside a closure
construction`, and with that gone at the union, `unsupported: construct a union class in a
'var'/'val' declaration`. Behind the first refusal, three holes no program could reach
before:

1. *A lambda written into a static had no type to convert into.* The report was
   `the lambda parameter 'n' has no type` - readable, and wrong: the variable's declared
   type is a callable type. `assign`'s static arm now hands the lambda the static's declared
   type (`staticTypeNode`, the facts' table), as a local's arm hands the slot's, and the
   closure converts at the store. The same arm serves `handler = (n) -> n + 40` in a
   function's body, which had the hole too.
2. *A call through a callable static was spelled by bare name.* `handler(2)` in a body
   emitted `handler(2)` unqualified and C++ refused it (`C3861`) - on main too, wherever a
   static was declared with a callable type. The extraction reads the value into a slot and
   calls through it (`ilCalleeIsCallableStatic`), the shape a captured callable takes.
3. *The ABI*, above.

*What is gone:* `Emitter.callSurfaceFromSyntax` and `Emitter.callSurface` - the rule is
asked in the extraction alone, and a probe that reported every call reaching `expr` without
a record found no member call left to ask it, in the corpus or in the tree, either walk;
`listLiteralText` and `listLiteralType`, part 6's spelling of a list literal from syntax
(the extraction's `Pack` spells it now); `sretMarkAllNames`. *Found, and left:* `expr` still
spells by name the call nodes *the emitter builds itself* for a spelling - 1,489 on the
compiler's roots (`List`, `Dictionary` and `Array` constructions, 1,322 of them; the
`Res`/`Opt` arm builders, 161) and 1,652 with every module. They are step 8's
"constructions" bullet: lookups with no overload to choose. And a member read through a name
that is no type is spelled as it stands (`SmValueTypes.Radius` in a program whose union
class is `Shape` reaches C++ and fails there) - the case's first draft said so.

*Goldens:* six moved - `borrow-provenance`, `escape-params`, `global-ptr-list`,
`minui-layout`, `pure-function`, `statics-member` - and every line of them is one of two
shapes, the block or a call's temporary; `minui-layout`'s 41 are literals inside three
blocks. The new case's golden is the forty-fifth.

*Time:* nine alternating pairs on a machine in use - wall medians 13,224 against 13,095 ms;
the last pair's body stages 8,858 against 8,979 ms together, over 1,960 against 1,999
bodies, the 39 init bodies being the difference - and the emission's `initializers` step
reads 5 to 13 ms.

*Verified:* `bun tools/stress.js` - **201/201**, then **201/201 with the walk and the
verifier on**. The bootstrap is 118,193 lines.

## Decisions

The first draft left three decisions to the language's author, as "not the compiler's
alone". They are taken here by default (2026-11-27), each the way that breaks nothing and
keeps the measurement as the judge; the reasoning stays with each, so a different choice
can see what it trades.

- **`advance()` and `current` stay, and the step folds anyway.** Retiring the pair would
  break every program that steps a machine by hand (`stress/machines` does), and it would
  cost more than a migration: `toPtrs` yields the *place* of the source's `current` by
  choice (`impl_specs/for.md`), which a contract that hands out values cannot give - one
  more copy per element. The gain the retirement was for - a field store and a copy off
  every element of every loop - does not need it. The step takes the `out` parameter
  itself and `advance()` becomes the wrapper (step 6b): nothing breaks, and `current`
  stays a field for the hand-stepped surface. `specs/functions.md` says "advanced once per
  iteration" and names no method; it gains the contract's text - `tryAdvance` as the one
  method every loop steps through, the pair as what a program may still call by hand -
  with the step that changes it. The fold is kept only if the bench rows move.
- **`&place` is the out argument, for every callee, by signature.** An argument spelled
  `&x` and bound to a `*P` parameter where `x: P` is `x`'s address; every other `&x` stays
  what `specs/memory-model.md` says, a box of a copy. This is what `m.tryAdvance(&slot)`
  already means, today only because two sites match the name. The spec's own row - "a `*T`
  parameter takes a `T` argument's address" - covers a value-typed slot on its own, but for
  a pointer-typed one it is ambiguous against the same-shape row wherever the parameter's
  pointee is a bare type parameter, which is exactly the machine contract's; and every
  authored call site, the `for` template and the docs already write `&slot`. So no program
  is rewritten and the hole closes for any slot type. One row joins "Handles at a call",
  and the IL spells it `Addr` (step 3).
- **Type errors become errors as soon as they are clean.** Step 1 is report-only for one
  commit; the next turns it on (step 1b). When it turns on, a program that compiled
  yesterday may stop. That is the right outcome for a static language and still a release
  note.

## What this plan does not do

It does not rewrite the form, add a second one, or port the sixteen statement-level passes
to ops. The statement level keeps what it has; new optimizations go on the ops, and a
statement-level pass is retired when an op-level one makes it redundant, measured. It does
not touch the bootstrap chain's rule: every step is green in the loop, on the default path,
before it is committed.

## Re-taking the measurements

All on the compiler's own tree, from the repository root:

```sh
./simse.exe --root src --root modules -o build/self.cpp --showLinearRepresentation 2> build/self.txt
grep -cE '^[[:space:]]*auto[[:space:]]+[A-Za-z_]' build/self.cpp     # 0
grep -c 'var [A-Za-z_0-9]*: ?' build/self.txt                         # 0
./simse.exe --root src --root modules -o build/x.cpp --diagnostics sema 2> build/trace.txt
./simse.exe --root src --root modules -o build/x.cpp --showBorrow     2> build/borrow.txt
```

- **Names** (section 1): grep `(calleeText|calleeName|memberText|methodName|fnName|nameText|
  recvName|baseName) *== *"..."`
  over `src/sema`, `src/codegen` and `src/linear`.
- **Rule-sets** (section 2): for each typing function, the distinct `AstNodeCategory.Expr*`
  kinds its body mentions.
- **The out-slot scan** (section 3): walk each body's ops in order, classifying operands by
  the signature table's roles - the first `Var` is a write, every other slot operand a read,
  a `Declare` is storage only - and report a read of a slot not yet written. Group by the
  method operand of the call that first took the slot.
- **Single-use temporaries** (section 5): per body, the slots of kind `Temp` or `Expression`
  with exactly one write and one read.
- **Diagnostics** (section 6): thirteen small programs with one mistake each; the five that
  transpile cleanly are the finding.
- **A compile-time change**: not by the wall time of one build per side. Two layouts of
  the same source read 3,961 and 3,949 ms, and 4,079 and 3,918 (2026-12-05; two functions
  moved within one file, the same code), so a few per cent is placement, not work. Time
  the stages instead - `--diagnostics time` prints the compile's stages, the emission's
  steps and a body's stages (the lowering, the inference and the finishing on the syntax,
  then the extraction, the concat fusion, the reference promotion, the pure-call reuse
  and the spelling) - with both compilers on one input,
  alternating runs; for a compiler from before the topic existed, the same timers patched
  in. Their ratios hold where the machine is
  loaded; means do not - a local model server doubles every number.
- **Equivalence of a rewrite**: the same tree transpiled by two compilers, the decision
  traces compared as sets per file and reason - **with `--for-walk`**, and with the walk's
  own cases in mind - and the bench rows interleaved, both compilers, at the harness's flags
  (`bench/run.js` names them; its Simse rows alone are what a compiler change can move).
- **A behavior check across the effort** (2026-12-05, after the correctness review): every
  corpus case transpiled, compiled and run by two compilers - the published bootstrap of
  the day before the plan (`03abdb0`, built with `bun build.js --fast --cpp <file> --exe
  <exe>`) and the tree's - and the two answers compared, by a throwaway script that
  classifies each difference (a rejection by both, a C++ failure, a run; then the stdout
  and the exit). 184 cases, twice - the default configuration and `--for-walk`: 113 and 112
  run identically under both. Of the 71 and 72 that differ, 50 are rejected by both with
  the same report, and the rest all move one way: three cases the old compiler miscompiled
  on cases written after it (`for-walk`, `ranges` under the walk, `yield-span`), six it
  could not compile or transpile (`enum-toint`, `global-ptr-list`, `statics-list`,
  `for-string-literal`, `short-circuit-value`, `yield-for`), seven type mistakes that
  reached C++ and are the compiler's own reports now, and six reports that moved to their
  statement. No case that ran before fails now, and nothing accepted before is rejected
  now. It checks the corpus and nothing else: 184 small programs, each with an expectation
  computed by hand.
- **The finishing's loop** (step 13). Once its first commit is in, `--diagnostics time`
  prints it: the rounds, each stage's runs and changes, the stages in milliseconds. Until
  then it is a throwaway instrumentation, patched into the sources and restored after the
  reading - timers and counters around each stage of `linFinishForEmissionInner` and around
  each pass of `linOptimizeBody`, built as a release compiler under another name (`bun
  build.js --release --quiet --exe <x.exe> --out <x.cpp>`), read on `--root src --root
  modules --diagnostics time`, three runs of each compiler at the least, alternating on one
  input. Both compilers are release builds and neither carries instrumentation of its own: a
  baseline with a timer on every pass read 15% where two release builds read 15 to 18%, and
  a fast build against a release one read 18%.
- **A schedule is byte-identical:** the same tree transpiled by the previous compiler and by
  the new one, `cmp` on the two files, with `--for-walk` as well as without; then the corpus
  under the new compiler twice (`bun tools/stress.js --simse <x.exe> --quiet`, and again
  with `--compiler-arg --for-walk --compiler-arg --verify-il --work-sub <name>
  --no-emission-golden`). A difference is read line by line before anything else is
  believed: the one step 13's first schedule left was a constant the optimizer folds on a
  round past its guard.

