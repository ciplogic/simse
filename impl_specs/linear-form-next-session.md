# The linear form: the plan for the next session

Written 2026-12-19, at the end of the session that landed step 9's tenth, eleventh and
twelfth commits, for the session that continues the work. The design, the decisions and every
commit's record are in `linear-form-plan.md`; the walk's own record is in `for-walk.md`.
This file says where the work stands, what to do next and how. It is replaced when its work
is in.

Read this file first, then step 9 of `linear-form-plan.md` (its twelve commit paragraphs are
the record of what is described below), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `2b7a2ed`; `main` and `origin/main` are it with
  this file's own commit on top. The published bootstrap is `a888a39` (124,402 lines) and
  equals main's emission of itself. The full loop is green there, run before this file was
  written: `bun tools/iterate.js --full` - 211/211 with the goldens, 211/211 with
  `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is twelve commits in:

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

- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop.
- With the walk on, over the 138 corpus cases that emit: 228,350 lines against 231,522 with
  it off. The compiler's own output is the same both ways - its tasks and generators keep
  their refused loops. The corpus is 211 cases, 48 with an emission golden.
- No loop's machine is kept now because a wrap counted outside the plan. 17 of the 211 cases
  still hold a prelude machine with the walk on, for four reasons; by the walk's trace, each
  loop of a file and line counted once, 332 read - 188 walked, 97 another machine's, 47
  refused. The first is the work left in this step:

  | Reason | Loops | Cases |
  | --- | --- | --- |
  | The value form in a flattened body, a return in the loop: `refused counter: no field to keep it across the loop's yield` | 29, 27 in cases that emit | `yield-for` 12, `yield-span` 8, `task-machine` 4, `for-walk-form` 2, `for-walk-suspend` 1 |
  | A callee no table places: `f`, a function value; `layoutNode`, `moveNode`, `xmlMapElement`; `shr` | 16 in 10 | `escape-callable`, `generic-callable`, `trailing-lambda`, `linq`, `yieldable-receiver`; `minui-dispatch`, `minui-layout`, `minui-xml`; `gzip`, `zip` |
  | Not of the walk's shape: a stepped range, a machine's own iteration | 97 | `ranges`, and beside the others in `linq`, `yieldable-receiver`, `yield-for`, `yield-span`, `task-machine`, `for-walk-form` |
  | A callee writing the walked storage | 2 | `for-template` (`append`), `for-walk-suspend` (`setFirstTask`) |

## The next piece: the value form's counter a field in a flattened body

**What is wrong.** In a flattened body - a task's `run`, a generator's `advance` - the walk's
counter is a slot of its own, `_sm_iw` (`src/linear/ForWalkRewrite.kt`, `ilForRewrite`), and
a slot does not survive a yield, which is a return. So `ilForRefusal`
(`src/linear/ForWalkIl.kt`, its `counter:` line) refuses every `for (x in xs)` in a task or
a generator whose loop holds a return: 29 loops, 27 in cases that emit. The indexed form is
not refused: its counter is the template's field.

