# What is implemented, what is not

Keep this file short; the record of what moved and what it cost is
`impl_specs/capability-matrix.md`, and the user-facing plan is
`impl_specs/user-language-roadmap.md`.

## Implemented

Language: values and locals (`val`/`var`, inferred or declared), file-level statics,
`if`/`else` (expression), `when` (subject once, string dispatch; subjectless conditions), `while`, `for` over
`List`/`Array`/`Span` and machines (`..T`, both value and pointer forms), ranges (`a..b`,
`until`/`downTo`/`step`, and `x in c` membership — sugar over prelude `rangeTo`/`contains`
extensions), `break`/`continue`,
`yield` (a state machine — `impl_specs/yield.md`), functions (block or expression body),
extension methods, `data` pure
functions, lambdas (block bodies, by-value capture, the trailing brace form with `it` -
`f(x) { ... }` - and the prelude's `repeat`/`forEach` consumers), reified generics with call inference,
protocols (`protocol` signatures and `when T: P` constraints, checked at instantiation;
static dispatch, no vtables — `impl_specs/protocols.md`),
data classes with methods, data-class inheritance (`: Base` appends the base's fields ahead
of the class's own, and a derived value converts to its base by value, by raw pointer or into
a snapshot `&Base` - `specs/declarations.md`), `operator` functions (`get`/`set` indexers, `compareTo`/
`equals`/`plus`), `union class` (a discriminated union: the implicit `Sm<Name>Types` tag
enum, generated `getTypeOf`/`isOfType`/`get<Field>`/`set<Field>`/`setNone`,
`U()`/`U(value)` construction), enums, `typealias`,
`Opt`/`Res` and `!!`, `null` for handles,
memory operators (`*T`, `&T`, `copy`), string interpolation (`` `n=@n` `` and Kotlin's
`"n is $n"` / `"sum ${a + b}"` in quoted strings), containers and the
string library, modules/packages and `simse.md` manifests, `main(args)`, resources (`_res.md`,
`Resources.get`), source generators (`@SmGen("cpp")`, `@SmGen("kt")`, `@SmGen("res")`,
`@SmGen("native", ...)` on Windows), diagnostics with positions.

Toolchain: `--showLinearRepresentation`, `--showAsync`, `--showBorrow`, `--showEscape`,
`--no-borrow`, `--no-escape`, `--no-check-types`, `--no-for-walk`, `--verify-il`,
`--profile`, `--version`, the stress corpus, the bootstrap fixed point, and the iterate loop
that runs them (`bun tools/iterate.js`, `--full` before committing - its corpus passes run
under `--verify-il`, the second with the walk off).

## Deferred (specified or planned, not implemented)

- **`object` declarations** (file-level statics are done; `specs/statics.md`,
  `impl_specs/statics.md`). This is what the RTL needs to move per-type statics out of C++.
- **Async task machinery's edges**: a `suspend fun` is lowered to a task and runs on the loop
  (`stress/suspend`, `stress/tasks`). A container argument by value and a suspension in a
  condition build now (`stress/task-argument`, `stress/task-condition`; the second was listed
  here after it started working, and the page said so too). Not yet: an extension receiver and
  a `this` parameter, a body that both yields and suspends, and - found on 2026-12-05, with
  the cause not read - a *plain* `main` that awaits a task which spawns a child and then
  calls `tasksDrain()`, which never returns (a suspending `main` runs it)
  (`impl_specs/async.md`, "Known restrictions").
- **`Dictionary` iteration** (a `for` over `d.keys()` works today); `for` is over
  `List`/`Array`/`Span`/machines/ranges today.
- **Reference captures, explicit capture lists, `unsafe`/raw-pointer escape rules.**
- **Attributes on types/fields/parameters/statements, stacked attributes, per-instantiation
  generators** (`impl_specs/generators.md`'s "Deferred": `@Json`, enum-to-string, ...).
- **Interfaces/virtual dispatch, method overriding (a base method cannot be replaced; the
  declaration is a diagnostic), default parameter values, `when` pattern
  labels (`is T`, `in 1..5`), multiple packages per file, external-module manifests.**
- **Feature work the user roadmap orders**: closed unions with exhaustive `when`, `Set`,
  byte buffers, JSON codegen, sockets/HTTP polish, Linux/macOS, user FFI.

## Open engineering notes

- **Sema is quadratic in one file's declaration count** (`collectGlobal`'s copies,
  `buildVisible` per file, per-call overload scans in `src/sema/Sema.kt`); many small files
  stay linear. Fix when a real workload needs it.
- **`SmDictionary` hit lookups** are ~1.8x slower than the `std::unordered_map` it replaced
  (misses, iteration and deep copies are faster); the cold-path suspects are the bucket
  indirection and `SmallVector::operator[]`'s inline/heap branch.
- **Lambda typing is closed at the contract**: a lambda used against a callable type must
  agree with it - its own parameter annotations and its body's proved answer against the
  position's - and a disagreement is the compiler's report at the lambda, not a C++
  conversion error at the call. A lambda declared in a yielding body is a machine field
  typed with its closure class, defined on the fly before the machine struct
  (`impl_specs/yield.md`, "A lambda as a machine field"). Generic type aliases are resolved
  with their arguments substituted (`Row<Int>`, `Row<T> = List<T>`, is `List<Int>`) in every
  position that walks an alias (a member call's receiver and declaration, an expected
  callable, a view parameter), one shared walk (`semResolveTypeAlias`). The remaining
  boundary: a lambda nested *inside another* lambda in a machine body captures only what
  the enclosing closure's frame carries (the same depth rule any body has), and `yield`
  inside a lambda body is not a shape the language gives meaning to.
- **The linear form is fully typed: zero `?` slots** (typed-IL step 4,
  `impl_specs/typed-il.md`): a `null` and a function name are typed by the position they
  stand in - the other comparison operand, the parameter, the field, the return, a
  construction's element, an index store's element - and a temp whose single definition is
  its spelling (`SetVar_Null`, `GetStatic`) folds at its use, so the C++ keeps the inline
  `nullptr` / `compareLessThan` / `SmOptTypes::Value`. A machine receiver can be spelled
  through its protocol (`fun Yieldable<*T>.toList<T>()`, with `protocol fun
  Yieldable<TStateMachine, TItem> TStateMachine.tryAdvance(current: *TItem): Bool` the
  prelude's name for the machine contract) and the IL carries that name - the `*?`
  receiver is gone. Every `for` steps through that one method too: the desugar's out slot
  (`var _sm_item<n>`) takes its type from its machine, and a packed call's element type is
  its elements' own, so `for (w in listOf("a", "b"))` is typed end to end (the published
  compiler could not compile it). The promotion trace is truthful (each loop walked once, in
  scope; every hoist refusal names the gate that failed) - `--diagnostics sema` is the
  measurement to trust.
- **The old code that is not the form's goes** - the owner's priority of 2026-12-26, after
  the form was finished and two fold rules were added to it (an expression slot and a call's
  result fold; `--diagnostics il` says why any other does not): *reasonable replacements, not
  one-to-one optimizations*. The plan, its order and its rules of the game are in
  `impl_specs/linear-form-next-session.md`, "The next session". Step 1 is in: a body goes
  from the syntax to the ops (below). Step 2 is in: the spelling is a value printer over the
  ops (below), and the node builders, the old expression printers and the oracle bridge at
  emission are gone. Step 3 is in: a yielding body (`LinearFormMachine.kt`, `MachineIl.kt`)
  and a task's `run` (`LinearFormTask.kt`) are lowered to the ops, and the statement lowering
  (`Linear.kt`, `Simplify.kt`, `SimplifyNames.kt`, `ExpressionLowering.kt` - 2,070 lines),
  the statement type pass (`semInferTypes`), the unstructured extraction
  (`ilExtractUnit`/`emitBodyAt`), `cgLowerWhere`/`cgDiagStmts`, `--diagnostics lowering` and
  `impl_specs/linear-lowering.md` are deleted. Step 4's six slices are in: the
  span's direct store is built-in pointer indexing (`IlEmit.kt`, the `SetIndex` arm) and
  the checker types an index expression (`SemaCall.kt`), so `Span<Box>` writes with a
  pointee `get` compile and nested getter writes report the author's diagnostic; the
  plain call's record answers the spelling (`LinearFormCall.kt`'s `declAt`,
  `IlPrintCall.kt`, `IlEmit.kt`'s `ilSretKey`); constructions
  (`IlMethodKind.Constructor`), static calls and native extensions are spelled from their
  records (`nativeRecvHandle`, `SemExtFact.symbol`, `SemFacts.nativeSymbols`;
  `dataClassNames` and `ilFindNativeExt` are gone); a name used as a value carries
  its resolution on the body (`IlBody.namePackages`/`nameSymbols`, `noteValueName`,
  `ilNameText`), so the emitter no longer searches its package/symbol tables for it; and
  the constant globals are decided on the form (`IlConstScan.kt`, `ConstGlobals.kt`): the
  AST body walk and its `bound`/`borrowed`/`handleFns` rules are gone, every emitted body
  is lowered once before the first fold and its unit kept for its own emission
  (`Emitter.ilHeldUnits`); and the leftovers of the old stages are cleared - comments
  name the live files (`LinearFormMachine.kt`, `LinearFormTask.kt`, `MachineIl.kt`), the
  `SetIndex` arm reads current, and `tools/_foldscan.mjs` stays as a measurement tool
  whose header defers to `--diagnostics il`. Step 5 is in: a callable value is the
  callee wherever it shadows a declaration (the type rules, the out-parameter ABI,
  `ConstParams`) and the plain call's spelling the record's - the emitter's
  `findFunction`, `functionPackage` and `receiverFnNames` lookups and
  `ilMemberDeclaration`'s fallback are gone, an explicit generic callee's package/symbol
  rides the body, and `stress/callable-sret` pins it. The operator spelling reads its
  records too (`ilOperatorFn`/`ilFindExtensionFn`/`ilOperatorBinaryFn` are gone; `SetIndex`
  carries the `get` record beside `set`), and the constant scan keeps the tasks,
  machines and static initializers it lowers (`ilHeldTasks`, `ilHeldMachines`,
  `ilHeldStatics`) for the emission passes, so no body is lowered twice. Step 6 is in:
  the out-parameter set's value uses are the bodies' own - `collectSretFns` runs after
  the scan and reads the held units' `namePackages`/`nameSymbols`, the syntax walk
  (`sretMarkValueUses`) is gone - so a local's read no longer keeps a same-named function
  by-value (25 names on the compiler's tree take the out-parameter ABI now), and
  `litTextDenotes`'s escape runs are `run` again. Step 7 is in: a bare name read as a
  value that nothing answers is refused at the name (`unknown name 'x'`, the closest
  declared name hinted; `stress/diagnostic-unknown-name`). Step 8 is in: a resource
  section is reached by its declarations' *symbols*, not their names (`ilReachOfBody`
  records a member call's receiver-typed symbol), and a section's text is no longer an
  `Opt` coupling - the float parse is TryParse-shaped (`Str.tryToFloat(*out): Bool` the
  native, `toFloat(): Opt<Float64>` a body over it), `Dictionary.get` a section of its
  own - so the Opt machinery is spelled only where a program uses it: the `liststorage`
  section gone from every string-building program. Step 9 is in: a `this:`-form extension
  (`fun size<T>(this: List<T>)`, the prelude's form for every generic method on a builtin)
  resolves like the dot form's - in the lowering's record (`spellingTarget`), the type
  rules (`memberReturn`, the operators), the for-walk, and the oracle's `this`
  (`bodyContext`), one rule for each (`semFnReceiverPattern`, `ilFunctionReceiver`); so
  `Dictionary.get` is a body over `getPtr` (`dictget` gone), and a program's own
  `this:`-form body over the container's natives resolves at its call sites, chains off
  its result, and iterates `this` (`stress/extension-this-generic`). Found and left: the
  dot form for *generics* (`fun List.firstOr<T>`) is refused inside its own body and at
  the call - a third hole, in the parser's receiver or the unifier. The escape
  (retention) analysis is on the form too: `src/parser/EscapeParams.kt` is deleted, and
  `src/linear/EscapeIl.kt` + `src/codegen/IlEscapeScan.kt` build the same name-keyed
  fixpoint from the held units' ops once the reach has lowered them, with per-slot provenance
  from address derivations and handle-aware stores; the corpus is 244/244 byte-identical
  and the fixed point holds. The remainders went on 2026-12-29: the fresh-handle twin's
  eligibility (`ilFreshReturns`), the task's yield-in-body refusal (the lowerer's
  `IL_MACHINE_TASK` arm) and the concat reach (`ilConcatCapableBody`/`Unit`) read the held
  units' ops now, `linHasYield`/`ilContainerStmts`/`TskTask`'s body fields and
  `EpProv.hasRoot` are gone, and 22 goldens were re-pinned by classification (only the
  unused concat trio and its `"false"`/`"true"` pool entries drop out where a program's
  only `+` is arithmetic; no output changed). The corpus is 244/244 both passes, the
  self-compile is clean under `--verify-il`, and the fixed point holds. The reach went the
  same day (`impl_specs/il-only-plan.md`; the record is the 2026-12-29 entry of
  `impl_specs/capability-matrix.md`): `collectProgramNames`/`collectNames` and the helpers
  only they read are gone, and `src/codegen/IlReach.kt` + `src/linear/ReachIl.kt` read the
  reach off the held units - what each body's ops call, name and construct - with a prelude
  body lowered on the round of the fixpoint that first reaches it. The for-walk's template
  counts are the lowerer's stamps (`IlBody.forWraps`/`forSteps`), its second reach folds the
  facts taken per unit (`IlReachFacts`), and the concat helpers are lowered for their
  literals alone. Two rules the walk's over-approximation needed are gone with it: a
  `this:`-form extension is gated by its real receiver (`cgReceiverPattern`), which took the
  `Opt`/`Res` union machinery out of the 28 programs that reach a span's operator, and an
  operator is reached by the record that spells it, not by its receiver type being named.
  Fifty-three goldens were re-pinned after classification, each net smaller, and no
  program's output changed. `--diagnostics reach` prints the sets. The corpus is 244/244
  both passes, the self-compile is clean under `--verify-il`, and the fixed point holds at
  121,236 lines (4,087,603 bytes). The body pipeline is IL-only: what still reads the
  parser's tree is declarations - signatures, fields, bases, statics' and type nodes - and
  the lowering itself. Left: overloaded operator operands are not events in `EscapeIl`; the
  dot form for generics.
- **The linear form is finished** (2026-12-25). Every pass that ran on statements runs on
  the form and the statement passes are deleted; `impl_specs/linear-form-next-session.md`
  still lists what the work met on the way, none of it owed to the form: finds from
  elsewhere in the compiler.
- **The linear form's plan is carried through** (2026-12-22):
  `impl_specs/linear-form-plan.md` is the measured list of what is still wrong with the
  compiler's middle end now that it is typed - 94 decisions keyed on a name, the type rule
  written in two to six places, 1,859 operands a callee writes that the IL records as
  reads, 10,839 typed single-use temporaries that never folded - and the order to fix them in.
  Its three open decisions are taken, by default: `advance()`/`current` stay and the
  machine's step folds under them; `&place` is the out argument for every callee, by
  signature; type checks become errors as soon as they are clean. Step 0 is in: the dump,
  the `sema` trace and the walk's own corpus tell the truth - `iterate --full` runs the
  corpus with `--for-walk` as well, and its first whole run found an indexed-range
  miscompile. Step 1 is in, report-only: the compiler compares assignability under
  `--check-types` (`src/sema/TypeCheck.kt`) - argument against parameter, initializer,
  assignment and return against their declared types, member against its class - and on
  the corpus and the self-transpile it reported nothing; step 1b flipped it: a comparison
  that fails is an error at the expression's own line, in the language's names
  (`stress/diagnostic-type-*` pins one per shape), and `--no-check-types` is the hatch.
  Steps 2 to 4 are in: a report points at its own statement and a hello-world builds with
  no warning; the IL says which arguments a callee writes (`IlMethod.writes`, the `Out`
  role) and `&place` is the out argument for every callee, by signature; and under
  `--verify-il` every op-level pass answers for any read it leaves without a write on some
  path (`src/linear/VerifyIl.kt`) - the findings are the form's own as extracted, so a pass
  is named only for what it adds; its blocks end at every jump and return (2026-12-18),
  so a flattened body's resume paths are read as they are, and where a body's first ops are
  a dispatcher it reads the state object's fields too, each resumption entered from its own
  return (2026-12-19). Step 5 is in: a typed temporary
  folds at its use when its
  one definition is pure, nothing comes between it and its one read, and the read is a read
  (`ilTypedTempFolds`) - for a scalar or a handle; a record's copy stays a named object,
  because folding it moved bench `graph` by 15% on this machine's fast cores and nothing
  on its slow ones. The compiler's own emission lost 9,909 lines and 7,886 temporary
  assignments; 39 goldens were re-pinned after a three-level mechanical audit. Since
  2026-12-25 the lowering's own expression slot folds on the same answer, a conversion
  between the built-in scalars is a pure value, and a call's result folds into the next op
  where C++ sequences the call first - the compiler's own emission 2,336 lines fewer - and,
  the day after, beside a named variable no call can write, with `--diagnostics il` saying
  why any other does not. The third rule is in (2026-12-28): an invariant address - a
  slot's, a static's, a field's over a base no call can rewrite - folds at its read across
  anything that runs, and a handle a callee writes through is its value handed on
  (`ilInvariantAddress`, `ilAddressReads`, `ilOpWritesAny`); the compiler's own emission
  3,289 lines fewer, the corpus's 43 cases all smaller, nothing on the pinned bench believed.
  Step 6 is in:
  `linMergeForElements` folds every machine-form `for` binding (`val v = _sm_item<n>`) into
  its out slot after shadowing resolution (`0` `_sm_item<n>` slots and `0` copies remain in
  the compiler's IL dump), and out-place tracking moved from slot-indexed `IlBody.outPlaces`
  to call-record-indexed `IlMethod.places` so pointer loop variables passed to later mutating
  calls are never re-wrapped as `&` / `makeRef`; 9 goldens were audited and re-pinned, and
  `stress/diagnostic-for-val` pins loop-variable immutability. Step 6b (machine writing `*out`
  directly instead of `self->current`) was built, verified (179/179), and measured on P-core
  interleaved benchmarks: no row moved (`particles` `0.995`, `push` `1.010`, `sum` `1.010`
  over 7 reps; MSVC already inlines `advance` into `tryAdvance`), so it was reverted per D1.
  Steps 7a and 7b are in: `SemInfer.infer` is the one type oracle. The emitter's copy of the
  17 expression rules is gone (`Emitter.inferType` reads a slot's `IlSlotType` stamp, then
  asks the oracle), and the checker's `exprType`/`iteratedType` only say which kinds they ask
  about. A container's wrap (`xs.iterValues()`) is the oracle's rule now, where only the
  checker had it; the self-transpile costs 2.9% more for it. Step 8 is in its first part: a
  call's record says what it is when no declaration answers it (`IlMethod.surface` - the
  wrap over a machine, an enum conversion, an `Opt`/`Res` arm builder), decided once at
  extraction, and the emitter reads it from the stamp on the rebuilt call instead of
  testing the callee's name; emission is byte-identical and the self-transpile is at
  parity. Its second part is in too: the declaration a member call spells is asked once, at
  extraction (`IlMethod.declAt`), and the emitter reads it instead of walking the name's
  declarations at every spelling; the native extension a member call spells is on the
  record too (`IlMethod.nativeAt`). A record that names none still falls back to the
  lookups - by the measurement 56 of 15,227 spellings: a native declared inside a class, a
  machine's step, a protocol's dispatch. The operator an operation spells is on the
  instruction: `BinaryOp`, `GetIndex`, `SetIndex` and `IndexAddr` end with an `Operator`
  operand (the operator function's record, or -1 for the built-in), asked once at
  extraction and read by the emitter, which no longer resolves `a + b`, `a == b` or
  `x[i]` at every spelling. The last call spelled from syntax was a static initializer's;
  an initializer is a body now (step 14, below). The order of work is all in as of `aebc972`:
  step 9's twenty-five commits, then the flip (`4c3a98f`), then every found item closed, one
  commit each; `impl_specs/linear-form-next-session.md` says where the work stands and what
  is left.
- A local is visible only from its declaration onward (2026-12-19). The renamer named a
  whole statement list before walking it, so a use that stood before a shadowing local
  was renamed with it and read the local - which the emitted C++ declares at the top of
  the function, uninitialized: `val count = count + 1` after a parameter `count` returned
  the parameter plus nothing, a block's `val total = 40` was folded into the outer
  `total`'s constant, and a file-level val or a function was rejected where a local of
  its name was declared later (`stress/local-scope` pins the shapes: eight errors before,
  the expected nine lines now). The lowerer answers from where a declaration stands, as it
  reads the body, and names the frame slot (`impl_specs/linear-il.md`, "Lowering from the
  syntax"). A local read before its declaration, or after its
  block, is the checker's report now (`src/sema/SemaLocals.kt`;
  `stress/diagnostic-use-before-declaration`, `stress/diagnostic-use-after-block`):
  *'b' is used before its declaration: a local is visible only from its declaration
  onward*. A name the module answers for - a function, a file-level val, a type - is what
  the use says then, and is not reported; a name nothing declares anywhere is still C++'s.
- The oracle asks a binary expression's operands once (2026-12-19). Its rule for `a + b`
  inferred the left operand's type three times and the right one's again per operator
  candidate, so one concatenation took time exponential in its pieces - 246 ms at six,
  72 s at nine - in the emitter's reach walk, which asked at every `+` (the walk is gone,
  2026-12-29: the reach reads an operator off the op's record). `stress/concat-pieces`
  pins it: over 120 s before, 153 ms after; the emission is byte-identical.
- The compiler is linked with a 64 MB stack (2026-12-19). It walks nested syntax
  recursively in every pass, and with the linker's default 1 MB it died at about sixty
  nested `+` terms, or a hundred and twenty nested calls or `if`s - a stack overflow, no
  diagnostic (`ai/building.md`, "The compiler's stack"). `stress/deep-nesting` pins the
  depth: three thousand nested terms compile now. A build by hand has to keep the flag
  (`docs/getting-started.md`); on Linux the shell's limit stands in.
- The `for` template's parts are facts on its nodes (2026-12-19; the linear-form plan's
  step 9). The parser stamps the machine's declaration, its out slot, the loop variable's
  binding and the step call (`ForTemplate`, `ForMachine`), and the nine readers ask the
  node - the `for` promotion, the typing of the slot, the borrow pass's provenance and its
  trusted step, the flattenings' refusals - where they read the `_sm_for`/`_sm_item`
  spellings. The names stay; nothing decides by them (`impl_specs/for.md`). The emission
  did not move.
- An opcode's operand tokens are split once (`ilOperandTokenTable`): `ilOperandKind` split
  the signature string on every question, and the passes ask it about every operand of
  every instruction. Found while timing the operator record above, which cost about 1% for
  that reason and none of its own; the fix reads 3.1% faster on the self-transpile
  (measured on a loaded machine).
- The structural check reads an op through its pointer and spells nothing until it has a
  finding (it formatted a line and an opcode per instruction, and copied the instruction):
  44 to 9 ms in the phase timers.
- The self-transpile's *wall* time moves about 4% between two layouts of the same source
  (two functions moved within one file) - more than most changes. A single build per side
  cannot settle a change under a few per cent; time the stages in both compilers instead
  (`impl_specs/linear-form-plan.md`, "Re-taking the measurements").
- `--diagnostics time` prints one line at the end: the compile's stages, the emission's
  steps and a body's stages, in milliseconds. Its first reading on the self-transpile
  (about 4.0 s): the body pass is 2.9 s, and inside it the *finishing* of the lowered
  syntax (`linFinishForEmission`) is 1.33 s - a third of the compile, more than the whole
  IL after it (0.85 s). Since a body goes from the syntax to the ops (2026-12-26): the
  emission 2.35 s and its bodies 2.21 s - the lowering from the syntax 1.01 s, the passes
  after it 0.97 s, the statement stages 2 ms (19 machine bodies) - and 3.6 s for the whole
  transpile by the wall, 4.4 before.
- An enum's `toInt()` reads its receiver as a value, on any receiver. It used to compile
  only when the receiver was a plain local or a parameter: a file-level variable, a member
  or an element was emitted as a cast of the *address* (C++ `C2440`), and the compiler's
  own sources bound a local first. `stress/enum-toint` pins it; the workarounds are gone.
  A pointer to the enum itself as the receiver (`p.toInt()`, `p: *Color`) was the shape
  left out - a cast of the pointer, `C2440` again - and reads what it points at now
  (found by the correctness review).
- The lowering settles, or says which body does not. A `&&`/`||` in a *value* position
  over plain operands (`c = a || b`, `return x || y`, `val d = a && b`) hung the compiler
  since the expression lowering was written (2026-10-02): the pass bound the chain to one
  slot and a guard jump, handed the statement back as it stood - the temporaries dropped -
  and still answered "changed", so every round redid the same work. The statement is
  rebuilt around them now, both of the lowering's loops are bounded, and a body that does
  not settle fails the transpile with `internal:`, naming its function, its file and the
  stage that kept answering (0.16 s where it used to hang). `--diagnostics time` reports
  the rounds: 5,754 over 2,025 bodies on the compiler's own tree. `stress/short-circuit-value`
  pins the shape and what it is for - an operand the operator skips is never evaluated. The
  compiler's own tree never held the shape, which is how it went unnoticed: one operand
  that is not plain rebuilt the statement for another reason.
- A `for` around a suspension compiles, in a generator and in a task. The yield and task
  rewrites make every declared local a field of the machine, and used to leave the lowering's
  temporaries as locals of the step; a `for`'s iterable is not one statement's temporary - the
  iterator field holds its address, and under `--for-walk` the element is a temporary live
  across the suspension. So `for (x in xs) { yield x }` answered the first element for every
  one, `suspend fun total(n: Int)` looping over a range answered 29890 for 6, and a plain
  temporary made before a suspension and read after it was lost. Two rules, shared by both
  rewrites (`yldHeldSlots`, `yldLiveSlots`): a slot is a field when a field holds its address -
  through what the field was made from, since a span views the list that owns the storage - and
  when it is live into a resume point. `stress/yield-for` pins twelve shapes in both
  configurations of the loop; the previous compiler crashes on its first line. The address
  rule is coarse on purpose (a bare scalar name is addressed into a `*T` parameter too), which
  costs two `Int` fields in prelude machines and is what the call record's per-argument
  conversion will settle (`impl_specs/linear-form-plan.md`, step 8). The liveness walk
  reads the target of a compound assignment too - a hole nothing reached, found by the
  correctness review and counted shut (`impl_specs/yield.md`).
- A view yielded out of a temporary is kept. A `yield` stores its value into the machine's
  `current`, and the address rule read only the stores the *body* makes - so `yield
  spanOf(listOf(i, i + 10))` left the list in a local of the step, and the consumer crashed,
  or read `0:128` for `0:10`. A `yield` is the definition of one more field now
  (`stress/yield-span`, five shapes; the previous compiler answers wrong on its first line).
  A view yielded from a *literal* is kept too (`stress/yield-span` ten shapes,
  `stress/yield-for` thirteen): the text a string literal is has storage of the step, made
  after the rewrite by the IL's frame, for exactly one shape of an argument - a literal bound
  to a pointer-typed parameter - so both rewrites bind such a literal to a declared local
  ahead of its statement before the fields are collected, by signature and asking no type
  (`impl_specs/yield.md`, "A literal."). A body that both yields and awaits is still
  refused, and its report says why now.
- A `suspend fun` does not return a view of its own storage. The caller copies the result out
  of the task and then releases the task, so such a view was dead on arrival whatever the
  task kept it in - `1 1` for `7 8`, compiled and run. It is the compiler's report now, at
  the `return`, naming the two ways out (five shapes pinned, `stress/diagnostic-task-view` and
  four beside it). A view is the declared return type through its aliases, never a callee's
  name, and every value is read by the type the type pass gives it: a view or a pointer a
  local of the task holds reaches where it was stored from, and what was stored there - by an
  assignment, through a method, by a callee the local was handed to - is what decides
  (`impl_specs/async.md`). `stress/task-view` is the control, nine shapes that build; three of
  them a coarser first cut of the rule refused. Not read: a view *inside* what a task returns
  (`Opt<Span<Int>>`), which is the borrow rule's hole in a plain function too. No task in the
  compiler's tree, in the examples or in the benchmarks answers a view, so nothing else
  moved.
- A container argument to a `suspend fun` builds, and was the plan's next hole. The factory
  takes the callee's parameters as the borrow rewrite left them (a container the body only
  reads is a pointer), and its call is built by the task rewrite, which converted nothing: so
  `sizeOf(s)` passed a `Str` where the factory wanted a `Str*` (`C2664`), and a packed call
  passed three arguments for one (`C2660`). The rewrite converts the arguments where it builds
  that call now: a pointer parameter gets the address of a field of the caller's task, or of a
  static, and anything else is copied into a field first - the callee reads the address after
  the caller's step has returned, so a local of the step would have built and read a dead
  frame, and the emitted C++ was read for it (`impl_specs/async.md`). A callee that writes its
  parameter still gets a copy. The constant-parameter fold declines a parameter the body writes
  now, which is what let a literal reach a writing callee (it was `cannot assign to val`).
  A container handed to a *spawned* task is a copy now too: a factory the program spells
  itself has a twin taking the borrowed containers by value, each copied into a field the
  child owns, and C++ picks the twin for a call by value (`stress/task-spawn-copy`; a plain
  function enqueues on a compute queue and returns, so a borrow would read a dead frame).
- A packed call to a `suspend fun` builds: `totalOf(1, 2, 3)` is one fresh list, made in a
  field of the caller's task before the factory call and handed on as any field's value -
  the field's address for a pointer parameter, the field itself for a value one
  (`stress/task-pack`: a pack of literals, of a local, inside a suspending caller, to a
  callee that writes its list). It was `C2660`, then the compiler's report; the empty pack
  still is C++'s.
- A machine in a `suspend fun` builds, and so does a generator over one declared after it. A
  task keeps a machine as a field by value, and the machine's class was written where its own
  function stands on the prototype pass: a task declared before the generator it held named a
  class C++ had not seen (`C3646`, from the emitted file, with no report of the compiler's,
  and no way out in the source when the machine was a module's). A struct goes after the
  structs its fields name by value now - it waits for the function that makes the machine, and
  a chain orders itself (`impl_specs/async.md`, "A machine in a task"). The count came first:
  nothing in the tree, 23 task fields in the corpus and each already after its machine, so no
  golden moved and neither did the tree's bytes (`stress/task-machine`). The right program
  behind it closed with the second commit: a linq call on a machine the task *holds*
  (`m.toList()`) attached the receiver slot's type - the field's *address*, `M*` - as the
  call's `_SmIter` argument, where the template takes the class (`C2664`);
  `attachMachineCallArgs` reads through the pointer now, as `ilCallNode` does for the argument.
- A member call on a machine that resolves to nothing is the compiler's report, at the call:
  *no member `toList` on a machine that yields `Bool`*. The emitter's arm for a machine
  receiver whose callee resolves to nothing was the generated surface's, and it never looked
  at the name - any member call on a machine was spelled `advance(&m)` or `tryAdvance(&m,
  ...)`, for C++ to refuse. The count came first: over the tree and the corpus, in both
  configurations, `advance` and `tryAdvance` and no other name reach the arm; so the surface
  is a stamp now (`IlCallSurface.MachineStep`, by name in `ilCallSurface`), the arm requires
  it, and what has none is refused (`stress/diagnostic-machine-member`, `-local`).
- A `suspend fun` has no value, and naming one where a value is expected is the compiler's
  report at that use: `applyIndirect(leaf, 7)` transpiled, and C++ refused a name that is not
  there (`C2065`) - the coloring is name-level and cannot see the indirect call, but it can
  see what would feed it. The plan's default, a report on an indirect call in a suspending
  body, would not have fired on the plan's own example (the indirect call is in a plain
  one); the use as a value is where it is refused (`stress/diagnostic-task-value`). A call's
  callee is not that, and a local that shadows the name is its own.
- A file-level variable is not folded past a class's member function. The analysis that
  decides which names are constant (`src/optimizations/FoldGlobals.kt`) walked a module's
  top-level functions alone, so a write made in a member, a member's parameter or local that
  shadowed the name, and a name handed to a member function through a pointer parameter were
  all invisible - and every read of the name became its initial literal: `late = late + 1` in
  a member emitted `ns1_late = 1;`, and `return budget + budget` emitted `return 6;` for a
  parameter of `7`. It hid because the analysis is by name over the whole program: `x.toString()`
  marks a name addressed and a name passed to any function with a pointer parameter is marked
  borrowed, so a probe that prints the variable directly answers right. `stress/statics-member`
  pins the three shapes (`0` where the program says `2`, on the previous compiler) and the
  fold that still reaches a member; one walk covers the whole module now, and the compiler's
  own emission is byte-identical - its sources never hit the hole (`impl_specs/statics.md`).
  Found by a timing probe whose own counter read `0`.
- What is left of the plan is ordered (`impl_specs/linear-form-plan.md`, "The order of work",
  2026-12-05), and it began with two miscompiles that were on record and not rejected; both
  are closed, step 10's two commits, and the right program that did not build after them,
  step 11. The first, a view yielded from a literal, is
  repaired, which found two more spellings of the same hole and a third miscompile beside
  them: a task factory's argument was read at the top of every entry, before the statement
  that sets it (`val k: Int = 3; tasksSpawn(workTask(k))` answered `1 2 0 done`;
  `impl_specs/async.md`). The plan's default was to refuse both shapes first, on a probe that
  bound the literal at the slot's definition, hoisted to the top of the body - which repairs
  the plain shape and breaks the loop's. The binding that landed is of the literal's
  argument, made where its statement is, and the loop is right under it. What is left: the
  refusals the C++ compiler gives in the compiler's place - two wrong programs, and two right
  ones found on the way - a machine kept in a local of a `suspend fun` (closed, step 12's
  first two commits, with the linq call on it) and a container handed to a spawned task
  (closed, its fourth), the two wrong programs are the compiler's reports (the fifth and
  the sixth), and the pack behind them builds (the seventh); then the finishing's loop
  (step 13) and the static initializer (step 14), both in; `SpanOf` (step 9) is in as well
  (2026-12-21), the walk on by default - the next bullet.
