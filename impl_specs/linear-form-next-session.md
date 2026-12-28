# The linear form: what is left, and how to work here

Written 2026-12-22, at the end of the session that closed this plan's order of work: the flip
first - the walk on by default - then every found item of the record this replaces, and two found
on the way. The design, the decisions and every commit's record are in `linear-form-plan.md`; the
walk's own record, and the span binding's on the form, are in `for-walk.md`. This file says where
the work stands, what is left, and how a step is worked in this tree.

Read this file first, then "The order of work" of `linear-form-plan.md`, then the last section of
`for-walk.md` ("The flip: the walk is on by default"), then `ai/contributing.md` for the rules.

From 2026-12-26 read "The next session" below before any of that: it is the owner's priority,
and it is deletion.

## The next session (2026-12-26): the old code that is not the form's goes

The owner set the priority after the form was finished and two fold rules were added: *add
reasonable replacements, not one-to-one optimizations; the most important thing is to be able
to remove the old code that is not IL based.* So the fold rules stop here (the third is parked
below, as a patch), and what a session owes is deletion: each step takes a stage that still
runs on statements or on syntax nodes out, puts a reasonable replacement on the form, and is
held to *behaviour* - never to the emission.

**What a body goes through today.** The parser's statements go through
`linLowerForEmission` (`src/linear/Linear.kt`) - rounds of `linLowerBody` (control flow to
labels), `linSimplifyBody` (`Simplify.kt`, a peephole over statements) and
`linExtractExpressions` (`ExpressionLowering.kt`, every expression deeper than one operation
bound to a `_sm_expr<n>` temporary), names analysed by `SimplifyNames.kt`, then the block
folding and the rounds again - then `semInferTypes` over the *statements*
(`src/sema/TypeInfer.kt`), then `linFinishForEmission` (the slot hoisting and a rename).
Only then does `ilExtractUnit` read them; the form's passes run (`emitBodyAt`,
`src/codegen/IlMachine.kt`); and the spelling *rebuilds syntax nodes* from the ops
(`IlSlot.kt`, `IlEmit.kt`, `IlConcat.kt`: 21 calls of the old expression printer,
`this.expr`). Six callers run that trio of statement stages: `CgEmitFn.kt` (a function, a
lambda, a closure body), `CgEmitType.kt:172`, `CgTask.kt:422`, `IlMachine.kt:125`. And a
yielding or suspending body is a machine before any of that: `Yield.kt` and `Task.kt`
rewrite its statements - the form has no yield or suspend op (its 37 kinds end at `Addr` and
`SpanOf`). *Since step 1* ("Step 1's record" below) a body the parser wrote skips the trio:
`ilLowerUnit` lowers it to the ops directly, and only a machine's bodies - and a lambda
inside one - still go through the stages above. *Since step 2* ("Step 2's record" below)
the spelling rebuilds none of it: a value printer reads the ops (`src/codegen/IlPrint.kt`),
and the node builders, the old expression printers and the emitter's bridge to the type
oracle are gone. *Since step 3* ("Step 3's slice-3 record" below) the stages and the machines'
statement rewrites are gone too: every body is lowered by `ilLowerUnit` - with a kit for a
machine (`LinearFormMachine.kt`) or a task (`LinearFormTask.kt`) - and the instance is made
from the ops (`MachineIl.kt`).

**Where the old code is**, by what it costs to replace it, smallest first:

| still on statements or on nodes | lines | the replacement, on the form |
| --- | --- | --- |
| the statement lowering: `Linear.kt` 494, `Simplify.kt` 405, `SimplifyNames.kt` 602, `ExpressionLowering.kt` 470; `impl_specs/linear-lowering.md` 593; `--diagnostics lowering` | 1,971 + 593 | the extractor lowers a body from the syntax straight to ops, in one pass; the form's own jump cleanup (`JumpsIl.kt`), constants (`ConstIl.kt`), dead stores and the local merge do what the peephole and the hoisting did. **Done (steps 1 and 3)** |
| the type pass over statements (`semInferTypes`, at the six callers) | its statement walk | the lowerer types the slots it makes - the extractor already keeps a body's types (`IlBody.types`). **Done (step 3)** |
| the spelling through rebuilt nodes, and the old expression printers it calls: `CgExpr.kt` 435, `CgCall.kt` 968, `CgResolve.kt` 602 | 2,000 and the node rebuilding | the ops spelled to C++ directly: a value printer over slots, literals and ops, a call spelled from its record. **Done (step 2)** |
| yield and suspend as statement rewrites: `Yield.kt` 1,522, `Task.kt` 1,482, the statement side of `CgTask.kt` 944 | 3,000 | a `Yield` op on the form, and the machine made from the ops after the lowering - a slot live across a yield becomes a field, the dispatcher is labels - as the for-walk's rewrite already works (`ForWalkRewrite.kt`). **Done (step 3, slices 1 and 2)** |
| `ConstGlobals.kt`'s walk of the syntax for a constant global | 263 | `SetStatic`, `GetStaticAddr` and the callee records say who writes or takes a global |

The front end stays what it is - the parser, the sema's names and checks, the emission of
types (`CgEmitType.kt`), reachability, protocols, the string table, resources: none of it is
a stage the form replaces.

**What "a reasonable replacement" means here.** Held to behaviour: every corpus case's
stdout, `--verify-il` on both corpus passes, the self-compile under the verifier, the fixed
point. Not held to the emission: the goldens will move by thousands of lines at each step,
and may grow between steps - read them by classification (`goldclass2.py`: a declaration
that loses `_sm_` names, a line rebuilt from the lost ones, a part of a line given a new
name; anything else by eye), then re-pin, and do not chase the bytes back. Do not recreate a
stage's rounds or its fixed point where one pass and the form's passes will do, nor carry its
diagnostics or its doc: `linear-lowering.md` goes with the lowering (what in it is still true
of the form moves to `linear-il.md`). The bench is asked once at the end of a step, pinned
(`pinab.mjs`), and a row is asked again with forty runs before it is believed.

**The order.** A step starts with a reading - a count, a probe, written down here before
anything is built - and proceeds in slices, each deleting something, one validated commit
each (`ai/contributing.md`; then `bash build/flip/integrate.sh`).

*Step 1 - a body goes from the syntax to the ops directly.* The gate: everything after it
gets easier, and it is a third of the compile: the finishing of the lowered syntax alone
(`linFinishForEmission`) is 1.33 s of a 4 s self-transpile, more than the whole IL after it
(0.85 s - `ai/status.md`, under `--diagnostics time`). The reading: what `Linear.kt` lowers besides the obvious (`&&` and `||` as
control flow, the forms of `for`, pattern arms); which `_sm_expr<n>` temporaries the
extractor keys on by name (`IlVarKind.Expression`) and what it does with them; what
`linFinishForEmission` gives that the emitter's `Declare` ops do not (the scope a jump
crosses, `IlCrossing`; the reserved names); what `semInferTypes` leaves in `inferred` that
the emitter reads (a slot that holds a machine). Then the lowerer: a visitor beside
`LinearFormStmt.kt` taking the parser's statements - structured control flow to labels as
`Linear.kt` does it, an expression deeper than one op to a slot as `ExpressionLowering.kt`
does it, both writing ops, once, no rounds. The extractor refuses `StmtIf`, `StmtWhile`,
`StmtBreak` and `StmtContinue` today (`LinearFormStmt.kt:191`): those four arms are the
work. The cheapest way in is a flag that lowers the old way and the new and dumps both
(`--showLinearRepresentation`), compared body by body over the corpus until the differences
left are ones the form's passes take out; then the flag flips; then the old trio and its doc
are deleted at the six callers. The machines (`Yield.kt`, `Task.kt`) still hand over
statements in the label form, which the lowerer reads as it does today.

*Step 2 - the spelling writes the ops.* A value printer (a slot's name, a literal, a member,
an index, an address, a dereference, a `BinaryOp` with its parentheses by precedence, a call
from its `IlMethod` record - receiver, `places`, symbol, package), then statement by
statement, in slices by op family, each slice deleting the `il*Node` builder it replaces in
`IlSlot.kt` and `IlEmit.kt`. The fold decisions stay - they are the form's - but are asked
while a value is printed. `IlConcat.kt`'s fusion stays (it is the form's) and calls the
printer. Last: `ilFoldTypeAgrees` answered from the slots' types on the form instead of
`inferType` over rebuilt nodes, which is the plan's step 7.

