# The linear form: the plan for the next session

Written 2026-12-20, at the end of the session that landed step 9's twenty-first commit - the
span binding made on the form, under `--span-hoist` - for the session that continues the
work. The design, the decisions and every commit's record are in `linear-form-plan.md`; the
walk's own record, and the span binding's on the form, are in `for-walk.md`. This file says
where the work stands, what to do next and how. It is replaced when its work is in.

Read this file first, then step 9 of `linear-form-plan.md` (its twenty-one commit paragraphs
are the record of what is described below), then the last two sections of `for-walk.md` ("The
span binding on the form: the classifier, traced" and "The span binding is made on the
form"), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `1460a4a`; `main` and `origin/main` are those
  with this file's own commit on top. The published bootstrap is `40ef1db` (129,119 lines),
  byte for byte main's `simse_out.cpp`. The full loop is green there, run before this file
  was written: `bun tools/iterate.js --full` - 217/217 with the goldens, 217/217 with
  `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is twenty-one commits in:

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
  | 15 | `e8d33f8` | the span binding's loops and roots are found and classified on the form, under `--span-hoist` |
  | 16 | `499d544` | a counted reference to a container is read through before its span is taken |
  | 17 | `6bd9209` | an index that is a base stays on the container under the tree's span binding - a store through an element was lost, in the compiler's own `semInferLambdaParams` too; `stress/span-place` |
  | 18 | `4371935` | an index read that is a call's argument stays on the container too - a callee took a copy's address |
  | 19 | `a72cbd6` | an assignment's target stays on the container too - a `Str` element assigned a character literal did not compile |
  | 20 | `4c8c5b9` | the span binding's shape corpus is a stress case, `stress/span-shapes`: fifty loops, the golden the tree's emission |
  | 21 | `1460a4a` | the span binding is made on the form under `--span-hoist` - `ilSpanApply`; a `Str`'s span typed `Span<Char>`, the `Span` type not marked; `stress/span-join` pins a split header |

- **Under `--span-hoist` the form binds now.** `src/linear/SpanHoistIl.kt` runs in
  `emitBodyAt` before the for-walk, on the body as extracted: `ilSpanHoistBody` finds and
  weighs the loops, `ilSpanApply` rewrites. Under `--verify-il` what it adds is its own
  against the extraction's (the stage "the span binding"). `--diagnostics spanhoist` is the
  decision for each loop, `spandump` each unit as the pass reads it and, where it changed,
  as it leaves it. For a loop the proof accepts it makes:
  - a fresh local `_sm_span<n>` typed as the conversion answers - `Span<T>` for a `List<T>`
    or an `Array<T>`, `Span<Char>` for a `Str` - declared in the hoisted storage the body
    opens with, at the loop's line, never after a jump that may cross it;
  - the conversion before the header's label, over the root's kind: the slot for a pointer
    root, a value's address (`Addr`), a counted reference read through (`Deref`), in a
    flattened body the field of `self`;
  - each read taken - an element read whole in an expression - with its base replaced by the
    slot and its operator record by the span's `get`; the read's own base dropped where the
    extraction made a temporary of it for that read alone;
  - the header split where a jump from before the loop enters it (`ilSpanEnter`): the
    conversion after the label, a fresh label after it, the back edges retargeted;
  - the per-access conversion into a `_sm_base<n>` temporary for the fallback, and for a loop
    of a flattened body that suspends inside.
- **The tree's pass is the default path** until it is deleted: with the flag off the emission
  is what it was before the twenty-first commit, byte for byte - the 144 corpus cases that
  emit, the walk off and on; the other 73 both compilers refuse, with the same reports. The
  tree's decisions did not move (the baseline `hoist_base.txt`: its 213 cases have the same
  59 lines); the form's are the tree's as sets on 216 of the 217 cases.
- **Where the form differs from the tree, on record** (`for-walk.md`, "The reach, read to
  its rules", and the classifier's section's table of families):
  - a `Str`'s span is typed `Span<Char>`, not the tree's `StrView`: the read goes through
    the pointer, `(_sm_span.ptr[i])`, and no operator body is reached for it;
  - the `Span` type is not marked in the first collection: a program that only binds reaches
    no `Span` operator (`json`: nine functions fewer than its golden); the two rules of a
    prelude body's reach read the type as named for a machine on it (`spanMachineReached`,
    `cgSpanIndexed`), which keeps the span's iterator apart from a range's;
  - a flattened body binds a local where the tree's keeps a field of the state; a loop that
    suspends inside takes the conversion before each read. A field of the state is owed - the
    next piece's first commit;
  - the number is one counter in emission order (a machine's methods, the prelude's bodies,
    the program's), not the tree's, which counts every declaration; a loop that binds nothing
    spends one, as the tree's does (`groups` in `ilDeclGroups`);
  - one read the form keeps on the container that the tree takes: a read whose value feeds an
    element write of its own root (`c[i] = c[i] * 2`, a compound assignment's old value) -
    the same ops on the form as a write's target's own read;
  - the classifier's families, unchanged: `(*p)[i]` is weighed, a `val` the place promotion
    bound by reference is a pointer root, a read under a deref is bound or given the
    conversion where the tree refuses it.
- **The numbers.** The corpus is 217 cases, 53 with an emission golden. In the compiler's own
  emission under the flag the spans bound are 120 to the tree's 123, the reads through the
  pointer 151 to its 101, by the operator 2 to its 56, and the file 622 bytes less (137,458
  lines to 137,447). Its C++ is 129,119 lines. The self-transpile is at 3,889 ms at best and
  3,893 at median against the published compiler's 3,949 and 3,954 (the bootstrap before
  `40ef1db`), three runs each. Read against the goldens with the spans' numbers normalised
  (`cmpform.py`): over the 53, 5,722 functions to the tree's 5,733, 5,657 equal;
  `span-shapes` 208 each way, 199 equal - the nine are the six flattened bodies' (four
  tasks' `run`, two generators' `advance`), the fallback's and the two `Str` shapes'.
- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop. Under the flag with the walk the corpus passes (217/217), and on the
  seven cases probed (`build/probe13/w29`) the function count under both is the walk's on six
  and the flag's on `json`: 95, where the walk alone has 104 - the reach is the binding's
  rule, as it is without the walk. With the walk on, over the 140 corpus cases that emit:
  232,423 lines against 236,034 with it off - the ledger was not taken again for the last
  five commits.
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

## The next piece

Three commits, in this order. The first is owed by the twenty-first, the second is the
binding's second cut, the third is the plan's fourth line for this step.

**1. A flattened body's span a field of the state.**

*Where it stands.* In a flattened body - a task's `run`, a machine's method
(`impl_specs/async.md`, `yield.md`) - the root is a field of `self`. `ilSpanApply` reads it
into a temporary with no type (`GetField` or `FieldAddr` of `self`), which the emitter
spells as the field's own place, and binds a local where the loop does not suspend inside:
sound, because the method is entered at the loop only through the back edges. A loop that
suspends inside (`tasksSuspendAt`) takes the conversion before each read. The tree's binding
declares a `val` before the loop, and the lowering lifts it into a field of the state:
written before the header (`SetField`), read at each access through `FieldAddr`, and it
lives across a suspension. The state's fields are then the unbound program's on the form,
not the tree's: the six flattened shapes of `stress/span-shapes` (29 to 31, 41 to 43) are
six of the nine functions that differ from the golden.

*Why it is not one line.* The state class is the prototype pass's (`emitFunctions(true)`,
`src/codegen/CgEmitFn.kt`), written before any body is walked on the bodies pass - and
`emitBodyAt`, where the pass runs, is the body's. The walk met the same order for its
counter and took a planning stage: `planProgramBodies` (`src/codegen/CgReach.kt`) spells
every planned definition into a capture before the types are decided, the only walk over a
body before the class is written; what the walk needs of the class is recorded there
(`ilForWalkCounterFields` and `ilForWalkDeadFields`, keyed `<class>|<field>`,
`src/linear/ForWalkRewrite.kt`) and read where the class is written (`cgWalkedCounterField`,
`cgWalkedFieldDead`: a task's struct in `CgTask.kt`, a machine's class in `IlMachine.kt`);
after the plan the field is there exactly when it was recorded (`ilForRefusal`: find it or
refuse). The walk's counter is kept in the field the loop's machine went into, dead once
the walk has taken the machine. A span has no such field to take: in a loop that suspends
inside the machine is live, and a loop that does not suspend has none - so the span needs a
field of its own, and its type.

*What to make, on the walk's pattern:*

1. The planning stage runs under `--span-hoist` too, or the flag's pass has one of its own:
   `planProgramBodies` returns at once unless `ilForWalk()`. `planTakesDefinitionPath`
   already takes a task as `run()` with the factory and the accessor, and a generator as its
   factory with its machine run dry.
2. The pass records, per flattened body it binds, the class (`ilForWalkClassOf` of the
   symbol), the field's name and the span's *type* - the prototype pass cannot read it off
   the ops, so the record carries what it will write (`Span<T>`, `Span<Char>`).
3. The prototype pass writes the field where the class is written, as it writes the walk's
   counter; nothing else of the class moves.
4. `ilSpanApply` then makes, in a flattened body, what the tree's binding makes: a
   `SetField` before the header, a `FieldAddr` at each read, the base operand a `*Span<T>`
   - and a loop that suspends inside binds too, as the tree's does. After the plan the field
   is there or the body is refused back to today's shape: find it, or the local and the
   per-access conversion.
5. The emitter's spelling of a read whose base is a field's address. Today it is the
   operator's call (`get(simse_addressOf(...))`: found item 7's second half, "a slot, not a
   field's address"), which reaches the operator's body for it; or the emitter learns the
   field's own spelling (`self-><field>.ptr[i]`) in `IlEmit.kt` (`SetIndex`'s `spanDirect`)
   and `CgCall.kt` (`ExprIndex`), as it spells a slot's. Read the golden first: the tree's
   emission of shape 29 is what either comes to.
6. `--verify-il` must accept the operand's type, and its reach rules must find the field's
   type on the class: the stage "the span binding" will say.

*How it is read:* `stress/span-shapes` against its golden with `cmpform.py` - the six should
join the 199 - and the fallback's and the two `Str` shapes' stay as they are (the tree's
types a `Str`'s span `StrView`). Then `final28.sh` in full (below).

*The first move, before any build:* with `--span-hoist --diagnostics spandump` on
`stress/span-shapes` (shapes 29 and 42 through `ss_bisect.py`), read the two units as the
pass leaves them - where the `GetField` of `self` stands, what the loop's head and back edge
are - and write down which ops the field's version would replace. The order of the passes
above is read from the code, not from an emission; confirm it on one: a line of trace where
the class is written and where the body is.

**2. The places through the span, as its own commit.** On the form an element's address
through a span *can* be said - `IndexAddr t, _sm_span<n>, i` - and the classifier already
answers `bound` where the tree binds nothing (shapes 1 to 4, 8, 12, 14, 19, 22 to 24, 28,
44), since the place is addressable through the span. What stands in the way is the emitter:
`IlEmit.kt` builds `ExprDeref(ExprIndex(span, i))`, which the tree-level `expr` spells
through `simse_addressOf` only where the receiver's type node reads `Span<T>` - a slot is,
under the flag, even for a `Str`; a field's address is not - and `--verify-il` must accept
the operand's type. The golden then differs by rule for those shapes: recorded beside the
families of `for-walk.md`. An argument's read and a write stay on the container either way:
a copy is a copy, and a write through a span is the spelling that did not compile. Measured
over `span-shapes` and the goldens that hold a place, with the count of `IndexAddr`s on a
span base in the compiler's own emission.

**3. The twin goes** (the plan's fourth line): `hoistSpanAt` and what only it uses -
`semaSpanBinding`, `semaSpanRewrite`, `semaSpanBuffer`, `semaSpanCollectIndexRoots`,
`semaSpanPlaceContext`, `semaSpanImmobile`, `semaSpanHoistId`, the flag `--span-hoist` and
`semaSpanHoistIl` with it, `hoistSpanAt`'s call in `SemaCall.kt`; `spanConversion` stays if
the `for`'s promotion reads it, as `semaSpanArgument` does. With it:

- the form's pass becomes the only one, and what it makes is the default path: the emission
  moves for every program that binds, and every golden holding a `_sm_span` moves with it -
  the flag's emission against the goldens is already read (5,657 of 5,722 functions equal
  after normalising; the others are the first and the second commit's, and the cases that
  iterate). The goldens are regenerated at that commit, each read (`goldiff.py`,
  `cmpform.py`), never before: until it the emission goldens are off under the flag;
- the trace's `bound` where nothing is bound can go with the tree's numbering: the form's
  numbers are its own, and nothing compares them once the tree's pass is gone - or the
  number is not spent on a loop that binds nothing, the tree's last habit dropped;
- `--diagnostics spanhoist` and `spandump` stay as the pass's topics; `--diagnostics sema`
  loses its `hoistSpan` lines;
- the four families of `for-walk.md`'s classifier section become the form's rules, and the
  record says which of the two behaviours each keeps.

After the third: 105 loops are not of the walk's shape (a stepped range, a machine's own
iteration), and the contract keeps a real iterator's machine (`for-walk.md`); then the plan
is worked through but for the flip - the walk on by default, when the twin of the loop can
run the corpus on Linux (`ai/building.md`), measured on the new form and not assumed.

## How a step is worked here

The rule is the plan's, under "The order of work": read the step; take its first move - a
count, a probe, a reading - and write down what it answered before building anything; pin
what is wrong with a stress case whose expectation is by hand and which fails on the previous
compiler; make the change; run the loop; read every golden that moved; record the numbers
under the step; commit and push. One validated commit each.

What this tree adds to it:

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
- **A compiler under test** is built from main's: in the worktree,
  `cp ../simse/simse.exe ./simse.exe && ./build.bat --release`, then kept as
  `build/probe13/simse_<xy>.exe`. Run a compiler from the worktree's root - elsewhere it
  loses the prelude, and the loss reads like a compiler bug (the fifth item below).
  `iterate.js` rebuilds main's `simse.exe` from the merged sources: a comparison against
  "main's compiler" is against the commit main is at, so say which.
- **The full validation of one build**, alone on the machine: `final28.sh` for the binding
  on the form (about 17 minutes, `final28.txt`, ending `done`), `final18.sh` for the walk
  (about 20 minutes, `final18_<tag>.txt`), `final25.sh` to `final27.sh` for a change to the
  tree's span binding (about 12 minutes, `final2<n>.txt`). `final28.sh`, in its order: the
  build; the tree's decisions over the corpus against the baseline `hoist_base.txt` (they
  must not move) and the form's against the same; the two compilers on every corpus case
  with its own arguments, the walk off and the walk on; the flag's emission against every
  golden, function by function (`cmpform.py`); `span-shapes` alone; `bun tools/bootstrap.js`
  (three timings each; its third step says `stale` until the file is refreshed in main: by
  construction - its two outputs against each other is the fixed point that matters); the
  harness four times (the goldens, the walk with the verifier, the flag, the flag with the
  walk and the verifier); the self-compile under the verifier with each flag; a compiler
  built from its own span-bound emission (`bun build.js --cpp ... --exe ... --release`), the
  corpus under it twice, and both fixed points; the two traces on the compiler's own sources
  and what its emission makes of them.
- **What `final28.txt` says, and what it does not.** `cmp` of two missing outputs counts a
  difference: 73 cases are refused by both compilers (`diagnostic-*`, `test-*`,
  `lambda-infer-refuse`), so "identical 144, different 73" is all 217 the same. Its
  "fallback" count is always 0 - the pattern `hoistSpan ->` never matches, a root's name
  stands between - and its last line, a label after a conversion, counts every bound loop
  (the conversion stands before the header's label), not the split ones. For the traces use
  `tracecmp.py` and `hoistcmp29.py`.
- **Its parts:** `exp29.sh` (the compiler before a change, kept as
  `build/probe13/simse29_before.exe`, against the worktree's on every corpus case: the flag,
  the flag with the walk, the walk, neither), `tracecmp.py` (the tree's and the form's
  traces on the compiler's own sources, every kind of decision, out of `s28/off1.sema.txt`
  and `s28/span1.hoist.txt`), `hoistcmp29.py` (the same over the corpus, as sets per case,
  out of `hoist_new28.txt` and `hoist_form28.txt`), `cmpform.py <tree.cpp> <form.cpp>
  [--show]` (function by function, `_sm_span` and `_sm_base` numbers normalised per
  function; a line it calls `size` or `getTypeOf` may be the splitter's, text between two
  functions), `hoistset.sh <out> [compiler args]`, `ss_bisect.py <n> [<n> ...]`,
  `goldiff.py`, `all18.sh <absolute exe>`, `size16.sh ./relative/exe`, `ab18.sh`,
  `ab18off.sh`, `ab18on.sh`, `survey24.sh <exe>`, `survey25.sh`, `all19.sh`, `ab19.sh`,
  `procs.ps1`, `crlf.py <files>` (every source and document is CRLF; the editor writes
  LF), `cl1.mjs <dir>` (compile `<dir>/out.cpp` as the harness does, into `<dir>/out.exe`).
  Outputs kept to read: `g28/` (the flag's emission of every golden case), `s28/` (the
  self-compiles and `simse_span.exe`), `w29/` (seven cases emitted four ways, for function
  counts), `e10/` (the tenth item's program).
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
  published file after the refresh is main's `simse_out.cpp`: `cmp` the two before the
  bootstrap commit (it was one line longer than the records said once).
- **The records** are edited by a script per commit (`docs19.py` to `docs29.py` in
  `build/probe13/`: the section in `for-walk.md`, step 9's paragraph in the plan and its
  table, a bullet each in `capability-matrix.md` and `ai/status.md`). From `docs29.py` on
  what it writes is in text files beside it (`docs29_forwalk.txt`, `docs29_plan.txt`,
  `docs29_matrix.txt`, `docs29_status.txt`), and `docs29sync.py` reads them back off the
  records; `docs29b.py` is a correction after a second validation. Run one on scratch copies
  first - `DOCS_ROOT=<a tree with copies of the files>`, `dry29.sh` - and read its diff
  there; and check that a run on HEAD's copies (`head29/`, which `docs29sync.py` makes)
  writes the worktree's records byte for byte. Write a script whole with the editor: a
  script derived from another by a patch script kept the old commit's text in half its
  sections once, and a here-document halves its backslashes.
- **The records' wrap** (`reflow` in the scripts) keeps a code span and all that follows it
  at once as one word; from `docs29.py` it keeps a list's bullets together (before, it
  parted them with a blank line). An anchor for an edit is the record's line as an earlier
  script left it, not the text file's: print the paragraph's bytes (Python's `repr`) first.
  A paragraph of the plan runs to the next line that begins with `*` or `#` - there is no
  blank line between two - and an editor of one must stop there (`docs29b.py`'s `edit_run`).
- **Two agents beside a validation**: the machine is held by it, so what can run then is
  reading.
- **The machine has two speeds, and the cause was not found.** A self-transpile took 4.0 s,
  8.3 s and 6.2 s in one day. Three timed self-transpiles tell which state it is in:
  `prio.ps1 -Exe C:/code/simse/simse.exe -Out <file> -Priority Normal`.

## What cost time, and is easy to miss

- Never `git checkout -- <file>` a file with uncommitted work: a probe line is removed by an
  edit. Keep a copy of a file under edit in `build/probe13/` before a long experiment.
- **A source change after a validation is a new validation**, a dead line's removal too:
  the committed tree is the validated one, and the records take that run's timings and line
  counts.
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
- A user's `suspend fun` cannot share a name with a prelude extension function (`at`
  is one): the second found item.
- In a backtick string `@name` cannot directly follow `=`, and a `\n` in any string literal
  becomes a real newline in the emitted C++, which C++ rejects. Interpolation is the
  backtick string's alone: `"n: @n"` prints `@n`.
- `Dictionary.getPtr` is a pointer: `*(d.getPtr(k))`. An `Int` needs `.toString()` where a
  `Str` is the target - and an enum has none (the tenth item).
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
`4c8c5b9`, the tree's default path; the tenth on `1460a4a`.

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

7. *The emitter's span spelling reads a type node, not through an alias - and a slot, not a
   field's address.* A read through a `Str`'s bound span - typed `StrView`,
   `typealias StrView = Span<Char>` - is the operator call
   `get(simse_addressOf(_sm_span4), i)`, and a write through it was `set(&span, i, 'y')`, a
   template whose `T` the receiver and a character literal did not agree on: the generated
   C++ did not compile. `IlEmit.kt` (`SetIndex`'s `spanDirect`) and `CgCall.kt`
   (`ExprIndex`) both ask `xmlKind(type) == TypeGeneric && name == "Span"`. The nineteenth
   commit keeps writes on the container; the tree's read is still the call. Under the flag
   the form types a `Str`'s span `Span<Char>`, and its read goes through the pointer - the
   alias is out of the way there; the second half is what a flattened body's field of the
   state will meet.

8. *By the spec, an index on a span is the getter's value in a place's clothing.*
   `specs/functions.md`: `span[i].f = v` stores into a temporary and is lost, and
   `f(span[i])` with `p: *T` hands the callee a temporary's address - both compile. The place
   is `span.atPtr(i)`. Not a fault of the compiler; a trap in the rule, and the reason the
   tree's binding keeps every place on the container. A candidate for the spec's own list.

9. *The tree's trace says `bound` where nothing is bound,* and its numbering counts those
   loops. Deliberate, since the seventeenth commit, so that the form's classifier equals the
   trace; the form's first cut keeps the habit (`groups` in `ilDeclGroups`: bound, no read
   taken). The twin's deletion is where either can go.

10. *A `toString()` called on an enum value is not refused, and the generated C++ does not
    compile:* `error C2228: left of '.toString' must have class/struct/union`, then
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

Earlier found items, unchanged: `List.getPtr` transpiles though C++ has no such member;
the compiler's time is square in a body's nesting depth; a name that resolves to nothing is
silent; `stress/read-lines` hard-codes a work path.
