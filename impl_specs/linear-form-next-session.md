# The linear form: the plan for the next session

Written 2026-12-20, at the end of the session that landed step 9's twenty-fourth and
twenty-fifth commits and the driver's refusal of an unknown option, for the session that
continues the work. The design, the decisions and every commit's record are in
`linear-form-plan.md`; the walk's own record, and the span binding's on the form, are in
`for-walk.md`. This file says where the work stands, what to do next and how. It is replaced
when its work is in.

Read this file first, then step 9 of `linear-form-plan.md` (its twenty-five commit
paragraphs are the record of what is described below), then the last six sections of
`for-walk.md` ("The span binding on the form: the classifier, traced", "The span binding is
made on the form", "A task's span across a suspension is a field of its state", "A place
goes through the span", "The tree's pass is deleted: the binding is the form's alone" and
"A loop that takes nothing is not bound"), then `ai/contributing.md` for the rules.

## Where the work stands

- The last commit that changes the compiler is `f02c204`; `main` and `origin/main` are those
  with this file's own commit on top. The published bootstrap is `218f20c` (128,678 lines),
  byte for byte the new compiler's own emission (main's `simse_out.cpp` after the loop is the
  compiler before's emission of the same sources: the refresh is a second transpile, by the
  new compiler). The full loop is green there, run before this file was written:
  `bun tools/iterate.js --full` - 218/218 with the goldens, 218/218 with
  `--for-walk --verify-il`, the fixed point holding.
- Steps 0 to 8 and 10 to 14 of the plan are in. Step 9 - `SpanOf`, and the proofs on the
  form - is twenty-five commits in:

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
  | 23 | `8921393` | a place goes through the span - `ilSpanReadTaken` takes an `IndexAddr`; a loop that holds only places binds; `stress/span-task`'s fourth shape, a place through the field |
  | 24 | `9fe250a` | the tree's pass is deleted - `hoistSpanAt`, its proof and `--span-hoist` are gone; the binding on the form is the default path |
  | 25 | `36b60ca` | a loop that takes nothing is not bound - the reads are found first; such a root is traced `nothing taken` and spends no number |

- **The form binds, for every compile.** `src/linear/SpanHoistIl.kt` runs in `emitBodyAt`
  before the for-walk, on the body as extracted: `ilSpanHoistBody` finds and weighs the loops,
  `ilSpanApply` rewrites. Under `--verify-il` what it adds is its own against the
  extraction's (the stage "the span binding"). `--diagnostics spanhoist` is the decision for
  each loop, `spandump` each unit as the pass reads it and, where it changed, as it leaves
  it; `--no-borrow` turns it off with the rest of the rewrites. A decided root of which the
  loop holds no read the rewrite takes is traced `nothing taken` and numbered not at all.
  For a loop the proof accepts, where it takes a read, it makes:
  - a fresh local `_sm_span<n>` typed as the conversion answers - `Span<T>` for a `List<T>`
    or an `Array<T>`, `Span<Char>` for a `Str` - declared in the hoisted storage the body
    opens with, at the loop's line, never after a jump that may cross it;
  - the conversion before the header's label, over the root's kind: the slot for a pointer
    root, a value's address (`Addr`), a counted reference read through (`Deref`), in a
    flattened body the field of `self`;
  - each read and each place taken - an element read whole in an expression, an element's
    address - with its base replaced by the slot and its operator record by the span's `get`;
    the op's own base dropped where the extraction made a temporary of it for that op alone;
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
- **The default path is the form's.** With the tree's pass deleted the emission is what the
  flag's was at the twenty-third commit, byte for byte: the 218 corpus cases, plain and with
  the walk and the verifier (`exp32.sh`, P and W: identical 218, different 0). No flag is
  left: `--span-hoist` is refused by name, as any option the driver does not know is since
  `f02c204` (the eleventh item below, closed). Thirteen goldens were rewritten for the
  deletion and read (`goldiff32.py`, `goldiff32.txt`); five were renumbered at the
  twenty-fifth commit, each line in a slot's number.