*Step 3 - the machines from the ops.* A `Yield` op (and suspend's) on the form, the resume
point the label after it; after the lowering a pass makes the machine: the slots live across
one become fields, the entry a dispatcher, each one `branch = n; return`. The planning
stage's dry run and `tryAdvance` (`IlMachine.kt`) stay. This is the for-walk's size: a plan
of its own, written once step 1 has landed, with the reading first - which locals `Yield.kt`
and `Task.kt` make fields and why, what `yldStampClosures` does.

*Step 4 - what the reading finds still on statements, or still decided by name*:
`ConstGlobals.kt`, the `lowering` diagnostics, `tools/_foldscan.mjs`. Owed here as well, each
on its own measure: the spelling's lookups by name, which step 2 kept so the emission would
not move (`findFunction`, `nativeSymbols`, `functionPackage`, `dataClassNames`,
`findReceiverFnByName`, `nativeExtensions`, `staticCallSymbol`; the records carry `declAt`,
`nativeAt`, `argTypes` and `valueType` for that); and, wherever it is met first, the span
write step 2 found open (an element with `operator get` and no `operator set`: the write is
spelled through the pointer, and the refusal the other path makes is skipped - `IlEmit.kt`,
the `SetIndex` arm).

**Parked, with its measure - not owed.** The third fold rule: an address folds across calls,
and a handle a callee writes *through* is read. It is a patch against `IlSlot.kt` at
`5df0897`, `build/pack/j/rule3_address.patch` (252 lines), built and measured, not validated:
the typed temporaries inlined 16,211 to 19,008 over the compiler's tree, the compiler's own
C++ 128,006 to 124,499 lines, 22 goldens move and their 218 hunks are all classified
(`build/pack/j/emit`); no corpus run, no bench. To take it: `git apply`, build, `emitcmp.py`,
`goldclass2.py`, pin, the two corpus passes, `pinab.mjs`, the loop - half an hour. Or leave it.

**Taken (2026-12-28), as the fold rules' third.** With the owner's deletion priority complete
(step 6 closed the list), the ranked count puts this rule first of what the fold declines:
1,174 an address with a call between it and its read, 403 the address of a field, 78 of a
static - an address does not change across a call, where a load does. The reading on this
tree: the patch applies cleanly at `b621e85` (the fold machinery in `IlSlot.kt` is the
patch's base near verbatim, and every helper it names still stands - `ilMethodOf`,
`ilReuseArgBase`, `ilWritesHas`, `ilOperandIsOut`), so it lands as written, then is held to
the full game: the corpus both passes, every moved golden read, the self-compile under the
verifier, the fixed point, and a pinned bench row before the numbers are believed.

- *What the rule is.* A temporary whose single definition is an invariant address -
  a slot's (`Addr`), a static's (`GetStaticAddr`), a field's whose base is a named pointer
  no call can write or a folded invariant address in turn - inlines at its read over
  anything that runs, refused only where something between writes a pointer the address
  reads (`ilOpWritesAny` over `ilAddressReads`). A handle the callee takes to write
  *through* (`Out` beside no `places` position) is a read of its value: the pointer hands
  on, and the fold is still true. Asked in definition order, so an address folded here is
  known to the field address defined over it.
- *The counters* (the compiler's own roots, `--diagnostics il`, before -> after): the typed
  temporaries inlined 15,478 -> 17,897 (+2,419). The address refusals go: `between: a Call,
  from a Addr` 478 -> 0, `a CallVoid, from a Addr` 257 -> 0, `from a FieldAddr` 207 -> 60
  and 159 -> 0, `from a Deref` 437 -> 91 and 328 -> 0, `from a GetStaticAddr` 46 and 24 ->
  0; `between: a Call, from a Call` 212 -> 118. What remains is the rule's own: a field
  address whose base's address is taken (60), a dereference whose pointer a call may
  rewrite (91).
- *The emission.* The compiler's own C++ 123,772 -> 120,483 lines by the two compilers on
  the same tree (5,389 deletions, 2,100 insertions). The corpus: 116 identical, 43 moved -
  every one smaller (gzip -23, minui-dispatch -117, zip -23, minesweeper -22, sockets -31) -
  83 refused by both. The shape is one: a typed pointer temporary inlined at its read, its
  declaration gone with it (`_sm_expr12 = &b; ns1_bump(_sm_expr12)` is `ns1_bump(&b)`).
  Eighteen goldens re-pinned, read before they were pinned.
- *The bench* (`pinab.mjs`, mask `0x2`): twelve interleaved runs over the seven rows - mins
  -4.4% to +3%, medians -8% to +12%, the maxes wide. The four that read as moved asked
  again with forty: `sum` 11.0 -> 10.8 min, `push` 11.2 -> 10.9, `sexp` 201.2 -> 200.3,
  `interp` 6.8 -> 7.2 (+6% on a 7 ms row) - within the rows' own swing, nothing believed.
- *Held to behaviour.* Corpus 242/242 under `--verify-il` with the goldens on, and 242/242
  with `--no-for-walk --verify-il`; the self-compile under `--verify-il` is clean (no
  stderr bytes), and the fixed point holds at 120,483 lines (4,070,938 bytes), from
  123,478 lines (4,180,545 bytes).

**First moves of the session.** `cd C:\code\simse-linear-form && git status --short` must
print nothing; `./build.bat --release`; the compiler's own emission must `cmp` equal with
the published bootstrap (128,006 lines, `builds/simse_bootstrap.cpp`). Then step 1's reading,
its counts written under this heading.

**Step 1's reading (2026-12-26).** The first moves held: the worktree clean, the release
build green, the emission `cmp`-equal with the published file. What was read:

- *What the trio costs, today, on this machine* (`--diagnostics time`, the compiler's own
  roots, once): a body's stages are lowering 622 ms, type inference 104, finishing 360
  (hoisting 71, peephole 97, flattening 59), extraction 538, the optimizer 169, the fusion
  20, the promotion 11, the reuse 28, the spelling 631 - the body pass 2,486, the compile
  3,871. So the trio is 1,086 ms, 28% of the compile and 44% of the body pass. The
  lowering's rounds: 6,055 over 2,141 bodies, 1,913 of them after the block folding; the
  finishing's loop, 3,609 rounds.
- *What `Linear.kt` lowers besides the obvious.* `for` and `when` never reach it (desugared
  at parse); it lowers `if` to a branch to the then-label and a jump to the else-label,
  `while` to a condition label and an exit label, `break`/`continue` to jumps. A condition
  that is `&&`/`||`/`!` over leaves holding no short-circuit of their own
  (`isDecomposable`) is one jump per leaf; any other is one jump on the operator. A
  short-circuit in a *value* is the expression lowering's (`lowerShortCircuit`): one slot
  per chain, a guard jump after every operand but the last. A region is wrapped in a block
  when it declares a variable at its own level - the one thing C++ forces, and the
  emitter's `IlCrossing` answers it from a `Declare` op alone.
- *What the extractor keys on by name.* One site: `linIsSlotName` (`_sm_expr<n>`) makes a
  slot `IlVarKind.Expression` (`LinearFormStmt.kt:53`). The kind is read four times: the
  typed fold takes `Temp` and `Expression` alike; `ilFolded` folds an `Expression` slot
  only on that answer, an untyped `Temp` as an untyped temporary; the local merge shares
  `Local` and `Expression` declarations and never a `Temp`'s; `ilSpanDeclareAt` places a
  binding's declaration ahead of the first hoisted `Expression` declare from the loop's
  line on. `Yield.kt` and `Task.kt` key on the prefix in six more places (step 3's).
- *What the finishing gives.* The rename's spelling, `_sm_<name>_<n>`, is a contract: the
  span binding decodes it to the name the program wrote (`ilSpanSourceName`). Then
  `linMergeForElements` (a `for`'s `val x = _sm_item<n>` becomes the slot itself), and the
  hoisting - a declaration whose type is spellable and that is not `InitByValue` is
  `Declare` at the top and an assignment where it stood; any other keeps its initializer.
  The peephole is on the form (`JumpsIl.kt`).
- *What the type pass leaves that is read.* `inferred` becomes `IlBody.inferredTypes`,
  which seeds the emitter's frame by name (`ilSeedFrameTypes`): a `..T` machine slot, which
  a declaration cannot spell, and which `PromoteRefs.kt:307` writes and
  `ForWalkRewrite.kt:504` reads. On the statements it does four things more: the `_sm_ctor`
  fallback (`return (e)` is three statements from the parser, collapsed to `return e` when
  the type declares no `initByValue`, `markCtorFallback`); the destructuring bind's fan-out
  (one typed declaration per binder, the fields' types as written); the `for` template's
  out slot typed by its machine's element (`ForTemplate = "slot"`); and the `InitByValue`
  mark, on `var x = T(a)` and on a `union class`'s explicit-typed form.
- *The lowerer's shape, from that.* The extractor's `operandOf`/`into` already read an
  expression of any depth by making a typed slot for what is not one operation, so the
  lowerer is the four structured arms in `statement()` (labels, as `Linear.kt` numbers
  them), the scope stack a name resolves through (`varIndex`, and the oracle's frame rebuilt
  from it), the declarations typed and placed as the type pass and the hoisting placed them,
  and the three statement shapes above (the `_sm_ctor` block, a destructuring, a `for`'s
  element binding) recognized before they lower. No rename over the tree: a name that would
  collide in the frame - a reserved one, or one a slot already has - is spelled
  `_sm_<name>_<n>` in the frame only. The machines (`IlMachine.kt:125`, `CgTask.kt:422`)
  keep the trio until step 3: `Yield.kt` and `Task.kt` read the label form.
- *Found on the way, a miscompile:* a local read **after its block ended**, where a
  file-level name answers for it. The checker accepts the program (`moduleAnswers`), the
  rename gives the block's local the plain name, and the flat frame hands the later read to
  that local - stale, or never written: `32762` for `10`, `2` for `10`, `local` for
  `static` (`build/direct/p1`; the case `local-after-block`, held in `build/flip/hold/`
  until the lowerer lands). A scope-aware lowerer answers it by construction.

**Step 1's record (2026-12-26).** Landed: *a body goes from the syntax to the ops*. The
lowerer is `ilLowerUnit` (`src/linear/LinearFormLower.kt`), and the four plain-body callers
enter by it (`emitSyntaxAt`, `src/codegen/IlMachine.kt`): a function (`emitFunction`), its
fresh-handle twin, a destructor (`emitUninit`), a file's initializers (`cgStaticInitBody`),
and a lambda's body inside any of them (`lambdaOf`). The trio stays for the two machine
callers (`IlMachine.kt:125`, `CgTask.kt:422`) and for a lambda in the label form
(`ilLambdaLower`) until step 3, so `linear-lowering.md` stays too, re-scoped to that path.
The design is in `impl_specs/linear-il.md`, "Lowering from the syntax".

- *What it is.* A stack of scopes (a source name to its slot), and `varIndex` answering
  through it; a frame name that is the program's own unless the frame cannot hold it - a
  reserved name, a parameter, an earlier slot, a use that stood for a file-level name before
  the declaration, a declaration of an enclosing list, the declaration's own initializer -
  and then `_sm_<name>_<n>`, the spelling the old rename made and the span binding reads
  (`ilSpanSourceName`). A name met free *after* a local of it renames that local
  (`noteFreeName`). The receiver is held by slot (`selfSlot`: a local the program calls
  `self` shadows the name), a capture is read through the closure's field only where no
  scope binds the name, and the frame the type rules read is rebuilt from the scopes, by
  the source names, plus the compiler-named slots by their frame names (`frameTypes`). A
  declaration is typed as it is made and placed as the hoisting placed it: a spellable type
  is `Declare` at the top and an assignment where it stood, any other an `auto` in place.
  `if`, `while`, `break` and `continue` are labels and jumps as `Linear.kt` numbered them,
  a condition decomposes into one jump per leaf, and a value's `&&`/`||` is the jump shape
  (`lowerShortCircuit`). The three statement shapes the parser makes are recognized before
  they lower: a parenthesized `return`'s construction block, a destructuring bind, and a
  `for`'s element binding, which is the machine's out slot itself.
- *Held to behaviour.* The corpus 237/237 on both passes under `--verify-il`, the goldens
  compared; the self-compile under the verifier clean; the fixed point at stage 2 = stage 3,
  128,094 lines (128,006 before: the lowerer is added, and the trio's code stays).
- *The numbers* (release, both compilers in one sitting, three runs apiece; the first pair
  quoted). The emission 3,149 → 2,348 ms, its bodies 3,018 → 2,209. A body's stages: the
  trio 1,203 → 2 ms - it runs on the 19 machine bodies alone now (57 lowering rounds over
  them, where 6,055 ran over 2,141) - against the lowering from the syntax, timed under
  `extraction`, 614 → 1,013: it now types every declaration it makes and resolves every
  name through the scopes. The passes after it are as they were (the optimizer 188 → 207,
  the spelling 691 → 701). The whole transpile 4.38 → 3.58 s by the wall.
- *The bench.* Every benchmark's output agrees between the two compilers. Pinned
  (`pinab.mjs`, mask `0x2`, twelve interleaved runs): mins -5.7% to +6.2%, their sum +0.3%;
  medians -13.7% to +7.8%. Six rows again with forty runs on an idle machine - `sum` +2.5%
  and +3%, `push` +0.5% and -2%, `scene` -0.6% and -2%, `sexp` +0.9% and -2%, `respond`
  +0.6% and +1.5%, `graph` -9% and +1% (min and median). `graph` read +21% and +8% in a
  forty-run taken with other work running beside it: the row's own swing, the same binaries.
- *The goldens.* Fifty of the 54 re-pinned, from the stage-1 emission (what the commit loop
  compares: the new sources transpiled by the compiler that was there), and read first by
  classification (`build/direct/goldnorm2.py`, `goldnorm4.py`, `goldeffects.py`: per
  function, the ordered calls, stores and returns). What moved, by family: a branch's
  position and label numbers (a `then` reached by its own label, the `goto` after it kept
  - a branch keeps the condition it was given, `linear-lowering.md`); a temporary's family
  and number; the local merge sharing a source local's slot with one; a call folded into
  its consumer, or a temporary's assignment placed where it is read; declarations grouped
  by type and ordered by first use; a list built by appending each element as it is made.
  Twenty-five functions have their calls in another textual order; each was read: the same
  calls on the same values (the `startsWith` family, `minui-layout`'s paint calls), a
  destructor's `toString` fused into its concatenation (`uninit`), a box elided where the
  promotion now sees the slot (`span-shapes`), two list literals stored where they are
  first used (`span-shapes`' task).
- *Three cases added.* `local-after-block` - the miscompile above, which main's compiler
  still makes (`local` where `static` is due) and the lowerer closes by construction;
  `local-shadows-parameter` (`var out: Str` in a function of an `out: *Str`: while the
  local is in scope every `out` is the local's, and the buffer handed in prints `keep`);
  `local-named-self` (a local `self` beside the receiver's and a file-level `self`: each
  answers where it stands).
- *Found and closed on the way*, each latent in the tree before and met by a scope-aware
  lowering or a new slot numbering: the type rules refused a one-element list literal its
  type (`listOf(1)` at a `*List<T>` parameter, and the callee took no address:
  `for-walk-callee`); a call's method record read as a slot by two passes when its index
  equalled a slot's number (`ilReadsByValue`, `ilForOperandOf`: `protocols`' `n.toString()`
  stayed a call); the constants pass folding a literal into the argument of a call no table
  placed, which the emitter may borrow (`IlMethod.unplaced`: `task-spawn-copy`); a
  destructor's record handing the type rules the class's *emitted* name as the receiver's
  type (`uninit`: the concatenation unfused); a `for`'s element binding lowered as a second
  declaration of its variable, a copy every iteration (`isElementBinding` read the merge at
  the body's level instead of the enclosing list's); a report inside a folded expression
  naming the reading op's line instead of the expression's own (`ilSlotNode`: the folded op
  carries its position).
- *Tried and put back.* A jump cleanup rule inverting a conditional jump over a `goto`
  (`if (c) goto A; goto B; A:;` to `if (!(c)) goto B;`): one jump fewer, 14,800 lines fewer
  in the compiler's own C++, and goldens re-pinned for it - until `linear-lowering.md` was
  read for the re-scoping and said the fold was removed on purpose (the emitted text tested
  the negation of what the program wrote). It is out again, the goldens with it. The shape
  stays, and that is the decision.
- *The owner's word after it (2026-12-27):* the point of the IL is a compiler that is
  simpler to change and to optimize, and a switch is for making the executed code faster -
  a slower alternative behind one goes. Gone: the unfused concatenation (`--no-concat` only
  skipped the fusion pass, and the path it kept could not build `Str + Char`) and the
  `when`-lowering's three experiment switches. Kept, by the same word: the `--show*` flags -
  they show, they choose no slower path - and the escape hatches around a proof
  (`--no-borrow`, `--no-escape`, `--no-for-walk`, `--no-check-types`), each the way to tell a
  wrong analysis from a wrong program. And: push at a milestone that works.
- *Taken on that word, the same day:* the unfused concatenation (`1046eb1`), the `when`-lowering's
  three experiment switches (`961da62`), and nine functions nothing calls (`3a67855`).

**Step 2's reading (2026-12-27).** *What the spelling does today.* Per op, `ilOpValueNode`,
`ilSlotNode` and `ilOperandNode` (`src/codegen/IlSlot.kt`) rebuild a syntax node - nine
builders, about 430 lines (`ilOpValueNode` 167, `ilCallNode` 123, `ilSlotNode` 48,
`attachMachineCallArgs` 42, `ilTypeBaseNode` 26, `ilLiteralNode` 24, `ilBinaryNode` 18) -
stamped with the slot's type (`IlSlotType`), and `this.expr(node, 0, expected)` spells it:
the read-through (`cgNeedsReadThrough`: a `*T`/`&T` read where a `T` is due) and the subtype
conversion (`cgSubtypeText`), then `exprInner` by node kind (305 lines), a call through
`call` (417 lines) - which *resolves again, by name*: `findFunction(name, arity)`,
`nativeSymbols`, `functionPackage`, `dataClassNames`, `findExtensionFn`, `findNativeExt`,
`staticCallSymbol` - beside the record the node carries (`IlCallRecord`, read by
`ilCallSurface`). The printers are `CgExpr.kt` 431, `CgCall.kt` 968 and `CgResolve.kt` 588
lines, and nothing but the spelling calls them: 20 `this.expr` and 6 `this.type` sites
(`IlEmit.kt`, `IlConcat.kt`, one in `IlSlot.kt`). Of their helpers only `receiverArg`
(`CgProtocol.kt`), `staticCallSymbol` (`CgEmitType.kt`), `unifyType` and `kindOf` are asked
elsewhere, and stay.

*What a value printer over the ops is.* One function per question `expr` asks of a node,
asked of the op instead - a value's type is its destination slot's (`ilVarType`), a literal's
is its text's:

- an operand: a slot's name, or a literal by its kind (`literals.spelling` for a string,
  `nullTo` for `SetVar_Null`), under the two conversions;
- `BinaryOp` (a null comparison; a declared operator through its record; else `lhs op rhs`
  with the precedence), `UnaryOp`, `GetField` (an enum member; `memberAccess`), `GetIndex`
  (a span's `.ptr[i]`, a declared `get`, a handle read through), `Deref`/`Addr`/`CopyValue`/
  `Box` (the address rules: `&x` for a name, `simse_addressOf` for a temporary, `.get()` for
  a box), `GetStatic` (a package's prefix, a native's symbol);
- a call from its record: the callee (a method's receiver, a closure's `<symbol>_invoke`
  with the instance by copy, a native's symbol, a static's type, a package's prefix), the
  receiver as its declaration takes it (`receiverArg`, `nativeReceiverArg`), each argument
  against the record's `argTypes` (the borrow by address, the `places` spelled `&`, a string
  literal made a `Str`), and the surfaces `ilCallSurface` already names - the machine
  identity, `toInt`/`fromInt`, a `Resources` call, `print`/`println`, a data class's
  construction, the sret ABI;
- a type from the table's text, as `Emitter.type` spells a node today (that one stays:
  prototypes, classes and the runtime's headers ask it).

*What the record must carry that the printer re-derives by name:* the callee's declaration
(`declAt`, there already), its symbol and package (there), whether it constructs a data
class, the native it resolves to, and - per argument - the parameter it binds and whether
that parameter is a bare type parameter (a string literal is made a `Str`).

*The order.* The printer whole: an argument of a call that is itself an expression is printed
by the same `expr` today, so no family can go before the call does. Then the builders go,
then the printers, then `IlSlotType`, `ilStampTypes` and `inferType`'s bridge to the oracle.
*The check:* the emission byte-identical over the corpus (`emitcmp.py`: 156 cases that emit)
and over the compiler's own C++ (`cmp` against the compiler before) - a printer that decides
as `expr` decides moves nothing; only once it does may it decide better.

**Step 2's record (2026-12-27).** Landed: *the spelling writes the ops*. The value printer
is `src/codegen/IlPrint.kt` - a value being spelled is an `IlVal` (a slot by name, a
constant, a member, an index, a dereference, a borrow, an operation or a call over
operands), and its text and its type are both read off the form (`ilValText`, `ilValType`) -
with `IlPrintCall.kt`, a call spelled from its record. Every spelling site asks them
(`IlEmit.kt`, `IlConcat.kt`, `ilFoldTypeAgrees`). No syntax node is built on the way, and
the type oracle is not asked at emission for anything the form spells.

- *What went.* The node builders and the two stamp globals (`IlSlot.kt`: 16 definitions,
  591 lines), `CgCall.kt` (968 lines), the expression printers of `CgExpr.kt` and
  `CgResolve.kt` (223 and 370 lines), `cgPrecedence`, the node `protocolCall` and
  `bareTypeParamReceiver` (`CgProtocol.kt`), the `IlSlotType` and `IlCallRecord` attribute
  kinds, the `inferType[...]` counters under `--diagnostics codegen`, and `Emitter.inferType`
  itself - the bridge to the oracle. What stays in the two printer files is what other
  passes ask: `pointee`, `isHandleType`, `isIndexableContainer`, `unifyType` and
  `cgOracleTypeIn` (reachability and a static initializer's expressions are still nodes);
  `renameRole`, the machine-receiver lookups, `selfPointer`, `findReceiverFnByName`,
  `isCharSpanType`, `nullTo`, `resolveAlias` and `findFunction`.
- *What the count saw, and then the sweep.* Over the compiler's own sources the spelling
  asked the oracle 61,019 times (61,259 stamped reads beside them), 12,515 answers empty -
  mostly a function name standing as a callee. Muting the oracle's answer one node shape at
  a time and comparing the emission: `this` moves 1,327 lines of the compiler's own C++ and
  88 of the 156 corpus cases that emit; a call's natural return type 357 lines
  (`pkg = *(ns2_xmlAttr(...))`, a handle read through into a value slot); a member's type 11
  lines in 3 cases; a dereference's pointee 6 lines in 13 cases (a machine behind a pointer,
  `tryAdvance(self->_sm_self, &self->item)`); an index's type one line; any other name 3
  cases (a local callable `count()` against `simse_array_count()`); a binary, a unary, a
  copy, a box, a generic name and every literal kind move nothing. So five answers had to
  come off the form, and did: the receiver's class (`ilSelfDecl`, the machine's declaration
  where the receiver is one), a call's value type, and a member's, an index's and a
  dereference's types - the oracle's own arms, made free functions over a type
  (`semMemberType`, `semIndexElementType`, `semDerefType`, `TypeInferExpr.kt`) and asked by
  the oracle and the printer alike.
- *Found on the way:* `IlMethod.returnType` is the *destination's* type index, not the
  call's - a call answering `*Str` into a `Str` slot records `Str`. `IlMethod.valueType` is
  the type the call answers by the rules, computed once at extraction (`callValueType`): a
  fresh destination's `callType`, else - for a declared local or argument, where the two can
  differ - the rules' answer for the call as written, else the destination's. The record's
  key carries it where the two differ.
- *Held to behaviour.* The first cut, after each deletion, and after the review's fix: the
  156 corpus cases that emit are identical byte for byte, plain and under `--verify-il` (81
  refused by both); main's tree at `319f3b1` transpiled by the compiler before and by the
  tree's compiler is identical, 127,837 lines; the fixed point holds (the tree's compiler
  reproduces its own amalgamation, 128,400 lines); the self-compile under `--verify-il` is
  clean, and `--no-for-walk`, `--no-escape --no-borrow` and `--diagnostics codegen` spell as
  the compiler before does under the same flag. No golden moved.
- *The adversarial review* - a second agent, the first cut frozen beside the compiler before,
  probes of its own - found one divergence outside the corpus and the tree, closed before the
  commit. An index value the extraction had not asked about - a store's span-direct target,
  which carries neither an operator record nor a destination - answered the element's type
  where the oracle asks a declared `operator get` first: with `Derived : Base` declaring
  `get` and `s: Span<Derived>`, `s[0] = d` spelled `= d` where `= Base{d.a}` was spelled.
  `semOperatorGetReturn` is the oracle's loop made free, and the printer's rule is the
  oracle's: asked at the extraction, the destination's type is the answer; not asked, a
  declared `get` over the receiver's type first, the element then. Also from it: a
  construction's value carried a record index of 0 by luck (it carries -1 now, and the call
  reads none), and its first timing set a release compiler against a fast one - the numbers
  below are release against release.
- *The numbers* (release, both compilers in one sitting, five alternating pairs over main's
  tree; the medians). The extraction 886 -> 902 ms - the one question per call into a
  declared slot; the spelling 596 -> 514 ms; the emission 2,024 -> 1,949; the whole
  transpile 3,099 -> 3,045 by the wall. The compiler's own C++ 127,837 -> 128,400 lines: the
  printer is 2,293 lines of Simse beside the 2,152 of builders and printers it replaces.
- *What it decides by name still:* every lookup the node printers made by name -
  `findFunction`, `nativeSymbols`, `functionPackage`, `dataClassNames`,
  `findReceiverFnByName`, `nativeExtensions`, `staticCallSymbol` - kept so the emission would
  not move. What the record carries beyond a name (`declAt`, `nativeAt`, `argTypes`,
  `valueType`) is there for the next decision, to be made on its own measure.
- *Found, open:* a span write whose element declares `operator get` and no `operator set` is
  spelled span-direct, as a store into what the by-value getter returns. The refusal the
  non-span path makes (*this index has no 'operator set(index, value)'*) is skipped when the
  write went span-direct. Not moved here: behaviour was held.

**Step 3's reading (2026-12-27).** The three statement stages run for two callers
(`IlMachine.kt:125`, a yielding function; `CgTask.kt:422`, a task's `run`), and what they
serve is the rewrite that follows: `linLowerYield` (`Yield.kt`, 1,522 lines) and the task's
(`Task.kt`, 1,482) read a body *in the label form* - labels and jumps, every declaration
hoisted to the top under one name, every slot typed - and hand back the machine's methods as
statements of the same form, which `emitBodyAt` extracts. So the trio cannot go before the
rewrite reads the form; and the form is the better input - its frame is flat by construction
(the hoisting existed for the resume jump), its slots are typed, its jumps are labels. What
the rewrite asks of a body, each a question the ops already answer: which slots are live
across a `yield` (`yldLiveSlots`: a def/use walk over the statements' successors; on the form
`ilOperandKind` says read and write per operand, and the labels make the flow); which locals
become fields (`yldHeldSlots`, `yldStampClosures`: a lambda local needs its class for a
field); the addressed literals bound before a suspension (`yldBindAddressedLiterals`: the
constants pass already refuses a literal an address is taken of); the suspend points
expanded (`yldExpandSuspend`). The machine's class, its factory, the dispatcher, the planning
stage's dry run and the dead fields are `IlMachine.kt`'s and stay. What is built: a `Yield`
op (and suspend's) from the lowerer; a pass after the lowering that makes the methods - the
slots live across a yield become fields, their operands field reads and writes as the
for-walk's rewrite changes operands; each `Yield v` becomes `current = v; branch = n;
return` and a label after it; the entry a dispatcher - and the methods emitted as units.
Then go: `Linear.kt`, `Simplify.kt`, `SimplifyNames.kt`, `ExpressionLowering.kt` (1,971
lines), `semInferTypes`'s statement walk, the unstructured extraction (`structured = false`
through `LinearForm*.kt`), `cgLowerWhere`/`cgDiagStmts`, `--diagnostics lowering`, and
`linear-lowering.md`.

**Step 3's plan (2026-12-27).** The first moves held on this tree: the worktree clean, the
release build green, the emission `cmp`-equal with the published bootstrap (128,400 lines,
clean under `--verify-il`). *What there is.* The compiler's own emission holds nine machines -
`iter`, `select`, `where`, `take`, `skip`, `splitIter`, `elements`, `iterValues`, `iterOf` -
of five or six fields, 287 lines of `advance` in all; the 19 bodies the `lowering` trace
counts are the functions the two passes reach, the planning stage's dry run lowering each
once more. The compiler has no task. Tasks live in the corpus alone: 23 cases that emit with
a `yield`, a `suspend` or a `tasks*` call, and 6 refusals; eight of the 23 pin their emission.

*The design, and where it leaves the sketch above.* Not a `Yield` op that a pass expands. A
suspension is made of calls by name - `<f>Task`, `tasksSuspendAt`, `<f>_smResult` - and a
call's record is made by the lowerer's own call path; a `Yield` op would also be gone before
any pass but its own saw it. So the work is cut the other way, in two parts:

- *The lowerer lowers a machine's body straight to the method's ops* - a kit of its own
  (`LinearFormMachine.kt`), entered by hooks of a few lines where `statement()` meets a
  `yield` or a `return`, and where `run()` ends. A `yield v` is `SetField current = v`,
  `SetField branch = k`, `Return true`, and the label `LYk`; a task's suspending call is the
  sequence the old rewrite built (`h = fTask(args)`, `tasksSuspendAt(h, k)`, the return, the
  label, the result read, the release), and every value that must outlive the step is a named
  local of the body (the handle, an argument's copy, a pack's list) - a local, so the pass
  below makes it a field with no rule of its own. A `return` is the completion; the
  dispatcher is written at the top once the count of suspensions is known, the epilogue at the
  end. The instance is the frame's `self` (`closureSymbol` the class, `selfDecl` the machine),
  and the receiver a parameter.
- *One pass makes the fields* (`MachineIl.kt`): which slots are the instance's - every
  parameter, every local the program wrote, and a lowering temporary that is live at a resume
  or whose address a field's definition holds (the two rules of `yldLiveSlots` and
  `yldHeldSlots`, read off the ops: `ilOperandKind` says read and write per operand, the
  labels make the flow, a `places` position or an `Addr` says whose address is taken) - and it
  rewrites their uses: an op that defines one is followed by a store to the field; a receiver
  or an object becomes the field's address (`FieldAddr`); any other read an untyped
  `GetField`, which the printer inlines (`&self->x` where the call's record says `places`).
  These are the three shapes the label-form extractor already makes for `this->x` - the loop
  step of `stress/yield-for` is spelled `tryAdvance((simse_addressOf(self->_sm_for4)),
  &self->x)` today - so nothing in the printer moves.

*The order, each slice deleting something.*

1. *The yield machine from the ops.* `emitYieldable` enters by the lowerer and the pass, and
   `emitMachine` takes the unit. `Yield.kt`'s rewrite goes - the record, the machinery, the
   closure stamper, the marker and its expansion, the statement builders; the walkers
   `Task.kt` still calls stay for the next slice.
2. *The task machine from the ops.* The kit's task arm; the returned view refused on the form
   (a `Return` whose value views the instance's storage, read off the ops and their types: a
   span of a field, a call handed a field's address or a view of one, a view stored into a
   field and read back); `CgTask.kt` enters by the lowerer and the pass. `Task.kt` and the
   rest of `Yield.kt` go.
3. *The statement stages go.* `Linear.kt`, `Simplify.kt`, `SimplifyNames.kt`,
   `ExpressionLowering.kt`, `semInferTypes`'s statement walk, `ilExtractUnit` and the
   unstructured arms (`structured = false` through `LinearForm*.kt`), `cgLowerWhere`,
   `cgDiagStmts`, `--diagnostics lowering`, `linear-lowering.md` (what in it is still true of
   the form moves to `linear-il.md`).

*Held to behaviour.* Every corpus case's stdout, `--verify-il` on both corpus passes (the
verifier's field analysis takes the new bodies as it takes the old: a dispatcher of two or
more tests, every return preceded by its branch number), the self-compile under the verifier,
the fixed point. *How old and new are compared before each flip:* a switch that lasts the
slice (`--machine-old`) keeps the statement path beside the new one, the 23 cases run under
both, and the fields each path chose are dumped name for name; the switch goes with the path
it kept. *Not held:* the emission - the eight goldens move, read by classification and
re-pinned; a field's name (the frame's own rename instead of `_sm_f_<name>`); which
temporary is a field, where both keep the program's values. The count of fields is held for
now: every local the program wrote is a field, as today; a local no resume reads staying a
local of the step is a later decision, on its own measure.

*First moves of slice 1.* The body `ilLowerUnit` already makes for a plain function, with the
kit's `yield` arm: a three-line machine (`build/flip/s3/mach1`), `stress/machines`,
`stress/yield-for` under `--no-for-walk` (the loop step the walk refuses is the shape above),
then the compiler's own nine.

**Step 3's slice-1 record (2026-12-28).** Landed: *a yielding body is lowered to the ops*. A
function that yields is lowered by the lowerer every body has (`LinearFormLower.kt`) in the
frame a method has - `self` the instance, the source's `this` a parameter - with a kit writing
what a body has not (`src/linear/LinearFormMachine.kt`: a `yield` is a store, a branch number,
a `return` and the resumption label; the end; the dispatcher, built last) and a pass making
the instance (`src/linear/MachineIl.kt`: which slots are fields - every parameter and local, a
temporary live at a resume, one whose address a field's definition keeps - and every use of
them through `self`). Then the body is any other's: the passes of `emitUnit`, under the
verifier. The design is `impl_specs/yield.md`, "How the machine is made".

- *What went.* The yield's statement rewrite: `Yield.kt` 1,522 -> 876 lines (the record, the
  machinery, the closure stamper, the suspend point and its expansion, the field naming);
  `emitMachine`, the old `registerMachineType` and `ilMachineMethod` (`IlMachine.kt`, 784 ->
  810); the stamp branch of `lambdaOf`. The three statement stages have one caller left, a
  task's `run`. What stays in `Yield.kt` is what has a caller: the walkers `Task.kt` reads,
  the literal binder, `yldBranchField` (the span binding), `yldMember` (a task lambda's
  capture fallback), `linHasYield`. The kit is 242 lines and the pass 755, new.
- *Where it leaves the plan.* Not a `Yield` op that a pass expands, as the plan itself
  corrects - and not a switch beside the old path either: `--machine-old` lived in the working
  tree for the slice and was not committed, every program of the old path taken by the new one
  before it went. A field keeps its frame name (`ilMachineFieldName` gives way only to the
  machine's own members and to an earlier field), where the rewrite wrote `_sm_f_<name>` for
  every one. A read is typed where a reader decides by a slot's type - the receiver of a wrap,
  a concatenation's item - and untyped where the op takes the slot's *place*, so that the
  address lands on the field itself. The kit's three refusals are taken before the pass reads
  the body (`ilIsMachineRefusal`: they say `yield:`), wherever they stand, as the rewrite
  refused them; any other refusal is the body's own as in any body - reported where it is
  spelled, and gone with the dead run it stands in.
- *Held to behaviour.* The corpus: 237/237 under `--verify-il` with the emission goldens off,
  and with the for-walk off. With the goldens on, 227 byte-identical and ten machine cases
  moved, each read by classification before it was pinned: two by compiler-made names and
  declaration order alone (`collections`, `machines`); four with a field the rewrite had not -
  a literal bound for a pointer parameter (`0 until n`), the address an index reads through -
  beside renumbered temporaries (`for-walk-counter`, `for-walk-plan`, `minui-layout`,
  `span-place`); `span-shapes`, whose machines index the list where the statement lowering
  bound a span, the file's span numbers moving by one and two; `yield-block`, whose store of a
  `Str` is the copy itself; `yield-lambda`, whose temporaries are declared in the loop's block
  and whose call goes through a typed copy of the callee; `yieldable-receiver`, which keeps
  two fewer fields in `splitIter` and writes `take`'s test as a positive jump. No statement in
  any of them computes anything different. The compiler's own emission and the compiler
  before's differ in 28 hunks, all in the nine machines; the fixed point holds at
  129886 lines.
- *The adversarial review* - a second agent, seven rounds, every decision put to it before the
  code moved, with probes of its own - and a third hunting, old against new: 155 programs in
  three configurations (plain, `--verify-il`, `--no-for-walk`), then a systematic sweep of the
  class below. Round 1: `DeclareInit` names its slot alone (so the op fills nothing and is a
  declaration); the mask position was off by the receiver; the dispatcher's tests read into
  one slot and answer into one, so each folds at its use; the three refusals with the
  rewrite's messages; typed reads. Round 2: a machine's lambda is named `<class>_closure<n>`
  from the frame's own symbol; the box copy-in gone (it had replaced an operand with a
  temporary the rewrite read again); field names unique; a `return` with a value refused at
  the statement; the verifier's check of a step (`ilVerifyMachineStep`). Round 3: a bare-name
  statement after the last `return` was refused where a plain function takes it - the scan
  for the kit's refusals took every `Unsupported` op, dead ones too; nine doc blocks of the
  deleted rewrite left in `Yield.kt`, one of them false; one more per-slot read past its
  marks. Its two questions answered by measurement: the liveness rule stays (nothing reaches
  it; the verifier guards it, and a task's kit will need it), and the held rule is the one
  blind spot the verifier cannot see - it tracks values, not addresses. Round 4, on the
  finished slice: the slot minter named a temporary from a counter without asking the frame,
  and a source may write one of the family; a lambda with no value given was refused where a
  `Unit`-answering callable is wanted; the kit's refusals are told by their prefix, a seam the
  task's kit takes (`suspend: `). Round 5, on the pack rule the hunter's finding led to
  (below): no must; that the handle road loses nothing of the plain loop's, and three
  sentences for this record. Round 6, after the hunter's next sweep showed that rule still
  refused a machine the compiler before ran (`listOf(f(1))`: its type pass typed the call):
  the question grew from the pack to the argument - an argument's type is read frame first -
  and the review found no must, naming the member and index legs as the remaining instance
  of the class; they were taken in the same change. Round 7, on the value roads typing a
  slot after the lowering: no must; `into` itself never types one, because the place rules
  want an untyped slot (`&a.f` must land on the field, not on a typed copy).
- *Found by the hunter, closed before this landed.* An untyped local was an internal error
  (`var v = null; v = 5; yield v`): refused at the local now, with the rewrite's message and
  a better position than the rewrite's. A flaky `&x`: a per-slot table read past its marks
  where the pass had added a slot. And three shapes the statement rewrite lowered and the
  lowerer does not - each already wrong in a plain function on the compiler before, so each
  was fixed in the lowerer first, in its own commit (`e705671`): a binary over a call through
  a local lambda (the lambda answered `void`), a call whose callee is an expression
  (`fs[0](5)` answered its argument), a lambda local passed to a callable parameter (refused).
  Its sweep of the class then ran 59 shapes, each as a plain function and as a machine,
  through the compiler before and this tree: 44 agree, 6 confirm the fixes, 1 is a win the
  other way (below), 9 are wrong on the compiler before in both forms (below), and 1 is a
  finding - `yield "f=${f(1)}"`, an interpolation item that calls a lambda local, `C2664`.
  It was wrong in a plain function on the compiler before too: the lone argument of a pack
  parameter, whose type the rules cannot name, passed as it stood because `packStart`
  answered "as they are" for it. A pack rule closed it, and the hunter's next sweep (47
  programs, four quadrants) held that rule byte for byte to the compiler before's machine
  path - and found the one shape it did not take: `listOf(f(1))` in a *machine* ran on the
  compiler before's rewrite path, whose type pass typed the call, and the tree refused it.
  So the question grew to the argument itself. An argument's type is read frame first now
  (`argumentType`): a call through a local by its callee's own type, a binary, a member read
  or an index over such operands by the rules' own arms over their answers; the pack's
  decision, the `listOf` literal's element, a generic callee's bindings and the argument
  conversion read it, a lone list argument at `listOf` is the list itself and types its
  destination, and a value slot the rules left untyped is typed after the lowering by the
  same question (`typeValueFromFrame`: `g(1)[0]` was `?`, and an interpolation's item of it
  printed unfilled). Three commits of their own, with the review's two of round 4: that
  (`73289fd`), a lambda with no value given reaching a `Unit`-answering callable (`4795fa2`), the
  minter (`15eadb7`). **Left, and refused by the compiler before in both forms:** a `for` over
  a list whose literal holds such an item (`val xs = listOf(7, f(1)); for (x in xs)`) - the
  parser's `for` desugar asks the analyzer for the list's type, gets none, leaves
  `xs.iterValues()` unrewritten, and the loop reaches the emitter as a machine with no class
  (`unsupported: a machine's type has no class to spell`, at the function's line); the
  analyzer is not the lowerer's. (Its sweep also noted a null-returning callable dereferenced
  in a machine: it compiles and crashes at run time now, as it always did in a plain
  function, where the compiler before's machine refused it by accident of C++.) A packing
  call skips the member-call check, as every packing call does - a class that predates this
  lowering.
- *Found, and the other way round:* a `select`/`where` chain drained inside a yielding body
  (`xs.iter().select(...).where(...).toList()`) does not compile on the compiler before
  (`C3861`) and runs on this one - the statement rewrite lost the call's target where the
  lowerer keeps it. A lambda nested two deep runs here and is refused by the compiler
  before's machine (the sweep's `L04`: `15`). Chained calls through calls (`make()(7)`,
  `pick()(8)`, `d(3)(4)`) answer `70`, `80`, `304` where the compiler before printed `7`,
  `8`, `4` - the indexed callee of `e705671`. And the argument family compiles in plain
  functions where the compiler before refused it: `listOf(f(1))`, `first<T>(f(1))`,
  `listOf(f(3).x)`, `"x=${g(3)[1]}"`. A lambda nested inside another captures only
  what the enclosing closure's frame carries (`C2065`), on the compiler before too, in a
  plain function alike (`impl_specs/yield.md`, Status).
- *Wrong on both, and left:* nine shapes of the sweep that the compiler before and this tree
  answer alike, in a plain function and in a machine - the lambda's capture boundary (above);
  `if`/`else` and `when` as expressions refused; `!x || y` at an initializer's or a `yield`'s
  start; `h == null` on a `&Int`; an `Opt` argument into a machine; `Str +=` in a machine's
  loop; an indexed `for` with a `continue`/`break` and `out += x` over a `List<Str>`; a lambda
  re-bound across a loop's iterations; an extension machine's lambda capturing
  `val self = this`; and two found on the way, after the sweeps - a lambda local shadowing a
  top-level function (`C3861`, `C2593`), and a function bound to a local and called where an
  element is inferred (`val g = twice; listOf(g(4))`, the named refusal). None is this
  slice's; each is a plain function's on the compiler before.
- *Not held:* the emission (above); which temporary is a field - the held rule keeps a
  literal's slot and an index's base object that the rewrite left locals of the step, and
  leaves `slice`'s by-value count a local that the rewrite made a field; the count of fields
  with them (the plan held it "for now": two machines carry one field more, `splitIter` two
  fewer). A local no resume reads staying a local of the step is still a later decision.


**Step 3's slice-2 record (2026-12-28).** Landed: *a task body is lowered to the ops*. A
`suspend fun` is lowered by the lowerer every body has (`LinearFormLower.kt`), in the frame a
method has, with a task kit (`src/linear/LinearFormTask.kt`) writing what a body has not: a
suspension is the child's factory `fTask(args)`, `tasksSuspendAt(handle, k)`, a `return` and
the resume label `LTk`, then `<f>_smResult(handle)`, `tasksReleaseHandle(handle)` and a null
handle; a `return v` stores the result field and calls `tasksFinish()` then answers; the end
and the entry dispatcher are written last. A pass makes the instance (`MachineIl.kt`): every
parameter and local and the result field, every suspension's handle, and the temporaries that
are live at a resume or whose address a field holds, named `_sm_f<id>` in the frame's order
and reached through `self`. The body then goes through the passes every body goes through,
under the verifier. `CgTask.kt`'s `lowerTask` lowers from the syntax (`ilLowerTaskable`) and
`emitTask` emits the unit; the returned view is refused on the form
(`ilTaskReturnRefusal`, a taint over the ops: a place of the task's own storage, an address, a
span conversion or a call handed one, a pack of tainted items, a store or a container read)
at the `return`, with the rewrite's message and position.

- *What went.* `Task.kt` (1,482 lines: `TskMachinery`, `linLowerAsync` and the helpers only
  it read) and `Yield.kt` (876 lines: the walkers the task rewrite kept); `ilTaskMethod`; the
  last caller of `Linear.kt`, `Simplify.kt`, `SimplifyNames.kt`, `ExpressionLowering.kt` and
  the statement type pass - those files stay for the last slice, with no body now going
  through them. What the other files still read moved to their call sites (`linHasYield` and
  `TskField`/`TskTask` to `LinearFormTask.kt`; the member reader to `LinearFormCall.kt`; the
  literal kind to `LinearFormExpr.kt`; the named type and branch field to `ilNamedTypeNode`
  and `ilMachineBranchField`).
- *Held to behaviour.* The corpus 237/237 under `--verify-il` with the emission goldens off,
  and with the for-walk off; with the goldens on, 232 byte-identical and five task cases
  (`for-walk-counter`, `for-walk-plan`, `for-walk-suspend`, `span-place`, `span-shapes`)
  moved, read by classification before they were pinned: field order and numbering (the
  result field follows the parameters in the frame's order), the held rule's address fields
  for a place an element read takes, and the for-walk's walk of a suspending loop. All five
  diagnostic returned-view cases still fail with the rewrite's message at the `return`. The
  compiler's own emission under `--verify-il` is clean, and the fixed point holds at 127,023
  lines (4.31 MB).
- *Found and closed on the way.* A task handle was left a local step: `tasksReleaseHandle`'s
  record counts its argument as written (`writes=0`), so liveness did not see the read at the
  resume - the handle is a field of its own (`freshTaskFieldSlot`), as the rewrite kept it;
  the synthesized factory and accessor were not placed for the for-walk's proof - the kit
  places them as the rewrite did (`tskPlaceProtocol`, `tskPlaceSuspension`, `tskPlaceFactory`
  in `TaskCallees.kt`), and the walk keeps its suspending loops; the returned-view taint
  reads a deref of a value as its address (the shape `spanOf(*list)` takes in the lowering)
  and a pack of tainted items as tainted.
- *What is left.* Step 3's last slice: delete the statement lowering and the type pass's
  statement walk (`Linear.kt`, `Simplify.kt`, `SimplifyNames.kt`, `ExpressionLowering.kt`,
  `linear-lowering.md`, the unstructured arms and the dead dump/extract bridges), which have
  no caller left.

**Step 3's slice-3 record (2026-12-28).** Landed: *the statement stages go*. Every body is
now lowered by the one lowerer: a plain body by `ilLowerUnit` (`LinearFormLower.kt`), a
machine's method by the kit in `LinearFormMachine.kt` and the pass `MachineIl.kt`, a task's
`run` by `LinearFormTask.kt`; no body arrives in the label form and nothing extracts one.

- *What went.* `Linear.kt` (494 lines), `Simplify.kt` (405), `SimplifyNames.kt` (602) and
  `ExpressionLowering.kt` (470) - 1,971 lines; `semInferTypes` and its statement walk
  (`TypeInferExpr.kt` and `TypeInfer.kt`: `stmts`, `stmt`, `destructureStmt`,
  `markCtorFallback`, `isCtorCall`, `isCtorReturn`, `isInitByValueCtor`, `isUnionClassType`,
  `isInitByValueType`, `declarable`, `SemInfer.spellable`, `resolveTypeAliases`,
  `semWithType`); the unstructured extraction (`ilExtractUnit`, `IlExtractor.structured`,
  `dumpIlUnit`, `emitBodyAt`, `ilSpanReadBody`); the dead diagnostic pieces (`cgLowerWhere`,
  `cgDiagStmt`/`cgDiagStmts`, the `lowering` topic, the rounds and finishing reports and the
  `Lower`/`Infer`/`Finish` time slots); the dead statement arms the old label form read
  (`StmtLabel`, `StmtGoto`, `StmtIfTrue`/`StmtIfFalse`, `ilCategoryName`);
  `impl_specs/linear-lowering.md` (593 lines), its still-true shapes moved to `linear-il.md`
  ("Lowering from the syntax": labels and temporaries, the types the rules decide, aliases
  and lambdas). The node helpers the form still builds nodes with move to
  `src/linear/LinearFormNode.kt` (`linStmt`, `linRole`, `linName`, `linContainsShortCircuit`,
  `linIsDecomposable`, `exprIsVoidCall`, `exprIsShortCircuit`, `exprLike`, `exprReplaceRole`).
  A lambda's body is lowered straight from the syntax (`ilLambdaStatements`, `frameTypes`),
  and its `SemBody` is kept only for `lambdaReturnOf`.
- *Held to behaviour.* The corpus 237/237 under `--verify-il` with the emission goldens on,
  and 237/237 with `--no-for-walk --verify-il`; no golden moved. The self-compile under
  `--verify-il` is clean (no stderr bytes), and the fixed point holds at 122,012 lines
  (4,134,144 bytes), from 127,023 lines (4,312,044 bytes) at slice 2.

**Step 4's reading (2026-12-28).** What the owner's list has left after step 3's last slice:
the statement lowering, its type pass and `linear-lowering.md` are gone; the tree is at
`28cc7d6` and the fixed point at 122,012 lines (4,134,144 bytes). Three items remain,
and the first is a real miscompile the reading reproduced.

- *The span write, and the synthetic pointer index under it.* `s: Span<Box>` with `Box`
  declaring `operator get(index): Int` and no `operator set`: `s[0] = Box(2)` emits
  `ns1_get(s.ptr, 0) = _sm_expr2;` and C++ refuses it (C2440). The span's direct store
  builds its target as a generic `Index` over `base.ptr`, so `IlPrint.kt`'s
  `ilIndexOperator` looks `operator get` up on the pointee `Box` and calls the by-value
  getter as the store's target; `ilValType`'s `Index` arm asks `semOperatorGetReturn` on
  the pointee too, so the store's value is converted to `Int`. The target is the span's
  own `ptr[index]`, not a source-level index on a `*Box`: it is built-in pointer
  indexing, never the pointee's operator. A second probe on the same family -
  `s[0][0] = 2` and `val b = s[0]; b[0] = 2` - reaches the emitter as
  `internal: the body of 'main' is not expressible ... this index has no 'operator set'`
  instead of the checker's message at the write: `Analyzer.exprType` did not send
  `ExprIndex` to the oracle, so an inferred local from an index stayed untyped and the
  nested receiver `s[0]` was empty when `checkOperatorIndexWrite` asked for it
  (`val b: Box = s[0]; b[0] = 2` did report it, because the declared type supplied what
  the inferred local lost).
- *Not a source pointer-index rule.* A first draft made every source-level `*T` index
  built-in, reading `isPointerIndex`/`receiverOf`'s comment alone; 15 corpus cases then
  failed (`for-walk-suspend`, `minui-*`, `task-*`, `span-binding`, ...).
  `specs/memory-model.md`'s automatic dereference applies the pointee's `operator get`/`set`
  to source-level indexing through `*T`/`&T` - `*Span<T>` and `*Str` index through the
  pointee's operator, and the existing goldens spell `get(self->_sm_self, self->i)` /
  `set(dst, x, ...)` for it. That rule stays; the defect is only the span's synthetic
  target and the checker's missing index type.
- *The spelling's lookups by name.* Still asked while spelling: `findFunction`
  (`IlPrintCall.kt:296`), `nativeSymbols` (`IlPrint.kt:902`, `IlPrintCall.kt:229,334`),
  `functionPackage` (`IlPrint.kt:898`, `IlPrintCall.kt:228,336,574`, `IlEmit.kt:87,106`),
  `dataClassNames` (`IlPrintCall.kt:234,344`), `findReceiverFnByName`
  (`IlPrintCall.kt:565`), `nativeExtensions` (`IlPrint.kt:1490`, `IlPrintCall.kt:524,577`)
  and `staticCallSymbol` (`IlPrintCall.kt:407`), beside their helpers
  (`ilFindExtensionFn`, `ilFindNativeExt`, `ilOperatorFn`'s fallback). The records already
  carry most answers (`declAt`, `nativeAt`, `argTypes`, `valueType`, `symbol`,
  `packageName`), and the plain-call record does not yet fill `declAt` although
  `LinearFormCall.kt` computes `targetAt` and throws it away for the record.
- *`ConstGlobals.kt`'s syntax walk.* 263 lines, run before the tables and before any
  body's passes (`CgTask.kt:915`), because `ConstIl` reads the table while optimizing each
  body. On the form the facts are ops: `SetStatic` writes its name (pool operand 0),
  `GetStaticAddr` takes its address - the syntax walk's `addressed` and `borrowed` alike -
  and a `GetStatic` alone is a read. `bound` and `handleFns` stop being facts: the lowerer
  already resolved a shadowed local to its own slot, and a handle argument lowers to
  `GetStaticAddr` (`convertArgument` through `into`). The order is the work: a body folded
  must see every other body's writes, and bodies are lowered during emission.
- *`tools/_foldscan.mjs`.* A measurement tool, not a stage: it reads
  `--showLinearRepresentation` and still counts the current dump. Nothing in the compiler
  depends on it; its own count or a decision to delete it is the only item.

**Step 4's plan (2026-12-28).** Six slices, each held to behaviour, one validated commit
each; the lookup slices are additionally held to emission where the answer is the same.

*Slice 1 - the span's store target is built-in pointer indexing, and the checker types an
index expression.* Fix the two roots, not a source pointer-index rule.

- `IlEmit.kt`'s `SetIndex` arm, span-direct target: the synthetic `base.ptr[index]` is
  marked as a built-in pointer element index (`record = -1`) and typed as the pointee
  (`typed = semPointee(type(base.ptr))`), so the printer spells `s.ptr[i]` and types it
  `T` instead of the pointee's `operator get` return. The non-span target and its
  getter-with-no-setter refusal stay as they are.
- `SemaCall.kt`'s `exprType` includes `ExprIndex`: the one oracle answers an index
  expression, so an inferred local (`val b = s[0]`) keeps its type and
  `checkOperatorIndexWrite` sees a nested receiver (`s[0][0] = 2`), reporting the author's
  diagnostic at the write instead of reaching the emitter. `stress/diagnostic-operator-no-set`
  and `diagnostic-span-place` keep their messages.
- Cases: `stress/span-element-operator` - `Span<Box>` with `Box.get` only, `s[0] = Box(5)`
  and `s[1] = Box(6)` build and print; `stress/diagnostic-span-getter-local` and
  `stress/diagnostic-span-getter-write` - `val b = s[0]; b[0] = 2` and `s[0][0] = 2` report
  `'set' is not declared for this receiver...`. `stress/objects`' golden moves for a
  classified reason: the checker now types `counts[0]` as `Opt<Int>` and rewrites
  `counts[0].value()` through `expandResOptMember`, so the place's address passes inline
  instead of through a temporary; same output, two fewer temporaries.
- Validation: `bun build.js --fast`; the probes compile, build as C++ and print the
  expected lines; corpus 240/240 both `--verify-il` passes; self-compile under
  `--verify-il` clean; fixed point.

*Slice 2 - the plain call's record answers the spelling.* `LinearFormCall.kt` passes
`targetAt` as `declAt` on the plain function record; a native plain call keeps `symbol`
and `packageName`. `IlPrintCall.kt`'s `IlValKind.Name` arm reads the record's declaration
for the parameter types and names (`this.functions[method.declAt]`, `method.argTypes`),
its `symbol`/`packageName` for the callee, and `IlEmit.kt`'s `ilSretKey` reads
`method.packageName`/`symbol` first. Each lookup stays as a counted fallback for a record
that names none; a lookup leaves the emitter only when its count is zero over the corpus
and the compiler's own tree. The reading for this slice: add counters to the lookups (or
a temporary `--diagnostics il` line) and run both trees before touching an answer.

*Slice 3 - constructions, static calls and native extensions from the record.*

- `dataClassNames`: a plain data-class construction is marked on its record
  (`IlMethodKind.Constructor`, with its type index/staticBase and arg types), and
  `CallCtor` already carries its type operand; the printer spells the construction from
  the kind and the type table. Delete the two `dataClassNames.has(name)` arms when the
  count is zero.
- `staticCallSymbol`: the symbol goes on the static-call record at extraction
  (`symbol`/`nativeAt`, whichever the extraction already resolves); the printer reads it.
  The reach walk's own `staticCallSymbol` (`CgEmitType.kt`) is not the spelling and stays
  until its separate measure.
- `nativeExtensions` in member calls: `nativeAt` names the overload, and the symbol the
  printer needs is one field on the record or a small table on the body; the two
  `nativeExtensions.getPtr` uses in `IlPrintCall.kt` go when their records are filled. The
  `plusAssign` lookups in `IlCodeGen.kt:126` and `IlEmit.kt:390` are the same shape and go
  with them. `SemExtFact` carries the symbol (`fillFacts` from `CgNativeExt`), and
  `SemFacts.nativeSymbols` carries each native declaration's symbol (`fillFacts` from the
  emitter), so a plain native call fills `IlMethod.symbol` from the facts where the
  declaration's own attribute is empty - the `nativeSymbols` lookup goes too.
- `findReceiverFnByName` and the `receiverFnNames` arm are the receiver the rules could
  not type. The count says whether any shape remains; the fix is to type the receiver in
  `spellingTarget` at extraction (or put the callee on the record), not to keep the name
  lookup.
- `ilFindExtensionFn`/`ilFindNativeExt`: count `declAt == -1` and `nativeAt == -1` for
  member records. Machine steps and protocol dispatch have a `surface`; the record should
  carry that answer too, so the printer never searches by name for a call the extraction
  decided. The operator fallback (`ilOperatorFn`) is left to a separate count; no lookup is
  deleted before its count is zero.

*Slice 4 - a name used as a value carries its resolution.* `ilNameText`'s
`functionPackage`/`nativeSymbols` fallbacks are for a non-local name whose C++ symbol is
not in the frame - a function or native name standing as a value. The lowerer already
knows it: record the symbol and package on the body for a name the lowering emits
(`IlBody` name-to-symbol table, or a field on the slot), and `ilNameText` reads that
instead of searching. This slice is separable from slice 2 if the reading shows the
shape is rare.

*Slice 5 - constant globals from the form.*

- Keep the candidate declarations over module-level `Var` nodes (a literal initializer of
  a simple type, `ilConstCandidate`; no body walk) or feed it from `this.statics`.
- Replace the body walk (`ilConstScanNode`/`ilConstScanCall`/`ilConstScanHandleFns`) with
  a scan over lowered ops: `SetStatic` writes the name in its first operand,
  `GetStaticAddr` marks the name addressed (the old `addressed` and `borrowed` alike), and
  a `GetStatic` alone is a read. Keep the table's shape and `ilConstGlobalsBuild`; delete
  the `bound`, `borrowed` and `handleFns` dictionaries when nothing writes them.
- Order: the reading first counts candidate globals and the bodies that touch them, then
  measures the two ways to have every body's ops before the first `ConstIl` fold:
  (a) a dry lowering pass over every definition body (the `emitFunction` body path, the
  machine/task lowerers, static initializers) that collects the two op kinds and discards
  the units; (b) lower each definition body once into a per-function unit cache before the
  fold and run the passes from the cache, so nothing lowers twice (`planProgramBodies`
  already dry-lowers every definition when the walk is on and can be subsumed). Choose
  (a) only if its measured cost is acceptable on the compiler's own roots; otherwise (b).
  *Landed as a hybrid of (b)*: every emitted body is lowered once before the first fold,
  and each plain body's and destructor's unit is held for its own emission
  (`Emitter.ilHeldUnits`); the machines, tasks and static initializers lower at the scan
  and again at their place (small counts). Measured on the compiler's own roots, emission
  2,210 -> 2,265 ms (+2.5%), against +72% for a dry pass alone (refused).
  Before flipping, compare the new table against the old syntax table over the corpus
  through a temporary dump: they must agree; then the walk goes and `ConstGlobals.kt` is
  down to the candidate ring and the builder. `--diagnostics time` banks the scan.

*Slice 6 - the leftovers.* `tools/_foldscan.mjs`: keep if its count is wanted, update its
header to the current dump if it drifts, or delete with the old recipe. Re-read
`IlEmit.kt`'s `SetIndex` arm after slice 1 (the refusal now sits where the getter is
looked up) and fix any comment that still mentions a deleted stage, leaving the historical
records in `capability-matrix.md` and `linear-form-plan.md` alone.

**Step 4's slice-1 record (2026-12-28).** Landed: *the span's direct store is built-in
pointer indexing, and the checker types an index expression.*

- *What changed.* `IlEmit.kt`'s `SetIndex` arm builds the span-direct target `base.ptr[i]`
  as a built-in pointer element index (`record = -1`) typed as the pointee, so its text is
  `s.ptr[i]` and its type `T`; the non-span target and its getter-with-no-setter refusal
  are unchanged. `Analyzer.exprType` now sends `ExprIndex` to the oracle, so an inferred
  local from an index (`val b = s[0]`) keeps its type and `checkOperatorIndexWrite`
  reports the author's diagnostic for `s[0][0] = 2` and `b[0] = 2`.
- *A source pointer-index rule refused.* Making source-level `*T`/`&T` indexing built-in
  failed 15 corpus cases (`for-walk-suspend`, `minui-*`, `task-*`, `span-binding`, ...):
  automatic dereference applies the pointee's `operator get`/`set` to source-level pointer
  indexing (`specs/memory-model.md`), and the goldens depend on it. Reverted; only the
  synthetic span target and the checker's missing index type were wrong.
- *The one golden that moved.* `stress/objects`: `counts[0].value()` is now typed by the
  checker, so `expandResOptMember` rewrites it to the prelude call and the emitter passes
  `simse_addressOf(counts[0])` inline instead of through `_sm_base3`; same program output,
  two fewer temporaries. Classified and pinned.
- *Held to behaviour.* Corpus 240/240 under `--verify-il` with the goldens on, and 240/240
  with `--no-for-walk --verify-il`; the three new cases pass with `--verify-il`. The
  self-compile under `--verify-il` is clean (no stderr bytes), and the fixed point holds at
  122,017 lines (4,134,402 bytes), from 122,012 lines (4,134,144 bytes).

**Step 4's slice-2 record (2026-12-28).** Landed: *the plain call's record answers the
spelling.*

- *What changed.* `LinearFormCall.kt` passes `targetAt` as `declAt` on the plain function
  record (a resolved native already carries its `symbol` and `packageName`).
  `IlPrintCall.kt`'s `IlValKind.Name` arm reads `this.functions[method.declAt]` for the
  parameter types and receiver and `method.symbol`/`method.packageName` for the callee;
  `functionPackage`, `plainFunctionNames` and `nativeSymbols` are the fallbacks only when
  the record names none (no declaration, or an empty prelude package with no declaration).
  `IlEmit.kt`'s `ilSretKey` reads the record's `symbol` and resolved package/declaration
  before its `functionPackage` fallback.
- *The counts over the corpus and the compiler's own tree* (the `--diagnostics il`
  fallback lines, 240 cases and the 13 compiler roots): `findFunction` 1,286 (compiler
  60), `functionPackage` 1,040 (compiler 60), `nativeSymbols` 1,445 (compiler 862), and
  `ilSretKey`'s `functionPackage` 786 (compiler 60). They are not zero, so every lookup
  stays as a counted fallback: the compiler-tree `findFunction`/`functionPackage` hits are
  the built-in scalar/`Str` conversions (`Int`, `Char`, `Int64`, `Str`), which have no
  declaration; the corpus adds those plus the generated task factory/accessor calls
  (`<f>Task`, `<f>_smResult`, no declaration in the facts); `nativeSymbols` is needed for
  `@SmGen` natives whose symbol lives in the emitter's table rather than on the
  declaration (`spanOf` alone is 854 compiler hits); and `ilSretKey`'s fallback is left
  for callable values and static calls.
- *Held to behaviour.* Corpus 240/240 under `--verify-il` with the goldens on, and 240/240
  with `--no-for-walk --verify-il`; no golden moved. The self-compile under `--verify-il`
  is clean (no stderr bytes), and the fixed point holds at 122,273 lines (4,142,531 bytes),
  from 122,017 lines (4,134,402 bytes).

**Step 4's slice-3 record (2026-12-28).** Landed: *constructions, static calls and native
extensions come from the record.*

- *What changed.* A plain data-class construction (non-raw: generator not `cpp`/`res`) is
  recorded as `IlMethodKind.Constructor` with its type index in `staticBase`; the printer
  spells the aggregate brace form from that type node, and `dataClassNames` is deleted
  (its answer is `ilDataClassDecl` over `types`). A static call carries its native symbol
  in `IlMethod.symbol` (`staticNativeSymbol` at extraction), read by the printer;
  `staticCallSymbol` stays for the reach walk only. A member record for a native extension
  carries the overload's symbol and whether its receiver pattern is a handle
  (`nativeRecvHandle`, keyed into the method table); the printer calls the symbol directly
  and `ilFindNativeExt` is deleted. `ilMemberDeclaration` returns -1 for a record whose
  surface is not `Declared`, so machine and protocol shapes are not searched by name. The
  compound `+=` on a local writes the `plusAssign` record into its op (symbol and receiver
  handle from the facts), read by `IlEmit.kt`; `IlCodeGen.kt`'s `plusAssignParams` reads
  `SemFacts.nativeExtensions`. `SemExtFact` carries the symbol (`fillFacts` from
  `CgNativeExt`), and `SemFacts.nativeSymbols` carries each native declaration's symbol
  (`fillFacts` from the emitter), read by the plain call, the task's protocol call and
  `SpanHoistIl`'s `ilSpanMethod`; the printer's `nativeSymbols` fallback is deleted.
  `ilSretKey` returns "" for a `Constructor` record.
- *The counts* (`--diagnostics il` fallback lines, 240 cases and the 13 compiler roots).
  Before: `nativeExtensions member` 7,549, `staticCallSymbol` 4,790 (hit 38),
  `plusAssign param` 2,870, `plusAssign emit` 1,787, `dataClassNames` 1,489 plain / 53
  generic, `ilMemberDeclaration` 798 (hit 362), `nativeSymbols` 1,447 (compiler 864).
  After: `findFunction` 1,286 (60), `functionPackage` 1,040 (60), `sret functionPackage`
  786 (60), `ilMemberDeclaration` 32 (compiler 3; `read-lines` 14, protocol and diagnostic
  cases the rest; hit 2 in the compiler), `receiverFnByName` 3 (`diagnostic-machine-member-local`,
  `lambda-infer-refuse` - the untyped-receiver error paths), total 3,149; the
  `nativeSymbols` line is gone.
- *Held to behaviour.* Corpus 240/240 under `--verify-il` with the goldens on, and 240/240
  with `--no-for-walk --verify-il`; no golden moved. The self-compile under `--verify-il`
  is clean (no stderr bytes), and the fixed point holds at 122,633 lines (4,154,081 bytes),
  from 122,273 lines (4,142,531 bytes).

**Step 4's slice-4 record (2026-12-28).** Landed: *a name used as a value carries its
resolution on the body.*

- *The reading.* `ilNameText`'s two fallbacks over the 240 cases and the 13 compiler
  roots: `functionPackage` 31 (compiler 22 - the function names standing as callable
  values: `plusOne`, `twice`, `matchName`, the code generators, in `callable-table`,
  `callable-shadow`, `generic-callable`, `fold-const-params` and `local-scope`),
  `nativeSymbols` 0. The raw-name remainder was 2,445, almost all the callee text
  `ilSretKey` spells for the builtins (`println`, `Char`, `Int`, `Str`, `print`, `Int64`)
  and package-less prelude names (`compareLessThan`), which never resolved through either
  table.
- *What changed.* `SemFacts` carries the emitter's `functionPackages` beside
  `nativeSymbols` (`CgCore.fillFacts`); `IlBody` gained `namePackages` and
  `nameSymbols`; `nameOf` calls `noteValueName` for a non-local, non-static name, which
  records the name's package (its first plain function's, when non-empty) or else its
  native symbol from the facts. `ilNameText(il, name)` reads the body's two tables and
  the `functionPackage`/`nativeSymbols` lookups are deleted. A new case,
  `stress/callable-native`, passes a prelude native (`bitWidth64`) as a callable value
  and pins `simse_bit_width64` in the emission; the corpus is 241 cases.
- *Held to behaviour.* Corpus 241/241 under `--verify-il` with the goldens on, and
  241/241 with `--no-for-walk --verify-il`; no golden moved. The self-compile under
  `--verify-il` is clean (no stderr bytes), and the fixed point holds at 122,719 lines
  (4,157,211 bytes), from 122,633 lines (4,154,081 bytes). The remaining `--diagnostics
  il` fallbacks are unchanged (total 3,149).

**Step 4's slice-5 record (2026-12-28).** Landed: *the constant globals are decided on
the form.*

- *The reading.* Over the corpus and the compiler's own roots: 17 programs declare a
  candidate (179 candidates), the syntax walk's table kept 108 of them (7 programs) and the
  fold fired 113 times (the compiler: 4 constants - `ilFoldDepth`, `cgStaticInitSymbol`,
  `simseVersion`, `kIlDeclWidth` - and 9 folds; the corpus's `statics*` and the three
  `minui-*` cases the rest). The syntax walk itself took ~12 ms on the compiler roots.
- *What changed.* The candidates are the module-level declarations alone (`ilConstScanDecls`
  -> `ilConstCandidate`); whether one stays constant is read off the ops of every body the
  program emits: `SetStatic` writes the name (pool operand 0), `GetStaticAddr` takes its
  address (pool operand 1 - a method's receiver and a handle argument alike), a `GetStatic`
  alone is a read; a static initializer's own top-level `SetStatic`s are its initializers,
  not writes. `bound`, `borrowed`, `handleFns` and the AST body walk are deleted;
  `ilConstGlobalsBuild` keeps only `written` and `addressed`. `IlConstScan.kt` lowers every
  emitted body before the optimizer's first fold, keeping each plain body's and
  destructor's unit in `Emitter.ilHeldUnits` for its own `emitSyntaxAt` (nothing is
  lowered twice); machines, tasks and static initializers lower at the scan and again at
  their place.
- *The table against the syntax walk's.* They differ in 30 names over the corpus and the
  compiler: the form keeps what the name-based rules refused (`bound` was a local's or a
  parameter's name anywhere: `budget` in `statics-member`, `N`, `self`, `IL_MACHINE_YIELD`,
  `IL_MACHINE_TASK`, the SDL/SK constants of `minui-*`), and refuses `EditPrintable` (its
  index read is a `GetStaticAddr`, the address taken). On the form 10 programs keep 132
  constants and the fold fires 191 times (compiler: 6 constants, 29 folds). One golden
  moved: `stress/minui-layout` - a folded constant writes a typed temporary
  (`_sm_base19 = 372645892;`) by the literal-`SetVar` rule (`ilFoldTypeAgrees`), the same
  values, same stdout; classified and re-pinned.
- *Held to behaviour.* Corpus 241/241 under `--verify-il` with the goldens on, and 241/241
  with `--no-for-walk --verify-il`. The self-compile under `--verify-il` is clean (no
  stderr bytes), and the fixed point holds at 123,027 lines (4,168,666 bytes), from 122,719
  lines (4,157,211 bytes).

**Step 4's slice-6 record (2026-12-28).** Landed: *the leftovers of the old stages are
cleared.*

- *What changed.* Comments that still named a deleted stage or file now name what holds
  the code: `Yield.kt`/`Task.kt` -> `LinearFormMachine.kt`/`LinearFormTask.kt`, the
  `label-form` and `the statement rewrite` notes -> the lowered body and `MachineIl.kt`,
  the deleted `src/optimizations/` and finishing loop in `OptimizeIl.kt` and
  `LinearFormLower.kt` -> the form and step 3. `IlEmit.kt`'s `SetIndex` arm was re-read
  after slice 1: the span-direct target is already the built-in index (`record = -1`,
  typed by the pointee) and the no-setter refusal sits at the getter lookup - no change
  needed. `tools/_foldscan.mjs` is kept as a measurement tool (nothing in the compiler
  depends on it); its header now says the compiler's own `--diagnostics il` counter
  (`ilTypedTempFolds`) is the authoritative reading and the tool's split is the first
  cut.
- *Held to behaviour.* Comment-only: emitting the slice-5 tree with the current compiler
  is byte-identical to the working tree's emission, 123,027 lines (4,168,666 bytes).
  Corpus 241/241 under `--verify-il` with the goldens on, and 241/241 with
  `--no-for-walk --verify-il`; the self-compile under `--verify-il` is clean (no stderr
  bytes), and the fixed point holds at 123,027 lines (4,168,666 bytes).

**Step 5's reading (2026-12-28).** After step 4's last slice, what the spelling still
searches by name, and a callable shadow the reading reproduced as a miscompile.

- *A callable value is the callee.* `SemInfer.callReturn` resolves a bare call name through
  `functionReturn` before the binding in scope, so a callable parameter or local whose name
  a top-level function also owns is typed by that declaration: `fun f(x: Int): Str` beside
  `fun apply(f: (Int) -> Int): Int { return f(3) }` reports `the value is a Str and the
  function returns an Int` at a correct program. With the two answers alike (`Str`), the
  type check passes and `IlEmit.ilSretKey`'s name fallback then reads the value's call as
  the declaration's: `f(&_sm_expr1, 3)` on a `Func<Str(Int)>` - C++ C2064. `ConstParams`
  compounds it: the name-level pass counts the shadowed call `ff(3)` as a call site of
  `fun ff(x: Int)`, folds `x` to `3`, and drops the argument from the value's call (`ff()`
  on a `Func<Int(Int)>`). A call under a binding of its name is the value's call in all
  three.
- *The spelling's counted fallbacks* over the corpus (241 cases) and the compiler's 13
  roots (`--diagnostics il`, total 3,149): `findFunction` 1,286 (`Int` 453, `Char` 426,
  `Str` 118, `Int64` 23 - the builtin conversions, no declaration; the generated task
  helpers `<f>Task`/`<f>_smResult`; `@SmGen("kt")`'s generated `greeting` 3, where the
  native declaration and the generated function are two facts of one signature and
  `callTarget` called the call ambiguous), `functionPackage` 1,040 (the same names), `sret
  functionPackage` 786 (the conversions 719 and callable values 67: `f`, `action`,
  `_sm_base7`, ...), `ilMemberDeclaration` 32 (hit 2: `simse_optValue` in the compiler -
  the printer renames `value` -> `simse_optValue` after the extraction was asked by
  `value`; the rest are native `FileStream` members, protocol and diagnostic shapes where
  the lookup found nothing), `receiverFnByName` 3 (diagnostic paths only). Uncounted: the
  `IlValKind.Generic` arm's `functionPackage`/`nativeSymbols` for a generic callee written
  with type arguments (`peek<Int>`, `width<Str>`), and the `ilOperatorFn`/
  `ilFindExtensionFn` lookup, reached only for a record-less op or a store target's `-2`.

**Step 5's plan (2026-12-28).** Two slices, one validated commit each.

*Slice 1 - the callable value is the callee, and the record answers the plain call's
spelling.* A callable local or file-level static resolves first in the type rules, as it
does in the lowerer and the emitter; `ilSretKey` and the printer read the record;
`ConstParams` tracks the bound names of a function, class and lambda and skips and never
rewrites a call a binding shadows. A plain call's record carries its answer: a
declaration `declAt` with `packageName`, a native's `symbol`, or no declaration (a builtin
conversion, a callable value, a generated helper) - the `findFunction`, `functionPackage`
and `sret` fallbacks, `receiverFnByName` and `ilMemberDeclaration`'s lookup go, with the
tables nothing else reads (`plainFunctionNames`, `receiverFnNames`, `functionPackage`,
`findFunction`, `findReceiverFnByName`). `callTarget` settles the `@SmGen("kt")` pair on
the one non-native declaration; the Opt/Res surface rename moves into the extraction's
spelling target; an explicit generic callee (`peek<Int>`, `width<Str>`) carries its
package or symbol on the body (`IlBody.namePackages`/`nameSymbols`) for the Generic arm; a
source call to a `<f>Task`/`<f>_smResult` helper takes the suspend function's package. New
case `stress/callable-sret`.