- The finishing is the largest of a body's stages, and the `time` topic reads its loop (step
  13's first commit). Three byte-identical commits since take it down by about a third, each
  measured as alternating release pairs on the compiler's own roots: the outer loop
  (`src/linear/SimplifyNames.kt`, since deleted) runs the peephole, the flattening and the optimizer again only
  when what they read moved or a guard stopped them (`LinProgress.Bounded`) - 17%;
  `linOptimizeBody` (`src/optimizations/Optimize.kt`) carries a reads/writes fact table over its
  passes, runs a pass again only when a pass that wrote what it reads moved, and reports
  what it wrote up to the outer loop (a pass that renames locals and drops leading
  declarations wakes neither the peephole nor the flattening; the one that did, the local
  merge, is on the form now) - 15% more; and the expression
  folds read a statement before they rebuild it (`foldHasWork`, `src/optimizations/FoldExprs.kt`:
  179,949 statements read on the compiler's own roots, 57 rebuilt) - the optimizer's stage 22%,
  the finishing 10%. This machine's fast and slow cores read 1.7x apart, so a reading is only
  compared with its own pairs. The step's last candidate ended by its stop rule (the
  flattening's whole jump-name collection is 1.2% of the finishing, and a lazy one would still
  need 27% of its items). The commit after it is in: the fold walk answers for one visit now
  (a shared "changed" latch used to fold one statement's expressions a run;
  `impl_specs/fold-math.md` records the lesson), which gives back the folds a merge had hidden
  - the statement `mergeLocals` could merge a temp before its constant was folded, and
  `return 0 - 1` stayed a temp assigned `-1` and returned (`stress/fold-walk`; six goldens
  moved, all of them the prelude's two shapes). A constant spelled over three statements can
  still stop at two: `foldConst` leaves an operation between literals for `foldAll`'s next
  round. The merge that ran first is on the form now, and last.
- A file-level variable's initializer is a body. It was spelled from the syntax alone, so
  it got none of the lowering a body gets: a lambda in one was `unsupported: a lambda
  outside a closure construction`, and a union class's construction in one was refused; and
  a call in one reached the emitter with no record, the one path that still asked the call
  rule (`ilCallSurface`) a second time with the emitter's own tables. Each file's
  initializers are now the statements `name = initializer`, run through the lowering, the
  type pass, the finishing and the IL, and spelled in a block of their own inside
  `simse_initStatics()` - one block per file, because each body numbers its temporaries from
  the first and a report must name the file. The pin (`stress/statics-init`, an emission
  golden) opened three holes no program could reach before: a lambda written into a static
  had no type to convert into (its omitted parameter types now come from the variable's
  declared type, as a local's do), a call through a static of callable type was spelled by
  bare name (`handler(2)`; now through its value), and a function an initializer called was
  kept from the out-parameter ABI (15 on the compiler's tree take it now). What moved in a
  program: the block, and a call's value going through a declared temporary - six goldens,
  every line one of the two shapes. The emitter's second ask, and its spelling of a list
  literal from syntax, are gone; what it still spells by name are the call nodes it builds
  itself (1,489 on the tree: constructions, the `Res`/`Opt` arm builders). Time is at parity
  over nine pairs (`impl_specs/statics.md`, "The initializer is a body").
- A span conversion is an operation. `spanOf(c)`, `spanOfArray(c)` and `spanOfStr(c)` were
  calls like any other - 1,800 on the compiler's own tree, 11% of its calls - each recognized
  by its callee's name; they are `SpanOf dst, method, src` now (the linear-form plan's step 9,
  its first commit), read off the resolved declaration's shape and spelled as the call each
  was. The emission is byte-identical: the tree plain and with the walk, the 130 corpus cases
  that emit and the reports of the 71 that do not, the 45 goldens. The identity conversion
  (`spanOfStr(v)` on a view) stays a call - the structural check found it while the commit
  was built, which is what an op's own check is for. The span binding still runs on the
  syntax; the for-walk's finding and proof read the ops now (next), and its rewrite is the
  step's other commit.
- The for-walk's finding and proof read the form (step 9's second commit, first half; the
  rewrite is the next bullet). Under `--diagnostics walk`, `src/linear/ForWalkIl.kt` runs on every
  body after the extraction and prints one line per `for`: where it stands, what it iterates,
  the form, and the decision, each refusal naming its op (`impl_specs/for-walk.md`, "The
  walk on the form"). It reads no name - the loop is the step as its first op, the machine
  what the call that defines it built - and it finds the template in a plain body and in a
  flattened one (a generator's, a task's), where the machine, the counter and the loop
  variable are fields of the state object. Its proof runs on storages - a slot, a field of
  one, an element of one - so `total = ...` is not read as a write of `self.xs`. Two walks
  traced on the same sources: on the compiler's own tree 480 loops walked by both, 332
  refused by both, none walked on the form that the syntax refuses for stability; in the
  corpus 128 and 13. The one fact it needed that a call's record did not carry it carries
  now: `IlMethod.unplaced`, a callee the borrow fixpoint could not place - the syntax's
  "refuse a call in no table" was load-bearing (a callee can write a file-level variable
  that is the loop's root). Three hazards programs written for it - a plain body, a
  flattened one, a yield inside the loop - catch three wrong first cuts, each a loop traced
  "walked" with none of its ops proved. The emission is byte-identical: all 195 corpus
  cases, each with its own compiler arguments.
- The for-walk on the form rewrites each loop it proves (step 9's second commit, second
  half), under `--for-walk-il` - beside the syntax's `--for-walk` until the switch (the
  next bullet). The
  loop loses its machine and becomes the counter walk: the counter is bumped at the top
  of the header, so a `continue` and a flattened body's resume need no retargeted jump;
  the value, indexed, pointer and range forms, in a plain body and in a flattened one,
  where the header reads on every entry what the preheader used to hold (the span from
  its field, a range's address again, the indexed counter from its field) - a value-form
  loop that holds a yield is refused there, its counter being a slot
  (`impl_specs/for-walk.md`, "The walk on the form: the rewrite"). In the corpus's own
  programs 137 loops are rewritten and 30 refused; with the flag off the emission is
  byte-identical. `stress/for-walk-form` runs every form, its expectation by hand.
- `--for-walk` is the walk on the form, and there is one walk (step 9's third commit).
  The tree-level walk is deleted - `forWalkAt`, its flag, its node builders and its call
  in `promoteForLoops`, 613 lines of `src/sema/SemaCall.kt` - with the flag that kept the
  two apart, `--for-walk-il`. The helpers it shared with the span hoist and the name
  simplifier stay; the ones named for it say what they do (`semaRenameNode`,
  `semaRenameAll`, `semaPosAttrs`, `semaNameExpr`). `--diagnostics walk` traces the walk
  (`forWalk ...`), `--diagnostics sema` no longer does. With the flag off the emission is
  byte-identical: the 131 corpus cases that emit and the reports of the 71 that do not.
  One emission golden moved, `for-template`'s, and was read hunk by hunk
  (`impl_specs/for-walk.md`, "The switch"). *Measured on the form*, the step's accept
  (the bench suite twice each way, the self-transpile in nine triples): `sum` 200 / 213
  ms off against 154 / 129 walked, the self-transpile 6,008 against 5,845 - the
  tree-level walk stood at 126 / 159 and 5,857; particles, that walk's cost, at parity.
  The walk stays off by default. *Found by that
  reading:* a walked loop's machine is still emitted - the emitter's reach is a fixpoint
  over the syntax, computed before the body pass - and a name reaches its whole family
  (`task-chain`: one loop, walked, three machines kept): over the corpus's 131 cases that
  emit the tree-level walk made the emission 1,976
  lines shorter than with the walk off, this one makes it 189 longer. Paid by the next
  bullet.
- The emitter's reach sees the walked form (step 9's fifth commit; `impl_specs/for-walk.md`,
  "The reach over the walked form"). Under `--for-walk` the program's ordinary definitions
  are written once before anything depends on the reach - before the types are decided -
  into a capture the bodies pass performs where each definition stands; with the forms
  known, a machine's name that nothing builds any more is left out of a second collection
  of the reach, names and types, and the machine's class and functions go with it. *With
  the walk off the emission is byte-identical:* the 134 corpus cases that emit, each with
  its own arguments, the reports of the 73 that do not, and the compiler's own sources.
  *With the walk on, 21 files are smaller and none larger* - no file gained a line: over
  the 134 cases the walk stood 189 lines over the walk off and stands 1,734 under it
  (`task-chain` 1,552 to 1,372, its three machines gone; `for-template` 1,549 to 1,497,
  the pointer form's). The compiler's own sources are identical both ways: its refused
  loops keep every name. One golden moved, `for-template`'s, two hunks of deletions, read
  and copied over by hand. *Found by the reading:* the pointer form's walk spells `atPtr`,
  reached until now only through the machine's `advance`; what the forms call is a seed of
  the second collection for that reason. *What stays, by rule:* a refused loop kept the
  name's whole family (`for-template` kept `Range`'s machine with `Span`'s - paid by the
  next bullet), and what is not planned - prelude bodies, file-level initializers,
  destructors, tasks - keeps its machines. Under the walk a `--profile` build numbers its
  sites by first emission, the program's definitions first, and a program with two errors
  may report the other one first. The self-transpile is at parity (minimum 3,853
  ms against 3,699 with the walk off, 3,813 against 3,797 with
  it on, in nine alternating pairs each). Verified: `bun tools/stress.js` - **207/207**
  with the emission goldens, **207/207** with `--for-walk --verify-il`.
- A machine's wrap is reached per machine (step 9's sixth commit; `impl_specs/for-walk.md`,
  "The wrap per machine"). The reach kept a template's name while anything made it, and a
  name reached its whole family - `for-template`'s refused loop kept `Range`'s machine with
  the `Span` one it builds. Under `--for-walk`, when every wrap call of a name stood in a
  planned declaration and nothing else calls the name, the planned forms say which machines
  they build, and a wrap's prelude body is reached only by the machine it lowers to. With
  the walk off the emission is byte-identical; with the walk on, 8 corpus files are smaller
  by 43 to 103 lines and none larger - over the 134 cases the walk stands 2,284 lines under
  the walk off - and the compiler's own sources 107 lines shorter (`Range`'s and
  `SteppedRange`'s machines gone). One golden moved again, `for-template`'s. The
  self-transpile is at parity (minimum 3,930 ms against 3,847 with the walk off, 3,959
  against 3,947 with it on, in nine alternating pairs each). Verified: `bun
  tools/stress.js` - **207/207** with the emission goldens, **207/207** with `--for-walk
  --verify-il`.
- The walked loop's element reaches the loop variable before the body reads it (step 9's
  seventh commit; `impl_specs/for-walk.md`, "The index nothing reads"). In a flattened body
  the rewrite read the index binding by its offset, and an index nothing reads has none: the
  element landed after the body's first read of the variable - a step late, a task answering
  `4` for `7`, unseen by the verifier, whose finding is of slots - or inside an inner loop,
  past a label a resume jumps to. The binding is asked for by what it is now, and with none
  the element follows the test. With the walk off the emission is byte-identical; with it on
  no corpus case moved. `stress/for-walk-index` pins it, each expectation by hand; found
  while placing the suspension's callees (next). The self-transpile is at parity (minimum
  3,903 ms against 4,040 with the walk off, 3,946 against 4,076 with it on, in nine
  alternating pairs each). Verified: `bun tools/stress.js` - **208/208** with the emission
  goldens, **208/208** with `--for-walk --verify-il`.
