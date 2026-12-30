# What is implemented, what is not

This is the current-state page: what the Simse compiler and language do today, and every
deferred or known-issue item — what an AI session reads to learn "what works, what is
deferred". Keep it short. To write Simse code read `ai/language.md`; what moved, when, and
what it cost is `impl_specs/capability-matrix.md`; the user-facing plan is
`impl_specs/user-language-roadmap.md`.

## What works

### Frontend
- values and locals (`val`/`var`, inferred or declared), file-level statics; a local is visible only
  from its declaration onward, and a use before it or after its block is the checker's report
- `if`/`else` (expression), `when` (subject once; string dispatch; subjectless conditions), `while`,
  `break`/`continue`
- `for` over `List`/`Array`/`Span`, machines (`..T`, value and pointer forms), and ranges (`a..b`,
  `until`/`downTo`/`step`, `x in c` as sugar over prelude `rangeTo`/`contains`)
- functions: block or expression body; extension methods, including the `this:`-form over builtins
  (`fun size<T>(this: List<T>)`); `data` pure functions; `operator` functions (`get`/`set` indexers,
  `compareTo`/`equals`/`plus`)
- lambdas: block bodies, by-value capture, the trailing-brace form with `it` (`f(x) { ... }`; the
  prelude's `repeat`/`forEach` take them); typing is closed at the contract and a disagreement is the
  compiler's report at the lambda; a body with no value answers `Unit`
- `yield` lowers a body to a machine (`impl_specs/yield.md`); a temporary live across a suspension is
  a field, and a view yielded out of a temporary or a literal is kept
- data classes with methods and inheritance (`: Base` prepends the base's fields; a derived value
  converts to its base by value, by raw pointer, or into a snapshot `&Base` — `specs/declarations.md`)
- `union class`: discriminated union with the `Sm<Name>Types` tag enum, generated
  `getTypeOf`/`isOfType`/`get<Field>`/`set<Field>`/`setNone`, `U()`/`U(value)` construction
- enums (`toInt()` on any receiver; `println(e)` prints the value), `typealias` (generic aliases
  substitute at every use: `Row<Int>` is `List<Int>`), `Opt`/`Res` and `!!`, `null` for handles,
  memory operators (`*T`, `&T`, `copy`)
- string interpolation (`` `n=@n` `` and `"n is $n"` / `"sum ${a + b}"`): every item is its text,
  fused or not; the separator is chosen against the decoded text; an enum item is `e.toInt()`
- containers and the string library; modules/packages with `simse.md` manifests; `main(args)`
- diagnostics with positions, refused by name before C++ sees anything: unknown option, missing
  prelude (`src/rtl`, run from the project root), unknown name with the closest hint, a bare field in
  a method, a member call no declaration of the receiver's type takes, a store or address an index
  read would lose, an enum's `toString` (names `toInt()`), a member call on a machine that resolves
  to nothing, a `suspend fun` named as a value

### Types
- reified generics with call inference; protocols (`when T: P` constraints checked at instantiation;
  static dispatch, no vtables — `impl_specs/protocols.md`)
- `SemInfer.infer` is the one type oracle — emitter, checker, and the IL spelling ask it
- type checks are errors by default (argument, initializer, assignment, return, and member against
  their declared types, reported at the expression's line); `--no-check-types` is the hatch

### Codegen / linear form
- the body pipeline is IL-only: every body — function, destructor, file initializer, lambda,
  machine, task — is lowered once from syntax to typed ops; only declarations (signatures, fields,
  bases, statics, type nodes) still read the parser's tree
- the linear form is fully typed, zero `?` slots: a `null` and a function name are typed by the
  position they stand in (`impl_specs/typed-il.md`)
- folds on the form: a typed temporary folds at its single pure use (scalar or handle), an
  expression slot and a scalar conversion fold, a call's result folds where C++ sequences it first
  or beside a variable no call can write, an invariant address folds at its read; `--diagnostics il`
  says why any other does not
- the optimizer passes live on the form: constant globals and branches, local merge, dead stores,
  locals and machine fields, jump cleanup, concat fusion, span binding, loop-invariant motion,
  for-walk (the statement-stage optimizer and its folder are deleted)
- the for-walk runs by default (`--no-for-walk` is the hatch): each proved loop becomes a counter
  walk, in plain and flattened bodies; the reach sees the walked form and plans wraps per machine;
  bodies outside the plan keep their machines; `--diagnostics walk` traces (`impl_specs/for-walk.md`)
- span binding (on the form): a qualifying loop indexes a bound span; places, call arguments,
  element writes and reads go through the span; a task keeps its span across a suspension in its
  state
- loop-invariant motion (on the form, `src/linear/LicmIl.kt`, after the span binding): a pure call
  or an address-free read in a loop's header block - a `while`'s condition - whose operands the
  loop cannot change is computed once, in the preheader; a loop's body is never a candidate;
  `--no-licm` is the hatch, `--no-licm-calls` and `--no-licm-reads` its two stages
  (`impl_specs/linear-il.md`, `stress/licm-*`)
- the reach is computed on the form (`--diagnostics reach`): a prelude body is lowered on the round
  that first reaches it, and an operator is reached by the record that spells it
- escape/retention analysis runs on the form (`src/linear/EscapeIl.kt`,
  `src/codegen/IlEscapeScan.kt`)
- `&place` is the out argument for every callee, by signature; the out-parameter set is decided from
  the bodies' own value uses
- the emitter spells from the form and call records — no re-resolution of names, calls, or
  operators at emission; `--verify-il` holds every op-level pass to the reads it leaves
- `when` lowers to length-and-byte dispatch; concatenation is always fused (no off switch)
- a body that does not settle fails the transpile with `internal:`, naming the function, file, and
  stage

### Tasks / async
- a `suspend fun` lowers to a task run on the loop (`stress/suspend`, `stress/tasks`); the task body
  is lowered to the ops like any body
- container arguments (copied into a field, or its address), packed calls, machines held as fields,
  a generator over a machine declared later, and copies into spawned tasks all build
- a `suspend fun` returning a view of its own storage is refused at the `return`, naming the ways
  out; a loop around a suspension compiles, in a generator and in a task
- a spawned task's own reference is dropped exactly once (`finish()`, under the guard of the thread
  that runs the body)

### Resources / generators
- `_res.md` resource sections (`Resources.get`); source generators `@SmGen("cpp")`,
  `@SmGen("kt")`, `@SmGen("res")`, `@SmGen("native", ...)` on Windows
- a resource section is reached by its declarations' symbols; `Str.tryToFloat(*out)` is the native
  and `toFloat(): Opt<Float64>` a body over it, so `Opt` machinery is emitted only where a program
  uses it
- a file-level variable's initializer is a body (lambdas and union constructions work in one),
  spelled in a per-file block inside `simse_initStatics()`

### Tooling / corpus
- flags: `--showLinearRepresentation`, `--showAsync`, `--showBorrow`, `--showEscape`, `--no-borrow`,
  `--no-escape`, `--no-check-types`, `--no-for-walk`, `--no-licm`, `--verify-il`, `--profile`, `--version`;
  `--diagnostics` topics: `il`, `reach`, `sema`, `walk`, `time`; the `--show*` flags show, and
  choose nothing
- stress corpus: 251 cases, 58 emission goldens; `bun tools/iterate.js --full` runs the corpus
  under `--verify-il` and again with the walk off; the bootstrap fixed point and the self-compile
  under `--verify-il` hold
- the single amalgamated output is ~121k lines / 4.09 MB; `tools/_foldscan.mjs` is a measurement
  tool that defers to `--diagnostics il`

## Deferred and known issues

Deferred (specified or planned, not implemented):

- **`object` declarations** (file-level statics are done; `specs/statics.md`,
  `impl_specs/statics.md`) — what the RTL needs to move per-type statics out of C++.
- **Async task machinery's edges** (`impl_specs/async.md`, "Known restrictions"): an extension
  receiver and a `this` parameter on a `suspend fun`; a body that both yields and suspends
  (refused, the report says why); a plain `main` that awaits a task which spawns a child and then
  calls `tasksDrain()` never returns (a suspending `main` runs it).
- **`Dictionary` iteration** (a `for` over `d.keys()` works today).
- **Reference captures, explicit capture lists, `unsafe`/raw-pointer escape rules.**
- **Attributes on types/fields/parameters/statements, stacked attributes, per-instantiation
  generators** (`@Json`, enum-to-string, ... — `impl_specs/generators.md`, "Deferred").
- **Interfaces/virtual dispatch, method overriding** (a base method cannot be replaced; the
  declaration is a diagnostic)**, default parameter values, `when` pattern labels (`is T`,
  `in 1..5`), multiple packages per file, external-module manifests.**
- **Roadmap-ordered feature work** (`impl_specs/user-language-roadmap.md`): closed unions with
  exhaustive `when`, `Set`, byte buffers, JSON codegen, sockets/HTTP polish, Linux/macOS, user FFI.

Known issues and limits:

- Sema is quadratic in one file's declaration count (`collectGlobal`'s copies, `buildVisible` per
  file, per-call overload scans in `src/sema/Sema.kt`); many small files stay linear. Fix when a
  real workload needs it.
