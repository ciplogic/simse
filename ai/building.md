# Building, running, testing

Toolchain: MSVC (arm64) + `cl.exe`, C++20, and the `bun` runtime for the harnesses. There is
no build system to configure: the compiler is Simse, the only hand-written C++ is the runtime
headers (`src/rtl/*.hpp`), the published bootstrap is generated C++ in the sibling
`simse_bootstrap` checkout, and everything else a program needs is generated into its own
translation unit from `_res.md` files — so a build is one `cl.exe` invocation over one file,
with nothing to link.

## The loop

One command after any change, with every step's output captured: a passing run prints one line
per step, and a failing one prints the failing step's whole output and stops there.

```sh
bun tools/iterate.js                # the loop: build + corpus + bootstrap check (~20 s)
bun tools/iterate.js --full         # the commit loop: release build + corpus (--verify-il) +
                                    # the corpus with --no-for-walk + refresh + the fixed point
bun tools/iterate.js --filter linq  # ... on a slice of the corpus
```

It builds the compiler, runs the whole corpus, and checks the published bootstrap. The **fast**
loop builds `--fast` (`/MD /O1`, no `/GL`; the emitted C++ does not depend on the optimizer) and
checks the published file with a single transpile, refreshing it when the emission moved.
`--full` is the commit loop: the release build, the corpus under `--verify-il` (the goldens
compared, and an op-level pass that broke a body's IL failing the case), the corpus once more
with the for-walk off (`--no-for-walk`: what each program does without it - the walk changes
the emission by design, so that pass compares no golden), the refresh, and the two-step fixed
point. The commands below are what it runs.

The same loop exists as a C# tool (`tools/iterate/`, .NET 8+) whose corpus runs through a pool
of Tasks, 16 cases at a time by default — the whole corpus in ~9 s where the sequential JS run
takes ~60 s, and none of bun's overlapping-spawn flakes (`uv_spawn EUNKNOWN`, the reason
stress.js runs one case at a time). `bun tools/iterate.js` **is** that twin when `dotnet` is on
the PATH: it forwards its argv to `dotnet run --project tools/iterate` and streams the output,
so the one command is the parallel loop everywhere dotnet exists (Linux included, where the
twin skips the build step and tests the compiler as built). `--js` — or having no dotnet —
runs the all-JS steps instead. The twin's own options pass through the front door
(`--jobs`, `--serial`, `--keep-going`, `--list`, `--update`), and it can be run or published
directly:

```sh
dotnet run --project tools/iterate -- --full   # the C# loop, same options as iterate.js
# or published once as a native binary (NativeAOT - no runtime startup):
dotnet publish tools/iterate -c Release -r win-arm64 -p:PublishAot=true
tools/iterate/bin/Release/net10.0/win-arm64/publish/simse-iterate.exe --full
```

## The commands

```sh
# build (from the repo root): src + modules -> ./simse_out.cpp -> ./simse.exe
./build.bat                              # debug (/MDd)
./build.bat --release                    # /O2 /Ob3 /DNDEBUG + /GL (LTCG at link)
./build.bat --release --no-lto           # skip whole-program optimization: quicker to build
./build.bat --fast                       # /O1, no /GL: the iterate loop's build
./build.bat --quiet                      # one summary line; cl output only on failure
./build.bat --release --pdb              # + /Zi /DEBUG (a .pdb in build/), for a profiler
./build.bat my_simse.exe                 # same, different executable name
./build.bat --cpp other.cpp --exe x.exe  # compile an existing amalgamation
./build.bat --help                       # all options (see build.js)

# the end-to-end corpus: one folder per program under stress/, each with its expected output;
# the harness transpiles, compiles and runs every one with the compiler under test
bun tools/stress.js                      # or ./stress.bat; the format is stress/README.md
bun tools/stress.js --list               # what the corpus contains
bun tools/stress.js --filter modules --jobs 4
bun tools/stress.js --simse ./other.exe  # test another compiler build
bun tools/stress.js --compiler-arg --no-for-walk --compiler-arg --verify-il --work-sub nowalk --no-emission-golden
                                    # the corpus with the for-walk off and the IL verifier on:
                                    # the commit loop's second pass (its own work directory)

# the published bootstrap: the same amalgamation, kept in the sibling `simse_bootstrap`
# checkout so the compiler can be built with a C++ compiler alone (docs/getting-started.md).
# Refresh it whenever emitted C++ moves (the file is generated, never hand-edited):
bun build.js --release --bootstrap               # also builds ./simse.exe
bun build.js --release --no-compile --bootstrap  # ... without recompiling

# does the fixed point hold? compile the bootstrap, transpile, compare the bytes
bun tools/bootstrap.js                   # add --debug / --fast for cheaper builds
bun tools/bootstrap.js --quick [--write]  # one transpile vs the file; --write refreshes it

# the compiler by hand (the compiler *is* the CLI; --prelude defaults to src/rtl, so run it
# from the repo root)
./simse.exe --root src --root modules -o simse_out.cpp   # the whole compiler; --root repeats
./simse.exe --root stress/strings/src -o strings.cpp
./simse.exe --root my/src --module modules/json -o out.cpp   # --module repeats
```