- The suspension's two synthesized callees are placed (step 9's eighth commit;
  `impl_specs/for-walk.md`, "The suspension's callees"). The task lowering spells a
  suspending call as `<f>Task(args)` and `<f>_smResult(handle)` beside the protocol's three
  natives - names no table placed, so the proof refused every loop a suspension stood in.
  They are placed where they are made, by what the callee writes, and a loop with a
  suspension in it is walked or refused as the same call would be without `suspend`; the
  value form keeps its machine. With the walk off the emission is byte-identical; with it on
  one case moved, the new `stress/for-walk-suspend`, its golden the emission. *Surveyed:* 24
  of the 209 cases keep a prelude machine with the walk on - refused loops, loops not of the
  walk's shape, and loops outside the plan, among them the prelude's own `resourcesGet` and
  `resourcesHas`, walked, their machine kept in every case that reaches them. The
  self-transpile is at parity (minimum 3,705 ms against 3,852 with the walk off, 4,038
  against 4,185 with it on, in nine alternating pairs each). Verified: `bun tools/stress.js`
  - **209/209** with the emission goldens, **209/209** with `--for-walk --verify-il`.
- A reached prelude body is planned, and counted once (step 9's ninth commit;
  `impl_specs/for-walk.md`, "The prelude bodies"). The resource table is read by two prelude
  loops, `resourcesGet` and `resourcesHas`, both walked, and every program that reached them
  kept `Span_iterValues_yieldable`: the plan left prelude bodies out, and the first
  collection counted a prelude loop once per round of its closure. Both are mended. With the
  walk off the emission is byte-identical; with it on six files are smaller and none larger
  - five lose the whole machine, `escape-callable` two of its three - and the walk stands
  367 lines under where it did over the 137 cases. `stress/for-walk-prelude` pins it, its
  golden the emission. The self-transpile is at parity (minimum 3,878 ms against 3,989 with
  the walk off, 3,946 against 4,101 with it on, in nine alternating pairs each). Verified:
  `bun tools/stress.js` - **210/210** with the emission goldens, **210/210** with
  `--for-walk --verify-il`.