**What the walk emits today**, so the change can be read against it
(`ForWalkRewrite.kt`'s head, and `ilForEmitHeaderTop`, `ilForEmitTest`, `ilForEmitElement`):

```
Label H
(span from its field - a flattened body re-reads it on every entry)
c = c + 1                    the walk's bump; the indexed form's is the template's
len = s.len
ok = c < len
IfFalse ok, E
x = s[c], then into its field in a flattened body
... the body ...
Goto H
Label E
```

`c` is set to -1 where the machine was built, before the loop. The resume enters at `H`,
after that write: the span is re-read, and `c` would be whatever the frame holds. In the
flattened indexed form the counter is the template's field, read at the top of the header
and written after the bump, on every entry. That is the shape to copy.

**The rule.** In a flattened body whose value-form loop holds a return, the counter is a
field of the state class: `IlForSlots` takes `counterObject` and `counterField`, as it takes
`elemObject` and `elemField` for the element; `ilForEmitHeaderTop` reads the field before the
bump and writes it after; the init writes it too. A loop without a return keeps the slot.

**Who writes the field.** The state class is the prototype pass's: a generator's in
`emitMachine` (`src/codegen/IlMachine.kt`, the `struct @className` loop over
`machine.fields`), which then walks the methods again, for real; a task's in `emitTask`
(`src/codegen/CgTask.kt`, the struct's field loop) - a task's `run` is walked once, in the
plan, and its text kept for the bodies pass to replay (`planProgramBodies`, the capture). So
in both cases the plan is the first walk over the body and the only one before the class is
written: only it can say the field is wanted. The rewrite records it there, as it records
the field it leaves dead (`ilForWalkDeadFields`, keyed `<class>|<field>`, the class being
`ilForWalkClassOf` of the IL symbol's head; reset by `ilForWalkDeadReset` with it): a twin
table, say `ilForWalkCounterFields`. The prototype pass adds `Int F{};` after the lowering's
fields, in both struct loops, where it now skips a dead field. In a run after the plan the
field is there exactly when the plan recorded it, so the rewrite asks the table and a body
the plan does not take - a prelude generator's - keeps the refusal, as now.

**Three things to check first.**

1. *How the emitter spells a field no lowering declared.* `GetField self, F` has to be
   typed from its destination slot alone, as the walk's `len`, `from` and `to` reads are, and
   not from a field the lowering registered (`registerMachineType`). If it is not, the field
   goes into what the class registers, not only into its text.
2. *A key both walks agree on.* A generator's method is walked twice - dry in the plan, for
   real in the prototype pass - and the key must be made of what both have: the counter
   slot's index, or an ordinal per class. Write the fields in first-seen order if the
   table's iteration is not one.
3. *The verifier.* With `--verify-il`, the header's read of the field on a resume's path
   must find the header's own write before the body's return, and the first entry the
   init's. No finding is expected; a finding is the design wrong, not the verifier.

**How to start.** Read the refusal's neighbours in `ilForRefusal` and the three emit
functions. Build with the `counter:` refusal deleted alone and run `yield-for`: it should
compile, and after its first resume count from whatever the frame holds - the bug the
refusal guards. Then the field: record in the plan, write in the prototype pass, read and
write in the header.

**Pins.** A new case, `stress/for-walk-counter`: a generator over a list and one over a span,
`for (x in xs) yield f(x)`, and a task with its suspension inside a value-form loop; each
expectation by hand, the golden the emission with no machine in it. It fails on the compiler
before by its machine's class standing in the file. One golden moves, `for-walk-suspend`'s
(1 loop): read every hunk. The other four cases carry none, so count what they lose: the
machine classes in `build/probe13/all18/<case>.on.new.cpp`, with the walk on, at
`2b7a2ed` - `yield-for` 13, `task-machine` 13, `yield-span` 12, `for-walk-form` 10,
`for-walk-suspend` 1 (`grep -c '^struct .*yieldable'`; a program's own generators are
machines too and stay).

**What it gives.** 27 loops' machines leave the corpus's emission, and the first of the four
reasons above ends. Nothing else waits on it.

## After it, in the order I would take them

1. *Callees no table places.* 16 loops in 10 cases, each `refused call: unplaced <name>`
   under `--for-walk --diagnostics walk`: `f`, a function value (`escape-callable`,
   `generic-callable`, `trailing-lambda`, `linq`, `yieldable-receiver`), `layoutNode`,
   `moveNode` and `xmlMapElement` (`minui-dispatch`, `minui-layout`, `minui-xml`), `shr`
   (`gzip`, `zip`). Place the ones that are read-only, where the borrow fixpoint can say so.
   Each is a sound refusal until then.
2. *The span binding as `ilSpanHoist`, its stability proof a dataflow* - the plan's own text
   under step 9.
3. Not planned: the 97 loops not of the walk's shape. The contract keeps a real iterator's
   machine (`for-walk.md`).
4. Then the plan is worked through but for the flip: the walk on by default, when the twin of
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
  series alone, into `ab18_on.txt`), `procs.ps1` (what is still running), `crlf.py <files>`
  (every source and document is CRLF; the editor writes LF), `cl1.mjs <dir>` (compile
  `<dir>/out.cpp` as the harness does).
- All of these are untracked, in the worktree's ignored `build/probe13/`, with its paths
  written into them. Nothing there is recovered once cleaned.
- Never two validations at once: they write the same files. Stopping a background command
  does not stop its scripts - ask `procs.ps1`, and wait for `done`.
- **The records** are edited by a script per commit (`docs19.py`, `docs20a.py`,
  `docs20b.py` in `build/probe13/`: the section in `for-walk.md`, step 9's paragraph in the
  plan and its table, a bullet each in `capability-matrix.md` and `ai/status.md`, the timing
  read from `final18_<tag>.txt`, the bootstrap's lines from `boot_lines_<x>.txt`). Run one on
  scratch copies first - `DOCS_ROOT=<a tree with copies of the four files>` - and read its
  diff there. A script that fails part-way leaves the records half-edited: `git diff` must
  show only its own changes before `git checkout --` gives them back.
- **The machine has two speeds, and the cause was not found.** In the session that landed the
  twelfth commit a self-transpile took 4.0 s for a while and 8.3 s for the next half hour -
  the same at High priority, and after eight minutes idle. Both compilers of a pair see one
  state, so a pair compares either way; the absolute numbers of two series then differ
  twofold, and the records must say so where they stand (`docs20b.py` does, for its walk-on
  series). Three timed self-transpiles tell which state it is in: `prio.ps1 -Exe
  C:/code/simse/simse.exe -Out <file> -Priority Normal`. `ab18on.sh <exe>` takes the walk-on
  series alone, into `ab18_on.txt`.

## What cost time, and is easy to miss

- Never `git checkout -- <file>` a file with uncommitted work: a probe line is removed by an
  edit. Keep a copy of a file under edit in `build/probe13/` before a long experiment.
- In the plan a generator's method is traced twice - dry, then in the prototype pass - so a
  count of trace lines is the double of its loops; count (case, file, line, decision) each
  once.
- A `suspend fun` cannot be a method; the parser refuses it.
- `fun main(args)` cannot suspend. A probe that suspends starts with `fun main(): Unit`.
- Every list-typed local in a function that suspends must be used (the first found item
  below), and a container is passed to a suspend function's `*List<T>` parameter through a
  named local: `f(*xs)`.
- A user's `suspend fun` cannot share a name with a prelude extension function (`at`
  is one): the second found item.
- In a backtick string `@name` cannot directly follow `=`, and a `\n` in any string literal
  becomes a real newline in the emitted C++, which C++ rejects.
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