*Slice 2 - the operator lookup and the re-lowered units.* The `ilOperatorFn`/
`ilFindExtensionFn` lookup in the spelling (`IlEmit.SetIndex`, `IlPrint`'s index and binary
operators) and the `IlConstScan` re-lowering of machines, tasks and static initializers
(cache them too so nothing is lowered twice).

**Step 5's slice-1 record (2026-12-28).** Landed: *the callable value is the callee, and
the record answers the plain call's spelling.*

- *What changed.* `SemInfer.callReturn` resolves a callable local, then a callable
  file-level static, before any declaration or type name. `IlMethod`'s record answers:
  `IlPrintCall`'s Name arm takes the target declaration, the package (`packageName`) and
  the symbol from the record; `IlEmit.ilSretKey` reads the record's `declAt`, `symbol` and
  the declaration's package for a member, and answers "" for a call with no declaration (a
  callable value, a builtin conversion, a generated helper) and for a static call;
  `ilMemberDeclaration` and the `receiverFnByName` arm go; the emitter's `findFunction`,
  `findReceiverFnByName`, `functionPackage`, `plainFunctionNames` and `receiverFnNames` are
  deleted. `callTarget` settles the `@SmGen("kt")` pair (a native declaration beside the
  generated Simse function) on the one non-native candidate, as `KtGen.kt` says the call
  binds to, and its leftover `ct disamb` trace is deleted. The Opt/Res surface rename is
  asked at extraction (`optResMemberName`), so the record's declaration is `simse_optValue`
  (the 2 `ilMemberDeclaration` hits). An explicit generic callee (`peek<Int>`,
  `width<Str>`) records its declaration's package or a native's symbol in
  `IlBody.namePackages`/`nameSymbols` (`noteExplicitCallee`), the Generic arm reading them;
  a source call to a generated task helper (`workTask`, `tellTask`) takes the suspend
  function's package (`taskHelperPackage`). `ConstParams` is scope-aware:
  `cpCollectBound`/`cpAddBinding`/`cpCopyBound`/`cpOpensScope` track a function's, class's
  and lambda's bound names; `cpGather`, `cpCallIndex`, `cpHasFoldCall`, `cpRewriteCalls`
  and `cpRewriteFoldDecl` skip and never rewrite a call a binding shadows. New case
  `stress/callable-sret` pins the type rules, the ABI and the argument the fold dropped.