- The verifier reads a state object's fields, on a resume's path (step 9's tenth commit;
  `impl_specs/for-walk.md`, "A field read before its write on a resume's path"). `--verify-il`'s
  finding was of slots, and a flattened body keeps its named locals in fields: the seventh
  commit's bug - a loop variable's field written a step late - was silent. The dispatcher is
  read off the body's first ops (a chain of tests of one field against literals), the state
  object's fields become storages after the slots, and at a join they leave the dispatcher's
  jumps out and take each return's edge to the label its literal resumes at. Seen catching
  that bug built again in a probe: 2 findings on `for-walk-index`, silent before. The
  emission does not move; `--verify-il` reports nothing over the corpus or the compiler's own
  sources, with the walk off and with it on. The self-transpile is at parity (minimum 3,916
  ms against 4,024 with the walk off, 4,053 against 4,163 with it on, in nine alternating
  pairs each). Verified: `bun tools/stress.js` - **210/210** with the emission goldens,
  **210/210** with `--for-walk --verify-il`, **210/210** with `--verify-il` alone.
- The second collection's seed is a name the first collection had (step 9's eleventh commit;
  `impl_specs/for-walk.md`, "The seed is a name the first collection had"). Under the walk
  the reach's second collection seeded every name the planned forms call, `size` and
  `simse_lenOf` among them - spelled inline, their bodies emitted and nothing calling them.
  A name is seeded now when a declaration answers it and the first collection had it, which
  is what the seed is for: a name only a gone machine's body reached. Byte-identical
  everywhere, with the walk off and with it on. The self-transpile is at parity (minimum
  3,859 ms against 3,963 with the walk off, 4,030 against 4,086 with it on, in nine
  alternating pairs each). Verified: `bun tools/stress.js` - **210/210** with the emission
  goldens, **210/210** with `--for-walk --verify-il`.
- A generator's and a task's bodies are planned (step 9's twelfth commit;
  `impl_specs/for-walk.md`, "A generator's and a task's bodies in the plan"). The plan
  refused the flattened bodies, so their loops were walked but their wraps counted outside
  it, and the state class kept the machine's field with the machine's class in the file. A
  generator's machine is the prototype pass's as before - in the plan it runs dry, for the
  walk and the calls - a prelude generator is not planned, and the state object's field a
  walked loop leaves dead is left out of the class. With the walk off the emission is
  byte-identical; with it on six files are smaller and none larger - `task-spawn-copy` and
  `for-walk-index` lose the whole of `Span_iterValues_yieldable` - and over the 138 cases
  the walk stands 477 lines further under the walk off. `stress/for-walk-plan` pins it, its
  golden the emission with no machine in it; one golden moved, `for-walk-suspend`'s. 17 of
  the 211 cases keep a prelude machine now, none for a wrap outside the plan. The
  self-transpile is at parity (minimum 3,967 ms against 4,019 with the walk off, 8,153
  against 8,146 with it on, a series the machine ran at about half its speed, both of a pair
  alike, in nine alternating pairs each). Verified: `bun tools/stress.js` - **211/211** with
  the emission goldens, **211/211** with `--for-walk --verify-il`.
- The value form's counter is a field in a flattened body (step 9's thirteenth commit;
  `impl_specs/for-walk.md`, of that name). In a task's or a generator's body the walk's
  counter was a slot of its own, which a yield drops, so a `for (x in xs)` with a yield or a
  suspension inside it kept its machine - 26 loops in the corpus. The counter is kept now in
  the field the machine went into, read on every entry to the header and written back after
  the bump; the planning stage records the field and the prototype pass writes it an `Int`.
  With the walk off the emission is byte-identical; with it on five of the older cases move
  and no other, and no loop is refused for its counter. `stress/for-walk-counter` pins it,
  its golden the emission with no machine in it; 13 of the 212 cases keep a prelude machine,
  from 17. The self-transpile is at parity (minimum 6,281 ms against 6,388 with the walk
  off, 6,233 against 6,297 with it on, in nine alternating pairs each). Verified:
  `bun tools/stress.js` - **212/212** with the emission goldens, **212/212** with
  `--for-walk --verify-il`.
- `shr` places: the three u64 arithmetic natives are marked `borrow` (step 9's fourteenth
  commit; `impl_specs/for-walk.md`, of that name). Two loops were refused by the for-walk as
  `call: unplaced shr` because a body-less `UInt64.shr` without a mark blocked the name; the
  native and its two siblings are `borrow fun` now, as `listOf` is, and the loops walk. The
  mark is the reference promotion's word too, so with the walk off the emission moves where
  `gzCrc32`'s callers' parameters are passed by reference instead of copied - in `gzip`, in
  `zip` and in the compiler's own sources - everywhere else byte-identical and every output
  kept. `stress/for-walk-callee` pins it; 11 of the 213 cases keep a prelude machine, from
  13. The self-transpile, each compiler in its own tree, is a little ahead (minimum 3,811 ms
  against 3,858 with the walk off, 3,922 against 3,981 with it on, in nine alternating pairs
  each). Verified: `bun tools/stress.js` - **213/213** with the emission goldens,
  **213/213** with `--for-walk --verify-il`.
- The span binding's classifier on the form, under `--span-hoist` (step 9's fifteenth
  commit; `impl_specs/for-walk.md`, "The span binding on the form: the classifier, traced").
  The span binding ran on the syntax alone; `src/linear/SpanHoistIl.kt` reads the same loops
  off a body's ops - by the back edge, a flattened body's included - and weighs each root as
  the tree does, refusal for refusal and in its order. Nothing is rewritten yet: on the flag
  the tree's pass answers nothing and the form's classifies and traces (`--diagnostics
  spanhoist`), so a program compiled with it gets no span binding at this step. *The two
  decision traces are the same sets*: the corpus's own files 213 of 213 cases, the prelude
  and the modules 74 of 74 lines, the for-walk off and on; the compiler's own sources 658
  lines in both of 665 and 682, the rest four families read to their ops. With the flag off
  the emission is byte-identical - the 213 corpus cases, the walk off and on under
  `--verify-il`, and the compiler's own sources; under it the corpus passes, its outputs
  kept. `--showLinearRepresentation` dumps every body now, a task's, a machine's and a
  lambda's with the plain ones. The self-transpile is a little ahead (3,981 ms at best and
  3,983 at median against 4,085 and 4,105, three runs each). Verified: `bun tools/stress.js`
  - **213/213** with the emission goldens, **213/213** with `--for-walk --verify-il`,
  **213/213** under `--span-hoist`, its emission goldens off.
- A counted reference to a container is read through before a span conversion (step 9's
  sixteenth commit; `impl_specs/for-walk.md`, of that name). The span conversions take a raw
  pointer, and a `&T` argument is not read through for a `*T` parameter; the `for` promotion
  and the span hoist wrote `spanOf(c)` whatever `c`'s type was, so no `for` over a
  `&List<T>` and no loop indexing one - a `&Str` too - compiled. The argument is `*c` now,
  the box's raw pointer. `stress/span-reference` pins it, its golden the emission; the
  corpus is 214 cases, 51 with a golden. With the walk off the emission is byte-identical
  everywhere else. The self-transpile is at parity (3,993 ms at best and 4,009 at median
  against 4,056 and 4,121, three runs each). Verified: `bun tools/stress.js` - **214/214**
  with the emission goldens, **214/214** with `--for-walk --verify-il`, **214/214** under
  `--span-hoist`, its emission goldens off.
- An index that is a base stays on the container when a loop's span is bound (step 9's
  seventeenth commit; `impl_specs/for-walk.md`, of that name). The span binding rewrote
  every `c[i]` of a bound loop to the span's index, and an index read on a span is the
  getter's value: `c[i].tag = v` stored into a copy and was lost, in the compiler's own
  `semInferLambdaParams` too. A base is not rewritten now, and a loop whose every read is a
  base binds nothing. `stress/span-place` pins it, its golden the emission; the corpus is
  215 cases, 52 with a golden. The self-transpile is ahead (3,972 ms at best and 3,980 at
  median against 4,258 and 4,280, three runs each). Verified: `bun tools/stress.js` -
  **215/215** with the emission goldens, **215/215** with `--for-walk --verify-il`,
  **215/215** under `--span-hoist`, its emission goldens off.
- An index read that is a call's argument stays on the container under the span binding
  (step 9's eighteenth commit; `impl_specs/for-walk.md`, of that name). An argument a `*T`
  parameter takes the address of was a copy's once rewritten to the span's index; a call's
  argument is a base role now. 32 goldens move, each read; in the compiler's own emission
  the span copies are 158 → 90. The self-transpile is ahead (3,714 ms at best and 3,753 at
  median against 3,875 and 3,894, three runs each). Verified: `bun tools/stress.js` -
  **215/215** with the emission goldens, **215/215** with `--for-walk --verify-il`,
  **215/215** under `--span-hoist`, its emission goldens off.
- The span binding's shape corpus is a stress case, `stress/span-shapes` (step 9's
  twentieth commit; `impl_specs/for-walk.md`, of that name): fifty loops, one shape each,
  the expectations by hand, the golden the tree's emission. The corpus is 216 cases, 53 with
  a golden. Verified: `bun tools/stress.js` - **216/216** with the emission goldens,
  **216/216** with `--for-walk --verify-il`, **216/216** under `--span-hoist`, its emission
  goldens off.
- An assignment's target stays on the container under the span binding (step 9's
  nineteenth commit; `impl_specs/for-walk.md`, of that name). An element written whole was
  still rewritten to the span's, and a `Str` element assigned a character literal did not
  compile; the write is on the container now. The tree's binding rewrites an element read in
  an expression and nothing else. `stress/span-place` pins it; two goldens move. The
  self-transpile is at parity (3,935 ms at best and 3,964 at median against 4,000 and 4,074,
  three runs each). Verified: `bun tools/stress.js` - **215/215** with the emission goldens,
  **215/215** with `--for-walk --verify-il`, **215/215** under `--span-hoist`, its emission
  goldens off.
- The span binding is made on the form, under `--span-hoist` (step 9's twenty-first
  commit; `impl_specs/for-walk.md`, of that name). The classifier answered and nothing was
  rewritten; `ilSpanApply` (`src/linear/SpanHoistIl.kt`) binds now, on the body's ops: a
  loop the proof accepts reads one span bound before it, by a fresh local in the hoisted
  storage, the conversion before the header's label - the header split where a jump enters
  the loop past it - and each read's base and record replaced by the span's; a loop that
  suspends inside takes the conversion before each read. The tree's pass is the default path
  until it is deleted. With the flag off the emission is byte-identical to main's for the
  144 cases that emit and the reports of the 73 that do not; the form's decisions are the
  tree's as sets on 216 of them. A `Str`'s span is typed `Span<Char>`, not `StrView`; the
  `Span` type is not marked, and a program that only binds reaches no `Span` operator.
  `stress/span-join` pins the split header. In the compiler's own emission under the flag
  the spans bound are 120 to the tree's 123 and the reads through the pointer 151 to its
  101. The self-transpile is ahead (3,889 ms at best and 3,893 at median against 3,949 and
  3,954, three runs each). Verified: `bun tools/stress.js` - **217/217** with the emission
  goldens, **217/217** with `--for-walk --verify-il`, **217/217** under `--span-hoist`, its
  emission goldens off, **217/217** under the flag with the walk and the verifier; the
  self-compile under the verifier, each flag, no finding; the bootstrap fixed point holds
  with the flag on too.
