# The linear form: the plan for the next session

Written 2026-12-19, at the end of the session that landed step 9's seventh, eighth and
ninth commits, for the session that continues the work. The design, the decisions and every
commit's record are in `linear-form-plan.md`; the walk's own record is in `for-walk.md`.
This file says where the work stands, what to do next and how. It is replaced when its work
is in.

Read this file first, then step 9 of `linear-form-plan.md` (its nine commit paragraphs are
the record of what is described below), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `3031bec`; `main` and `origin/main` are it
  with this file's own commit on top. The published bootstrap is `a2c70f5` (123,428 lines)
  and equals main's emission of itself. The full loop is green there, re-run before this
  file was written: `bun tools/iterate.js --full` - 210/210 with the goldens, 210/210 with
  `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is nine commits in:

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

- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop.
- With the walk on, over the 137 corpus cases that emit: 226,664 lines against 229,361 with
  it off. The compiler's own output is the same both ways. The corpus is 210 cases, 47 with
  an emission golden.
- 19 of the 210 cases still hold a prelude machine with the walk on, for five reasons. The
  first two are the work left in this step:

  | Reason | Where | What would end it |
  | --- | --- | --- |
  | The value form in a flattened body: `for (x in xs)` in a task or a generator with a `yield` or a suspension inside it. `refused counter: no field to keep it across the loop's yield` | 27 loops in 5 cases: `yield-for` 12, `yield-span` 8, `task-machine` 4, `for-walk-form` 2, `for-walk-suspend` 1 | The walk's counter takes a field of the state class. It needs the next piece first. |
  | A loop in a body the plan does not take - a task's, a generator's. It is walked, and its wrap still counts outside the plan, so the machine's class is written | `for-walk-index` and `task-spawn-copy` hold one for this reason alone; `for-walk-suspend`, `yield-for` and `for-walk-form` partly (the experiment's table is below); `yield-span`, `task-machine`, `yieldable-receiver` and `linq` also keep theirs for the two reasons after this | The next piece |
  | A callee no table places: `shr`, `layoutNode`, `moveNode`, `xmlMapElement`, `f` (a function value) | 16 loops in 10 cases | Placing those callees. Each is a sound refusal until then. |
  | Not of the walk's shape: a stepped range, `downTo`, a string | 68 loops in 8 cases | Not planned. The contract keeps a real iterator's machine (`for-walk.md`). |
  | A callee writing the walked storage | 2 loops: `for-template`, `for-walk-suspend` | Nothing: a hazard, refused by rule |

## The next piece: a task's and a generator's bodies in the plan

**What is wrong.** Under `--for-walk` the program's ordinary definitions and its reached
prelude bodies are written once before anything depends on the reach, so a machine no loop
builds any more is left out of it. A task's and a generator's bodies are not written there:
`planTakesDefinitionPath` (`src/codegen/CgReach.kt`) refuses them, their loops' wraps count
outside the plan, and the machine's class stays in the file after every loop in it is
walked.

**The experiment was run once, on `3031bec`, and is not in the tree.** In
`planTakesDefinitionPath` delete the two refusals - `this.asyncFns.has(fn.name)` and a `..T`
return type - so the function ends with `return true`. Built and compared with the walk on:

| Case | Lines | Prelude machines in the file |
| --- | --- | --- |
| `for-walk-index` | 2,283 to 2,188 | 2 to 0 |
| `task-spawn-copy` | 1,859 to 1,756 | 2 to 0 |
| `for-walk-suspend` | 2,823 to 2,772 | 2 to 1 |
| `yield-for` | 3,115 to 3,063 | 3 to 2 |
| `for-walk-form` | 3,577 to 3,525 | 3 to 2 |

It is not right yet. With the walk forced on over the corpus the harness stops at
`collections`, whose C++ does not compile. `task-chain` gains 21 lines. `for-template`'s
golden moves. Those five files were transpiled and not compiled, so their numbers above are
not yet known to be buildable.

**Three things to solve.**

