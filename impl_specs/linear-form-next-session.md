# The linear form: the plan for the next session

Written 2026-12-20, at the end of the session that landed step 9's seventeenth to twentieth
commits, for the session that continues the work. The design, the decisions and every commit's
record are in `linear-form-plan.md`; the walk's own record is in `for-walk.md`. This file says
where the work stands, what to do next and how. It is replaced when its work is in.

Read this file first, then step 9 of `linear-form-plan.md` (its twenty commit paragraphs are
the record of what is described below), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `a72cbd6`; `4c8c5b9` adds `stress/span-shapes`
  after it, and `main` and `origin/main` are those with this file's own commit on top. The
  published bootstrap is `1f38ac9` (127,632 lines) and equals main's emission of itself. The
  full loop is green there, run before this file was written: `bun tools/iterate.js --full` -
  216/216 with the goldens, 216/216 with `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is twenty commits in:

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
  | 16 | `499d544` | a counted reference to a container is read through before its span is taken |
  | 17 | `6bd9209` | an index that is a base stays on the container under the tree's span binding - a store through an element was lost, in the compiler's own `semInferLambdaParams` too; `stress/span-place` |
  | 18 | `4371935` | an index read that is a call's argument stays on the container too - a callee took a copy's address |
  | 19 | `a72cbd6` | an assignment's target stays on the container too - a `Str` element assigned a character literal did not compile |
  | 20 | `4c8c5b9` | the span binding's shape corpus is a stress case, `stress/span-shapes`: fifty loops, the golden the tree's emission |

- **What the three fixes mean for this step.** The tree's binding rewrites one thing now: an
  element read in an expression. An index that is a base (a member's or an index's receiver,
  the operand of a deref), a call's argument and an assignment's target stay on the container,
  because on the span the index is the getter's *value* (`specs/functions.md`) and the tree
  rewrite had no way to take the element's address through it. A loop whose every read is one
  of those binds nothing - its trace still says `bound` (the decision's, which the form's
  classifier equals), and its number is still spent. The decisions did not move through the
  three: the baseline's 213 corpus cases have the same 59 trace lines.
- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop. So is `--span-hoist`: on it the tree-level span pass answers nothing and
  the form's classifies and traces (`--diagnostics spanhoist`); nothing is rewritten on the
  form yet, so a program compiled with the flag gets no span binding at all.
- With the walk on, over the 140 corpus cases that emit: 232,423 lines against 236,034 with
  it off - the ledger was not taken again for the four commits. The corpus is 216 cases, 53
  with an emission golden. The tree's binding now writes less: in the compiler's own emission
  the span copies went 201 → 90 and the bound spans 77 → 43 over the three commits, and its
  C++ is 127,632 lines (127,960 before them).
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

**The callees no table places are not work.** The five loops refused as `call: unplaced f`
are a callee's: `List.forEach`'s `for (x in this) { f(x) }` (`src/rtl/rtl.kt:87`), the linq
operators' loops over a machine (`modules/linq/linq.kt`), `mapAll` in `generic-callable`.
`f` placed by its signature would walk a loop whose callee grows the list, and the three
recursive minui functions would still write through `f: *Frame`: each of the fourteen is a
sound refusal (`for-walk.md`).

**Where it stands.** The classifier is in (`e8d33f8`; `impl_specs/for-walk.md`, "The span
binding on the form: the classifier, traced"). Under `--span-hoist` the tree-level pass
(`Analyzer.hoistSpanAt`, `src/sema/SemaCall.kt`) answers nothing, and
`src/linear/SpanHoistIl.kt`, run in `emitBodyAt` before the for-walk on the body as
extracted, finds each loop by its back edge, weighs each root as the tree does and traces.
It rewrites nothing: the tree's two outcomes are still to make on the form.

**The tree's binding in the IL as extracted** - read with `--showLinearRepresentation` (the
flag off) on `stress/span-shapes`; the shape numbers are that case's:

1. *Bound, a plain body.* After the counter's initialiser and before the header label:
   `SpanOf _sm_span<n>, <conversion>, <operand>`, into a fresh local slot typed `Span<T>` (a
   `Str`'s is typed `StrView`). The operand is the root's own slot for a pointer root
   (`spanOf(xs)`, 34) and for a `*Str` (38); for a value root - a by-value parameter, a
   local - an `Addr _sm_base, c` comes first (32; 37, a `Str` local, with `spanOfStr`); for
   a reference root a `Deref _sm_base, c` first, the box's raw pointer (36). Two roots bind
   two spans, the later root's first (46: `_sm_span37 = spanOf(b)`, then
   `_sm_span36 = spanOf(a)`).
2. *In the loop,* a whole-element read is `GetIndex v, _sm_span<n>, i, get` - the operator
   record is the `Span`'s `get`. The condition still reads the container
   (`Call _sm_expr, size, xs`).
3. *Everything else is the container's:* a place is `IndexAddr t, c, i`, an argument's read
   a `GetIndex` on the root, an element write `SetIndex c, i, v` (39) - and a compound
   assignment's read is its target's own, so it stays too (40: the read and the write both
   on `scores`, no span). A loop with only such reads has no `SpanOf` at all.
4. *The fallback* (a pointer root whose loop is not immobile, a binding whose type is not
   known): per access, a `SpanOf _sm_expr<k>, <conversion>, <root>` then
   `GetIndex v, _sm_expr<k>, i, get` (35).
5. *A flattened body* - a generator's `advance`, a task's `run`: before the header,
   `GetField _sm_base, self, "<root>"`, `SpanOf _sm_span<k>, spanOf, _sm_base`, and
   `SetField self, "<name>", _sm_span<k>`: the binding is a field of the state (a generator's
   keeps its name, `_sm_span20`; the flattening renames a task's, `_sm_f4`). In the loop,
   `FieldAddr _sm_base, self, "<name>"`, the index read back from the state, then
   `GetIndex v, _sm_base, i, get` - the base operand is a `*Span<T>`, the field's address,
   not the span's value. Across a suspension (42) the field is what keeps it.
6. *A yielding loop is no candidate:* no decision line (the second loops of 29 and 43).
7. *The spellings in C++:* `(_sm_span23.ptr[i])` on a plain body's slot; for a `Str`'s span
   and in every flattened body `get(simse_addressOf(_sm_span4), i)`, the operator call -
   the emitter's direct spelling reads a `Span<T>` type node (not through `StrView`) and a
   slot (not a field's address). Found, the last section's seventh item.
8. *The number:* one counter for the whole program, the prelude analysed first (a user
   program's first is `_sm_span5`); it counts every decided loop, the ones that bind
   nothing included (`span-place`: line 26's loop is 5, `twoLists`' 6, line 38's `cells` 7).

**What the rewrite makes on the form:**

1. *Bound, a plain body:* a fresh slot `_sm_span<n>` typed by the conversion (`ilForFresh`);
   the `SpanOf` - with the `Addr` or the `Deref` before it that the root's kind needs - put
   before the loop's header label (`ilForPut`, as `ForWalkRewrite.kt` rebuilds a loop); the
   base operand of each whole-element read of the root inside the loop replaced by the slot.
2. *First cut: mirror the tree.* A place, an argument's read and a write stay on the
   container, and a loop with no whole-element read in an expression binds nothing - the
   classifier's marks must then say which reads are which (`GetIndex` on the root that is
   not a call's argument, not a target's own read; `ilSpanNextMention` and the call's
   operand list tell the first two). The emission of every one of the fifty shapes is then
   the golden's, hunk for hunk, number included - the reading the plan asks for.
3. *Then, as its own commit, measured:* the places through the span too. On the form an
   element's address through a span *can* be said - `IndexAddr t, _sm_span<n>, i` - which the
   classifier already rewards with `bind` where the tree binds nothing (shapes 1 to 4, 8, 12,
   14, 19, 22 to 24, 28, 44). It needs the emitter to spell an `IndexAddr` on a span base
   `&(span.ptr[i])` (`IlEmit.kt` builds `ExprDeref(ExprIndex(span, i))`, which the tree-level
   `expr` spells through `simse_addressOf` only where the receiver's type node reads
   `Span<T>`: resolve the alias, or spell the pointer member as `SetIndex`'s `spanDirect`
   does), and `--verify-il` to accept the operand's type. The golden then differs by rule for
   those shapes, recorded beside the four families of `for-walk.md`. An argument's read and a
   write stay on the container either way: a copy is a copy, and a write through a `StrView`
   span is the spelling that did not compile.
4. *The fallback:* a `SpanOf` into a temporary before each read.
5. *A flattened body:* the binding a field of the state, as the walk's counter is
   (`ilForWalkCounterFields`): a `SetField` before the header, a `FieldAddr` at each read.
6. *The number:* to equal the golden's, count as the tree does - every decided loop, bound
   or not - and visit in its order, innermost first, the later root first. Read the order off
   `stress/span-shapes` (46, 48) and `stress/span-place` before numbering.

**How it is read:** `stress/span-shapes` first - its golden against the flag on, shape by
shape with the table in `for-walk.md` ("The shape corpus is a stress case"): the seventeen
bound shapes equal hunk for hunk, the sixteen without a span have none, the fallback (35)
and the flattened bodies (29 to 31, 41 to 43) in their spellings. Then `stress/span-binding`,
`stress/span-reference`, `stress/span-place`, and the goldens that hold a `_sm_span`; then
`bun tools/stress.js --compiler-arg --span-hoist --no-emission-golden --work-sub <dir>` for
the corpus's outputs under the flag.

**Then the twin goes** (the plan's fourth line): `hoistSpanAt` and what only it uses -
`semaSpanBinding`, `semaSpanRewrite`, `semaSpanBuffer`, `semaSpanCollectIndexRoots`,
`semaSpanPlaceContext`, `semaSpanImmobile`, `semaSpanHoistId`, the flag `--span-hoist` and
`semaSpanHoistIl` with it; `spanConversion` stays if the `for`'s promotion reads it, as
`semaSpanArgument` does - and the four families of `for-walk.md` become the form's rules.
With it goes the trace's `bound` where nothing is bound.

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
  `Bootstrap refresh: <subject> (with the source commit <hash>)` and push - only when the
  compiler moved; a stress case leaves the file as it is - then push main.
- **A compiler under test** is built from main's: in the worktree,
  `cp ../simse/simse.exe ./simse.exe && ./build.bat --release`, then kept as
  `build/probe13/simse_<xy>.exe`. Run a compiler from the worktree's root - elsewhere it
  loses the prelude, and the loss reads like a compiler bug (the last section's fifth item).
  `iterate.js` rebuilds main's `simse.exe` from the merged sources: a comparison against
  "main's compiler" is against the commit main is at, so say which.
- **The full validation of one build**, alone on the machine: `final18.sh` for the walk
  (about 20 minutes, `final18_<tag>.txt`, ending `done`), `final25.sh` to `final27.sh` for
  a change to the tree's span binding (about 12 minutes, `final2<n>.txt`): the tree's
  decisions over the corpus against the baseline `hoist_base.txt` (they must not move), the
  form's classifier against the same, the two compilers on every corpus case with its own
  arguments, the walk off and the walk on under `--verify-il`, `bun tools/bootstrap.js`
  (three timings each; its third step says `stale` until the file is refreshed in main: by
  construction - its two outputs against each other is the fixed point that matters), the
  harness three times, and the self-compile under the verifier with each flag. A case that
  is expected not to compile writes no output: the script's `a.cpp`/`b.cpp` are deleted
  before each case since `final27.sh`, and `cmp` of two missing files is still a difference -
  count the `diagnostic-*` and the `transpile rejected` lines out.
- **Its parts:** `all18.sh <absolute exe>`, `size16.sh ./relative/exe`, `ab18.sh`,
  `ab18off.sh`, `ab18on.sh`, `survey24.sh <exe>`, `survey25.sh`, `all19.sh`, `ab19.sh`,
  `procs.ps1`, `crlf.py <files>` (every source and document is CRLF; the editor writes LF),
  `cl1.mjs <dir>` (compile `<dir>/out.cpp` as the harness does, into `<dir>/out.exe`).
- **The shapes case's tools:** `ss_bisect.py <n> [<n> ...]` (a variant of
  `stress/span-shapes` whose `main` prints only the shapes named - a `val` nothing reads is
  left out of it, see the first found item - built with the worktree's compiler, compiled
  with `cl1.mjs`, run; `--tree <path>` for another tree), `sstable.py <main.kt> <err>
  <out.cpp>` (the table: each shape's decision, from a run with `--diagnostics sema`, and
  what the emission makes of it), `goldiff.py` (every golden against a fresh emission in
  `build/probe13/ident/<case>.cpp`, each difference classified: span lines, functions no
  longer emitted, lines renumbered - anything else is printed), `spanw2.py <out.cpp>...` (the
  span copies of an emission: how many have a field of the copy stored, how many have its
  address handed on), `p32/cmp.sh [line]` (the probe corpus, both traces).
- **The two span traces:** `hoistbase.sh` (the tree's decisions over the corpus, walk off,
  into `hoist_base.txt` - taken before `span-reference` existed, 213 cases, 59 lines),
  `hoistset.sh <out> [compiler args]`, `hoistcmp.py`, `hoistcmp2.py`, `hoistcmp3.py`,
  `selfcmp.sh`, `show.py`.
- All of these are untracked, in the worktree's ignored `build/probe13/`, with its paths
  written into them. Nothing there is recovered once cleaned.
- Never two validations at once: they write the same files. Stopping a background command
  does not stop its scripts - ask `procs.ps1`, and wait for `done`. Nothing heavy while the
  timings are taken.
- **A change in a module's source** (`modules/**`) is read by every compiler from the tree
  it runs in: two compilers run from one tree compare nothing. `all19.sh` and `ab19.sh`
  keep each in its own.
- **The bootstrap's lines** are the worktree's `simse_out.cpp` after `./build.bat --release`
  (`wc -l`), and the megabytes are decimal (`stat -c %s`, divided by a million). The
  published file counts one more line than the records say (its last).
- **The records** are edited by a script per commit (`docs19.py` to `docs28.py` in
  `build/probe13/`: the section in `for-walk.md` from `docs2<n>_forwalk.txt`, step 9's
  paragraph in the plan and its table, a bullet each in `capability-matrix.md` and
  `ai/status.md`, the numbers written into the script). Run one on scratch copies first -
  `DOCS_ROOT=<a tree with copies of the files>` - and read its diff there. Write it whole
  with the editor: a script derived from another by a patch script kept the old commit's
  text in half its sections once. Its wrap keeps a code span and all that follows it at
  once as one word.
- **Two agents beside a validation**: the machine is held by it, so what can run then is
  reading.
- **The machine has two speeds, and the cause was not found.** A self-transpile took 4.0 s,
  8.3 s and 6.2 s in one day. Three timed self-transpiles tell which state it is in:
  `prio.ps1 -Exe C:/code/simse/simse.exe -Out <file> -Priority Normal`.

## What cost time, and is easy to miss

- Never `git checkout -- <file>` a file with uncommitted work: a probe line is removed by an
  edit. Keep a copy of a file under edit in `build/probe13/` before a long experiment.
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
- **The editor keeps a CRLF source's line endings** when it edits it (`git diff` shows only
  the edited lines); a file it writes new is LF, and `crlf.py` is run on it.
- **A golden is read by classification when many move at once** (`goldiff.py`): the
  eighteenth commit moved 32, and a line that is none of the three kinds is what is looked
  for.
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
- A here-document halves a doubled backslash before Python reads it, and a script's text
  written through one loses its escapes: a script with escapes in it is written with the
  editor, not patched through one.
- A path given to a PowerShell script from Git Bash is written with forward slashes:
  `C:/code/simse/simse.exe`. Bash eats the backslashes of `C:\code\simse\simse.exe` first.
- Git Bash's `sed` and `cat -A` hide a CR where a file is CRLF; take an anchor from Python's
  `repr` of the line before splicing into it.
- A broad grep over `capability-matrix.md` (8,000 lines) prints hundreds of lines: search for
  the one shape, and count before you print.
- A probe that may not end (`xs.forEach { xs.add(it) }`) is transpiled and read, not run.
- A lambda captures a `List` by value and appends to it through the capture: the handle is
  the storage. A callable parameter is never placed by its signature alone.
- `--showLinearRepresentation` dumps every body after the concat fusion, the reference
  promotion and the pure-call reuse. The for-walk and the span binding read a body *before*
  them, so the dump's op numbers are not theirs: under `--span-hoist`, `--diagnostics
  spandump` is the pass's own view - and only the dump with the flag off shows the tree's
  binding, since with the flag on the tree pass answers nothing.
- `ilOpReadsSlot` does not count a call's out operand: a `mutates` method's receiver is no
  read (`ilSpanNextMention`, in the span pass, is the one that does).
- `KEEPWALK=1 bash hoistbase.sh` overwrites the walk-off baseline, `hoist_base.txt`: take it
  again without `KEEPWALK`. `hoistcmp.py` takes bare names, relative to `build/probe13/`.
- A probe compiled without the prelude - from any directory but a tree's root - fails every
  `for` loop as an internal error, and every prelude type as `unknown type` (the fifth item
  below). It looks like a compiler bug and is the directory.
- The editor's edit wants a fresh read of a file a script has patched since, and its write
  of a file it did not read is refused: read a line first.
- `List.insert` is not a method of the language's (the sixth item below): a probe that calls
  it compiles and aborts.

## Leave alone

- `git stash list` shows `stash@{0}: On main: wip: in-place simplifier (F1)`. It is not this
  work's. It was not applied and not dropped.
- These worktrees are not this work's either, each at a detached HEAD:
  `build/probes/review/wt`, `build/probes/review2/wt`, `C:/tmp/old_ring`.
- Never weaken the fixed point, and never hand-edit the published bootstrap
  (`ai/contributing.md`).

## Found on the way, not fixed

The first three reproduce on `3031bec` with the walk off and the third under `--for-walk`,
each from the program given; the fourth and the fifth on `499d544`, the sixth to the ninth on
`4c8c5b9`, the tree's default path.

1. *A `val` nothing reads, initialised with `listOf`.* The transpile fails with `internal: the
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

6. *A member call the language does not declare compiles to the C++ container's own.* The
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

7. *The emitter's span spelling reads a type node, not through an alias.* A read through a
   `Str`'s bound span - typed `StrView`, `typealias StrView = Span<Char>` - is the operator
   call `get(simse_addressOf(_sm_span4), i)`, and a write through it was
   `set(&span, i, 'y')`, a template whose `T` the receiver and a character literal did not
   agree on: the generated C++ did not compile. `IlEmit.kt` (`SetIndex`'s `spanDirect`) and
   `CgCall.kt` (`ExprIndex`) both ask `xmlKind(type) == TypeGeneric && name == "Span"`. The
   nineteenth commit keeps writes on the container; the read's call is still there, and in a
   flattened body every read is one.

8. *By the spec, an index on a span is the getter's value in a place's clothing.*
   `specs/functions.md`: `span[i].f = v` stores into a temporary and is lost, and
   `f(span[i])` with `p: *T` hands the callee a temporary's address - both compile. The place
   is `span.atPtr(i)`. Not a fault of the compiler; a trap in the rule, and the reason the
   tree's binding keeps every place on the container. A candidate for the spec's own list.

9. *The tree's trace says `bound` where nothing is bound,* and its numbering counts those
   loops. Deliberate, since the seventeenth commit, so that the form's classifier equals the
   trace; the twin's deletion removes it.

Earlier found items, unchanged: `List.getPtr` transpiles though C++ has no such member; the
compiler's time is square in a body's nesting depth; a name that resolves to nothing is
silent; `stress/read-lines` hard-codes a work path.