- A task's span across a suspension is a field of its state, under `--span-hoist` (step
  9's twenty-second commit; `impl_specs/for-walk.md`, of that name). A loop of a task that
  suspends inside had the conversion before each read; it keeps its span in a field of the
  task's state now, as the tree's binding does. The task's class is the prototype pass's and
  its type is registered on the body pass, each before the body is walked: the task's
  emitter reads the body once, before either (`ilSpanReadTask`), the pass recording the
  field each suspending loop needs, and appends the fields to the lowering's; the body pass
  makes the conversion and a `SetField` before the header, each read through the field. A
  loop that does not suspend keeps a local. `stress/span-task` pins three shapes of the
  field. Found on the way, each closed: under the walk the reading must precede the type's
  registration; the verifier passes over a pass's read of a field the body never writes now;
  and the first cut's dead base kept its declaration - sorted. With the flag off the
  emission is byte-identical to main's for the 145 cases that emit. The self-transpile is
  ahead (3,942 ms at best and 3,949 at median against 3,983 and 4,013, three runs each).
  Verified: `bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
  `--for-walk --verify-il`, **218/218** under `--span-hoist`, its emission goldens off,
  **218/218** under the flag with the walk and the verifier; the self-compile under the
  verifier, each flag, no finding; the bootstrap fixed point holds with the flag on too.
- A place goes through the span, under `--span-hoist` (step 9's twenty-third commit;
  `impl_specs/for-walk.md`, of that name). An element's place in a bound loop - its address,
  for a member's base, a field of the element, the receiver of its method, an inner index's
  base, or the argument of a `*T` parameter - had stayed on the container, as the tree's
  binding keeps it; it is taken through the span now, as a read is. The emitter spells a
  span's index through its pointer, an lvalue, so the address is the element's own. A loop
  that holds only places binds now. `stress/span-task` gains a place in a suspending loop,
  through the field. With the flag off the emission is byte-identical to main's for the 145
  cases that emit. The self-transpile is ahead (4,869 ms at best and 4,934 at median against
  5,063 and 5,120, three runs each, the machine at its slower speed). Verified:
  `bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
  `--for-walk --verify-il`, **218/218** under `--span-hoist`, its emission goldens off,
  **218/218** under the flag with the walk and the verifier; the self-compile under the
  verifier, each flag, no finding; the bootstrap fixed point holds with the flag on too.
- The tree's pass is deleted: the binding is the form's alone (step 9's twenty-fourth
  commit; `impl_specs/for-walk.md`, of that name). The span binding is made on the linear
  form (`src/linear/SpanHoistIl.kt`) for every compile now: the tree-level pass
  (`hoistSpanAt`), its proof and the flag `--span-hoist` are gone, and the default path is
  what the flag's was, byte for byte over the corpus. Thirteen emission goldens change in
  content, each rewritten and read. The self-transpile is at parity (4,282 ms at best and
  4,284 at median against the published compiler's 4,378 and 4,419, three runs each).
  Verified: `bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
  `--for-walk --verify-il`; the self-compile under the verifier, the walk off and on, no
  finding; the bootstrap fixed point holds.
- A loop that takes nothing is not bound (step 9's twenty-fifth commit;
  `impl_specs/for-walk.md`, of that name). A root the proof accepts of which the loop holds
  no read the rewrite takes - every read an argument a call takes by value, an element
  write, or a value that feeds one - was traced `bound` and numbered, and nothing was made
  for it; it is traced `nothing taken` now and spends no number. The corpus's emission is
  byte-identical with the slots' numbers set aside; five goldens are renumbered, each read.
  The self-transpile is at parity (11,541 ms at best and 11,564 at median against the
  published compiler's 11,520 and 11,747, three runs each, the machine at its slow speed).
  Verified: `bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
  `--for-walk --verify-il`; the self-compile under the verifier, the walk off and on, no
  finding; the bootstrap fixed point holds, the walk off and on.
- An option the driver does not know is refused by name (found at step 9's twenty-fourth
  commit, and its eleventh found item; `stress/diagnostic-unknown-option`). Any argument
  that was not an option was taken for a source file, and the compile failed inside it -
  `--no-such-option:1:1: error: expected 'package' declaration`, a report about a file
  nobody wrote; the deleted `--span-hoist` answered so. An argument that begins with a dash
  and matches no option is `simse: unknown option '<it>' (try --help)` now, exit 2, before a
  source is read. The corpus is 219 cases, 53 with a golden. The self-transpile is at parity
  (5,982 ms at best and 6,039 at median against the published compiler's 6,059 and 6,108,
  three runs each). Verified: `bun tools/stress.js` - **219/219** with the emission goldens,
  **219/219** with `--for-walk --verify-il`; the bootstrap fixed point holds.
- **The walk is on by default** (step 9's flip, 2026-12-21; `impl_specs/for-walk.md`, "The flip: the
  walk is on by default"). The for-walk runs for every compile: `--for-walk` is refused by name
  and `--no-for-walk` turns it off, the escape hatch if a walk is ever wrong. The flip had waited
  for the corpus with the walk on by the twin on Linux, a run this machine cannot make (no WSL);
  by the owner's word it does not wait. The walk's cost in transpile time was read first, on the
  published compiler, nine alternating pairs at each of the machine's speeds: two to three per
  cent of the median, within a pair's spread. The default emission is what the flag's was, byte
  for byte; eleven emission goldens are rewritten and read (30,728 to 30,072 lines, all smaller
  but `yieldable-receiver`); the compiler's own C++ is 129,397 lines. The loop's first corpus pass
  runs under `--verify-il` now - before, no pass verified the default path's IL - and its second
  is the corpus with the walk off. The self-transpile is a little behind (3,881 ms at best and
  4,129 at median against the published compiler's 3,949 and 4,017, five alternating pairs).
  Verified: `bun tools/stress.js` - **219/219** with the walk on and the verifier, **219/219**
  with the walk off; the self-compile under the verifier, each way, no finding; the bootstrap
  fixed point holds with the walk on.
- **A member chain of any length compiles** (2026-12-21; found while probing the note that the
  compiler's time is square in a body's nesting depth; `stress/deep-member-chain`). The emitter
  folds a run of single-use temporaries into one expression and rebuilds it by recursion, to
  twenty-four levels; a link asked deeper was spelled as nothing, and the transpile failed -
  `internal: ... ('GetField' cannot be expressed yet)` - at twenty-six links read whole,
  twenty-five in a comparison, twenty-four in a call's argument. A link that would stand at the
  bound is a named slot now, and the links that read it start again from its name (`ilFoldDepth`,
  `IlFrame.deepNamed`; `impl_specs/linear-form-plan.md`, step 5, "The bound"): two hundred links
  are eight lines of twenty-five reads. No other program's emission moves. The compiler's own C++
  is 129,480 lines. The self-transpile is at parity (4,218 ms at best and 4,428 at median against
  the flip compiler's 4,179 and 4,333, five alternating pairs). Verified: `bun tools/stress.js` -
  **220/220** with the emission goldens under `--verify-il`, **220/220** with the walk off; the
  self-compile under the verifier, no finding; the bootstrap fixed point holds.
- **A prelude that is not there is refused by name** (2026-12-21; the fifth found item of
  `impl_specs/linear-form-next-session.md`; `stress/diagnostic-missing-prelude`). A compiler run
  from any directory but a project's root found no `src/rtl` and said nothing: every prelude type
  read as unknown, and every `for` loop failed as an internal IL error of a body that never had
  its machine - a report about the compile, where the fault was the directory. The driver refuses
  before any source is read now, exit 2:
  `simse: prelude not found: src/rtl (run from the project's root, or name it with --prelude <dir>)`,
  and a directory that holds no `.kt` is named too. The refusal an explicit `--prelude` names has
  stood since before; it is pinned, which the harness reaches only through a named path - its cwd
  is always the repository root. No program's emission moves. The compiler's own C++ is 129,504
  lines. Verified: `bun tools/stress.js` - **221/221** with the emission goldens under
  `--verify-il`; the self-compile under the verifier, no finding; the bootstrap fixed point holds.
- **A literal passed to a counted-reference parameter is boxed from a slot of its own** (2026-12-21;
  the fourth found item of `impl_specs/linear-form-next-session.md`;
  `stress/literal-reference-arg`). `sizeOf("ab")` with `s: &Str` failed the transpile as
  `internal: the body of 'main' is not expressible in the IL (a slot operand out of the frame)`:
  `Box` reads a slot, and the extraction handed it the literal's pool operand. A literal is
  written into a fresh slot of its own type first now, at both places a box is made - an argument
  a `&T` parameter takes, and `&expr` - the frame's own register keeping the copy alive for the
  call. No other program's emission moves. The compiler's own C++ is 129,527 lines. Verified:
  `bun tools/stress.js` - **222/222** with the emission goldens under `--verify-il`; the
  self-compile under the verifier, no finding; the bootstrap fixed point holds.
- **An unused `val` initialised with `listOf` compiles** (2026-12-21; the first found item of
  `impl_specs/linear-form-next-session.md`; `stress/dead-val-list`). It failed as
  `internal: the body of 'ns1_main_task::run' is not expressible in the IL (unsupported type 'T')`,
  the position the prelude's own, in a plain function too; read once it compiled. Three faults
  stood under the report: a pack's slots were typed from the callee's declaration (`List<T>`) and
  not from the call's own bindings - which broke a live generic packed call as well; a dead val
  kept its initializer, and the extraction reached a literal with no destination; and the bare
  `listOf()` named no element type, so in a machine's or a task's body not even a destination
  typed it. All three are mended: the pack parameter is substituted, a literal nothing takes
  builds into a slot of its own and falls back to the position's type, and a dead store of a list
  literal is kept whole as a construction is. No other program's emission moves. The compiler's
  own C++ is 129,673 lines. Verified: `bun tools/stress.js` - **223/223** with the emission
  goldens under `--verify-il`; the self-compile under the verifier, no finding; the bootstrap
  fixed point holds.
- **A spawned task's own reference is dropped once** (2026-12-21; the task runtime,
  `src/rtl/_res.md`; `impl_specs/async.md`, "The runtime"; found while closing the linear form's
  records, whose twelfth item blamed the harness for a program that printed nothing). Whichever
  runner saw `Done` after `run()` used to drop it, and two runners can: the worker that ran the
  task's last suspension, delayed just past `run()`'s return while another resumes the task and
  runs it to the end, and that one. Both dropped, the count went one short, and the second freed
  the frame under its own guard and wrote its release into it - a heap-use-after-free in 97 of
  1600 runs of `stress/task-lifetime` under AddressSanitizer, sixteen at a time, all on the
  worker's guard release; in a plain build about one run in 300 ended with the program's own
  output lost, exit 0. `finish()` drops that reference now, under the guard of the thread that
  runs the body to its end; a runner drops its guard and nothing else; and `finish()` completes
  once, so the step-aside path of a generated body counts a task once. The compiler does not use
  the task runtime, so its own C++ did not move.
- **A `suspend fun`'s name no longer colors a prelude extension of it** (2026-12-21; the coloring
  pass, `src/sema/Async.kt`; the second found item of `impl_specs/linear-form-next-session.md`,
  closed; `stress/suspend-name-collision`). The coloring colored by the name a call spells, one
  node for every declaration of it, so a program's `suspend fun at` put the prelude's `Span<T>.at`
  in the async set beside it and `emitTask` refused the extension -
  `src/rtl:23:5: suspend: an extension function is not supported yet` - failing the whole
  transpile from a program the prelude's bodies never enter; every prelude extension name did it.
  Two cuts through the fixed point and a decision per declaration: a member call colors the node
  `.f` and a plain call the node `f`; a call a body makes through its own names is not an edge;
  and a declaration lowers as a task only when the color is its own - it declares `suspend`, or
  its own body reaches a colored node (`asyncOwnsDecl`) - the type `asyncFns` carries being the
  owning declaration's. The case pins four suspending functions named `at`, `size`, `get` and
  `toList` over prelude extensions of the same names. The corpus is 224 cases, 53 with an emission
  golden; no golden moved.
- **A suspending callee's effect is derived from what its body calls** (2026-12-22; the borrow
  proof, `bpBodyWritesOf` in `src/parser/BorrowParams.kt`, read by `tskPlaceFactory`; the third
  found item of `impl_specs/linear-form-next-session.md`, closed;
  `stress/for-walk-suspend-callee`). The task lowering places a suspension's synthesized `<f>Task`
  factory by what the callee writes, read off the three tables a call's record reads, and a callee
  in none of them - one whose body only calls a mutator - left the factory unplaced, refusing
  every loop a call to it stood in (`call: unplaced growTask`): sound, and less than the proof
  could say, since the factory runs the callee's body with the arguments as the borrow rewrite
  left them. The derivation is one level deep over the facts the fixpoint itself weighed - every
  call of the body placed by the proof's own tables, the written positions mapped through the
  slots its classification recorded - and refuses wherever the proof would: a write through what
  the body cannot attribute, an opaque call, a call no table places. The fixpoint could not answer
  it itself, its signatures growing only from `bpWritesNames`. The case pins a recursive `sort`
  beside a callee `shrink` that no table carries: the loop handing it another list is walked, the
  loop handing it the walked list is refused for what the factory writes, and the answers are the
  compiler before's. The corpus is 225 cases, 53 with an emission golden; no golden moved.
- **A member call no declaration of the receiver's type takes is refused** (2026-12-22; the type
  check, `tcReceiverDeclaresName` in `src/sema/TypeCheck.kt` and `tcCheckMemberCall`; the sixth
  found item of `impl_specs/linear-form-next-session.md`, closed;
  `stress/diagnostic-member-undeclared`). A member call the checker resolved to nothing about kept
  silent whenever the name was one anything declared: the check read the whole program's name
  index and walked away in the overload zone, so `kids.insert(0, 3)` spelled the C++ container's
  own member - the iterator-taking insert, which read 0 as a null position - and `List.getPtr`
  reached cl.exe; worse, `callTarget` bound a single same-named declaration by the arity alone, so
  the insert resolved to `Dictionary.insert` and the check's own guard never opened. The overload
  zone is narrowed to the receiver now: a call stays with C++ only when some declaration of the
  name - a class-body method, an extension, a native's - takes the receiver's type, both sides
  through their alias chains, a base through the derivation. The compiler's own tree carried the
  fault: `PromoteRefs` prepended through `ops.insert(0, ...)` (three sites, built through fresh
  lists now - the language's `List` has no positional insert), and the prelude and the tree called
  `List.clear` and `List.reserve` undeclared; both are declared now, in a `liststorage` section of
  their own. Thirty-three goldens move: each by that section's fifteen lines, `collections` and
  `minui-layout` also by a `reserve` call re-spelled to the native. No corpus case is refused by
  the stricter check. The corpus is 226 cases, 53 with an emission golden.
- **An enum's member report names the way its value prints** (2026-12-22; the type check's enum
  branch, `tcCheckMemberCall`; the tenth found item of `impl_specs/linear-form-next-session.md`,
  closed; `stress/diagnostic-enum-tostring`). A member call on an enum value the language has
  nothing for (`c.toString()`) was refused since the receiver's check by the plain `has no method`
  report every other receiver gets; before that the generated C++ read `c.toString()` on a plain
  enum and cl.exe refused it (`C2228`). The report now names the way out:
  `Color has no method 'toString' (an enum's value prints through 'toInt()')`, as the
  machine-member report names the machine's own members. `c.toInt().toString()` builds, and
  `println(c)` prints the value. The corpus is 227 cases, 53 with an emission golden; no golden
  moved.