- *The fallbacks after.* The `--diagnostics il` fallback traces are gone (no lookup left
  to count): the 3,149 calls (and the uncounted Generic-arm lookups) are answered by the
  record or the body's name tables. The lookups that stay are `ilOperatorFn`/
  `ilFindExtensionFn` for a record-less op and `CgEmitType.staticCallSymbol` for the reach
  walk.
- *Emission.* The new compiler emits the slice-6 tree byte-identically to the old one
  (123,027 lines, 4,168,666 bytes), so every removed lookup answered nothing on the
  compiler. The corpus moves four cases: `stress/statics-init`, a golden re-pinned and
  classified - `plusBase(2).toString()` is now typed by the rules (a callable static's
  return), so the result is a `Str` and stays a named temporary by the record-fold rule
  instead of folding as an untyped call; same stdout. Three cases fold a constant
  parameter they used to decline (`stress/task-condition` and `stress/yield-for`'s
  `total(n)`, `stress/yield-span`'s `views(n)`): the old name-level value-use walk read a
  prelude local (`resources.kt`'s `views`, ...) as a use of the program's function of that
  name; the scope-aware walk ignores the shadowed local, so the call folds (same stdout,
  no golden).
- *Held to behaviour.* Corpus 242/242 under `--verify-il` with the goldens on, and
  242/242 with `--no-for-walk --verify-il`; the self-compile under `--verify-il` is clean
  (no stderr bytes), and the fixed point holds at 123,297 lines (4,176,085 bytes), from
  123,027 lines (4,168,666 bytes).

**Step 5's slice-2 record (2026-12-28).** Landed: *the operator records answer the
spelling, and the scan's lowerings are kept for emission.*

- *What changed.* `ilOperatorFn`, `ilFindExtensionFn` and `ilOperatorBinaryFn` are
  deleted: the index and binary operator spelling reads the value's record
  (`ilIndexOperator`/`ilBinaryOperator`), and a record below 0 is the built-in spelling.
  `SetIndex` carries the `get` operator's record beside the `set` one
  (`LinearFormSig.kt`, `LinearFormStmt.kt`): the extraction asks `get` only when no
  `set` exists, the emitter uses it for the read-only refusal and hands it to the
  built-in target's index spelling. The local compound assignment records the native
  `plusAssign` first, else the binary it folds to (`operatorRecord(binOp)`), and the
  emitter's compound fold passes that record instead of building a record-less binary.
  `IlConstScan` now keeps every lowering it makes: the task (`ilHeldTasks`), the machine
  (`ilHeldMachines`), keyed by function index, and each static initializer unit
  (`ilHeldStatics`) in group order; `emitTask`, `emitYieldable` and the static-init
  emitter take a copy (`ilTaskLowered`, `ilMachineMadeFor`, the held unit in
  `cgStaticInitBody`), so the held form stays untouched and no body is lowered twice.
  The static scan applies the emission's prelude reach filter so the groups line up.
- *Emission.* The new compiler emits the current tree byte-identically to the previous
  one (the 159 emitting corpus cases and the compiler's own C++), so no removed lookup
  answered anything and no cache changed a body. No golden moved. The compiler's own
  C++ is 123,289 lines (4,175,484 bytes), from 123,297 lines (4,176,085 bytes); the fixed
  point holds there. Corpus 242/242 under `--verify-il` with the goldens on, and
  242/242 with `--no-for-walk --verify-il`; the self-compile under `--verify-il` is
  clean (no stderr bytes).

**Step 6's reading (2026-12-28).** The owner's list's first open item: the out-parameter set
counts a local's read as a held function. What the code says.

- *The set, and what guards it.* `collectSretFns` (`CgCore.kt`) joins an eligible name only
  when no code holds that name as a *value* - a held value names the function unqualified
  (`items.sort(compareLessThan)`), and the callable's type converts against the by-value C++
  signature, so the ABI cannot change under it. What marks a name is `sretMarkValueUses`
  (`CgCore.kt`): every bare `ExprName` in every module's whole syntax that is not a call's
  callee - a local's read, a parameter's, a field's - and every name in a static initializer,
  callee or not (the comment's reason: the statics emitter, "a path the IL call rewrite does
  not touch").
- *The form holds the answer.* A bare name the lowerer reads as a value resolves through the
  receiver, `varIndex` (locals and parameters) and the file statics before anything else; only
  a name none of them binds reaches `noteValueName` (`LinearFormStmt.kt`), which records the
  resolution in `IlBody.namePackages`/`nameSymbols` - exactly a plain function or a native
  held as a value. A call's callee is spelled from its record and marks nothing. The bodies
  carrying those tables are the scan's: every emitted body is lowered once by `ilConstScanForm`
  (`IlConstScan.kt`) - plain bodies and destructors in `ilHeldUnits`, machines in
  `ilHeldMachines`, tasks in `ilHeldTasks`, the static initializers in `ilHeldStatics` - and a
  lambda's body is lowered by its enclosing body's lowering (`lambdaOf`), its `IlBody` in the
  same unit (`unit.lambdas`, `unit.closures[*].body`). Nothing between `collect()` and the scan
  reads the set, and its consumers - `emitFunction`'s head, `IlEmit.ilSretKey`'s rewrite, the
  protocol thunks - are all in the sections after: `collectSretFns` moves after the scan and
  reads the tables. `collectFreshHandles` stays where it is: the twins consult no `used`.
- *What the scan's skips cost: nothing.* Every body it skips is sret-ineligible - natives,
  unreached prelude bodies, union-generated, `main`'s misformed-args shape, a destructor whose
  class is gone. What the mark loses, on purpose: an unreached prelude body's hold (the syntax
  walk marked it; nothing emitted reads it), and a static initializer's *callee* names - the
  reason is stale, a static-init body being an IL unit now, its calls spelled through the same
  `ilSretKey` rewrite.
- *The defect's own workaround is in the tree.* `litTextDenotes`'s escape runs are
  `runValue`, not `run` - "a local's name, read anywhere, is marked like a function held as a
  value (`sretMarkValueUses`), and the driver's `run` then loses the out-parameter ABI"
  (`literals.kt`). The fix deletes the workaround with the walk.
- *What the counts must answer:* how many names the syntax walk marks that the tables do not;
  which of them guard an eligible function - each an ABI the defect kept by-value; where the
  emission moves on the corpus and the compiler's own C++.

*The slice.* `collectSretFns` reads the held bodies' name tables; `sretMarkValueUses` and the
module walk go; `runValue` is `run` again. Held to behaviour; the emission moves where the
defect kept an ABI by-value, every move read and classified, goldens re-pinned.

**Step 6's record (2026-12-28).** Landed: *the out-parameter set's value uses are the
bodies' own.* `collectSretFns` runs after the scan (`CgTask.kt`) and reads the held units'
name tables (`ilUnitValueUses`: a unit's body and its lambdas' - a lambda is lowered by its
enclosing body and lives in the same unit, keyed by `IlClosure.bodyIndex`); the syntax walk
`sretMarkValueUses` is gone, and `litTextDenotes`'s escape runs are `run` again, the
workaround's comment gone with it.

- *The numbers* (a temporary `--diagnostics sret` count, removed with the measurement). Over
  the compiler's own roots: 797 eligible names, 2,579 the syntax walk marked, 26 the bodies'
  tables hold, 25 freed - `text`, `at`, `get`, `attribute`, `child`, `staticType`,
  `typeName`, `type`, `machineName`, `pointee`, `packageName`, `protocolDecl`, `entry`,
  `spelling`, `names`, `baseText`, `receiverPattern`, `valueType`, `slotTypeText`, `take`,
  `fmtParts`, `container`, `asyncName`, `infer`. The false marks are ordinary reads: the
  prelude's `view` (`rtl.kt`, a member of the list wrapper) and `at` (`StrView.kt`), and
  common locals (`text`, `type`) whose every read marked the name for *every* program.
- *The emission.* The compiler's own C++ 123,348 -> 123,478 lines by the old compiler on the
  same tree (770 lines in the diff, 450 insertions and 320 deletions, all the sret form: a
  prototype, its definition, its call sites). The corpus: 150 identical, 9 moved, 83 refused
  by both (`emitcmp.py`); each of the 9 is that one classified shape - a heavy-returning
  function the program or the prelude also named a local after: `Tray.view`
  (borrow-provenance), `texts` (collections), `cells` (span-place), `text`/`at` (json-read),
  `attribute`/`child` (xml-module, xml-parse, minui-dispatch, minui-layout, minui-xml). Four
  goldens re-pinned, read before they were pinned: same values, the destination the out
  parameter now (`held = ns1_view(self)` is `ns1_view(&held, self)`).
- *Held to behaviour.* Corpus 242/242 under `--verify-il` with the goldens on, and 242/242
  with `--no-for-walk --verify-il`; the self-compile under `--verify-il` is clean (no stderr
  bytes), and the fixed point holds at 123,478 lines (4,180,545 bytes), from 123,289 lines
  (4,175,484 bytes).

**Step 7's reading (2026-12-28).** The small open item: *a plain name that resolves to
nothing is silent.* The probe: `zzz(3)` is refused by name (`unknown function 'zzz'`, the
closest-name hint beside it), and `b.nothere` on a `Box` (`Box has no member 'nothere'`) -
but `println(zzz)`, a bare name read as a value that nothing answers, compiles clean and
spells `(zzz)` raw into the C++ (`simse_println((zzz), stdout)`): cl.exe's `C2065`, rows
away from the source.

- *Where it falls through.* `checkLocalInScope` (`SemaLocals.kt`) is the checker's arm for
  every bare-name expression: not a local in scope, not a compiler-named `_sm_` slot, not a
  local declared later ("used before its declaration"), not one whose block ended ("not in
  scope here") - and then `checkBareField`, which reports only the field of the enclosing
  class named bare. When it declines, nothing reports: the deliberate "the emitter and C++
  have their say, as before (the linear-form plan's step 12)".
- *The check's own question exists.* `moduleAnswers` - a function any package declares (a
  bare call resolves program-wide), a type or a type parameter, and, by the oracle, a
  file-level val or an enum's own name. `analyzeExpr`'s call arm handles the callee itself
  and returns - a callee never reaches `checkLocalInScope`, so `zzz(3)` keeps its one
  diagnostic and the new report cannot double it.
- *What the report must not break.* A name the emitter knows and the checker's tables do
  not: the generated task helpers (`isTaskFactoryName` is the call check's own exclusion) -
  but as a bare *value* the program was broken before this (the C++ refused it), so the
  report is the better answer, and the corpus and the self-compile judge. Valid programs
  emit byte-identically: the check only refuses, so no golden can move; the compiler's own
  C++ moves by the check's own source lines alone.

*The slice.* `checkBareField` answers whether it reported; the fall-through asks
`moduleAnswers` and reports `unknown name` with the same closest-name hint the unknown
function and the unknown type give. `stress/diagnostic-unknown-name` pins it.

**Step 7's record (2026-12-28).** Landed: *a plain name that resolves to nothing is
refused by name.* The checker's arm for a bare-name expression (`checkLocalInScope`) asks
its questions in order - a local in scope, a compiler-named `_sm_` slot, a local declared
later or one whose block ended - then `checkBareField` (the field named bare in a method,
`Bool` now), then `moduleAnswers`, and reports `unknown name '<x>'` with the closest
declared name hinted, over the declared functions and the visible types
(`diagUnknownName`, beside the unknown-function's).

- *What the reading's probe said, after.* `println(zzz)` is refused at the name
  (`unknown name 'zzz'`); `zzz(3)` keeps its one diagnostic (`unknown function`, the call
  check's own - a callee reaches the scope check by `analyzeCall`'s walk and leaves the
  report to it, `inCallee`); `b.nothere` keeps the member report; a callable value, a
  builtin conversion and `print`/`println` compile (`semaIsBuiltinType`/`semaIsBuiltinCall`
  in the gate).
- *Two legitimate shapes the first cut refused, both answers the checker already held.*
  A cross-file `var` static (`Driver.kt` reading VerifyIl.kt's `ilVerifyReports`): the
  oracle answers a file-level *val* only, and the statics table (`globalStatics`) was the
  answer - `declaresStaticAnywhere`, the bare-name scan `declaresFunctionAnywhere` makes.
  A `when` arm's bare label (`Members ->` in jsonnode): the desugar builds
  `<subject> == <label>`, the union-tag test (`expandUnionTagTest`) qualifies a bare arm
  name and reports a wrong one - its territory, so a comparison's right side keeps the
  scope diagnostics and leaves the report (`inCallee` again), and a `when` label is
  silent as before.
- *The two-build rule's cost, met twice.* The running compiler carries the previous
  build's check: once it refuses the tree, every later build fails on the self-transpile
  and the binary goes stale. Each iteration staged from the published bootstrap
  (`./build.bat --cpp ../simse_bootstrap/builds/simse_bootstrap.cpp --exe simse.exe`),
  built once, probed.
- *Held to behaviour.* Valid programs emit byte-identically: the check only refuses, and
  no golden moved. Corpus **243/243** under `--verify-il` with the goldens on, and 243/243
  with `--no-for-walk --verify-il` (`stress/diagnostic-unknown-name` the new case: a bare
  read beside its close cousin, the hint pinned); the self-compile under `--verify-il` is
  clean (no stderr bytes), and the fixed point holds at 120,622 lines (4,075,551 bytes),
  from 120,483 lines (4,070,938 bytes) - the check's own source the only change.

**Step 8's reading (2026-12-28).** The small open item: *a resource section is reached by
name.* The defect's own comment stands in the section it describes (`src/rtl/_res.md`,
`!liststorage`): "A section is reached by *name*, and `reserve` is also `Str.reserve`'s
(`listops`), so a program that formats a string spells this section's fifteen lines without
calling either of these."

- *The mechanism.* `collectNames` records a call's language name (`reserve`) and, for a
  name receiver, the receiver-typed symbol beside it (`staticCallSymbol`); the section-reach
  loop (`CgEmitType.kt`) marks a section reached when any of its res declarations has its
  language name *or* its symbol referenced - so `Str.reserve(count)` alone reaches
  `liststorage`, where `List.reserve` and `List.clear` are the whole section. The
  declaration's own reach, just below the loop, is already symbol-first
  (`HasNativeSymbol`): the section loop is the one place still name-based.
- *The fix.* The section loop reads the same rule: a declaration with an explicit symbol
  (`cgGeneratorArg(genArgs, 1)`) is reached by that symbol, the language name only when it
  carries none. `liststorage` then needs `simse_list_clear`/`simse_list_reserve` named -
  which a name-receiver call records (`staticCallSymbol`), and the flat map cannot be
  asked for (`reserve` is an extension native, so the flat map skips it deliberately).
- *The count.* No `.reserve(`/`.clear(` call on a non-name receiver exists in the corpus,
  the compiler's own sources or the modules - the one shape that could lose its section
  without losing its call does not exist; the harness's compile is the net for any the
  reading missed. `simse_list_append`/`simse_listOf` are in `listops`, so the programs that
  use lists keep nothing they did not use: the win is the string-building program that
  never calls either liststorage function.

*The slice.* The section loop goes symbol-first; `!liststorage`'s comment is made true.

**Step 8's record (2026-12-28).** Landed: *a resource section is reached by its symbols,
and the Opt machinery is spelled only where a program uses it.* Three parts, the last two
found by the first.

- *The section loop is symbol-first* (`collectProgramNames`, `CgEmitType.kt`): a `res`
  declaration with an explicit symbol reaches its section by that symbol, the language name
  only when it carries none - the rule the declaration's own reach below it already made.
  `collectNames` records the receiver-typed symbol of a member call on a *local* or an
  *expression* receiver too (`reachLocalTypes`, else `cgOracleTypeIn`), which it recorded
  only for a type-name receiver (`Resources.get`): an extension native's name is in no flat
  map, so the symbol is the one record of which section a call means. A reached
  declaration marks its section, so the fixpoint reaches the section's siblings and their
  signatures' types (`sectionsBefore` in the change test).
- *What that exposed, and the TryParse.* With sections reached by symbol, 110 corpus
  cases lost a uniform 350 lines - the `Opt`/`Res` machinery - and one did not compile:
  `strops`' text names `Opt<Float64>` in `simse_str_toFloat`'s signature, and `dictops`'s
  in `simse_dict_get`'s, so a section's text *is* the coupling: every string-building
  program spelled `strops` (and so the Opt machinery) without parsing a float, and every
  `insert`/`contains` user spelled it without a `get`. The owner's word: a TryParse shape,
  a version without `Opt`. So: `Str.tryToFloat(*out): Bool` is the native (`strops`,
  `std::strtod`, no `Opt` in its signature), and `toFloat(): Opt<Float64>` is a body over
  it, reached - and spelling its `Opt` - only where a program parses a float. `get` keeps
  its native and its signature, in a section of its own (`dictget`, the `liststorage`
  split again): a body over `getPtr` was tried and refused - a generic member body does not
  resolve at the lowering, and the call fell to the C++ container's own `get`.
- *Found on the way.* An extension body's receiver is the dot form (`fun Str.toFloat()`):
  in the natives' `this:` form the call falls to the C++ member (`'toFloat': not a member of
  'SmString'`). A pointer parameter takes the local *directly* (`this.tryToFloat(value)`):
  the argument converts against the parameter and spells `&value`, where `&value` written
  is the counted reference, spelled a `makeRef` box the native wrote through and lost.
  `stress/smgen-cpp` names the new symbol (`simse_str_tryToFloat`, its `parse` through a
  `*Float64`), and pins that reaching `strops` spells no `Opt`.
- *The emission.* The corpus 233,050 -> 204,694 lines over the 159 emitting cases
  (-28,356, -12%): 81 cases move by the Opt/Res block alone, each read (a structural
  compare beyond the block and the two natives: identical); `liststorage` leaves the
  string-building cases; 31 goldens re-pinned (27 from the compare, 4 whose old goldens
  carried dead `struct Opt;`/`Res` forwards). The compiler's own C++ 120,622 -> 120,694
  lines (4,078,161 bytes): `toFloat`'s body and `dictget`'s text.
- *Held to behaviour.* Corpus 243/243 under `--verify-il` with the goldens on, and 243/243
  with `--no-for-walk --verify-il`; the self-compile under `--verify-il` is clean (no
  stderr bytes), and the fixed point holds at 120,694 lines (4,078,161 bytes), from
  120,622 lines (4,075,551 bytes).

**Step 9's reading (2026-12-28).** The hole step 8 met: *a `this:`-form extension body
does not resolve at its call site.* `Dictionary.get` as a body (`fun get<K, V>(this:
Dictionary<K, V>, key: K)`, over `getPtr`) lowered and emitted its body right - the IL dump
showed `place = self.getPtr(key)` and the body spelled `get(Dictionary<K, V>* self, K key)`
- and the call site's record was a `Method` with the right arity; yet `counts.get(word)`
spelled as a raw C++ member access (`C2039`).

- *The two forms, in the facts.* An extension is written two ways: `fun Str.trim()` (the
  dot form) and `fun size<T>(this: List<T>)` (the `this:` form). `SemFnFact` keeps them
  apart - the dot form's `receiver` filled from `CgFn.receiver`, the `this:` form's
  *empty* with `isExtension` true (`semExtensionReceiver` reads the first `Param` named
  `this`; `paramCount` is the params less it). The prelude's every generic method on a
  builtin is the `this:` form (`append`, `size`, `insert`, `keys`, ...); no dot-form
  generic exists anywhere.
- *The checker and the lowerer disagree.* `tcReceiverDeclaresName` (`TypeCheck.kt`) reads
  the `this:` form's receiver from the parameter (`fact.receiver` empty and `isExtension` -
  `semExtensionReceiver(fact.decl)`); `spellingTarget` (`LinearFormExpr.kt`), which fills
  the record's `declAt`, skips it (`xmlIsEmpty(fact.receiver)` -> `continue`). So the check
  passes, `declAt` is -1, the printer's `declared` is -1, and a call that resolved falls
  past the `qualify(fn.packageName, fn.name)(receiver, args)` arm to the member spelling.
  Natives never met it: `fact.isNative` skips them first, and their symbol is the record's.
- *The dot form for generics is a second, separate hole, left.* `fun List.firstOr<T>(...)`
  written by a program is refused twice - `List has no method 'size'` *inside* its own body
  (`this.size()` on the generic receiver) and `List<Int> has no method 'firstOr'` at the
  call: the dot form's receiver pattern is `List<T>` and the unification against it fails
  where the `this:` form's succeeds. Not this slice's: nothing writes it, and the fix is
  in the parser's receiver or the unifier, not the spelling.

*The slice.* `spellingTarget` reads a `this:`-form extension's receiver the way the checker
does; `Dictionary.get` becomes a body over `getPtr`, its `dictget` section gone; a stress
case pins a program's own `this:`-form generic body over a native.

**Step 9's record (2026-12-28).** Landed: *a `this:`-form extension resolves like the dot
form's, in the oracle, the lowering and the walk.* Two holes, both the dot form read alone.

- *The first, the spelling.* `SemFnFact` keeps a `this:`-form extension's receiver in its
  first parameter (`receiver` empty, `isExtension` true). The checker read it there
  (`tcReceiverDeclaresName`); eight other sites read `fact.receiver` alone and skipped the
  declaration: the record's `declAt` (`spellingTarget`), the type rules' `memberReturn`,
  `operatorGetReturn`, `operatorBinaryReturn` and `implicitThisReturn`, the lowering's
  binary-operator view fallback, and the for-walk's receiver match and `get` operator. One
  rule now, `semFnReceiverPattern(fact)` (`TypeCheck.kt`), read by all nine. The symptom:
  the body emitted right and the call site fell to the C++ member spelling (`counts.get(word)`,
  `C2039`), and a member call on its result lost its type (`.value()` on an unknown).
- *The second, the oracle's `this`.* `bodyContext` (`LinearFormFrame.kt`) set the lowering's
  `selfType` from `IlFunction.receiver` - the dot form's - where the frame's `self` *slot*
  already read both (`this:` parameter or dot receiver). So the oracle typed `this` as
  nothing in a `this:`-form body, `spanOf(this)` was a `Span<?>`, the `for`'s machine `..?`,
  and `for (x in this)` failed its loop variable as untyped. `ilFunctionReceiver(fn)` is
  the one rule for both sites. The symptom: `internal: the body of 'ns1_total' is not
  expressible in the IL (the slot 'x' has neither a type nor an initializer)`.
- *Found on the way, and left:* the dot form for *generics* (`fun List.firstOr<T>(...)`)
  is refused twice - `List has no method 'size'` inside its own body and
  `List<Int> has no method 'firstOr'` at the call: its receiver pattern `List<T>` fails the
  unification where the `this:` form's succeeds. A third hole, in the parser's dot-form
  receiver or the unifier; nothing writes it, the prelude included.
- *`Dictionary.get` is a body* over `getPtr` (`rtl.kt`), the `dictget` section gone from
  `_res.md` - what step 8 tried and this makes possible. The emission: 154 corpus cases
  identical, 5 moved (`borrow-mutates-sort`, `collections`, `escape-viral`, `flow`,
  `strings`), the one shape `counts.get(word)` is `get(simse_addressOf(counts), word)`, a
  chained `.value()` through a named temporary (the call's result is a record, kept named
  by the record rule); same calls, same values. 5 goldens re-pinned.
- *The case.* `stress/extension-this-generic`: a program's own `this:`-form generic body
  over the container's natives, its result chained, and a `for` over `this` - refused by
  the compiler before at the `for` (`the slot 'x' has neither a type nor an initializer`),
  and running here (`3`, `true`, `false`, `6`, `1`).
- *Held to behaviour.* Corpus 244/244 under `--verify-il` with the goldens on, and 244/244
  with `--no-for-walk --verify-il`; the self-compile under `--verify-il` is clean (no
  stderr bytes), and the fixed point holds at 120,725 lines (4,079,185 bytes), from
  120,694 lines (4,078,161 bytes).
- *The goldens.* 37 re-pinned: the 5 `get` cases above, and 32 whose old goldens carried
  the Opt machinery *absent* - a `get` call spelled by the native's symbol had reached
  `Opt` only by step 8's name-based accident; now the body's return type reaches it, as the
  program's own `.hasValue()` on the result requires. Each read: the diff is the `get`
  respelling and the Opt/Res block (`return *this;`, `setValue`, ...), and nothing else. So
  the corpus's emission is 233,790 -> 234,843 lines over the 160 emitting cases: step 8's
  -28,356 stands where no `get` is called, and the 32 are the Opt they had under-reached.

**Step 10's reading (2026-12-28).** The migration plan's first slice: *FoldMath becomes two
fold rules on the form.* What the reading says.

- *The pass today.* `src/parser/FoldMath.kt` (650 lines), a whole-program AST→AST rewrite
  before sema, two rules: the math identities (`sin(±0)` is that zero sign included,
  `cos/cosh/exp(0)` is `1.0`, `log/log2/log10(1)` is `0.0`, `sqrt(0)`/`sqrt(1)`,
  `abs(-<float literal>)`, `pow`'s C99 identities - `pow(x, ±0)` is `1.0`, `pow(<float
  literal>, 1)` is that literal, `pow(1, y)` is `1.0` - and `atan2(±0, 1)` is that zero)
  and the division peephole (`x / <float literal that is an exact power of two>` is
  `x * <the reciprocal>`, `k ≤ 27`, sign travelling, never an integer `/`). The gate is
  name-level: a name folds only while every declaration of it is the math module's
  body-less `@SmGen` wrapper (`simse_math_*`). The prelude is not rewritten.
- *What the form already holds.* A call's record carries the wrapper's C++ symbol
  (`simse_math_sin`, step 4's `nativeSymbols`) - the gate becomes per-*call* and exact,
  where the tree gate was name-level and refused a whole name when any declaration of it
  was the program's own. The arguments are pool literals, substituted into the operands by
  the round before `ilFoldOp` runs (a literal-valued local stands for its literal - the
  tree pass needed the literal in source, so `val d = 2.0; x / d` folds now and did not).
  `ilFoldOp` already has the two arms' shapes: the `toString` call fold (a `Call` whose
  record names it, answered whole with a literal) and the two-literal `BinaryOp` fold
  (`Float` is an `IlLiteralKind`, deliberately unfolded until now).
- *The two rules, on the form.* The identity fold extends `ilFoldOp`'s `Call` arm: a
  `Function` record whose `symbol` is the wrapper's for its name (`ilMathSymbol`, the pair
  table), the arguments literal, the table's answer a `SetVar` of the float literal
  (`pow(<literal>, 1)` answers the argument's own pool operand). The division peephole is a
  `BinaryOp` rewrite: symbol `/`, the right operand a *float* spelling (a dot - an integer
  `/` never qualifies), `ilPow2Reciprocal` answering, and the operator record `-1` (the
  built-in spelling - a declared-operator division keeps its call, where the tree rewrite
  pre-sema would have redirected it). Both run in the round, to the fixed point.
- *The one behavioural delta, known.* The tree fold removed a folded call before the
  reach, so a program whose every `sin` call folded spelled no wrapper. On the form the
  reach records the call (`collectNames` reads the syntax), so the wrapper's declaration is
  emitted - `fold-math`'s golden gains the `cos`/`pow`/`log` wrappers (`sin` was already
  reached by its unfolded `sin(0.75)`). Values, stdout and the C++ arithmetic unchanged.

*The slice.* The rule helpers move to `ConstIl.kt` (`ilMath*`, the text predicates verbatim),
`ilFoldOp` grows the two arms, `FoldMath.kt` (650 lines) and its driver call go, the math
module's comment and `impl_specs/fold-math.md` name what holds the rules now.

**Step 10's record (2026-12-28).** Landed: *the math folds are rules on the form.*
`ConstIl.kt` holds the rule helpers (`ilMathSymbol`, the three function classes, the text
predicates, `ilPow2Reciprocal` - verbatim from the tree pass) and `ilFoldOp` the two arms:
the `Call` arm answers a wrapper call whose arguments are literals with the `SetVar` of
the float literal (`ilMathFold`'s table; `pow(<literal>, 1)` answers the argument's own
pool operand), and the `BinaryOp` arm rewrites `/` by an exact power of two to `*` by the
reciprocal, the built-in operator spelling only. `FoldMath.kt` (650 lines) and its driver
call are deleted; `impl_specs/fold-math.md` and `modules/math/api.kt` name what holds the
rules now.

- *The two-build find.* The division rewrite's operands spell differently - the operator
  is a `Text` operand (a positive pool index), the reciprocal a literal `Value` (the
  encoded negative) - and the verifier caught each the once I had it wrong: a negative
  in the `Text` slot ("a text operand out of the pool"), then a positive in the `Value`
  slot ("a value operand neither in the frame nor in the pool"). `ilPoolEnter` is the
  positive add-or-find the rewrite uses.
- *The gate, more precise than the tree's.* Per call, on the record: a program's own
  same-named `sin` never folds and the module's always does, whatever else is declared -
  where the tree gate refused the whole *name* on any doubt. And the round's literal
  substitution feeds the rules, so `val d = 2.0; x / d` folds now, where the tree pass
  needed the literal in source.
- *Held to behaviour, emission byte-identical.* Corpus 244/244 under `--verify-il` with
  the goldens on, and 244/244 with `--no-for-walk --verify-il`; **no golden moved** - the
  reading's predicted delta (a `libm` section whose calls all fold, now emitted whole)
  does not exist on the one case that exercises the folds: `sin(0.75)` had already
  reached the section, and a section is spelled whole. The compiler's own C++ is
  120,193 lines (4,062,532 bytes), from 120,725 lines (4,078,161 bytes) - the deleted
  pass's 650 lines outweigh the rules' ~250. The self-compile under `--verify-il` is
  clean (no stderr bytes), and the fixed point holds there.

**How each slice is validated.** `bun build.js --fast`; the corpus both passes under
`--verify-il` (goldens on the first); the self-compile under `--verify-il` with no stderr
bytes; the fixed point (`e1.cpp` = `e2.cpp`); for a lookup slice the emission comparison
before any re-pin (`emitcmp.py`: the 156 emitting corpus cases and the compiler's own
C++); for `ConstGlobals` the table dump old against new. One validated commit per slice;
`bun tools/iterate.js --full` and a bootstrap refresh at a working milestone.

**Step 11's record (2026-12-28) - the escape table on the form, and its audit.** Landed at
`287667c`: `src/linear/EscapeIl.kt` and `src/codegen/IlEscapeScan.kt` build the retention
table from the held units' ops right after `ilConstScanForm`; `src/parser/EscapeParams.kt`
(677 lines) and `epAnalyze` are gone. The corpus is 244/244 with the goldens on and no golden
moved, the self-compile is clean under `--verify-il`, and the fixed point holds.

- *The audit a byte-identical corpus cannot make.* No emission moved, so no test exercised a
  verdict that changed. The two tables were dumped over the 244 cases (`--showEscape`, the
  compiler at `0e3c96a` against `287667c`) and every row where the new table says `Clean`
  and the old said `Escapes` was read (84 distinct rows, plus the 369 names only the new
  table has a row for). None is a hole; each is one of four precision gains:
  - a value parameter stored into a construction (`createUser`, `smRect`, `rangeTo`). The
    old pass ran after `BorrowParams`, so a value parameter rewritten to `*T` read as a
    handle, and any store of it escaped; the scan reads the declared type, and a value
    copied into a field is a copy.
  - an address passed on (`&c[i].name` to `takesPtr`). The old pass escaped the base at the
    `&` wherever the address went; the provenance follows the address temporary and the
    callee's own row decides.
  - an implicit dereference and copy (`cursor.step(word)` on a `word: *Str`): the form
    spells `copy(word)`, a value of its own.
  - a machine's receiver (`iter`, `toPtrs`): `yield *this[i]` addressed it syntactically;
    the instance lives in the caller's frame whether the pointee is a box or a slot.
  The names only the new table carries (`get`, `append`, `sort`, the natives, the `*Task`
  factories) are `Unknown` - the conservative kind - except the union accessors, trusted
  by their mark as the old pass intended.
- *Found and left: an overloaded operator is a call, and its operands are no events.* A
  declared `plus`, `get`, `set` or `compareTo` receives its operands as a `BinaryOp`, a
  `GetIndex`, a `SetIndex` or an `IndexAddr` operator record, and neither scan asks the
  operator's row - the old pass read a `ExprBinary`'s children as reads, the new one has no
  arm for the record. It takes an operator function with a handle parameter that it retains,
  and the lowering copies most operands first (`copy(b)`), so the pointer it would keep is
  the copy's. Left with its measure: the table is name-keyed, so making the operands events
  would turn every `a + b` on a declared `plus` `Unknown` wherever any `plus` in the program
  has an unproved receiver - a loss on all users for a hole with no user. The real fix is a
  row per declaration (the record's `declAt`), which is the table's redesign, not a patch.

**Step 12's reading (2026-12-28).** The migration plan's third item: *the async coloring
reads the form.* Today `src/sema/Async.kt` (195 lines) colors by a walk of the syntax -
`asyncCallees` spells every call's *name* (`f` or `.f`), `asyncColor` grows the colored
names from the declared `suspend` seeds - and `CgTask.kt` reads it three ways: a
declaration that merely shares a colored name owns the color only if its own body spells a
colored name (`asyncOwnsDecl`, the same walk again), every call *site* in a task's body
suspends by the name it spells (`LinearFormCall.kt:678`), and a suspending function's name
used as a value is refused by a walk of every node of the program (`asyncRefuseAsValue`).

- *The circularity the estimate missed.* The scan already asks the coloring:
  `ilLowerForScan` lowers a colored body as a task (`IlConstScan.kt:51`), and the task
  lowering asks `asyncFns` at each call. So the held units cannot feed the coloring as they
  stand. The way through: the scan lowers *every* body plainly, the coloring reads the
  calls the lowering resolved (`callTarget` - a declaration's index, exact where the name
  walk approximates), and the colored bodies are lowered again as tasks, after it. A
  suspending body is lowered twice; nothing else is.
- *What the order pins.* `collectAsync` runs before the string and resource tables because
  it reaches `simse_tasksFinish`; the reach stays early, as the one-line fact it is (an
  emitted free function declares `suspend`). The task helpers (`addTaskHelpers`) grow
  `this.functions` after the scan then, so `ilHeldUnits` grows with them.
- *What exactness changes.* A third function calling the *plain* `at` of
  `suspend-name-collision` is a task today and stays plain; a lambda's call no longer colors
  its enclosing function (a lambda in a task is refused anyway: `unsupported type
  '..._task::run_closure1'`, the probe at `build/s10/probe4`). Where the lowering resolves
  nothing (`targetAt < 0` - two declarations the arity alone does not choose), the site
  suspends by name as today.
- *Probes.* `--showAsync` is pinned by no golden; the value refusal is
  (`diagnostic-task-value`, `17:42` - the expression's own column, which an op must carry).

**Step 12's record (2026-12-28).** Landed: *the async coloring reads the form.* The coloring
is the held units' calls: it runs after the scan (`ilConstScanForm`), which lowered every body
plainly, and before `ilScanTasks`, which lowers the colored bodies as the tasks they become
(`CgTask.run`).

- *What the coloring is.* The seeds are the emitted `suspend` declarations - a program's own,
  or a prelude body the program reaches (`reachesPreludeBody`); the rule `asyncEmitted` made
  by name, per declaration now. The fixed point colors a declaration by its own calls: a call
  resolved to a colored declaration is the record's `declAt` - exact where the name walk
  approximated; a call the lowering resolved nothing for (two declarations the arity alone
  does not choose) suspends by the name it spells, a member's apart. A lambda's body is not
  its enclosing body's (`unit.lambdas` skipped): its calls color no enclosing function.
  `asyncFns` keeps the plain name a call site suspends by, to the owning declaration's return;
  the answer `emitFunction` and `ilScanTasks` lower a task by is `asyncColoredAt`, per
  declaration - `asyncMemberColored`, `asyncOwnsDecl` and the name-level walk (`sema/Async.kt`'s
  coloring, 163 of its 195 lines) are gone, and `asyncDeclared` stays: the seed's marker. The
  task runtime's reach is the one line the tables cannot wait for (`ilReachTaskRuntime`, where
  `collectAsync` stood), and the task helpers grow `this.functions` and `ilHeldUnits` after
  the scan.
- *The value refusal reads the form.* A suspending function's name used as a value is the use
  the lowering recorded (`noteValueName`, with where it stands: `IlBody.nameUseLines`/
  `nameUseCols`, the expression's own position - `diagnostic-task-value`'s `17:42` exact).
  `ilRefuseAsyncValue` reads the held units' name tables - plain bodies, machines, static
  initializers, each with its lambdas; the prelude's are not the program's own, as the walk
  over the syntax was not. The walk of every node (`asyncRefuseAsValue`, `asyncNamedAsValue`)
  is gone.
- *`--showAsync` dumps the emitter's coloring* - the driver's pre-sema block is gone (the
  dump had been the only reader of the syntax walk). A declaration is a row now, `.name` for
  a member; the dump runs where the coloring runs, so a program that fails before codegen
  dumps nothing, as `--showEscape` has always.
- *Probed, the lambda shape* (`repeat(3) { total = total + h() }` beside a `suspend fun h`):
  the compiler before made the enclosing function a task whose closure called the missing
  plain form - `C2039: 'run_closure1': is not a member of 'ns1_g_task'`, a cascade; this tree
  leaves the function plain and C++ refuses the call itself (`C3861: 'ns1_h': identifier not
  found`) - one error naming the defect where the cascade named the struct. Neither compiles.
- *Held to behaviour.* Corpus 244/244 under `--verify-il` with the goldens on - no golden
  moved - and 244/244 with `--no-for-walk --verify-il`. The self-compile under `--verify-il`
  is clean (no stderr bytes) and its emission is the fixed point's own byte for byte. The
  fixed point holds at 120,992 lines (4,080,731 bytes), from 120,857 (4,078,430 bytes).

## Where the work stands

The plan's order of work is in. The last commit before this file's own is `aebc972`; this file's
own changes two spellings in the compiler's own text - the driver's usage line says
`--prelude <dir>`, as the guide does, and a comment in the prelude is made true - and the
bootstrap with them. The published bootstrap (130,568 lines) is byte for byte the new compiler's
own emission. The full loop is green there: `bun tools/iterate.js --full` - 229/229 with the
goldens under `--verify-il`, 229/229 with `--no-for-walk --verify-il`, the fixed point holding.

**The walk is on by default** (`4c3a98f`): the driver takes `--no-for-walk`, and `--for-walk` is
refused as an option it does not know. The loop's two corpus passes are the walk's and the
walk-off's (`tools/iterate.js`, `tools/iterate/Iterate.cs`); the walk-off's compares no golden and
writes `stress/.work/nowalk/`. The flip was made on the owner's word to assume Linux as it is; the
readings it was decided on are in `for-walk.md`.

The session's commits, in order:

| | Commit | |
| --- | --- | --- |
| 1 | `4c3a98f` | the flip: the walk on by default, the flag gone; eleven goldens re-pinned and read |
| 2 | `887dd3a` | a link past the fold's depth is a named slot - a member chain of any length compiles; `stress/deep-member-chain` |
| 3 | `988d18d` | a prelude that is not there is refused by name (the fifth found item) |
| 4 | `143974d` | a corpus failure says what the run itself did, and the twin reads while it writes |
| 5 | `8de6c0b` | `stress/read-lines` writes its fixture beside the work folders |
| 6 | `d50ae82` | a literal passed to a counted-reference parameter is boxed from a slot of its own (the fourth found item) |
| 7 | `ae7e211` | an unused `val` initialised with `listOf` compiles (the first found item) |
| 8 | `83eff49` | a spawned task's own reference is dropped once, by the thread that finishes it - the twelfth found item's cause, in the task runtime |
| 9 | `d272156` | a `suspend fun`'s name no longer colors a prelude extension of it (the second found item) |
| 10 | `72c4479` | a suspending callee's effect is derived from what its body calls (the third found item) |
| 11 | `9bf40bc` | a member call no declaration of the receiver's type takes is refused (the sixth found item); thirty-three goldens by a `liststorage` section |
| 12 | `6c9c21e` | an enum's member report names the way its value prints (the tenth found item's wording) |
| 13 | `f618dde` | a store or an address an index read would lose is refused (the eighth found item) |
| 14 | `aebc972` | the emitter's span rule reads a span through its alias (the seventh found item) |

**The numbers.** The corpus is 229 cases, 54 with an emission golden. Ten cases were added:
`deep-member-chain`, `diagnostic-missing-prelude`, `literal-reference-arg`, `dead-val-list`,
`suspend-name-collision`, `for-walk-suspend-callee`, `diagnostic-member-undeclared`,
`diagnostic-enum-tostring`, `diagnostic-span-place` and `span-alias-write`, the one with a new
golden. The compiler's own C++ is 130,568 lines, 4.43 MB, by its own roots (`tools/roots.mjs`):
128,678 lines, 4.39 MB at the record this replaces. Every golden that moved was read by
classification before it was pinned: eleven at the flip, five by the runtime's text at `83eff49`,
thirty-three by the `liststorage` section, five by one spelling at `aebc972`.

**The statement optimizer moves onto the form** (2026-12-22, after the session's commits, on
the owner's decision: one pass at a time, and each statement pass deleted once its twin over the
instructions is measured to hold). Before it, fourteen functions nothing calls were deleted
(`f159a0c`; 130,265 lines). The form is what every body is spelled from, but a body is still
*projected*: `linLowerForEmission` lowers its statements, the finishing's loop finishes them
(the hoisting, the peephole, the flattening), and the form is extracted from what they leave.
The optimizer is on the form now (`src/linear/OptimizeIl.kt`), and `src/optimizations/` is gone
with the finishing loop's stage and the machine's re-clean. The design is `impl_specs/linear-il.md`, "The optimizer on the form" - the
facts a pass reads (`src/linear/OptimizeIl.kt`), and the passes in the order they run there.
Measured as each lands: the corpus's 151 cases that emit, against the compiler before.

| | On the form | The statement pass it replaces | Stands |
| --- | --- | --- | --- |
| 1 | the local merge, `src/linear/MergeSlotsIl.kt` - last of all the passes | `mergeLocals` | deleted; 247,327 lines against 248,371, twelve goldens read and re-pinned; 129,911 lines |
| 2 | dead stores and dead locals, `src/linear/DeadIl.kt` - first of all the passes | `deadStores`, `deadLocals`, and the use-def table only they read | deleted; 247,353 lines against 247,327 (a machine's dead fields stay - "What is left"), three goldens; 129,532 lines |
| 3 | the jump cleanup: a jump through a label that only jumps, a run of labels, a jump to the next label, code after a `goto` or a `return`, a label nothing targets | `threadJumps`, `foldLabels` | deleted; 247,353 lines, as they were - 146 cases identical, 5 renumbered; one golden; 129,667 lines |
| 4 | constants and branches: the expression folds, a local written once with a literal, a file-level constant, a branch on a literal | `foldAll`, `foldConst`, `foldBranch`, `FoldGlobals` | deleted; 247,036 lines against 247,353 (111 cases identical, 40 moved: 35 smaller, 5 as long), eleven goldens read and re-pinned; 129,509 lines |
| 5 | the folder goes - `linOptimizeBody`, the machine's re-clean (`emitMachine`), the `Optimize` stage of the finishing's loop | the rest | deleted; the corpus byte-identical, 151 of 151, no golden moved; 129,275 lines |
| 6 | the escape (retention) fixpoint, `src/linear/EscapeIl.kt`, driven by `src/codegen/IlEscapeScan.kt` right after `ilConstScanForm` over the held units | `EscapeParams.kt` | deleted; the corpus 244/244 byte-identical with the walk on and off, no golden moved; the self-compile under `--verify-il` is clean and the fixed point holds |

Escape analysis moved onto the form in the same push (2026-12-28): `epAnalyze` and
`src/parser/EscapeParams.kt` are gone, the retention fixpoint is `src/linear/EscapeIl.kt`, and its
inputs are the declarations plus the held units' ops (`src/codegen/IlEscapeScan.kt`,
`Emitter.ilHeldUnits`/`ilHeldMachines`/`ilHeldTasks`). The scan tracks each slot's provenance from
the parameter it roots at (address derivations keep the root, value reads drop it) so a call
argument, store, return or capture lands on the right declaration parameter; the declared handle
types still decide the store rule, and the receiver/`this:`/machine slot indexing is preserved.
The old table's trailing-Unknown row length quirk no longer hides parameters (rows keep the
declared width; `epKindAt` reads the same either way). The statement lowering itself
(`linLowerBody`, `Simplify.kt`, `ExpressionLowering.kt`) went in step 3 ("Step 3's slice-3 record"
above).

## What is left

**The linear form is finished** (2026-12-25). Every pass that ran on statements runs on the
form, the statement passes are deleted, and at each move the corpus's emission was read
against the compiler before. Nothing below is owed to it: finds from elsewhere in the
compiler, each with its size or its reason for being left.

Nothing is owed to the plan's order of work. What stands open, none of it this tree owed:

- **The statement optimizer's migration is done** - the table under "Where the work stands",
  four passes in five commits, the folder gone and the optimizer one driver
  (`ilOptimizeUnit`). What it taught, for the next pass that moves onto the form. Measure with
  the verifier on for every corpus case (`prep.sh <tag> --verify-il`), not by the self-compile
  alone: the first dead-store pass miscompiled seven corpus cases and the compiler, through a
  read no operand spells (`ilNamedCallee`), and only the loop's build refused it; the first
  general constants rule wrote `List<Str>{5}`, which the self-compile took and the corpus refused
  (`interp-dollar`). And a wrong value that still compiles is found only by running: a probe
  against the compiler before (`build/drop/probe_q/run.mjs`) found the divisor, and confirmed
  the narrow `Int`. The order is the passes' own on the form: a pass that drops instructions (the jump
  cleanup) lands after the one that removes what they leave (the dead stores).
- **Closed (2026-12-25) - a machine's dead field stores.** Found at the dead stores' move, 32
  lines over five cases: a local the program never reads was a dead store when the statement
  pass ran, before the machine was built; on the form it is `self->i = ...`, a `SetField`, and
  whether a field is read asks for every method of the class at once, while the pass sees one
  body. The machine answers it where it is made (`ilMachineDeadFields`: every method extracted
  once, as the closures were; `current` always read), and what it answers is left out of the
  struct and the factory and taken out of the methods (`ilDropDeadFieldStores`). A read is a
  `GetField`, a `FieldAddr` or a call as a method of `self` - the first cut missed the last,
  and the emission compare caught it. Today's measure was 6 lines over two cases, the rest of
  the 32 having gone with later work; one golden re-pinned.
- **Optimizations decided on the form** - the owner's ask once the form was finished
  (2026-12-25). Each is its own validated commit, measured by the emission's size and the
  bench, and the reading comes first. *The first is in:* an expression slot folds at its read,
  a conversion between the built-in scalars is a pure value, and a call's result folds into
  the next op where C++ sequences the call first (`ilScalarConversionOp`,
  `ilCallBearingFolds`, `src/codegen/IlSlot.kt`) - the compiler's own C++ 130,553 to 128,217
  lines, the corpus's emission 3.0% fewer, 53 goldens re-pinned after a classification, the
  bench rows unmoved; the record is `impl_specs/capability-matrix.md`. *The second is in
  (2026-12-26):* a call's result folds beside a variable no call can write (`i < c.size()`),
  and `--diagnostics il` now says, one count per reason, why any other typed temporary does
  not fold - the reading taken in the compiler, which is how the next rule is ranked: a scan
  of the dump had put a rule worth 21 sites first (it counted a slot's own `Declare` as a
  read). *What the count leaves, in order, over the compiler's tree:* 5,267 a record stays a
  named object on purpose (bench `graph`, step 5) - and that rule also keeps a record-typed
  call result named (`_sm_expr2 = toString(...)` then `println(_sm_expr2)`), a by-value result
  and not a copy; 1,174 an address (`Addr`) with a call between it and its read, 403 the
  address of a field, 78 of a static - an address does not change across a call, where a load
  does (474 through a pointer stay, rightly); 283 a call's result read later than the next op;
  239 a call still beside something that observes. *And how a bench row is read here:* the
  harness times a process spawn, 19 to 70 ms for one binary, so a row that moves is asked of
  a pinned run first (`pinab.mjs`); `interp` +57% and `scene` +19% in the harness were
  nothing pinned.
- **`Str + Char` without the fusion** - left open, on purpose. On the flag's path (`--no-concat`)
  `"a" + c` has no call: the prelude's `plus` takes two `StrView`s (`src/rtl/StrView.kt`) and
  a `Char` converts to none, so cl.exe refuses it (`C2664`, on `strings`); fused, the concat
  takes the `Char` as its byte. The fix would be a prelude `plus(StrView, Char)`, and a name
  reaches its whole family: nearly every program would carry that body for a hole only the
  flag has, in an operator the spec does not define for a `Char` ("`+` concatenates `Str`").
  If the flag is ever run by the loop, this is the first thing it will ask for.
  **Closed (2026-12-27):** the flag is gone, and the unfused path with it - the fusion has
  no off switch - so the hole has no way to be met; `stress/interp-separator`, the one case
  that ran unfused, runs fused.
- **The out-parameter set counts a local's read as a held function** - found 2026-12-25, at
  the separator's fix. `sretMarkValueUses` (`src/codegen/CgCore.kt`) marks every bare
  `ExprName` that is not a call's callee, a local's read included, and a function whose
  *name* is marked keeps its by-value ABI: the new function's local `run` turned the driver's
  `run` by-value (`Res<Str> ns1_run(...)`, 13 lines fewer in C++ and one copy more at run
  time). Harmless - it only declines an optimization - and it means a common local name
  (`value`, `run`, `text`) silently declines it for a program's function of that name, in
  any package (the prelude's functions are never in the set). The mark needs the scopes'
  answer (a name a local binds is not a function held), which the emitter's syntax walk does
  not have.
- **Closed (2026-12-25) - an interpolation's separator is chosen against the decoded text.**
  On the flag's path `"A \x40 tail ${n}"` printed its template unfilled (`A @ tail @`): the
  desugar chose `@` because the source's bytes held none, and the pool decodes the template
  before the runtime counts. `litTextDenotes` asks the question of the text, escapes
  decoded, and an escape whose byte cannot be said counts as denoting. One corpus case's
  emission moves by one byte (`interp-dollar`); `stress/interp-separator` runs the shapes
  with the fusion off (`compiler-args`), and `stress/diagnostic-interp-separator` the refusal
  a text that denotes all six candidates now gets - where the fusion alone used to answer it.
- **Closed (2026-12-23) - an item a stringification builtin takes is its text**, fused or
  not. Met at the constants' move, and on the compiler before it too: `fmtStr("x|y", 5)`
  printed `x|y`, `"x${5}y"` printed `x@y`, `"$f"` with a `Float64` did not compile, and
  `fmtStr(tpl, twice(a))` printed its template - the item stood raw in a `List<Str>`, which
  C++ read as a count. Nothing in the corpus or the compiler's own sources holds a wrong
  shape (the 34 calls the runtime answers between them all pack `Str`s), so the emission is
  byte-identical, 151 cases of 151; the shapes were found by a probe, one program per item
  type, fused and unfused (`build/pack/probe.mjs <compiler>`: 50 rows run and the fused and
  the unfused answer alike, six refused at the item - the two enum rows joined at the commit
  after, an enum being its value), and `stress/interp-items`
  and `stress/diagnostic-interp-item` pin them. The rule sits in the three layers that meet
  an item (`impl_specs/linear-il.md`, the `Pack` bullet): the extractor makes an item of a
  type no concatenation appends its `toString`, a member call like any other; the constants
  pass makes a literal riding on the pack its text; and after the fusion a pack left for the
  runtime has each item of a part type made a one-part `Concat`, the write the fusion itself
  makes of it. The first cut put the *list's* check on the lone list argument (`"$xs"` with a
  `List<Int>`: "the argument is a `List<Int>` and the parameter wants a `*List<Str>`", at the
  call); a lone argument is an item unless it is a list of `Str`s now (`packStart`), and the
  report is the member's, at the item. The corpus is 231 cases, 54 with an emission golden;
  the compiler's own C++ is 129,816 lines, 4.39 MB. **Found on the way:** the concat preamble
  declared a count temporary for a `Bool` part, which is written through `strBoolView` and
  used none (`ilConcatPoolOf` counted `Bool` with the numbers: `C4101 '__sm_catC0'` on the
  compiler's own `linLowerForEmissionInner`) - closed in the commit after, six declarations
  over the compiler and the corpus, one golden re-pinned (`raw-ptr-handle`). **Found on the
  way:** on the flag's path (`--no-concat`, which the loop does not run) a template whose
  *text* held its separator through an escape (`"esc \x40 sep | tail ${n}"`, `interp-dollar`)
  had two at run time and was answered by the runtime's count rule - closed 2026-12-25
  ("What is left"); `Str + Char` has no call without the fusion (`plus(Span<Char>*, char)`,
  `C2664` on `strings`) and is left, with its reason there; and `ai/language.md`'s one-line
  class example named a field bare (`Point(x+dx, y)`), which the compiler did not resolve -
  the example spells `this.` now and the compiler reports the bare name (2026-12-25).
- **The Linux run.** The flip was made without it, on the owner's word to assume Linux as it is. On
  the machine that has it: clone both repositories, build by `docs/building-on-linux.md` (the twin
  there skips the build step and tests the compiler as built), and take the readings with no
  change to the sources - the corpus with the walk forced off (`bun tools/stress.js --compiler-arg
  --no-for-walk --compiler-arg --verify-il --no-emission-golden --work-sub nowalk`), the transpile
  timed as `tools/bootstrap.js` times it, and the fixed point, which `iterate --full` checks. No
  WSL is installed here (`wsl.exe -l` says so; installing it is the owner's call, not a
  session's).
- **105 loops are not of the walk's shape** (a stepped range, a machine's own iteration), and the
  contract keeps a real iterator's machine (`for-walk.md`) - each a plan of its own if one is
  wanted.
- **Open, small:** the machine's two speeds (below), the cause not found; a plain name that resolves
  to nothing is silent (a field of the enclosing class named bare is reported since
  2026-12-25; any other is still cl.exe's); the compiler's time is square in a body's nesting depth; the
  out-parameter set counts a local's read as a held function (under "What is left"); and a resource
  section is reached by name (the last section).
- **The helper scripts are untracked**: `build/flip/` in the worktree (`prep.sh`, `integrate.sh`,
  `emitcmp.py`, `goldmoved.py`, `records.py`, and the `docs_*.py` and `edit_*.py` of each commit),
  and `build/drop/` there (`linesum.py`, the corpus's line count over an emitcmp directory;
  `pinec.py` and `fielddiff.py`, below; `probe_q/run.mjs <probe.kt>...`, a probe against main's
  compiler - it transpiles with both, compiles both and diffs the outputs, which is how the
  constants pass's four wrong shapes were found; the `commit_*.txt` of each commit;
  `build/flip/flake/` in main's tree is the twelfth item's experiments), `build/pack/` there
  (`probe.mjs <compiler> [--only <word>]`, every item type a stringification builtin may
  take, one program each, fused and unfused, with `PROBE_ARGS` for the compiler's own
  arguments; `case.mjs <compiler> <caseDir>...`, a case folder run as the harness runs it,
  for one held under `build/flip/hold/`; `noc.mjs <case>...`, cases built under
  `--no-concat` against their expectations; `before.txt` and `after.txt`, the probe on the
  compiler before and after; `goldblock.py <tree> <ec dir>`, every golden's difference
  from an emission reduced to the lines lost and gained and counted by distinct pair;
  `catc.py <cpp>...`, the count temporaries a body declares and nothing reads; and
  `clonly.mjs <cpp>...`, a transpiled program compiled and not run, for cl.exe's own words on
  what the compiler let through; `runargs.mjs <compiler> <label> <caseDir> [<compiler
  args>...]`, a case folder run with the compiler's own arguments - the flag's path, for one -
  and a line-by-line report of what differs; `fnlines.py <old cpp> <new cpp>`, the emitted
  definitions whose line count moved between two emissions; `goldclass2.py <tree> <ec dir>`
  and `goldwhy.py <tree> <ec dir> <case>`, every golden's difference from an emission sorted
  by shape - declarations, folds rebuilt from the lost lines, the rest printed to be read,
  the second naming the hunks the first does not reach (the first joins a declaration the
  emitter wraps, and rebuilds a fold two ways: a temporary's value substituted where it was
  read, or a part of a line given a new `_sm_` name and spelled by it after); `bench/pinab.mjs
  <mask> <runs> <name=cpp>...` with `pinrun.py`, emissions compiled as the bench harness
  compiles them and timed interleaved on one logical processor; `bench/harnessab.mjs <runs>
  <name=exe>...`, the same timed through `Bun.spawnSync` as the harness times;
  `bench/fnswap.py`, one function's definition copied out of one emission over another's;
  `refusals.py <dump files>`, the scan of the dump that read the first ranking wrong - kept
  as the reason the count lives in the compiler now) and, of the session
  before, `build/probe13/`. Nothing there is recovered once cleaned.

## How a step is worked here

The rule is the plan's, under "The order of work": read the step; take its first move - a
count, a probe, a reading - and write down what it answered before building anything; pin
what is wrong with a stress case whose expectation is by hand and which fails on the previous
compiler; make the change; run the loop; read every golden that moved; record the numbers
under the step; commit and push. One validated commit each.

What this tree adds to it:

- **A clash is renamed, not traced** (the owner's rule, 2026-12-25). When a name collides
  with something - a local that a table keyed by name takes for a function's, a keyword -
  rename it and go on. The shortest path is the rule: a finding met beside a step is one line
  where it was met, or nothing, and is not followed while the step is open.
- **Read the whole diff before the commit**, source and records: the twenty-first's first
  validation was of a tree that still marked the `Span` type at the conversion's spelling, a
  try abandoned and left in `ilCallNode`. Dead with the flag alone, a function spent under
  the walk. It cost a second validation.
- **Work in the worktree** `../simse-linear-form` (branch `linear-form`, at `main`). Commit
  there. Then in `C:\code\simse` - clean, at the previous commit - run
  `git merge --ff-only linear-form` and `bun tools/iterate.js --full` (about 110 s; its
  refresh step rewrites `../simse_bootstrap/builds/simse_bootstrap.cpp` and its bootstrap
  step checks the fixed point against it). In `../simse_bootstrap` commit that file as
  `Bootstrap refresh: <subject> (with the source commit <hash>)` and push - only when the
  compiler moved; a stress case or a document leaves the file as it is - then push main.
  `iterate.js` prints one line a step and keeps no log: capture it
  (`... | grep -v "^PASS" > <file>`) when its lines are to be quoted. The worktree's
  `build/flip/integrate.sh` does all of it and stops at the first red step: the merge, the
  loop (its log in main's `build/flip/loop_<hash>.txt`), the bootstrap's commit, both pushes.
- **A compiler under test** is built from main's: in the worktree,
  `cp ../simse/simse.exe ./simse.exe && ./build.bat --release`, then kept as
  `build/probe13/simse_<xy>.exe`. Run a compiler from the worktree's root - elsewhere it
  loses the prelude, and the loss reads like a compiler bug (the fifth item below).
  `iterate.js` rebuilds main's `simse.exe` from the merged sources: a comparison against
  "main's compiler" is against the commit main is at, so say which.
- **The full validation of one build**, alone on the machine: `final32.sh` for the default
  path as landed (about a quarter of an hour, `final32.txt`, ending `done`). In its order:
  the build; the compiler before (`simse24_before.exe`, main's at `914950c`, under
  `--span-hoist`) against this one on every corpus case with its own arguments (`exp32.sh`,
  P plain, W with the walk and the verifier); the harness with the goldens; the harness with
  the walk and the verifier; the self-compile under the verifier, the walk off and on;
  `bun tools/bootstrap.js` (three timings each, by the compiler's own roots); the sizes;
  the corpus's emission counted over the cases that emit. `final28.sh` (17 minutes) and the
  tools that compare two passes - `cmpform.py`, `hoistcmp29.py`, `tracecmp.py`,
  `places31.py` - are of the time when there were two passes and a flag: kept for what they
  measured, with nothing left to compare. `final18.sh` is the walk's own.
- **A change to the pass itself** is validated by `final34.sh` (about 40 minutes at the
  machine's slow speed, `final34.txt`, ending `done`): the build, twice; the corpus's
  emission against the landed compiler's (`build/probe13/l33/off/`) with the slots' numbers
  set aside - every case that emitted before must be byte-identical so, and with the numbers
  a count of the renumbered; the trace against the emission (`take34.py <trace> <emission>
  [show]`: the four shapes counted, and the numbers bound of which no slot stands in the
  emission), on the compiler's own sources and summed over the corpus; the harness twice;
  the self-compile under the verifier; the fixed point by the compiler's own roots, the walk
  off and on, with a compiler built from the emission; `bootstrap.js`; the sizes.
- **What `final32.txt` says, and what it does not.** Its `simse_out.cpp` line is the
  emission of the tree by the *previous* compiler: `build.js` transpiles with the
  `simse.exe` that is in the tree and compiles the result, so one build never shows the new
  compiler's own emission. That is `bootstrap.js`'
  `build/release/bootstrap/simse_working_out.cpp`, and the compiler before's is
  `simse_boot_out.cpp` beside it - both by the compiler's own roots, `tools/roots.mjs`: `src`
  and twelve module trees, `minui` not among them. A self-compile written `--root src
  --root modules` takes every module and is 8,327 lines the longer (136,948 to 128,621 at
  the twenty-fourth commit): the readings' figures for "the compiler's own emission" are on
  that basis. The fixed point is `cmp` of `simse_working_out.cpp` against the `simse_out.cpp`
  the compiler was compiled from, or a compiler built from its own emission transpiling to
  the same bytes. Its line "the published file is stale" is by construction until the refresh.
- **What `final28.txt` says, and what it does not.** `cmp` of two missing outputs counts a
  difference: 73 cases are refused by both compilers (`diagnostic-*`, `test-*`,
  `lambda-infer-refuse`), so "identical 145, different 73" is all 218 the same. Its
  "fallback" count is always 0 - the pattern `hoistSpan ->` never matches, a root's name
  stands between - and its last line, a label after a conversion, counts every bound loop
  (the conversion stands before the header's label), not the split ones. Its first section
  compares with `hoist_base.txt`, which has 213 cases and predates five: its `MOVED` lines
  are the newer cases' lines, not a move, and its "as sets" line sets the form against that
  old baseline too. For the tree against the form, both as the run took them, compare
  `hoist_new28.txt` with `hoist_form28.txt` (`hoistcmp29.py` with its two names changed);
  for the traces on the compiler's own sources, `tracecmp.py`.
- **Its parts:** `exp32.sh` (main's compiler at `914950c` - kept as
  `build/probe13/simse24_before.exe`, under `--span-hoist` - against the worktree's on every
  corpus case with its own arguments, plain and with the walk and the verifier; it writes
  `exp33.txt`; `exp31.sh` was the twenty-third commit's, `simse23_before.exe` the compiler
  at `b578459`, and writes `exp32.txt`; `exp30.sh` writes `exp31.txt`),
  `ledger33.sh` (the corpus emitted with the walk off and on into `l33/`, the ledger summed
  into `ledger33.txt`), `time33.mjs <runs>` (the compiler's own transpile timed as
  `bootstrap.js` times it, by `tools/roots.mjs`'s roots, the walk off and on),
  `goldiff32.py <work-sub> [-v|-o]` (every golden against the harness's output, function by
  function, the changed lines classified - a read through a span's pointer, through the
  operator, a place through a span, a conversion, a state's field - and a line of no kind
  printed in full: `goldiff32.txt` the 13 that changed, `goldiff32o.txt` all 53),
  `del32.py` (the deletion of the twenty-fourth commit; the three files as they were are in
  `pre32/`), `take34.py <trace> <emission> [show]` (what the trace says against what the
  emission made of it: the four shapes counted, the numbers bound with no slot in the
  emission listed),
  `places31.py <spandump text> <spanhoist trace> [-v]` (the places that stand in loops which
  decided to bind their root, with the op that reads each: the dump of
  `--diagnostics spandump` against the trace of `--diagnostics spanhoist`, two
  runs - one `--diagnostics` a run keeps the last of), `tracecmp.py` (the
  tree's and the form's traces on the compiler's own sources, every kind of decision, out of
  `s28/off1.sema.txt` and `s28/span1.hoist.txt`), `hoistcmp29.py` (the same over the corpus,
  as sets per case, out of `hoist_new28.txt` and `hoist_form28.txt`), `cmpform.py <tree.cpp>
  <form.cpp> [--show]` (function by function, `_sm_span` and `_sm_base` numbers normalised
  per function; a line it calls `size` or `getTypeOf` may be the splitter's, text between two
  functions), `fncmp.py <a> <b> <fragment>... [--show]` (the functions of two emissions
  whose definition heads hold a fragment, side by side; it finds `X::run()`, which
  `cmpform.py` files under "between"), `hoistset.sh <out> [compiler args]`,
  `ss_bisect.py <n> [<n> ...]`, `goldiff.py`, `all18.sh <absolute exe>`,
  `size16.sh ./relative/exe`, `ab18.sh`, `ab18off.sh`, `ab18on.sh`, `survey24.sh <exe>`,
  `survey25.sh`, `all19.sh`, `ab19.sh`, `procs.ps1`, `crlf.py <files>` (every source and
  document is CRLF; the editor writes LF), `cl1.mjs <dir>` (compile `<dir>/out.cpp` as the
  harness does, into `<dir>/out.exe`). Outputs kept to read: `g28/` (the flag's emission of
  every golden case), `s28/` (the self-compiles and `simse_span.exe`), `w29/` (seven cases
  emitted four ways, for function counts), `p31/` (the dumps and emissions of the
  twenty-third commit's reading, `gb/` in it the goldens as the compiler before it emitted
  them), `e30/` (`span-task` emitted by both compilers under the flag), `e10/` (the tenth
  item's program), `s32/` (the twenty-fourth commit's self-compiles, every module a root),
  `l33/` (the corpus emitted with the walk off and on, for the ledger), `e33/` (the corpus
  emitted by both compilers for the twenty-fourth commit's comparison), `s33/` and `s34/`
  (the traces and self-compiles of the two readings), `v34/` (the corpus emitted and traced
  for the twenty-fifth commit's validation).
- All of these are untracked, in the worktree's ignored `build/probe13/`, with its paths
  written into them. Nothing there is recovered once cleaned.
- Never two validations at once: they write the same files. Stopping a background command
  does not stop its scripts - ask `procs.ps1`, and wait for `done`. Nothing heavy while the
  timings are taken.
- **A change in a module's source** (`modules/**`) is read by every compiler from the tree
  it runs in: two compilers run from one tree compare nothing. `all19.sh` and `ab19.sh`
  keep each in its own.
- **The bootstrap's lines** are the new compiler's own emission: the worktree's
  `simse_out.cpp` after `./build.bat --release` *twice* (the first transpiles with the
  compiler that was there), or `build/release/bootstrap/simse_working_out.cpp`; the
  megabytes are decimal (`stat -c %s`, divided by a million). The published file after the
  refresh is that emission. Main's `simse_out.cpp` equals it only where the emission rules
  did not move at the commit: at the twenty-fourth and the twenty-fifth they did (main's is
  the compiler before's) and `cmp` against main's would have said no where nothing was
  wrong. `cmp` the refreshed file against the worktree's validated emission, and read
  `iterate`'s `bootstrap - fixed point holds` line.
- **The records** are edited by a script per commit (`docs19.py` to `docs34.py` in
  `build/probe13/`: the section in `for-walk.md`, step 9's paragraph in the plan and its
  table, a bullet each in `capability-matrix.md` and `ai/status.md`). From `docs29.py` on
  what it writes is in text files beside it (`docs33_forwalk.txt`, `docs33_plan.txt`,
  `docs33_matrix.txt`, `docs33_status.txt`); `docs30.py` is the twenty-second commit's,
  `docs31.py` the twenty-third's, `docs32.py` the twenty-fourth's, `docs33.py` the
  twenty-fifth's, and `docs29.py`, `docs29b.py` (a correction after a second validation) and
  `docs29sync.py` the twenty-first's; `docs34.py` is the driver's refusal's - a bullet in
  the matrix and the status, the plan's two rows, and no section in `for-walk.md`, the fix
  being no step's. A text file's paragraphs are written each on one line and the script
  wraps them (`reflow`), so a mark's value cannot leave a short line behind. Run one on
  scratch copies first - `DOCS_ROOT=<a tree with copies of the files>`, `dry36.sh` - and
  read its diff there (`dry36.txt`): the copies are the previous commit's records, so what
  it writes is what will be committed. Write a script whole with the editor: a script
  derived from another by a patch script kept the old commit's text in half its sections
  once, and a here-document halves its backslashes.
- **The records' wrap** (`reflow` in the scripts) keeps a code span and all that follows it
  at once as one word; from `docs29.py` it keeps a list's bullets together (before, it
  parted them with a blank line). An anchor for an edit is the record's line as an earlier
  script left it, not the text file's: print the paragraph's bytes (Python's `repr`) first.
  A paragraph of the plan runs to the next line that begins with `*` or `#` - there is no
  blank line between two - and an editor of one must stop there (`docs29b.py`'s `edit_run`).
  A mark's value carries its own lead-in or the text does, never both: `@TIMES@` and
  `@VERIFIED@` are filled whole ("The self-transpile is at ...", "Verified: ..."), and the
  dry run doubled both where the text had the lead-in too.
- **Two agents beside a validation**: the machine is held by it, so what can run then is
  reading. Five worked in this session's close, each in a worktree of its own
  (`general-purpose` agents, told never to run the loop, the bootstrap or a push, and never
  to touch the records), and their commits were brought in one at a time (`git cherry-pick
  -n`), read whole, rebuilt and validated in the worktree, with their records written here.
  The machine validates one thing at a time: the loop writes `stress/.work/` and the
  bootstrap file, so nothing is built in the worktree while it runs, and its timing is read
  with nothing heavy beside it.
- **The machine has two speeds, and the cause was not found** (three by this day's
  readings). A self-transpile took 4.0 s, 8.3 s and 6.2 s in one day, and 4.3 s, 6.0 s and
  14.8 s in another, from the twenty-fourth commit's run to the driver's fix's. Three timed
  self-transpiles tell which state it is in: `prio.ps1 -Exe C:/code/simse/simse.exe -Out
  <file> -Priority Normal`.

## What cost time, and is easy to miss

- Never `git checkout -- <file>` a file with uncommitted work: a probe line is removed by an
  edit. Keep a copy of a file under edit in `build/probe13/` before a long experiment.
- **A source change after a validation is a new validation**, a dead line's removal too:
  the committed tree is the validated one, and the records take that run's timings and line
  counts.
- **The compiler's own roots are not `src` and `modules`.** `tools/roots.mjs` names `src`
  and twelve module trees; the one root `modules` adds `minui` and its 273 functions, 8,327
  lines at the twenty-fourth commit. An hour went at that commit to a size that did not add
  up - `simse_out.cpp` at 128,621 lines and the self-compile at 136,948 - before the
  difference was found to be the roots, not the compiler.
- **A failed loop is read before it is run again.** On a commit that changes no source the
  corpus failed once in the twin (`objects`, the twelfth item below). The twin's artifacts
  stay in `stress/.work/<case>/` until its next run - `out.cpp` to `cmp` with the golden,
  `prog.exe` to run directly, a few dozen times - and said in a minute that the compiler
  was not in it.
- **A failed assertion stops its script, not the shell lines after it.** `docs32.py` was
  applied to the tree with a sentence still to fix, because the command on the next line
  ran on. The four records had no other change there, so restoring them from the commit was
  safe; chain with `&&`, and read a dry run's `Traceback` before the next line runs.
- **Figures are taken at the end.** "614 lines fewer" and two files' line counts were
  counted before the last edits; the commit's are 627, and 1,699 to 1,238 and 2,446 to
  2,298 (`git diff --shortstat -- src`, `wc -l`). A mark's value ends where the text's
  sentence does, never past it: `@TIMES@.` came out with two periods, twice.
- **A record's numbers are read again from this run's outputs, each one, before they are
  written.** A figure carried over from the last commit's text is the last corpus': "the 144
  cases that emit" was 145 once `span-task` was in, and two of the plan's were the
  twenty-first commit's. An example's spelling is taken from the emission at hand, not from
  memory: one was a probe's, of a line that is in no committed source.
- **A script derived from another with `sed` is read before it runs.** `exp31.sh` came out
  of `exp30.sh` with its output paths renamed; its `mkdir` line matched none of the patterns,
  the output directory was never made, neither compiler could write, and every case read as
  moved - 218 of 218, four ways.
- **A stress case's line numbers are part of what it pins.** A field of the state carries
  its loop's line in its name (`_sm_span_rows_67`), and two lines added to the case's header
  comment moved it from 65: an example in a record is grepped from the final emission, after
  the last edit to the case.
- **A place in a loop nested in another.** The inner binding takes it, and the outer is left
  with the compiler's own name for the span, refused as a template's - five decisions of the
  compiler's own sources at the twenty-third commit, in `ilVerifyFindings` and
  `ilSpanInsert`, where the tree's trace answers bound for the outer and its emission makes
  nothing.
- **The machine's slower speed shows in a run's timings**, both compilers alike (4.9 s
  against 3.9 s for the same sources, 5.1 against 4.0 for the published one): the record
  says so, and the standing is read against the other compiler of the same run.
- **A script's output file is the one the script names** (`O=` in its first lines), not the
  one like its name: `exp30.sh` writes `exp31.txt`, and `exp30.txt` was the run before
  `span-task` was in the corpus. Its totals did not add to 218, and the search was for a
  case that was not missing.
- **Under `--for-walk` the planning stage is a body pass.** What must stand before a body
  pass's work must stand before `ilForWalkPlanned` too, or it is late once: the task's
  reading of the twenty-second commit was first on the prototype pass alone, the type was
  registered before it under the walk, the read's type did not resolve, and the emitter fell
  to the operator's call - which ran, and was not the walk-off spelling. It stands before
  both now (`prototypeOnly || this.countingIlCalls`).
- **Where a suspension can be is read before code is written for it.** The first try of that
  commit gave a generator's method a field too; a machine's method never suspends inside a
  loop (a yielding loop is no candidate, and without a yield the loop runs out within one
  call of the method), and the code was dead.
- **The verifier's findings are the form's own for a field the body never writes, at any
  line** (`ilVerifyNeverWritten`, `src/linear/VerifyIl.kt`): a task's parameter fields are
  read unwritten wherever they are read - the frame writes none, the factory does - so a
  pass's read of one at a new line makes no unwritten read. A field the form writes
  somewhere keeps its findings by line: there a line is a path, and a path can be new.
- **A list of positions an insertion reads in order is answered sorted.** `ilSpanDeadBases`
  answered `[definition, declaration]` and the insertion took the first only: a declared,
  never-named temporary stayed in every flattened body with a taken read - sound, `C4101`
  from cl.exe on each - for one commit.
- **A probe with many shapes is run one shape at a time.** A crash or one wrong line in a
  program of thirty says nothing about which shape it is; `ss_bisect.py` builds the variant,
  and the three miscompiles of the seventeenth to the nineteenth commits each showed as one
  shape's line. A shape corpus compiled for its trace had never been run.
- **A case under `stress/` is the harness's at once**, finished or not: one that fails stops
  the run at its line and hides the cases after it. Hold a case under construction in
  `build/probe13/hold/` and move it in when it passes.
- **A rewrite of an index to a span's index must keep every place a place.** The tree's did
  not, three ways: a member's base, an argument a `*T` parameter takes the address of, an
  assignment's target - each a copy of the element on the span, one of them a lost store. On
  the form a place is an op (`IndexAddr`), and the form's rewrite answers for it directly.
- **The reach of a call the syntax never wrote is recorded where it is spelled**, as the
  indexers' is (`ilCallNode`): a name and a native's symbol - never a type, which the first
  collection would close over to every operator of it.
- **The editor keeps a CRLF source's line endings** when it edits it (`git diff` shows only
  the edited lines); a file it writes new is LF, and `crlf.py` is run on it.
- **A golden is read by classification when many move at once** (`goldiff.py`): the
  eighteenth commit moved 32, and a line that is none of the three kinds is what is looked
  for.
- In the plan a generator's method is traced twice - dry, then in the prototype pass - so a
  count of trace lines is the double of its loops; count (case, file, line, decision) each
  once (`survey24.sh`). On the form a prelude body is traced under its root directory
  (`file=src/rtl`), where the tree has the file (`file=src/rtl/rtl.kt`): compare by root
  and line, or the same decision reads as two.
- A `suspend fun` cannot be a method; the parser refuses it.
- `fun main(args)` cannot suspend. A probe that suspends starts with `fun main(): Unit`.
- Every list-typed local in a function that suspends must be used (the first found item
  below), and a container is passed to a suspend function's `*List<T>` parameter through a
  named local: `f(*xs)`.
- A user's `suspend fun` may share a name with a prelude extension (`at` is one) since
  `d272156`: the second found item, closed.
- In a backtick string `@name` cannot directly follow `=`, and a `\n` in any string literal
  becomes a real newline in the emitted C++, which C++ rejects. Interpolation is the
  backtick string's alone: `"n: @n"` prints `@n`.
- `Dictionary.getPtr` is a pointer: `*(d.getPtr(k))`. An `Int` needs `.toString()` where a
  `Str` is the target - and an enum's is `toInt().toString()` (the tenth item, closed).
- Python is `/c/Users/cipri/AppData/Local/Python/bin/python`, not `/Users/...`. A long
  here-document is cut off at about 10 KB: write the text to a file and splice it in.
- A here-document halves a doubled backslash before Python reads it, and a script's text
  written through one loses its escapes: a script with escapes in it is written with the
  editor, not patched through one.
- A path given to a PowerShell script from Git Bash is written with forward slashes:
  `C:/code/simse/simse.exe`. Bash eats the backslashes of `C:\code\simse\simse.exe` first.
- Git Bash's `sed` and `cat -A` hide a CR where a file is CRLF; take an anchor from Python's
  `repr` of the line before splicing into it.
- A `$'\r'` inside `$(...)` inside a quoted string does not parse in this shell: count CRs
  with `tr -cd '\r' < <file> | wc -c`, or from Python.
- A broad grep over `capability-matrix.md` (8,000 lines) prints hundreds of lines: search for
  the one shape, and count before you print.
- A probe that may not end (`xs.forEach { xs.add(it) }`) is transpiled and read, not run.
- A lambda captures a `List` by value and appends to it through the capture: the handle is
  the storage. A callable parameter is never placed by its signature alone.
- `--showLinearRepresentation` dumps every body after the concat fusion, the reference
  promotion and the pure-call reuse. The for-walk and the span binding read a body *before*
  them, so the dump's op numbers are not theirs: `--diagnostics spandump` is the pass's own
  view. (While the flag existed, only the dump with it off showed the tree's binding, since
  with it on the tree pass answered nothing.) The reading before a task's class is written
  dumps nothing: the body pass reads the same ops, and dumps those. before a task's
  class is written dumps nothing: the body pass reads the same ops, and dumps those.
- `ilOpReadsSlot` does not count a call's out operand: a `mutates` method's receiver is no
  read (`ilSpanNextMention`, in the span pass, is the one that does).
- `KEEPWALK=1 bash hoistbase.sh` overwrites the walk-off baseline, `hoist_base.txt`: take it
  again without `KEEPWALK`. `hoistcmp.py` takes bare names, relative to `build/probe13/`.
- A probe compiled without the prelude - from any directory but a tree's root - fails every
  `for` loop as an internal error, and every prelude type as `unknown type` (the fifth item
  below, closed: the compiler says `prelude not found: src/rtl` by name since `988d18d`).
  It looks like a compiler bug and is the directory.
- The editor's edit wants a fresh read of a file a script has patched since, and its write
  of a file it did not read is refused: read a line first.
- `List.insert` is not a method of the language's, and since `9bf40bc` the compiler says so
  (the sixth item below): before, a probe that called it compiled and aborted.
- **A change to the prelude alone moves nothing in an emission comparison** (`emitcmp.py`): both
  compilers run in one tree and read its `src/rtl`. The goldens are what show it, and the harness
  stops at the first that differs - so run it with `--no-emission-golden`, and compare the
  goldens with the emitcmp directory (`build/drop/pinec.py <tree> <ec dir>`: it reads the
  emission the new compiler wrote for that run, where `goldmoved.py` read a stale
  `stress/.work/`), read each by classification (`build/drop/fielddiff.py <old> <new>`: how
  many lines are the same modulo renumbering, and the rest listed) and pin by
  `pinec.py <tree> <ec dir> --pin <case>...`.
- **The walk-off pass takes `--no-emission-golden`**, as the loop's does: with the goldens on it
  stops at the first case whose walk-off emission is not the walk's, and reads like a failure.
- **A case under construction is held** in `build/flip/hold/` and moved into `stress/` when it
  passes. It is written CRLF there (`core.autocrlf` is true and the editor writes a new file LF),
  and its expectation is taken from a run: a `Char` prints its code (`'a'` is `97`).
- **An agent's claim is measured before it is kept.** Two of this session's did not hold: a
  section's comment said a program that calls neither of its natives spells none of it, where a
  section is reached by name and `Str.reserve` shares it; and a new case carried `--for-walk`
  after the flip, which the driver refuses. And one of mine went the other way: a bullet credited
  the eighth found item with a nested-store loss it never stated.
- **A lost output is the program's until the program is shown innocent** (the twelfth item's story).
  Build the case's `out.cpp` under AddressSanitizer (`/fsanitize=address /Zi /O1 /Ob1`; the
  runtime DLL is beside cl.exe, on the PATH only inside the developer's environment) and run it
  sixteen at a time, each run's stdout and stderr in their own files. A worker cut its report off
  at three lines until main was made to sleep before returning; and a pause anywhere between the
  drain's return and the exit hid the fault, so a cure by delay is a reading, not a fix.
- **A call the extractor writes is in no syntax, and a prelude body is reached by the syntax
  that calls it** (2026-12-23, the enum item). `e.toInt().toString()` written by the
  extractor for an item needs the prelude's `Int.toString()`, a body: the reach is a fixpoint
  over the syntax, and `ilCallNode`'s insertion at the spelling is late - the prelude's
  bodies stand first in `emitFunctions` and are skipped before the program's bodies run. The
  call went out unqualified and nothing defined it (`C3861`). A stress case hid it, because
  that program declared a `toString` of its own and a name reaches its whole family; the
  probe's bare program found it. A program's own function is emitted whatever reaches it -
  only prelude bodies are reached. So: an item the extractor converts should need no prelude
  body - a native is reached by its symbol where it is spelled, and a cast or a part needs
  nothing - and a probe of a new shape is a program that declares nothing beside it.

## Leave alone

- `git stash list` shows `stash@{0}: On main: wip: in-place simplifier (F1)`. It is not this
  work's. It was not applied and not dropped.
- These worktrees are not this work's either, each at a detached HEAD:
  `build/probes/review/wt`, `build/probes/review2/wt`, `C:/tmp/old_ring`.
- Never weaken the fixed point, and never hand-edit the published bootstrap
  (`ai/contributing.md`).

## Found on the way, and closed

Each item keeps its number, its program and what it was when it was found - the found notes
of `capability-matrix.md` and `ai/status.md` cite them by it - and says where it closed. All
twelve are. The first three reproduced on `3031bec` with the walk off and the third under
`--for-walk`, each from the program given; the fourth and the fifth on `499d544`, the sixth
to the ninth on `4c8c5b9`, the tree's default path; the tenth on `1460a4a`; the eleventh on
`9fe250a`, closed at `f02c204`; the twelfth in the twin, on `12d8adf`'s tree.

1. *A `val` nothing reads, initialised with `listOf`* - closed at `ae7e211`
   (`stress/dead-val-list`). The transpile failed with `internal: the
   body of 'ns1_main_task::run' is not expressible in the IL (... unsupported type 'T')` -
   and not only in a function that suspends: an unused `val a: List<Int> = listOf(1, 2)` in
   a plain `main` fails the same way, where an unused `List<Int>()` compiles. The report
   stands at the function, and the position inside the brackets is the prelude's own line -
   `listOf`'s return type, `src/rtl/rtl.kt:120:36` - printed under the caller's file name.
   Read once and used it compiles.

   ```kt
   suspend fun one(): Int {
       return 1
   }
   fun main(): Unit {
       val xs: List<Int> = listOf(1, 2, 3)
       val ys: List<Int> = listOf(0)
       println(one().toString())
   }
   ```

2. *A `suspend fun` named like a prelude extension function* - closed at `d272156`
   (`stress/suspend-name-collision`). The whole transpile failed
   inside the prelude - `src/rtl:23:5: suspend: an extension function is not supported yet`
   - because `collectAsync` colors by name, and `Span<T>.at` shares this one.

   ```kt
   suspend fun at(n: Int): Int {
       return n
   }
   suspend fun f(): Int {
       val v: Int = at(1)
       return v
   }
   fun main(): Unit {
       println(f().toString())
   }
   ```

3. *A suspending function whose body only calls a mutator is in none of the borrow tables* -
   closed at `72c4479` (`stress/for-walk-suspend-callee`).
   A loop that calls it is refused as `call: unplaced growTask` - sound, and less than the
   proof could say.

   ```kt
   suspend fun grow(xs: *List<Int>): Unit {
       xs.add(1)
   }
   suspend fun loop(xs: *List<Int>): Int {
       var sum: Int = 0
       for ((x, i) in xs) {
           grow(xs)
           sum = sum + x
       }
       return sum
   }
   ```

4. *A string literal passed to a reference parameter* - closed at `d50ae82`
   (`stress/literal-reference-arg`). `internal: the body of 'main' is not
   expressible in the IL (a slot operand out of the frame - line 7)`. A variable or a
   construction as the argument compiles. Found while the reference root was probed, whose
   own failure - `cannot infer type parameter 'T' of 'spanOf'` on any loop over a `&List<T>`
   - is the sixteenth commit's.

   ```kt
   fun sizeOf(s: &Str): Int {
       return s.size()
   }
   fun main(): Unit {
       println(sizeOf("ab"))
   }
   ```

5. *A compiler run from a directory with no `src/rtl`* - closed at `988d18d`
   (`stress/diagnostic-missing-prelude`). The prelude is not found and nothing
   says so: a `for` loop fails as `internal: the body of 'ns1_f' is not expressible in the
   IL (the slot 'item' has neither a type nor an initializer - line 4)`, a prelude type as
   `unknown type 'Opt'`. `--prelude <file>` names one; the report should name the missing
   one.

   ```kt
   package probe

   fun f(items: List<Int>, out: List<Int>): Unit {
       for (item in items) {
           out.append(item)
       }
   }
   ```

6. *A member call the language does not declare compiles to the C++ container's own* -
   closed at `9bf40bc` (`stress/diagnostic-member-undeclared`). The
   prelude declares `Dictionary.insert`, not `List.insert` (`src/rtl/_res.md`); the member
   check stays silent because the name is one something declares (the overload zone,
   `tcCheckMemberCall`), and the call is written through to C++: `kids.insert(0, 3)` on the
   list, whose `insert` takes an iterator - the program aborts (0xC00000FD; the shape
   corpus's call, with a member chain, 0xC0000409). The shape corpus's seventeenth shape
   called it and compiled.

   ```kt
   fun main(): Unit {
       val kids: List<Int> = listOf(1, 2)
       kids.insert(0, 3)
       println(kids.size().toString())
   }
   ```

7. *The emitter's span spelling reads a type node, not through an alias - and a slot, not a
   field's address.* A read through a `Str`'s bound span - typed `StrView`,
   `typealias StrView = Span<Char>` - is the operator call
   `get(simse_addressOf(_sm_span4), i)`, and a write through it was `set(&span, i, 'y')`, a
   template whose `T` the receiver and a character literal did not agree on: the generated
   C++ did not compile. `IlEmit.kt` (`SetIndex`'s `spanDirect`) and `CgCall.kt`
   (`ExprIndex`) both ask `xmlKind(type) == TypeGeneric && name == "Span"`. The nineteenth
   commit kept writes on the container; the tree's read was the call. The form types a
   `Str`'s span `Span<Char>`, and its read goes through the pointer - the alias is out of
   the way there, and with the tree's pass deleted nothing spells the call. The field of the
   state of the state (the twenty-second commit) does not
   meet the second half either: the form reads the field into a temporary with no type
   before each read, which the emitter folds, so the read's receiver is the member and the
   spelling the pointer's. The places through the span (the twenty-third commit) meet it the
   same way: a place's base is a slot, or the field read into a temporary with no type
   before the place, as a read's is. The emitter's rule is as it was, and since `aebc972`
   it resolves the alias first - closed (`stress/span-alias-write`, its golden).

8. *By the spec, an index on a span is the getter's value in a place's clothing* - closed at
   `f618dde` (`stress/diagnostic-span-place`): the two shapes are the compiler's report. A
   nested index store (`outer[0][1] = 42`) was never one of them: it lands through the
   copied view's pointer.
   `specs/functions.md`: `span[i].f = v` stores into a temporary and is lost, and
   `f(span[i])` with `p: *T` hands the callee a temporary's address - both compile. The place
   is `span.atPtr(i)`. Not a fault of the compiler; a trap in the rule, and the reason the
   tree's binding kept every place on the container, to its end. A candidate for the spec's
   own list. The form's binding takes a place through the span (the twenty-third commit): it
   spells the pointer itself, and the language's `span[i]` is not what it writes.

9. *The trace said `bound` where nothing was bound,* and the numbering counted those loops:
   a root the proof accepted of which the loop held no read the rewrite takes - every read
   an argument a call took by value, an element write, or a value that fed one. The habit
   was the tree's (deliberate, since the seventeenth commit, so that the form's classifier
   equalled the trace): on the compiler's own sources at the twenty-fourth commit 134 of the
   299 `bound` lines named a slot the emission never made. Closed at the twenty-fifth: the
   reads are found first, and such a root is traced `nothing taken` and numbered not at all
   (`impl_specs/for-walk.md`, "A loop that takes nothing is not bound").

10. *A `toString()` called on an enum value is not refused, and the generated C++ does not
    compile* - closed at `9bf40bc`, its wording at `6c9c21e`
    (`stress/diagnostic-enum-tostring`). What it was: `error C2228: left of '.toString' must have class/struct/union`, then
    `C3536` for the temporary; the transpile exits 0. Enums print their integer value
    (`ai/language.md`), and `c.toInt().toString()` builds. Found when an instrumentation
    probe called `role.toString()` on an `AstNodeKind`. The program is `build/probe13/e10`.

    ```kt
    enum class Color { Red, Green = 5 }
    fun main(): Unit {
        val c: Color = Color.Green
        println(c.toString())
    }
    ```

11. *An option the driver does not know was taken for a source.* Any argument that began
    with a dash and was not an option (`--span-hoist` once the flag was deleted, `--zzz`,
    `-q`, a lone dash) was a file to transpile, and the compile failed inside it:
    `--span-hoist:1:1: error: expected 'package' declaration`. Found when the deleted flag
    was tried once more, on `9fe250a`. Closed at `f02c204`: the driver refuses it by name -
    `simse: unknown option '<it>' (try --help)`, exit 2, before a source is read - and
    `stress/diagnostic-unknown-option` pins it.

12. *A program's own output was lost once in a while, and the harness was blamed for it* - closed
at `83eff49`, in the task runtime. `bun tools/iterate.js --full` on `12d8adf`'s tree stopped at
`FAIL objects (stdout differs; line 1 expected "10", actual "")`: the exit code was right and the
stdout empty, once; and again on `ae7e211`'s tree, at `task-lifetime` (`the run: exit 0, 327 ms,
stdout 0 bytes, stderr 0 bytes` - the header `143974d` added for exactly this). The twin's capture
was not in it: the program alone, sixteen at a time from bash, printed nothing with exit 0 in 5
runs of 1600 and 6 of 2400, each file still empty a second later; any pause between the drain's
return and the exit hid it, and so did joining the workers. AddressSanitizer said what it was - a
heap-use-after-free in 97 runs of 1600, all on one line, the worker's guard release into a frame
the line above had freed. The runtime dropped a spawned task's own reference by whichever runner
saw `Done`, and two runners can (`impl_specs/async.md`, "The runtime"). `finish()` drops it now,
under the guard of the thread that runs the body to the end, and completes once: with it, 0 of
1600 under AddressSanitizer and 0 of 2400 in a plain build. The harness was right to fail and
right not to retry.

Found beside them, and closed: a member chain longer than the fold's depth bound failed
(`887dd3a`, `stress/deep-member-chain`); `List.getPtr` is refused with `insert` (`9bf40bc`);
`stress/read-lines`'s hard-coded path is gone (`8de6c0b`).

Still open, and small: the compiler's time is square in a body's nesting depth. Closed
2026-12-28 (the plan's step 7): a plain name that resolves to nothing - a member call is
refused since `9bf40bc`, a field named bare in a class method since 2026-12-25
(`checkBareField`, `stress/diagnostic-bare-field`; `ai/language.md`'s class example spells
`this.` now) - the bare value read is refused by name now too
(`diagUnknownName`, `stress/diagnostic-unknown-name`). A resource
section is reached by its declarations' symbols, not their names (2026-12-28, step 8; the
defect: `reserve` is two natives in the prelude, `Str.reserve` and `List<T>.reserve`, so
every program that built a string spelled the `liststorage` section's fifteen lines), and
a section's text is a coupling: `strops`' `toFloat` and `dictops`' `get` named `Opt` in
their signatures, so every string-building program spelled the Opt machinery - the parse
is TryParse-shaped now (`tryToFloat`, a body over it for the `Opt`), `get` a section of its
own, and the corpus's emission is 12% smaller. Whoever splits a section again should know
both. And two met at the interpolation items (2026-12-23,
under "What is left"), on the flag's path: a separator hidden in an escape, closed
2026-12-25, and `Str + Char`, left. A third met at that fix: the out-parameter set counts a
local's read as a held function (under "What is left").