- `SmDictionary` hit lookups are ~1.8x slower than the `std::unordered_map` they replaced (misses,
  iteration, and deep copies are faster); cold-path suspects: the bucket indirection and
  `SmallVector::operator[]`'s inline/heap branch.
- A lambda nested inside another lambda captures only what the enclosing closure's frame carries
  (an outer local read in the inner one is C++'s `C2065`); `yield` inside a lambda body is not a
  shape the language gives meaning to (`impl_specs/yield.md`).
- The dot form for generic functions (`fun List.firstOr<T>`) is refused inside its own body and at
  the call — a hole in the parser's receiver or the unifier.
- Overloaded operator operands are not events in `EscapeIl` (`impl_specs/il-only-plan.md`).
- A view inside what a task returns (`Opt<Span<Int>>`) is not checked — the borrow rule's hole in a
  plain function too (`impl_specs/async.md`).
- An empty pack to a `suspend fun` is still C++'s refusal.
- A `Pack` of `List<Str>` holding a number, bool, or float item is right only when the concat
  fusion takes it (`impl_specs/linear-form-next-session.md`).
- A `for` over a list literal holding a frame-typed item (`val xs = listOf(7, f(1)); for (x in
  xs)`) is not rewritten — the parser's desugar asks the analyzer, which cannot type it (earlier
  compilers refused it alike).