- **A store or an address an index read would lose is refused** (2026-12-22; the type check,
  `tcReportIndexTemp` at the member-store arms of the assignment extraction and at the
  pointer-parameter conversion, `src/linear/LinearFormStmt.kt` and `LinearFormExpr.kt`; the eighth
  found item of `impl_specs/linear-form-next-session.md`, closed; `stress/diagnostic-span-place`).
  By the spec (`specs/functions.md`) an index read is the getter's value, so a field store through
  one (`span[0].x = 9`) wrote the getter's temporary and was lost, and a `*T` parameter was handed
  a temporary's address (`bump(span[0])` spelled `_t = span.ptr[0]; bump(&_t)`) - both silently.
  The two shapes are the compiler's report now, at the store or the argument, naming the place
  form:
  `'span[0]' is the getter's value, not a place: this store writes a temporary; index the place with 'span.atPtr(0)'`,
  and `the call takes a temporary's address`. An `Out` position keeps its silence - there the
  callee fills the temporary, which is the write landing where the call sends it - and that is
  what keeps the yield machinery's own derefs clean. The shapes that read as values and work stay
  as they were, run-pinned by the corpus: the element write (`span[i] = v`), the compound on an
  element, a nested index store (`outer[0][1] = 42` lands through the copied view's pointer), and
  `s[i] = x` on a `Str`. No corpus case is refused by the new check. The corpus is 228 cases, 53
  with an emission golden; no golden moved.
- **The emitter's span rule reads a span through its alias** (2026-12-22; `CgCall.kt`'s `ExprIndex`
  and `IlEmit.kt`'s `spanDirect`, both through `resolveAlias`; the seventh found item of
  `impl_specs/linear-form-next-session.md`, closed; `stress/span-alias-write`). The rule asked the
  type node for `Span` and did not look through a `typealias`, so a `StrView` - which *is*
  `Span<Char>`, `src/rtl/StrView.kt` - was not a span to it: a read through one was the operator's
  call, and a write through one went out as `set` against the alias, which cl.exe refused
  (`C2664`: a right program that did not build, where the spec says `span[i] = v` works on a
  `Span<T>` and on a `StrView` alike). Both sites resolve the alias first, and a view spells its
  element through the pointer as a `Span<T>` does. Thirteen corpus cases move by that one
  spelling, `get(simse_addressOf(v), i)` to `(v.ptr[i])`, and by nothing else: `collections`,
  `escape-viral`, `expr-body`, `flow`, `for-string-literal`, `for-walk-counter`, `for-walk`,
  `interp-dollar`, `interp-minimal`, `json-read`, `objects`, `strings` and `zip`, five of them
  goldens (`collections`, `expr-body`, `for-walk-counter`, `objects`, `strings`), each read line
  by shape. The case pins `view.ptr[1] = 'X'` and three reads through a view, with its golden; on
  the compiler before it fails in cl.exe. The corpus is 229 cases, 54 with an emission golden.
- **Fourteen functions nothing calls are deleted** (2026-12-22; found by a scan of the compiler's
  roots for a top-level name that appears once in all the sources - its own declaration - once
  the linear form's plan was all in). Each was read before it went: `xmlHasImports`,
  `sourceGenArg`, the scanner's two table accessors `reservedWords` and `multiCharOperators`,
  `readFileAndSkipSpacesTokens` and the `readFileAsTokens` only it called, the IL's `ilDumpBody`
  and `ilSignature` (`impl_specs/linear-il.md` names the row by `ilOperandKind` now),
  `yldOptionalCall`, `ilPointerOf`, `semProtocolSubject` and `semaPacksCall`. 130 lines of
  source; no case's emission moves. The compiler's own C++ is 130,265 lines, 303 fewer.
- **The statement optimizer moves onto the form, one pass at a time** (2026-12-22; the first
  of them, the local merge: `src/linear/MergeSlotsIl.kt` over the facts
  `src/linear/OptimizeIl.kt` takes of a body; `impl_specs/linear-il.md`, "The optimizer on the
  form"). The plan's order of work is all in and the form is what every body is spelled from,
  but a body is still *projected*: its statements are lowered and optimized first
  (`src/optimizations/`, seven passes after this one) and the form is extracted from what they
  leave. Each pass is given a twin over the instructions, measured against the compiler before
  it, and deleted from the statements when the twin holds. The local merge went first, and it
  stands last of all the passes - after the fusion and the reuse, which take the single-use
  temporaries they need before any slot is shared (after the extraction, where it went first,
  the fusion declined every `toString` a merged slot fed: `task-argument` grew by nine lines).
  Unlike the statement merge it stands after the constant folds, so a `when` subject written
  once with a literal is shared like any other. Over the corpus's 151 cases that emit: 247,327
  lines against 248,371, 112 cases byte-identical, and of the 39 that moved 31 smaller, 7 as
  long and one a line longer (`ref-container`, where the fusion folds digits into a
  concatenation now). Twelve goldens moved - `collections`, `fold-const-params`, `fold-walk`,
  `for-template`, `machines`, `minui-layout`, `objects`, `reuse-region`, `span-place`,
  `span-shapes`, `strings` and `yieldable-receiver` - each read line by line: the
  concatenation's expansion restructured over slots the merge renumbered, digits it folds now,
  declarations dropped or renumbered, and temporaries renumbered. The compiler's own C++ is
  129,911 lines, 354 fewer. `src/optimizations/usedef/MergeLocals.kt` is gone, and the use-def
  table the statements keep (`UseDefs.kt`) is two lists again. The corpus is 229 cases, 54 with
  an emission golden.
- **Dead stores and dead locals are on the form, and the statement passes are deleted**
  (2026-12-22; `src/linear/DeadIl.kt`, the first of the passes after the extraction - before
  the span binding and the for-walk; the second pass of `src/optimizations/` to move). A store
  to a slot the body declares and nothing reads goes - a call keeps running without its
  destination, anything else goes whole, a construction and a pack among them, since on the
  form their arguments are instructions of their own - then what the dropped instructions
  read, and last the declarations nothing names. `src/optimizations/usedef/` goes with them:
  `DeadStores.kt`, `DeadLocals.kt` and the use-def table only they read, and what the table
  hung on - the finishing's `signature` key (seven call sites' third argument) and the
  renamer's flag for the table's rename. Five statement passes are left. With those two gone,
  the corpus is 145 cases byte-identical of the 151 that emit, `dead-val-list` six lines
  smaller and five machine cases 32 lines larger - 247,353 lines against 247,327 - and every
  larger line is one shape, found and left open: a store to a field of a machine that the
  program never reads (`self->i = self->_sm_index1`), which the statement pass dropped as a
  dead local before the machine was built. On the form it is a `SetField`, and whether a field
  is read asks for every method of the class at once
  (`impl_specs/linear-form-next-session.md`). Three goldens moved - `machines`,
  `for-walk-plan`, `for-walk-suspend` - every line one of those stores or a field renumbered
  behind one. The compiler's own C++ is 129,532 lines, 379 fewer. **Found on the way, and
  closed:** a call through a slot of callable type names the slot by its method record, not by
  an operand, and neither the facts nor the verifier saw the read. The first dead-store pass
  dropped `scan`'s store in the compiler's own `Scanner.kt`
  (`val scan: ScanFunc = tokenStartTable[code];  return scan(view)`), which the loop's build
  refused, and then a closure's `self.custom(...)` in three `minui` cases - a `CallVoid`, whose
  record is its first operand. `ilNamedCallee` is the one place that reads it: the facts count
  the read and hand the slot out (the local merge had the same blind spot, unreached in the
  corpus and the compiler), and the verifier reads it, so a pass that drops such a store is
  reported by name.
- **The jump cleanup is on the form, and the statement passes are deleted** (2026-12-22;
  `src/linear/JumpsIl.kt`, the first of the passes after the extraction; the third pass of
  `src/optimizations/` to move). A jump to a label lands where that label's chain ends - the
  first label of its run, or wherever the `goto` after the run lands - and every jump names
  that label; then a jump to the label right after it, the instructions after a `goto` or a
  `return`, and a label no jump names go, to a fixed point. It is the statement `threadJumps`
  and `foldLabels` and the peephole's two passes in one. With them gone, the corpus is 247,353
  lines, as it was: 146 cases byte-identical and 5 renumbered - a temporary's or a label's
  number, nothing else (`linq`, `span-join`, `span-task`, `task-machine` and
  `yieldable-receiver`, the last a golden, re-pinned). It could not land before the dead
  stores: tried first, it left the temporaries of each dropped dispatcher branch behind, ten
  lines over those five cases. Three statement passes are left, the constant folds. The
  compiler's own C++ is 129,667 lines, 135 more: the pass is forty lines of source more than
  the two files it replaces, and on the same sources both compilers answer 129,532 lines.
- **Constants and branches are on the form, and the statement passes are deleted**
  (2026-12-22; `src/linear/ConstIl.kt`, between the jump cleanup and the dead stores; the
  fourth pass to move, and the last with a rule - `src/optimizations/` holds its empty table
  and nothing else, and the scan that decides which file-level names are constant is
  `src/linear/ConstGlobals.kt`). A slot written once with a literal is that literal at every
  read after it, an operation over literals is its value, a branch on a literal is the `goto`
  it takes, and a constant global is its literal. With the statement passes gone, the corpus
  is 247,036 lines against 247,353: 111 cases byte-identical of the 151 that emit and 40
  moved, 35 smaller and 5 as long, none larger. Eleven goldens moved, read and re-pinned: a
  local that became its literal (`h(3)`, `stain(__sm_stringTable[2])`, a closure's
  `makeAdder_closure1{10}`), a `toString` that became a string, and a separator a `Char`
  local held, which the concat fusion takes as a literal now. The compiler's own C++ is
  129,509 lines, 158 fewer. **Found on the way, and closed:** the first general rule read
  four shapes as "by value" and wrote each where the C++ would not take it - a `Pack` element
  of another type is the literal's *text* (`"n is $n"` was `List<Str>{5}`), a narrow `Int`
  wraps a literal that does not fit, a receiver is a place (but for the `toString` the pass
  takes whole), and a `0` in a divisor is a C++ error where the program divided at run time
  (the statement pass wrote that one). And a string literal the pass writes was spelled raw,
  a `const char*` that `println` reads as a `bool`: it is spelled a `Str` now. **Found, and
  left** (`impl_specs/linear-form-next-session.md`): a `Pack` of `List<Str>` with a number,
  a bool or a float item is right only when the concat fusion takes it.
- **The statement optimizer's folder is deleted** (2026-12-22; `src/optimizations/` with
  `linOptimizeBody`, its table and the fifteen `import optimizations` lines that stayed for
  it; the optimizer is `src/linear/OptimizeIl.kt`). The finishing's loop
  (`linFinishForEmission`) keeps three stages - the hoisting, the peephole and the
  flattening - and a machine's methods are no longer re-cleaned before they are emitted:
  what the re-clean took out (a jump through a suspend point's trampoline, the label it
  orphans and the unreachable `goto` it guarded) the jump cleanup takes on the form, and the
  dead stores after it. With all of it gone the corpus's emission is byte-identical, 151
  cases of 151, and no golden moves. The compiler's own C++ is 129,275 lines, 234 fewer. The
  migration is done, four passes in five commits: the corpus is 247,036 lines against
  248,371 where it began, and the compiler 129,275 against 130,265.
- **An item a string interpolation takes is its text, fused or not** (2026-12-23;
  `ilStringItem` and `packStart` in `src/linear/LinearFormExpr.kt`, a literal on the pack in
  `src/linear/ConstIl.kt`, `ilPackItemsText` in `src/linear/MergeConcat.kt`; the item left
  open at the constants' move). The concat fusion was the one thing standing between an
  `fmtStr`/`fmtStrWith` item and a list C++ reads by count: where it declined, `fmtStr(tpl,
  twice(a))` printed `x|y` for `x14y`; a float never compiled (`"$f"` on a `Float64`); a
  type with no text of its own was cl.exe's refusal; and a literal item was wrong in every
  spelling, `"x${5}y"` printing `x@y`. An item is its text at each layer that meets it: its
  `toString` at the extraction (a member call like any other, so `"$xs"` with a `List<Int>`
  is `List<Int> has no method 'toString'` at the item, not `C2664`), a literal on the pack a
  string literal at the constants pass, and - where the fusion declines - a one-part
  `Concat` after it, the write the fusion itself makes of that item, so the fused and the
  unfused answer alike. Nothing in the corpus or the compiler's own sources held a wrong
  shape: the corpus's emission is byte-identical, 151 cases of 151, and no golden moves. The
  compiler's own C++ is 129,816 lines. `stress/interp-items` pins every item type both ways
  and `stress/diagnostic-interp-item` the report. The corpus is 231 cases, 54 with an
  emission golden.
- **The concat preamble declares no count for a `Bool` part** (2026-12-23; `ilConcatPoolOf`,
  `src/codegen/IlConcat.kt`; found on the way to the item above). A fused chain's integer
  counts are the body's own temporaries, declared by one pass over its `Concat`s - and that
  pass counted a `Bool` with the numbers, where the expansion writes a bool through
  `strBoolView`, which measures its own bytes and takes no count: a body whose chain held a
  bool declared one count it never read (`C4101 '__sm_catC0'` on the compiler's own
  `linLowerForEmissionInner`, and the rule that a body declares exactly what it uses was
  false for it). Only a number is counted now. Over the corpus five cases move, each by that
  declaration and nothing else - `native-out-param`, `native-struct-pointer`,
  `operator-strview` and `raw-ptr-handle` one line shorter, `interp-items` by the second name
  on its line: 248,528 lines against 248,532, over the 152 cases that emit. One golden is
  re-pinned, `raw-ptr-handle`, its one line read. The compiler's own C++ is 129,821 lines,
  one fewer, and its build no longer carries that warning.
- **An enum item is its value, and `println` prints one** (2026-12-23; `ilStringItem`,
  `src/linear/LinearFormExpr.kt`; the runtime's `simse_write`, `src/rtl/_res.md`). An enum
  has no `toString` by design, so an interpolated enum was the compiler's member report
  where it had been cl.exe's refusal - and the control line written to pin it, `println(e)`,
  did not compile either: the runtime has a `simse_write` for every scalar and none for an
  enum, so "enums print their integer value" was true of `e.toInt()` alone (`C2665`, on the
  compiler before; no corpus case prints a raw enum). An enum item is `e.toInt()` now, an
  `Int` item like any other, whose digits the fusion writes or a one-part `Concat` does; and
  one constrained overload takes every enum for `print`/`println`. The first cut spelled the
  item `e.toInt().toString()`, as the enum's report suggests: that needs the prelude's
  `Int.toString()`, a body reached only by the syntax that calls it, and a call the
  extractor writes is in no syntax - `C3861` on any program spelling no `toString` of its
  own, which the stress case hid by declaring one. No corpus case and nothing in the
  compiler's own sources holds an enum item: the compiler's change moves `interp-items`
  alone, which transpiles where the compiler before refused it, and every other emission is
  byte-identical. The runtime block is in every program that prints: the 54 goldens gain the
  same seven lines and lose nothing, each read by classification and re-pinned. The
  compiler's own C++ is 129,862 lines. The item probe is 50 rows that run and agree, fused
  and unfused, and 6 refused at the item.
- **A field named bare in a method is the compiler's report** (2026-12-25; `checkBareField`,
  `src/sema/SemaLocals.kt`). The language spells a method's fields through `this`, and
  nothing bound the bare name: it reached C++ as it stood, for cl.exe to refuse in its own
  words (`C2065 'x': undeclared identifier`, then `C3536` for the temporary it was
  initializing) - and `ai/language.md`'s class example spelled it so, found when the example
  became a stress case. A bare name no scope binds and nothing else answers for is now looked
  up among the enclosing class's fields (a derived class's with its base's, an extension's
  receiver too) and reported at the name with the way out; a name a function, a file-level
  val or a type answers for is not this, as before. In a lambda the receiver is out of reach
  (`this` there is its own report), so the report names the lambda's way out, a pointer bound
  outside it - the first cut offered `this.x`, which the checker refuses there. A name that
  resolves to nothing at all was cl.exe's until 2026-12-28: a bare name read as a value is
  the compiler's report now (`unknown name 'x'`, the closest declared name hinted;
  `checkLocalInScope`'s fall through `moduleAnswers` - functions, file-level statics,
  types, the oracle's vals - to `diagUnknownName`; `stress/diagnostic-unknown-name`), and
  a comparison's right side stays the union-tag test's (`expandUnionTagTest` qualifies a
  bare arm name and reports a wrong one). Nothing in the corpus or the compiler's own
  sources held one: the corpus's emission is byte-identical, 152 cases of 152, and no golden
  moves. The compiler's own C++ is 129,979 lines. `stress/diagnostic-bare-field` pins the
  method, the answered names and the lambda.