The two-step property is that the compiler built from the published bootstrap must reproduce
that file byte for byte — the check that catches emitted C++ which depends on which compiler
emitted it. When the change is visible in the emitted C++, refresh the published file and commit
it with the source.

**The compiler's stack.** The compiler walks a body's expressions and statements
recursively, in every pass, and its frames are wide: with the linker's default 1 MB it
died at about sixty nested `+` terms, or a hundred and twenty nested calls or `if`s - a
stack overflow (`0xC00000FD`), no diagnostic. It is linked with a 64 MB reserve
(`build.js`'s `/F67108864`, `tools/bootstrap.js` too, and in the command
`docs/getting-started.md` gives for a build by hand); on Linux the shell's limit stands
in (`ulimit -s`, `docs/building-on-linux.md`). `stress/deep-nesting` pins the depth:
three hundred operands in one sum, two hundred calls in calls, two hundred `if`s.

## Debug views (all print to stderr, C++ output unchanged)

`--diagnostics <topics>` is the one flag for tracing the compiler through its stages: a
comma-separated topic list - `driver`, `parse`, `gen`, `borrow`, `escape`, `sema`,
`async`, `il`, `walk`, `codegen`, `reach`, `time`, or `all` - prints per-stage lines on stderr.
`time` prints one line at the end, in milliseconds: the compile's stages (reading and
parsing, generators, the rewrites before the analysis, analysis, emission), the
emission's steps (collection, tables, types, statics, prototypes, initializers, bodies,
generators), a body's stages (the lowering from the syntax - timed under `extraction` - then
the IL's optimizer, concat fusion, reference promotion, pure-call reuse and spelling), and
what the body pass spends outside them. It is the way to time a compile-time change, since the whole
build's wall time moves by a few per cent between two layouts of the same source. The
`sema` topic names every rewrite (which `for` was span-converted, promoted,
place-promoted or refused and why); `borrow`/`escape` bridge to
what `--showBorrow`/`--showEscape` report; `il`
counts and dumps the lowered IL, and with its counts says why a typed temporary does not
fold - one line per reason, most of a program's slots under a handful (`not folded, <n>:
<reason>`), the reading a new fold rule is ranked by; `walk` prints, for every `for` a body
holds, the walk's decision read off the IL's ops - walked, another machine, or refused and by
which op (`impl_specs/for-walk.md`, "The walk on the form"); with the walk on - the default -
each walked loop is then rewritten, and one the rewrite keeps says why (`forWalk kept ...`);
`spanhoist` prints the span binding's decision for each loop of a body - the binding is
made on the form, read off the ops - in four shapes: `refuse <root>: <reason>`, `<root> ->
<conversion> bound <slot>`, the fallback's `<root> -> <conversion>` (a conversion before
each read), and `<root> -> <conversion> nothing taken` (the proof accepts the root and
every read of it in the loop stays on the container: nothing is bound, no slot numbered);
`licm` prints, for every instruction of a candidate kind inside a loop, where it stands - the
header block (a candidate; the last round's lines are the settled reasons), the body's straight
run (`straight`: every trip, what a peeled first trip could take), the rest of the body - and
why the loop-invariant motion does not take it (`src/linear/LicmIl.kt`), the reading a new rule
is ranked by, as the `il` topic's `not folded` lines are the fold's; `spandump` each unit as the pass reads it, before the fusion, the promotion and the reuse,
and again as it leaves the pass where it changed; a task's body is read once more, before
its class is written, for a span its state keeps across a suspension, and that reading
dumps nothing (`impl_specs/for-walk.md`, "The span binding on the form"). `codegen`
follows the emitter's sections. `reach` prints what the reach off the held units decided
(`codegen/IlReach.kt`), sorted: the names and the types the first reach settled on, and the
names again where the generators read them - the view to reach for when a prelude body is in
the file that nothing calls, or missing that something does. `--showBorrow`/`--showEscape`
stay the standalone per-decision views.
Trace text is built only when the topic is on (`diagOn` guards) - the flag-off path pays
nothing.

```sh
./simse.exe --root src --root modules -o a.cpp --showLinearRepresentation 2> il.txt   # the IL of every body
./simse.exe --root my/src -o a.cpp --diagnostics sema,il 2> diag.txt                 # per-stage trace: sema,
                                                                                      # il, codegen, all
./simse.exe --root examples/async/src --module modules/io --showAsync   # suspension coloring
./simse.exe --root src --root modules -o a.cpp --showBorrow 2> borrow.txt             # per-candidate borrow decisions (prelude first)
./simse.exe --root src --root modules -o a.cpp --showEscape 2> escape.txt             # per-name escape-parameter kinds (held units; unreached prelude declarations read Unknown)
./simse.exe --root stress/concat-pieces/src -o fused.cpp              # the concat fusion (always on; it has no off)
./simse.exe --root my/src -o a.cpp --no-check-types                  # the assignability check off
                                                                      # (TypeCheck.kt; on by default)