- `foldConst` can leave an operation between literals: a constant spelled over three statements
  stops at two until a later round.
- The yield/task field-collection address rule is coarse on purpose (a bare scalar addressed into a
  `*T` parameter becomes a field, a couple of extra `Int`s in prelude machines); the call record's
  per-argument conversion is the intended settle (`impl_specs/linear-form-plan.md`).
- Under the for-walk, a `--profile` build numbers its sites by first emission, and a program with
  two errors may report the other one first.
- The compiler is linked with a 64 MB stack (the passes walk nested syntax recursively); a hand
  build must keep the flag (`docs/getting-started.md`); on Linux the shell's limit stands in
  (`ai/building.md`, "The compiler's stack").
- The self-transpile's wall time moves ~4% between two layouts of the same source; a single build
  per side cannot settle a change under a few per cent — time the stages in both compilers
  (`impl_specs/linear-form-plan.md`, "Re-taking the measurements").
- `impl_specs/linear-form-next-session.md` still lists what the linear-form work met on the way —
  finds from elsewhere in the compiler, none owed to the form.

## Validate

The loop that verifies any compiler change is `ai/building.md`'s (release build, stress corpus,
bootstrap fixed point; the full iterate before committing). `docs/state-of-the-field.md` lists the
rough edges a program author hits, with workarounds.