- **An interpolation's separator is chosen against the decoded text** (2026-12-25;
  `litTextDenotes`, `src/common/literals.kt`; `parseInterpolatedQuoted`,
  `src/parser/ParserInterp.kt`). The quoted-string desugar picks the first candidate byte the
  template lacks, because the runtime counts every separator byte of the template against the
  items - and it asked that of the source's bytes, where the string pool decodes the template
  first: `"A \x40 tail ${n}"` chose `@` (no `@` among the bytes), the decoded template held two
  for one item, and the count rule answered with the template itself, unfilled (`A @ tail
  @`). The fusion alone answered it right (its split is on the source's bytes), so the corpus
  never met it; `--no-concat` did. The question is asked of the text now, escapes decoded -
  the walk of `litByteLength`, asked of a byte instead of a cost - and an escape whose byte
  cannot be said (`\u`, a run past a byte) counts as denoting: a byte has to be free, and a
  maybe is not free. A text that denotes all six candidates is refused by name, where the
  fusion alone used to answer it. Measured: one corpus case's emission moves, `interp-dollar`,
  by one byte (its `\x40` line takes `~` for its separator); nothing in the compiler's own
  sources moves, and no golden. The compiler's own C++ is 130,147 lines.
  `stress/interp-separator` runs the shapes with the fusion off, and fails on the compiler
  before at three of them; `stress/diagnostic-interp-separator` pins the refusal. **Found on
  the way:** the out-parameter set's value-use marking (`sretMarkValueUses`) counts a local's
  read as a function held as a value - the new function's local `run` turned the driver's
  `run` by-value. Renamed; closed 2026-12-28 (the plan's step 6): the marking reads the
  bodies' name tables, and the rename is back (`run`).
- **A machine's dead field stores are gone** (2026-12-25; `ilMachineDeadFields` and
  `ilDropDeadFieldStores`, `src/linear/DeadIl.kt`; `emitMachine` and the factory,
  `src/codegen/IlMachine.kt`; the gap found at the dead stores' move, and the form's last).
  Whether a field is read is a question for every method of the class at once, and the
  dead-store pass sees one body, so the machine answers it where it is made - every method
  extracted once, as the closures already were - and a field nothing reads is left out of
  the struct, out of the factory, and its stores out of the methods, before the optimizer. A
  read is a `GetField` or a `FieldAddr`, or a call: a callable the machine holds is called
  as a method of `self`. The first cut counted the first two alone and dropped `f` and
  `keep` from the linq machines; the emission compare caught it before anything ran (a C++
  error, not a wrong answer). Measured: 6 lines over two cases (`for-walk-index`,
  `for-walk-plan`), the counter field the walk leaves and its store; the other 151 cases
  that emit are byte-identical, and the compiler's own emission does not move. One golden is
  re-pinned, `for-walk-plan`, its two lines read. The compiler's own C++ is 130,553 lines.
- **An expression slot folds at its read, and a call's result where C++ sequences it**
  (2026-12-25; `ilScalarConversionOp`, `ilCallBearingFolds`, `src/codegen/IlSlot.kt`; the
  first optimization decided on the finished form). Step 5's question was asked of every
  compiler-made slot, but only kind `Temp` could take the answer: the lowering's own
  expression slots never folded, nor a call's result. Now an `Expression` slot folds on the
  answer taken for it; a conversion between the built-in scalar types (`Int64(x)`) is a
  value like any pure one; and any other call's result folds into the very op that follows
  it, only where C++17 sequences the call first - a `return`, a branch, a unary operator, a
  store's right-hand side, a call's one argument or receiver, a binary operand beside a
  literal - so `i < c.size()` stays two lines. Measured: the compiler's own C++ 130,553 to
  128,217 lines (4.41 to 4.33 MB); the corpus's emission 3.0% fewer lines. 53 goldens are
  re-pinned, read by classification first: 396 declaration hunks, 1,138 fold hunks rebuilt
  from the lost lines, two read by eye. The bench rows do not move: every checksum agrees,
  and pinned to one core every row is within the machine's own swing (the harness's own
  `interp` +57% and `scene` +19% are the noise of a process spawn it times at 19 to 70 ms).
- **A call's result folds beside a variable no call can write, and the fold says why it does
  not** (2026-12-26; `ilAddressedSlots`, `ilInertOperand`, `src/codegen/IlSlot.kt`). Under
  `--diagnostics il` the step-5 measurement now carries one count per reason a typed
  temporary does not fold - the reading a fold rule is ranked by, taken in the compiler
  (a scan of the dump had ranked a worthless rule first: it counted a slot's own `Declare`
  as a read). By that count the shape that matters in the benchmarks is a call in its
  expression, read where C++ does not sequence it first (`i < c.size()`, 138 sites of 183);
  it folds now when everything else the reading op takes observes nothing a call can change:
  a literal, or a named variable of a scalar or a handle type that nothing in the body
  addresses - the source of an `Addr`, a `Box`, a `Deref` over a value or a `SpanOf`, the
  place a store writes through, an `Out` argument. A concatenation's part still stays named
  (it is spelled three times). Measured: 464 more typed temporaries inlined over the
  compiler's tree; the compiler's own C++ 128,217 to 128,006 lines; the corpus's emission
  659 lines fewer; 31 goldens re-pinned, every hunk classified. The bench rows do not move,
  every checksum the same.
- **A body goes from the syntax to the ops** (2026-12-26; `ilLowerUnit`,
  `src/linear/LinearFormLower.kt`; `emitSyntaxAt`, `src/codegen/IlMachine.kt`). The first
  step of "the old code that is not the form's goes": a function, its fresh-handle twin, a
  destructor, a file's initializers and the lambdas inside them are no longer lowered to
  labels, typed over statements and hoisted before the form reads them - one pass reads the
  parser's statements to ops, a name resolved through the body's scopes, a declaration typed
  as it is made. The three statement stages stay for a machine's bodies alone (19 in the
  compiler). It closes a miscompile the old path had: a local read after its block ended
  answered a stale slot where a file-level name was due (`stress/local-after-block`, which
  the compiler before prints `local` for `static`; `local-shadows-parameter` and
  `local-named-self` pin the two names beside it). Closed on the way: the type rules' answer
  for a one-element list literal (`listOf(1)` at a `*List<T>` parameter), a call's method
  record read as a slot by two passes when the numbers met, a literal the constants pass
  folded into an unplaced call's argument, a destructor's record naming the receiver by its
  emitted name, and a copy of every `for`'s element each iteration. Measured, both compilers
  in one sitting: the emission 3,149 → 2,348 ms and its bodies 3,018 → 2,209 - the statement
  stages 1,203 ms → 2, the lowering from the syntax (under `extraction`) 614 → 1,013, the
  passes after it as they were; the whole transpile 4.38 → 3.58 s by the wall. The compiler's
  own C++ 128,006 → 128,094 lines. The corpus is 237 cases, 54 with an emission golden; 50
  goldens re-pinned, every hunk classified (a branch's position and label numbers, a
  temporary's family, the local merge's choices, a call folded into its consumer). The bench
  rows do not move: every benchmark's output agrees, and pinned to one logical processor no
  row stands beyond the machine's own swing at twelve or forty runs. The design
  is `impl_specs/linear-il.md`, "Lowering from the syntax"; the record and what was tried and
  put back (a jump cleanup rule that inverts a branch) are in
  `impl_specs/linear-form-next-session.md`, "Step 1's record".
- **The unfused concatenation goes** (2026-12-27; `--no-concat`, `ilNoConcat`). The fusion
  has no off switch: the flag only skipped the pass, and the path it kept could not build
  `Str + Char` (`C2664`, left open on purpose), was run by one corpus case
  (`stress/interp-separator`, fused now), and had met one hole - a separator chosen on the
  source's bytes where the template's text held it through an escape - that is closed and
  stays pinned. No golden moves.
- **The `when`-lowering's experiment switches go** (2026-12-27; `--no-when-dispatch`,
  `--when-first-char`, `--when-copy-subject`). The owner's word: what a switch is for is to
  make the executed code faster, and a slower alternative behind one can go.
  `--no-when-dispatch` turned the length-and-byte guard off, `--when-copy-subject` forced
  the subject's copy so its cost could be measured, and `--when-first-char` was the one
  opt-in - measured, it did not pay. None moves an emission: 237/237 with the goldens. The
  `--show*` flags stay: they show, and choose nothing.
