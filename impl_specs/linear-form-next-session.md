# The linear form: the plan for the next session

Written 2026-12-20, at the end of the session that landed step 9's fifteenth and sixteenth
commits, for the session that continues the work. The design, the decisions and every commit's
record are in `linear-form-plan.md`; the walk's own record is in `for-walk.md`. This file says
where the work stands, what to do next and how. It is replaced when its work is in.

Read this file first, then step 9 of `linear-form-plan.md` (its sixteen commit paragraphs are
the record of what is described below), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `499d544`; `main` and `origin/main` are it with
  this file's own commit on top. The published bootstrap is `d46e24d` (127,960 lines) and
  equals main's emission of itself. The full loop is green there, run before this file was
  written: `bun tools/iterate.js --full` - 214/214 with the goldens, 214/214 with `--for-walk
  --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is sixteen commits in:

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
  | 15 | `e8d33f8` | the span binding's loops and roots are found and classified on the form, under `--span-hoist`; nothing is rewritten yet |
  | 16 | `499d544` | a counted reference to a container is read through before its span is taken - the tree's own bug, found by the fifteenth |

- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop. So is `--span-hoist`: on it the tree-level span pass answers nothing and
  the form's classifies and traces (`--diagnostics spanhoist`); nothing is rewritten on the
  form yet, so a program compiled with the flag gets no span binding at all.
- With the walk on, over the 140 corpus cases that emit: 232,423 lines against 236,034 with
  it off. The two commits of 2026-12-20 do not move the walk-off emission of any case that
  compiled before, and the ledger was not taken again for `span-reference`. The corpus is 214
  cases, 51 with an emission golden.
- No loop is refused for its counter and no wrap counts outside the plan. 11 of the 213 cases
  before `span-reference` still hold a prelude machine with the walk on, for three reasons; by
  the walk's trace, each loop of a file and line counted once, 346 read - 225 walked, 105
  another machine's, 16 refused. None of the three is work left in this step - each is a
  sound refusal or the contract - and what is left is below:

  | Reason | Loops | Cases |
  | --- | --- | --- |
  | A callee no table places: `call: unplaced <name>` - each a sound refusal, not work | 14 in 8 | `f`, a callable parameter: `escape-callable`, `generic-callable`, `trailing-lambda`, `linq`, `yieldable-receiver`; `layoutNode`, `moveNode`, `xmlMapElement`, recursive: `minui-dispatch`, `minui-layout`, `minui-xml` |
  | Not of the walk's shape: a stepped range, a machine's own iteration | 105 | `ranges`, and beside the others in `linq`, `yieldable-receiver`, `yield-for`, `yield-span`, `task-machine`, `for-walk-form` |
  | A callee writing the walked storage | 2 | `for-template` (`append`), `for-walk-suspend` (`setFirstTask`) |

## The next piece: the span binding's rewrite on the form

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

**Where it stands.** The classifier is in - step 9's fifteenth commit, `e8d33f8`
(`impl_specs/for-walk.md`, "The span binding on the form: the classifier, traced"). Under
`--span-hoist` the tree-level pass (`Analyzer.hoistSpanAt`, `src/sema/SemaCall.kt`) answers
nothing, and `src/linear/SpanHoistIl.kt`, run in `emitBodyAt` before the for-walk on the
body as extracted, finds each loop by its back edge and weighs each root as the tree does -
refusal for refusal, in its order - and traces. Its trace equals the tree's as sets over the
corpus's own files (213 of 213 cases before `span-reference`), the prelude and the modules;
over the compiler's own sources 24 lines differ, in four families read to their ops and
recorded there. It rewrites nothing: the tree's two outcomes are still to make on the form.

**What the rewrite makes** - the tree's, read hunk by hunk where both bind:

1. *Bound*: the tree inserts `var _sm_span<n>: Span<T> = spanOf(c)` before the loop
   (`semaSpanBinding`) and every `c[i]` and `c.set(i, v)` of the condition and the body reads
   the slot (`semaSpanRewrite`; a `Span` base is `.ptr[i]` in the IL, `src/codegen/CgCall.kt`,
   `IlEmit.kt`). On the form: a fresh slot and a `SpanOf` before the loop's header label
   (`ilForFresh`, the rebuild with `ilForPut`, `src/linear/ForWalkRewrite.kt`), and the base
   of each index op of the root inside the loop replaced by it - the ops the classifier
   marks today (`rewritten`, the binding's number).
2. *The fallback*, after every refusal but three: each `c[i]` becomes `spanOf(c)[i]` in place
   (`semaSpanBuffer`) - on the form a `SpanOf` into a temporary before each index op
   (`rewritten` -1).
3. *The number*: `semaSpanHoistId` is one counter for the whole program and the prelude is
   analysed first, so a user program's first binding is `_sm_span5`. The trace comparisons
   normalise it; the emission cannot. Read the tree's visit order off a few programs before
   numbering on the form.
4. *A reference or a pointer root*: the conversion's argument is the raw pointer - `*c` for
   a counted reference, since the sixteenth commit (`spanOf((*c))` in the emission). What
   the extraction makes of that `ExprDeref`, and of the box's pointer, is to be read in
   `spandump` on `stress/span-reference` before any rewrite.
5. *A flattened body*: a binding must cross a suspension, so it is a field of the state
   object, as the walk's counter is (`ilForWalkCounterFields`, the plan's record, the
   prototype pass writing it) - or that loop takes the fallback.
6. *A lambda's body*: its roots are refused today; nothing to rewrite there.

**How it is read:** the tree's emission (the flag off) against the form's (the flag on), on
`stress/span-binding` - four shapes, an emission golden - on `stress/span-reference`, and on
the 32 goldens that hold a `_sm_span`; then `bun tools/stress.js --compiler-arg --span-hoist
--no-emission-golden --work-sub <dir>` for the corpus's outputs under the flag. **First a
stress case of the shape corpus**, `build/probe13/p32` (untracked; its `cmp.sh` runs both
traces): one small loop per shape the classifier reads - a field read and stored, a chain
read, stored to and called on, the address of a chain, an argument borrowed, the place
promotion of an element and of a field, a copy the block writes, `&c[i]`, the element's
element, a loop over the element, closures over the root, a pointer root three ways. Make it
`stress/span-shapes` with its expectations by hand and its golden the tree's emission,
before the rewrite; each shape is then one the rewrite must keep.

**Then the twin goes** (the plan's fourth line): `hoistSpanAt` and what only it uses -
`semaSpanBinding`, `semaSpanRewrite`, `semaSpanBuffer`, `semaSpanCollectIndexRoots`,
`semaSpanPlaceContext`, `semaSpanImmobile`, `semaSpanHoistId`, the flag `--span-hoist` and
`semaSpanHoistIl` with it; `spanConversion` stays if the `for`'s promotion reads it, as
`semaSpanArgument` does - and the four families of `for-walk.md` become the form's rules.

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
  loses the prelude, and the loss reads like a compiler bug (the last section's fifth item).
- **The full validation of one build**, alone on the machine, about 20 minutes:
  `bash build/probe13/final18.sh /absolute/path/to/simse_<xy>.exe <tag>`. It writes
  `build/probe13/final18_<tag>.txt` and ends it with `done`: the walk off compared with
  main's compiler on every corpus case and on the compiler's own sources (it must be
  byte-identical), every case that moves with the walk on, the size ledger, the harness
  twice, and nine timing pairs each way.
- **A commit that does not move the emission** was validated by `final23.sh` and
  `final24.sh` instead (about ten minutes; `final2<n>.txt`, ending `done`): the two
  compilers on every corpus case with its own arguments, the walk off and the walk on under
  `--verify-il`; `bun tools/bootstrap.js`, whose two outputs - the published bootstrap's
  compiler and the working one, on the new sources - must be the same bytes (the tool's
  third step says `stale` until the file is refreshed in main: that is by construction, the
  two outputs against each other is the fixed point that matters here); the harness three
  times, the walk off, `--for-walk --verify-il` and `--span-hoist`; the self-compile under
  the verifier with each flag. Its self-transpile is three runs each, and the record says so.
  `final23.sh` also takes the two span traces (below).
- **Its parts:** `all18.sh <absolute exe>` (the per-case comparison, both compilers in the
  worktree's tree), `size16.sh ./relative/exe` (the ledger), `ab18.sh` (timing, both
  series), `ab18off.sh` and `ab18on.sh` (one series alone, into `ab18_off.txt` and
  `ab18_on.txt`), `survey24.sh <exe>` (the walk's trace over the corpus, each loop of a case
  once by file, line and decision, into `survey24.txt`; `survey25.sh` the same in main's
  tree), `all19.sh` (a module's change: main's tree against the worktree's, each compiler in
  its own) and `ab19.sh` (its timing), `procs.ps1` (what is still running), `crlf.py <files>`
  (every source and document is CRLF; the editor writes LF), `cl1.mjs <dir>` (compile
  `<dir>/out.cpp` as the harness does, and run `<dir>/out.exe`).
- **The two span traces:** `hoistbase.sh` (the tree's decisions over the corpus, walk off,
  into `hoist_base.txt`), `hoistset.sh <out> [compiler args]` (one block per case into
  `build/probe13/<out>`; the for-walk is taken out of a case's args unless `KEEPWALK` is
  set; `FILTER=""` keeps every line, the prelude's too), `hoistcmp.py <tree> <form>` (bare
  names, relative to `build/probe13/`: a case's own files), `hoistcmp2.py <tree> <form>` (all
  the other lines), `hoistcmp3.py <tree.err> <form.err>` (any two runs, the compiler's own
  sources: `selfcmp.sh` takes both and compares them), `show.py <all.err> <file> <line>
  [before] [after]` (a line's ops, decisions and probes, from a run with `spandump`), and
  `p32/cmp.sh [line]` (the shape corpus, both traces).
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
- **The records** are edited by a script per commit (`docs19.py` to `docs24.py` in
  `build/probe13/`: the section in `for-walk.md` - from a file of one line per paragraph,
  `docs2<n>_forwalk.txt` - step 9's paragraph in the plan and its table, a bullet each in
  `capability-matrix.md` and `ai/status.md`, the timing and the ledger read from
  `final18_<tag>.txt` or written into the script, the bootstrap's lines likewise). Run one on
  scratch copies first - `DOCS_ROOT=<a tree with copies of the files>` - and read its diff
  there. A script that fails part-way leaves the records half-edited: `git diff` must show
  only its own changes before `git checkout --` gives them back. Its wrap keeps a code span
  and all that follows it at once as one word; a wrap that took a possessive for a word left
  a space before six `'s`, mended since. Write a script longer than a screen with the
  editor, not through a here-document.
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
- `--showLinearRepresentation` dumps every body now - after the concat fusion, the reference
  promotion and the pure-call reuse. The for-walk and the span binding read a body *before*
  them, so the dump's op numbers are not theirs: under `--span-hoist`, `--diagnostics
  spandump` is the pass's own view. A reading tuned on the dump reads the wrong ops - the
  classifier's first cut did.
- `ilOpReadsSlot` does not count a call's out operand: a `mutates` method's receiver is no
  read (`ilSpanNextMention`, in the span pass, is the one that does).
- `KEEPWALK=1 bash hoistbase.sh` overwrites the walk-off baseline, `hoist_base.txt`: take it
  again without `KEEPWALK`. `hoistcmp.py` takes bare names, relative to `build/probe13/`.
- A probe compiled without the prelude - from any directory but a tree's root - fails every
  `for` loop as an internal error, and every prelude type as `unknown type` (the fifth item
  below). It looks like a compiler bug and is the directory.
- The editor's edit wants a fresh read of a file a script has patched since; the script and
  the edit do not see each other's state.

## Leave alone

- `git stash list` shows `stash@{0}: On main: wip: in-place simplifier (F1)`. It is not this
  work's. It was not applied and not dropped.
- These worktrees are not this work's either, each at a detached HEAD:
  `build/probes/review/wt`, `build/probes/review2/wt`, `C:/tmp/old_ring`.
- Never weaken the fixed point, and never hand-edit the published bootstrap
  (`ai/contributing.md`).

## Found on the way, not fixed

The first three reproduce on `3031bec` with the walk off and the third under `--for-walk`,
each from the program given; the fourth and the fifth on `499d544`, the tree's default path.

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

4. *A string literal passed to a reference parameter.* `internal: the body of 'main' is not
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

5. *A compiler run from a directory with no `src/rtl`.* The prelude is not found and nothing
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

Earlier found items, unchanged: `List.getPtr` transpiles though C++ has no such member; the
compiler's time is square in a body's nesting depth; a name that resolves to nothing is
silent; `stress/read-lines` hard-codes a work path.
