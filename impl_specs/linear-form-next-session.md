# The linear form: the plan for the next session

Written 2026-12-19, at the end of the session that landed step 9's tenth to fourteenth
commits, for the session that continues the work. The design, the decisions and every commit's
record are in `linear-form-plan.md`; the walk's own record is in `for-walk.md`. This file says
where the work stands, what to do next and how. It is replaced when its work is in.

Read this file first, then step 9 of `linear-form-plan.md` (its fourteen commit paragraphs are
the record of what is described below), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `9792bf9`; `main` and `origin/main` are it with
  this file's own commit on top. The published bootstrap is `707faf4` (124,560 lines) and
  equals main's emission of itself. The full loop is green there, run before this file was
  written: `bun tools/iterate.js --full` - 213/213 with the goldens, 213/213 with
  `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is fourteen commits in:

  | | Commit | |
  | --- | --- | --- |
  | 1 | `64ff8e0` | `SpanOf`: the span conversions are one operation |
  | 2 | `060a8aa`, `eec1c56` | the for-walk finds and proves each loop on the form; it rewrites each loop it proves |
  | 3 | `57f1fe0` | `--for-walk` is the walk on the form; the tree-level walk goes |
  | 4 | `654bc86` | a template part is a fact on the node, not a spelling |
  | 5 | `6c0aad0` | a walked loop's machine is not emitted |
  | 6 | `8f9eb98` | a machine's wrap is reached per machine, not by its name's family |
  | 7 | `8616dcc` | the walked loop's element reaches the loop variable before the body reads it |
  | 8 | `5b6100a` | the suspension's two synthesized callees are placed |
  | 9 | `3031bec` | a reached prelude body is planned, and its loops counted once |
  | 10 | `e32b54e` | the verifier reads a state object's fields, on a resume's path |
  | 11 | `d65613b` | the second collection's seed is a name the first collection had |
  | 12 | `2b7a2ed` | a generator's and a task's bodies are planned |
  | 13 | `5ef4cea` | the value form's counter is a field in a flattened body |
  | 14 | `9792bf9` | the u64 arithmetic natives are marked `borrow`, and `shr` places |

- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop.
- With the walk on, over the 140 corpus cases that emit: 232,423 lines against 236,034 with
  it off. The compiler's own output is the same both ways. The corpus is 213 cases, 50 with
  an emission golden.
- No loop is refused for its counter and no wrap counts outside the plan. 11 of the 213
  cases still hold a prelude machine with the walk on, for three reasons; by the walk's
  trace, each loop of a file and line counted once, 346 read - 225 walked, 105 another
  machine's, 16 refused. None of the three is work left in this step - each is a sound
  refusal or the contract - and what is left is below:

  | Reason | Loops | Cases |
  | --- | --- | --- |
  | A callee no table places: `call: unplaced <name>` - each a sound refusal, not work | 14 in 8 | `f`, a callable parameter: `escape-callable`, `generic-callable`, `trailing-lambda`, `linq`, `yieldable-receiver`; `layoutNode`, `moveNode`, `xmlMapElement`, recursive: `minui-dispatch`, `minui-layout`, `minui-xml` |
  | Not of the walk's shape: a stepped range, a machine's own iteration | 105 | `ranges`, and beside the others in `linq`, `yieldable-receiver`, `yield-for`, `yield-span`, `task-machine`, `for-walk-form` |
  | A callee writing the walked storage | 2 | `for-template` (`append`), `for-walk-suspend` (`setFirstTask`) |

## The next piece: the span binding as `ilSpanHoist`

**The callees no table places are not work, and a probe closed the last question.** The
five loops refused as `call: unplaced f` are a callee's: `List.forEach`'s
`for (x in this) { f(x) }` (`src/rtl/rtl.kt:87`), the linq operators' loops over a machine
(`modules/linq/linq.kt`), `mapAll` in `generic-callable`. The proof stands in the callee and
the body that runs is the caller's lambda. A lambda can reach the storage the caller
iterates: `xs.forEach { xs.add(it) }` transpiles, the closure holding `List<Int> xs` by
value and calling `add` on it through the capture. So `f` placed by its signature would walk
a loop whose callee grows the list - unsound - and it stays refused by rule. The three
recursive minui functions (`layoutNode`, `moveNode`, `xmlMapElement`) stay refused too:
placed, they would still write through `f: *Frame`, the container they iterate, and no loop
is gained. Each of the fourteen is a sound refusal.

**What is next is the plan's own** (`linear-form-plan.md`, step 9, under "Default, three
commits"): "then the span binding as `ilSpanHoist`, its stability proof a dataflow. Each
tree-level twin is deleted when its decision traces match as sets." Its twin is the
tree-level span hoist: `Analyzer.hoistSpanAt` (`src/sema/SemaCall.kt:1332`), its stability
from the borrow tables (`src/parser/BorrowParams.kt`), spelled in `src/codegen/CgCall.kt`
and read by the IL extraction (`src/codegen/IlEmit.kt`).

**The first move is taken: the reading and the trace.** Nothing is built.

*What the tree pass is* - `Analyzer.hoistSpanAt`, `src/sema/SemaCall.kt:1332`, called from
`promoteForLoops` under `!bpNoBorrow()` (`:995`). For each `StmtWhile` whose condition or
body holds `c[i]` with a plain-name receiver (`semaSpanCollectIndexRoots`, `:1505`), for each
root, in this order:

1. A yielding body: nothing, and no trace (`semaBodyYields`).
2. The root `_sm_`-prefixed, `this` or a static: "template, receiver or static".
3. Not stable in the loop - `bpSpanStableNode`, `src/parser/BorrowParams.kt:1948`: a rebind
   of the root, the root under `&` or in a lambda, or a call that is neither a construction
   nor a machine step, trusted, a `mutates` callee on another receiver, nor a `bpWritesNames`
   signature whose written positions miss the root: "storage not stable in the loop".
4. An index read under `*` or `&` (`semaSpanPlaceContext`): "index read under a deref".
5. The root's type unknown: "type unknown".
6. No conversion for its type (`spanConversion`, `:619` - a `List` takes `spanOf`, an `Array`
   `spanOfArray`, a `Str` `spanOfStr`): "no span view".
7. A pointer or reference root, bound only when the whole loop is immobile
   (`semaSpanImmobile`, `:1256` - no growing call anywhere, no write through a deref):
   "pointer root: loop not immobile (grows call or deref write)".
8. The binding's type could not be named: "binding type unknown".

Then one of two outcomes. **Bound**: `var _sm_span<n>: Span<T> = spanOf(c)` inserted before
the loop (`semaSpanBinding`, `:1285`), and every `c[i]` and `c.set(i, v)` of the condition
and the body reads the slot (`semaSpanRewrite`, `:1525`). Or, after every refusal but 1, 2
and 5, **the declaration-free rewrite**: each `c[i]` becomes `spanOf(c)[i]` in place
(`semaSpanBuffer`, `:1581`). A refusal refuses the binding, never the conversion.

*Its trace*: the topic `sema`. `hoistSpan refuse <root>: <reason> file=<f> line=<n>`,
`hoistSpan <root> -> <conversion> bound <slot> file=<f>`, and `hoistSpan <root> ->
<conversion> file=<f>` - the last two without a line, so a decision cannot be paired by file
and line until they carry one. *The baseline*, over the corpus's own programs, each line
once (`build/probe13/hoistbase.sh`, into `hoist_base.txt`): 59 lines in 22 cases - 19 bound
(14 `spanOf`, 5 `spanOfStr`), 12 fallbacks (6 and 6), 28 refused: 12 a pointer root in a
loop not immobile, 10 a storage not stable, 3 an index read under a deref, 2 a template, a
receiver or a static, 1 no span view.

*What the IL has.* `ilForLoops` (`src/linear/ForWalkIl.kt:161`) finds only the `for`
machine's loops, by their step; the hoist's are `while`-indexed, so its loops are found by
the back edge - `ilForJumpers`, `ilForLabelAt` and `ilForLoopsInside` (`:392`) give a loop's
ops for any loop. The op-level proof of stability is the for-walk's: `ilForStorages`
(`:580`), `ilForBorrowed` (`:682`), `ilForPlaceTouches` and `ilForTouches` (`:769`, `:786`),
`ilForContainerOf` (`:795`) and `ilForOpRefusal` (`:905`). The tree pass's decision is read
by nothing downstream: the IL sees a declared local and index ops, spelled by type - a
`Span` base as `.ptr[i]` (`src/codegen/CgCall.kt:112`, `IlEmit.kt:554`). `--no-borrow`
turns the tree pass off, with the loop and place promotions (`SemaCall.kt:995-998`).

*The shape to build*, in the plan's order - find, the gates, the rewrite under a flag, then
the twin goes:

1. *A flag of its own*, `--span-hoist`: on it the tree pass is skipped (`hoistSpanAt`
   answers 0) and the op-level pass runs in `emitBodyAt` beside the for-walk, so the two
   never both apply. Off, byte-identical.
2. *Find and classify, rewriting nothing.* By the back edge, the index ops among a loop's
   ops - `GetIndex`, `SetIndex`, `IndexAddr` whose base is a slot holding a name that is not
   `_sm_`-prefixed, `this` or a static - each root once per loop; the eight refusals in the
   tree's order, each with its reason; a trace of the three shapes, with the line on all
   three. Its sets against the baseline's, case by case, and every divergence read.
3. *The rewrite.* A fresh slot and a `SpanOf` before the loop's label (`ilForFresh`, the
   rebuild with `ilForPut`, `src/linear/ForWalkRewrite.kt`), the index ops' base replaced by
   the slot; the fallback's `SpanOf` at each access where the binding is refused. The
   emission read against the tree's, hunk by hunk, where both bind.
4. *Then the twin goes*, with what only it uses. `stress/span-binding` pins all four shapes
   (a pointer root bound, a read bound, a growing call refused, a rebind refused); 31 goldens
   hold a `_sm_span`.

*Open, to be answered in 2:* how a `while` loop's ops are named when its condition holds the
index reads (the tree rewrites the condition too); a root whose slot is typed `*T` or a
reference; what an IL loop makes of a yielding body, where the for-walk's trace says
`placement=fields`.

**After `ilSpanHoist`:** 105 loops are not of the walk's shape (a stepped range, a machine's
own iteration), and the contract keeps a real iterator's machine (`for-walk.md`); then the
plan is worked through but for the flip - the walk on by default, when the twin of the loop
can run the corpus on Linux (`ai/building.md`), measured on the new form and not assumed.

## How a step is worked here

The rule is the plan's, under "The order of work": read the step; take its first move - a
count, a probe, a reading - and write down what it answered before building anything; pin
what is wrong with a stress case whose expectation is by hand and which fails on the previous
compiler; make the change; run the loop; read every golden that moved; record the numbers
under the step; commit and push. One validated commit each.

What this tree adds to it:

- **Work in the worktree** `../simse-linear-form` (branch `linear-form`, at `main`). Commit
  there. Then in `C:\code\simse` - clean, at the previous commit - run
  `git merge --ff-only linear-form` and `bun tools/iterate.js --full` (about 110 s; its
  refresh step rewrites `../simse_bootstrap/builds/simse_bootstrap.cpp` and its bootstrap
  step checks the fixed point against it). In `../simse_bootstrap` commit that file as
  `Bootstrap refresh: <subject> (with the source commit <hash>)` and push; then push main.
- **A compiler under test** is built from main's: in the worktree,
  `cp ../simse/simse.exe ./simse.exe && ./build.bat --release`, then kept as
  `build/probe13/simse_<xy>.exe`. Run a compiler from the worktree's root - elsewhere it
  loses the prelude.
- **The full validation of one build**, alone on the machine, about 20 minutes:
  `bash build/probe13/final18.sh /absolute/path/to/simse_<xy>.exe <tag>`. It writes
  `build/probe13/final18_<tag>.txt` and ends it with `done`: the walk off compared with
  main's compiler on every corpus case and on the compiler's own sources (it must be
  byte-identical), every case that moves with the walk on, the size ledger, the harness
  twice, and nine timing pairs each way.
- **Its parts:** `all18.sh <absolute exe>` (the per-case comparison, both compilers in the
  worktree's tree), `size16.sh ./relative/exe` (the ledger), `ab18.sh` (timing, both
  series), `ab18off.sh` and `ab18on.sh` (one series alone, into `ab18_off.txt` and
  `ab18_on.txt`), `survey24.sh <exe>` (the walk's trace over the corpus, each loop of a case
  once by file, line and decision, into `survey24.txt`; `survey25.sh` the same in main's
  tree), `all19.sh` (a module's change: main's tree against the worktree's, each compiler in
  its own) and `ab19.sh` (its timing),
  `hoistbase.sh` (the tree-level span hoist's decisions over the corpus, into
  `hoist_base.txt`), `procs.ps1` (what is still running), `crlf.py <files>`
  (every source and document is CRLF; the editor writes LF), `cl1.mjs <dir>` (compile
  `<dir>/out.cpp` as the harness does).
- All of these are untracked, in the worktree's ignored `build/probe13/`, with its paths
  written into them. Nothing there is recovered once cleaned.
- Never two validations at once: they write the same files. Stopping a background command
  does not stop its scripts - ask `procs.ps1`, and wait for `done`.
- **A change in a module's source** (`modules/**`) is read by every compiler from the tree
  it runs in: two compilers run from one tree compare nothing. `all19.sh` and `ab19.sh`
  keep each in its own. The fourteenth commit's mark moved the walk-off emission through
  the reference promotion, the compiler's own included: read every difference, and let the
  harness speak for behaviour.
- **The bootstrap's lines** are the new compiler's own emission of the compiler's sources,
  walk off - `build/probe13/simse_<xy>.exe` with the roots `ab18.sh` names, `wc -l` on the
  output - not the validation log's `self walk-off size`, which is main's compiler's
  emission of the new sources. They differ by what the commit adds.
- **The records** are edited by a script per commit (`docs19.py`, `docs20a.py`, `docs20b.py`,
  `docs21.py` in `build/probe13/`: the section in `for-walk.md` - from a file of one line per
  paragraph, `docs21_forwalk.txt` - step 9's paragraph in the plan and its table, a bullet
  each in `capability-matrix.md` and `ai/status.md`, the timing and the ledger read from
  `final18_<tag>.txt`, the bootstrap's lines from `boot_lines_<x>.txt`). Run one on scratch
  copies first - `DOCS_ROOT=<a tree with copies of the four files>` - and read its diff
  there. A script that fails part-way leaves the records half-edited: `git diff` must show
  only its own changes before `git checkout --` gives them back. Its wrap keeps a code span
  and all that follows it at once as one word; a wrap that took a possessive for a word left
  a space before six `'s`, mended since.
- **Two agents beside a validation**: the machine is held by it, so what can run then is
  reading. An investigation of the next item and a review of the diff under validation
  (read-only: no builds, no compilers) both paid for themselves.
- **The machine has two speeds, and the cause was not found.** A self-transpile took 4.0 s,
  8.3 s and 6.2 s in one day, and it changed inside one series: a series whose nine pairs
  span two of them is taken again, alone. Both compilers of a pair see one state, so a pair compares
  either way; the absolute numbers of two series may then differ twofold, and the records
  say so where they stand. Three timed self-transpiles tell which state it is in: `prio.ps1
  -Exe C:/code/simse/simse.exe -Out <file> -Priority Normal`.

## What cost time, and is easy to miss

- Never `git checkout -- <file>` a file with uncommitted work: a probe line is removed by an
  edit. Keep a copy of a file under edit in `build/probe13/` before a long experiment.
- In the plan a generator's method is traced twice - dry, then in the prototype pass - so a
  count of trace lines is the double of its loops; count (case, file, line, decision) each
  once (`survey24.sh`).
- A `suspend fun` cannot be a method; the parser refuses it.
- `fun main(args)` cannot suspend. A probe that suspends starts with `fun main(): Unit`.
- Every list-typed local in a function that suspends must be used (the first found item
  below), and a container is passed to a suspend function's `*List<T>` parameter through a
  named local: `f(*xs)`.
- A user's `suspend fun` cannot share a name with a prelude extension function (`at`
  is one): the second found item.
- In a backtick string `@name` cannot directly follow `=`, and a `\n` in any string literal
  becomes a real newline in the emitted C++, which C++ rejects. Interpolation is the
  backtick string's alone: `"n: @n"` prints `@n`.
- `Dictionary.getPtr` is a pointer: `*(d.getPtr(k))`. An `Int` needs `.toString()` where a
  `Str` is the target.
- Python is `/c/Users/cipri/AppData/Local/Python/bin/python`, not `/Users/...`. A long
  here-document is cut off at about 10 KB: write the text to a file and splice it in.
- A here-document halves a doubled backslash before Python reads it: in a script's text
  written through one, `\n` is what the file gets, `\\n` becomes a real newline inside a
  string. A script with escapes in it is written with the editor, not patched through one.
- A path given to a PowerShell script from Git Bash is written with forward slashes:
  `C:/code/simse/simse.exe`. Bash eats the backslashes of `C:\code\simse\simse.exe` first.
- Git Bash's `sed` and `cat -A` hide a CR where a file is CRLF; take an anchor from Python's
  `repr` of the line before splicing into it.
- A broad grep over `capability-matrix.md` (8,000 lines) prints hundreds of lines: search for
  the one shape, and count before you print.
- A probe that may not end (`xs.forEach { xs.add(it) }`) is transpiled and read, not run.
- A lambda captures a `List` by value and appends to it through the capture: the handle is
  the storage. A callable parameter is never placed by its signature alone.
- `--showLinearRepresentation` dumps plain bodies only. To see a task's or a generator's IL,
  or anything else no topic prints, add a `diagTrace` line, build, run, and remove it by an
  edit.

## Leave alone

- `git stash list` shows `stash@{0}: On main: wip: in-place simplifier (F1)`. It is not this
  work's. It was not applied and not dropped.
- These worktrees are not this work's either, each at a detached HEAD:
  `build/probes/review/wt`, `build/probes/review2/wt`, `C:/tmp/old_ring`.
- Never weaken the fixed point, and never hand-edit the published bootstrap
  (`ai/contributing.md`).

## Found on the way, not fixed

The first two reproduce on `3031bec` with the walk off and the third under `--for-walk`,
each from the program given.

1. *An unused list-typed local in a function that suspends.* The transpile fails with
   `internal: the body of 'ns1_main_task::run' is not expressible in the IL (... unsupported
   type 'T')`. The report stands at `main`, and the position inside the brackets is not in
   the program: `main.kt:120:36`, in a file of eleven lines. Without the unused local it
   compiles.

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

2. *A `suspend fun` named like a prelude extension function.* The whole transpile fails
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

3. *A suspending function whose body only calls a mutator is in none of the borrow tables.*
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

Earlier found items, unchanged: `List.getPtr` transpiles though C++ has no such member; the
compiler's time is square in a body's nesting depth; a name that resolves to nothing is
silent; `stress/read-lines` hard-codes a work path.