- **The spelling writes the ops** (2026-12-27; `IlPrint.kt`, `IlPrintCall.kt`; the reading
  and the record are `impl_specs/linear-form-next-session.md`, "Step 2's reading" and "Step
  2's record"). The second step of "the old code that is not the form's goes". The emitter
  used to rebuild a syntax node for every operand it spelled and print it with the
  expression printers, which resolved each call again by name and asked the type oracle for
  every type a rebuilt node did not carry - 61,019 questions over the compiler's own
  sources. A value being spelled is an `IlVal` now - a slot by name, a constant, a member,
  an index, a dereference, a borrow, an operation or a call over operands - and its text and
  its type are both read off the form; a call is spelled from its record. Deleted: the node
  builders and the stamp globals (`IlSlot.kt`), `CgCall.kt`, the expression printers of
  `CgExpr.kt` and `CgResolve.kt`, `cgPrecedence`, the `IlSlotType`/`IlCallRecord` stamps and
  `Emitter.inferType` - the oracle's bridge at emission. What the form did not carry and the
  spelling needed, it carries now: `IlMethod.valueType`, the type a call answers where that
  is not the destination's; and the oracle's member, index and dereference rules are free
  functions over a type, asked by the oracle and the printer alike. **Held to the emission:**
  nothing moved - the 156 corpus cases that emit byte-identical (plain and under
  `--verify-il`), and main's whole tree under the compiler before and under this one
  (127,837 lines). A second agent's adversarial review found one divergence outside both,
  closed before the commit: an index value the extraction had not asked about (a store's
  span-direct target) answered the element's type where the oracle asks a declared
  `operator get` first. **Measured,** both compilers release, in one sitting: the spelling
  596 -> 514 ms, the extraction 886 -> 902 (one question per call into a declared slot), the
  emission 2,024 -> 1,949; the whole transpile 3,099 -> 3,045 by the wall. The compiler's
  own C++ 127,837 -> 128,400 lines (4.37 MB). No golden moves.
- **The lowerer lowers three shapes the statement path lowered for a machine** (2026-12-28;
  `call`, `closureReachesCallable`, `src/linear/LinearFormCall.kt`;
  `typeBinaryFromOperands`, `src/linear/LinearFormExpr.kt`; `SemInfer.binaryFromTypes`,
  `semTypeOfBinary`, `src/sema/TypeInferCall.kt` and `TypeInfer.kt`). The machine's move to the
  ops (next entry) put a yielding body through the lowerer every plain function goes through,
  and an adversarial probe of it against the compiler before found three shapes the statement
  rewrite lowered and the lowerer did not - each already wrong in a plain function, on the
  compiler before. **A call whose callee is an expression** (`fs[0](5)`, with `fs` a list of
  callables): the lowerer looked at a callee's name only, so the call went out under an empty
  one and was spelled as its own argument list - `fs[0](5)` answered `5`. The callee is read
  into a slot first now and the call names that slot, the shape a lambda called where it
  stands takes; its arguments convert against the callable's own signature. **A lambda local
  passed to a callable parameter** (`applyTwice(f, 1)`, `f` a lambda declared just above): the
  closure struct converts to the callable (`operator Func<...>()`), but a class the lowering
  makes is in no table of the type rules', so the argument check refused what the emission
  does. The check asks the lowering's own closure table last, and a contract that agrees
  reaches. **A binary over an operand the rules cannot read** (`inner(a) + 1`, `inner` a lambda
  local): the frame gives the local its closure's class where the type pass gives a lambda the
  function type it is used as, so `callReturn`'s last arm named nothing, the binary's
  destination was `?`, and a lambda whose result it is answered nothing - a `void` `_invoke`,
  `C2562`/`C2440`. The binary rule already decides from two operand *types* (`Bool` for a
  comparison, a declared operator's answer, the wider of two numeric scalars, else the left
  operand as a value); it is one function now, asked by the rule with the types it infers and
  by the lowerer with the types the frame gave the operand slots. Where the rules answered
  nothing changes, and where neither the rules nor an operand names a type nothing is guessed.
  **Measured first:** no indexed callee in the corpus or the compiler's own tree (both had been
  printing their argument); over the compiler's own IL (2,327 bodies) no binary has an untyped
  destination, and over the corpus's (6,009) three do, each with an operand that is itself
  untyped, which the rule leaves alone. Nothing that compiled moves: the corpus 237/237, the 54
  goldens byte-identical. *Found on the way, not moved:* a lambda nested in another captures
  only what the enclosing closure's frame carries - `val k = 10; val outer = (a: Int) -> { val
  inner = (b: Int) -> b * 2 + k; ... }` is `C2065: 'k': undeclared` - on the compiler before
  too, in a plain function and in a machine alike (the boundary the lambda note above names).
- **An argument the rules cannot name is typed by the frame, and packed** (2026-12-28;
  `argumentType`, `packStart`, `loneIsList`, `packArguments`, `packArgument`,
  `ilStringItem`, `ilListOfType`, `convertArgument`, `src/linear/LinearFormExpr.kt`;
  `typeValueFromFrame`, `src/linear/LinearFormLower.kt`, `valueOf`, `LinearFormStmt.kt`). The
  class of the entry on the three shapes, continued: the statement path's type pass typed a
  call through a local lambda (`f(1)`) as the function it is, and the lowerer, asking the rules
  over the syntax, got nothing. So `listOf(f(1))` was refused by name in a plain function,
  `"f=${f(1)}"` was `C2664` (a lone argument of a pack parameter passed as it stood -
  `packStart` answered "as they are" for it), `total(f(1))` on `fun total(xs: *List<Int>)` was
  `C2664`, and a machine lost the `listOf` shape when the statement path went: the compiler
  before's rewrite path ran it. An argument's type is read frame first now: a call through a
  local by its callee's own type (`callResultTypeOf`), a binary, a member read or an index over
  such operands by the rules' own arms (`semTypeOfBinary`, `semMemberType`,
  `semIndexElementType`). The pack's decision, the `listOf` literal's element, a generic
  callee's type bindings and the argument conversion read it; a lone list argument at `listOf`
  is the list itself (as `listOf(xs)` is `xs`) and types its destination; and after the
  lowering a value slot the rules left untyped is typed by the same question (`g(1)[0]` was
  `?`, and an interpolation's item of it printed unfilled). What neither names is lowered at
  its turn and its slot answers. **Found, the other way round:** `first<T>(f(1))`,
  `listOf(f(1) + 1)`, `listOf(f(3).x)` and `"x=${g(3)[1]}"` compile in plain functions, each
  refused by name or by cl.exe on the compiler before. **Not held:** a `for` over a list whose
  literal holds such an item (`val xs = listOf(7, f(1)); for (x in xs)`) - the parser's `for`
  desugar asks the analyzer, which cannot type `xs`, so the receiver is not rewritten to the
  view and the loop reaches the emitter as a machine with no class (`unsupported: a machine's
  type has no class to spell`, at the function's line); refused by the compiler before alike,
  in a plain function and in a machine, and the analyzer is not the lowerer's. A packing call
  skips the member-call check (the `packFrom < 0` gates), as every packing call does. The
  corpus is 237/237 with the goldens under `--verify-il` and with the walk off, the 54 goldens
  byte-identical, on this change alone; the compiler's own C++ 128,579 -> 128,850 lines.
- **A lambda with no value given reaches a callable that answers `Unit`** (2026-12-28;
  `closureReachesCallable`, `src/linear/LinearFormCall.kt`). The argument check's closure table
  (from the entry on the three shapes) built the lambda's callable type from the closure's
  parts and left the return out when the body gives no value, so an empty-bodied lambda local
  passed where `(Int) -> Unit` is wanted was refused by name - a program the emission compiles.
  A body with no value answers `Unit`, as the callable it converts to says; where a value is
  wanted the refusal stands, at the argument. Nothing that compiled moves: the corpus is 237/237
  both ways, the 54 goldens byte-identical. The compiler's own C++ 128,850 -> 128,854 lines.
- **The slot minter never takes a name the frame holds** (2026-12-28; `freshSlot`,
  `freshExprSlot`, `src/linear/LinearFormFrame.kt`). The two named a temporary
  `_sm_base<n>`/`_sm_expr<n>` from a counter without asking the frame, and a source may write one
  of the family. With `var _sm_base7: Int` in the body a temporary took its name; the flat frame
  answers for a name (`varIndex`), so a call the temporary named wrote the local - `fs[0](5)`
  answered `5` for `1005`, silently, or `C2371` where the types differed. The minter takes the
  next name of its family the frame does not hold. Found by the adversarial review of the
  machine's move to the ops, where the pass makes a field of what a name denotes. Nothing that
  compiled moves: the corpus is 237/237 both ways, the 54 goldens byte-identical. The compiler's
  own C++ 128,854 -> 128,883 lines.
- **A yielding body is lowered to the ops** (2026-12-28; `LinearFormMachine.kt`,
  `MachineIl.kt`, `src/linear/`; `ilLowerYieldable`, `emitMachineLowered`,
  `src/codegen/IlMachine.kt`; `ilVerifyMachineStep`, `src/linear/VerifyIl.kt`; the reading,
  the plan and the record are `impl_specs/linear-form-next-session.md`, "Step 3's reading",
  "Step 3's plan" and "Step 3's slice-1 record"; the design is `impl_specs/yield.md`). The
  first slice of step 3. A function that yields is lowered by the lowerer every body has, in
  the frame a method has - `self` the instance, the source's `this` a parameter - with a kit
  writing what a body has not (a `yield` is a store, a branch number, a `return` and the
  resumption label; the dispatcher is built last) and a pass making the instance from the ops
  (every parameter and local is a field, and a lowering temporary that is live at a resume or
  whose address a field's definition keeps; each use of one through `self`), and then through
  the passes every body goes through. **Deleted:** the yield's statement rewrite - `Yield.kt`
  1,522 -> 876 lines (what stays has a caller in `Task.kt`), `emitMachine`, the old
  `registerMachineType`; the three statement stages run for a task's bodies alone now.
  **Held to behaviour:** the corpus 237/237 under `--verify-il` with the goldens off and with
  the for-walk off; with the goldens on, 227 byte-identical and ten machine cases moved, each
  read by classification before it was pinned - names and field order, a field the held rule
  keeps that the rewrite did not, a direct index where the statement lowering bound a span, a
  `Str` store that is the copy itself, temporaries declared in their block, a call through a
  typed copy of a callable field. The compiler's own emission differs from the compiler
  before's in 28 hunks, all in the nine machines. **Seven rounds of an adversarial
  review** before each change, and **a hunter** old against new over 155 programs in three
  configurations and then a sweep of 59 shapes - closed before the commit: an internal error on
  an untyped local (refused at the local now, with the rewrite's message), a flaky `&x` (a
  per-slot table read past its marks), a dead bare-name statement refused where a plain
  function takes it (only the kit's refusals are taken before the pass now), and what they
  found in the lowerer - three shapes the rewrite lowered and the lowerer did not, a pack
  argument the rules cannot name, a minter that could take a source's name, a lambda with no
  value given refused where `Unit` is wanted - fixed there first, the four entries above. The
  compiler's own C++ 128,883 -> 129,886 lines (4.41 MB).
- **A task body is lowered to the ops** (2026-12-28; `LinearFormTask.kt`,
  `LinearFormMachine.kt`, `MachineIl.kt`, `src/linear/`; `ilLowerTaskable`, `emitTask`,
  `src/codegen/CgTask.kt`, `src/codegen/IlMachine.kt`; the record is
  `impl_specs/linear-form-next-session.md`, "Step 3's slice-2 record"). The second slice of
  step 3. A `suspend fun` is lowered by the lowerer every body has, in the frame a method has,
  with a task kit writing the suspension (`fTask(args)`, `tasksSuspendAt(handle, k)`, a
  `return`, the label `LTk`, `<f>_smResult(handle)`, `tasksReleaseHandle(handle)`, `handle =
  null`), the completion (`tasksFinish()` and a `void` return), the result field and the
  dispatcher; the pass makes the instance from the ops (`_sm_f<id>` fields: every parameter
  and local, the result, each handle, the temporaries that cross a resume or whose address a
  field holds). The returned view is refused on the form (`ilTaskReturnRefusal`, a taint over
  the ops) at the `return`. **Deleted:** `Task.kt` (1,482 lines) and `Yield.kt` (876 lines),
  the old statement rewrite; `CgTask.lowerTask` lowers from the syntax and `emitTask` emits
  the unit. **Held to behaviour:** corpus 237/237 under `--verify-il` with the goldens off
  and with the for-walk off; with the goldens on, 232 byte-identical and five task cases
  (`for-walk-counter`, `for-walk-plan`, `for-walk-suspend`, `span-place`, `span-shapes`)
  moved, read by classification before they were pinned - field order and numbering, the held
  rule's address fields, and the for-walk's placement of the synthesized factory and accessor.
  The compiler's own C++ is 127,023 lines (4.31 MB), under the verifier clean; the fixed point
  holds.
- The single amalgamated translation unit is 4.31 MB of C++ (127,023 lines, measured
  December 2026 after a task body is lowered to the ops; 4.41 MB, 129,886 lines, measured
  December 2026 after a yielding body is lowered to the ops; 4.38 MB, 128,883 lines, measured
  December 2026 after the slot minter never takes a name the frame holds; 4.38 MB, 128,854
  lines, measured December 2026 after a lambda with no value given reaches a callable that answers Unit;
  4.38 MB, 128,850 lines, measured December 2026 after an argument the rules cannot name is typed by the frame, and packed; 4.37 MB, 128,579
  lines, measured December 2026 after the lowerer lowers three shapes the statement path
  lowered for a machine; 4.37 MB, 128,400 lines, measured
  December 2026 after the spelling writes the ops; 4.36 MB, 128,094 lines, measured
  December 2026 after a body goes from the syntax to the ops; 4.33 MB, 128,006 lines,
  measured December 2026 after a call's result folds beside a variable no call can
  write; 4.33 MB, 128,217 lines, measured
  December 2026 after an expression slot folds at its read and a call's result where C++
  sequences it; 4.41 MB, 130,553 lines, measured
  December 2026 after a machine's dead field stores are gone; 4.40 MB, 130,147 lines,
  measured
  December 2026 after an interpolation's separator is chosen against the decoded text; 4.39
  MB, 129,979 lines, measured
  December 2026 after a field named bare in a method is the compiler's report; 4.39 MB,
  129,862 lines, measured
  December 2026 after an enum item is its value; 4.39 MB, 129,821 lines, measured
  December 2026 after the concat preamble's count for a bool is gone; 4.39 MB, 129,816
  December 2026 after the concat preamble's count for a bool is gone; 4.39 MB, 129,816
  lines, measured December 2026 after an interpolation item is its text; 4.37 MB, 129,275 lines, measured
  December 2026 after the statement optimizer's folder is deleted; 4.38 MB, 129,509 lines
  after constants and branches are on the form; 4.38 MB, 129,667 lines
  after the jump cleanup is on the form; 4.38 MB, 129,532 lines
  after dead stores and dead locals are on the form; 4.40 MB, 129,911 lines
  after the local merge is on the form; 4.42 MB, 130,265 lines after fourteen
  functions nothing calls are deleted; 4.43 MB, 130,568 lines, measured
  December 2026 after the emitter's span rule reads a span through its alias; 4.43 MB, 130,564 lines after a store or an address an index read would lose is refused; 4.42 MB, 130,396 lines after an enum's member report names the way its value prints; 4.42 MB, 130,396 lines after a member call no declaration of the receiver's type takes is refused; 4.41 MB, 130,143 lines after a suspending callee's effect is derived from what its body calls; 4.40 MB, 129,896 lines after a suspend fun's name no longer colors a prelude extension of it; 4.40 MB, 129,673 lines after an unused val initialised with listOf compiles; 4.39 MB, 129,527 lines after a literal to a counted-reference parameter is boxed from a slot; 4.39 MB, 129,504 lines after a prelude that is not there is refused by name; 4.39 MB, 129,480 lines after a link past the fold's depth is a named slot; 4.39 MB, 129,397 lines after the walk is on by default; 4.39 MB, 128,678 lines after the driver
  refuses an unknown option;
  4.38 MB, 128,660 lines after a loop that takes nothing is not bound;
  4.38 MB, 128,621 lines after the tree's pass is deleted;
  4.42 MB, 129,784 lines after a place goes through the span;
  4.42 MB, 129,776 lines after a task's span across a suspension is a field of its state;
  4.40 MB, 129,119 lines after the span binding is made on the form; 4.35 MB, 127,632 lines
  after an assignment's target stays on the container too; 4.36 MB,
  127,748 lines after an index read that is a call's argument stays on the container too;
  4.37 MB, 127,973 lines after an index that is a base stays on the container when a
  loop's span is bound; 4.37 MB, 127,960 lines after a counted reference to a container is read
  through; 4.36 MB, 127,906
  lines after the span binding's classifier on the form; 4.07 MB, 124,560 lines
  after `shr` places, the u64 arithmetic natives marked `borrow`; 4.07 MB,
  124,557 lines after the value form's counter is a field in a flattened body; 4.06 MB,
  124,402 lines after a generator's and a task's bodies are planned; 4.06 MB, 124,278 lines
  after the second collection's seed is a name the first collection had; 4.06 MB, 124,286
  lines after the verifier reads a state object's fields; 4.03 MB, 123,428 lines after a
  reached prelude body is planned; 4.03 MB, 123,407 lines after the
  suspension's two synthesized callees are placed; 4.03 MB,
  123,309 lines after the walked loop's element is placed by what stands there; 4.03 MB,
  123,240 lines after a machine's wrap is reached per machine; 4.02 MB, 123,104 lines
  after the emitter's reach over the walked form; 3.99 MB, 122,111 lines
  after the checker reports a local used before its declaration; 121,783
  lines, 3.98 MB, after a local became visible only from its declaration onward; 121,724
  lines, 3.97 MB, after the `for` template's parts became facts on its nodes; 121,747 lines
  after the oracle infers a binary expression's operands once; 121,754
  lines after the switch - the tree-level walk's 1,098 lines gone; 4.21 MB and 122,852 lines after step 9's second commit, second half - 1,595 of them the walk's
  rewrite, run only under its flag; 121,257 after the verifier's blocks were made to end
  at every jump; 121,211 and 4.15 MB after step 9's second commit, first half - 2,831 of them the walk's finder
  and proof, run only when its topic is on; 3.88 MB and 118,380 lines after step 9's first commit; 3.87 MB and 118,193 lines after step 14; 118,069 after the fold walk's commit; 118,108 after the constant-global fix; 118,145
  after step 13's fourth commit; 117,925 after its third; 117,701 after its second; 117,631 after its first; 117,421 after step 12's seventh; 117,265
  after its sixth; 117,149 after its fifth; 117,099 after its
  fourth; 3.82 MB and 116,736
  lines after its second,
  116,720 after its first, the struct order; 116,417 after step 11; 3.80 MB and 116,019 lines
  after step 10's two commits, 1,072 of
  them the returned view's walk; 3.77 MB and 114,947 lines after its first; 3.75 MB and
  114,233 lines before either, after
  step 8's sixth part, the signature-token table, the structural check's lazy spelling, the
  `time` topic, the enum conversion's two fixes, the lowering's settling guard, the two
  slot-to-field rules and the yielded view's; 3.70 MB and 112,705 lines before the last
  two, 4.07 MB and 118,039 lines the month before -
  and ~190 KB when this note was written); revisit if the compiler grows much.

`docs/state-of-the-field.md` lists the rough edges a *program author* hits, with workarounds.