./simse.exe --root my/src -o a.cpp --verify-il                        # after every op-level pass, the
                                                                      # body's unwritten reads against the
                                                                      # form's own: one a pass added fails
./simse.exe --root my/src -o a.cpp --diagnostics walk                   # the for-walk: each loop it proves rewritten,
                                                                    # each decision a line (on by default;
                                                                    # --no-for-walk turns it off)
./simse.exe --root my/src -o a.cpp --diagnostics spanhoist          # the span binding's decisions: each
                                                                      # loop it accepts reads one span bound
                                                                      # before it
./simse.exe --root src --root modules -o unborrowed.cpp --no-borrow                    # the auto-borrow rewrite off (params and for)
./simse.exe --root src --root modules -o noescape.cpp --no-escape                      # the escape-parameter analysis off (promotion's call rules)
./simse.exe --root my/src -o nolicm.cpp --no-licm                   # the loop-invariant motion off (src/linear/LicmIl.kt);
                                                                    # --no-licm-calls and --no-licm-reads turn one stage off
./simse.exe --root my/src -o a.cpp --diagnostics licm               # the motion's refusals: each candidate-kind op in a
                                                                    # loop, its place and the reason it does not move
./simse.exe --root stress/when-strings/src -o when.cpp                  # the when-over-strings lowering
./simse.exe --root src --root modules -o prof.cpp --profile                            # RAII timers + call tree (simse_profile.txt)
```

## Troubleshooting

- **If `simse.exe` is running, linking it again fails with `LNK1168`** — kill it first.
- An **interrupted** build is worse than a running one: `cl` writes the executable where it is
  asked to, so a build killed mid-link leaves a truncated `simse.exe`, and the next build fails
  with `bun: unknown error:` (or `Exec format error`) because the transpiler is not a program.
  The way back is the published bootstrap:
  `./build.bat --release --cpp ../simse_bootstrap/builds/simse_bootstrap.cpp --exe simse.exe`.
- A compiler change the *running* compiler cannot apply to its own sources is the **two-build
  rule** (`ai/contributing.md`).
- **A case that may hang** (a pass that never settles, a program that loops forever): the harness
  has no timeout of its own, so run it under the wrapper,
  `bun tools/run-timeout.mjs 120 -- bun tools/stress.js --filter <case>`, which kills the whole
  process tree when the time is up and exits `124`.
- The same bootstrap builds with GCC 12+ / Clang 15+ on Linux (`docs/building-on-linux.md`);
  the harness scripts drive `cl.exe`.

## Repository layout

- `src/` — the compiler, all Simse: `lex/`, `parser/`, `sema/`, `linear/`, `codegen/`,
  `compiler/` (the source generators), `profiling/`, `resources/`,
  `common/`, and `src/rtl/` (the prelude `.kt` files, the hand-written headers, and `_res.md`,
  which holds the runtime's generated C++).
- `modules/` — the reusable modules (`json`, `compiler`, `xml`, `io`, `linq`, `glob`, `http`,
  `jsonnode`, `streams`, `process`, `unsafe`, `gzip`, `zip`, `math`), one directory per module with its
  `_res.md`; the compiler's
  own build scans them with `--root modules`, so their `generators/` sources are compiled in.
- `bin/` — the `smt` toolset: `bin/smt.exe` (built) and its home `bin/smt-tool/` (`src/main.kt`
  plus the checked-in amalgamation `smt_src.cpp`). The compiler builds at the repository root
  (`simse.exe`), not here. `dx.bat` is the alias that runs it; `init`, `build`, `run`, `check`
  and `clean` are implemented, `install` is a stub (`ai/dx.md` has the why).
- `specs/` — the normative language specification. `impl_specs/` — per-subsystem design and
  the change log (`capability-matrix.md`).
- `stress/` — the end-to-end corpus (`stress/README.md`). `examples/` — the runnable examples.
- `tools/` — the JavaScript harness: `iterate.js` (the loop), `stress.js` (the corpus),
  `bootstrap.js` (the fixed point), `vscheck.mjs` (the VS project check), `msvc.mjs` (the
  MSVC toolchain they share, also used by `build.js`), `run-timeout.mjs` (a command under a
  wall-clock timeout), `roots.mjs` (`build.js`'s module
  discovery) and `bootstrap-path.mjs` (the sibling checkout's path). The `smt`
  toolset is not part of this harness: it is a Simse program under `bin/smt-tool/`, built and
  run by `smt.bat`, and its `build`/`run` commands drive the native toolchain themselves
  (`simse.exe` + `cl`, through the `process` module) with no script runtime.
- `docs/` — the published documentation (tour, how-it-works, state-of-the-field).

## Profiling

`bun build.js --release --profile` builds an instrumented compiler (or pass `--profile` on the
CLI to any program): every emitted body carries an RAII timer and the program writes its call
tree - one line per exact stack, inclusive totals and call counts - on exit (`--profile-file`,
default `simse_profile.txt`; `--profile-nanos`). With the flag off the emitted file is
byte-identical. `impl_specs/profiling.md` has the format; `build.bat --release --pdb` feeds the
VS sampling profiler instead.
