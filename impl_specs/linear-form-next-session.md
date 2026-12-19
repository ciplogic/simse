# The linear form: the plan for the next session

Written 2026-12-19, at the end of the session that landed step 9's tenth to thirteenth
commits, for the session that continues the work. The design, the decisions and every commit's
record are in `linear-form-plan.md`; the walk's own record is in `for-walk.md`. This file says
where the work stands, what to do next and how. It is replaced when its work is in.

Read this file first, then step 9 of `linear-form-plan.md` (its thirteen commit paragraphs are
the record of what is described below), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `5ef4cea`; `main` and `origin/main` are it with
  this file's own commit on top. The published bootstrap is `8401e99` (124,557 lines) and
  equals main's emission of itself. The full loop is green there, run before this file was
  written: `bun tools/iterate.js --full` - 212/212 with the goldens, 212/212 with
  `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is thirteen commits in:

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

- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop.
- With the walk on, over the 139 corpus cases that emit: 230,503 lines against 233,945 with
  it off. The compiler's own output is the same both ways. The corpus is 212 cases, 49 with
  an emission golden.
- No loop is refused for its counter and no wrap counts outside the plan. 13 of the 212
  cases still hold a prelude machine with the walk on, for three reasons; by the walk's
  trace, each loop of a file and line counted once, 332 read - 214 walked, 100 another
  machine's, 18 refused. The first is the work left in this step:

  | Reason | Loops | Cases |
  | --- | --- | --- |
  | A callee no table places: `call: unplaced <name>` | 16 in 10 | `gzip`, `zip` (`shr`); `escape-callable`, `generic-callable`, `trailing-lambda`, `linq`, `yieldable-receiver` (`f`); `minui-dispatch`, `minui-layout`, `minui-xml` (`layoutNode`, `moveNode`, `xmlMapElement`) |
  | Not of the walk's shape: a stepped range, a machine's own iteration | 100 | `ranges`, and beside the others in `linq`, `yieldable-receiver`, `yield-for`, `yield-span`, `task-machine`, `for-walk-form` |
  | A callee writing the walked storage | 2 | `for-template` (`append`), `for-walk-suspend` (`setFirstTask`) |

## The next piece: the callees no table places

**What is wrong.** The walk's proof asks of every call inside a loop what the callee writes,
and a callee no table places may write what no mask names. `ilForOpRefusal`
(`src/linear/ForWalkIl.kt`, its `call:` lines) refuses the loop as `call: unplaced <name>`
when the callee's record is `unplaced` and `tskCalleeWrites` has no mask for it. The 16 loops
are five names with three causes, read from the sources (a reading, not yet run against):

| Callee | Loops | The refused loop | Why no table places it |
| --- | --- | --- | --- |
| `shr` | 2 | `gzCrc32`'s `for (byte in bytes)`, `modules/gzip/api.kt:360` - in `gzip`, and in `zip`, which calls `gzCrc32` | Four declarations share the name. `UInt8.shr`, `UInt16.shr` and `UInt32.shr` have pure bodies; `UInt64.shr` (`modules/unsafe/api.kt:319`) is a body-less native with no mark, and one unmarked body-less declaration blocks the whole name (`bpBlockedNames`, `src/parser/BorrowParams.kt`). |
| `f` | 5 | `List.forEach`'s `for (x in this) { f(x) }` (`src/rtl/rtl.kt:87`), `mapAll`, and the linq operators' loops over a machine (`modules/linq/linq.kt`) | A callable parameter: nothing is declared as `f`, so no table can carry it. |
| `layoutNode`, `moveNode`, `xmlMapElement` | 3 each | each function's own `for (kid in kids)`: `modules/minui/tree.kt:372`, `tree.kt:496`, `modules/minui/xml.kt:254` | Recursive. A name is committed only when every declaration of it attributes, and its proof needs its own entry (`bpInferWrites`). They write through `f: *Frame` - position 0. |

**How the tables are filled.** One entry function, `bpBorrowParams` (`BorrowParams.kt:2245`),
runs before sema (`src/compiler/Driver.kt:719`) and fills four globals
(`BorrowParams.kt:1622-1643`): `bpKnownTypes`; `bpMutatesNames`, from an author's `mutates`
mark; `bpWritesNames`, from a `borrow` or `data` mark or a proved body; `bpTrustedNames`.
`ilCallUnplaced` (`src/linear/LinearFormSig.kt:643`) asks them in that order when the
extraction stamps a call's record (`src/linear/LinearFormCall.kt:604`, `:634`, `:703`). The
walk reads the result in emission, long after.

**The model for a new placing.** The eighth commit placed the suspension's two synthesized
callees: `tskCalleeWrites` (`src/linear/TaskCallees.kt:34`) maps a callee's name to its mask,
is written where the callee is made (`tskPlaceSuspension`, `tskPlaceFactory`, the latter
deriving the mask from the same tables in `ilCallUnplaced`'s order), and is read only at the
refusal. A placing is one insert, done before the walk reads the body.

**In the order of the gain.**

1. *`shr`: an author's mark, and nothing new.* `UInt64.shr`, `uDiv` and `uMod` are one
   `uint64_t` operation each, writing only the result (`modules/unsafe/_res.md`, the `u64`
   section's bodies). Mark the three as `listOf` is - `borrow fun`, `src/rtl/rtl.kt:120`; the
   exact shape exists in `src/rtl/intrinsics.kt:23`, `borrow fun memCompare` under its
   `@SmGen` - at `modules/unsafe/api.kt:319-327`. A body-less declaration takes the mark
   (`src/parser/ParserDecl.kt:139-162`) and `bpCollectDecls` seeds a marked declaration's name
   as trusted, body or not (`BorrowParams.kt:224-227`); the name is never blocked then. The
   mark's one other reader is the escape analysis, which counts the arguments unretained, as
   `listOf`'s does. The two loops walk: every other callee of `gzCrc32`'s loop places already.
   Pin it with a small case - `gzCrc32`'s shape, a `for (byte in bytes)` whose body shifts a
   `UInt32` right, with `--module modules/unsafe` in its arguments as `stress/unsafe` has;
   the golden the emission without `Span_iterValues_yieldable` - and count the machine
   classes `gzip` and `zip` lose. With the walk off, watch `gzip` and `zip` in `all18`: the
   mark's effect on the escape analysis may move their emission, and the record must say so
   if it does. The compiler's own emission should not move - the mark is the analysis's, not
   the emission's - so the bootstrap may stay as it is.
2. *`f`: a callable parameter, placed where its record is made.* The extractor reads the
   function's signature off the slot when it stamps the call (`LinearFormCall.kt:279-303`,
   read again). The mask is the signature's handle-typed positions - the floor `ilWritesOf`
   gives a callee with no declaration (`LinearFormSig.kt:624-636`) and an unplaced callee is
   denied, since it may write a file-level variable that is the loop's root
   (`for-walk.md`, the walk's proof). Place it with that floor, then, unless the lambda's body
   writes a file-level static; a closure built inside the loop that captures the storage is
   refused already (`ForWalkIl.kt:961-969`). Five cases move; none carries a golden.
3. *The three recursive functions: no loop gained.* Placed with the mask `0`, their loops are
   refused still - they write the container they iterate. A least fixed point on masks in
   `bpInferWrites`, a self-call reading as "writes its own mask", would give the refusal its
   precise reason and place them at other call sites. It is a change to the fixpoint, and
   wants a reading of its own before it is taken; it may be left.

**Pins.** `gzip` and `zip` have no golden: count `^struct .*yieldable` in
`build/probe13/all18/<case>.on.new.cpp` before and after.

**What it gives.** Seven loops, and `gzip` and `zip` leave the table above. 11 cases would
keep a prelude machine.

## After it, in the order I would take them

1. *The span binding as `ilSpanHoist`, its stability proof a dataflow* - the plan's own text
   under step 9.
2. Not planned: the 100 loops not of the walk's shape. The contract keeps a real iterator's
   machine (`for-walk.md`).
3. Then the plan is worked through but for the flip: the walk on by default, when the twin of
   the loop can run the corpus on Linux (`ai/building.md`).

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
- **Its parts:** `all18.sh <absolute exe>` (the per-case comparison),
  `size16.sh ./relative/exe` (the ledger), `ab18.sh` (timing), `ab18on.sh` (the walk-on
  series alone, into `ab18_on.txt`), `survey24.sh <exe>` (the walk's trace over the corpus,
  each loop of a case once by file, line and decision, into `survey24.txt`),
  `procs.ps1` (what is still running), `crlf.py <files>` (every source and document is CRLF;
  the editor writes LF), `cl1.mjs <dir>` (compile `<dir>/out.cpp` as the harness does).
- All of these are untracked, in the worktree's ignored `build/probe13/`, with its paths
  written into them. Nothing there is recovered once cleaned.
- Never two validations at once: they write the same files. Stopping a background command
  does not stop its scripts - ask `procs.ps1`, and wait for `done`.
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
  8.3 s and 6.2 s in one day. Both compilers of a pair see one state, so a pair compares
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