1. *A generator's state class moves after its first use.* In `collections` the class
   `ns1_List_everyNth_yieldable` is written at line 2,026 and `main` declares a local of it
   at line 689. The cause is read in the code, not guessed. `emitYieldable`
   (`src/codegen/IlMachine.kt`)
   writes a machine once, on whichever call first meets it - the class, `advance` and
   `tryAdvance`, under the guard `emittedYieldables` - and then the factory's prototype on
   the prototype pass or its body on the body pass. The plan's call comes first, with the
   body pass's flag: the class goes into the capture, the mark is set, and the prototype
   pass writes only the factory's prototype. The class is replayed in the bodies pass, where
   the generator stands in the functions list, after every function before it. The planning
   emission has to leave the mark unset and keep the machine's text out of the capture, so
   the prototype pass writes the class where it does now and the bodies pass replays the
   factory alone. The task path is the model: `emitTask` (`src/codegen/CgTask.kt`) writes
   the struct on the prototype pass only, from `lowerTask`'s fields - computed again on each
   pass, the same each time - and `run()`, the factory and the accessor on the body pass.
2. *The second reach keeps what the emitter writes inline.* `reachAfterWalk`
   (`src/codegen/CgReach.kt`) seeds `referencedNames` with every name the planned forms' IL
   calls. A form planned by the experiment calls `size` and `simse_lenOf`, which the emitter
   writes inline at each of their sites, so their bodies are emitted and nothing calls them.
   Seed only names the reach
   already had: take `referencedNames` before it is reset. The seed exists for a name that
   only a gone machine's body reached - `atPtr` in `for-template` - and the first reach had
   that one by its route.
3. *The state class still declares the machine's field.* A task's struct and a generator's
   class hold the template's machine as a field, typed by the machine's class, and the walk
   leaves the field unused. While it is declared, the machine's struct stays in the file.
   The plan runs before the prototype pass, so it can learn which fields the walked loops
   leave dead (`IlForLoop`'s `machineObject` and `machineField`, `src/linear/ForWalkIl.kt`)
   and the prototype pass can leave them out. Whether the two `2 to 0` files above compile is
   the first thing to check.

**How to start.** Re-run the experiment and compile and run what it emits for the five cases
- `bun build/probe13/cl1.mjs <dir>` on each output, then the harness twice. Read
`for-template`'s moved golden. Then 1, 2 and 3, each its own validated commit where it can
stand alone.

**Pins.** `stress/for-walk-suspend` and `stress/for-walk-prelude` carry emission goldens
that will move; read every hunk. A new case for a generator whose loops are all walked, with
no machine class in its file, belongs here too.

**What it unlocks:** the value form's counter a field in a flattened body. The walk's counter
is a slot of its own (`_sm_iw`, `src/linear/ForWalkRewrite.kt`), which a resume's `return`
drops, so the proof refuses those 27 loops. With the plan before the prototype pass, the
rewrite can ask the state class for an `Int` field the same way it asks for a dead one.

## After it, in the order I would take them

1. *A verifier finding for a field read before its write on a resume's path.*
   `src/linear/VerifyIl.kt` tracks slots only. It would have caught the seventh commit's
   bug, which answered a step late and silently. It does not depend on the piece above and is
   the smaller of the two; taken first, it guards the piece, which works exactly where that
   bug lived.
2. The value form's counter a field in a flattened body (above).
3. *Callees no table places.* Each shows as `call: unplaced <name>` under
   `--for-walk --diagnostics walk`. Place the ones that are read-only, where the borrow
   fixpoint can say so.
4. *The span binding as `ilSpanHoist`, its stability proof a dataflow* - the plan's own text
   under step 9.
5. Then the plan is worked through but for the flip: the walk on by default, when the twin of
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
  `size16.sh ./relative/exe` (the ledger), `ab18.sh` (timing), `procs.ps1` (what is still
  running), `crlf.py <files>` (every source and document is CRLF; the editor writes LF),
  `cl1.mjs <dir>` (compile `<dir>/out.cpp` as the harness does).
- All of these are untracked, in the worktree's ignored `build/probe13/`, with its paths
  written into them. Nothing there is recovered once cleaned.
- Never two validations at once: they write the same files. Stopping a background command
  does not stop its scripts - ask `procs.ps1`, and wait for `done`.

## What cost time, and is easy to miss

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
- `--showLinearRepresentation` dumps plain bodies only. To see a task's or a generator's IL,
  or anything else no topic prints, add a `diagTrace` line, build, run, and
  `git checkout -- <file>`.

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