- **What the form's binding does, against what the tree's did, on record** (`for-walk.md`,
  "The reach, read to its rules", and the classifier's section's table of families). The
  tree's pass is deleted; these are the differences that stood to its end, with the reason
  for each:
  - a `Str`'s span is typed `Span<Char>`, not the tree's `StrView`: the read goes through
    the pointer, `(_sm_span.ptr[i])`, and no operator body is reached for it;
  - the `Span` type is not marked in the first collection: a program that only binds reaches
    no `Span` operator (`json`: nine functions fewer than its golden had, and its golden has
    them fewer now); the two rules of a prelude body's reach read the type as named for a
    machine on it (`spanMachineReached`, `cgSpanIndexed`), which keeps the span's iterator
    apart from a range's;
  - a place goes through the span where the tree's kept it on the container: by the spec an
    index on a span is the getter's value, so the tree's spelling, the operator's call, had
    no place to give; the emitter spells a span's index through its pointer, an lvalue, and
    the form's place is `simse_addressOf((_sm_span.ptr[i]))`. The classifier's refusals
    stand - a read dereferenced or stored through, a promoted field's address - and an
    argument's read and every write stay on the container, as the tree's kept them. In the
    compiler's own sources five decisions differ for it: three loops in `ilVerifyFindings`
    and `ilSpanInsert` whose every op on the root is a place an inner loop holds - the inner
    binding takes it, and the outer is left with the compiler's own name for the span,
    refused as a template's, where the tree's trace answered bound and its emission made
    nothing - `nothing taken` since the twenty-fifth commit (the ninth item below);
  - a loop that does not suspend binds a local where the tree's kept a field of the state -
    in every flattened body, a machine's method's and a lambda's too, by the lowering's
    habit. A loop of a task that suspends inside keeps a field (`_sm_span_<root>_<line>`;
    the tree's was `_sm_f<n>`), and its read goes through the field's own pointer, not the
    operator's call. A machine's method never suspends inside a loop and a lambda's state has
    no field to add: those keep a local, sound, because the method is entered at the loop
    only through the back edges;
  - the number is one counter in emission order (a machine's methods, the prelude's bodies,
    the program's), not the tree's, which counted every declaration and numbered a root
    that took nothing: such a root is traced `nothing taken` and numbered not at all since
    the twenty-fifth commit;
  - one read the form keeps on the container that the tree took: a read whose value feeds an
    element write of its own root (`c[i] = c[i] * 2`, a compound assignment's old value) -
    the same ops on the form as a write's target's own read;
  - the classifier's families, unchanged: `(*p)[i]` is weighed, a `val` the place promotion
    bound by reference is a pointer root, a read under a deref is bound or given the
    conversion where the tree refused it - four loops of `span-shapes` (lines 114, 125, 292
    and 337), the one case whose decisions differed while the two were compared.
- **The numbers.** The corpus is 219 cases, 53 with an emission golden;
  `diagnostic-unknown-option` is the new one, refused by design. The compiler's own C++ is
  128,678 lines, 4.39 MB, by its own roots (`tools/roots.mjs`) - the driver's own `main` the
  longer since `f02c204`; at the twenty-fifth commit 128,660 lines, 147 bytes under the
  compiler before's emission of the same sources. In its own emission with every module a
  root - the readings' basis, `--root src --root modules`, 136,987 lines at the twenty-fifth
  commit - there are 166 conversions into a slot, 81 places through the span (56 through a
  slot, 25 through the fallback's temporary), 154 reads through the pointer, no field of a
  state; its trace answers bound 167 times and nothing taken 151, refused 434, the fallback
  47 - at the twenty-fourth commit it answered bound 299 times for 165 slots. Over the
  corpus's 145 cases that emit the trace answers bound 120 times and nothing taken 147
  (refused 376, the fallback 15): 111 conversions into a slot, 41 places through a span,
  nine fields of a state, 240,635 lines. The self-transpile is at parity at each of the
  machine's three speeds: 11,541 ms at best and 11,564 at median against the published
  compiler's 11,520 and 11,747 at its slow speed (the twenty-fifth commit), 5,982 against
  6,059 at its middle (`f02c204`), 4,282 against 4,378 at its fast (the twenty-fourth). The
  goldens are the form's: 13 were rewritten at the twenty-fourth commit and read, five
  renumbered at the twenty-fifth, 152 lines, each in a `_sm_span`'s number (`goldiff32.txt`,
  its lines of no kind).
- The walk is still off by default: `--for-walk` turns it on. The flip waits for the Linux
  twin of the loop. With the walk the corpus passes (219/219) and refuses no case that the
  walk off emits: 145 both ways, 74 neither. The ledger and what follows were taken at the
  twenty-fourth commit, with the compiler then (`ledger33.sh`, `ledger33.txt`): over the 145
  cases that emit, 238,062 lines and 15,507 function definitions with the walk on, against
  240,635 and 15,676 with it off - 36 cases move, all smaller but `yieldable-receiver`
  (2,157 to 2,163 lines). The compiler's own emission by its own roots was 128,621 lines
  with the walk off and 129,340 with it on. Its transpile was timed both ways only at the
  machine's slow speed, an hour after the run above (12.2 to 14.1 s a run: `time33.mjs`),
  where the walk's cost is within the noise: it is to be taken again at the fast speed.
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

The plan's step 9 is worked through but for the flip: the binding is the form's alone, no
flag is left, and the tree's pass is deleted with its last habit. Nothing is owed to the
binding itself. What is left, in the order to take it:

**The flip: the walk on by default**, when the corpus has run with the walk on, by the twin
on Linux (`ai/building.md`), measured on the new form and not assumed. That run has not been
made: with the walk on the corpus passes under cl.exe alone, this machine's one compiler
(on Linux GCC 12+ and Clang 15+ build the bootstrap, `docs/building-on-linux.md`), and no
WSL is installed here (`wsl.exe -l` says so; installing it is the owner's call, not a
session's). Measured on Windows: with the walk on the corpus passes (218/218, the verifier
on), refuses no case the walk off emits, and makes the corpus's emission 1.1 per cent
shorter (the ledger above); not known is the walk's cost in transpile time at the machine's
fast speed, and everything on Linux.

On the machine that has it: clone both repositories, build by `docs/building-on-linux.md`
(the twin there skips the build step and tests the compiler as built), and take the three
readings with no change to the sources. The corpus with the walk forced on:
`bun tools/stress.js --compiler-arg --for-walk --compiler-arg --verify-il
--no-emission-golden --work-sub walk` (`ai/building.md`; the twin's front door takes its own
options - `--jobs`, `--serial`, `--keep-going`, `--list`, `--update` - not the compiler's).
The transpile timed both ways as `tools/bootstrap.js` times it (a script after
`build/probe13/time33.mjs`, which imports `tools/roots.mjs`). The fixed point with the walk
on: a compiler built from the walk's own emission (`bun build.js --cpp <emission> --exe
<exe> --release`) transpiling, with `--for-walk`, to the same bytes. If all hold, the flip is
a commit of its own: the default and an option to turn the walk off in the driver
(`src/compiler/Driver.kt`, its usage line), `ai/building.md` where it says `--for-walk`
(five places), every golden whose case moves under the walk (36 cases emit differently
today; each copied from the harness's output after its case passes and read, `goldiff.py` to
classify), the records, the bootstrap refresh.

Nothing is left of the step but the flip. The ninth item below was closed at the
twenty-fifth commit, and the eleventh at `f02c204`: the driver refuses an option it does not
know by name, `stress/diagnostic-unknown-option` pins it, and the corpus is 219 cases since.

**After the flip:** 105 loops are not of the walk's shape (a stepped range, a machine's own
iteration), and the contract keeps a real iterator's machine (`for-walk.md`) - each a plan
of its own if one is wanted. With it the plan's last step is in
(`linear-form-plan.md`, "The order of work").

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
- **The full validation of one build**, alone on the machine: `final32.sh` for the default
  path as landed (about a quarter of an hour, `final32.txt`, ending `done`). In its order:
  the build; the compiler before (`simse24_before.exe`, main's at `914950c`, under
  `--span-hoist`) against this one on every corpus case with its own arguments (`exp32.sh`,
  P plain, W with the walk and the verifier); the harness with the goldens; the harness with
  the walk and the verifier; the self-compile under the verifier, the walk off and on;
  `bun tools/bootstrap.js` (three timings each, by the compiler's own roots); the sizes;
  the corpus's emission counted over the cases that emit. `final28.sh` (17 minutes) and the
  tools that compare two passes - `cmpform.py`, `hoistcmp29.py`, `tracecmp.py`,
  `places31.py` - are of the time when there were two passes and a flag: kept for what they
  measured, with nothing left to compare. `final18.sh` is the walk's own.
- **A change to the pass itself** is validated by `final34.sh` (about 40 minutes at the
  machine's slow speed, `final34.txt`, ending `done`): the build, twice; the corpus's
  emission against the landed compiler's (`build/probe13/l33/off/`) with the slots' numbers
  set aside - every case that emitted before must be byte-identical so, and with the numbers
  a count of the renumbered; the trace against the emission (`take34.py <trace> <emission>
  [show]`: the four shapes counted, and the numbers bound of which no slot stands in the
  emission), on the compiler's own sources and summed over the corpus; the harness twice;
  the self-compile under the verifier; the fixed point by the compiler's own roots, the walk
  off and on, with a compiler built from the emission; `bootstrap.js`; the sizes.
- **What `final32.txt` says, and what it does not.** Its `simse_out.cpp` line is the
  emission of the tree by the *previous* compiler: `build.js` transpiles with the
  `simse.exe` that is in the tree and compiles the result, so one build never shows the new
  compiler's own emission. That is `bootstrap.js`'
  `build/release/bootstrap/simse_working_out.cpp`, and the compiler before's is
  `simse_boot_out.cpp` beside it - both by the compiler's own roots, `tools/roots.mjs`: `src`
  and twelve module trees, `minui` not among them. A self-compile written `--root src
  --root modules` takes every module and is 8,327 lines the longer (136,948 to 128,621 at
  the twenty-fourth commit): the readings' figures for "the compiler's own emission" are on
  that basis. The fixed point is `cmp` of `simse_working_out.cpp` against the `simse_out.cpp`
  the compiler was compiled from, or a compiler built from its own emission transpiling to
  the same bytes. Its line "the published file is stale" is by construction until the refresh.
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
- **Its parts:** `exp32.sh` (main's compiler at `914950c` - kept as
  `build/probe13/simse24_before.exe`, under `--span-hoist` - against the worktree's on every
  corpus case with its own arguments, plain and with the walk and the verifier; it writes
  `exp33.txt`; `exp31.sh` was the twenty-third commit's, `simse23_before.exe` the compiler
  at `b578459`, and writes `exp32.txt`; `exp30.sh` writes `exp31.txt`),
  `ledger33.sh` (the corpus emitted with the walk off and on into `l33/`, the ledger summed
  into `ledger33.txt`), `time33.mjs <runs>` (the compiler's own transpile timed as
  `bootstrap.js` times it, by `tools/roots.mjs`'s roots, the walk off and on),
  `goldiff32.py <work-sub> [-v|-o]` (every golden against the harness's output, function by
  function, the changed lines classified - a read through a span's pointer, through the
  operator, a place through a span, a conversion, a state's field - and a line of no kind
  printed in full: `goldiff32.txt` the 13 that changed, `goldiff32o.txt` all 53),
  `del32.py` (the deletion of the twenty-fourth commit; the three files as they were are in
  `pre32/`), `take34.py <trace> <emission> [show]` (what the trace says against what the
  emission made of it: the four shapes counted, the numbers bound with no slot in the
  emission listed),
  `places31.py <spandump text> <spanhoist trace> [-v]` (the places that stand in loops which
  decided to bind their root, with the op that reads each: the dump of
  `--diagnostics spandump` against the trace of `--diagnostics spanhoist`, two
  runs - one `--diagnostics` a run keeps the last of), `tracecmp.py` (the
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
  emitted four ways, for function counts), `p31/` (the dumps and emissions of the
  twenty-third commit's reading, `gb/` in it the goldens as the compiler before it emitted
  them), `e30/` (`span-task` emitted by both compilers under the flag), `e10/` (the tenth
  item's program), `s32/` (the twenty-fourth commit's self-compiles, every module a root),
  `l33/` (the corpus emitted with the walk off and on, for the ledger), `e33/` (the corpus
  emitted by both compilers for the twenty-fourth commit's comparison), `s33/` and `s34/`
  (the traces and self-compiles of the two readings), `v34/` (the corpus emitted and traced
  for the twenty-fifth commit's validation).
- All of these are untracked, in the worktree's ignored `build/probe13/`, with its paths
  written into them. Nothing there is recovered once cleaned.
- Never two validations at once: they write the same files. Stopping a background command
  does not stop its scripts - ask `procs.ps1`, and wait for `done`. Nothing heavy while the
  timings are taken.
- **A change in a module's source** (`modules/**`) is read by every compiler from the tree
  it runs in: two compilers run from one tree compare nothing. `all19.sh` and `ab19.sh`
  keep each in its own.
- **The bootstrap's lines** are the new compiler's own emission: the worktree's
  `simse_out.cpp` after `./build.bat --release` *twice* (the first transpiles with the
  compiler that was there), or `build/release/bootstrap/simse_working_out.cpp`; the
  megabytes are decimal (`stat -c %s`, divided by a million). The published file after the
  refresh is that emission. Main's `simse_out.cpp` equals it only where the emission rules
  did not move at the commit: at the twenty-fourth and the twenty-fifth they did (main's is
  the compiler before's) and `cmp` against main's would have said no where nothing was
  wrong. `cmp` the refreshed file against the worktree's validated emission, and read
  `iterate`'s `bootstrap - fixed point holds` line.
- **The records** are edited by a script per commit (`docs19.py` to `docs34.py` in
  `build/probe13/`: the section in `for-walk.md`, step 9's paragraph in the plan and its
  table, a bullet each in `capability-matrix.md` and `ai/status.md`). From `docs29.py` on
  what it writes is in text files beside it (`docs33_forwalk.txt`, `docs33_plan.txt`,
  `docs33_matrix.txt`, `docs33_status.txt`); `docs30.py` is the twenty-second commit's,
  `docs31.py` the twenty-third's, `docs32.py` the twenty-fourth's, `docs33.py` the
  twenty-fifth's, and `docs29.py`, `docs29b.py` (a correction after a second validation) and
  `docs29sync.py` the twenty-first's; `docs34.py` is the driver's refusal's - a bullet in
  the matrix and the status, the plan's two rows, and no section in `for-walk.md`, the fix
  being no step's. A text file's paragraphs are written each on one line and the script
  wraps them (`reflow`), so a mark's value cannot leave a short line behind. Run one on
  scratch copies first - `DOCS_ROOT=<a tree with copies of the files>`, `dry36.sh` - and
  read its diff there (`dry36.txt`): the copies are the previous commit's records, so what
  it writes is what will be committed. Write a script whole with the editor: a script
  derived from another by a patch script kept the old commit's text in half its sections
  once, and a here-document halves its backslashes.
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
- **The machine has two speeds, and the cause was not found** (three by this day's
  readings). A self-transpile took 4.0 s, 8.3 s and 6.2 s in one day, and 4.3 s, 6.0 s and
  14.8 s in another, from the twenty-fourth commit's run to the driver's fix's. Three timed
  self-transpiles tell which state it is in: `prio.ps1 -Exe C:/code/simse/simse.exe -Out
  <file> -Priority Normal`.

## What cost time, and is easy to miss

- Never `git checkout -- <file>` a file with uncommitted work: a probe line is removed by an
  edit. Keep a copy of a file under edit in `build/probe13/` before a long experiment.
- **A source change after a validation is a new validation**, a dead line's removal too:
  the committed tree is the validated one, and the records take that run's timings and line
  counts.
- **The compiler's own roots are not `src` and `modules`.** `tools/roots.mjs` names `src`
  and twelve module trees; the one root `modules` adds `minui` and its 273 functions, 8,327
  lines at the twenty-fourth commit. An hour went at that commit to a size that did not add
  up - `simse_out.cpp` at 128,621 lines and the self-compile at 136,948 - before the
  difference was found to be the roots, not the compiler.
- **A failed loop is read before it is run again.** On a commit that changes no source the
  corpus failed once in the twin (`objects`, the twelfth item below). The twin's artifacts
  stay in `stress/.work/<case>/` until its next run - `out.cpp` to `cmp` with the golden,
  `prog.exe` to run directly, a few dozen times - and said in a minute that the compiler
  was not in it.
- **A failed assertion stops its script, not the shell lines after it.** `docs32.py` was
  applied to the tree with a sentence still to fix, because the command on the next line
  ran on. The four records had no other change there, so restoring them from the commit was
  safe; chain with `&&`, and read a dry run's `Traceback` before the next line runs.
- **Figures are taken at the end.** "614 lines fewer" and two files' line counts were
  counted before the last edits; the commit's are 627, and 1,699 to 1,238 and 2,446 to
  2,298 (`git diff --shortstat -- src`, `wc -l`). A mark's value ends where the text's
  sentence does, never past it: `@TIMES@.` came out with two periods, twice.
- **A record's numbers are read again from this run's outputs, each one, before they are
  written.** A figure carried over from the last commit's text is the last corpus': "the 144
  cases that emit" was 145 once `span-task` was in, and two of the plan's were the
  twenty-first commit's. An example's spelling is taken from the emission at hand, not from
  memory: one was a probe's, of a line that is in no committed source.
- **A script derived from another with `sed` is read before it runs.** `exp31.sh` came out
  of `exp30.sh` with its output paths renamed; its `mkdir` line matched none of the patterns,
  the output directory was never made, neither compiler could write, and every case read as
  moved - 218 of 218, four ways.
- **A stress case's line numbers are part of what it pins.** A field of the state carries
  its loop's line in its name (`_sm_span_rows_67`), and two lines added to the case's header
  comment moved it from 65: an example in a record is grepped from the final emission, after
  the last edit to the case.
- **A place in a loop nested in another.** The inner binding takes it, and the outer is left
  with the compiler's own name for the span, refused as a template's - five decisions of the
  compiler's own sources at the twenty-third commit, in `ilVerifyFindings` and
  `ilSpanInsert`, where the tree's trace answers bound for the outer and its emission makes
  nothing.
- **The machine's slower speed shows in a run's timings**, both compilers alike (4.9 s
  against 3.9 s for the same sources, 5.1 against 4.0 for the published one): the record
  says so, and the standing is read against the other compiler of the same run.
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
  them, so the dump's op numbers are not theirs: `--diagnostics spandump` is the pass's own
  view. (While the flag existed, only the dump with it off showed the tree's binding, since
  with it on the tree pass answered nothing.) The reading before a task's class is written
  dumps nothing: the body pass reads the same ops, and dumps those. before a task's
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
`4c8c5b9`, the tree's default path; the tenth on `1460a4a`; the eleventh on `9fe250a`,
closed at `f02c204`; the twelfth in the twin, on `12d8adf`'s tree.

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
   commit kept writes on the container; the tree's read was the call. The form types a
   `Str`'s span `Span<Char>`, and its read goes through the pointer - the alias is out of
   the way there, and with the tree's pass deleted nothing spells the call. The field of the
   state of the state (the twenty-second commit) does not
   meet the second half either: the form reads the field into a temporary with no type
   before each read, which the emitter folds, so the read's receiver is the member and the
   spelling the pointer's. The places through the span (the twenty-third commit) meet it the
   same way: a place's base is a slot, or the field read into a temporary with no type
   before the place, as a read's is. The emitter's rule is as it was.

8. *By the spec, an index on a span is the getter's value in a place's clothing.*
   `specs/functions.md`: `span[i].f = v` stores into a temporary and is lost, and
   `f(span[i])` with `p: *T` hands the callee a temporary's address - both compile. The place
   is `span.atPtr(i)`. Not a fault of the compiler; a trap in the rule, and the reason the
   tree's binding kept every place on the container, to its end. A candidate for the spec's
   own list. The form's binding takes a place through the span (the twenty-third commit): it
   spells the pointer itself, and the language's `span[i]` is not what it writes.

9. *The trace said `bound` where nothing was bound,* and the numbering counted those loops:
   a root the proof accepted of which the loop held no read the rewrite takes - every read
   an argument a call took by value, an element write, or a value that fed one. The habit
   was the tree's (deliberate, since the seventeenth commit, so that the form's classifier
   equalled the trace): on the compiler's own sources at the twenty-fourth commit 134 of the
   299 `bound` lines named a slot the emission never made. Closed at the twenty-fifth: the
   reads are found first, and such a root is traced `nothing taken` and numbered not at all
   (`impl_specs/for-walk.md`, "A loop that takes nothing is not bound").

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

11. *An option the driver does not know was taken for a source.* Any argument that began
    with a dash and was not an option (`--span-hoist` once the flag was deleted, `--zzz`,
    `-q`, a lone dash) was a file to transpile, and the compile failed inside it:
    `--span-hoist:1:1: error: expected 'package' declaration`. Found when the deleted flag
    was tried once more, on `9fe250a`. Closed at `f02c204`: the driver refuses it by name -
    `simse: unknown option '<it>' (try --help)`, exit 2, before a source is read - and
    `stress/diagnostic-unknown-option` pins it.

12. *The twin's run of a case once lost its program's output.* `bun tools/iterate.js --full`
    on `12d8adf`'s tree - the compiler of `36b60ca`, which had passed the corpus four times
    that evening - stopped at `FAIL objects (stdout differs; line 1 expected "10", actual
    "")`: the exit code was right and the stdout empty. The twin's own `out.cpp` equalled
    the golden, and its own `prog.exe`, run directly, printed the expected 458 bytes 30
    times of 30; the program has no thread, clock, file or input in it, and its emitted
    `main` cannot swallow a fault (a crash would be a nonzero exit). The machine was at its
    slow speed then (a self-transpile of 14.8 s), with 16 cases at a time. The next loop was
    green, in both of its corpus runs; the cause was not found. The output was lost between
    the program and the twin's capture (`RunProcess`: a redirected pipe read to its end),
    not made wrong. Once in the nine corpus runs of the twin from the twenty-fourth commit's
    landing on, and not since. Not fixed: a retry in the twin would hide a program that is
    wrong once in a while.

Earlier found items, unchanged: `List.getPtr` transpiles though C++ has no such member;
the compiler's time is square in a body's nesting depth; a name that resolves to nothing is
silent; `stress/read-lines` hard-codes a work path.
