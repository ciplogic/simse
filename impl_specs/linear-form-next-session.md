# The linear form: the plan for the next session

Written 2026-12-20, at the end of the session that landed step 9's twenty-second commit - a
task's span across a suspension a field of its state, under `--span-hoist` - for the session
that continues the work. The design, the decisions and every commit's record are in
`linear-form-plan.md`; the walk's own record, and the span binding's on the form, are in
`for-walk.md`. This file says where the work stands, what to do next and how. It is replaced
when its work is in.

Read this file first, then step 9 of `linear-form-plan.md` (its twenty-two commit paragraphs
are the record of what is described below), then the last three sections of `for-walk.md` ("The
span binding on the form: the classifier, traced", "The span binding is made on the form" and
"A task's span across a suspension is a field of its state"), then `ai/contributing.md` for the
rules.

## Where the work stands

- The last commit that changes the compiler is `b578459`; `main` and `origin/main` are those
  with this file's own commit on top. The published bootstrap is `e3c1759` (129,776 lines),
  byte for byte main's `simse_out.cpp`. The full loop is green there, run before this file
  was written: `bun tools/iterate.js --full` - 218/218 with the goldens, 218/218 with
  `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is twenty-two commits in:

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
  | 22 | `b578459` | a task's span across a suspension is a field of its state - the task's emitter reads the body before the class is written (`ilSpanReadTask`); a loop that does not suspend keeps a local; `stress/span-task` |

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
  - the per-access conversion into a `_sm_base<n>` temporary for the fallback;
  - a loop of a task that suspends inside keeps the span in a field of the task's state,
    `_sm_span_<root>_<line>`: written before the header, read through the field at each
    access. A loop that does not suspend keeps a local, a generator's included.
- **How the field comes to be there.** The task's class is the prototype pass's and its type
  is registered on the body pass, each before the body is walked. The task's emitter
  (`emitTask`, `src/codegen/CgTask.kt`) reads the body once, before either
  (`ilSpanReadTask`): on the prototype pass with the walk off, in the for-walk's planning
  stage with it on - the two that come before `ilForWalkPlanned`. The pass runs in a reading
  mode (`ilSpanReading`): it records the field each suspending loop needs
  (`ilSpanStateFields`, keyed by the class, the method, the loop's line and the root), spends
  no number, leaves no trace and rewrites nothing; the body pass, over the same ops, decides
  the same and makes the field's version. The emitter appends the fields to the lowering's
  (`taskSpanFields`), so the struct carries them and the registered type names them. A body
  pass keeps a span in a field only of a class that was read - a machine's method and a
  lambda's take the local.
- **The tree's pass is the default path** until it is deleted: with the flag off the emission
  is what it was before the twenty-second commit, byte for byte - the 145 corpus cases that
  emit, the walk off and on; the other 73 both compilers refuse, with the same reports. The
  tree's decisions did not move over the 213 cases of the baseline `hoist_base.txt` (the same
  59 lines; the baseline predates `span-place`, `span-join`, `span-reference`, `span-shapes`
  and `span-task`). The tree's against the form's, both as the last validation took them,
  are the same sets on 217 of the 218 cases.
- **Where the form differs from the tree, on record** (`for-walk.md`, "The reach, read to
  its rules", and the classifier's section's table of families):
  - a `Str`'s span is typed `Span<Char>`, not the tree's `StrView`: the read goes through
    the pointer, `(_sm_span.ptr[i])`, and no operator body is reached for it;
  - the `Span` type is not marked in the first collection: a program that only binds reaches
    no `Span` operator (`json`: nine functions fewer than its golden); the two rules of a
    prelude body's reach read the type as named for a machine on it (`spanMachineReached`,
    `cgSpanIndexed`), which keeps the span's iterator apart from a range's;
  - a loop that does not suspend binds a local where the tree's keeps a field of the state -
    in every flattened body, a machine's method's and a lambda's too, by the lowering's
    habit. Under the flag a loop of a task that suspends inside keeps a field
    (`_sm_span_<root>_<line>`; the tree's is `_sm_f<n>`), and its read goes through the
    field's own pointer, not the operator's call. A machine's method never suspends inside
    a loop and a lambda's state has no field to add: those keep a local, sound, because the
    method is entered at the loop only through the back edges;
  - the number is one counter in emission order (a machine's methods, the prelude's bodies,
    the program's), not the tree's, which counts every declaration; a loop that binds nothing
    spends one, as the tree's does (`groups` in `ilDeclGroups`);
  - one read the form keeps on the container that the tree takes: a read whose value feeds an
    element write of its own root (`c[i] = c[i] * 2`, a compound assignment's old value) -
    the same ops on the form as a write's target's own read;
  - the classifier's families, unchanged: `(*p)[i]` is weighed, a `val` the place promotion
    bound by reference is a pointer root, a read under a deref is bound or given the
    conversion where the tree refuses it - four loops of `span-shapes` (lines 114, 125, 292
    and 337), the one case whose decisions differ.
- **The numbers.** The corpus is 218 cases, 53 with an emission golden. In the compiler's own
  emission under the flag the spans bound are 304 to the tree's 304 (299 the same decisions),
  the reads through the pointer 153 to its 103, by the operator 2 to its 56, and the file
  1,984 bytes less (138,800 lines to 138,117). Its C++ is 129,776 lines, 4.42 MB. The
  self-transpile is at 3,942 ms at best and 3,949 at median against the published compiler's
  3,983 and 4,013 (the bootstrap before `e3c1759`), three runs each. The compiler's own
  sources keep no span across a suspension: no field of theirs stands in its emission. Read
  against the goldens with the spans' numbers normalised (`cmpform.py`): over the 53, 5,722
  functions to the tree's 5,733, 5,657 equal; `span-shapes` 208 each way, 199 equal - the
  nine are the six flattened bodies' (four tasks' `run`, two generators' `advance`), the
  fallback's and the two `Str` shapes'. Of the four tasks, the two that suspend inside their
  loops (31, 42) are the golden's but for the field's name, the order of the temporaries'
  declarations and the read's spelling; the other two (30, 41) keep a local. Under the flag,
  the compiler before the twenty-second commit against the one after: three cases moved over
  the corpus - `span-shapes`, `task-condition` and `span-task`.
- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop. Under the flag with the walk the corpus passes (218/218), and on the
  seven cases probed (`build/probe13/w29`) the function count under both is the walk's on six
  and the flag's on `json`: 95, where the walk alone has 104 - the reach is the binding's
  rule, as it is without the walk. With the walk on, over the 140 corpus cases that emit:
  232,423 lines against 236,034 with it off - the ledger was not taken again for the last
  six commits.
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

Two commits, in this order: the binding's second cut, then the plan's fourth line for this
step. (The first of the three the last file set out - a flattened body's span a field of the
state - is the twenty-second commit: a task's, where the loop suspends inside.)

**1. The places through the span, as its own commit.** On the form an element's address
through a span *can* be said - `IndexAddr t, _sm_span<n>, i` - and the classifier already
answers `bound` where the tree binds nothing (shapes 1 to 4, 8, 12, 14, 19, 22 to 24, 28,
44), since the place is addressable through the span. What stands in the way is the emitter:
`IlEmit.kt` builds `ExprDeref(ExprIndex(span, i))`, which the tree-level `expr` spells
through `simse_addressOf` only where the receiver's type node reads `Span<T>` - a slot is,
under the flag, even for a `Str`; a field's address is not - and `--verify-il` must accept
the operand's type. With the field of the state in a loop that suspends inside, the base of
such a place is the field's, as each read's is now (`GetField` of `self`): either the emitter
spells that too, or the pass reads the field into a temporary first, as it does for a read.
The golden then differs by rule for those shapes: recorded beside the families of
`for-walk.md`. An argument's read and a write stay on the container either way: a copy is a
copy, and a write through a span is the spelling that did not compile. Measured over
`span-shapes` and the goldens that hold a place, with the count of `IndexAddr`s on a span
base in the compiler's own emission.

*The first move, before any build:* count them. With `--span-hoist --diagnostics spanhoist`
and `--diagnostics spandump` on `stress/span-shapes` (one shape at a time through
`ss_bisect.py`), find each `IndexAddr` whose base is the slot as the pass leaves the unit,
and say for each what `IlEmit.kt` makes of it and what the emitted C++ spells: the shapes
above compiled under the flag are the measure. Then read `IlEmit.kt`'s `IndexAddr`,
`CgCall.kt`'s `ExprIndex` and the `ExprDeref` over it, before the change is designed.

**2. The twin goes** (the plan's fourth line): `hoistSpanAt` and what only it uses -
`semaSpanBinding`, `semaSpanRewrite`, `semaSpanBuffer`, `semaSpanCollectIndexRoots`,
`semaSpanPlaceContext`, `semaSpanImmobile`, `semaSpanHoistId`, the flag `--span-hoist` and
`semaSpanHoistIl` with it, `hoistSpanAt`'s call in `SemaCall.kt`; `spanConversion` stays if
the `for`'s promotion reads it, as `semaSpanArgument` does. The gates `semaSpanHoistIl()`
goes with - `emitBodyAt`'s, `emitTask`'s (`ilSpanReadTask`, `taskSpanFields`) - and the
  flag's passage in `ai/building.md`. With it:

- the form's pass becomes the only one, and what it makes is the default path: the emission
  moves for every program that binds, and every golden holding a `_sm_span` moves with it -
  the flag's emission against the goldens is already read (5,657 of 5,722 functions equal
  after normalising; the others are the flattened bodies', the `Str` shapes' and the cases
  that iterate). The goldens are regenerated at that commit, each read (`goldiff.py`,
  `cmpform.py`), never before: until it the emission goldens are off under the flag;
- the trace's `bound` where nothing is bound can go with the tree's numbering: the form's
  numbers are its own, and nothing compares them once the tree's pass is gone - or the
  number is not spent on a loop that binds nothing, the tree's last habit dropped;
- `--diagnostics spanhoist` and `spandump` stay as the pass's topics; `--diagnostics sema`
  loses its `hoistSpan` lines;
- the four families of `for-walk.md`'s classifier section become the form's rules, and the
  record says which of the two behaviours each keeps.

After it: 105 loops are not of the walk's shape (a stepped range, a machine's own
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
  `iterate.js` prints one line a step and keeps no log: capture it
  (`... | grep -v "^PASS" > <file>`) when its lines are to be quoted.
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
  `lambda-infer-refuse`), so "identical 145, different 73" is all 218 the same. Its
  "fallback" count is always 0 - the pattern `hoistSpan ->` never matches, a root's name
  stands between - and its last line, a label after a conversion, counts every bound loop
  (the conversion stands before the header's label), not the split ones. Its first section
  compares with `hoist_base.txt`, which has 213 cases and predates five: its `MOVED` lines
  are the newer cases' lines, not a move, and its "as sets" line sets the form against that
  old baseline too. For the tree against the form, both as the run took them, compare
  `hoist_new28.txt` with `hoist_form28.txt` (`hoistcmp29.py` with its two names changed);
  for the traces on the compiler's own sources, `tracecmp.py`.
- **Its parts:** `exp30.sh` (the compiler before a change, kept as
  `build/probe13/simse22_before.exe` - the one at `1460a4a` - against the worktree's on every
  corpus case: the flag, the flag with the walk, the walk, neither), `tracecmp.py` (the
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
  emitted four ways, for function counts), `e30/` (`span-task` emitted by both compilers
  under the flag), `e10/` (the tenth item's program).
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
- **The records** are edited by a script per commit (`docs19.py` to `docs30.py` in
  `build/probe13/`: the section in `for-walk.md`, step 9's paragraph in the plan and its
  table, a bullet each in `capability-matrix.md` and `ai/status.md`). From `docs29.py` on
  what it writes is in text files beside it (`docs30_forwalk.txt`, `docs30_plan.txt`,
  `docs30_matrix.txt`, `docs30_status.txt`); `docs29.py`, `docs29b.py` (a correction after a
  second validation) and `docs29sync.py` (which reads the `docs29_*` texts back off the
  records, into `head29/`) are the twenty-first commit's. Run one on scratch copies first -
  `DOCS_ROOT=<a tree with copies of the files>`, `dry30.sh` - and read its diff there
  (`dry30.txt`): the copies are the previous commit's records, so what it writes is what
  will be committed. Write a script whole with the editor: a script derived from another by
  a patch script kept the old commit's text in half its sections once, and a here-document
  halves its backslashes.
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
- **A record's numbers are read again from this run's outputs, each one, before they are
  written.** A figure carried over from the last commit's text is the last corpus': "the 144
  cases that emit" was 145 once `span-task` was in, and two of the plan's were the
  twenty-first commit's. An example's spelling is taken from the emission at hand, not from
  memory: one was a probe's, of a line that is in no committed source.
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
  binding, since with the flag on the tree pass answers nothing. The reading before a task's
  class is written dumps nothing: the body pass reads the same ops, and dumps those.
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
   alias is out of the way there. The field of the state (the twenty-second commit) does not
   meet the second half either: the form reads the field into a temporary with no type
   before each read, which the emitter folds, so the read's receiver is the member and the
   spelling the pointer's. The emitter's rule is as it was, and a field's address is what
   the places through the span may meet.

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
