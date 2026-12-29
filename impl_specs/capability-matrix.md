# Capability matrix: the change log

Status: living document - one section per change to the compiler, recording what moved,
what it cost, and how it was verified. The current state of the language is `ai/language.md`
(use) and `ai/status.md` (implemented/deferred) with `README.md` and `specs/`; per-subsystem
design is the neighbouring `impl_specs/*.md`; this file is the record of how it got there.

The per-component feature matrices and the port order that opened this file are gone: they
described a port that finished (the compiler is self-hosting) and had drifted out of date
with it - they still listed the deleted `native` keyword and `switch`, a checked
`fromInt`, `cursor.hpp`, and `when` as missing. The log below is the feature-level record
they were standing in for.

## Update log

- Initial matrix created while starting the scanner self-transpile (T11). The
  scanner row is the live status; update it as differential results come in.
- **Scanner self-transpile succeeded.** `simse_transpile src/lex/Scanner.kt`
  emits `Scanner.kt.cpp` (about 500 lines); it compiles against the RTL and,
  driven by `tests/scanner_simse_main.cpp`, produces a token dump **byte-identical**
  to the hand-written scanner over every `tests/fixtures/*.kt`. The diff is run
  by the default build (`scanner_diff`). The fixes that made this possible are the
  seven generic items above (import resolution, enum access, static generic calls,
  `&T`/`*T` auto-deref, receiver-typed method resolution, `Str.append`/
  `Int.toString`, and `&List<T>()`), plus a default constructor on emitted data
  classes so `Res<T>::err` can hold a payload, and a non-deduced value parameter
  on `simse_list_append` so literal arguments convert.
- **`common`/`StrView` are ported in effect**: their declarations are merged into
  the scanner through `import src.common` and emitted as part of the same
  translation unit, and the differential run exercises their methods (`at`,
  `startsWith`, `slice`, `toString`).
- **Skeleton-parser self-transpile succeeded.** `simse_transpile
  src/skelparser/SkeletonParser.kt` emits `SkeletonParser.kt.cpp`; it
  compiles against the RTL (with `Scanner.kt` and `common` merged through
  `import src.lex`), and the `skel_diff` step shows the generated
  `parseSkeleton` produces a tree dump byte-identical to the C++ implementation
  over every fixture (1508 lines). `src/main.kt` was repaired and is now a
  runnable e2e program (`main_program`).
- **T14 (language features) and T15 (XmlNode carrier) done.** Added `switch`,
  `null` lowering, the `Str`/`Char`/numeric library, `min`/`max`, and enum
  conversions; the prelude is now a *set* (`src/rtl/{rtl,xml}.kt`). The AST
  converts to `XmlNode` (`ast::toXmlNode`, `.astxml` goldens), and the
  `emit_xmlnode` e2e program builds the same tree in Simse and prints it
  byte-identically to the C++ dump for `xml_probe.kt`. The scanner and
  skeleton-parser differentials still pass.
- **T16 (Cursor), T17 (Str library), T18 (lambdas) done.** `Cursor<T>` is the
  iteration idiom (`while (c.hasValue()) { ... c = c.next() }`); the prelude set
  gained `src/rtl/Cursor.kt` and the `simse_cursorOf` helper, and prelude
  data-class methods now lower to C++ member calls. `Str` gained `charAt`,
  `trim`, `split`, `toUpper`, `toLower`, `isEmpty`, `indexOf`, `lastIndexOf`.
  Lambdas lower to by-value-capturing C++ lambdas assignable to
  `Func<Ret(Params)>`. New e2e programs `emit_cursor`, `emit_str`, and
  `emit_lambda` all transpile, compile, run, and stdout-diff clean; `for`/
  range-for remains deferred (`Cursor<T>` is the replacement); the C++ compiler's
  own loops are not yet refactored to `Cursor`.
- **Parser self-transpile succeeded (T19).** `simse_transpile
  src/parser/Parser.kt` emits `Parser.kt.cpp` (with `Scanner.kt` and
  `common` merged through `import src.lex`); it compiles against the RTL and
  the `parser_diff` step shows the generated `parseModule` produces an XmlNode
  tree **byte-identical** to `ast::toXmlNode` over all 33 fixtures (1908 lines),
  and the reference matches the 19 `tests/golden/*.astxml.expected` goldens. The
  port needed no new compiler/RTL features: the T14-T18 surface (switch, Cursor,
  Str library, lambdas, XmlNode/PList handles) was sufficient. No mirror had to
  change.
- **Dictionary/List surface added (T20).** `src/rtl/dictops.hpp` implements
  `simse_dictionaryOf` plus `simse_dict_{get,has,insert,remove,size,keys,values,
  clear}`, `simse_list_contains`, and `simse_list_sort`; the prelude
  (`src/rtl/rtl.kt`) declares them as `native("simse_dict_*")` extensions.
  Codegen learned to lower a generic *native* call to its symbol with type
  arguments (`dictionaryOf<Str, Int>()` -> `simse_dictionaryOf<Str, Int>()`). A
  new e2e program `emit_dict` exercises all of it and stdout-diffs clean.
- **Sema self-transpile succeeded (T21).** `simse_transpile
  src/sema/Sema.kt` emits `Sema.kt.cpp` (with the parser, scanner, and
  common merged through `import src.parser`); it compiles against the RTL and
  the `sema_diff` step shows the generated `analyze` produces diagnostics
  **byte-identical** to `sema::analyze` over every fixture (39 lines, 35
  fixtures), with the reference matching the `.sema.expected` goldens. The port
  added only emitted XmlNode accessor helpers; no new compiler/RTL features were
  needed. A negative fixture (`sema_extension_arity.kt`) pins the prelude
  merge on both sides. No mirror had to change.
- **XmlNode accessors shared (T22).** The accessors moved from `Sema.kt` into
  `src/common/xmlutil.kt` (emitted, non-prelude); the real-source check now
  merges the RTL prelude for non-prelude mirrors so a helper module that uses
  prelude types resolves without an import. `sema_diff` stayed byte-identical.
- **Codegen self-transpile succeeded (T22).** `simse_transpile
  src/codegen/Codegen.kt` emits `Codegen.kt.cpp` (4789 lines; the parser,
  scanner, sema, and common/xmlutil merged through `import src.sema`); it
  compiles against the RTL and the `codegen_diff` step shows the generated
  `emitProgram` produces C++ **byte-identical** to `codegen::emitProgram` over
  every fixture, with the reference matching all 21 `.cpp.expected` goldens. No
  new compiler/RTL features were needed (one source-level note: chained string
  literals do not fold to `Str`, so the preamble is built with a `Str` variable).
- **Stage-1 self-host succeeded (T23).** The compiler source set is rooted at
  `src/compiler/Driver.kt` (a port of `TranspileMain.cpp` +
  `parseFileWithImports`); the C++ `simse_transpile` emits `compiler_stage1.cpp`
  (187048 bytes, covering the scanner, parser, sema, codegen, common/xmlutil,
  skeleton-parser mirror, and driver), it compiles into `simse_stage1`, and running
  `simse_stage1` over the same source set reproduces `compiler_stage1.cpp`
  **byte-for-byte** (the `stage1_check` fixed point). It also reproduces the C++
  output for a real fixture. Added the filesystem/IO prelude natives (`src/rtl/fs.kt`,
  `src/rtl/fs.hpp`, `src/native/Native.cpp`) and one generic transpiler fix:
  the argv form of `main` (`fun main(args: List<Str>): Int` ->
  `int main(int argc, char** argv)` with the list built from argv), implemented
  identically in both emitters. All five differentials and every e2e program stay
  green.
- **`simse` is now the directory compiler (T24).** The `simse` executable
  (`src/main.cpp`) compiles a folder into one amalgamated `.cpp` in the current
  folder: `simse [<dir>] [-o <out.cpp>] [--prelude <p>] [--root <d>]`. The
  parse -> sema -> codegen -> write pipeline moved into a shared
  `compiler::transpile` (`src/Compiler.{h,cpp}`), so `simse_transpile` and
  `simse` agree; `simse_transpile`'s CLI is unchanged (verified by the stage-1
  fixed point). A new additive `parser::collectImportSet` returns the ordered,
  de-duplicated set of participating files, so a scanned directory is compiled
  with each file emitted exactly once. Prelude files found by the scan are
  dropped by canonical path.
- **Modules and packages (T25).** A module is a directory and a package is a
  namespace. Every file declares exactly one `package a.b.c` as its first
  declaration (`package` is reserved); a missing package is a positioned parse
  error, and the `Module` XmlNode always carries the `package` attribute. A
  compilation is the project module root (the `simse` positional directory, or
  `--root`) plus each repeatable `--module-root`, scanned recursively; every
  `.kt` found participates, and `simse_transpile` also includes its explicit
  inputs. `import a.b.c` only makes package `a.b.c` visible unqualified and never
  adds files, so the directory-based `parser::ImportLoader` /
  `parseFileWithImports` / `collectImportSet` are gone. Sema is compilation-wide
  (`analyze(List<Input>)` in C++, `analyze(List<SemaInput>)` in Simse): it groups
  declarations by package, reports duplicate top-level names within a package
  (across files), reports an import of a package no scanned file declares, and
  builds each file's unqualified scope from its own package, its imports, and the
  implicit `rtl` prelude. `simse src` (and `simse .` from inside `src/`)
  now resolves imports identically regardless of the working directory. All five
  differentials stay byte-identical (goldens regenerated for the added package
  line and attribute) and the stage-1 fixed point still holds. Fully-qualified
  names are deferred (see `specs/modules.md` and the T25 task notes).
- **Port complete; the compiler self-hosts (fixed point).** Every compiler
  component has a `.kt` mirror, all five differentials and every e2e program
  stay byte-identical, and the stage-1 compiler reproduces its own C++ output
  byte-for-byte. The T1-T24 task files under `impl_specs/tasks/` were pruned once
  their work was verified; this matrix and git history retain the detail, and
  `impl_specs/tasks/25-modules-and-packages.md` carries the outstanding work.
- **Data classes emit as aggregates with `_make_<Name>` factories.** The emitter
  no longer writes per-class constructors (`C() = default;` and
  `C(fields...) : ...`); `struct C` is a plain aggregate and construction is
  routed through a generated `_make_C(fields...)` factory that brace-initializes
  it. Call sites (`C(args...)`, `C<T>(args...)`) lower to the factory in both
  rings; prelude data classes (RTL types with hand-written constructors) are
  unaffected. The aggregate is still default-constructible where C++ needs it
  (e.g. the payload of a failed `Res<T>`), so the earlier default constructor is
  no longer required. Goldens regenerated; all five differentials and the
  stage-1 fixed point hold.
- **Two-step bootstrap naming fixed.** The `simse` directory compiler and
  `simse_transpile` (C++ and the transpiled `Driver.kt`) default to
  `simse_out.cpp` when `-o` is omitted. `stage1_check` now makes the two-step
  flow explicit: `stage1/gen/simse_out.cpp` (C++ transpiler) is kept as
  `stage1/gen/simse_out1.cpp`, which is compiled into `simse_stage1`; running it
  writes `stage1/run/simse_out.cpp`, compared **byte-for-byte** (no `--ignore-eol`)
  with `simse_out1.cpp`. The `emit_lang` fixture check is byte-exact too. The
  compilation order is now canonical (kept files sorted by normalized path; scan
  results use generic `/` separators), so `--root src` and
  `simse_transpile src/compiler/Driver.kt` over the same file set emit
  identical C++. Stray `src.cpp` verification outputs were removed.
- **The sample `src/main.kt` and its hand-written CLI `src/main.cpp`
  were deleted.** `main.kt` was the second `main` in a `simse src`
  amalgamation, so the whole tree could not be compiled; `main.cpp` was the
  directory-compiler CLI, superseded by `simse_transpile`. `src` now scans to
  exactly one program (the `Driver.kt` compiler), and
  `simse_transpile --root src` (output `simse_out.cpp`, compiled by
  `build.bat`) is the whole-compiler command. The `simse` target and the
  `main_program` e2e case were removed with them.
- **Raw-pointer (`*T`) read-only parameters replace by-value lists.** `*value`
  now lowers to `&value` (address of an lvalue, no copy) in both rings, so the
  language's raw-pointer form is usable from Simse code. The mirrors' obvious
  read-only list parameters were migrated: `cgJoin`, `joinNames`, `unifyType`,
  `semaUnifyReceiver`, `xmlIsTypeParam`, `appendTypeParams`, `genericTypeExpr`;
  their call sites pass `*local` / `*field`. Parameters whose call sites all pass
  temporaries (`emitStmts`, `typeArgsString`, `templateClause`'s fresh lists) were
  deliberately left alone: those arguments are move-initialized, so there is no
  copy to remove — same for `binaryBindingPower(op: Str)`
  (`this.peek(...).text` is an xvalue, i.e. a move). All five differentials, the
  goldens, and the two-step bootstrap stay green; transpiling the compiler showed
  no measurable wall-clock change (~340 ms either way), since the removed copies
  were small lists.
- **XmlNode is passed by raw pointer through the read-only mirrors.** `*value`
  now lowers to `&name` / `simse_addressOf(expr)` (`rtl/types.hpp`), so a
  temporary can be addressed for the duration of the call (the earlier form
  emitted `&prvalue` and did not compile). Migrated to `*XmlNode`: the `common`
  accessors (`xmlAttr`, `xmlKind`, `xmlIsEmpty`, `xmlChild`/`xmlChildren`,
  `xmlCount`, `xmlHasChild`, `xmlLine`/`xmlColumn`, `xmlTypeParamNames`,
  `xmlDecls`, `xmlLambdaParams`, ...; ~590 call sites) and the codegen emitter's
  node parameters (`expr`, `exprInner`, `lambda`, `inferType`, `type`, `kindOf`,
  `pointee`, `unifyType`, `emitStmt`, `emitDataClass`, `emitEnum`, ...; 37
  functions, 205 call-site arguments). Six value contexts keep value semantics
  with `copy(...)` (`CgFn` construction, the emitter's `selfType`, and the
  `current`/`actualPtr`/`renamed` locals). Measured on `--root src` (release):
  **~340 ms before, ~234 ms with the accessors migrated, ~229 ms with the
  emitter too** — the emitter parameters add no measurable win at this size, so
  the remaining cost is elsewhere (scanner/parser and the linear attribute
  scans). All five differentials, the goldens, and the two-step bootstrap hold.
- **The remaining by-value node parameters are gone.** Same treatment for the
  mirror's other stages: codegen (`typeArgsString`, `emitStmts`), parser
  (`attach`, `container`, `appendTypeParams`), driver (`driverAppendNamed`,
  `driverAppendDecls`), and sema (18 functions: `resolveType`, `analyzeDecl`,
  `analyzeFunction`, `analyzeStmt`, `analyzeExpr`, `exprType`, `declareValue`,
  `checkCallArity`, ...). The dead `genericType(name, List<XmlNode>)` wrapper was
  deleted in favour of `genericTypeExpr(name, *List<XmlNode>)`. Value contexts
  keep a copy with `copy(...)`: `attach`'s renamed child, `declareValue`'s
  `ValueBinding`, and the three `append*` symbol tables. `tools/xmlnode-migrate.mjs`
  grew `List<XmlNode>` support, CRLF-tolerant brace matching, and no longer strips
  the address-of star in `*param[i]` / `*param.field` (only a bare `*param`).
  The regenerated amalgamation has **zero** by-value `XmlNode` / `List<XmlNode>`
  parameters. Measured on `--root src` (release, hand-written transpiler):
  ~36 ms warm (~88 ms cold); the earlier ~229 ms figure could not be reproduced
  on this machine — the number to profile is the generated compiler
  (`simse.exe` from `simse_out.cpp`), which is what `simse.sln` builds.
- **Control flow is lowered to labels and gotos before emission (T26).** A new
  post-sema pass (`src/linear/Linear.{h,cpp}` and the `linear` package in
  `src/linear/Linear.kt`, `impl_specs/linear-lowering.md`) rewrites every
  function/method/lambda body into `Stmt.Label`, `Stmt.Goto`, `Stmt.IfTrue`,
  `Stmt.IfFalse` and `Stmt.Block`; the emitters no longer have If/While/Switch/
  `Stmt.Block` only when the region declares a variable at its own level (a C++
  jump may not bypass an initialization still in scope), so most bodies splice
  flat; a second pass (`src/linear/Simplify.{h,cpp}` / `Simplify.kt`,
  `linear::simplifyBody`) then prunes the linear form to a fixed point: jumps to
  the next statement, the `ifTrue (c) goto A; goto B; A:` -> `ifFalse (c) goto B:`
  fold, dead statements after a `goto`/`return`, and labels nothing targets.
  `switch` keeps source-order fallthrough and hoists its subject into an untyped
  `VarDecl` (evaluated once, as a C++ `switch` subject would be); `for` is not a
  language feature yet, and the pass is where a future `for` -> `while`
  desugaring belongs. Labels are `L1..Ln` per body. The two rings agree by
  construction and the differentials prove it; the compiler's own amalgamation
  now contains no structured control flow from Simse sources (the only `while`
  left is the emitter's hand-written argv loop for `main`). Cost, release on
  `--root src`, interleaved runs: self-hosted compiler ~+5% (the machine
  throttled mid-session, so the ratio is the comparable number), amalgamation
  5368 -> 9445 lines before the simplification pass and 7265 after it, `cl.exe`
  compile time ~+2.5%, and the hand-written transpiler stays at ~36 ms. Nine
  `.cpp` goldens were regenerated; all e2e programs, the five differentials and
  the two-step bootstrap stay green.
- **`List<T>` is backed by the inline `SmallVector` by default (T27).**
  `SmallVector<T, N>` is no longer a layout shell: it implements the
  std::vector-compatible surface the compiler uses, with the documented
  `_len`/`_cap`/union layout, explicit element lifetimes and 4 inline slots
  (`src/rtl/containers.hpp`). `List<T>` is `SmallVector<T, 4>` unless
  `SIMSE_LIST_STD_VECTOR` is defined (CMake option of the same name;
  `build.bat --define SIMSE_LIST_STD_VECTOR`); `build.js` mirrors the CMake cache
  so an amalgamation always matches the RTL libraries it links against. Both
  configurations build and pass the full suite (60 tests, e2e, five
  differentials, two-step bootstrap); `tools/smallvector_stress.cpp` covers the
  inline/heap transitions under AddressSanitizer. Cost: `sizeof(XmlNode)` grows
  72 -> 312 bytes (four inline `Attribute`s), while the self-hosted compiler is
  ~2% faster on `--root src` (278 ms vs 283 ms median, interleaved) because
  most nodes avoid a heap allocation for their attributes. `tests/
  skel_simse_main.cpp` had to use `List<Token>` instead of `std::vector<Token>`
  for the parseSkeleton boundary. `specs/containers.md` now states the same
  thing: `List<T>` *is* `SmallVector<4, T>` (the two were kept apart during the
  bootstrap only because `SmallVector` was still an unimplemented shell), so the
  only remaining divergence is the optional `SIMSE_LIST_STD_VECTOR` mode and the
  reversed template parameters.
- **4-byte packing is the language's layout rule (T28).** `specs/memory-model.md`
  gained an "Alignment and packing" section: no type is aligned to more than 4
  bytes, aggregate fields sit on 4-byte boundaries, and the ABI promises no
  8-byte alignment for `Int64`/`Float64`/pointer fields. `src/rtl/types.hpp`
  defines `SIMSE_PACK_PUSH`/`SIMSE_PACK_POP` (`__pragma(pack(push,4))` under
  MSVC, `_Pragma("pack(push,4)")` elsewhere; `SIMSE_NO_PACK4` reverts to host
  layout). The C++ emitter wraps every generated aggregate in them and
  `SmallVector`/`Array` are defined under the same rule. Measured: an
  `{Int, Int64, Int}` data class drops 24 -> 16 bytes, `Array<Int>` 24 -> 20,
  `alignof(List<T>)` 8 -> 4; `Token` (48), `Attribute` (64) and `XmlNode` (312)
  are unchanged because their fields already fall on 8-byte offsets. The
  compiler's own runtime is neutral (289 ms packed vs 280 ms host alignment,
  interleaved medians) and the transpiled output is byte-identical either way.
  Caveat recorded in `impl_specs/rtl-abi.md`: the shim types are host library
  types declared 8-aligned (`std::string`, `std::shared_ptr`, `std::function`),
  so packed aggregates under-align them — `tools/packed_alignment_probe.cpp`
  exercises that case at 4-mod-8 addresses on the ARM64 target and is clean.
- **`Str` is the inline `SmString` by default (T29).** `src/rtl/smstring.hpp`
  defines `SmString`: a `SmallVector<char, 24>` of the bytes plus the terminating
  NUL kept at `data()[size()]`, i.e. the `specs/containers.md` layout (inline up
  to 23 bytes, `size()` excluding the NUL), with the std::string-like surface the
  compiler uses (ctors, assignment, `size`/`capacity`/`reserve`/`clear`,
  indexing/`at`/`data`, pointer iterators, `push_back`/`append`/`+=`/`resize`/
  `insert`/`erase`/`replace`/`swap`/`substr`/`find`/`rfind`/`compare`,
  `toStdString`, `==`/`<`/`+`/`<<`/`getline`, `std::hash`). `Str` is `SmString`
  unless `SIMSE_STR_STD_STRING` is defined (CMake option of the same name;
  `build.bat --define SIMSE_STR_STD_STRING`), in which case it is `std::string`
  exactly as before; `build.js` mirrors the CMake cache so an amalgamation
  always matches the RTL libraries it links against. Native code that must talk
  to the standard library goes through `simse_toStdString` /
  `simse_fromStdString`, which are trivial copies in the `std::string`
  configuration, so `src/common`, `src/native`, the driver and the test
  harness compile against either backing. Both configurations build and pass
  the full suite (60 tests, e2e, five differentials, two-step bootstrap), and a
  `SmString`-backed `simse_transpile` and a `std::string`-backed one produce
  **byte-identical** output over the compiler source set (checked with `cmp`).
  Cost in the Debug bootstrap (ARM64, `/Od`), measured before the `CgFn`
  borrowing in the next entry: the two-step `stage1_check` ran the same source set
  in ~7-9 s with `SmString` against ~32 s with `std::string`, because the Debug
  STL's checked iterators tax every `std::string` element access while
  `SmallVector` has no such checks; the
  Release `/O2` micro-benchmarks in `tools/str_bench.cpp` show the expected
  reverse on the bulk operations (e.g. long-string construction 90 -> 249 ms,
  dictionary insert/lookup 162 -> 299 ms, `find` 95 -> 146 ms) with `SmString`
  *faster* on copy construction (76 -> 54 ms). Two implementation details
  landed with it: `common::StrView` and its Simse mirror now hold a raw `*Str`
  (the Simse declaration was `&Str`, which made every view copy an atomic
  refcount) and a `simse_str_appendStr` prelude native gives in-place `Str`
  append, since the language has no `+=` and `out = out + text` rebuilds the
  accumulator (`StrView.kt`, `Scanner.kt`, `Codegen.kt`,
  `listops.hpp`, `rtl.kt`).
- **`CgFn`/`CgNativeExt` are borrowed, not copied (T30).** `CgFn` carries two
  `XmlNode`s (`decl`, `receiver`), so `val fn: CgFn = this.functions[i]`
  deep-copied the whole function declaration — and the several read-only scans
  (`functionReturn`, `memberCallReturn`, `findExtensionFn`, `findFunction`, the
  `CgNativeExt` probe in `memberCallReturn`, and the two `hasPlainFunction`
  probes in `call()`) run per expression, so emission paid a copy of every
  function per lookup. Those sites now hold `*CgFn`/`*CgNativeExt` pointers into
  the emitter's own lists (`emitFunctions`, `beginScope` and `emitFunction` take
  `*CgFn`) and `emitFunction` borrows the declaration as `*XmlNode` instead of
  copying it. The C++ ring already iterates `const Fn &` over `ast::Decl*`, so no
  mirror change was needed. Effect on the Debug two-step `stage1_check` (ARM64,
  `/Od`) for the compiler source set: **~6.6-8.7 s -> 2.1 s** with `SmString` and
  **~32 s -> 3.6 s** with `std::string`; goldens, the five differentials and the
  bootstrap fixed point are unchanged, and the two `Str` backings still produce
  byte-identical output.
- **`Str` comparisons against raw C strings stopped building a temporary (T31).**
  `SmString::compare(const char*)` constructed an `SmString` from the C string
  before comparing it, so every `kind == "Expr.Binary"` paid a construction, a
  `strlen` and a `terminate` before the actual byte compare; `<=`/`>=` against a
  `const char*` had no overload at all and silently escalated to the
  `SmString`-vs-`SmString` operator the same way. `compare(const char*)` now runs
  the C string in place (`std::char_traits<char>::length` +
  `char_traits::compare`, i.e. `strlen` + `memcmp`, both `constexpr` in C++17)
  and the missing `<=`/`>=` overloads were added for both operand orders. The
  comparison *semantics* are unchanged — a raw C string is still a valid operand
  of all six operators — only the temporary is gone. Measured (/O2):
  `str == "literal"` 16.0 -> 7.9 ns per comparison; the Debug two-step bootstrap
  drops 2.1 s -> 1.9 s and the hand-written `simse_transpile` 313 -> 299 ms.
- **`Str` got a char-specialized buffer, and it is `constexpr` (T32).**
  `SmString` no longer wraps `SmallVector<char, 24>`:
  `src/rtl/strsmallvector.hpp` implements the same 32-byte layout (`Int _len`,
  `Int _cap`, a 24-byte inline buffer unioned with the heap pointer, 4-byte
  packed) without the per-element lifetime machinery, because `Char` is trivial —
  growing is a length bump, clearing/shrinking/destruction are length updates,
  and assigning or appending a whole string is one move, with the buffer dropping
  back inline when the text fits. The buffer's **stored length counts the
  terminating NUL** (`size()` is `_len - 1`, the empty string is `_len == 1`), so
  `data()[size()]` is `'\0'` by construction: growing writes the new NUL as part
  of the same operation and `SmString::terminate()` disappeared, along with the
  `clear` + `reserve` + `resize` + copy + terminate sequences. Two methods per
  whole-text write: `assign`/`append` take text laid out as a string — a literal,
  `std::string::data()`, another `Str` — where `[count]` is the terminating NUL,
  and copy the whole `count + 1` bytes in one move; `assignSubstring` /
  `appendSubstring` take a window inside a longer string (`substr`, a
  `(ptr, count)` source that is not terminated at `count`) and copy `count` bytes
  plus a written NUL. The two cases share the capacity/heap logic through a
  compile-time parameter, so each method is straight-line code with no flag to
  fold. **`constexpr
  Str` works** on the default backing too: the inline buffer is activated and
  zeroed only while constant evaluating (`std::is_constant_evaluated()`), so the
  same constructors write through live elements in a constant expression and stay
  raw storage at runtime, and `SmString`'s
  size/data/indexing/compare/`find`/`rfind` surface is `constexpr` (the
  `memcmp`/`strlen`/`memcpy`/`memchr` primitives were swapped for their
  `std::char_traits` spellings, which are constexpr and compile to the same
  intrinsics). `tools/constexpr_probe.cpp` compiles and `static_assert`s on both
  backings (MSVC's C++20 `std::string` is constexpr as well),
  `tools/compare_probe.cpp` checks all six operators with a raw C string on
  either side for inline and heap strings, and `tools/str_diag.cpp` pins the
  empty string, the `(ptr, count)` constructor on a non-terminated buffer, and
  the `data()[size()] == '\0'` invariant. The generic `SmallVector` also stopped
  type-punning: its inline buffer is a real `T _inlineStore[N]` union member
  instead of a `reinterpret_cast`-ed byte array, and its inline path is
  constexpr-annotated. Measured as an interleaved A/B against the committed
  (generic-`SmallVector`) headers in the same time window (`/O2`, 4M iterations,
  `tools/str_bench.cpp`): construct from `const char*` 140 -> 58 ms, construct a
  long (76-byte) string 803 -> 346 ms, copy 132 -> 51 ms, copy assign
  114 -> 51 ms, `Str` from a literal 109 -> 34 ms, `substr` 101 -> 56 ms, concat
  195 -> 88 ms, `str == "literal"` 212 -> 85 ms, dictionary insert/lookup
  669 -> 474 ms, `find` in a long string unchanged (412 -> 376 ms), and
  `Str == Str` on two inline strings ~1 ns slower (25 -> 29 ms) because the
  comparison now goes through `char_traits::compare`; against the intermediate
  "explicit NUL after every write" buffer the NUL-in-`_len` convention is neutral
  on construction/copy/compare and **2.5x faster on `append`** (39 -> 15 ms) and
  `push_back` runs — and `substr` (the `assignSubstring` path) is unchanged.
  `sizeof(Str)` stays 32 and `alignof(Str)` 4
  (`tools/size_probe.cpp`), and `tools/str_stress.cpp` soaks 20k inline/heap
  transitions and the "NUL at `size()`" invariant. End to end in the Debug
  bootstrap (ARM64, `/Od`, interleaved on a quiet machine): `stage1_check`
  1.9 s -> **1.27 s** and the hand-written `simse_transpile` 299 -> **210 ms**;
  the whole two-step `stage1_check` target (recompile the amalgamation, fixture
  differential, fixed-point compare) is **3.9 s**, and the self-hoist run alone —
  the stage-1 compiler transpiling the full compiler source set — is **127 ms**
  in Release (`/O2 /MD`) and 0.73 s in Debug without `/RTC1`, against 41 ms for
  the hand-written ring on the same input; goldens, the five differentials, the
  bootstrap fixed point (both `Str` backings) and the cross-backing
  byte-identity all still hold.
- **`Str`'s inline capacity is one constant, at the spec's 24 (T33).** The 24 was
  written in two places (`StrSmallVector::inlineCapacity` and the unused
  `SmString::inlineCapacity`/`maxInlineLen` pair); it is now defined once as
  `kStrInlineCapacity` in `src/rtl/strsmallvector.hpp`, read by both the buffer
  and `SmString`, and overridable per build with `-DSIMSE_STR_INLINE_CAPACITY=<n>`
  (CMake cache variable; `build.js` mirrors it into the amalgamation compile and
  warns on a mismatch, because the capacity is part of the ABI — see
  `impl_specs/rtl-abi.md`). The default stays at the spec's 24: the alternative
  was measured and rejected. Release `/O2 /MD`, ARM64, two legs interleaved
  run-for-run in one time window (`tools/_bench_ab.mjs`) and rebuilt per capacity
  (`tools/_hoist_ab.bat` for the self-hosted binary, the `simse_transpile` target
  for the hand-written ring).
  Layout (`tools/_cap_ab.bat <n> size_probe`): `Str` 32 B at 24, 28 at 20, 24 at
  16; `Attribute` 64 / — / 48; `List<Str>` 136 / — / 104; `List<Attribute>` 264 /
  — / 200; **`XmlNode` 312 / — / 240**. Peak working set, measured exactly
  (`tools/memrun.cpp`): the self-hosted compiler 45.6 MB at 24 against 42.4 MB at
  20 and **37.4 MB at 16** (private bytes 40.1 / 36.8 / 31.9 MB); the hand-written
  ring 24.9 MB at 24 against 23.3 MB at 16. Time: no difference anywhere inside
  the run-to-run spread — the self-hosted compiler over the full source set is
  119.8/128.2 ms min/median at 24 against 117.4/126.6 at 16 and 114.2/124.0 at 20,
  the hand-written ring 30.4/35.8 against 31.0/35.5.
  The micro-benchmark shows why 16 was rejected anyway: its inline limit is 15
  characters, and the benchmark's "short" string is `"Expr.GenericName"` — 16
  characters, one too many — so the short-string rows allocate on every
  operation: construct 28.5 -> 124.1 ms, copy 24.1 -> 77.7 ms, literal
  construction 18.0 -> 77.1 ms (4M iterations), `concat short+short` 48.6 ->
  74.1 ms, while rows that fit at both capacities are unchanged (`construct
  long`, `find` in a long string, every `List` row). Capacity 20 (19 characters
  inline, `Str` 28 B) keeps all of those fast at 25.7/17.0 ms and costs 4.2 MB
  over 16, but the compiler's own vocabulary is full of identifiers and messages
  past 19 characters (`simse_list_removeRange`, `binaryBindingPower`,
  `driverGatherFiles`), so the heap would come back for longer text; the tail of
  the distribution is not measurable in a synthetic row, and the default stays
  at the spec's 23-character capacity. The full workload never showed a timing
  difference either way, because the bulk of its strings are either short enough
  for any of these capacities or long enough to spill at all of them. Emitted
  output is byte-identical at every capacity tested (checked with `cmp`).
- **Release tuning: `/Ob3` pays, LTO does not (T34).** `build.bat --release`
  compiles the amalgamation with `/O2 /Ob3 /MD /DNDEBUG`. `/O2` is MSVC's highest
  optimization level (`/O3` is a GCC/Clang spelling; `/Ox` is a subset of `/O2`),
  and `/Ob3` is the only dial beyond it — it lets the inliner go further than
  `/O2`'s `/Ob2`. Measured on the self-hosted compiler transpiling the full
  source set, interleaved run-for-run (`tools/_bench_ab.mjs`) over six windows of
  20-30 pairs: medians 127.2 ms with plain `/O2` against 122.6 ms with `/Ob3`,
  i.e. **~3.6% faster in every window** (mins 117.2 against 113.7; the minima are
  noisy on this machine, the medians are not), for **586 KB -> 653 KB** of code
  (+11%). Peak working set is unchanged (45.6 MB), and the emitted output is
  byte-identical. MSVC's whole-program optimization (`/GL` + `/LTCG`, `build.bat
  --lto`) measured **neutral**: medians 126.7 ms against 127.2 ms, identical
  memory — expected, since the amalgamation already is one translation unit and
  the only calls crossing a module boundary are the handful of `native`
  functions, so there is nothing left for LTO to inline across. `--lto` stays
  available as a flag and is off by default because it costs link time (a full
  `/GL` link, seconds rather than milliseconds) for nothing measurable here;
  `/Ob3` is in `--release` because it is the cheapest few percent the compiler
  has left. The hand-written ring's CMake release build is unchanged (`/O2`), so
  its numbers above stay comparable to earlier records.
- **`Str`'s buffer counts characters, zero-based (T35).** `StrSmallVector::_len`
  used to be the *stored byte count* — the terminating NUL was part of it — so
  every read paid for the terminator: `size()` was `_len - 1`, `empty()` was
  `_len <= 1`, `end()` was `raw() + (_len - 1)`. It is now the **character
  count**, the same zero-based convention the generic `SmallVector` uses for its
  elements, with the NUL one byte past the text in the allocation `_cap`
  measures in bytes. Reads became arithmetic-free and the `+1` moved into the
  write paths (`push_back`, `resize`, `assign`, `append`), which run once per
  mutation rather than once per read. Layout, capacity knob, `constexpr`
  construction, `Str` semantics and emitted output are unchanged (checked with
  `tools/constexpr_probe.cpp` under both backings, the five differentials, the
  bootstrap fixed point and a `cmp` of the two compilers' output). Measured on
  the self-hosted compiler transpiling the full source set, release `/O2 /Ob3`,
  interleaved run-for-run (`tools/_bench_ab.mjs`), two windows of 15 and 20
  pairs: before 122.7/131.8 and 126.5/136.2 ms (min/median), after **118.0/126.4
  and 120.7/131.3 ms** — **~4% faster in both windows**. Peak working set is
  unchanged (the layout is identical: `_len`/`_cap` are still two `Int`s). The
  change is header-only, which is why `tools/stress.js` now invalidates its
  cached `Native.obj`/`common.obj` on a newer `src/**` header: a cached object
  built under the old convention linked into a program compiled under the new one
  is an ODR violation, and it showed up as a 6-byte file reported as 7 bytes.
- **The AST's roles and attribute keys are enums (`AstXmlNode`, T36).** Profiling
  the two rings showed the self-hosted compiler's cost centre: 2,522,264
  `xmlAttr` calls, 68,148 child scans and 16,823 temporary child lists for a
  6,357-line self-transpile — every one of them a `Str` key comparison or a list
  allocation, where the hand-written ring reads typed fields. The AST carrier is
  now `AstXmlNode` (`src/rtl/astxml.kt` + `.hpp`): the node's role is an
  `AstNodeKind` and an attribute's key an `AstNodeAttributeKind`, so lookups are
  integer compares; attribute *values* stay `Str`, and `ast::astNodeKindText` /
  `ast::astNodeAttributeText` turn an enum back into the schema's spelling for the
  dump (the `.astxml` goldens are unchanged, byte for byte). The enums are
  prelude/RTL types so both rings share one definition; the language-level
  `XmlNode` stays the general tree a program builds. Two effects, same release
  setup and interleaved A/B over the full source set: the node shrank from 312 to
  **172 bytes** (`List<AstNodeAttribute>` 264 -> 152), and min/median runtime fell
  from **120.6/128.1 ms to 81.4/84.3 ms (~33%)** with peak working set 21.3 ->
  **16.1 MB** — the self-hosted ring is now *smaller* than the hand-written one
  (22.8 MB) and its slowdown against it narrowed from 3.5-3.7x to **2.4x**
  (34.6/39.8 ms). Emitted output is byte-identical; the five differentials and the
  bootstrap fixed point stay green.
- **Table lookups do not rebuild their tables (T37).** The scanner's accessors -
  `reservedWords()`, `multiCharOperators()`, `getTokenRules()` - built their table
  and returned it **by value**, so every call copied it: `matchOperator` runs for
  every token, which made a 24-entry keyword list and a 12-entry operator list per
  token. The tables are now file-level `var` statics (`specs/statics.md`, the
  feature's first use inside the compiler): the generated pass builds each once
  before `main`, the accessors hand out a raw `*List<T>` into them, and both
  lookups share one comparison function (`tableMatch(view, table, exact)` - exact
  for a reserved word, first-prefix for an operator) instead of each editing its
  own loop. The C++ ring mirrors it (`lex::tableMatch`, `getTokenRules()` returns a
  pointer to a function-local static), and the differential drivers call
  `simse_initStatics()` first because they host a generated component that has no
  `main`. Measured on the self-hosted compiler over the full source set, release,
  interleaved pairs in one window: **88.4/93.1 -> 72.3/77.3 ms** (15 pairs),
  **85.5/90.6 -> 71.0/76.6 ms** and **86.8/93.1 -> 69.8/75.0 ms** (20 pairs each) -
  **15-20% less time**, with one short window measuring 6% (this machine
  throttles; the direction is the same in every window). Emitted output is
  byte-identical, peak working set unchanged at 16.4 MB (the tables are small; the
  win is the allocation churn). Against the hand-written ring the gap is now
  **~2.0x** (36.4/42.7 ms), from 3.5-3.7x before T35-T37.
- **The node's category is an enum too (T38).** The last text comparisons in the
  pipeline are gone: the category (`kind` - "Stmt.If", "Type.Generic", ...) is now
  a field of type `AstNodeCategory`, so `xmlKind(node)` returns an enum and sites
  like `if (xmlKind(expr) == "Expr.IntLit" || ...)` are integer compares all the
  way down. It stays a *separate* enum from the role because the two are
  independent in this schema - `attach`/`renameRole` re-root a node (new role)
  while its category travels with it - and `AstNodeAttributeKind.Kind` is gone
  with it (the category is not an attribute any more). The dump still prints
  `kind='...'` first, from the enum (`ast::astNodeCategoryText`, with the Simse twin
  `common.xmlKindText` for diagnostics), so the `.astxml` goldens and the five
  differentials are byte-identical. Effects: `AstXmlNode` is 176 bytes and carries
  one fewer attribute per node, and the runtime win is small - **2-16%** across
  three interleaved windows of 20/25 pairs (min 73.7->71.9, 93.6->86.7, 82.6->69.6
  ms; this machine throttles hard, so the honest summary is "a few percent, always
  in the same direction"). The point is uniformity: every test on a node is an
  integer compare.
- **The scanner's table match got cheap pre-tests (T39).** `tableMatch` used to
  build each entry's `Str` and compare character by character; it now (a) tests the
  view's **first character** against the entry's, (b) tests the **length**, and only
  then compares the rest, (c) reaches the entry through a **raw pointer** into the
  table instead of copying the `Str` out of it, and (d) compares through the new
  `StrView.startsWithPtr(text: *Str, length: Int)`, which takes a pointer and a
  known length, so nothing in the lookup copies text. The C++ ring mirrors it
  (entries by reference, the same three tests in the same order). Effects, all with
  byte-identical output (compiler emission, tokens, AST dumps) and the full gate
  green: the self-transpile is **73.1/78.5 -> 64.9/69.8 ms** (-11%, 20 pairs), the
  scanner stage alone over the same 6,357 lines is **317.9/333.0 -> 261.1/271.3 ms**
  (-18/-19%, 20 pairs), the parser stage **415.2/427.8 -> 357.1/368.2 ms** (-14%),
  and against the hand-written ring the scanner is now **1.49x** (180.6/191.5 vs
  268.6/278.9 ms on that stage) where the same stage measured ~1.8x before. The
  first cut of this change did not compile and had an infinite loop - see the note
  below.
- **Throughput baseline, and the one phase that is superlinear (T40).** At this
  commit the self-hosted compiler over its own source set (`src`, 6,357 lines,
  release) runs in **65.1/68.2 ms** (min/median, 7 interleaved pairs,
  `tools/_bench_ab.mjs`) against the hand-written ring's **35.6/42.6 ms** -
  **1.6-1.8x**, where this run started at 3.5-3.7x (T35-T39), or roughly **95k
  lines/s**. That is a small fraction of what the emitted C++ costs to compile
  (`cl.exe` over the ~190 KB amalgamation), so the transpiler is not what makes a
  build slow. One known edge: cost is quadratic in a *single* file's declaration
  count. Measured with one file of N trivial 8-line functions (regenerate: a
  `package big` plus N copies of `fun fN(a: Int): Int { var b = a + N; if (b > 10)
  { b = b - 1 }; return b }`), `./simse.exe --root ...` takes **396.7 ms for
  16,005 lines (~25 us/line)** and **6,339.8 ms for 64,005 lines (~99 us/line)** -
  4x the input for 16x the time. Per stage on the same inputs the parser is linear
  (54.8 -> 200.5 ms, 3.7x) and codegen linear (62.8 -> 223.3 ms, 3.6x) while
  **sema is 408.3 -> 6,155.4 ms (15x)** - the quadratic phase. Decision (agreed
  with the user): accept the current speed and stop optimizing; the compiler's own
  workload is many small files, where the cost is linear. Fixing sema's scaling is
  deferred, not forgotten - the suspects are the get-append-insert copies into
  `globalFunctions`/`packageDecls` in `collectGlobal`, `buildVisible` re-running
  per file, the per-call overload scans in `analyzeCall`/`markExtensionUsed`, and
  `lookupValue`'s scope walk, all in `src/sema/Sema.kt` (`agents.md`
  section 8).
- **A custom `Dictionary` exists, and is measured faster (T41).**
  `src/rtl/smdictionary.hpp` implements `SmDictionary<TKey, TValue>` - the .NET
  shape: one `Entry` per row (`hash`, `next`, key, value), chains by row index, a
  power-of-two bucket table whose **mask** is a field (`hash & _mask`; 16 buckets
  growing 4x), the `Str` hash reading **8 bytes at a time** with a shift-xor fold
  and the scalar keys left as-is (a `>> 16` xor at most), and removal by tombstone
  (`hash = -1`). Rows are **append-only** (no free list, no `_freeCount`): a removed
  row stays a hole, and both the iterator-producing calls and a **growth** pack the
  live rows together - `growBuckets()` compacts in the same pass because it already
  walks every row to rebuild the chains, which is what took the compiler-shaped
  workloads from behind to parity and the end-to-end from parity to a win. An insert
  into an **empty bucket** skips the chain walk and the key compare altogether. It
  is selected by `SIMSE_DICT_SM` (CMake option + `build.js` mirroring, like the
  `List`/`Str` backings) and verified like them: both backings emit
  **byte-identical** C++, and both pass the differentials, the bootstrap fixed
  point, `simse_tests.exe` and stress 23/23 on both rings.
  Measured with `tools/smdict_stress.cpp` (`/O2 /DNDEBUG`, keys prebuilt so the
  benchmark does not time `to_string`, min of three rounds, ms sm/std): at 200k
  entries 2M **hit** lookups 94-101/50-57 (the one remaining deficit), 2M **miss**
  lookups 23.5-24.8/38.6-44.6 (**~1.6x faster**), fill 16.6-18.2/15.6-16.4 (parity),
  erase half the table 7.4-7.7/9.2-9.9 (~1.2x faster); at 2,200 entries 400k hit
  lookups 20-24/6-7 (the same deficit); iteration over 200k rows 1.5-1.6/12-13.5
  (**~8x faster**), 20k deep copies of a 150-entry dictionary 12-15/65-81
  (**~5x faster**); the compiler's own shapes - 30k rounds of 24 inserts/72
  lookups/8 erases 56.7-58.3/55.6-58.1 and the emitter's clear-and-refill
  50.2-54.6/50.9-52.4 - now at **parity** (they were ~1.3-1.4x behind before
  `growBuckets` started packing). End to end on the 6,357-line self-transpile (37
  interleaved pairs over two windows) it is **~6% faster**: 62.6/68.2 and 61.5/69.5
  ms against the std backing's 67.2/72.7 and 65.2/73.8 ms, both statistics; peak
  working set is equal (16.2-16.5 vs 16.4-16.5 MB). The earlier sketch's two
  separate lists (entries in one, cached hash + link in another) were replaced by
  the single row because splitting measured ~1.7x slower on hit-heavy lookups. What
  remains before it could be the default is the ~1.8x hit-lookup deficit on
  cache-resident tables - the open suspects are the bucket holding a *row index*
  (a second dependent load per hit) where MSVC's bucket holds a *node pointer*,
  `SmallVector::operator[]`'s inline/heap branch on every access, and the cached-hash
  pre-test paying an extra compare on hits where MSVC compares the key directly.
  Nothing else in the tree depends on either backing.
- **The RTL reads files line by line, and a naive 1BRC measures it (T42).**
  `FileStream` (`src/rtl/filestream.hpp`, prelude `src/rtl/fs.kt`) is
  `openFileStream(path): *FileStream` plus the **struct methods**
  `readLine(): Opt<Str>`, `readLineInto(buffer: *Str): Bool`, `fileSize(): Int64`,
  `close()`; `nowMillis()` (`src/rtl/timeops.hpp`) is the monotonic ms clock
  the benchmark reports its own time with. The methods have to be members, not
  free natives, because the emitter calls a handle's operations as members
  (`stream.readLine()` on a `*FileStream` emits `(*stream).readLine()`), exactly
  like `Cursor`/`XmlNode`. `readLine` `std::getline`s into a `std::string` the
  stream recycles and returns a fresh `Str`; `readLineInto` reads ahead in a
  256 KiB chunk, finds the newline with `memchr` and copies into the caller's
  `Str`, whose heap block is reused, so there is no allocation after the longest
  line seen. Both strip a trailing `\r` and accept a missing final newline.
  Measured on `benchmarks/onebrc` (the challenge, naive: no mmap, no chunked
  parsing, no per-station arrays, no threads; 10,000,000 rows, 133,931,538 B =
  127.7 MiB, 100 stations, one ARM64 laptop, release, min/median, interleaved):
  Simse `readLine` **2040/2048 ms** (66 MB/s, 6.6 MB peak WS), Simse
  `readLineInto(*line)` **1156/1161 ms** (**116 MB/s**, 6.5 MB), the naive C++
  baseline (`getline` + `find(';')` + `stod` + `unordered_map<std::string, Stats>`)
  **1480/1490 ms** (~90 MB/s, 5.9 MB), and the Bun generator/reference `check`
  **727 ms** (184 MB/s). All the reports are byte-identical (the Simse and C++
  writers are compared after stripping the `\r` Windows text-mode stdout adds;
  the baseline switches stdout to binary mode). So the reader is a **1.8x** swing
  on this workload, and it dominates the parsing. The benchmark itself was later
  narrowed to the in-place reader (T43, `benchmarks/onebrc/benchmark.md`); these
  three-mode numbers stand as the reader comparison, and all three reads remain
  in the RTL (`stress/read-lines` covers them). Two findings are recorded here
  because they cost cycles: `*x` **borrows** (the aggregation takes
  `*Dictionary<Str, Stats>`) while `&x` **boxes a copy** of the local, so
  mutations through the box are silently lost (the earlier `&List<Int>`/
  `*List<Int>` probe: `val h: &List<Int> = &items; h.append(1)` leaves
  `items.size() == 0`, `val p: *List<Int> = *items; items.append(3)` leaves
  `p.size() == 1`); and the two lookups per line (`get` then `insert`, since no
  API exposes a stored value in place) are a library gap, which is the remaining
  distance to the 727 ms reference - see `agents.md` section 8 item 8.
  `benchmarks/onebrc/benchmark.md` has the method, the notes (tenths as `Int`, the
  half-toward-positive-infinity rounding rule, CRLF vs LF) and the run commands.
- **`Span<T>`, `StrView`, and the in-place line reader (T43).** One borrowed view
era replaced two: `src/rtl/Span.kt` + `span.hpp` declare `Span<T>` (a `*T`
pointer plus a length, `size`/`isEmpty`/`at`/indexing/`slice` in the C# two forms)
and `src/rtl/StrView.kt` + `strview.hpp` declare `StrView` - *embeds* a
`Span<Char>` and adds the byte surface (`charAt`, `find`/`indexOf`, `startsWith`,
`startsWithPtr`, `substr`, `toString`), built by `spanOfStr(*text)`; `spanOf(*items)`
borrows a list. The old `Cursor<T>` (a `&List<T>` + start + len), the RTL's
`StrView` (a `*Str` + start + len) and the compiler's own `common.StrView` are gone,
and `Parser.kt` iterates `Span<Token>` while both scanners use `StrView`. Two
design points are load-bearing and measured, not stylistic: an **alias**
(`typealias StrView = Span<Char>`) does not survive the emitter's receiver-type
lookup - a chained call through one is emitted as the wrong conversion
(`simse_int_toString` on a view) - and prelude **methods** are invisible to the
emitter's inference, so the view's operations are declared as natives with explicit
symbols, which is what gives `view.slice(0, n).toString()` and `"x" +
view.toString()` their types. (A third, pre-existing edge bit the test: a chained
call on a handle method - `stream.fileSize().toString()` - has no inferred type and
now picks the wrong `toString`; bind the middle step to a typed `val`, as
`agents.md` section 9 already says.)
  Adding the RTL type name also exposed a name-resolution bug: the emitter consulted
the RTL *name* list before the program's own declarations, so a declared type of
the same name (the compiler had a `common.StrView`) was shadowed in every emitted
signature. `typeName` (both rings) now checks the declared types first and lets any
package other than `rtl` win; T23 and the five differentials stay byte-identical,
and the tracked `src/simse_bootstrap.cpp` was regenerated (its embedded source-map line
numbers shifted with the parser/scanner edits).
  `FileStream` gained `readLineView(): Opt<StrView>` (T42's reader) on the same
  readahead buffer and the same `nextLineSpan` code path as `readLineInto`, so the
  two are the same lines by construction; the view is valid until the next read.
  `stress/read-lines` covers all three readers over CRLF, empty lines, a missing
  final newline, the 23-byte inline boundary, and - generated into the git-ignored
  harness work directory - a 300 KB line behind a short one, so the buffer's tail
  shift, growth and refill are exercised; `stress/span` (renamed from `cursor`) and
  `stress/lambdas`/`recursion` cover span iteration (24/24 with the self-hosted
  compiler and with the C++ ring, `simse_tests.exe` 48/48 at the time).
  Measured on the 1BRC (10M rows, 127.7 MiB, release, 3 interleaved pairs,
  min/median, all reports byte-identical, 6.5 MB peak working set):
  **view 1087/1088 ms** against **into 1156/1161 ms** - the in-place reader is
  **6%** faster than the recycled buffer and **1.43x** ahead of the naive C++
  baseline (1550/1570 ms), against 1.88x across the three Simse readers. What
  remains is two `Str`s per line (`tenths` takes a `Str` and the dictionary is
  keyed by `Str`) and the dictionary's two lookups per line (section 8 item 8).
  The benchmark was then narrowed to this variant alone - C++ STL baseline against
  the in-place Simse program, 4 interleaved pairs: **1093/1106 ms against
  1390/1405 ms, i.e. 1.27x faster than the naive C++** (the ratio has run
  1.26-1.40x across sessions), at a 6.5 MB peak working
  set against the baseline's 5.9 MB, and byte-identical reports.
  `benchmarks/onebrc/benchmark.md` is the write-up.

- **Nested expressions are lowered to temporaries (T44).** The linear pass gave the
  emitter one *statement* vocabulary; `src/linear/ExpressionLowering.{h,cpp}`
  (`linLowerExprs` in `src/linear/ExpressionLowering.kt`) gives it one
  *expression* vocabulary. Together with T26's control-flow lowering, the emitter
  is left with a strictly structural job: no `if`/`while`/`switch`, and no
  expression deeper than one operation, to understand. It runs as
  `lowerExprs(simplifyBody(lowerBody(...)))` -
  after the peephole trim, so nothing folds a temporary back - and leaves every
  expression either a simple operand (a literal, a name, a qualified name, a lambda,
  an lvalue path) or a single operation over simple operands; anything deeper is
  bound to an untyped `_sm_expr<n>` `VarDecl` numbered by a per-body counter (like
  the labels), inserted in front of the statement that needed it - inline for a
  `var`, whose name must stay visible for the rest of its region (wrapping one in a
  block narrowed the scope and produced "undeclared identifier"), and inside
  `Stmt.Block` for everything else, so no jump can cross an initialization.
  Temporaries stay *untyped*, so the emitter emits `auto` - the same path the
  hoisted `switch` subject already used, and the reason this pass is not where the
  types come back (the sema-inference item in `agents.md` section 8). Two
  boundaries are deliberate: an **lvalue path stays a path** (binding it would copy
  what is behind it, and a mutating call on the copy would be lost; only its indices
  and arguments are flattened, so `a[i + 2].append(x)` becomes
  `a[_sm_expr1].append(x)`), and **`&&`/`||` are left alone** because their operands
  are evaluated conditionally - those belong to the control-flow lowering, and their
  `ifTrue`/`ifFalse` shapes (plus a `?:` the grammar does not have yet) are written
  down in `impl_specs/linear-lowering.md` as the next step.
  Two goldens moved, both deliberately: `tests/golden/sema_switch_label.kt.cpp.expected`
  (the non-constant case label now hoists `f()` into `_sm_expr1`) and
  `stress/hello/expected.cpp` - the harness compares that file byte for byte, but
  `--update` only rewrites `expected.stdout`/`stderr`/`exit`, so it is copied out of
  `stress/.work/hello/out.cpp` by hand. Verified: both configurations green (the
  five differentials byte-identical, T23's two-step bootstrap byte-identical),
  `simse_tests.exe` **50/50** in both (the new pass and `Span.kt` are checked as
  sources too), `bun tools/stress.js` **24/24** with the self-hosted compiler and
  **24/24** with the C++ ring.

- **The lowered declarations get real types from a semantic step (T45).** The pass
  above bound nested expressions to `_sm_expr<n>` locals and left them *untyped*, so
  the emitter emitted `auto` for them and guessed the type whenever it needed one
  (the receiver of a chained call, `Res<T>.value`, a native extension's return).
  `sema::inferTypes` (`src/sema/TypeInfer.{h,cpp}`, `semInferTypes` in
  `TypeInfer.kt`) now runs as the last step of the lowering
  (`inferTypes(lowerExprs(simplifyBody(lowerBody(body))), facts, body)`) and fills
  in the type of every untyped `VarDecl` it can prove, walking the statements in
  scope order (shadowing included) instead of relying on emission order.
  The program-level facts it reads - declared types, enum names, functions and
  methods with their receiver patterns, native extensions, file-level statics - are
  the emitter's own collected tables, threaded to the emitter as a parameter rather
  than stored in a field: in the Simse ring a data-class *field* would have to name
  another package's type, and the amalgamated file emits the packages in its own
  order, so the first version failed to compile with `'facts': unknown override
  specifier`. **Generics stay symbolic**: a type parameter in scope is a fine type
  to spell (the emitted C++ is a template, so reification is still the C++
  compiler's job), an explicit instantiation substitutes its type arguments into the
  call's result, and a member call binds the extension's parameters from its
  receiver (`Box<Int>.get()` with `get(): T` is `Int`). A type the emitter cannot
  spell in that body - a parameter out of scope, an unknown name - is *not* written:
  the declaration keeps its `auto`. Four initializer shapes are deliberately left
  alone (a lambda, `null`, `&x`/`*x`/`copy(x)` - they change representation in ways
  the pass does not model), and so is anything whose operand was one of them; in the
  compiler's own 12.4k-line output that leaves **42** `auto`s out of ~1,400 (1,402
  before the pass), all of them those shapes plus three small gaps recorded in
  `impl_specs/linear-lowering.md` (a prelude struct method like `Span.size()`, a
  native extension called as a plain function, a call through a function-typed
  local). Two costs are recorded too: the type helpers the emitter shared with the
  inference moved to `sema/TypeInfer.h` (one list of RTL type names, now the union
  of what both rings needed - they had drifted apart), and the Simse ring needs its
  nodes **re-rooted** (`semReRole`) because a type read out of a declaration carries
  the role it was read from (`ReturnType`) and the emitter looks children up by
  role; without it the pass annotated and the emitter saw nothing. Verified: both
  configurations green (five differentials byte-identical, T23's two-step bootstrap
  byte-identical in both), `simse_tests.exe` **51/51** in both (the new file is one
  more source test), `bun tools/stress.js` **24/24** with the self-hosted compiler
  and **24/24** with the C++ ring, and the 1BRC report unchanged. Two goldens moved
  again, deliberately: `tests/golden/sema_switch_label.kt.cpp.expected` and
  `stress/hello/expected.cpp` (hand-copied from `stress/.work/hello/out.cpp`, as
  `--update` never rewrites an `expected.cpp`).

- **A value position is one operation deep (T46).** After T45 the pass still let a
  *path* sit in a value position (`Int _sm_expr1 = self.x + self.y;`), which left two
  operations inside one temporary. The rule now is that *every* value position - an
  operand, a call argument, a conditional jump's condition, a `return`'s value -
  binds anything that is not a literal/name/qualified name/lambda:
  `Int _sm_expr1 = self.x; Int _sm_expr2 = self.y; Int _sm_expr3 = _sm_expr1 +
  _sm_expr2;`, `Bool _sm_expr1 = i < 5; ifTrue (_sm_expr1)`, and
  `Int _sm_expr1 = p.x; Int _sm_expr2 = _sm_expr1 + 1; return _sm_expr2;`. Aliases
  survive only in the three positions where they are load-bearing - a call
  **receiver** (`a[i].append(x)` stays a call on `a[i]` with the index flattened),
  an **assignment target**, and the operand of `&`/`*` - which the pass calls
  `Path`. One case is excluded from binding because it is not a copy: a **borrow of
  a temporary**. `*f()` is `simse_addressOf(f())`, and the RTL's contract is that
  such a pointer lasts for the call it is passed to (`src/rtl/types.hpp`), so
  hoisting it into a variable would outlive the pointee; a borrow whose operand is
  an lvalue (`*p`, `*self.field`, `*(list[i])`) is a place and *is* bound. Two more
  things the change had to get right: the Simse ring's `exprIsSimple` now treats the
  *absent* sentinel as simple (a bare `return;` has an empty value node, and the new
  rule promptly bound it, which the emitter printed as `/*unsupported*/`), and the
  ring asymmetry is explicit in the spec (`impl_specs/linear-lowering.md`). The
  output grows, which is the point: `src/simse_bootstrap.cpp` went from 12.4k lines and
  1,402 `auto`s at T44 to **18.2k lines, 5,157 temporaries and 931 `auto`s**, of
  which 711 are borrows whose type the inference still declines to spell (that is
  the next increment, and it is a `Pointer`/pointee rule away). Verified: both
  configurations green (the five differentials and T23's two-step bootstrap
  byte-identical), `simse_tests.exe` **51/51** in both, `bun tools/stress.js`
  **24/24** with the self-hosted compiler and **24/24** with the C++ ring, and the
  1BRC report byte-identical after rebuilding it with the new compiler.

- **A value receiver is a raw pointer in the emitted code (T47).** A receiver that is
  a *value* - a data-class method (`fun advance(...)`), `fun f(this: Point, ...)`,
  `fun Str.firstByte()` - is now emitted `T* self` instead of `T& self`, which makes
  `self` the language's own borrow form (`*T`) and one thing everywhere:
  `self->field`, a bare `this` reading as the object (`(*self)`), and a call site
  passing the receiver's **address** (`ns_f(simse_addressOf(x))` - the one form that
  covers a place and a temporary alike, the latter valid for the call per
  `simse_addressOf`'s contract). Since a value position is one operation deep (T46),
  that address is also the rule the *expression* lowering already speaks for a
  borrow, so the receiver stops being a special case there. What the user asked to
  keep, and it is kept: a receiver declared as a handle stays a handle - `this: &T`
  is still `std::shared_ptr<T> self`, so a body can store `self` in a list and the
  refcount survives; `this: *T` is still `T* self` (where `this` *is* the pointer, so
  `*this` is the pointee and such bodies do not change). *Native* extensions remain
  the host's business (their `T&`-taking helpers in the RTL did not change): the
  emitter passes the receiver expression for them exactly as before
  (`nativeReceiverArg`), which is why this landed without touching the runtime
  surface. Two extra pieces: the hand-written differential drivers
  (`tests/*_simse_main.cpp` call emitted receiver functions directly) now pass
  `&scanner`, and a receiver whose *type* could not be inferred is resolved by name
  (`findReceiverFnByName`) so it still gets the address form. Verified: both
  configurations green (five differentials byte-identical, T23's two-step bootstrap
  byte-identical), `simse_tests.exe` **51/51** in both, `bun tools/stress.js`
  **24/24** with the self-hosted compiler and **24/24** with the C++ ring, and the
  1BRC rebuilt with the new compiler reports byte-identically (1144 ms).

- **Conditions are decomposed into short-circuit jumps, lambda bodies run the whole
  pipeline, and the borrow shapes are typed (T48).** `&&`/`||`/`!` in a *condition*
  no longer reach the emitter as expressions: `lowerCondition` in
  `Linear.{cpp,simse}` tests one leaf at a time, `&&` jumping to the false target and
  `||` to the true one, a leaf spelled with whichever of `ifTrue`/`ifFalse` matches
  its value and emitting *both* jumps so the peephole folds the pair into one - no
  source negation ever becomes a negated expression, and a nested call argument
  whose `&&` cannot be decomposed keeps the condition a single jump
  (`containsShortCircuit`/`isDecomposable` draw that boundary). A lambda body is no
  longer a special single-expression case: `lambda()` builds the `return` the single
  expression stands for, runs the whole lowering on it (so a lambda's temporaries,
  labels and blocks are the same shapes as any body's) and sets the return type the
  bare `return null` needed. The type inference learned the three shapes it had been
  leaving to `auto`: `&x` is a counted reference to `x`'s value, `*x` is the address
  of what `x` denotes (`Pointer(T)` for a value, `Pointer` of the pointee for a
  handle, the pointee when `x` already is a pointer) and `copy(x)` is the value
  behind the handle - which is what took `tests/golden/program_expr.kt.cpp.expected`
  from `auto reference`/`auto dereferenced` to `std::shared_ptr<Int>`/`Int*` and
  `program_extension`'s `*self` to `Int`. Verified: both configurations green (five
  differentials byte-identical, T23 byte-identical), `simse_tests.exe` **51/51** in
  both, `bun tools/stress.js` **24/24**.

- **The linear form is a loop of stages, and blocks are folded at the end of every
  round (T49).** The emitter no longer spells the pipeline at each call site
  (`flattenBlocks(lowerExprs(simplifyBody(lowerBody(body))))`); it calls
  `linear::lowerForEmission` (`linLowerForEmission`), the loop the user specified:
  `lowerBody` / `simplifyBody` / `lowerExprs` run until none of them changes
  anything, then `flattenBlocks` runs, and while *that* changed something the round
  starts over - folding a block exposes a jump the peephole can fold, and a folded
  jump can free a label. Every stage now returns the body **and** whether it changed
  (`linear::Lowered` / `LinLowered`), which is what the loop tests; the stages only
  ever remove statements, so it terminates on its own (the guard bounds a bug).
  `flattenBlocks` folds a nested block into its parent unless splicing it would move
  one of its declarations across a jump, which C++ rejects (C2362): the rule is the
  exact condition `pos (J) < pos (D) <= pos (L)` for a declaration `D` the block
  brings up, a jump `J` (at any depth - it runs after everything before the block it
  is written in) and a label `L` at that level. In the compiler's own output: 2,895
  blocks (1,260 nested) and 21,965 lines become **1,339 blocks (555 nested) and
  18,925 lines** - and ~8.4k lines of Simse now transpile into that 19k-line output
  in ~0.25 s. One pre-existing bug had to be fixed on the way: `labelPass` scanned
  only a sequence's *own* statements for jumps, so the moment the expression
  lowering wrapped a jump in the block that carries its temporaries, a label whose
  only jump was that one looked unused and was deleted - a `goto` to a missing
  label, MSVC C2094. The scan (and the folding's own, which has the mirror-image
  question) now looks through blocks. Six `tests/golden/*.cpp.expected` goldens and
  `stress/hello/expected.cpp` moved (the latter hand-copied from
  `stress/.work/hello/out.cpp`, which the harness never rewrites), all of them the
  brace collapse and nothing else. Verified: both configurations green (five
  differentials byte-identical, T23 byte-identical), `simse_tests.exe` **51/51** in
  both, `bun tools/stress.js` **24/24** with the C++ ring and **24/24** with the
  self-hosted `simse.exe` rebuilt from the new output, the user's own two-step flow
  (`bun build.js --release`, rename to `simse_out1.cpp` + `simse_stage1.exe`,
  transpile again) byte-identical, and the 1BRC rebuilt with the new compiler
  reports byte-identically to the JavaScript reference (1187 ms, inside the
  1056-1177 ms session range `benchmarks/onebrc/benchmark.md` records).

- **The linear form's own slots move to the top of the body, and the folding can
  finish (T50).** The user's reading of the block that stayed: *hoist the variables,
  as a step after the types are resolved, to the start of the function.*
  `linear::hoistSlots` (`linHoistSlots`) does exactly that for the lowering's own
  storage - the `_sm_expr<n>` temporaries and the `simse_sw_<n>` switch subjects -
  and turns each initializer into an assignment where the declaration stood:
  `{ Bool _sm_expr2 = i == 3; if (_sm_expr2) goto L4; }` becomes `Bool _sm_expr2;`
  among the body's first declarations plus `_sm_expr2 = i == 3;` in place. A slot at
  the top of the body is a slot no jump can bypass, which was the *only* reason the
  folding kept those blocks (C2362), so this is what turns a body into one flat
  sequence of labels, jumps and assignments. The initializer keeps its position, so
  evaluation order and side effects do not move; what moves is where the storage is
  declared, which makes every slot live for the whole body (a bytecode frame's
  slots, no liveness reuse). It runs **after `sema::inferTypes`** - a declaration has
  to keep the type that pass proved, `auto x;` is not a declaration - so the
  pipeline is two phases, `lowerForEmission` then `inferTypes` then
  `linear::finishForEmission` (the hoisting, the peephole and the folding in the
  same loop shape). A slot with no type keeps its declaration and its block, and a
  source-level `val`/`var` never moves: its scope is the program's and two scopes may
  reuse a name. Numbers on the compiler's own output: **1,339 blocks (555 nested)
  and 18,925 lines become 758 blocks (94 nested) and 23,604 lines** - the extra
  lines are one declaration plus one assignment where there was one
  declaration-with-initializer, and the blocks that remain are the *program's* own
  scopes (a source `var` whose declaration a jump bypasses), not the lowering's. The
  flatness is not free: the 1BRC goes 1187 -> 1350 ms on the same machine (its hot
  loop's slots are now function-wide), which is the trade the user chose over
  carrying per-type handling in the placement rule; the transpile itself is
  unaffected (~0.09 s for the C++ ring, ~0.40 s for the self-hosted one, both over
  the same 8.4k-line source set). Verified: both configurations green (five
  differentials byte-identical, T23 byte-identical), `simse_tests.exe` **51/51** in
  both, `bun tools/stress.js` **24/24** with the C++ ring and **24/24** with the
  self-hosted `simse.exe` rebuilt from the new output (the `hello` case's
  `expected.cpp` moved again, hand-copied), the user's two-step flow byte-identical,
  and the 1BRC report byte-identical to the JavaScript reference. The one bug on the
  way was mine and the compiler caught it loudly: `isSlotName` compared
  `_sm_expr` with `compare(0, 7, ...)` where the prefix is 8 characters, so the C++
  ring hoisted nothing while the Simse ring (whose `startsWith` compiles to the RTL
  native) hoisted everything - T23's two-step bootstrap is what surfaced it.

- **What still keeps a block.** 94 blocks in the compiler's own output are nested in
  another block, and they are the *source's* nesting: a `var` the program declared
  inside a branch, whose initialization a jump to the sibling branch bypasses. The
  same hoisting applied to source variables would need renaming (two scopes may reuse
  a name) and would erase the program's own scopes; the lowering's slots are the part
  that has to go, and it is gone.

- **A lambda body is typed like any other body, and the IL carries what the pass
  proved (T51).** Two things were wrong behind one symptom. `for` inside a lambda did
  not compile: over a *machine* it emitted `iter(simse_addressOf(_sm_expr1))` for
  a receiver that already was one (a C++ type error, and the wrap is the identity
  there - `impl_specs/for.md`), and over a *container* the loop variable had no type,
  so `v.toString()` picked the `StrView` overload.

  Root cause: `LinearForm`'s `lambda()` ran `lowerForEmission` and `finishForEmission`
  on a lambda's statements but never `sema::inferTypes`, so a closure frame knew no
  inferred types at all - and even where the pass *had* run, a machine's `..T` never
  reached the frame, because a declaration is deliberately never written with it
  (`linear/Yield.cpp` relies on that to reject a `for` over a machine crossing a
  `yield`, and the emitted C++ types such a slot `auto`).

  So: `sema::Body` gained the lambda frame (`paramNames`/`paramTypes`/`captures`),
  `inferTypes` gained an out-parameter with **every** binding it proved (spellable or
  not), and that record travels into the IL body (`IlBody.inferred`). A backend seeds
  its spelling frame from it (`Emitter::ilSeedFrameTypes`: the pass's record first,
  then the declared slot types, which win) instead of walking statements, so the
  frame is typed in a function body, a lambda body and a machine's method alike. The
  `ilSeedBodyTypes` statement walk that used to do this for function bodies is gone.

  The change also needed **forward declarations** in the emitted C++: `IlFunction`
  now holds a pointer to `sema::Facts`, and packages are emitted in source order, so
  an aggregate can name a type from a later package. Both rings emit `struct X;` for
  every aggregate before any definition (four goldens gained exactly one line each;
  `stress/hello/expected.cpp` too).

  Verified: five differentials byte-identical, T23 byte-identical in both
  configurations, `simse_tests.exe` **55/55**, `bun tools/stress.js` **30/30** with
  the C++ ring, **30/30** with the self-hosted `simse.exe` and **30/30** with the
  stage-1 binary, and `bun tools/bootstrap.js` fixed point byte for byte
  (14,159 lines of Simse in 824 ms self-hosted, 177 ms for the C++ ring).

  Two regression cases came out of it, one per half of the bug. `stress/lambda-for`
  (both `for` forms and the indexed form, each inside a lambda) pins the *behavior*;
  `tests/fixtures/lambda_scopes.kt` pins the *rings* - and writing it immediately
  found a second, older divergence: the Simse ring let the enclosing body's rename
  reach a lambda's own declarations, so with two lambdas in one body that each declare
  a local `value`, the second came out `_sm_value_2` in one ring and `value` in the
  other. The corpus never showed it: the program compiled and ran the same either way,
  so only a fixture compared ring-to-ring (T22) catches it. The fix is the Simse
  renamer's masked rewrite handing `false` to a lambda body's own lists, which is what
  the C++ ring's `rewriteUses(..., false)` already did.

- **String literals are emitted into one table, read by index (T52).** The user's
  reading of the emitted output: *for large programs these optimizations add up*, so
  readability is not a constraint on what the emitter may spell. Every literal in the
  program now goes into a `static const Str __sm_stringTable[N] = { ... };` at the top
  of the file, sorted (so the two rings agree on every index - T22/T23) and built once
  before `main`, and each site reads its entry: `return __sm_stringTable[31];` where
  the source wrote `return "Expr.IntLit";`.

  What it buys, in the order it measured: a use that only **reads** the text -
  a comparison, or a `const Str&` argument, which is how every native in `fs.hpp` and
  the diagnostic printers take a string - binds the entry with no conversion at all,
  where a literal over the inline capacity used to build a heap-backed temporary at
  each such site (42% of the compiler's own literals are); and one copy of each text is
  shared by the whole program. An *owned* position still copies - the language's value
  semantics - which is why the win is ~2% and not more.

  The table cannot be `constexpr`: 42% of the literals exceed the inline capacity, and
  a heap allocation cannot escape a constant evaluation, so the entries are built by
  dynamic initialization. It is also **not** a `List<Str>` built by a `setupTexts()`
  with a dictionary: the emitter assigns the indices while compiling, so there is
  nothing to look up, and a growing `List` would reallocate and *copy* every entry -
  each copy of a heap-backed entry allocating again.

  Measured (interleaved A/B, same machine state, two runs of 13 and 19 pairs): the
  self-transpile of `src` goes 827/855 ms and 822/841 ms (best/median) **before** to
  816/835 ms and 808/824 ms **after** - about 2% faster, and ~1470 sites now read the
  table. A separate experiment that wrapped every literal in a `constexpr`
  `_to_smString(...)` helper instead was **3% slower** and was reverted: the RTL's
  `const char*` overloads already compare a literal in place, so wrapping only forced
  a temporary into existence where there had been none.

  Verified: five differentials byte-identical, T23 byte-identical in both
  configurations, `simse_tests.exe` **55/55**, `bun tools/stress.js` **30/30** with the
  C++ ring, the self-hosted `simse.exe` and the stage-1 binary, and
  `bun tools/bootstrap.js` fixed point byte for byte.

- **`when` replaces `switch`; data-class fields take Kotlin's `,`; `for` gained its
  pointer forms (T53).** Three source-level changes in one pass, plus one bug they
  exposed.

  `switch`/`case`/`default` are **gone** - Kotlin has no `switch`, so the language has
  exactly one selection statement, `when`, and the *parser* desugars it to the
  `if`/`else` chain it means (`Parser::parseWhen`), binding the subject to one generated
  `_sm_when<n>` declaration. Nothing downstream has a `when`: `StmtKind::Switch`,
  `SwitchCase`, `AstNodeCategory::StmtSwitch`, `AstNodeKind::Case`,
  `AstNodeAttributeKind::IsDefault`, `linear::lowerSwitch`, sema's constant-case-label
  rule and the `simse_sw_<n>` slot prefix are all deleted, in both rings and in the
  schema. A label is an arbitrary expression (`subject == label`), several labels on one
  arm share one body (`a, b ->` is one `||` condition), arms do not fall through, the
  arm body is a block, `else` must be last, and `break`/`continue` in an arm belong to
  the enclosing loop. `specs/functions.md` is the norm; `stress/when` pins the behavior
  (subject evaluated once, label group shares a body, loop `break`/`continue`, a
  no-`else` `when`, a nested `when`, an enum and a `Str` subject);
  `tests/fixtures/when.kt` pins the rings, `when_else_last.kt` the one diagnostic.

  A data class's field list is separated by `,` (`specs/declarations.md`), which is what
  the `.kt` sources now use - 190 separators across the compiler sources, fixtures,
  stress cases and doc snippets. The parser takes `;` there as well (it is what the
  sources used before, and the statement separator means removing it would buy nothing),
  so the change moved no golden but the three token dumps.

  `for (*x in xs)` / `for ((*x, i) in xs)`: the second wrap, `iterPtr`, hands out
  each element's **place** (`..*T`), so a container of aggregates is walked without a
  copy per iteration and a write through the loop variable reaches the element. It is
  one more prelude function per container, not a second `for`: the machine is generic
  over its element type, so `..*T` gives `Opt<T*>` and `T**` with no special case, and
  sema's `for` gate now takes the wrap *name* from the call the parser wrote. Measured
  on the compiler's own hot walks (`declares`/`lowerStmts`/`containsShortCircuit`,
  release `./simse.exe` over `--root src`, interleaved A/B, 11 pairs): `while` +
  `*xs[i]` 824.3/839.5 ms (min/median) against `for (*x in xs)` 826.2/835.8 ms - the
  hand-written loop's cost without its index - and the *value* form 810.8/826.8 ms (a
  copy per element is not visible either, which is why the pointer form is a shape
  choice, not a rescue). The compiler's own statement/child walks now use it; the survey
  tool (`tools/_for_candidates.mjs`) counts 272 `while` list-walks left, 151 of them with
  no use of the index at all.

  The bug they exposed is **not** one of the three changes: an experiment that made
  `SmString::size_type` signed (`int32_t`, to silence the C4267 warnings) broke every
  `rfind`, because its `pos = npos` default then compares as `-1 >= last` and the
  backward scan never starts - `stress/strings`' `lastIndexOf` printed `-1`.
  `SmString::rfind` now tests `npos` explicitly (both the text and the char overload)
  instead of the type being reverted.

  Verified: five differentials byte-identical in both configurations, T23 byte-identical,
  `simse_tests.exe` **56/56**, `bun tools/stress.js` **32/32** on the C++ ring, the
  self-hosted `simse.exe` and the stage-1 binary (`stress/when`, `stress/for-pointer`
  new).

- **One implementation per built-in, and 32-bit sizes everywhere (T54).** The RTL's
  three `std::` backings and the defines that selected them are gone: `List<T>` is
  `SmallVector<T, 4>`, `Str` is `SmString`, `Dictionary<K, V>` is the RTL's
  `SmDictionary` (the .NET row/bucket shape), and `std::vector`, `std::string` and
  `std::unordered_map` appear nowhere in the repo's own code. `std::string` survives
  only at the *native boundary* - `simse_toStdString` / `simse_fromStdString`, the
  `std::getline(std::istream&, Str&)` helper, `FileStream`'s recycled line buffer,
  and the `std::filesystem`/`<fstream>` calls in `Native.cpp`/`common.cpp` - which is
  what the helpers are named for.

  Every size, length and index the RTL exposes is now the language's `Int`
  (`int32_t`), `Str::npos` is `-1`, and `std::size_t` appears only where the standard
  library's own signature demands one (allocation, `memcpy`/`memmove`/`memchr`,
  `char_traits::length`), as an explicit widening cast. That closes the last C4267
  (`size_t` → `Int`) warning group recorded in `impl_specs/rtl-abi.md`: a clean
  rebuild of the whole debug configuration (101 targets, including the amalgamation's
  own compile) reports **no warnings at all**.

  A signed size type has one trap, and it bit immediately: with `npos = -1`,
  `SmString::rfind`'s `pos = npos` default compares as `-1 >= last`, which is false,
  so the backward scan never started and every `lastIndexOf` returned `-1`
  (`stress/strings` caught it). Every `pos = npos` default has to *test* npos, not
  compare it; `rfind`'s text and char overloads do now.

  Removed with the backings: the `SIMSE_LIST_STD_VECTOR` / `SIMSE_STR_STD_STRING` /
  `SIMSE_DICT_SM` CMake options, their `add_compile_definitions`, `build.js`'s cache
  mirroring of them (its ABI agreement check is down to
  `SIMSE_STR_INLINE_CAPACITY`, with `SIMSE_NO_PACK4` still a build-time choice),
  `std::hash<SmString>` (only `std::unordered_map<Str, …>` ever needed it; `Str` keys
  hash through the RTL's own 8-bytes-a-time `simse_dict_hashKey`), and the three
  backing-comparison tools (`tools/str_bench.cpp`, `tools/_bench4.bat`,
  `tools/smdict_stress.cpp`). `SmString` keeps its `std::string` interop members -
  they *are* the native boundary - and gains a note saying so.

  `SmDictionary`'s first bucket table is now **4** entries instead of 16
  (`kDictInitialBuckets`): 4 `Int`s fit the `_buckets` list's own inline buffer, so a
  dictionary that stays small never allocates for its table at all - which is most
  of them (sema opens one per scope per file). It still grows 4x, so 4 -> 16 -> 64;
  the only cost is one extra rehash for a dictionary that outgrows four entries.

  Measured: `./simse.exe --root src` goes from 824.3/839.5 ms (min/median,
  interleaved A/B, 11 pairs, the mixed set of `while`/`for` loop shapes) to
  792.0/798.3 ms now (7 runs) - ~4-5%, which is the dictionary's own win (T41
  measured ~6% end to end) plus the inline first table. `bun tools/bootstrap.js`
  reports the fixed point byte for byte, 14.97 s to compile the published bootstrap
  and 773-793 ms for it to reproduce itself.

  Verified: clean rebuild of both configurations, five differentials byte-identical,
  T23 byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js` **32/32** on
  the C++ ring, the self-hosted `simse.exe` and the stage-1 binary, and
  `bun tools/bootstrap.js` fixed point byte for byte.

- **The IL's opcode is an enum, not a string (T55).** `IlOp` carried `name: Str`,
  so every instruction ever built allocated (or copy-on-wrote) a string for a value
  that has exactly 32 possible spellings, every `op.name == "Call"`-style test in the
  extractor and the backend compared text, and `ilSignature` found a row by *searching*
  the table for that text - on the hottest path of codegen, once per operand read.
  `IlOp` is now `{ IlOpKind kind; List<int> operands; }`.

  `IlOpKind` has one member per signature-table row (same order, so `ilSignature(kind)`
  is a direct index and no longer a search), plus `Unsupported` for the instruction the
  extractor cannot build - a value in the enum rather than a missing string. The
  spelling survives only where a human needs it: `ilOpKindText(kind)` feeds the dump's
  opcode column (`--showLinearRepresentation`) and the two diagnostics that named an
  opcode, and `ilWritesDestination(kind)` is a `switch` instead of a linear scan of an
  eighteen-entry `List<Str>` per operand read.
  The backend switches on the enum throughout. Both rings: the same enum, table,
  `ilOpKindText`, extractor and backend live in `LinearForm.{h,cpp}`/`LinearForm.kt` and
  `Codegen.{cpp,kt}`; `impl_specs/linear-il.md` states the rule.

  Verified: both configurations rebuild with no warnings, the five differentials are
  byte-identical, T23 is byte-identical, `simse_tests.exe` **56/56**,
  `bun tools/stress.js` **32/32** on all three compilers; and, the decisive check, the
  two rings' `--showLinearRepresentation` dumps of the whole compiler **diff identically**
  (38,911 lines), which is what shows the change is the model's shape and not its
  behavior.

  Measured: interleaved A/B of two amalgamations built by `build.js --release` from the
  same flags, pre-change (HEAD's published bootstrap) against post-change, 11 pairs then
  15 pairs, each leg alternating run for run. Pre-change min 800.1 / 809.7 ms, median
  857.0 / 833.6 ms; post-change min 775.9 / 783.2 ms, median 823.0 / 807.7 ms. So
  `./simse.exe --root src` is **~3% faster at the minimum** (~4% at the median) - the
  IL is on codegen's hot path, and removing a string from every instruction shows up.

- **Block folding no longer copies a node per block per round (T56).** The fold
  (`linear::flattenBlocks`, `linFlattenBlocks`) used to build a fresh node for *every*
  block at every level of every round, before it knew whether the block would survive
  its own splice: `make_shared<Stmt>(*stmt)` in the C++ ring, and in the Simse ring
  `flattenInner(stmt: AstXmlNode)` - a node **by value** - plus `flattenPass(stmts:
  List<AstXmlNode>)` - a whole **list by value** - at every recursion level, on top of
  `xmlChildren` copying the block's statement list into a fresh `List` on every call.
  A `Stmt` carries four lists and two `Str`s; an `AstXmlNode` carries an attribute list
  that allocates. Most blocks are spliced away, so most of that was built to be thrown
  out.

  Now the flattened body of a block is computed up front and kept out of the item list,
  and the node is built in the one branch where the block **survives** the splice. The
  safety scan reads ``bodies[i]`` for a block item rather than the item's own body (a new
  `itemCrosses`/`linItemCrosses`), which is what lets the wrapper node not exist yet.
  The Simse mirror takes the level lists and items by pointer (`*List<AstXmlNode>`,
  `*AstXmlNode`) instead of by value.

  One rule the two rings have to state out loud, because it is not local: the splice
  decisions are a **batch**, before any body is used. Each decision reads the block bodies
  of the *other* items in the sequence, so emitting as you decide silently changes which
  blocks survive (see `impl_specs/linear-lowering.md`, "Block folding").

  Measured: `./simse.exe --root src` 792.0/794 ms -> **750/769 ms**
  (`bun tools/bootstrap.js`), and interleaved A/B of two amalgamations built by
  `build.js --release` from the same flags (13 pairs) 777.0/807.3 ms -> **729.3/742.8 ms**
  - **~6% at the minimum, ~8% at the median** from the folding rewrite alone.

  Verified: both configurations rebuild clean, the five differentials are byte-identical,
  T23 is byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js` **32/32** on all
  three compilers, the two rings emit the compiler byte for byte, and
  `bun tools/bootstrap.js` reports the fixed point byte for byte (36573 lines, 1.11 MB).

  Also settled with a measurement: the fold is **not** a candidate for deletion. Stubbing
  it to a no-op (return the body, report no change) makes the emitted compiler 4.6%
  bigger - 38224 lines against 36527, and **3799 `goto`s against 2910** - because ~890
  jumps can only be folded once the blocks are gone. It is worth keeping, and now cheap.

  What it does *not* yet do: each level still builds its own `List<AstXmlNode>`, so a
  leaf statement is copied once per level it passes through. The single-output-list form
  the user proposed cannot be taken literally - the safety predicate is *level-relative*
  (it needs the whole flattened sibling sequence and the positions in it), so a walk that
  appends leaves downward loses exactly what the test reads. The form that works computes
  the level's items as pointer lists and materialises only surviving blocks; the fully
  flat form needs the leaf order plus block spans (splicing never moves a leaf, so the
  `mergedIndex` arithmetic collapses to leaf indices) and is left for a later pass.

- **No braces in the emitted C++: the inference now types the shapes it used to leave
  open (T57).** The emitter's only source of a bare `{` in a body was the C2362
  fallback - a declaration whose scope a jump would skip. It could not *hoist* such a
  declaration because the type was not known (`auto x;` is not a declaration in C++),
  so it declared in place (`auto x = value;`) and opened a block around it. **30**
  declarations in the compiler's own output took that path, from exactly three shapes,
  all of them gaps in the lowering-time inference rather than anything the emitter got
  wrong:

  - **a static constructor** - `Opt<T>.none()`, `Opt<T>.some(x)`, `Res<T>.ok(x)`,
    `Res<T>.err(m)` (18 of the 30). Nothing *declares* these forms: `Type.name(...)`
    lowers to `Type::name(...)` syntactically, so the result type has to be stated in
    the inference, and it is now stated per name - the four the spec spells in
    `specs/core-types.md`, each answering the type it is qualified by. Deliberately
    *not* a blanket "a static form answers its own type": `EnumType.fromInt(n)` answers
    `Opt<EnumType>` (`specs/declarations.md`).
  - **a `Res<T>` field read** - `result.Value`, `parsed.Error` (11 of the 30). The
    inference checked the spelling `specs/core-types.md` documents (`value`/`error`),
    but the RTL's own fields are `Value`/`Error` and the emitter only *remaps* the
    lowercase pair (`Codegen.kt:3442`) - a name it does not remap is emitted as written
    - so the sources use the capitalized one and it never matched. Both spellings type
    now. (The dual spelling is a wart; the spec and the sources disagree, and this
    records the reality rather than changing the language.)
  - **calling a value** - `predicate(c)`, `rest(c)` where the parameter is
    `CharPredicate`, a `typealias` for `(Char) -> Bool` (2 of the 30). An indirect call
    answers the callable type's return type, resolved through the alias exactly as the
    emitter resolves it (`resolveAlias`).

  Result: **30 blocks -> 0** in the emitted compiler, and the IL is cleaner for it -
  `DeclareInit` ops **64 -> 7** (only the `for` lowering's own typed locals, none
  crossed), every remaining declaration hoisted to the top of its body. Measured:
  `./simse.exe --root src` **750/769 -> 731/738 ms** (`bun tools/bootstrap.js`), so
  the hoisting costs nothing here.

  Sample-first, as asked: `stress/flat-blocks` is the case that pins all three shapes
  (two early returns of the same `Opt<Int>.none()` that the fold merges, a `Res<Str>`
  field read, and a `size()` result), 0 blocks, run end to end by `bun tools/stress.js`.
  One golden changes on purpose: `tests/golden/program_expr.kt.cpp.expected` (a
  `Res<Int> _sm_expr1;` hoisted, its `auto` declaration becoming an assignment).

  Verified: both configurations rebuild clean, the five differentials are byte-identical,
  T23 is byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js` **33/33** on
  all three compilers, the two rings emit the compiler byte for byte, and
  `bun tools/bootstrap.js` reports the fixed point byte for byte (36688 lines, 1.12 MB).

- **The pointer form of `for` used where a loop was copying its element (T58).** Four
  index walks in the compiler's own sources handed each element to the body *by value*
  - `val attr: AstNodeAttribute = like.attributes[i]` - so every iteration paid for a
  copy of an aggregate:

  - `simNameAttrs` (`src/linear/Simplify.kt`) - and this one copied **twice** per
    element, because the `else` branch then put the copy into the result list. It is now
    `for (*attr in like.attributes)` with an explicit `attrs.append(copy(attr))`, so the
    copy that remains is the one the result list actually needs (and the `Name` match
    copies nothing);
  - `exprReplaceRole` (`src/linear/ExpressionLowering.kt`) and its sema twin
    `semReplaceRole` (`src/sema/TypeInfer.kt`) - `for (*child in existing)` with
    `kids.append(copy(child))`;
  - `parseSkeleton`'s token walk (`src/skelparser/SkeletonParser.kt`) -
    `for (*token in tokens)` with `addTerminalChild(copy(token))`.

  What the pass has to do, since it is not a find-and-replace: the pointer form makes the
  binding a `*T`, so in the body `*x` (which was the address of the *copy*) becomes `x`
  (the pointer now in hand), and a use that needs a `T` becomes `copy(x)`. The compiler
  reports every one of those as a type error (`cannot convert from 'AstXmlNode' to
  'AstXmlNode *'`), so the work is convert -> build -> fix, one loop at a time - which is
  also why each `copy(x)` is worth reading as a confirmation that the copy is intended.
  A loop is only a candidate when the index is used nowhere else in the body, the
  container is not touched in the body (the pointer form holds the container, the index
  form re-reads it), and the binding is never assigned (with the pointer form that would
  write the element instead of a copy). Roughly a quarter of the loops shaped like this
  in the tree pass those three tests; the rest read the container again or use the index
  for something else, and need a per-loop decision.

  Measured: interleaved A/B, 13 pairs, 724.1/764.5 ms -> **712.3/742.3 ms** (~1.6% at the
  minimum, ~2.9% at the median); `bun tools/bootstrap.js` 731/738 ms -> **717/725 ms**.
  Four loops is a small slice of the compiler, so the per-loop share is small too - the
  point of the record is the shape and the rules, not the total.

  Verified: both configurations rebuild clean, the five differentials are byte-identical,
  T23 is byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js` **33/33** on
  the self-hosted and hand-written rings, no golden changed (the change is in the
  compiler's own sources, so the fixtures' emitted C++ is untouched), and
  `bun tools/bootstrap.js` reports the fixed point byte for byte.

- **The IL is a strict bytecode now: one instruction is one operation over declared,
  typed slots (T59).** The instruction list was *already* one operation per instruction,
  but a slot the extractor had synthesized for a position the statements did not hold in
  a slot of its own - a read's base, a call's receiver - carried **no type**, so the
  backend folded it: the whole expression went back inline at its single use, and the
  emitted C++ computed several operations in one statement (`_sm_expr1 = items[i].n;` is
  an index and a field read). The fold had also become load-bearing for *correctness*
  rather than text: a `GetIndex` temporary stood in for a place, and only the re-inlining
  made the address the right one.

  What changed, in both rings:

  - **The type rules answer about one expression** (`sema::typeOfExpr` /
    `semTypeOfExpr`, new): the same rules the pass applies to a whole body, asked with an
    explicit name environment - the extractor's flat frame - so a slot the extractor
    synthesizes gets the type a declaration could have spelled.
  - **A typed synthesized slot is declared with the frame**: its `Declare` goes to the
    top of the instruction list, exactly where `hoistSlots` puts the lowering's own slots,
    so a body is one block of declared registers, no jump can cross a declaration, and
    the emitted C++ keeps T57's *no braces* (0 blocks in the compiler's own output).
  - **A read's base is a place instruction**: `IndexAddr`/`FieldAddr` write the address
    of the place (`&items[i]`, `&self->source`) into a `*T` slot that is declared and read
    by name - so a read copies no aggregate and a call that mutates its receiver reaches
    the original. A base whose *value* is already a handle needs no address (the handle is
    the base); an *unnameable* base keeps the value form, because the address of something
    whose type is unknown is not a thing the emitted C++ can spell.
  - **New opcode `GetStaticAddr`** (`dst = &<name>`): `*static` is the address of the
    static, not of a copy of it. (`*reservedWordTable` had been returning the address of a
    local copy - the fold hid it, because the copy was never materialized.)
  - **`Deref`'s operand follows the place/value rule**: a `Member`/`Index` chain that is an
    inline value is a place (`*items[i]` is `&items[i]`); a call's result is a value, whose
    address is taken at the call.
  - **The backend does not inline anything**: a typed slot's text is its name, a typed
    declaration is `T name;` where the frame put it, and the *only* fold left is a slot
    with no type at all - 25 over the compiler - declared where its single definition is
    (`auto x = <value>;`), with the C++ scope rule ([stmt.dcl]/3) applied at that position.
  - **A machine's class reaches the type rules** (`IlFunction::selfDecl`,
    `sema::Body::selfDecl`): the lowering built it, so `this._sm_self` types as `*List<T>`
    instead of nothing - which is what had made a prelude machine's `size()` call take the
    member-call path with a dereferenced receiver (`(*this->_sm_self)->size()`).

  Measured over the compiler's own tree: 537 bodies, 37,132 instructions, 1,636
  synthesized slots of which **25 untyped** and **14 folded** (was 845 / 637); 949
  `FieldAddr`, 216 `IndexAddr`, 9 `GetStaticAddr`. The published bootstrap goes 36,696 ->
  **40,943** lines (1.12 -> 1.26 MB) and the two transpiles cost more - the
  address of every place is now a declared slot rather than an expression the emitter
  rebuilt: `--root src` **805/808 -> 859/863 ms** self-hosted, **178/187 -> 198/200 ms**
  hand-written; the `cl.exe`-only compile of the published file 15.26 -> **15.51 s** and the
  compiled bootstrap reproduces itself in 862 ms (full cycle 16.37 s). Programs behave
  identically (the whole corpus and the suite agree on the output); what changed is the
  *shape*: the emitted C++ is one operation per statement.

  Verified: both configurations rebuild clean, the five differentials are byte-identical,
  T23 (`simse_out1.cpp` == the stage-1 regeneration) is byte-identical, `simse_tests.exe`
  **56/56**, `bun tools/stress.js` **33/33** on the self-hosted ring *and* on the
  hand-written one, the two rings' IL dumps are byte-identical over `src` (40,136
  lines), and `src/simse_bootstrap.cpp` was regenerated with
  `bun build.js --release --out ...` so `bun tools/bootstrap.js` reports the fixed point
  byte for byte.

  Two goldens change on purpose (`tests/golden/for_iteration.kt.cpp.expected`,
  `tests/golden/lambda_scopes.kt.cpp.expected`), and one behavioral bug was caught while
  landing it: a static *read* into a typed slot is a copy, so `names.append(x)` appended to
  the copy and `names` stayed empty (`stress/statics`) - the reason a static used as a base
  is `GetStaticAddr`.

  Docs updated with it: `impl_specs/linear-il.md` (the instruction table, the corpus
  numbers, the codegen rules, the capabilities table), and the published numbers in
  `docs/getting-started.md`, `docs/how-it-works.md`, `docs/state-of-the-field.md`
  (15,040 source lines, 56 tests, 33 stress cases, the bootstrap block above).

- **The generated constructors stop copying their arguments (T60).** The `_make_<Name>`
  factory is the one call boundary the emitter owns (a user function's parameters are the
  language's value semantics, and the RTL natives already take `const T&`), and it was the
  worst of them: every non-scalar argument was copied **twice** - once into the parameter,
  once into the field - so constructing a `data class` with four `Str` fields allocated
  eight times. The factory now moves what it built the aggregate out of:

  ```cpp
  // before                                   // after
  ns1_Rec ns1__make_Rec(Str a, Str b, ...) {  ns1_Rec ns1__make_Rec(Str a, Str b, ...) {
      return ns1_Rec{a, b, c, d};                 return ns1_Rec{std::move(a), ...};
  }                                           }
  ```

  That is the RTL's own idiom - `AstXmlNode(AstNodeKind, AstNodeCategory,
  List<AstNodeAttribute>, Array<AstXmlNode>)` takes by value and moves into its fields - and
  it is strictly better than the two shapes it replaces: a temporary argument costs no copy
  at all (it is elided into the parameter) and an lvalue costs exactly the one copy value
  semantics require. `T&` parameters were the first idea and are wrong (they cannot bind a
  literal or a temporary); `const T&` also removes the second copy but *forces* one for a
  temporary, so by value plus a move dominates both. Scalars, enums and raw pointers ride in
  a register as before.

  Measured, and the honest answer is two different numbers. On the **compiler's own
  workload it is not measurable**: interleaved A/B of two release boot binaries over
  `--root src` (12-14 pairs each) reported 857.6/867.0 -> 847.0/858.8 and
  864.7/880.0 -> 860.9/876.3 ms - a consistent sign, but inside the machine's wobble - and
  the reason is the RTL: the compiler's own values are small enough to live in the inline
  buffers (`List<T>` is `SmallVector<T, 4>`, `Str` holds 23 characters inline), so their
  copies never allocate. Where it *does* show is a construction-heavy program whose values
  are past the inline buffers: 2,000,000 constructions of a `data class` with four
  32-character `Str` fields, the two emissions compiled with `/O2` and interleaved
  (10 pairs) - **306.2/311.4 -> 168.1/170.0 ms** (~1.8x, half the allocations), identical
  output. So this is a win for a *user's* value-heavy program, not for the compiler.

  Verified: both configurations rebuild clean, the five differentials are byte-identical,
  T23 is byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js` **33/33** on the
  self-hosted ring and the hand-written one, and `src/simse_bootstrap.cpp` regenerated so
  `bun tools/bootstrap.js` reports the fixed point byte for byte (41,066 lines, 1.26 MB).
  No golden changed: the fixtures' data classes are scalar-only, so their emission is
  identical (and so is every `expected.cpp` in the corpus).

### Note: the shape of a lookup like this

Worth recording because the first attempt at T39 got it wrong in four ways the
compiler *did* catch and one it could not:

- `view[0]` - a data class has no indexing; `StrView` reads through `at(0)`.
- `entry[0]` is fine when `entry: *Str` (`Str` has indexing; `*Str` derefs), but
  `entry.len` is not: `len` is `StrView`'s field. Use `size()`.
- passing a `*Str` to `startsWith(text: Str)` is a type error *and* the copy the
  change was meant to remove; hence `startsWithPtr`.
- `continue` before the loop's `i = i + 1`: the compiler cannot see it, and the
  lookup spins forever. Increment first, then `continue`.

- **A call packs its trailing arguments, and a list has a literal (T61).** The one
  thing a Simse program could not do in one instruction was build a small list: every
  element was an `append`, so `val keywords = ["static", "var", "val"]` was three calls
  and three growth checks - and a function wanting "all the rest" of its arguments
  (`format(shape, items...)`) could not be written at all. Both are now the same
  instruction, `Pack` (`impl_specs/linear-il.md`): the IL's `newarr` + fill.

  - **A callee whose last parameter is a list packs.** `fun addAll(values: *List<Int>)`
    called as `addAll(1, 2, 3)` builds one list of three elements; `sum(6, 7, 8)` with a
    by-value `List<Int>` packs too. In the extractor, not the parser: the arguments are
    already extracted into slots there, the frame is flat, and the pack is one more
    instruction over slots that exist.
  - **The counted forms are deliberately excluded** (`&List<T>`, `PList<T>`, which are
    the same `std::shared_ptr<List<T>>`): a packed list is a throwaway temporary, so a
    control block plus a reference count that drops at the end of the same statement
    would be cost with no use. `sum(1, 2, 3)` against a `&List<Int>` parameter is the
    arity error it always was (`stress/diagnostic-pack-counted`), and the zero-copy
    spelling is the borrow.
  - **One argument for one parameter is the list itself** - `addAll(*xs)` passes it and
    builds no one-element list of a list - which is what tells `addAll(*xs)` from
    `addAll(1)` when both have one argument. An argument whose type the rules cannot name
    leaves the call exactly as it was.
  - **`listOf<T>(a, b, c)` is the literal**, the same instruction spelled directly. Since
    `List` is `SmallVector<T, 4>`, a literal of up to four elements stores them in the
    inline buffer and allocates nothing: one construction, no growth, no heap. It is
    *not* the type's own name doing double duty: `List<T>(...)` stays the RTL's
    construction, which is a **count** (`List<Int>(3)`, `List<Bool>(4, false)`), so a
    literal can never be mistaken for a size. Written without type arguments,
    `listOf(2, 3, 5)` takes its element type from the first value. The prelude declares
    it (`native("simse_listOf") fun listOf<T>(values: *List<T>): List<T>`) so the
    checker and the type rules have a signature to read, and the extractor emits the
    `Pack` into the call's own destination instead of a call.
  - **A call argument's handle is inferred** (`specs/functions.md`, "Handles at a
    call"): a `*T` parameter accepts a `T` argument (its address - so an API can change
    `fun f(xs: List<Int>)` to `fun f(xs: *List<Int>)` and every existing call keeps
    compiling, and stops copying), a by-value parameter reads through a `*T`/`&T`
    argument, and `&T` boxes a copy of what it is given. Types that are not the same are
    not converted (`List<Int>` against `*List<Str>` is the type error it always was),
    and a `*T` *binding* still writes its `*`.
  - **A member call resolves by its receiver, and an ambiguous name resolves to
    nothing.** `callTarget` (the extractor's window on the program's declarations, the
    same rule the checker applies) now unifies the receiver's type, because two types
    may each have a method of the same name - `Analyzer.exprType(expr: *AstXmlNode)` and
    `IlExtractor.exprType(e: AstXmlNode)` both exist, and a name is not a declaration.
    That was harmless while the lookup only decided packing; with the argument
    conversion it decided *types*, so it had to become exact.
  - **The RTL's count constructions stay as they were** - `List<T>(n)` and
    `List<T>(n, value)` - and `Array<T>(n)` keeps its count construction too (an array
    is fixed-length, so a count is what it is built from - `specs/built-in-types.md`).

  Measured over the compiler's own tree (`bun tools/_il_report.mjs`): 545 bodies,
  38,151 instructions, **18 `Pack`** (the sources' own list literals - `listOf<IlSignature>`
  in `LinearForm.kt`, `listOf<Str>` in `Scanner.kt`, `listOf<AstNodeAttribute>` in
  `Parser.kt`, ...), 1,595 synthesized slots of which 93 untyped (a `for`'s machine slot
  is one, so the count moves with the number of `for` loops) and 15 folded. The published
  bootstrap goes 41,066 -> **42,633** lines (1.26 -> 1.31 MB) and self-transpiles in
  **1078/1113 ms** (was 847/858 on the T60 tree with the smaller source), the hand-written
  ring in 240/246 ms (`cl.exe`-only compile 17.0 s, the compiled bootstrap reproduces
  itself in 1101 ms, full cycle 18.13 s) - the rings' *ratio* is unchanged at **4.5x**,
  which is the number that does not move with the machine's load. This is a *user*
  feature: the compiler itself packs nothing, so its own throughput is not the
  measurement that matters.

  Verified: both configurations rebuild clean, the five differentials are byte-identical,
  T23 is byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js` **35/35** on
  the self-hosted ring and on the hand-written one (with the new `pack-args` case, and
  `diagnostic-pack-counted` asserting the counted form is still refused), and
  `src/simse_bootstrap.cpp` regenerated so `bun tools/bootstrap.js` reports the fixed
  point byte for byte. No golden changed.

  Docs updated with it: `specs/functions.md` ("Packing the trailing arguments"),
  `specs/containers.md` ("Constructing a list"), `impl_specs/linear-il.md` (the `Pack`
  row, the corpus numbers).

- **The compiler's own Simse sources were migrated to the new vocabulary (T61, same
  change).** With the literal and the packing rule in hand, the `.kt` ring was swept
  file by file for three shapes: a local list built by consecutive `append`s (a literal
  now), an `if`-chain testing one local against values (a `when` now), and an index walk
  `while (i < C.size())` whose element is used as a place (`for (*item in C)` now). 29
  conversions in the small files, 14 in `LinearForm.kt`, 11 in `Parser.kt`, 6 in
  `Codegen.kt`, 16 in the sema pair, plus `Simplify`/`Yield`/`Linear`/`ExpressionLowering`
  - and the refactor is *why* the emitted compiler now carries 18 `Pack`s. The rules
  that kept it safe are worth keeping: the `when` subject must be a plain local that no
  arm assigns to (the lowering evaluates it once, an `if`-chain re-reads it); the pointer
  `for` is for a container the body does not mutate, with an index used *only* to index
  it, and only where the element is used as a *place* (`*C[i]` becomes the loop variable
  itself - a leftover `*` on a pointer is the one bug this pass produced, and the
  generated C++ caught it: `xmlAttr(*field, ...)` on a `*AstXmlNode`). Nothing outside
  `src/**/*.kt` changed in the sweep.

- **The value/handle conversion got its second half, and `xmlAttr` became a borrow (T62).**
  The conversion table was already what a call argument and a binary operand asked for; the
  destination-driven half was missing, so a `*T` could not be *returned* or *assigned*
  where a `T` was wanted. Now `Codegen`'s `needsReadThrough` (and its `Codegen.cpp` mirror)
  reads the spelling off the two types - a `*T`/`&T` where the destination slot, the
  returned type, an assignment or a file-level `var`'s declared type is a `T` is
  `*(x)` - which is what lets an accessor hand back a borrow. `ns2_xmlAttr` returns `*Str`
  (the attribute's own storage, or the shared `xmlMissingAttr` for a missing one) instead of
  constructing a `Str` per call, and its ~250 callers did not change: the positions they
  read it in ask for a `Str`. Three correctness fixes came with it: the emitter's
  `inferType` for `*x` is the *type-directed* rule the type pass already used (a pointer
  operand's `*x` is a load, not another address - the old guess spelled `*(*stmt)`), and a
  binary operation whose *both* operands are handles of the same pointee reads both through
  (`xmlAttr(a, Name) == xmlAttr(b, Name)` is a string comparison - pointer equality there
  silently broke `semaUnifyReceiver`, which the sema differential caught), and the type
  pass's rule for `a op b` is the left operand *as a value*, so the slot the extractor
  declares for it is a `Str`, not a `*Str`.

  `copy(...)` is still spelled by hand where the destination's type cannot be read: a
  container of `Str` (`names.append(copy(xmlAttr(param, Name)))`) and a native extension's
  type parameter (`Dictionary<K, V>.has(key: K)` - the extension's parameters are not in
  the facts, so the extractor cannot resolve `K`). Closing that gap is the follow-up - and
  T65 is that follow-up: both shapes convert now, and no `copy` is left in the ring.

  Measured (`tools/_bench_ab.mjs`, 7 interleaved runs, same input): self-transpile
  **1000.8/1026.9 ms** against the pre-change compiler's **1068.5/1090.3 ms** (min/median)
  - about 6%, not the 33% the profile's `ns2_xmlAttr` row suggested (that row's *total* CPU
  includes its callers). `bun tools/bootstrap.js` now reports the fixed point byte for byte
  at **1021 ms** self-transpile, 254 ms for the C++ ring.

  Verified: both configurations rebuild clean, the five differentials are byte-identical,
  T22/T23 pass in both, `simse_tests.exe` **56/56**, `bun tools/stress.js` **40/40** on the
  self-hosted ring and on the hand-written one, and `src/simse_bootstrap.cpp` regenerated
  so `bun tools/bootstrap.js` reports the fixed point byte for byte. No golden changed.

  Docs updated with it: `specs/memory-model.md` ("Automatic dereference": the operand rule
  with two handles, and the value positions a destination's type spells) and
  `impl_specs/linear-il.md` ("The conversion": the destination-driven spelling, the
  borrowing accessor, and why the two operand sides had to agree).

- **The parser's token-text helpers borrow the text they compare (T63).** `checkText`,
  `matchText` and `expectText` take `*Str` instead of `Str`, the closest the `.kt` ring can
  get to the hand-written ring's `const char *` (`Parser.cpp`): the token text is read, never
  kept. Measured **neutral** (`tools/_bench_ab.mjs`, 7 interleaved runs: 1011.5/1033.4 ms
  against 1023.1/1032.8 ms), because the copy is *conserved*, not removed: a name argument
  no longer copies at the call (`&x`) but the comparison in the callee materializes the
  pointee into a slot (`_sm_base1 = *(text)` - the `*T -> T` row), and a literal argument
  now needs a `Str` slot built for its address (`_sm_base3 = __sm_stringTable[40];
  _sm_base2 = &_sm_base3;`) where it used to ride the instruction as a pool operand.

  What would make the pattern pay is **folding the read-through into its single use**: the
  slot a conversion writes is written once and read once, next to each other
  (`readThrough` then the operation that asked for it), so a backend could print `*(text)`
  at that one use - `peek().text == *(text)`, no copy at all - the way it already folds an
  untyped slot. That is the extension to the folding rule, not a new rule.

- **`Str` grew the two operations a joiner wants (T64).** `reserve(count)` (the emitted
  `simse_str_reserve`, a hint that grows the buffer once) and `appendStrPtr(value: *Str)`
  (an append of a *borrow*, the `Ptr` convention `StrView.startsWithPtr` already keeps), and
  the compiler's three joins now use them: `cgJoin`/`cgJoinChar` (Codegen), `ilJoinList`
  (LinearForm, whose `out = out + part` rebuilt the whole buffer per part) and
  `semaTypeTextList`, plus the two rings' `ilTypeText` builders, which now write into one
  reserved buffer instead of a `name + "<" + joined + ">"` chain of three.

  The shapes measured, over 256 parts x 40 chars (a 10 KB result) and 1024 x 200 (200 KB),
  as a standalone program (`stress/.work/repro2`, `nowMillis`, checksummed so nothing is
  optimised away):

  | accumulation | 10 KB, 500 joins | 200 KB, 100 joins |
  | --- | --- | --- |
  | `out = out + part` | 98 ms | 2819 ms |
  | `appendStrPtr` in place | 9 ms | 32 ms |
  | `appendStrPtr` + `reserve` | 13 ms | 15 ms |

  So the *in-place* append is the win (10x on small parts, 88x on large ones) and
  `reserve` pays exactly on the large result (2x there) and costs a little on the small one
  (the exact-size allocation and the extra pass that measures it beat what the doubling
  saved). The compiler's own joins are all in the small column, and the self-transpile A/B
  is neutral (1131.3 -> 1132.8 ms median, 7 interleaved runs) - the joins are a small share
  of the emitter's work; what they are for is the *shape* the language should offer.

  Two latent bugs surfaced on the way, both reported rather than fixed here (neither is on
  a path the compiler's own sources take): a `main` whose parameter is named `argv` emits
  `int main(int argc, char** argv)` with a local `List<Str> argv` of the same name
  (uncompilable C++), and a *plain* function whose name collides with a `native fun`
  extension picks up the extension's return type - `fun find(parts: *List<Str>, index: Int):
  *Str` typed as `Int`, from `Str.find`'s signature - because the emitter records an
  explicit-`this` native's receiver as *empty*, so `functionReturn` treats it as a plain
  function. (The second one is fixed by T65, below; the `argv` one still stands.)

- **`fmtStr`, and the conversion covers the parameters a call cannot type - so the
  compiler's own ring spells no `copy` at all (T65).** Two changes that share one root: what
  a *destination's* type decides, the extractor should emit, and nothing a program writes
  should have to say it twice.

  `fmtStr(fmt: *Str, items: *List<Str>): Str` is the fixed-shape joiner
  (`simse_fmtStr` in `src/rtl/listops.hpp`): the format's `|` characters are replaced, in
  order, by one item each, the length is known before anything is written (the format minus
  the points it fills, plus every item), and the result is assembled in one `reserve`d
  buffer. `Codegen.kt` writes **38** of its string chains as `fmtStr` now, the shape an
  emitter has thousands of: `fail`'s `file:line:col: msg` is `fmtStr("|:|:|: |", ...)`, and
  `exprInner`'s wrappers are `*(|)`, `(|).get()`, `simse_addressOf(|)`, `<|>`, `(*|)[|]`.
  Because it takes its items the way any pack-taking call does, the trailing arguments pack
  straight into the `*List<Str>` - `fmtStr("| |", "a", "b")`, no `listOf` to write, no `*`
  on a literal - which is the *second* thing T61 bought and the first place it reads well.

  The conversion half. T62 read the row off the callee's parameter, which left three shapes
  whose type the parameter list cannot fix (`impl_specs/linear-il.md`, "A parameter the call
  cannot type is read from the argument"): a `native fun` extension's receiver, which the
  declaration spells as an explicit `this` first parameter, so the fact's own `receiver` was
  **empty** and `callTarget` did not even see the call as a member; a bare type parameter
  (`Dictionary<K, V>.has(key: K)`), which the *receiver* binds and no argument can be
  compared against; and a construction (`AstNodeAttribute(kind, value)`), which the
  extractor sees as a plain call with a `Name` callee and no facts entry, so its arguments
  were never converted at all. The first is now `extensionReceiver`/`receiverParams`/
  `isExtensionDecl` (and the parameters a call's arguments convert against start *after* the
  receiver - what `packStart` and the pack-arity test count), the second is `isBareTypeParam`
  (a bare parameter's *form* is a value, so a handle argument is read through to the pointee
  it names itself), the third is `dataClassDecl` (the class's `Field` nodes are the "parameters"),
  and all three are mirrored in both rings. That `isExtensionDecl` also fixes the `Str.find`
  collision T64 reported: `functionReturn` skips an extension, so `fun find(parts:
  *List<Str>, index: Int): *Str` types as `*Str` again.

  With that, `copy(...)` left the ring's source entirely - **79 sites**, every one of them a
  conversion (or, on a value, the identity row) that the destination already decides. What
  the emitter produces is a strictly smaller compiler: the amalgamation goes from 45,293 to
  45,265 lines and from 945 to **931** `AstXmlNode` scratch temporaries, because a conversion
  now folds into the destination that asked for it (`self->selfType = *(selfTypePtr)` where
  it used to be a slot assigned and then read) and a no-op `copy(v)` of a value drops out
  (`receiver = (base)` becomes `receiver = base`).

  Measured with `tools/_bench_ab.mjs` (9 interleaved runs, the pre-change amalgamation
  compiled from the same sources so only the *compiler binary* differs):
  **1087.5/1103.4 -> 1075.9/1085.1 ms** min/median, and `bun tools/bootstrap.js` reports
  1080/1083 ms for the self-transpile against T64's 1131.3/1132.8. For once the win is where
  the emitters are: the loops the compiler runs most, over AST nodes that no longer get
  copied into a slot per argument.

  Verified: both rings rebuild clean, T23's two-step bootstrap is byte-identical, T22's
  emission differential is unchanged, `simse_tests.exe` **56/56**, `bun tools/stress.js`
  **40/40** on the self-hosted ring and **40/40** on the hand-written one,
  `src/simse_bootstrap.cpp` regenerated so `bun tools/bootstrap.js` reports the fixed
  point byte for byte in *both* configurations (release 45,266 lines/1.38 MB, debug with
  assertions on - which is what would have caught an aliasing mistake), and no golden
  changed. A structural diff of the two amalgamations (slot names and string-table indices
  erased, 632 functions on each side) shows 27 functions differing, every difference one of
  three shapes: a dropped no-op `copy`, a folded temporary, and a read-through inlined at
  its single use - no type, callee or operator moved.

  Docs updated with it: `specs/built-in-types.md` (`fmtStr` beside `reserve`/`appendStrPtr`),
  `specs/memory-model.md` ("Extraction": the operation is what the extractor emits, not what
  a program writes) and `impl_specs/linear-il.md` ("The conversion": the three parameter
  shapes, and the type itself is never inferred).

- **The type questions borrow the frame, and the pipeline's scans read nodes in place
  (T66).** The `.kt` ring was 3.8-4x the hand-written one; it is **2.8x** now
  (`tools/_bench_ab.mjs`, 9 interleaved runs on the same tree: **1247.5/1289.2 ->
  885.1/919.1 ms** min/median against the C++ ring's 314.3/323.6 ms). What the copies cost
  was measured first, not guessed: the RTL's `SmallVector` copy constructor was instrumented
  (a size bucket, plus a phase tag the ring sets around each stage) and one self-transpile
  turned out to copy **6.78M lists / 18.8M elements**, of which **6.20M lists / 17.0M
  elements are `List<AstNodeAttribute>`** - i.e. `AstXmlNode` copies, each one deep-copying
  up to four attributes and their `Str`s. So every change below is "copy less", and the
  phase tag said where: 6.5M of the element copies sat in `linLowerForEmission`, 6.0M in
  `linFinishForEmission`, 3.1M in the IL extractor.

  The largest single site was the extractor's type question. `SemInfer.typeOf` re-seeded the
  caller's frame into a new scope *per question* - one dictionary insert per name, per
  question - which the phase tag measured at **258 of the 361 ms** the extractor spent in
  `semTypeOfExpr` (11,247 questions, ~23us each, on frames of a few dozen names). `SemInfer`
  now has a `baseScope`, the *outermost* scope, **borrowed** from the caller (`typeOf`
  assigns the pointer); everything the inference marks still lands in a pushed scope above
  it, so shadowing is unchanged. The same pass rebuilt the extractor's frame dictionary from
  scratch whenever a slot was added (`frameChanged` -> a full walk of `out.vars` at the next
  question - 66 ms); `addVar`/`setSlotType` now insert the one entry (`frameAdd`), which is
  sound because the frame is append-only. Together: **361 -> 24 ms** in the type questions
  and **483 -> 140 ms** in `ilExtractUnit`.

  Then the scans that copy a block's statement list just to read it: `linJumpsTo` (run once
  per label of a body, so its `linBlockStmts` copies were quadratic-adjacent) and
  `linStmtCrosses` now walk a block's `Body` children in place (`linStmtJumpsTo`), and the
  simplifier's prune/label passes and the slot hoisting bind the statement they are looking
  at as `*AstXmlNode` instead of a value (a value binding *and* the append copied every
  statement twice per pass). In `ExprFlattener` a statement nothing was rebuilt under is
  passed on as it is, instead of being rebuilt through `exprReplaceRole` (which copies every
  child of it) - and the parser hoists `parsePostfix`'s argument list out of the `while`,
  clearing it per call, and builds a call's callee+arguments as **one** children array
  (`roleOf`) where `attach`-per-argument rebuilt the array per child.

  Unchanged on purpose: everything about *what* is emitted. The strongest check is
  structural - the pre-change compiler binary and the post-change one transpile the same
  `src` tree to **byte-identical** C++ (`cmp`), and the differentials, the two-step
  bootstrap and the goldens agree. Two later attempts were reverted for failing exactly that
  check, and they are the two things worth knowing before trying this again: a `flat` that
  returns the original node when nothing under it was bound (it changes which expressions
  get bound, because the rebuild is also what decides *what* a bind sees), and an early-out
  in `linHoistSlots` (neutral in time, so it was dropped rather than kept).

  Verified: both CMake rings rebuild clean (five differentials byte-identical, T23's
  two-step bootstrap byte-identical), `simse_tests.exe` **56/56**, `bun tools/stress.js`
  **40/40** on the self-hosted ring, and the amalgamation the release build emits is
  unchanged.

- **A call on `this` passes the receiver, not the address of a dereference of it (T67).**
  The T47 rule ("a value receiver is `T* self`") made `receiverArg` take the receiver
  expression's *address*, which for the bare `this` came out as
  `ns1_ilEmitOpsChecked(simse_addressOf((*self)), il, level)` - a dereference followed by
  the address of the dereference, i.e. `self`, spelled the long way, at **1,741** call
  sites in the compiler's own emission. It copies nothing (`*self` is an lvalue, so
  `simse_addressOf` binds the referent and returns it), but it *reads* like a copy of the
  whole receiver in the artifact that is supposed to be read by hand, every time a method
  calls another on itself.

  The emitter now special-cases the one receiver that already *is* the address: a bare
  `this` with a value receiver is passed as `self` (C++'s `this` inside a closure class)
  by the new `selfPointer()`, in both rings and in both places the language spells the
  receiver's address - the call (`receiverArg`) and the borrow `*this` (`ExprDeref`). A
  receiver that is a *place* is untouched: `counter.twice()` is still
  `ns1_twice(simse_addressOf(counter))` and `holder.counter.bump()` still takes
  `&holder.counter`, which is `stress/pointer-place`'s rule from the other side.

  Neutral in time (`tools/_bench_ab.mjs`, 9 interleaved pairs: 791.1/801.6 -> 799.6/808.2
  ms - the fix was never about a copy, since `&(*p)` folds to `p`); the change is in what
  the output *says*. Covered by the new `stress/receiver-shapes` (`expected.cpp` pins the
  four spellings: a self-call, `*this`, a local, and a field), which is also the corpus'
  first case with a method call on `this` - that gap is why no golden moved when the
  emitter changed.

  Verified: both CMake rings rebuild clean (T22 byte-identical, T23's two-step bootstrap
  byte-identical), `simse_tests.exe` **56/56**, `bun tools/stress.js` **41/41** on the
  self-hosted ring and **41/41** on the hand-written one, and `src/simse_bootstrap.cpp`
  regenerated so `bun tools/bootstrap.js` reports the fixed point byte for byte.

- **The ring's remaining index walks iterate by pointer (T68).** `for (*x in xs)` binds the
  *element* - one pointer, no copy - where `while (i < xs.size())` with `val x: T = xs[i]`
  copies a value per iteration, and `for (x in xs)` copies one too. The ring already used
  the pointer form in most places (all 27 `for` loops in `Codegen.kt`, the statement walks in
  `Simplify.kt`); this is the rest of it, chosen by the same rule the guide states - the
  container is read-only in the body, the element is only read (or used as a place), and no
  pointer escapes the loop - which is what makes the copy-free form safe: a pointer into a
  list whose storage moves under an append, or one that outlives the walk, is the bug this
  rewrite can produce.

  The ones that were *hot*, not just tidy: the scanner's rule walk (`nextToken` bound one
  `TokenMatcher` per rule per token position - the ring's innermost loop); the renamer
  (`SimRenamer.rewrite` took its node **by value**, so the shadowing pass rebuilt every node
  of every body after copying it, and `renamedTo` bound a `SimRenameScope` by value, which
  copies the `Dictionary` a scope holds, once per name node of the body); the two overload
  scans in `Sema`, which bound a candidate declaration per call; and the extractor's
  `typeIndex`, which bound the type node it was about to read. The rest (`collect`,
  `emitTypes`, `emitForwardTypes`, `emitStatics`, `emitStaticInit`, `emitDataClass`,
  `emitEnum`, `emitEnumConversion`, `emitNativeDeclarations`, `collectProgramNames`,
  `beginScope`, `emitFunction`, `ilFunctionFor`, `registerMachineType`, `emitMachine`,
  `signatureText`, `lambdaOf`, `readFileAsTokens`) are once-per-program or once-per-body
  walks: nothing measurable on their own, kept because a value copy of an `AstXmlNode` (or
  of a struct holding one) in the ring's own source is exactly what T66 spent its effort
  removing.

  Measured: a compiler built from the same tree with only the style difference
  (`tools/_bench_ab.mjs`, 25 interleaved pairs) **777.5/811.1 -> 758.8/781.1 ms** min/median
  (~2-4%), and the emitted C++ is **byte-identical** - the strongest check for a change like
  this, because the two compilers read the *same* sources and only their own code differs.
  Verified as usual: five differentials byte-identical, T23's two-step bootstrap
  byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js` **41/41** on both rings,
  and `src/simse_bootstrap.cpp` regenerated with the fixed point byte for byte.

- **`fmtStr` fills a matched shape only (T69).** The operation's contract had two edge cases
  ("with no `|` left the remaining items are appended, and with no item left the rest of the
  format is appended verbatim"), and they cost a branch and a `min` in a function the emitter
  calls for every shaped line it writes. The shape a *fixed format* writes is **one item per
  `|`**, and that is now the only one the operation handles: the point count is compared to
  the item count up front, and anything else - a mismatch, or no item list - comes back as
  the format itself, unfilled, rather than half-filled. `simse_countChars` is the helper that
  makes the check (one scan of the format, which the removed `points` loop did anyway), and
  the write pass behind it is one loop with no per-point condition.

  The assumption was checked, not assumed: all **38** literal `fmtStr(...)` call sites in the
  ring pass exactly one item per `|` (a scratch scan over `src`), and the compiler built
  with the change emits **byte-identical** C++ to the one built without it - which is what
  makes "the shape always matches" a fact about the ring rather than a hope. Measured
  **neutral** (`tools/_bench_ab.mjs`, 25 interleaved pairs, the CMake libraries rebuilt on
  each side so both link a matching header: 834.7/890.8 -> 842.4/881.6 ms) - the branches it
  removes were never the cost; what the change buys is a function with no edge cases in it.

  Docs updated with it: `specs/built-in-types.md` (the shape, and what a mismatch gets),
  `src/rtl/rtl.kt`'s prelude comment, and the header's own comment. Verified: both CMake
  rings rebuild clean (T22 and T23 byte-identical), `simse_tests.exe` **56/56**,
  `bun tools/stress.js` **41/41** on both rings, `src/simse_bootstrap.cpp` regenerated with
  the fixed point byte for byte.

- **`min`, `max` and `fmtStr` are written in the language now (T70).** The RTL's
  *operation* layer is moving off C++ where it can: a prelude `fun` **with a body** is
  emitted by the compiler for both rings and only when a program reaches it
  (`reachesPreludeBody`), which is how `List<T>.iter` already worked. What decides a
  candidate is not taste but a grep - a native whose only reference is the header that
  defines it has no C++ caller left:

  - `simse_fmtStr` went first (the user's example): the body is `charAt` + `append` +
    `appendStr` + `reserve`, all of them primitives that stay native, and the two edge
    cases of T69 stay gone. The header's `simse_countChars`/`simse_fmtStr` are deleted;
    the emitted C++ now carries `Str fmtStr(Str* fmt, List<Str>* items)` built by the
    compiler, and **the two-step bootstrap still holds byte for byte** - which is the real
    proof, because the stage-1 compiler *runs* the migrated function to produce its own
    output. Measured **neutral** (`tools/_bench_ab.mjs`, 25 interleaved pairs, CMake
    libraries rebuilt on each side: 768.7/785.8 -> 766.5/792.4 ms) - `simse_str_charAt` is
    an inline header function, so the loop the language writes folds into what the C++
    version did.
  - `simse_min`/`simse_max` became one generic each (`fun min<T>(a: T, b: T): T`), so the
    `Int`-only natives and the C++ templates behind them are gone. A generic Simse function
    is reified as a C++ template, and the ring's own `smaller<T>` experiment confirmed the
    checker accepts `<` on a bare type parameter.

  What the generic form exposed - and it is a *pre-existing* gap, not a regression in
  behaviour the old natives had: the type pass substitutes the arguments of an **explicit**
  instantiation into a call's result and nothing else (`sema/TypeInfer.kt`'s
  `functionReturn`; `sema/TypeInfer.h` says so in as many words). So `min(3, 2)` has type
  `T`, and a *member call* on it cannot resolve: `min(3, 2).toString()` emits the wrong
  native (the fallback picks the first extension named `toString` - `StrView`'s - and the
  generated C++ fails to compile, instead of a Simse diagnostic). `min<Int>(3, 2)` and
  `val n: Int = min(3, 2)` both work. Inferring the bindings from the *argument* types
  (the `semBindTypes`/`semSubstitute` pair already exists, used for extension receivers)
  is the fix, and it is the gate for migrating more generic RTL operations.

  The new `stress/rtl-simse` covers all three (nothing in the compiler calls `min`/`max`,
  so without it their bodies would never be compiled at all): the generic form for `Int`,
  `Str` and `Float64`, both instantiation spellings, `fmtStr`'s matched shape (`||`
  included) and its refusal. The migration rule and the `Span`/`StrView` verdict are
  recorded in `impl_specs/rtl-abi.md`. Verified: five differentials byte-identical, T23's
  two-step bootstrap byte-identical, `simse_tests.exe` **56/56**, `bun tools/stress.js`
  **42/42** on both rings, `src/simse_bootstrap.cpp` regenerated with the fixed point
  byte for byte.

- **`Str.isEmpty` is the language's own body, and a prelude body is emitted when a call
  reaches it (T71).** The second RTL operation off C++, and the first one with a
  **receiver**: `simse_str_isEmpty` is deleted from `strops.hpp`, and `rtl.kt` carries

  ```text
  fun Str.isEmpty(): Bool {
      return this.size() == 0
  }
  ```

  Three things the migration settled, in the order they came up:

  - **The receiver's spelling is not the pointer question it looks like.** The receiver of
    a `native` is the explicit first parameter (`this: Str`); a function *with* a body has
    to write the receiver type before the name, because only that form is marked a
    receiver - the explicit `this` is a plain parameter named `this`, so member syntax
    never reaches it (both rings; `xs.firstOrNone()` on the documented
    `fun firstOrNone<T>(this: List<T>)` of `specs/functions.md` emits the C++ member call
    `xs.firstOrNone()`), and the emitted signature is `firstOrNone(List<T>* self)` all the
    same. This is a *reported* spec/impl gap, not a decision: the parser sets
    `HasReceiver` only for the receiver-type form, while `native` extensions implement the
    explicit one in `addNativeExt`.
  - **`*Str` buys nothing here either.** `receiverParam` emits `T* self` for a *value*
    receiver and `Str* self` for a `*Str` one - the same parameter - so no receiver is ever
    copied and the pointer spelling only changes the language-visible type. (On a *plain*
    parameter it is the reverse of free: a `*Str` parameter takes an argument's *address*,
    so a literal or a temporary is first copied into a slot to have one - probed, see
    T70's `fmtStr`/the `*` argument rule.)
  - **The reachability rule had a hole, and the migration is what exposed it.** A prelude
    body was emitted only when the program also *named* the receiver's type
    (`reachesPreludeBody`), which is what keeps one container's `iter` machine out of a
    program that iterates another's. A program that never names `Str` - `"".isEmpty()` on a
    literal, or a receiver of an inferred local - therefore emitted *no* body and called
    one anyway: `error C3861: 'isEmpty': identifier not found` in the generated C++, in both
    rings. The rule now falls back to the call when *no* overload of the name is
    attributable (the whole group is emitted; an unused overload is dead but valid C++),
    and keeps the type test when one of them is - so `iter` behaves exactly as before.
    `stress/str-isempty` is the smallest program with the shape (a literal receiver, no
    `Str` type named anywhere); it does not compile before the fix.

  What it costs, measured rather than argued: the native was an `inline` header function,
  so the *call* is what changed, and the new body is a function the caller's own TU
  carries - **neutral** (`tools/_bench_ab.mjs`, 25 interleaved pairs, two passes:
  774.0/806.6 -> 769.6/805.2 and 784.3/805.4 -> 768.5/818.3 ms min/median; min is the
  readable number on this machine). The emitted code is not literally the same: a *field*
  receiver loses the read-back a native's value receiver needed
  (`simse_str_isEmpty((*_sm_base))` -> `isEmpty(_sm_base)`), and a *literal* receiver gains a
  materialized `Str` slot, which no call site in the ring has. `stress/rtl-simse` grew the
  receiver shapes (literal, local, `this.text` in a method of the program's own), and the
  ring's output is byte-identical - the two legs of the bench above emit the same file.
  Verified: five differentials byte-identical, T23's two-step bootstrap byte-identical,
  `simse_tests.exe` **56/56**, `bun tools/stress.js` **43/43** on both rings,
  `src/simse_bootstrap.cpp` regenerated with the fixed point byte for byte.

- **`Codegen.kt` split into three files, and the two resolution bugs the split exposed
  (T72).** The emitter was one 4,423-line file; it is 2,944 lines now, with the rest in
  two new files. Nothing about the emitted C++ was meant to change, and apart from the
  moves it does not - the fixed point still holds byte for byte - which is what makes the
  two findings below worth reading: both are *pre-existing*, and the second one is a
  user-visible diagnostic gap.

  - **`IlCodeGen.kt` (1,507 lines) is the instruction-list backend**: the IL's own types
    (`IlFrame`, `IlCrossing`, `IlScope`, `IlText`) and the 41 walks that spell a body
    (`dumpIl`, `ilFunctionFor`, `ilIntAt` ... `emitBodyAt`). They moved as **extension
    functions on `Emitter`** (`fun Emitter.ilEmitOps(...)`), because a class cannot be
    reopened in a second file and the emitted C++ is the same either way: an extension's
    receiver is the `Emitter* self` a class method's is, so the call sites and the symbols
    keep their spelling. The move itself was a script (find the region, dedent it, rewrite
    each signature); the whole-file diff is the proof of how mechanical it is.
  - **`CgStringTable.kt` is the literal pool as a class** (`StringTable`: `add`, `sort`,
    `count`, `entry`, `spelling`), leaving `Codegen.kt` only the *emission*
    (`emitStringTable`, which needs the emitter's output) - a literal site went from
    "has/get/format" to `this.literals.spelling(text)`, and `sortLiterals` became the
    `sort` step in `run`'s prelude. The `Cg` prefix is not decoration: the driver scans a
    module root in path order and the amalgamation defines types in that order, and
    `Emitter` embeds the table **by value**, so the file has to sort before `Codegen.kt`
    (the same rule as "a data-class field cannot name another package's type", now
    recorded for sibling files in `agents.md`).
  - **`'"'` is spelled `'\"'`** in the three char literals whose value is `"`
    (`Scanner.kt` twice, `IlCodeGen.kt` once). Same `Char`, and Kotlin's highlighter stops
    reading `'"'` as an unterminated string. The emitted C++ keeps the *source spelling*
    of a char literal, so the bootstrap carries the change (three sites).

  **Finding 1: a plain call can bind to an extension by scan order.** `linear`'s
  `ilOpComment` calls **its own** `ilOperandAt(operands, 0)` (a plain function in
  `LinearForm.kt`). While the codegen helper was a *method* of `Emitter`, nothing else
  answered to that name - `functionPackage`/`hasPlainFunction` skip methods and natives -
  but as an extension in `codegen` (scanned *before* `linear`) it became a candidate for a
  bare call by name, shadowed the linear one, and the emitted call lost its receiver:
  `ns1_ilOperandAt(operands, 0)` where the host takes `(self, operands, index)` - correct
  C++ errors, and *no* Simse diagnostic. The fix here is the narrow one: the codegen
  helper is renamed `ilOpOperand` (with a comment saying why), so the two names cannot be
  confused. The rule itself - "a bare call prefers a plain function over an extension, and
  among two plain ones the scan order decides" - is still open, and it needs both rings'
  `functionPackage`/`hasPlainFunction` (or the sema) to agree on an order that is not the
  file path.

  **Finding 2: an undefined value name is not diagnosed.** `text.find(D)` with no `D` in
  scope transpiles **clean** in both rings (exit 0) and emits `simse_str_find(text, D)`, so
  the error the user sees is C++'s `'D': undeclared identifier` - a repro is three lines
  and needs no RTL. `sema` reports an unknown *type*, not an unknown *value*, and the
  emitter's `ExprName` arm falls through to the raw name (which the RTL's open surface
  needs for a *declared* name it has not seen); a name that resolves to nothing should be a
  positioned diagnostic instead. Still open.

  Verified: five differentials byte-identical (T22 now transpiles `Codegen.kt` with
  `--module-root src/codegen` and depends on the two new files; `SIMSE_ALL_MIRRORS`
  lists them), T23's two-step bootstrap byte-identical in release *and* debug,
  `simse_tests.exe` **58/58** (56 + one `PASS source` per new file), `bun tools/stress.js`
  **43/43** on both rings, `src/simse_bootstrap.cpp` regenerated and the fixed point
  byte for byte. `tools/_symdiff.mjs` is the check that a move lost nothing: it compares
  the emitted *symbol sets* of two amalgamations, which is how the symbol changes there
  (one rename, one deleted helper, seven new definitions) were confirmed to be the whole
  of it.
  No bench claim: the window was busy - the **unchanged** C++ ring measured
  292 -> 454 ms in the same session - so an A/B there would have measured the machine; the
  refactor's runtime effect is structural (one extra call per pooled literal). The rings
  also agree byte for byte on the compiler's own sources
  (`simse_transpile --root src` vs `simse.exe --root src`), which the fixture
  differentials do not cover.

- **The string-table join, measured before it was built (T73 - the design; the substrate
  landed as T75).** The proposal: sort the pool by **decoded length first, text second**
  (longest first, so shorter literals can be found inside longer ones), join the literals
  into one text (appending only the ones that are *not* already a substring of it), store
  one `(delta-from-previous-start, length)` pair per literal as `int16` when the joined text
  is under 32K (`int32` otherwise), and rebuild the N `Str`s at startup by slicing the
  joined text. It is a sound idea, and it is the right *representation* for the next step
  - but as specified it is a measured **regression**, because the entries stay owning
  `Str`s:

  - On the compiler's own table (526 literals, 6638 decoded bytes;
    `tools/_strtable_gain.mjs` over `src/simse_bootstrap.cpp`): **344 of 526** literals
    are appended as pieces (65%), the joined text is **5762** bytes (13% of the text is
    shared), the slices cost 2104 bytes.
  - `Str` is 32 bytes (4 len + 4 cap + 24 inline), so **today's table is ~19.7 KB**
    (526 objects, including 72 literals longer than the inline capacity that allocate
    2907 bytes at static-init time).
  - Join **+ materialized `Str` entries**: the same 526 objects *plus* the joined text and
    the slices = **~23.9 KB** static (4.2 KB over today's 19.7) and the same static-init
    allocations. The joined text is *added* to the per-literal copies instead of replacing
    them, which is the whole of it.
  - Join **+ `StrView` entries** (the `Str` objects go away, the entries point into the
    joined text): **~10 KB**, no static-init allocations, no copies. *That* is the version
    that pays - and it is the "a constant is a `StrView`" rule.

  The rule is bigger than it looks, and the probe says so. Today a literal *use* is free
  when it is read (`__sm_stringTable[k]` is a `const Str` glvalue that binds a `const Str&`
  parameter); the ring's own emitted C++ mentions a literal at **1396** sites against 526
  pooled entries. With view entries each `Str`-typed site needs a materialization unless
  the RTL grows view operations, so the change is: the literal's *type*, the conversion at
  every `Str` position (sema, extractor and emitter, both rings), view-taking operations
  for the hot ones (`==`, `+`, `find`, a `Str` parameter) and the spec text for all of it.
  And the interop the rule leans on is not there yet, silently: `view == text`,
  `text == view`, `takesStr(view)` and `val owned: Str = view` all **transpile clean**
  (exit 0) and then fail in C++ - `C2678` (binary `==`: no operator for `Str`/`StrView`),
  `C2664` (`StrView` to `Str`), `C2679` (`=` from `StrView`) - which is T72's Finding 2
  (an unresolved or mismatched name is emitted, not diagnosed) seen from the type side.

  So the join is held as the substrate for the view work rather than landed on its own (the
  substrate landed in **T75**, and this section is why: the entries had to stop being
  owning `Str`s first). If the view rule is wanted, the order is: the
  conversion/diagnostic work first (it is what makes a *wrong* site an error instead of a
  C++ error), then the join and the view entries together, then the spec.

  **The slice encoding: 7 bits a byte, high bit terminal (T73, refined).** The pairs are
  not fixed-width: each value is a run of bytes carrying 7 payload bits each, with the
  high bit *set on the last one* ("terminal"), so a length under 128 and a delta within
  ±63 are one byte each. A delta spends its first byte's bit 6 on the sign and only 6 bits
  on the value; continuation bytes carry 7 more bits, unsigned, low group first (`value |=
  (byte & 0x7F) << shift`, `shift` = 0 then 6, 13, 20...). "start 0, len 27" is `0x80`,
  `0x9B`; a next start of 27 is `0x9B` again; a reuse delta of -2 is `0x80 | 0x40 | 2` =
  `0xC2`. On the compiler's own 526 slices that is **~1.2 KB** instead of the 2104 the
  `int16` pairs need - real, and still not what decides the question:

  - join + materialized `Str` entries: the same 526 objects **plus** text and slices =
    **23.9 KB** (the encoding shaves 0.8 KB off the 24.7 above). A loss either way.
  - join + `StrView` entries: **13.4 KB**, no static-init allocations. The object is what
    matters, and the sizes are *measured* (`tools/probe_sizes.cpp`, compiled through
    `build.js --cpp`): `Str` is 32 bytes and `StrView` is **12** since T74 packed it (it was
    16), so at 20 000 literals it is 640 KB against 240 KB of views plus their text.
    "Compact for large applications" is the view, not the join.

  **Why it is landable without a language change (measured, `tools/_strtable_shapes.mjs`).**
  The 1393 literal uses in the ring's own emitted C++ fall into three groups:

  | shape | uses | under view entries |
  | --- | --- | --- |
  | `slot/field = literal` | 618 | unchanged: an owning position, a copy either way |
  | `... + literal` / `literal + ...` | 386 | one `operator+` overload (or a copy) |
  | `return literal;` | 119 | unchanged |
  | a generated function's argument | ~250 | unchanged where the parameter is `Str` by value |
  | a string native's argument | ~20 | an overload where the native *borrows* it |

  So the rule can be **materialize by default, keep the view only where the RTL has a
  borrowed overload** - no sema and no spec *type* change (a constant stays a `Str` to the
  language; the view is the representation, which is the "sorted out as spec" part). The
  allowlist starts at comparisons (`==`/`!=` both ways), `+` both ways, `println`'s `<<`,
  and the natives that borrow a `Str` argument (`simse_str_find`, `simse_str_startsWith`,
  `simse_str_split`, `simse_str_appendStr`, `simse_eprintln`); everything else materializes
  exactly as today, so a missed allowlist entry costs a copy, never correctness. The
  emitter's half is the join, the encoder and the table build; the RTL's half is the
  overloads and the walk (a `(delta, len)` reader that fills a `StrView[N]`); both rings
  must agree byte for byte, and the 1393 sites above are the shape list a differential
  would exercise.

- **`Span` and `StrView` follow the 4-byte packing rule (T74).** `specs/memory-model.md`
  says every type is aligned to at most 4 bytes, and `types.hpp` says the RTL wraps its own
  value containers in `SIMSE_PACK_PUSH` - but `Span` was the one value struct that was
  missed, so on this 64-bit host it took the pointer's 8-byte alignment: `sizeof(Span<Char>)`
  and `sizeof(StrView)` were **16**, with a 4-byte hole in every view the scanner, the
  parser and the RTL pass around. Measured (`tools/probe_sizes.cpp`, a C++ probe compiled
  through `build.js --cpp`): **16 -> 12** for both, `List<StrView>` 72 -> 56, while `Str`
  stays 32 and the already-packed `AstXmlNode`/`AstNodeAttribute` are untouched at 176/36.
  `xml.hpp`'s `XmlNode`/`Attribute` (312/64) kept host alignment then - they were user-program
  types, and generating them was a separate call (taken: see the `XmlNode` entry at the end
  of this log).

  The emitted C++ is **byte-identical** (a layout is not printed), so no golden moved and
  `src/simse_bootstrap.cpp` did not change; the win is in the compiler's own data and in
  any program that walks spans. Verified: five differentials and T23 in release **and**
  debug, `simse_tests.exe` **58/58**, `bun tools/stress.js` **43/43** on both rings, and
  `bun tools/bootstrap.js`'s fixed point byte for byte. The two self-transpile timings moved
  in the same direction (ring best 837 -> 761 ms, and the hand-written ring, which shares the
  header, 292 -> 279 ms) - indicative, not a controlled A/B, since the box also went quiet
  in between.

  It also makes the string-table proposal cheaper: a `StrView[526]` table is 6312 bytes
  rather than 8416, so T73's design totals **13.4 KB** (6312 of views + 5763 of joined text
  + 1301 of varint slices) against today's ~24.3 KB - **~45%** off the table - and the 72
  static-init allocations become none. T75 landed the views; the packed indexes and the
  substring sharing are what is still open.

- **The compiler's string table is a pool with two run-length encoded indexes, and its
  entries are views (T75).** T73 was held because the entries stayed owning `Str`s; the
  representation was landed as soon as they stopped being. What the emitter writes now:

  ```cpp
  // The program's string literals: one pool, and two run-length encoded index
  // series (offsets as deltas, then lengths), each as what to subtract from the
  // previous value; strtable.hpp has the stream format.
  static const Int __sm_stringCount = 541;
  static const char __sm_stringPool[] =
      "usage: simse_transpile <input.kt>..." "yield: a `this` parameter cannot be a field; ..." ...;
  static const Int16 __sm_stringStarts[] = {541,5,0,-142,40,5,17,1,2,2,4,6,...};
  static const Int16 __sm_stringLens[] = {541,4,-142,40,5,17,1,2,2,4,6,...};
  static_assert(sizeof(__sm_stringPool) - 1 == 7355,
                "the string pool and its length index disagree");
  static StrView __sm_stringTable[__sm_stringCount];
  static struct __SmStringTableInitType {  // expands the index, fills the views,
      __SmStringTableInitType() {           // drops the expansion - no heap
          Int starts[__sm_stringCount];
          Int lens[__sm_stringCount];
          simse_strTableExpand(__sm_stringStarts, starts, __sm_stringCount);
          simse_strTableExpand(__sm_stringLens, lens, __sm_stringCount);
          simse_strTableDecode(__sm_stringPool, starts, lens, __sm_stringTable,
              __sm_stringCount);
      }
  } __sm_stringTableInit;
  ```

  `simse_strTableExpand`/`simse_strTableDecode` (`src/rtl/strtable.hpp`) expand the two
  streams into the stack arrays and walk them into the views; `StrView` grew a `toString()`
  member (`strview.hpp`) because the *site* asks for the owned value. Six deliberate
  choices:

  - **Both series are "what to subtract from the previous value"**, with an implicit 0
    before the first entry: `value[i] = value[i-1] - x[i]`, rebuilt in an `Int` accumulator,
    so an element is only ever a *difference* and the pool's size is the one large number.
    Longest-first order makes the length series descend slowly, and on this table **85% of
    the differences are 0** (equal-length literals are adjacent), the largest magnitude is
    the longest literal's 142.
  - **Each series is run-length encoded**: its length, then alternating blocks of
    non-repeating values (a count, then the values) and of runs (a count, then `times,
    value` pairs), until the length is filled. That is what the zeros collapse to: on this
    table 541 differences, 119 runs, longest run 37, and a stream of **256/257 numbers**
    (513 numbers, **1026 B**) against 1082 B per series without the pass - 47%. A single
    value is written once whichever block it lands in, so a block costs one count and no
    more: on an all-distinct series that is `N + 3` numbers against `2N` for `(times, value)`
    pairs, and on this run-heavy one 257 against 239 - the trade the format makes.
  - **The element is `Int16` when every number in the stream fits**, which the emitter
    checks (it encodes the stream, takes the largest magnitude and widens to `Int`
    otherwise) - it can, because it computes every number. 2 bytes a number instead of 4 is
    what lets each index be a single source line.
  - **The lengths are numbers the emitter computed**, not `(Int) sizeof(<literal>) - 1`
    expressions: with `sizeof` the length is a symbol in the generated file that the emitter
    cannot index on, so the second series could not be written at all, and neither the
    encoding nor the width could be chosen.
  - **The pool is the literal texts again, adjacent**, so the C++ compiler decodes the
    escapes of the emitted program and the emitter's `literalByteLength`
    (`cgLiteralByteLength` in `CgStringTable.kt`) only has to agree about how many bytes an
    escape *costs*. The `static_assert` on the pool's `sizeof` is that agreement, checked by
    the program's own build: an escape counted differently shifts the total and stops the
    build instead of silently shifting every literal after it. T23 pins it from the other
    side - the stage-1 compiler reads its own 541 literals through this table and must
    regenerate its source byte for byte. The pool is one source line while it fits, wrapped
    at 60 000 characters - short of the standard's 65 536-character logical-line limit.
  - **The sort is longest first, then text** (`val` < `var`, `vars` < `val`), as T73
    specified - the order the difference series and, later, text sharing both want.

  **`starts` is `lens` shifted while no two literals share text.** The offset increment of
  entry `i` is entry `i-1`'s length, so the two streams expand to the same numbers with a
  leading 0 (`tools/_strtable_runs.mjs` prints the check): two streams for one series of
  information. Dropping `starts` and advancing the offset by the length the decoder just
  rebuilt is a one-line change that halves the index; the stream returns when substring
  sharing lands, which is what makes the increment independent of the previous length.

  Measured on the compiler's own source set (541 entries, a 7355-byte pool - the count grew
  526 -> 537 -> 541 as the emission text itself grew): **~19.7 KB of table before**
  (526 `Str` objects, 16.4 KB static plus 2.9 KB allocated at static-init time for the 72
  literals over the inline capacity) against **~14.5 KB now** (pool 7355 + 1026 B of
  run-length encoded index + 6492 bytes of views), with **no startup allocation** and the
  index's 4.3 KB expansion living on the stack only while the initializer runs. A table is
  not compared across source revisions, so the number that means something is the per-entry
  cost (32 bytes against 12 + the text) and the startup allocations (72 against 0); dropping
  the redundant `starts` takes the index to ~513 B.

  **The sites use the view, and the interop lives in `strview.hpp`.** A literal site reads
  its entry as it stands, so **a comparison or a `+` builds no `Str`**: `str == literal`,
  `literal == literal`, `literal + text` and `println(literal)` have direct overloads over
  `StrView` (`==`/`!=`/`<`/`<=`/`>`/`>=` and `+` in all three pairings, plus an
  `std::ostream` writer), and everything else - a slot, a `return`, a by-value parameter, a
  `const Str&` argument, a list pack - reaches the converting constructor
  (`SmString(const StrView&)`: declared in `smstring.hpp`, which cannot see `StrView`,
  defined in `strview.hpp`, which includes it) and materializes exactly the copy it
  materialized before. The *mixed* overload pair is load-bearing: without
  `operator==(const Str&, StrView)` and its mirror, `str == literal` is **ambiguous** (one
  candidate would convert the left operand, another the right), because `const char* -> Str`
  and `StrView -> Str` both exist.

  This is what recovered the cost of the first cut, which asked for the owned `Str` at
  every mention: measured with `tools/_bench_ab.mjs`, 15 interleaved runs of the
  self-transpile against the previous published bootstrap, same flags, the `toString()` cut
  was **~7.5-9% slower** (**838.3/907.0 -> 918.1/962.4 ms**) and the view sites are **~0-2%**
  - parity with the `Str` table (**804.4/827.7 -> 816.6/837.0** and **830.7/865.3 ->
  831.9/883.2 ms** in two windows; the box's spread is wide, so read the ratio). Parity is
  the honest expectation: the old table's read sites were construction-free too, so what the
  view form buys is the memory, the startup allocations, and the `+` sites that used to copy
  a long entry before appending. What still converts rather than borrows is a `const Str&`
  argument to a native (`simse_str_find`, `startsWith`, `split`, `appendStr`, `eprintln` -
  ~20 sites in the ring's own emission), the last entry of T73's allowlist.

  **The binary is smaller too.** `static const Str __sm_stringTable[526] = {"a", "b", ...}` was
  **526 dynamic initializers** - one `SmString(const char*)` construction per entry, inlined
  one after another before `main`. The pool plus the two loops that expand and decode the
  index replace all of that with one small function, and the entries themselves shrink.
  Measured on the compiler's own release binary (`tools/_pe_sections.mjs` reads the PE
  section table; the two binaries are the published bootstrap at HEAD against the current
  one, same flags):

  | section | before | after | delta |
  | --- | --- | --- | --- |
  | `.text` | 1 969 196 | 1 949 308 | **-19 888** |
  | `.rdata` | 238 072 | 235 560 | -2 512 |
  | `.data` | 20 408 | 10 072 | **-10 336** |
  | `.pdata` | 49 232 | 46 800 | -2 432 |
  | file | 2 279 424 | 2 237 952 | **-41 472** |

  The `.text` win is the surprise and it is the bigger half: 526 initializer calls became
  two loops, and that is *net* of the encoder the emitter gained. The `.data` win is exactly
  the 16 832-byte `Str[526]` against the 6492-byte `StrView[541]` (16 832 - 6492 = 10 340,
  against 10 336 aligned); `.rdata` shrinks because the literals used to exist twice, once as
  the initializer's text and once in the built entry. The `.pdata` shrink follows the
  initializer code.

  What T73's spec still owes: dropping the redundant `starts` (the difference encoding makes
  it a copy of `lens` until sharing lands), substring sharing (it needs the emitter to decode
  escape *values*, not just counts, and it is what makes `starts` independent of `lens`), and
  the borrowed-argument overloads above.

  Verified: five differentials and T23 in release **and** debug, `simse_tests.exe`
  **58/58**, `bun tools/stress.js` **44/44** on both rings (the new
  `stress/string-escapes` pins the escape counting against the pool), and
  `bun tools/bootstrap.js`'s fixed point byte for byte. 15 byte-compared goldens moved on
  purpose (12 `tests/golden/*.cpp.expected`, `stress/flat-blocks/expected.cpp`); `hello`
  and `receiver-shapes` carry no literals, so their `expected.cpp` did not.

- **A profile of the self-transpile says the ring's gap is *when* a node's attributes are
  read, and `CgFn` carries them now (T76).** The user profiled the Release binary:
  `emitFunctions` **91.98%**, `emitBodyAt` 58.81% (the whole of its
  `emitIlBodyText` -> `ilEmitOpsChecked` -> `ilEmitOps` chain, 41%/41%/39%), and
  **`ns2_xmlAttr` 37.14%** with the attribute-iteration machine under it
  (`List_iterPtr_yieldable<AstNodeAttribute>::next`, 26.93%) - i.e. essentially *all*
  of the IL emit loop's time was the compiler's most-called helper. Two readings of that
  are possible and only one is right:

  - *The loop is slow.* It is not: rewriting `xmlAttr` as an index walk over a borrowed
    attribute list (no `Opt<*T>` per element, no machine) measured **neutral** - 15
    interleaved runs of the self-transpile, `762.9/777.3` against `762.3/772.4` ms - so the
    rewrite was reverted (and the pointer-`for` stays the ring's style, `agents.md`).
  - *The call count is absurd*, which is the answer. Where the calls came from was not
    `expr` (a handful per emitted node) but the **lookup walks**: `findFunction`,
    `findReceiverFnByName`, `findExtensionFn`, `memberCallReturn`, `functionPackage`,
    `reachesPreludeBody` and `preludeReceiverNamed` scan *every* collected function and read
    `xmlAttr(fn.decl, IsNative)` / `xmlAttr(fn.decl, Name)` / `xmlAttr(fn.decl, HasBody)`
    per candidate - for every call site. The hand-written ring compares `decl->name` /
    `decl->isNative` / `decl->hasBody` **fields** there, because its `ast::Decl` has them;
    the Simse ring's node is a uniform attribute list, so its port turned each field read
    into a fresh scan. That is the ring gap in one line.

  `CgFn` now carries `name`, `isNative` and `hasBody`, filled once in `addFunction` (the one
  place a `CgFn` is built), and every one of those walks compares fields. Measured with
  `tools/_bench_ab.mjs`, 15 interleaved runs of the self-transpile, the published bootstrap
  at HEAD against the new one, same flags: **800.4/814.3 -> 762.9/777.3 ms** min/median -
  which is **~4.5% faster than the old `Str`-table compiler** and **~7% faster than the
  state before this change** (`816.6/837.0`), so the whole string-table work plus this is a
  net speedup and not a wash. `bun tools/bootstrap.js` agrees: the self-transpile is
  790/794 ms against the hand-written ring's 290/303, a ratio of **2.7x** (it was 2.8-3.3x
  in this session's earlier windows), with the fixed point still byte for byte.

  **The `for` protocol is `current` + `advance()` + `value()` now, and it was landed as an
  artifact change (T77).** Every machine used to emit *both* halves of the protocol -
  `next() -> Opt<T>` and `advance(value: *T) -> Bool` - while the `for` lowering used
  `next()` for all four forms, so in the compiler's own emitted C++ **`.advance(` appeared 0
  times while `.next()` appeared 124**, and each `advance` body (~50 emitted lines per
  instantiation) was compiled and never called. That is gone: the machine holds what it
  yielded in a `current` field, `advance()` steps it and answers whether there was a value,
  and `value()` reads `current` out as the *element* type - so the loop variable is still a
  typed binding and the emitter needed **no new IL op** (`machine.value()` is a plain
  `Call`). One protocol for all four `for` forms, no `Opt` in the artifact, no dead method
  per instantiation.

  - **It is not a speedup, and that is measured rather than argued.** This was the earlier
    T76 reading: replacing the shape is not where the time goes.
    `tools/_loop_protocol.cpp` prices the shapes directly (a search body with a runtime
    key, the shape `xmlAttr` has, on a 64-element `List<Attr>` - `AstNodeAttribute`-sized -
    over 200 000 rounds, `/O2 /Ob3` through `build.js --cpp`):

    | shape | ns/element |
    | --- | --- |
    | `next()` + `Opt<*T>` (what the emitter used to write) | 0.51 |
    | `advance(*T)` (emitted, never called) | 0.46-0.51 |
    | `current` + `advance()` (what the emitter writes now) | 0.46-0.51 |
    | index walk, no machine (baseline) | 0.32-0.41 |

    The three protocol shapes are **identical** - MSVC inlines the machine and removes the
    `Opt` - and dropping the machine entirely buys ~0.15 ns an element, which over the
    compiler's few million attribute visits is under a millisecond. Two controlled A/Bs of
    the real compiler with only `xmlAttr`'s body differing agreed (**770.6/781.7** against
    **771.6/786.8** ms, and **764.4/772.6** against **762.3/772.4**, 15 interleaved runs
    each), so the profiler's `next` figure was *memory-attributed*: the innermost frame of a
    cache-walking loop gets the samples. The change was worth making for the artifact and
    for the one protocol; it is not sold as a win.
  - **A body may name what the machine names.** Collecting the fields turned up a latent
    collision: `branch` and `current` were **silently skipped** (a local of either name
    aliased the protocol field - its own initializer wrote the branch - which the
    `machineReserved` list in `emitYieldable` was papering over), and `value`/`advance`
    would have been a C++ redefinition (`Int value;` next to `Int value()`), which is
    exactly what `stress/yield`'s `var value: Int` hit. A body name that collides is now
    emitted under a mangled one (`linear::yieldFieldName`, `_sm_f_value`), and the rewrite
    and the factory's `machine.x = x` go through the same rule; `stress/yield` names all
    four (`branch`, `current`, `advance`, `value`).
  - Verified: five differentials and T23 in release (fixed point byte for byte),
    `simse_tests.exe` **58/58** in both configurations, `bun tools/stress.js` **44/44** on
    both rings, and the two rings byte-identical on `stress/yield`. The goldens moved on
    purpose (`tests/golden/{for_iteration,lambda_scopes,program_expr,when}.cpp.expected` and
    the two `.astxml.expected` of the loops), and `src/simse_bootstrap.cpp` was refreshed
    (`bun tools/bootstrap.js`: fixed point byte for byte). The IL hoisting below is verified
    the strict way: the compiler before and after it transpile `src` to **byte-identical
    C++** (`cmp` on the two outputs), which is what makes it a backend-internal change.

  **The IL backend's per-declaration rescans, hoisted - and that is neutral too (T77b).**
  The one place the backend did work proportional to the *body* rather than to the
  instruction was the block a declaration needs when a jump crosses it: `ilJumpCrossing`
  rebuilt a label->position **`Dictionary`** and rescanned the body for *every*
  declaration - and the emit loop asked again (a second full call) when the block actually
  opened. Three changes, none of which can change the output (it is byte-identical):

  - the label positions are one `List<Int>` per body (`ilLabelPositions`) instead of a hash
    map per declaration, so a jump's target is an array read;
  - the crossing computed for a block is *kept* with the block (`blockEnd` holds the
    `IlCrossing`, not just its `end`), so the walk runs once per block instead of twice;
  - a `declareOp` dictionary the Simse ring allocated per body and never read is gone (the
    C++ ring never had it).

  Measured with `tools/_bench_ab.mjs` on the self-transpile, 15 interleaved runs:
  **739.3/756.0** before against **751.2/759.2** after in one window, and **1225.9/1247.1**
  against **1229.7/1240.9** in another (the machine was in two very different states; both
  legs sat in the same one) - i.e. **neutral**, and the honest reading is that these
  declarations are rare enough that the walk was never the cost. The other half of the
  same attempt was **reverted**: memoizing `ilFolded` per slot (`three hash probes and a
  closure-table lookup per operand read`) measured neutral in the self-hosted compiler
  *and*, isolated, in the C++ ring (**250.5/260.2** with the memo against **251.1/261.2**
  without, 15 runs), so it was dropped rather than kept as unearned state. The `labelPos`
  array and the single crossing walk stayed: they are strictly less work with no new state,
  not a speedup.

  **The measurement itself needed a control.** A null A/B - the *same* binary on both
  legs - reads **768.9/797.2** against **781.6/804.1** ms, so leg B carries a ~1% bias of
  its own, and a window with background load showed medians 60% above the clean ones
  (1245 ms against 780). Every number above is from an interleaved run in a quiet window,
  and the `min` is the statistic to trust.

  **Where the time actually is.** After this the profile reads `emitBodyAt` 47.29%
  (`emitIlBodyText` 26.55% + `ilExtractUnit` 20.60%) with `xmlAttr` at 25.53% - and, since
  the walk's shape is priced at nothing, that 25% is the **data** it reads: the emitter's
  operand -> `AstXmlNode` -> text round trip (`ilValueText`/`expr`, 19.8% each) and the
  extractor's per-node reads (`ilExtractUnit` -> `run` -> `stmts` -> `statement`, 20.6%,
  20.1%, 19.9%, 19.8%). Cutting it means **reading fewer attributes per node**, not a
  cheaper loop: a borrowed `xmlChild` (it returns a 176-byte `AstXmlNode` *copy* today,
  attributes included), and a fast path that spells the common operand shapes without
  building a node and reading it back. The two ring implementations are the evidence that
  this is the whole difference: the hand-written ring reads *typed struct fields*
  (`decl->name`, `expr->kind`) while this one scans attribute lists, and the ring ratio is
  **2.85x** (`bun tools/bootstrap.js`: 780/813 ms against 274/277 ms).

- **The instrument: `--profile`, one RAII timer per emitted body (T78).** The two
  attempts above were both aimed by *reading* the profile and guessing, and both measured
  neutral - so the next step was the tool, not a hunch. `--profile` makes the emitted
  program measure itself: the runtime goes into the prologue, every emitted body gets
  `auto __smProfile = profileApp.measure("ns1_emitFunction");` as its first statement
  (destructor banks the elapsed microseconds, so the total is the body's whole run,
  nested calls included), and a static's destructor prints the table on stderr when the
  program leaves `main` - whichever `return` it took. Each row also carries the **call
  count**, which is the number a sampling profile cannot give you and the one that
  separates "called once, expensive" from "called a million times, cheap".

  It lives in `src/profiling/` (`Profiling.kt` for the Simse ring, `Profiling.{h,cpp}`
  for the C++ ring, `impl_specs/profiling.md`): the flag, the runtime text, and the three
  one-line hooks (`preludeText`, `emitBodyAt`, `emitClosureClass`). Two details are
  load-bearing and are commented where they sit: the timer is the body's *first*
  statement (nothing precedes it, so no `goto` can cross into its scope - the `C2362` rule
  `ilJumpCrossing` exists for), and the timer name is the body's emitted *symbol*, so a
  row names the function and not its source line. `simse_nowMicros`
  (`src/rtl/timeops.hpp` / `Native.cpp` / the `nowMicros()` surface) is the clock.

  Enable it with `bun build.js --release --profile` (the flag is passed through to the
  transpile step) or `simse_transpile --profile` for any program. Off, every hook returns
  the empty string and the emitted file is **byte-identical** to before the flag existed -
  which is why the whole suite stayed green: `simse_tests.exe` **59/59** in release and
  debug, `bun tools/stress.js` **44/44** on both rings, T22/T23 green,
  `bun tools/bootstrap.js`'s fixed point byte for byte, and the two rings byte-identical
  with the flag *on* as well (`cmp` on `stress/yield` transpiled both ways). The published
  bootstrap stays clean: a profiled compiler is a local artifact, never published.

  Not evaluated yet - the flag was added as the *instrument*, and the first reading of its
  numbers is the next step. What it already says about itself: a profiled compiler reports
  **401 emitted bodies** on `--root src`, `main` first.

- **The first reading of the instrument, and the fix it chose (T78 continued).** The
  profiled compiler reports **526 emitted bodies** on `--root src`, and the shape
  agrees with the sampling profile: `main` -> `emitProgram` (88%) -> `emitFunction` (1214
  calls = 607 functions x 2 passes), and inside one function the lowering + hoist/simplify
  + type pass is **2.22 s (53%)** against `emitBodyAt` **1.90 s (46%)**
  (`ilExtractUnit` 0.99 / `emitIlBodyText` 0.91). That names the 44% of `emitFunction` the
  sampling profile could not: the linear lowering, the hoist/simplify passes and the type
  pass - not the IL backend.

  Two corrections had to be made to the tool itself first, both from its own table:
  measuring the yield machinery's `advance`/`value` (44.7M / 44.4M entries, ~22% of the
  run) made the instrument its own subject, so `emitMachine` now passes `measure = false`;
  and the entry was two `Dictionary` lookups (a `times` and a `calls`), now one row
  struct. After that the instrumented run is 4.73 s against a clean 0.75 s.

  The widest row was the *label scan*: `linStmtJumpsTo` 1.85M calls, reached once per
  label through `linJumpsTo`, so `labelPass` scanned the whole sequence (with a `Str`
  compare per statement) once for **every label**. Collecting the jump targets in one walk
  (`linJumpTargets` / `linCollectJumpTargets`, both rings) cut the instrumented run
  **4.73 s -> 3.64 s** and the clean release run **734.7/754.5 -> 720.6/743.7 ms**
  (`tools/_bench_ab.mjs`, 15 interleaved runs, quiet window) - an order of magnitude less
  than the instrumented number, and that gap is the lesson: the profiled build has no
  inlining and pays ~40 ns per entry, so it prices *calls*, not the optimizer's code.
  Verified byte-identical on eight fixtures, every `.cpp` golden, T22/T23, `stress.js`
  44/44 on both rings and `bootstrap.js`'s fixed point.

- **Resources: `_res.md` files, embedded in the program's string table (T79).** Text that
  is not code - a template, a prompt, help text, the profiler's own generated C++ - now
  lives in files the compiler reads and embeds in the pool the literals already use, so a
  resource is a `StrView` over that pool at runtime and there is no FFI, no data directory
  and no second copy of the text anywhere (`specs/resources.md`). The parser is a new
  module, both rings (`src/resources/Resources.kt`, `Resources.{h,cpp}`), and its
  differential is `resources_diff` (a `_res.md` fixture set dumped as one C++-quoted
  `key<TAB>value` line per entry, plus the joined list): hand-written and transpiled
  byte-identical. The end-to-end case is `stress/resources`, which prints every shape the
  format has.

  Four decisions the build forced, worth writing down because the draft did not have
  them. **An entry is a line whose first `:` has something before it** - "a line whose
  trimmed form ends with `:`" cannot express `Key: value`, and with `:` as the separator
  that unavoidably makes an entry of prose containing one; the spec says so now. **A `\r`
  before a newline is not part of a fence line**, so a value does not depend on the
  file's line endings (the scanner's own rule). **The driver hands codegen the *quoted*
  literals, not the entries**: `List<ResourceEntry>` as a field of the emitted `Emitter`
  struct would be declared *after* the resources package's own type (the file-order rule
  `CgStringTable.kt` documents), and quoting once keeps it off both walks - the pool is a
  pool of literal texts, so that is also the honest shape. **`memberReturn` needed no
  change**: declaring the three operations as ordinary prelude natives on the type
  (`fun get(this: Resources, key: Str): StrView`) is what gives the checker their
  signatures, and only the *emitter* needed the static form, spelled beside
  `Enum.fromInt` (`Resources::get(...)`, the C++ `struct Resources` carrying the statics).

  Verified: `simse_tests.exe` **61/61** (the whole `src` set still analyzes, and one
  more source file), `bun tools/stress.js` **45/45** on the self-hosted ring and 45/45 on
  `simse_transpile.exe`, the new case's emitted C++ byte-identical between the two rings,
  T22/T23 green, and `bun tools/bootstrap.js`'s fixed point byte for byte. A program with
  no `_res.md` is unchanged: every other case and every `.cpp` golden passed untouched.
  A stale compiler is worth knowing about here - the *prelude* is read from disk at run
  time, so an old `simse.exe` picks up `rtl/resources.kt` and spells the calls through the
  natives it names (`simse_resources_get(Resources, ...)`); rebuild with
  `bun build.js --release` before judging a new RTL declaration.

- **The hand-written compiler ring is gone: Simse is the only implementation (T80).** The
  port grew a second, hand-written compiler to develop against, and by the end it was a
  liability rather than a reference: every semantic change had to be made twice, the
  differentials needed a C++-only `ast::Decl` layer to exist at all, and the ring's own
  fixture/golden harness was the only thing pinning behavior the stress corpus already
  pins end to end. What was *not* removable is the ground the compiler stands on, and that
  is now the whole of the hand-written C++: the runtime headers (`src/rtl/*.hpp`), one
  translation unit of `native(...)` symbols (`src/rtl/native.cpp`, the old
  `native/Native.cpp` with `common/common.cpp`'s two filesystem helpers folded in), and
  the published bootstrap.

  Deleted: `Compiler.{h,cpp}`, `ast/`, `lex/Scanner.{h,cpp}`, `skelparser/
  SkeletonParser.{h,cpp}`, `parser/Parser.{h,cpp}`, `sema/{Sema,TypeInfer}.{h,cpp}`,
  `linear/*.{h,cpp}`, `codegen/{Codegen.{h,cpp},TranspileMain.cpp}`,
  `profiling/Profiling.{h,cpp}`, `resources/Resources.{h,cpp}`, `native/`,
  `common/common.{h,cpp}`, the whole `tests/` tree (fixtures, goldens,
  `simse_tests.exe`, the ten differential drivers), `stage1/`, `CMakeLists.txt`,
  `simse.sln`/`simse.vcxproj`, and the `cmake-build-*` folders. `build.js` no longer links
  `simse_lib.lib`/`simse_native.lib` - it compiles the amalgamation and `native.cpp` in
  one `cl` invocation, which also means `SIMSE_STR_INLINE_CAPACITY`/`SIMSE_NO_PACK4`
  cannot disagree between them any more (`--define` reaches both). The MSBuild profiling
  project became `build.bat --release --pdb`; the CMake cache's architecture became
  `tools/msvc.mjs`'s `hostArch()`.

  What *replaces* the five differentials and the golden harness is one property, already
  the strongest thing the repo had: **the bootstrap fixed point**. The published
  `src/simse_bootstrap.cpp` compiles with `cl.exe` alone (plus `native.cpp`), and the
  compiler that comes out of it must transpile `src` back into that same file, byte for
  byte - `bun tools/bootstrap.js` checks that *and* compares the repo's own `./simse.exe`
  against it, which is what makes a stale compiler say so by name. On this machine
  (release, arm64): bootstrap compile **21.1 s**, self-transpile **1.18 s** for 17,905
  lines of Simse (1.38 MB / 45,757 lines of C++ out), both comparisons byte-identical.
  Verified after the deletion: `bun build.js --release` (including the no-`simse.exe`
  path, which compiles the bootstrap first), `bun tools/bootstrap.js` (both fixed-point
  checks), `bun tools/stress.js` **45/45**, and the refreshed bootstrap's own fixed point.

  Two smaller consequences worth recording. The compiler's CLI prefix and the generated
  file's banner said `simse_transpile` (the deleted binary's name); they say `simse` and
  "Generated by the Simse compiler" now, so the three `stress/*/expected.cpp` goldens
  moved with them. And the comments inside the remaining `.kt` sources still refer to the
  port's history ("the hand-written ring", "both rings") in places: they are the record of
  how each piece was ported, not a description of the tree.

- **Generators: attributes, `@SmGen`, `Sections`, and generated Simse (T26/T27).** A
  declaration can now name the thing that implements it: `@SmGen` is an attribute on a
  body-less method (`specs/attributes.md`), `@Identifier` is one scanner token, and the
  parser fills three AST attributes (`Attribute`/`Generator`/`GeneratorArgs`) - which is
  also what `native("sym")` lowers to (`@SmGen("cpp", "sym")`), so
  the two spellings are one declaration (`bun tools/smgen.js` asserts their amalgamations
  are byte-identical). Three generators exist: `cpp` (the C++ is in the headers, i.e.
  `native`), `res` (the C++ is a resource the *compiler* carries - `src/rtl/_res.md`,
  whose `spanOf` is where the RTL's `spanOf` moved out of `span.hpp`, and whose
  `spanOfEmpty` section pins the documented last-write-wins collision), and `kt` (the
  implementation is *Simse source* from `<section>:source`, which the driver parses and
  compiles with the program).

  The amalgamation's assembly is now a first-class object: `Sections`
  (`src/sourcegen/Sections.kt`, `src/codegen/CgSections.kt` when it landed) holds the
  named sections in render order
  (`includes -> forward -> types -> statics -> prototypes -> init -> bodies`), a
  generator's addition is a named item inside one of them (last write wins), and a new
  name appends at the end. Routing the emitter through it was verified the strict way -
  the compiler before and after it transpiles `src` to identical C++ - and that is why
  the emitter's own text stays a sequential buffer inside its section: its bytes cannot
  depend on the item dictionary.

  Generating *Simse* rather than C++ text is the interesting half: a C++-text generator
  cannot name a program type (`Point` is `ns1_Point`, an index over the sorted package
  set), while generated Simse goes through the same sema and codegen as the program -
  `stress/smgen-kt` declares `greeting` and the source in its `_res.md` implements it,
  the call site unchanged. What is *not* built yet is the step `@Json` needs: per-
  instantiation generation (the emitter discovering what was reached, choosing a mangled
  symbol, and the generator emitting the closure), which is T28.
- **The resources API is Simse now.** The lookup was the last part of the feature that
  had to be C++; `resources.hpp` is down to the storage and `install`, plus one accessor,
  `simse_resources_entries()`, that hands the table out as a `Span<ResourceEntry>`. Over
  that, `src/rtl/resources.kt` writes `Resources.entries/get/has/count` in the
  language - a size test and `StrView.startsWith` per entry, allocation-free, what the
  C++ did - and the static call `Resources.get(k)` now resolves through
  `Emitter.staticCallSymbol` to the prelude function's *symbol* (the name walk records
  the same symbol, which is what makes the prelude body reachable). Two findings from
  that move, both in `agents.md`'s gotchas now: the emitter's type table is flat by
  name (the compiler's reader type had to become `ResourceItem` so the RTL's
  `ResourceEntry` could exist), and a *static* call's result has no inferred type, so a
  chained member needs a typed local. (The header that remained - `install` and the storage -
  is gone later; the last entry of this log is that move.)
- **Release builds default to whole-program optimization** (`/GL`, whose link-time codegen
  is LTCG; `--no-lto` opts out). Measured here: transpile 0.87 s vs 0.86 s with and
  without, compile+link 16.4 s vs 19.2 s - neutral on this machine, and now the default
  because run time is what it is for. `cl` ignores a bare `/LTCG` (D9002); linking `/GL`
  objects is what requests the LTCG pass.

  Verified after all of the above: `bun tools/stress.js` **55/55** (five `smgen-*` cases,
  five attribute diagnostics, the rest unchanged), `bun tools/smgen.js` 1/1,
  `bun tools/bootstrap.js` - the published `src/simse_bootstrap.cpp` refreshed and both
  fixed-point comparisons byte-identical - and `./simse.exe` reproducing `simse_out.cpp`
  (release+`/GL`: 0.86 s for the self-transpile).

- **The RTL's generated C++ is a resource now (T29).** `strtable.hpp`, `timeops.hpp`,
  `listops.hpp`, `dictops.hpp` and `strops.hpp` are gone: their text is the
  `strtable`/`timeops`/`listops`/`dictops`/`strops` sections of `src/rtl/_res.md`, and
  `rtl.kt`'s declarations reach it with `@SmGen("res", section, symbol)` instead of
  `native(...)` (no prelude string/list/dictionary operation is a `native` any more). The
  emitted assembly grew the
  sections that made that possible (`support`, `profile`, `strings`, `resources`,
  `forward`, then the emitter's own phases), and every block - a section's text, each
  generated item - renders with a blank line before it, so a resource's C++ reads as its
  own block in the amalgamation rather than running into the line above it.

  Three findings are worth keeping. **The lookup had to become "the tree's own `_res.md`
  first, the compiler's table second"** (`Emitter.resText`/`resHas`, the rule the `kt`
  generator already used): with only the compiler's baked table, a tree whose RTL text
  *is* the file on disk could not be built at all - the section the compiler needed was
  not in the compiler that was compiling it. **A `res` declaration has to carry its
  symbol in the attributes** (`NativeSymbol`, filled for `cpp` and `res` alike): `linear`'s
  `listOf<T>` list literal reads the symbol off the declaration without the emitter's
  tables, so a declaration that named it only as the attribute's argument stopped being a
  `Pack` and the emitter had no type for the call (the symptom was `unsupported type 'T'`
  while emitting a body). And **the generator pass runs after every body**, because the
  reachability rule that keeps a prelude generator out of programs that do not use it
  must also see what the emitter spelled itself: the entry point's argument list is built
  with `simse_list_append`, which has no call site in the source (`stress/main-args` pins
  it). A fourth came with `strops`: **a call records the symbol of the declaration it
  names** (`collectNames`), not just of a call on a type name - a program may name an RTL
  symbol directly (`native("simse_str_trim") fun trimmedText(...)`, `stress/smgen-native`),
  which linked while that C++ was a header and needs the symbol reach now that it is a
  section.

  The five headers were not one change but two: `strtable`/`timeops`/`listops`/`spanOf`
  first, then `dictops` and `strops` - and the second is what surfaced the fourth finding
  above. `List.contains`/`sort` were `native` "on purpose" in `rtl.kt` before (their C++ was
  in `dictops.hpp`, which the comment had got wrong); they are `res` declarations now, like
  everything else the prelude offers.

  A program's own `_res.md` can supply generated C++ for itself now, which
  `stress/smgen-res-program` pins. Verified: `bun tools/stress.js` **56/56**, the emitted
  C++ goldens re-captured (the decoder's text moved into every program's amalgamation -
  that is the cost of the header going away), `bun tools/smgen.js` 1/1, and the bootstrap
  fixed point holds byte for byte.

- **The generators are a package of their own now (T30).** `src/sourcegen/` holds
  `Sections.kt` (the sink, moved out of `codegen` verbatim), `GenTypes.kt` (the data a
  generator sees: `SourceGenContext`, `SourceGenTransform`, `FullCompiledState`, the
  `OnSourceGen` typealias), one file per generator (`CppGen.kt`, `ResGen.kt`, `KtGen.kt`),
  and `SourceGen.kt` - the manager, with `addSourceGen`/`makeSourceGens` built the way
  `lex/Scanner.kt` builds its token rules and the three entry points
  `sourceGenDeclare`/`sourceGenReparseSource`/`sourceGenEmit`. A generator is a lambda over
  `*SourceGenContext`; `codegen` keeps only the calling side.

  The point is the boundary: a generator is the one part of the compiler a *program's*
  author writes, so it may touch data (AST nodes, resources, the sink) and nothing else -
  not the parser, not the emitter, not the semantic pass - and cannot break when a compiler
  API changes. `Sections` left `codegen` for that reason: it is a data structure in the
  generators' package now, held as one static per compilation and handed out as
  `*Sections` (`sourceGenSink`), the same shape and for the same reason as the scanner's
  rule table.

  One trap found and paid for: **`*p` where `p: *Sections` reads through**, so calling
  `sourceGenEmit(*this.sections, ...)` materialized a *copy* of the assembly - the
  generators filled the copy while `render()` read the real sink, and every program came
  out with no generated text at all (`simse_dict_keys`: identifier not found). The pointer
  is passed, never dereferenced; `Sections.render`'s "text then items, each as its own
  block" is unchanged, which is why the refactor is byte-neutral.

  Verified the strict way, since the refactor should change no bytes: the refactored
  compiler and the previous one transpile `src` to *identical* C++ (compared directly,
  then `bun tools/bootstrap.js` after one `src/simse_bootstrap.cpp` refresh reports both
  fixed-point comparisons byte for byte), `bun tools/stress.js` **56/56** with no golden
  re-captured, `bun tools/smgen.js` 1/1.


- **The project file (`simse.md`), and generators that register themselves (T31's first
  half).** A root's `simse.md` names the modules a project is built from (`module: <dir>`,
  repeated) and a module's own `simse.md` may say `sourcegen: true`; the driver reads both
  before it scans anything (`manifestValues`/`driverExpandRoot`, `Driver.kt`), in the
  resource idiom minus its sections: prose lines carry no entry, an entry is `key: value`, a
  repeated key means "one more of these". **A root with a manifest is scanned as exactly the
  modules it names**, so a `stray.kt` beside the manifest is not scanned; a root without one
  is scanned whole, which is what `--root src` keeps doing - and what lets the compiler's
  own tree gain a manifest later without a second code path. A module that declares
  generators is a hard error naming it: the extension is not implemented, and a program that
  asked for a generator must not compile silently without it
  (`stress/manifest-modules`, `stress/diagnostic-manifest-sourcegen`).

  The generators' own half landed with it: they now **register themselves**. `sourceGenTable`
  has no initializer, and each generator's file ends in one line -
  `val cppGenRegistered: Bool = registerSourceGen("cpp", cppGen, true, true)` - whose
  file-level static initializer appends it to the table (`specs/statics.md`; the mechanism was
  probed before it was relied on: a static whose initializer calls a function that appends to
  another file's static-typed storage works). That is what a module's generator will do too,
  and it is order-independent in a way an assignment would not be: the initialization pass's
  order is unspecified, but "storage starts empty" is a guarantee and an append cannot lose a
  registration. The dispatcher looks a generator up by name, so the order the table ends up
  in is not observable either.

  Verified: the compiler builds itself, `bun tools/stress.js` **58/58** (the two new cases),
  `bun tools/smgen.js` 1/1, and the bootstrap fixed point holds after one refresh.

- **A resource section can be marked compile-only (`!`).** A `_res.md` section title that
  opens with `!` is *read and not carried*: the compiler reads its entries exactly as before -
  a generator looks its keys up, the emitter finds its text and emits it as code - and the
  program it builds does not store them. The `!` is trimmed off the name with the whitespace
  around it, so a lookup by spelling cannot tell whether a section was marked, and the
  presence of the entry differs only in `ResourceItem.compileOnly`. Two views of the one list
  the driver read do the rest: `resEntriesFlat(resources)` is what the emitter *looks up*
  (every entry) and `resEntriesFlat(resStoredEntries(resources))` is what it *pools* - the
  program's string table and its `Resources` table are built from the second, so a marked
  section is absent from both.

  The reason is code that lives in a `.md` file: a `kt` section's Simse source, a `res`
  section's C++, are compiled into the program, and storing the text as well duplicated the
  same bytes (in the string pool *and* in the resource table). A resource that is *data* is
  left unmarked, because the program is exactly what should read it. The effect is visible in
  the corpus's goldens: `stress/smgen-kt`'s string pool drops from 403 bytes to 12 and its
  resource table disappears, `stress/smgen-res-program` stops emitting a string table at all,
  and `stress/resources-compileonly` pins all four facts at once (the generated function works
  from a marked section, the program does not carry that key, it does carry the unmarked
  section beside it, and the count is one).

  One file was left unmarked at that point, `src/rtl/_res.md`, and the reason was the one
  trap this feature had: a `_res.md` under `src` *was* the compiler's own run-time resource
  table, which is how a program that carries no section of its own received the RTL's C++
  (`Resources.get` was the second half of the generator lookup). Marking those sections would
  have taken the text out of the compiler, and no program would have got its RTL code. That
  was fixed one step later (the entry below) by moving the second half of the lookup to the
  file itself.

  Verified: `bun tools/stress.js` **59/59** (one new case, two goldens re-captured - and the
  diffs are the point: the text and the table are gone), `bun tools/smgen.js` 1/1, and the
  bootstrap fixed point holds byte for byte after one refresh.

- **The compiler stops carrying its own resources (`src/rtl/_res.md` is `!` throughout).**
  The pool the compiler built into itself was 33,446 bytes, and 23,034 of them were the text of
  `src/rtl/_res.md` - text the compiler *also* had as code, since the `res` generator emits
  it. The marker from the entry above could not simply be applied to that file: the second half
  of the generator lookup *was* the compiler's own pooled table (`Resources.get`), read at run
  time to serve a program that carries no `_res.md` of its own - so marking the file would have
  taken the RTL's C++ out of the compiler, and no program would have received it.

  The fix is to move that second half to the file. The driver now loads the resources **beside
  the compiler's prelude** (`resLoad(driverResourceRoots(resolvedPrelude))`), exactly as it loads
  the prelude's `.kt` files, and `sourcegen`'s state carries two lists - the tree's resources and
  the compiler's own (`FullCompiledState.compilerResources`) - with `sourceGenResHas`/
  `sourceGenResText` and `resGenAlways` reading the second instead of the RTL's `Resources` API.
  The RTL's `Resources` type is a *program-facing* API now; the compiler reads files, which it
  already had to do for the prelude. Every section of `src/rtl/_res.md` is marked `!`, so
  nothing of it is pooled and the compiler's own `Resources` table is empty.

  Verified: pool 33,446 → 11,051 bytes, and the published bootstrap 1,572,537 → 1,548,652 bytes
  (one refresh). `bun tools/stress.js` **60/60** - every program still receives the RTL's code,
  and the disk read is exercised by nearly every case, since almost none carries a `_res.md` of
  its own - `bun tools/smgen.js` 1/1, and the bootstrap fixed point holds byte for byte.

- **The skeleton parser is gone.** `src/skelparser/SkeletonParser.kt` (140 lines) was the
  first component ported from the hand-written ring - the pilot that proved a Simse source file
  could be transpiled, compiled and differentially checked against its C++ original
  (`skel_diff`, byte-identical tree dumps) - and once `parser/Parser.kt` parsed tokens straight
  into the AST it had no caller at all: nothing in `src` named `parseSkeleton`, `foldBack`,
  `matchingOpenToken`, `blockTypeForOpenToken`, `isClosingToken`, `SkeletonNode` or
  `SkeletonType`, the only link left was an unused `import skelparser` in the driver, and the C++
  original it mirrored (`SkeletonParser.h`/`.cpp`) had already been deleted. It was compiled
  into every build regardless (the tree is scanned whole), together with the string literals of
  its token tests. Deleted, with the import; the pilot's history is this file's own log and the
  porting story in agents.md.

  Worth knowing as a consequence: the only `&T`/`PList` sites in the compiler's own source were
  in that file (`&List<SkeletonNode>` x11), so `src` now contains **no counted reference at
  all** - the emitted `Ref<T>` spelling and the `SmRef`/`std::shared_ptr` switch are exercised by
  the RTL's `Array`/`PList` and by the corpus (`stress/counted-reference`,
  `stress/pack-args`, `stress/language-tour`) rather than by the compiler's own ring.

- **A `*` marker for binary resources, markers on individual keys, and the output framed
  honestly.** The resource format grew a second marker: `*` means the value as written is
  **lower-case hex that stands for the bytes**, decoded once on the way in
  (`resValueText` -> `simse_resHexToBytes`), so nothing downstream knows it was hex - a
  resource is a `Str` (pointer + length) whether or not it holds a `\0` in the middle. Both
  markers are now read by one function (`resMarkedName`) from a **section title or an entry's
  key**, may be written together in either order, and are consumed with the surrounding
  whitespace; there is no way to unset one, so a marked section marks every entry under it and
  a key's markers only add. `ResourceItem` carries the two flags (`compileOnly`, `binary`).

  Three consequences worth remembering. **The pool has to hold arbitrary bytes**, so a
  `*`-marked value is spelled by `resQuoteBinary` - printable bytes as themselves, everything
  else as an *octal* escape with all three digits written (`\x` would take every hex digit that
  follows it) - and `cgLiteralByteLength` already counts an octal escape as the one byte it is,
  which is what lets a value begin with `\0` and keep its length (`stress/resources-binary`).
  **The spelling moved out of the emitter**: the driver hands the emitter literals that are
  already spelled (`resStoredLiterals`), so the pool and its index cannot disagree about how a
  byte is written, and `Emitter.resourceEntries` - the full list, unused since the lookup moved
  to `sourcegen` - is gone. And **the format's byte helpers needed a section of their own**
  (`resfmt`): putting them in `strops` made every program that reached a `Str` operation carry
  them, which three goldens caught immediately.

  The same pass rewrote the framing the project outgrew: the README no longer promises
  "readable C++" (the output is a *lowering* - hoisted locals, numbered temporaries,
  labels/gotos - that a profiler and a debugger can use, and it will keep getting less
  readable), it says plainly that there is one language and one implementation (the compiler's
  own sources; the bootstrap is *its output*, checked in as the fixed-point proof and as the
  way a C++-only machine builds a Simse compiler), and it spends its room on what writing the
  language feels like instead of on the emitter's shape. The same claim was removed from
  `impl_specs/user-language-roadmap.md`, `docs/state-of-the-field.md` and
  `impl_specs/generators.md`.

  Verified: `bun tools/stress.js` **61/61** (one new case, and no golden needed re-capturing
  once the helpers stopped riding in `strops`), `bun tools/smgen.js` 1/1, and the bootstrap
  fixed point holds byte for byte after one refresh.

- **One `fmtStr` template per line, a `fromInt` that short-circuits, and a pack whose
  elements convert.** Three changes to what a body looks like, all of them shapes the
  emitted C++ was spelling the long way.

  **The `+` chains are gone.** Wherever the compiler built a line from several small
  pieces it now writes one `fmtStr` template - ~145 call sites across `codegen`, `linear`,
  `sema`, `parser`, `lex`, `sourcegen`, `compiler`, `profiling` and the RTL's
  `resources`/`profiling` files: `"if (" + test + ") goto " + target + ";"` is
  `fmtStr("if (|) goto |;", test, target)`. The rule stayed deliberately narrow - three
  pieces or more, at least one of them a literal, and built *fresh*, so a
  `text = text + ...` run inside a loop is still a run of appends. A literal `|` cannot be
  spelled in a template, so a key like `name + "|" + kind` stayed a chain, and a two-piece
  expression (`"goto " + target`) was left alone.

  **A dense enum's `fromInt` is one range test.** `Enum.fromInt(Int): Opt<Enum>` was an
  if-chain, one `if (value == N)` per member - 34 lines for `IlOpKind`. An enum whose
  members run 0, 1, 2, ... *is* its own index, so it is now
  `if (value >= 0 && value <= 33) return Opt<E>::some((E) value);`. The lower bound is not
  decoration: without it `fromInt(-1)` answers `some((E) -1)` where the chain answered
  `none()`. Only the dense shape short-circuits - a gap (`B = 5`) or a non-zero start keeps
  the chain.

  **A pack's elements convert** (`linear/LinearForm.kt`, `packArguments` and the `listOf`
  literal path). Elements were taken with `operandOf`, so a handle element in a list of
  values - `listOf<Str>(xmlAttr(n, Name))`, a `*Str` into a `List<Str>` - emitted
  `List<Str>{p}` and was a C++ type error. They now convert the way a by-value parameter's
  argument does (`specs/functions.md`, "Handles at a call", which records it), matching the
  spec's own table for arguments. The migration is what found it: `fmtStr`'s items are `Str`
  and `xmlAttr` answers a `*Str`, so the emitter's own calls are exactly this shape. It is
  also the change that needed **two builds** - the tree's sources may not use a behavior the
  running compiler does not have, so the first build spelled those sites through a `Str`
  local and the second took the borrow directly.

  The compiler's *own* amalgamation moved (the pool, whose literals the templates changed,
  and the `:;` a label ends with), which is why the published bootstrap was refreshed. What
  did **not** move is any program's output: `stress/hello` and `stress/flat-blocks`, the two
  emission goldens, pass untouched and every other byte is unchanged.

  Verified: `bun tools/stress.js` **61/61** - `stress/rtl-simse` grew the handle-item and
  packed-handle sections and its `expected.stdout` is the one golden that changed - both
  emission goldens byte-identical, `bun tools/smgen.js` 1/1, and the bootstrap fixed point
  holds byte for byte after one refresh.

- **The runtime's last hand-written translation unit is gone: a program is one file (T29
  finished).** `src/rtl/native.cpp` - the platform's natives (file I/O, directory
  listing, the path tests, `eprintln`, `FileStream::open`) and the two clocks - was the
  repository's second hand-written translation unit, so every build was "compile the
  amalgamation *and* native.cpp, then link", and a build that left the second file out
  failed in the linker (`LNK2019`) rather than in the compiler. Anyone bootstrapping Simse
  had to know that; now there is nothing to know.

  The bodies are resources. `fileio` is a new section of `src/rtl/_res.md`: the
  prototypes (which were `src/rtl/fs.hpp`, plus `simse_fileStream_open` in
  `filestream.hpp`) are its `forward:` text and the definitions are its `bodies:` text, with
  `native.cpp`'s two file-local helpers inlined into their one caller each. `timeops` gained
  the clock bodies beside the declarations it already had, and `fs.hpp` is deleted. The
  prelude declarations name their symbol in the section
  (`@SmGen("res", "fileio", "simse_listFiles")` in `src/rtl/fs.kt`, and `readFile` in
  `src/common/common.kt`), so nothing is linked in beside the program's own translation
  unit: `build.js`, `tools/bootstrap.js`, `tools/stress.js`, `simse.vcxproj` and
  `tools/vscheck.mjs` no longer name a second file, and `bun tools/bootstrap.js` compiles
  `src/simse_bootstrap.cpp` with `cl.exe` alone.

  **`fileio` is `emit: always`**, which is the one decision worth recording. A *program* may
  name any of those symbols with a declaration of its own -
  `native("simse_native_readFile") fun readFile(path: Str): Str`, which is
  `impl_specs/native-interop.md`'s example and `stress/native-read-file`'s - and then no
  `res` declaration exists to reach the section (`sourcegen/ResGen.kt` emits a section for
  the declarations that name it, plus the `emit: always` ones, while a `native(...)`
  declaration names the `cpp` generator). The narrow alternative - one section per platform
  symbol with `symbol:`, emitted when that symbol is reached - would keep a program to what
  it actually calls, at the cost of changing that mechanism; it is recorded in
  `agents.md` §8 rather than done. What every program pays for `emit: always` is about
  4 KB of C++ text, the same functions the linker used to place whether or not they were
  called.

  Verified: `./build.bat --release` green, `bun tools/stress.js` **61/61**
  (`native-read-file` is the case that pins the FFI path; the ten emission goldens were
  re-captured and their only delta is the reworded `timeops` comment plus the `fileio`
  section), and `bun tools/bootstrap.js` reports **one input file** with the fixed point
  holding byte for byte (`src\simse_bootstrap.cpp -> simse_boot.exe`, 15.9 s,
  self-transpile 866 ms, 1.49 MB / 49,585 lines checked in).

- **The intrinsics are one union and one span: `Variant2`, and `StrView` is
  `Span<Char>` (T81).** Two things the runtime had grown separately became one thing
each. `Opt<T>` was a struct wrapping `std::optional<T>` and `Res<T>` was a struct with a
  `T` field beside a `Str` error, so a result was two objects that could disagree - and
  did: `isOk()` was "`Error` is empty", which read `Res<T>.err("")` as a success. Both are
  now arms of one local tagged union, `Variant2<A, B>` (`src/rtl/variant2.hpp`):
  `Opt<T>` is `Variant2<T, VoidEnum>` and `Res<T>` is `Variant2<T, Str>`, `VoidEnum` being
  the empty alternative that tells an optional from a result. `std::variant` was rejected
  for two reasons that both matter to this runtime: `std::get` throws (there are no
  exceptions here, and every accessor is unchecked like the rest of the RTL) and its
  valueless-by-exception state is a third state `Res` cannot enter. What the two types
  expose did not change - `.Value`/`.Error`, `value()`/`hasValue()`, `some`/`none`,
  `ok`/`err` are the language's own spellings and the emitter writes them straight
  through, so they are members of the one storage type.

  `StrView` was a struct holding a `Span<Char>` plus the text operations, which made a
  `StrView` and a `Span<Char>` different types for no observable reason. It is now
  `typealias StrView = Span<Char>` on both sides (`src/rtl/StrView.kt`,
  `src/rtl/strview.hpp`), so one type carries both names and the text operations are
  natives *on the span*. Two things had to move with it: the `bytes` member (there is
  none; a view is the span) and `StrView::toString()` (gone - it existed for a `.toString()`
  on a string-pool entry that no emitted code ever wrote; the free `simse_strView_toString`
  is what sites call). No emitter change was needed, which is the pleasant part: the
  prelude declares its receivers as `StrView` and the call sites' types are spelled
  `StrView` too, so the receiver-type lookup still matches, and `typeName` prints `StrView`
  unchanged. `resources.kt`'s `StrView(Span<Char>(null, 0))` became `Span<Char>(null, 0)`.

  **The interesting part is that triviality is a performance property.** The first cut
  was one class body that always managed the union's lifetime, and it cost the
  self-transpile **~3%** (interleaved A/B, min: 731.7 -> 754.9 ms): an owning-union type is
  never trivially copyable or trivially destructible, so every `std::optional<Int>`-shaped
  slot in the compiler - and there are many (`Opt<Int>`, `Opt<StrView>`, `Opt<NameKind>`,
  plus every temporary) - turned into a value with a destructor to run and a copy the ABI
  hands back through memory instead of in registers. `Variant2Storage<A, B, Managed>` now
  has two forms, chosen by `!(is_trivially_copyable_v<A> && is_trivially_copyable_v<B>)`:
  the trivial one declares no copy, move or destructor at all (a setter starts the other
  arm's lifetime by assigning to it, `clear` is nothing), the managed one does the
  placement-new/destroy dance. That recovered essentially all of it - **min +0.7% / median
  +1.4%** (25 pairs) and **min +1.0% / median +1.1%** (30 pairs), against a null control
  that reads ±1% - so the refactor is a wash by measurement. Two things that look like
  they should share code cannot: the arms are spelled out in *each* form, because the
  union's destructor is deleted as soon as one arm has one and a common base holding it
  would carry that deletion into both forms, and the `First`/`Second` constructor tags are
  what let a `Variant2<Str, Str>` - `Res<Str>`, the emitter's hot return type - say which
  arm it is building.

  Emitted program text is byte-identical (`cmp` on the compiler's own transpile, and the
  nine `stress/*/expected.cpp` goldens pass untouched), so the change is
  representation-only and **the published bootstrap does not move** - it was refreshed
  anyway and came back byte for byte.

  Verified: `./build.bat --release` green, `bun tools/stress.js` **62/62** - the new
  `stress/optional-result` is the case that pins the union: `null` in an `Opt<T>`, an
  `Opt<Str>` payload copied *out* of the union, re-assignment between arms, `err("")` as a
  failure, `List<Opt<Int>>`, and a failed `Res<Int>` whose message is longer than the
  inline buffer copied through the union and handed back - `bun tools/smgen.js` 1/1, both
  `bun tools/bootstrap.js` fixed-point checks byte for byte, a `SIMSE_NO_PACK4` build of
  the invariant probe, and static assertions that `Opt<Int>`/`Opt<StrView>` are trivially
  copyable and trivially destructible while `Opt<Str>`/`Res<Str>` manage their storage.

- **The RTL writes `@SmGen`, and the view/stream/resource operations are resources
  (T82).** `native("sym")` was still the spelling of every prelude declaration that
  reached hand-written C++ - the `StrView` operations, `FileStream`'s methods and the
  `Resources` accessor - although the two spellings have been one declaration since T26
  (`native("sym")` is sugar for `@SmGen("cpp", "sym")`, `bun tools/smgen.js`). They say
  `@SmGen` now, so **no file under `src/` spells `native`**: the keyword stays the
  *program's* FFI spelling, `stress/native-read-file` and the equivalence fixture
  (`stress/smgen-native`, `stress/smgen-cpp`) keep it honest, and dropping it from the
  language is `agents.md` §8's call rather than this change's.

  The same pass moved the C++ those declarations named out of the headers and into three
  new `src/rtl/_res.md` sections, because a header is compiled *in* while a section is
  text a declaration reaches:

  - `strview` - the twelve view operations (`size`, `isEmpty`, `at`, `charAt`, `slice`
    x2, `startsWith`, `startsWithPtr`, `find`, `indexOf`, `substr`, `toString`,
    `spanOfStr`). `strview.hpp` keeps the *type* (`typealias StrView = Span<Char>`) and
    the **literal interop** - the comparison operators, `+`, `<<`, `simse_strView_of`,
    `simse_strView_compare`, the `Str` conversion - and that split is forced, not chosen:
    the interop is reached by the C++ compiler's overload resolution at a literal site,
    so no prelude declaration could name it and no section could be reached for it.
  - `filestream` - `FileStream`'s method bodies, as out-of-line member definitions (the
    emitter calls a handle's methods as members, so the *struct* has to keep declaring
    them; `filestream.hpp` is fields, declarations and the three reads' contract now).
    `readLineView` builds its view directly instead of calling `simse_spanOfStr`, so a
    program that reads views does not drag the `strview` section in with it - the one
    coupling the move would otherwise have created.
  - `resources` - the one accessor over the table, `simse_resources_entries`; `install`
    and the storage stay in `resources.hpp`, because the table the emitter writes calls
    them before any declaration is reached.

  **What the move costs, and why it is still the right shape.** The reach rule is
  *name*-based (`SourceGenContext.isReached`), and a name like `size`, `toString`,
  `isEmpty`, `at`, `slice` or `find` is a method on several types, so a program that calls
  `names.size()` on a `List` carries the whole `strview` section: `stress/flat-blocks`
  627 -> 749 lines of emitted C++, `stress/hello` +1 (the reworded `fileio` comment) and
  the compiler's own amalgamation +122 of 50.6 k. Nothing runs differently (unused inline
  functions are not codegen'd) - it is emitted *text*. One section per operation would
  make the reach exact at the price of twelve sections; the convention is one section per
  header's worth of operations (`listops`, `dictops`, `strops`), so it stays one.

  Verified: the `@SmGen` migration alone is **byte-identical** in the emitted C++ (`cmp`
  on the compiler's own transpile, before and after), which is the sugar relation failing
  to matter, as documented; `bun tools/smgen.js` 1/1 (the prelude now on the attribute
  side of the pair, the fixture still `native`); `bun tools/stress.js` **62/62** with the
  ten `expected.cpp` goldens re-captured by hand - their only delta is the new section
  text and that comment; `bun tools/bootstrap.js` both fixed-point checks byte for byte
  after the refresh, self-transpile 741 ms.

- **`Span<T>.atPtr`, `at` leaves `StrView`, and `native` leaves the language (T83).**
  Three asks, one theme: the intrinsics should say what they are.

  **`Span<T>.atPtr(index): *T`** is a *language body* on the span
  (`src/rtl/Span.kt`), not a C++ member - the emitter reifies it per instantiation
  (`min`/`max`'s shape) and the call site has a **type**, where the class's own methods
  print `auto` because the rules cannot name a member of a prelude data class. Its body
  is `* this[index]` and *not* `* this.ptr[index]`, which is a finding: `*` on an index
  of a raw pointer is **dropped** by the lowering today. `fun a(p: *Int): *Int { return *
  p[0] }` emits `auto _sm_expr1 = p[0]; return _sm_expr1;` - the address-of is gone and
  the C++ then fails to compile - while the container form `* xs[0]` emits
  `simse_addressOf(xs[0])` correctly (`receiverOf`'s `ExprDeref` case hands the operand's
  *value* to `operandOf`, and only a place-taking index reaches the `IndexAddr` path).
  Pre-existing, not this change's - it is recorded in `agents.md` §9 with the repro (now
  `ai/contributing.md`) - and **fixed later** by `isPointerIndex` and the `atPtr` rewrite
  (the indexer entry at the end of this log). `stress/span` covers `atPtr` - `bump`
  writes through the returned pointer into the list the span borrows, and `headByte`
  reaches it through a *view*.

  **`at` is not redeclared on `StrView`.** A view *is* a `Span<Char>`, so the span's own
  member serves it: `view.at(i)`, emitted as a member call whose type the rules cannot
  name (the same `auto` the span's `size`/`slice` already printed) - and the `strview`
  section loses its `simse_strView_at` prototype, body and reach entry.

  **A `typealias` receiver resolves in the member lookup** (`Emitter.resolveAlias` and
  the checker's mirror, applied to *both* sides of the match - the actual receiver and
  the extension's declared one, so `Span<Char>.find` is the view's `find` too). Without
  it, dropping `at` would have been the only thing the alias did, and `atPtr` on a
  `StrView` would not have existed; with it, `StrView` → `Span<Char>` and an extension
  on `Span<T>` is reachable through the view - which is what makes the alias mean
  something rather than being a spelling. Verified neutral for everything else: a probe
  of `v.size()`/`v.find(x)`/`v.slice(1)` on a `StrView` emits byte for byte what the
  name-matching compiler emitted (`cmp`).

  **`native` is dropped from the language.** The parser's `native(...)` form is gone and
  `native` is an ordinary identifier again (out of the scanner's reserved words); the two
  diagnostics that named it say "a body-less method needs an attribute" and
  "generated parameter"; `stress/native-read-file` writes
  `@SmGen("cpp", "simse_native_readFile")` (its stdout is unchanged - the attribute fills
  the same attributes the keyword did, which is what `bun tools/smgen.js` used to prove);
  and `stress/smgen-native` + `tools/smgen.js` are **deleted**, because the invariant they
  pinned (two spellings, one declaration) died with the second spelling.
  `stress/smgen-cpp` stays: it is the case where a *program* names a generated symbol and
  the `strops` section is reached for it. The emitter's **internal names still say
  `native`** (`IsNative`, `NativeSymbol`, `nativeSymbols`, `nativeExtensions`,
  `CgNativeExt`, `nativeReceiverArg`, ...): renaming them is mechanical and changes no
  behavior, so it is recorded here rather than mixed into this change.

  Verified: `./build.bat --release` green; `bun tools/stress.js` **61/61** (one case
  fewer) with the goldens re-captured by hand - `flat-blocks`, `receiver-shapes`,
  `smgen-res`, `smgen-res-collision` for the `at` removal, `smgen-cpp` for its rewritten
  comment, and `diagnostic-bodyless-method`'s expected text - and `stress/span`'s
  `expected.stdout` for the two new lines; `bun tools/bootstrap.js` both fixed-point
  checks byte for byte after the refresh, self-transpile 732 ms; and the emitted C++ of
  the compiler's own tree is unaffected by the `native` removal (the attribute path is
  the same code the keyword fed).

- **The `_make_<Name>` factories are gone, and the format of `fmtStr` is a view.** Three
  changes to the emitted surface, all in the direction of less code. The numbers below are
  interleaved A/B (`tools/_bench_ab.mjs`) of the compiler built before and after.

  *A construction is the aggregate's own brace form.* `emitDataClass` no longer emits a
  factory and `call` no longer redirects to one: a construction site writes the aggregate
  directly (`ns1_Rec{a, b}`), with the type arguments spelled when the source wrote them
  (`ns1_Box<Int>{1}`) and left to C++20's aggregate CTAD when it did not (`ns1_Box{2}` -
  verified accepted by this toolchain). The factory was doing two jobs and both move to
  the call site cleanly: deduction (its by-value parameters) becomes CTAD, and
  `std::move` is **dropped rather than lifted**, because at a call site an lvalue argument
  must be copied where inside the factory the parameter was already dead. That is exactly
  the cost the factory had. `factoryParamByValue` and `isScalarName` go with it. The
  compiler's own amalgamation drops 72 factory definitions and every `_make_`
  (245 -> 0): **38,945 -> 38,780 lines (-0.42%)**, and the binary 2,331,648 -> 2,326,016
  bytes. Three goldens pinned the old text and were re-captured by hand from
  `stress/.work/<case>/out.cpp` (`hello`, `counted-reference`, `receiver-shapes`).

  *`fmtStr`'s format is a `StrView`.* A format is a literal at every call site of this
  tree (checked: no caller passes anything else), and a literal already *is* a view, so
  the parameter takes it as it stands. Where a `*Str` parameter made the emitter build an
  owned `Str` copy of the literal just to take its address
  (`_sm_base4 = __sm_stringTable[195]; _sm_base3 = &_sm_base4; fmtStr(_sm_base3, ...)`),
  the call is now `fmtStr(__sm_stringTable[195], ...)`. Spec: `specs/built-in-types.md`.

  *A view argument that cannot become one is now a diagnostic.* `Sema.checkViewArgument`
  reports `types are not compatible: 'f' takes 'StrView' and the argument is 'Str'` for a
  `Span<T>`/`StrView` parameter and an owned `Str`/`List<T>` (handles unwrapped, literals
  exempt, and asked of *every* same-arity overload first - because
  `parseModule(Span<Token>, Str)` beside `parseModule(*List<Token>, Str)` is exactly the
  shape that made a naive check report a call that compiles). It is what makes the
  `*Str` -> `StrView` direction safe to take, since the emitter cannot see the broken call
  and `cl.exe` would name the generated file instead.

  Verified: `./build.bat --release` green (two builds - the running compiler has to carry
  the new emitter before its output can be read as the new one); `bun tools/stress.js`
  **61/61** with the three goldens above re-captured; `bun tools/bootstrap.js` both
  fixed-point checks byte for byte after the refresh, and zero `_make_` in the published
  file. **Speed, honestly:** the compiler's own runtime does *not* move - 40 interleaved
  runs give medians of **732.6 ms (before) and 732.5 ms (after)** for the self-transpile,
  which is what /O2 /Ob3 inlining the factories away should give. What does move is what
  the output costs to compile: `/O2 /Ob3` over each amalgamation measures 16,733 -> 16,421
  ms, and with the legs swapped (so the smaller file is measured *first*) 16,614 against
  16,868 - the same ~1.5-1.9% in both orders, so it is not the harness's fixed A-then-B
  ordering. Absolute times drift with the machine (a same-binary A/B mid-session read
  1,235 ms for work that measured 732 ms earlier), so only the interleaved ratios are
  worth quoting.

- **The `for` protocol is `advance()` + `current`, the enum conversions are casts, and a
  machine's method body is optimized like any other.** Four changes to the emitted shapes.

  **`value()` is gone; the `for` template reads `current`.** A `value()` returned the
  field by value, so the element was copied twice (field into the returned temporary, then
  into the loop variable); one field read copies it once. `parseFor` binds
  `val v = _sm_for1.current` (`memberExprAt`, one `GetField` in the IL), `valueMethod` and
  the `value` cases in `TypeInfer.memberReturn`/`Emitter.memberCallReturn` are deleted, the
  field is typed from the `..T`'s `Inner`, and `yieldFieldName` no longer mangles a body
  name `value`. Compiler's own output: **6 `value()` methods -> 0**. The pointer form still
  hands out the place (`current` is the element type, `*T` for `iterPtr`).

  **The prelude's `iter` hoists the length** (`val len = this.size()` before the loop, all
  three value wraps), so the `while` inside `advance()` tests a field instead of calling
  `size()`/`count()` on every resume.

  **The enum conversions are casts, one line each** (`enum class X { A, B = 4 };`, and
  `inline X ns_simse_X_fromInt(Int value) { return (X) value; }`). `fromInt` answers the
  enum, unchecked, instead of `Opt<Enum>` - a **spec change**, recorded in
  `specs/declarations.md`; `toInt()` stays `static_cast<Int>(x)` at the call site. The
  compiler's own tree: **9 enum blocks + helpers, 127 lines -> 18**.

  **A machine's method body runs the linear optimizations.** `linear/Yield.kt` writes those
  bodies *after* the body's own half of the pipeline, so nothing had folded them;
  `emitMachine` now runs `linOptimizeBody` over each. The fold is the label contiguity the
  lowering leaves (`L2:; LYend:;` -> one label, the dispatcher's jump re-aimed).

  Verified: `./build.bat --release` (two builds), `bun tools/stress.js` **61/61**,
  `bun tools/bootstrap.js` both fixed-point checks byte for byte after the refresh.
  `stress/yield` and `stress/generic-yield` read `current`; `stress/language-tour` exercises
  the unchecked `fromInt` (`expected.stdout` re-captured). Emitted size: `stress/for-container`
  **38,309 -> 38,280 bytes**, `stress/language-tour` **37,677 -> 37,236**.

- **Comment and formatting pass over every Simse source.** `src/**/*.kt`: 21,884 ->
  19,610 lines, tokens unchanged. The comments had grown into essays - the history of the
  deleted C++ ring, restatements of the code at hand, a paragraph per spelling decision -
  and the editor's Kotlin formatter had left wrapped call sites behind. Cut: history and
  narration, restatement, `// ---- banner ----` separators, bold markup. Kept, in one or
  two lines each: the rule or invariant an editor would break without knowing, and the
  pointer to the spec or symbol that owns a decision.

  Verified two ways, both cheap enough to run after every file. `tools/_codecmp.mjs` proves
  a file is comments-and-whitespace only, by tokenizing (string/char literals verbatim,
  multi-char operators as one token - the formatter is known to split `<<` into `< <`, and
  a whitespace-blind check would miss that). `tools/_maskcmp.mjs` proves the whole tree
  transpiles to the same C++ once the `// path:line` source comments are masked, against
  `build/base.cpp`, the pre-pass amalgamation. Then `bun tools/stress.js` 61/61 and both
  `bun tools/bootstrap.js` fixed-point checks byte for byte after the refresh - the
  published bootstrap embeds source line numbers, so it moved with the sources.

  `specs/**` and `impl_specs/**` had the same pass in prose (-22% and -12..22% by file):
  porting history, migration status, and rules restated as their consequences removed, with
  every normative rule, table, symbol name, status line and measurement kept.
  `impl_specs/capability-matrix.md` lost its opening port-era matrices - stale, they listed
  the deleted `native` and `switch`, a checked `fromInt`, `cursor.hpp`, `when`-as-missing -
  for a short header; the log below is otherwise untouched.

- **`Dictionary.getPtr`: the value's place, and the sema quadratic is gone.** `SmDictionary`
  gained `valuePtr(key)` (the row lookup + the value's address, `null` when absent), the
  `dictops` section gained `simse_dict_getPtr`, and the prelude declares
  `getPtr<K, V>(key): *V`. `get` is built on it and `has` is the pointer test
  (`simse_dict_getPtr(self, key) != nullptr`), so one walk serves all three. Neither `get`
  nor `has` packs holes any more - they answer from the row lookup - and only the
  iterator-producing calls (`find`/`begin`/`end`) pack.

  The compiler's own lookups use it: **78 sites**, mostly `val x: AstXmlNode =
  d.get(k).value()` becoming `val x: *AstXmlNode = d.getPtr(k)` (a pointer, passed on to the
  `*AstXmlNode`-taking helpers) and `has`+`get` pairs collapsing to one lookup. The
  `get`-append-`insert` write-back became an in-place append - `List` is a value type, so
  appending through the pointer is what the copy-then-insert did without the copy, and it
  drops a self-assignment. That is `collectGlobal`'s and `TypeInfer`'s symbol collection, the
  T40 suspect.

  **Measured** (`tools/_quad.mjs`: one file of `N` two-line functions, `--root` it and
  transpile; the before compiler is `build/old_simse.exe`, built from the previous published
  bootstrap; three interleaved rounds, best of each):

  | declarations | before | after |
  | --- | --- | --- |
  | 1,000 | 168 ms | 83 ms |
  | 4,000 | 1,433 ms | 250 ms |
  | 8,000 | 5,412 ms | 498 ms |

  8x the input cost 32x the time before and costs 6x now: **sema is linear in a single
  file's declaration count** (T40). The 8,000-declaration program's emitted C++ is
  byte-identical between the two compilers.

  Verified: `./build.bat --release`, `bun tools/stress.js` **61/61** (the `dictionary` case
  gained a `getPtr` read, an in-place write and a null test; three `expected.cpp` goldens
  re-captured by hand for the changed `dictops` text), and both `bun tools/bootstrap.js`
  fixed-point checks byte for byte after the refresh. Three goldens - `flat-blocks`,
  `smgen-res`, `smgen-res-collision` - pin that section's text, so a `_res.md` edit reaches
  them.

  Found while writing the case: a statement starting with `*` and following another
  statement is parsed as a *multiplication continuation* (`*p = v` on its own line reads as
  `... * p = v`), which reaches emission as `assignment target (Expr.Binary)`. Workarounds:
  make it the block's first statement, or parenthesize (`(*p) = v`). Recorded in
  `stress/dictionary`; the parser rule itself is unchanged.

- **A parameter every call site passes the same literal is folded away (constant parameters).**
  `src/parser/ConstParams.kt` (`cpFoldConstParams`) is a whole-program AST-to-AST rewrite that
  runs in the driver with the `!!` expansion, once every module is parsed and before sema
  (`impl_specs/const-params.md`). A name-level gather records every plain-name call site and every
  name read as a value over the prelude and the program; a candidate is a program function with a
  body, declared exactly once, that is not `main`. It folds the first parameter that is a *value*
  parameter (not `*T`/`&T`) whose every call site passes the exact same syntactic literal (kind
  and text, never line/column) at an argument count equal to the parameter count: the parameter is
  dropped, a typed local (`val p: T = <literal>`) is prepended to the body, and every call site
  loses that argument. A name used as a value, a member call (the receiver form), a differing
  literal, a generic-name call and a `null` all decline. The typed local is what lets a yielding
  body's parameter become a machine field (`impl_specs/yield.md`) - `stress/machines` shows
  `everyOther(n)`/`countdown(from)` folding with the local as a struct field.

  The signature is why this cannot live later: the emitter reads a declaration's parameters from
  the AST at emit time and lowers that same AST body into the IL (`Codegen.kt`'s `emitFunction`),
  and the passes under `src/optimizations/` see one already-lowered body at a time - a signature
  is not theirs to move.

  The fold is invisible in a program's stdout, so `stress/fold-const-params` pins it: `logMe`
  (the same literal at two call sites) folds to `void ns1_logMe()`, while `maybe` (differing
  literals), `Str.tag` (receiver form only) and `markIt` (also passed as a value) keep their
  parameters - `expected.cpp` is the proof. The pass reaches the compiler's own source too: over
  `src` it folds, among others, `xmlIntAttr`'s `fallback` (`0` at both call sites),
  `escapedSnippet`'s `maxLen` (`10`), `ilSetShow`/`profSetEnabled`'s `value` (`true`) and
  `propGenericName`'s `name` (`"Res"`), and the folded local then feeds the existing linear
  constant propagation (`foldConst`), which collapses `logMe`'s dead branch.

  Verified: `./build.bat --release`, `bun tools/stress.js` **38/38**, and both
  `bun tools/bootstrap.js` fixed-point checks byte for byte after the refresh. Two emission
  goldens moved on purpose - `stress/objects/expected.cpp` (`makeAdder(10)` -> `makeAdder()` with
  `factor = 10`, `area(3, 4)` -> `area(4)` with `3 * height`) and `stress/machines/expected.cpp`
  (the folded yieldable parameters) - re-captured from the run.

- **A `json` source generator, and the serializers a program's types produce.** The `json`
  module (`src/modules/json/`: `api.kt` plus a `generators/JsonGen.kt`) holds the first
  generator whose output is Simse *built in code* rather than read from a resource, so it reads
  the program's own type structure. A program names the module (`--module src/modules/json`)
  and writes `import json` then `value.toJson()`; the declaration it binds to is
  `@SmGen("json") fun T.toJson<T>(): Str`, and the generator emits one concrete
  `fun T.toJson(): Str` per type, recursively: a data class is an object of its fields'
  serializers, a scalar a leaf.

  The API is an extension, not a free `toJson<T>(value: *T): Str`, and that is forced, not
  chosen: a plain-name call is resolved by name and arity alone (`Emitter.findFunction`), so an
  overload set of `toJson(*T)` cannot be typed at a call site - the argument's handle (a `*T`
  wants the value's address) is read off the callee, and there is no single "the callee", only
  whichever same-arity overload the lookup returned. A member call is resolved by the receiver's
  type, the shape `toString` has, so `value.toJson()` picks the right serializer. The experiment
  is the evidence: one `toJson(*Point)` overload takes the address at `toJson(p)`, two
  (`*Int` + `*Point`) do not, and the C++ fails to convert the value.

  The output is the transitive closure, **once per type**: the set is keyed by the type's name, so
  a program with many `Int` fields carries one `Int.toJson`, and a `toJson` the *program* writes
  for a receiver type is found first and left alone. `stress/json/expected.cpp` pins it - one
  prototype and one definition per type. The generated module is `rtl` (the driver's synthetic
  reparse module) and begins with one `import` per package a serialized class lives in; the fixed
  quoting helper is the `json:helpers` section of `src/rtl/_res.md`, read as Simse text rather
  than escaped inside the generator. Only *named* types are supported so far (a `List<T>`/`Opt<T>`/
  `*T` field or a generic class is a diagnostic naming it), and generation is program-wide rather
  than per reach - both are the deferred step in `impl_specs/generators.md`.

  Verified: `./build.bat --release`, `bun tools/stress.js` **39/39** (the new `stress/json` case is
  the end-to-end proof - it names the module from its `compiler-args` and imports it, and its
  golden pins the once-per-type emission), and both `bun tools/bootstrap.js` fixed-point checks
  byte for byte after the refresh.

- **The module layout, and a repeatable `--module` list.** Modules are directories under
  `src/modules/`, one per module (`json` first), each with its compiler-side sources in a
  `generators/` subfolder by convention. The driver gained a repeatable `--module <dir>` (the old
  `--module-root` is the same option) beside `--root`, and the two mean different things:

  - **`--root <dir>` is a tree**, scanned whole - what the compiler's own build does
    (`--root src`), and why `src/modules/**/generators/*.kt` is compiled into the compiler.
  - **`--module <dir>` is a module**, scanned without its `generators/` - so a program that names
    it gets the module's declarations (`api.kt`) and never its generator sources, which are
    written against the compiler's own packages (`sourcegen`, `common`).

  Duplicates merge: a directory named twice (a repeated `--module`, or the same directory under
  `--root` and `--module`) is kept once, compared by canonical path (`driverDedupRoots`). The
  generated code is merged **in memory** by the driver's reparse pass - no output directory is
  written, and nothing stale can be picked up by a later build.

  One consequence worth stating, because it is what makes the module's `api.kt` safe to keep in
  the compiler's own tree: the `json` generator acts only on a program that *imports* `json` and
  skips the module's own package, so the compiler building itself generates nothing (the
  two-phase build that added `api.kt` is the usual surface-change step, `agents.md` §6).

  The `io` module (the next one: paths, directories and the file operations) is not moved yet for
  two reasons: `FileStream` is a *type*, and a type cannot carry `@SmGen` in the language, so a
  program module would emit a struct that clashes with `filestream.hpp`; and a module declaration
  is emitted unconditionally (only a *prelude* declaration is reach-bounded), so moving `fs.kt`
  would make every program that names the module carry the file I/O. Both are the module work's
  next pieces.

  `stress/README.md` documents the case's new `compiler-args` file (one line of extra transpiler
  arguments, after `--root src -o out.cpp`), and `stress/json` uses it for
  `--module src/modules/json`.

- **A module owns its resources, and its declarations are reach-gated.** Four pieces landed
  together, each small and each needed to make the module boundary real:

  - **`emit: reached`** (`src/sourcegen/ResGen.kt`): a section marked that way is gated by the
    reach set *even when the declaration that names it is a module's* - a prelude declaration was
    gated already, a program's was not. `filestream` is the first, so the `io` module hands out
    `readLine` without every program that names `io` carrying the stream C++ (the compiler's own
    build proves it: `FileStream::readLine` is absent from its emission).
  - **The `io` module** (`src/modules/io/api.kt`): the file and directory operations
    (`listFiles`, `listFilesDirect`, `writeFile`, `pathCanonical`, `pathIsDirectory`,
    `pathExists`, `eprintln`, the three reads and `close`/`fileSize`) moved out of the prelude.
    `FileStream` is the one thing that stayed (`src/rtl/fs.kt`): a *type* cannot name its C++
    with `@SmGen` in this language - attributes are methods-only - so a `data class` in a program
    module would be emitted as a struct clashing with `filestream.hpp`. `Driver.kt`,
    `resources/Resources.kt`, `sema/Async.kt` and `codegen/IlCodeGen.kt` `import io`; a program
    reaches the module with `--module src/modules/io`.
  - **A module's C++ is the module's resource.** `fileio` and `filestream` moved from
    `src/rtl/_res.md` to `src/modules/io/_res.md`, and the `json` generator's helper to
    `src/modules/json/_res.md`. The RTL's file is the *prelude's* C++ now. The pay-off is the
    size win asked about earlier: **a program that does not name `io` no longer carries the
    ~139 lines / 4 KB of platform file I/O** (nine `expected.cpp` goldens lost exactly that
    block).
  - **`tasks` stopped depending on `fileio`.** The workers' read called
    `simse_native_readFile` by forward declaration, which only worked while `fileio` was
    force-emitted; it reads its file with `std::ifstream` inline now (`src/rtl/_res.md`), the
    cross-section dependency the move exposed.

  Alongside them, **a module's `sourcegen: true` no longer blocks a compilation**
  (`driverExpandRoot`): the compiler carries the built-in generators, so naming such a module
  works, and a declaration whose generator it lacks fails at emission with the generator named
  (`stress/diagnostic-manifest-sourcegen`, whose module now declares `@SmGen("nope")` - the old
  hard error was the deferral's placeholder).

  Verified: `./build.bat --release`, `bun tools/stress.js` **39/39**, and both
  `bun tools/bootstrap.js` fixed-point checks byte for byte. The compiler's own emitted C++ came
  out **byte-identical** to the published bootstrap, so no refresh was needed: the move changed
  which resource file a section is read from, not the text the emitter places. Nine
  `expected.cpp` goldens were re-captured for the `fileio` removal, and `stress/native-read-file`,
  `stress/read-lines`, `benchmarks/onebrc` and `examples/async` gained `--module
  src/modules/io` (the first through its `compiler-args`, the examples through their build
  commands).

- **A `+` chain, and an `fmtStr` with a literal format, are one `Concat` instruction - and one
  buffer.** The language's `+` is binary, so `a + b + c` lowered to two instructions with a
  `Str` temporary between them. `Str::operator+` reserves only its own pair, so a chain of *n*
  parts allocated *n-1* times and copied the prefix each time (quadratic). An `fmtStr` call was
  worse in a different way: the format was a runtime string, re-scanned on every call to count
  `|` and find the pieces. Both now have the shape Java 9's `StringConcatFactory` has: **sum the exact
  lengths, allocate once, write each part into its own slot** - and for `fmtStr` the split
  happens at compile time, so no format is scanned at run time.

  - **A new IL instruction, `Concat`** (`src/linear/LinearForm.kt`, `impl_specs/linear-il.md`):
    `dst = concat(part, ...)`, one operand per part, signature `Var,Value...`. It is the
    IL's first instruction no *lowering* builds.
  - **`src/linear/MergeConcat.kt`** builds it, as a post-pass over the *instruction list* -
    the one place a slot's type and a chain's shape are both visible at once, which is why it is
    not a `src/optimizations` pass (those see the statement list, where the expression
    lowering has already split the chain) and not the emitter's (a text decision could not reuse
    a slot's type). It runs per body in `ilFuseConcatUnit` (`IlCodeGen.kt`, called from
    `emitBodyAt` and from the `--showLinearRepresentation` dump, so the dump shows exactly the
    IL the emitter reads).
    - **A chain folds left to right.** `t = a + b` immediately followed by `s = t + c`, with
      `t` read exactly once, becomes `s = Concat(a, b, c)`; because each instruction's own
      `Concat` is the *previous* instruction for the next one, a chain of any length folds in a
      single pass.
    - **An `fmtStr` splits at compile time.** The `Pack`/`Deref`/`Call` triple must be
      adjacent, the format must be a *literal* with no backslash in it (an escape could hide a
      pipe or a quote, and re-encoding the pieces would be a second decoder), and its `|` count
      must equal the packed item count - the counts the runtime itself checks. Pieces become
      `Concat` operands, empty ones dropped.
    - **An integer part is only ever a *fold*.** `s + n` in C++ appends `(char) n` - one
      *byte* - so a `+` operand that is a number refuses the fusion, and only a `toString` the
      chain absorbs hands its receiver over as digits. The same reason refuses a `Char` fold
      (a `Char` *is* an `Int8`, so "one character" and "a number" would be one part kind),
      and the same rule refuses a format that is a variable, a `StrView` *slot* (it could look
      into the destination), a `|` count that does not line up, and a destination the chain
      reads more than once, or not first. The code then stays as it was, which is what makes
      this a pure optimization. `stress/concat` pins the refusals: a `StrView`-valued format
      and `fmtStr("a=|b=|", a)` still call the runtime `fmtStr`, whose answer (the format,
      unfilled) is the program's output.
    - **The destination has to be a slot with a declaration**, because the expansion *writes*
      where the instruction stands and a slot with no type node is declared by the instruction
      that assigns it (`ilDeclaredAtTop`); the fusion refuses one, and a rewrite it refuses
      must put back what it had already absorbed (`rollback`, which re-appends the *taken*
      instructions - cutting the list back is not enough, since a consume only ever removes
      from the end).
    - **The temporaries a chain left lose their `Declare`** (the slot has no writer left), so
      the emitted C++ is shorter as well as faster: `stress/objects` lost six `List<Str>*`
      slots and their `Pack`/`Deref` pairs.
  - **The emitter *expands* the instruction - there is no `cat` function**
    (`ilConcatStatements`, `src/codegen/IlCodeGen.kt`), so the C++ compiler sees
    straight-line code it can fold instead of a variadic call it has to trust. The expansion
    sums the parts' *exact* lengths, performs **one `resize`**, and then fills the slot with a
    pointer that advances by each part's length - `s.resize(<sum>); char* p = s.data();
    std::memcpy(p, "x=", 2); p += 2; simse_strAddInt(p, n, c); p += c; ...` - so each part is
    computed once and copied once, there is no `clear`, and no per-part `append`. The whole
    expansion is one C++ **block**, so its temporaries (`__sm_catAt<k>`/`__sm_catP<k>`/
    `__sm_catC<k>_<j>`, from a per-emitter counter so two chains in one scope cannot collide)
    cannot be jumped into and need no place in the function's declaration group.
    - A *literal* part contributes a compile-time integer (`cgLiteralByteLength`) and is copied
      with a constant-size `std::memcpy` - one register or vector store. A one-byte literal is
      a `Char` write instead (the same byte store, spelled so it survives an unoptimized
      build), and an empty one contributes nothing at all - no count, no write, no pointer -
      so `fmtStr("")` and a chain of nothing but empty literals are one `resize(0)`. A `Str`
      part contributes `.size()` and is copied with a runtime `memcpy`; a `Char` is one byte.
    - An **integer part is counted by a bit scan and written by `simse_strAddInt`** - never a
      `Str` of its own, and never `snprintf`: `std::bit_width(magnitude)` plus one
      power-of-ten comparison (`(bits * 1233) >> 12` is `floor(log10)`, or one off) gives the
      exact count, and one `Int64` overload serves every width (a narrower integer widens
      with the same digits). The digits go two per step out of a `"00"`..`"99"` table, right
      to left inside the slot, the sign taken off first and the magnitude made unsigned
      before negating (so `Int64`'s minimum is right). The count is kept in a temporary,
      because the sum and the pointer's advance both read it.
    - A destination that is also the chain's first part (`s = s + x`) keeps the bytes already
      there (`at = s.size()`) and writes from there, which is what makes `while (...) s = s +
      "z"` grow linearly; every other destination is overwritten from byte zero by the
      `resize` and the writes together, so it needs no `clear`.
    - A `Bool` has no digits to render and is not hot, so it goes through the *text* path as a
      `StrView` over a two-entry `"true"`/`"false"` table. A float is not folded at all - its
      length is only known by formatting it, so the `toString` call stays and hands over *one*
      `Str`, made ahead of time.
  - **The primitives are a resource section of their own** (`strcat` in `src/rtl/_res.md`):
    `simse_strCountDigits(Int64)` (the bit scan above), `simse_strAddInt(char*, Int64, Int)`
    (the two-digit writes) and `simse_strBoolView(Bool)` (the two-entry table). No program
    names one, so the emitter records the reach itself (`referencedNames.insert`, the rule the
    `main` argument list's `simse_list_append` already followed); the anchor the section hangs
    on is `@SmGen("res", "strcat", "simse_strAddInt")` in `src/rtl/rtl.kt`, and the
    section's `forward` text *is* the declaration, so it places no prototype of its own. Its
    *own* section rather than an addition to `strops`/`listops`, because those are shared -
    reaching one operation carries all of them. A program's own `append`/`appendStr` are
    `listops`; the v2 `appendText`/`appendChar`/`appendInt`/`appendBool`/`countText`/
    `countBool` primitives are gone, since nothing but the expansion ever named them.
  - **A `toString` a chain absorbs hands over its *receiver*, not a `Str`**: `t = n.toString()`
    immediately before `s = t + x` becomes a number part, so `"n=" + n` has no intermediate.
    A receiver read through a handle - a field's address, `simse_addressOf(obj.count)` - is the
    one shape where the value has to be spelled, and it is spelled `(*_sm_baseN)`, the same
    dereference the RTL's own receiver conventions use. `stress/concat` pins it (`t=3`).

  The shape was chosen by an isolated benchmark kept in the gitignored `build/digits/`
  (`count_digits.cpp`: the bit scan against the if-tree and the `/1000` hint, a `thread_local`
  collector against writing into the slot, `to_chars`, and hand copies against `memcpy` - a
  constant-size `memcpy` measured the same as `*(unsigned int*)` and five times a runtime
  length). Four integer parts in one chain measured 3.4/4.4/6.3/8.9 ns (small/medium/Int32/
  Int64) against the earlier `snprintf` append's 31.9/36.8/43.9/56.3.

  Verified: the compiler was rebuilt from HEAD's published bootstrap (the v2 compiler emits
  symbols this section no longer defines), then `bun build.js --release --out
  src/simse_bootstrap.cpp` regenerated the published bootstrap from its own emitted C++,
  `bun tools/stress.js --release --jobs 4 --keep-going` is **40/40** (the case is
  `stress/concat`), and `bun tools/bootstrap.js` holds both fixed-point checks byte for byte.
  Four `expected.cpp` goldens were re-captured (`concat`, `fold-const-params`, `machines`,
  `objects`) - every difference an expansion, the `strcat` section, or a `Declare` the fusion
  left dead.


- **The fusion has an off switch, and turning it off found a hole.** `--no-concat`
  (`ilNoConcatFlag` / `ilNoConcat` / `ilSetNoConcat` in `src/linear/MergeConcat.kt`, parsed
  in `src/compiler/Driver.kt`) skips `ilFuseConcat` entirely, so one binary emits both
  shapes and the two can be measured against each other. On the same program the `strcat`
  section and every expansion disappear with it: over the five concat-reaching stress cases the
  C++ shrinks by 6.5-8.8 KB, and `stress/json` - which reaches no concatenation at all - is
  **byte-identical**, which is what pins the switch to this pass and nothing else. Every case's
  program output is byte-identical on and off, and a formatting loop (two chains a round, text
  and integers, 300k rounds) measures **4-5 ms fused against 45-51 ms unfused**, same total.

  - **What it exposed: a bare non-`Str` `fmtStr` item only builds while fused.** The pack
    caller `packArguments` does coerce each trailing argument (`convertArgument`), but that
    function returns the argument unchanged when the two types differ - a comment there says the
    conversion is skipped so the call "stays the type error it was", which assumes the *checker*
    rejected it. It did not: `Sema.checkCallArgs` `return`s for a pack target without checking
    the elements against the list's element type (`Sema.kt:1163`). So `fmtStr("n=|", n)` with an
    `Int` `n` passes the front end, emits `List<Str>{n}` - not C++ - and compiles only because
    `MergeConcat` absorbs the `Pack` and formats `n` itself. `--no-concat` therefore cannot build
    such a program; it builds every program that writes `.toString()` first, which is what the
    compiler's own sources and every stress case do. Closing it is a language decision, not a
    bug fix: **either** make the checker reject a packed element that is not the element type
    (the rule `convertArgument`'s comment already assumes; the fusion's number handling then
    only serves a folded `toString` in a `+` chain), **or** make the lowering coerce *and* teach
    `fmtStrParts` to absorb the inserted `toString` so the fused path stays digit-direct. Until
    one is chosen, the off switch is meaningful for `+` chains and for `fmtStr` over `Str` items.

- **A `when` over string literals tests the length first, not the whole string.** A `when` is
  desugared in the parser (`Parser.kt`'s `parseWhen`), so the arms were a chain of
  `subject == literal` comparisons - one `simse_strView_compare` per label, which is an
  out-of-line `memcmp` for a text of a few bytes. When *every* label of every arm is a string
  literal (a length is a compile-time property only for a literal), the desugar now also binds
  the subject's length in a second template (`_sm_when<n>_n`) and guards each label's test:

  - `<len> == L && subject == "..."` for two bytes or more;
  - `<len> == 1 && subject[0] == '<c>'` for one byte - the byte *is* the text, so no string
    compare is left;
  - `<len> == 0` for `""`, the only text of length zero, so no content test either.

  Every guard is a *necessary* condition of `==` (`==` on a string means the same length and the
  same bytes), so the predicate is unchanged and only the tests got cheaper. That is what makes
  the rewrite safe to do in the parser, before any type is known: it needs no labels, no `goto`,
  no reordering and no duplicated arm body - the arm bodies, their order and the `else` are
  exactly what the old desugar built. An arm whose labels span two lengths (`"<", ">", "<=",
  ">="`) is the case that would have forced a label-and-`goto` structure with a shared body; the
  per-label guard has no such problem. The first byte is spelled into a `Char` literal only when
  it is printable ASCII (the quote and the backslash escaped), so no byte ever has to become an
  integer or leave a `Char`'s range; a byte with no spelling simply keeps the plain comparison.
  `common/literals.kt` is the decoder this and the emitter's `cgLiteralByteLength` now share
  (`litByteLength`), because a length the two disagree about would be a miscompile.

  - **Two switches, both for measuring.** `--no-when-dispatch` takes the guards off (the plain
    chain), and `--when-first-char` *adds* the first-byte guard to a label of two or more bytes -
    the assumption being that a `Char` load rejects a same-length label before its `memcmp`. The
    guards are on by default; `--when-first-char` is not.
  - **Measured on the compiler's own self-transpile, neither one pays.** The rewrite lands in the
    compiler's body - its emitted C++ goes from 464 string comparisons to 153 length tests, 14
    char tests and 420 comparisons (44 labels became exact) - yet the self-transpile does not
    move: `dispatch` 1250 ms, `no dispatch` 1262 ms, `first-char` 1259 ms on one 15-round
    interleaved run, and 1240/1237/1242 ms on a 25-round one, with the paired per-round deltas
    changing sign between the two runs (mean `+1.7` ms, wins 14/25 at 25 rounds). The transpile
    is parsing, the AST walk and allocation, with a few hundred `when` labels nowhere near its
    hot path, so this is the wrong workload to justify the rewrite - a classifier loop over
    string keys (the shape `cgPrecedence` has, called in a loop rather than per expression) is
    the one that would show it. The first-char guard's own first run looked 12 ms *worse*, which
    did not reproduce either: at this scale both are below the noise.
  - **The corpus had no string `when` at all**: 40/40 passed with *zero* golden changes when the
    rewrite landed, which is why `stress/when-strings` exists now - mixed lengths, an arm whose
    labels span two lengths, a `StrView` subject, an arm that is a constant rather than a literal
    (left alone), and the same program run with the guards on, off and with `--when-first-char`,
    all three byte-identical in output.

  Verified: `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js`
  - both fixed points byte for byte, with the compiler's own string `when`s rewritten in its own
  emitted C++, which is the real test of the rewrite; `bun tools/stress.js` **41/41**.

- **The profiler indexes its rows, and its table is CSV.** `--profile` used to key its runtime
  table by the body's *name*: `Dictionary<Str, ProfileRow>`, one hash-and-`Str`-compare per body
  entry, and the report sorted an `order` list of strings and formatted them with
  `c_str()`. Every emitted body also carried its name as a string literal, so `xmlKind` - a
  one-field compare called millions of times - paid a dictionary lookup to be counted. The rows
  are now a `List<FunctionData>`, indexed by a dense `Int` the emitter hands out while it writes
  the bodies (`Emitter.profIndexOf`), and a measurement is one array index and two clock reads:
  `ProfileScope(Int index, List<FunctionData> *)` increments `calls` in its constructor (entry)
  and banks the elapsed microseconds in its destructor, and `measure(Int)` grows the list to the
  index the first time it sees it. The names became one table of constants,
  `simse_profiling::kMethodNames[]`, written with the bodies (`Emitter.emitProfileNames`, after
  `emitFunctions(false)`, because the last index only exists then); they are C++ string
  literals, so the report names a row without building a Simse `Str`. No dictionary, no `Str`,
  no per-entry allocation is left in the runtime.

  - **The report is CSV, and it goes to a file.** The aligned stderr table became
    `name,total_us,calls`, biggest total first, with a header; a row whose `calls` is zero (a
    measured body the run never entered) is omitted. The default destination is the file
    `simse_profile.txt` (`--profile-file <path>`, and `bun build.js --profile` passes it
    through); `--profile-file -` keeps it on stderr, and an unopenable path falls back there.
    The path is a transpile-time constant (`simse_profiling::kProfileFile`), because `--profile`
    is a build mode and not a program's own argument.
  - **The proof file.** `src/simse_profile.txt` sits beside the bootstrap: the CSV a release,
    profiled compiler wrote about its own `--root src` run (769 measured bodies; `main` 5.9 s
    inclusive, `ns1_emitFunction` 1818 calls, `ns8_foldExprsUnder` 1.86M). The `calls` column is
    exact; `total_us` is one machine.

  Verified: a profiled `stress/strings` program writes a correct CSV and prints the same to
  stderr with `--profile-file -`; with the flag off `bun tools/stress.js` is **41/41** (no golden
  moved - the flag returns the empty string at every hook, and `Emitter.profIndexOf` returns
  early, so the emitted C++ is byte-identical), and
  `bun build.js --release --out src/simse_bootstrap.cpp` + `bun tools/bootstrap.js` give both
  fixed points byte for byte.

- **The profiler names packages, and it can count nanoseconds.** Two follow-ups on the indexed
  table. First, the compiled body names in the report were the mangled C++ symbols -
  `ns1_emitProgram`, `ns7_linFinishForEmission` - which the compiler alone can read. The
  `nsN_` prefix *is* the package (`Emitter.collectPackages` assigns it in sorted package order),
  so `Emitter.prettySymbol` rewrites a leading prefix to the package and the table now reads
  `codegen::emitProgram`, `linear::linFinishForEmission`, `optimizations::foldExprsUnder`, with
  `main` and the `rtl` prelude bodies passing through unprefixed. Only the profiler's table is
  spelled this way; the emitted symbols stay mangled, and the rewrite happens once per distinct
  body, when its index is handed out. Second, `--profile-nanos` switches the emitted timer from
  `simse_nowMicros()` to `simse_nowNanos()` and the CSV column from `total_us` to `total_ns`;
  `bun build.js --profile-nanos` passes it through. Because a nanosecond count is ~1000x a
  microsecond one (an `Int32` wraps it in ~2 s), the instant and the count are `Int64` in both
  units - `FunctionData.total`, `FunctionData.calls`, `ProfileScope::start_` and both clocks all
  return/hold `Int64` - so the unit is a display choice, not a range one.

  - **A third clock.** `simse_nowNanos` joins `simse_nowMillis` / `simse_nowMicros` in the
    `timeops` section of `src/rtl/_res.md` (the section carries `emit: always` precisely
    because the profiler's runtime is emitted by the compiler, so the clock is in every program
    whether or not the program asks for the time). `steady_clock` on Windows resolves to ~100 ns,
    finer than the microsecond reading.

  Verified: a profiled `stress/strings` program writes `strings::partStrIsEmpty` names, and with
  `--profile-nanos` the same program writes `name,total_ns,calls` and measures through
  `simse_nowNanos()`; the checked-in `src/simse_profile.txt` is regenerated from a release,
  profiled compiler (`codegen::emitProgram` 5.3 s inclusive, `codegen::emitFunction` 1826 calls);
  the 11 `.cpp` goldens that carry `timeops` were re-captured (the only change is the added
  clock), `bun tools/stress.js` is **41/41**, and
  `bun build.js --release --out src/simse_bootstrap.cpp` + `bun tools/bootstrap.js` give both
  fixed points byte for byte.

- **A backtick string is the language's raw, multi-line literal.** Written between two
  backticks, it has no escape and no interpolation: the next backtick ends it, so a backtick
  cannot appear inside, and every byte between them is the content - a real newline included,
  which is what lets a string span lines (JavaScript's delimiter, C#'s verbatim semantics,
  without the `@`). The scanner has one more matcher (`matchRawStringLiteral`,
  `src/lex/Scanner.kt`), ordered *last* in the rule table on purpose: a backtick is the one
  character no earlier rule accepts, so only a backtick ever reaches it and no other token pays
  for the rule. The parser then turns the token into an ordinary string literal rather than a
  new node kind: `Parser.stringTokenText` hands a backtick token's raw text to `litRawString`
  (`common/literals.kt`), which spells it as the `"..."` literal denoting the same bytes - a
  backslash and a quote escaped, each line ending one `\n` - so the AST text, the string pool,
  the length index, the `when` guards and the `StrView` a literal resolves to are all exactly a
  regular literal's, with no special case anywhere downstream.

  - **Line endings are normalized, and that is the point.** A source file is CRLF on Windows and
    LF elsewhere (the repository's own `Profiling.kt` is CRLF), and a raw multi-line string
    would otherwise carry a `\r` into the value and into the pool. `litRawString` maps CRLF and a
    lone CR both to one `\n`, so the string is the same whichever line endings the checkout has -
    what JavaScript's template literals do, and what keeps the bootstrap's fixed point byte for
    byte across checkouts.
  - **It is how the profiler's C++ is now written.** `src/profiling/Profiling.kt`'s prelude -
    ~110 lines of `appendStr("...\n")` calls, one escaped C++ line each - is one backtick string
    per run, with the four computed pieces (the clock, twice, the unit and the file path)
    concatenated in; `Codegen.preludeText` is the same for its five lines. The only cost is that
    the embedded C++ comments could no longer use backticks themselves (nothing escapes one), so
    the few that did were reworded; the emitted C++ is otherwise byte-identical, which diffing a
    `--profile` program's runtime against the previous compiler's shows.

  Verified: `stress/raw-strings` (new) pins a multi-line string, an embedded `"` and `\`, an
  empty backtick string, equality with the escaped `"..."` form, `startsWith`, and a backtick
  string as a `when` label - with its `expected.cpp`; `bun tools/stress.js` is **42/42** (41 +
  the new case, with no other golden moved); `bun build.js --release --out
  src/simse_bootstrap.cpp` + `bun tools/bootstrap.js` give both fixed points byte for byte;
  and a `--profile` build of `stress/strings` emits the same runtime as before apart from the
  reworded comments.

- **The literal folds are one traversal, not four - and the self-transpile drops 8.4%.** The
  fourth reading of the profile (`src/simse_profile.csv`) put `foldExprsUnder` at
  **1,867,455 calls / 23.2%** of the run, with `foldGlobalRule`, `foldArithRule`,
  `foldCompareRule` and `foldToStringRule` each standing at **368,444** - i.e. the same tree,
  walked once per rule. The four folds were four registered passes inside `linOptimizeBody`'s
  fixpoint, so every body's expressions were traversed four times a round (and the round
  repeats). `foldExprsUnder` also copied `node.Children` (`toList()`) at *every* visit, fold or
  no fold, and returned by value - so the traversal itself, not the rules, was the cost.

  - **One walk, four rules.** `FoldExprs.kt`'s walk now takes a list of rules
    (`typealias FoldRule`), offered bottom-up in order at each node, and a rule's output is the
    next one's input - so a fold one rule just made is seen by the rest at the same visit. The
    list is `foldAllRules()` (`PassFoldAll.kt`, the new pass): a constant global, integer
    arithmetic, a comparison, `toString` - the order the passes used to run. `foldConst` stays
    its own pass (its rule reads a table the pass counts per body *before* walking), now with a
    one-rule list. The four `linFold*Body`/`linFold*Pass` registrations are gone; each rule stays
    in its own file, beside its subject.
  - **The mechanism, measured.** A profiled compiler after the change reads `foldExprsUnder`
    **467,924 calls** (from 1,867,455, **-75%**) and `foldExprsInList` 2,550 (from 10,168); each
    rule is still called ~368,735 times, because they are now four rule *applications* per node
    of one traversal rather than one rule per four traversals. `linOptimizeBody` 2,066,594 ->
    1,934,545 us and `linFinishForEmission` 2,415,083 -> 2,303,617 us in the instrumented build.
  - **Equivalence, before speed.** The fold's output is pinned as unchanged: the compiler before
    and after transpile a frozen copy of the whole tree (`src`, 23.5k lines of Simse, 49,856
    lines of emitted C++) to **byte-identical C++** (`cmp`), every `.cpp` golden passes without
    re-capture, and `bun tools/bootstrap.js`'s fixed point is byte for byte. The pass's *name*
    changed (`foldAll`), so `linOptPassName`'s output moved; no emitted text did.
  - **Measured with `tools/_bench_ab.mjs`, 20 interleaved runs, the same input tree, both legs at
    `--release`:** the pre-change compiler **1293.9 / 1340.1 ms** min/median against the new one
    **1181.8 / 1227.5 ms** - **-8.7% / -8.4%**. The window's null A/B (the *same* binary on both
    legs) read **1177.9 / 1230.7** against **1187.6 / 1224.9 ms** - under 1% - and an earlier
    window was noisy enough (null spread 7%) that its own 9% reading could not have been trusted
    alone. `bun tools/bootstrap.js` then reports the self-transpile at 1131 ms.

  Verified: `bun tools/stress.js` **42/42**, `bun build.js --release --out
  src/simse_bootstrap.cpp` + `bun tools/bootstrap.js` both fixed points byte for byte.

- **What is left in the same profile, and why it is next.** Two clusters want the same treatment
  - fusing repeated traversals of one statement's subtree. They are recorded here so the reading
  is not lost:

  - **The use-def facts are re-walked.** `linUseDefCaptured` 1,436,378 calls,
    `linUseDefMarkEscapes` 957,715, `linUseDefStatementNames` 847,863, `linUseDefUses`/`Writes`/
    `IsBoundary` 435,329 each: per statement the subtree is walked for uses (`linUseDefsOf`),
    again for escapes (`linMergeCandidates`) and again for lambda captures - and `linUseDefsOf`
    is rebuilt by `mergeLocals`, `deadStores` and `deadLocals` on every fixpoint round. One walk
    per statement filling a richer `LinUseDef` (uses, defs, escapes, captures, "has a lambda")
    removes the other three walkers and their per-statement `List<Str>`s.
  - **`linSpliceIsSafe` is quadratic.** 12,858 calls at 21.7 us each, `linIsBlock` 1,819,123,
    `linStmtCrosses` 422,751, `linMergedIndex` 275,732, `linItemCrosses` 182,573: `flattenPass`
    asks it per block candidate, and each call rescans all of `stmts` to rebuild its label and
    declaration index before walking every item. The index belongs to the body, once per
    `flattenPass`, not to each candidate.
  - **`xmlKind` 22.0M, `xmlIsEmpty` 17.9M, `xmlAttr` 11.6M** are the *walk-step* counts now that
    both are one-field reads: 22M node visits. Findings 1-3 are all ways to visit fewer nodes,
    which is the lever the earlier entries already showed (a cheaper loop measured neutral;
    reading fewer attributes and fewer nodes is what pays).

- **`unInit` is a type's destructor, and a type that has one is held by handle only.** A data
  class's `unInit` method maps to a C++ destructor: `emitDataClass` (`src/codegen/Codegen.kt`)
  declares `~T()` in the struct, and `emitUninit` emits its definition where the bodies go - after
  the prototypes, so the body may call anything the class can. The body is emitted through the
  closure spelling (`inClosureMethod`), because the receiver is C++'s `this` rather than a `self`
  parameter: the extractor's frame is built by `ilDestructorFor` (`src/codegen/IlCodeGen.kt`)
  with the class as `closureSymbol`/`selfDecl`, so a field reads `this->field`. Nothing about the
  *call* is new - `~T()` is where a C++ destructor is written.

  - **Why a value is refused.** A value of such a type is a copy, and every copy runs `~T()`: a
    resource would be closed once per copy. `&T` is the counted handle (`Ref<T>::~Ref` destroys
    the box when its last owner goes) and `*T` is the raw pointer that destroys nothing - and the
    type may sit anywhere inside either (`List<&T>` is fine, `List<T>` is not).
    `Analyzer.checkUninitHolder` (`src/sema/Sema.kt`, over a `uninitTypes` set built once by
    `collectUninitTypes` in `run`) descends the type and reports a bare `T`:

    > `'Res' has an unInit: hold it by '*Res' or '&Res' - a value copy would run its destructor too`

    It is wired into every *held* position: a data-class field, a function parameter, a return
    type, a local `var`/`val`, and a file-level `Var`. Pinned by
    `stress/diagnostic-uninit-value` (`expected.transpile-error`, the message above) and by
    `stress/uninit`, whose output is `open 7 / close 7 / share 9 / close 9 / done` - a lone box
    closes when its owner goes, a shared box once when the second owner goes.
  - **The shape checks, the same pass.** `collectUninitTypes` also reports a second `unInit`
    (`'T' declares unInit twice: a type has one destructor`), a destructor with parameters
    (`unInit takes no parameters`) and one with a value returned (`unInit returns nothing`; an
    explicit `: Unit` is nothing and passes). And `checkUninitCall` reports the call the name
    invites - `x.unInit()` - because a destructor is not called, and the emitted C++ would name a
    function never emitted:

    > `unInit is a type's destructor: it is not called - the value's last owner destroys it`
  - **`&Ctor(args)` builds the box in place.** The value rule made this necessary, not merely
    tidy: with `&Box(7)` lowered as a value temporary that `makeRef` then copies, the
    temporary's `~Box()` would run too - observable the moment a type has an `unInit`. So
    `ExprRef` over a construction keeps the construction as its operand
    (`src/linear/ExpressionLowering.kt`), and the extractor's `ExprRef` branch
    (`src/linear/LinearForm.kt`) makes that construction *the box*: its destination is the
    `&C` slot, which `ilBoxedCtorText` (`src/codegen/IlCodeGen.kt`) spells
    `makeRef<C>(args...)`. The emitted C++, before and after:

    ```cpp
    // before: a value temporary, then a box that copies it - the temporary's ~Box() runs
    ns1_Box _sm_expr1;
    Ref<ns1_Box> _sm_expr2;
    ...
    _sm_expr1 = ns1_Box{7};
    _sm_expr2 = makeRef<std::remove_cvref_t<decltype((_sm_expr1))>>(_sm_expr1);
    return _sm_expr2;

    // after: one box, built in place - no temporary, so no destructor on one
    Ref<ns1_Box> _sm_expr1;
    ...
    _sm_expr1 = makeRef<ns1_Box>(7);
    return _sm_expr1;
    ```

    `isBoxedConstruction` admits a declared data class by generic *or* bare name and excludes a
    container (`List<Int>(n)` is boxed like any value); `asConstruction` re-spells a bare callee
    as the generic name, because `call` takes its construction branch on the callee's kind.
  - **The golden move.** `stress/objects/expected.cpp` re-captured: `&Box(3)`/`&Box(7)` now emit
    `makeRef<ns1_Box>(3)`/`(7)` with no temporary, and the removed slots renumber the later
    `_sm_expr` names - the only source of that diff.

  Verified: `bun tools/stress.js` **44/44** (the new `stress/uninit` and
  `stress/diagnostic-uninit-value` among them); `bun build.js --release --out
  src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` - both fixed points byte for byte.

- **A flag an `if` consumes shares one slot: the block model capped the leak.** The emitted
  compiler had 19 `Bool` slots in one body where one flag is live at a time - the
  `when`-over-strings dispatch chain (`semaIsBuiltinType`, and the same shape in
  `stress/when-strings`'s `classify`):

  ```cpp
  Bool _sm_expr1, _sm_expr2, _sm_expr4, _sm_expr5, _sm_expr7, _sm_expr8, _sm_expr10, ...
  ...
  _sm_expr12 = _sm_base12 == __sm_stringTable[573];
  if (_sm_expr12) goto L1;
  ```

  `mergeLocals` already merges a local written and read inside one block, and each flag here is
  written once and read once. The miss is the boundary: `linUseDefsOf` counts a boundary where it
  *starts*, so the `if` that reads the flag stands in the **next** block, and the same-block test
  rejected every flag an if-chain makes. `linMergeSharesBlock` (`MergeLocals.kt`) adds one case: a
  `Bool` written in block `B` and read by the conditional that opens `B+1` (`linIsCondJump`) shares
  too - the flag is dead once the branch decided, so the next block's flag reuses the slot. **Only
  `Bool`**: a `Str`/object slot keeps the plain block test.
  - **The shape, pinned.** `ns1_classify` drops from 21 `Bool` declarations to **one**
    (`Bool _sm_expr1;`), and the chain reads `_sm_expr1 = ...; if (!(_sm_expr1)) goto ...;` at every
    arm. Six goldens re-captured - `concat`, `json`, `machines`, `objects`, `raw-strings`,
    `when-strings` - all strictly *fewer* `Bool` slots and no other shape change.
  - **Equivalence.** `bun tools/stress.js` **44/44** - the six re-captured goldens now compile and
    run, so their `expected.stdout` is checked, not skipped by the golden diff. `bun build.js
    --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js`: both fixed points
    byte for byte.
  - **Size, not speed.** The bootstrap is **50,591 -> 50,392 lines** (1.77 -> 1.73 MB). The
    self-transpile is flat (1.25/1.28 s against 1.23/1.24 s before - within the window's drift):
    a scalar was a register either way, so this is a shorter declaration and less C++ for the
    host compiler to parse, which the published bootstrap's own compile shows (16.2 s -> 14.4 s,
    one session).
  - **Why not the others.** A `Str`/`List`/object slot's lifetime wants its block to hold; the
    if-chain only ever makes flags, so the merge is scoped to `Bool` rather than re-arguing
    liveness per type.

- **The profiler's names are Simse-spelled, and `simse_profile.csv` is the default.** Two
  reader-facing fixes in the `--profile` report (`impl_specs/profiling.md`):
  - **`.`, not `::`.** `Emitter.prettySymbol` (`src/codegen/Codegen.kt`) spelled a package
    `codegen::emitFunction`; it now writes `codegen.emitFunction`, and `profDots`
    (`src/profiling/Profiling.kt`) folds the `::` a lambda symbol reaches the table with
    (`ns1_partTextProcessing_closure1::operator()` -> `strings.partTextProcessing_closure1.operator()`).
    A row reads as Simse, not as mangled C++. Verified in the emitted `kMethodNames[]`: no `::`.
  - **The default file is `simse_profile.csv`** (the flag already was; a stale prologue comment
    still said `.txt`, now fixed), matching the checked-in `src/simse_profile.csv`.

- **The use-def facts are one walk - and the instrumented profile's hot rows are not all real.**
  The follow-up to the fold fusion's "the use-def facts are re-walked" note. Each of
  `DeadLocals`, `DeadStores` and `MergeLocals` walked every statement's subtree again for what
  it needed *besides* the reads: a lambda's captures (`linUseDefCaptured`, three callers), the
  escape set (`linUseDefMarkEscapes`) and the reads (`linUseDefStatementNames`). The instrumented
  reading put `linUseDefCaptured` at **1,436,378 calls** (and `linUseDefStatementNames` 847,863,
  `linUseDefUses` 435,329) - the biggest leaf cluster after the accessors.

  - **One walk, two body-level sets.** `linUseDefsOf` now fills reads, escapes and captures in a
    single subtree walk per statement (`linUseDefWalk`/`linUseDefReads`), and the escapes and
    the captures are *body-level* dictionaries rather than per-statement lists: a caller asks
    only *whether* a name escapes (`LinUseDefs.escaped`) or is captured (`captured`), so a list
    per statement would be paid for at every statement whether or not it is empty. `LinUseDef`
    stays three fields. The three walkers are gone; `linUseDefMarkEscapes` stays for
    `PassFoldConst`, which counts its writes as it walks and does not read a body through
    `linUseDefsOf`.
  - **The first shape was slower, and the profile is why.** Storing `escapes`/`captures` *per
    statement* (a five-field `LinUseDef`) made the compiler **11% slower** (interleaved A/B, min
    **1260 -> 1404 ms**): two more ref-counted lists per statement, built and copied at every
    statement, cost more than the walks they replaced - and those walks were cheap in the
    optimized build precisely because the instrumented profile's *per-call overhead* is what made
    them look hot. The body-level sets are the fix: the same calls eliminated, **~4% faster on
    the min** (1262 -> 1212 ms, 40 interleaved runs; median 1404 -> 1391, inside the window's
    drift). Output-neutral: the pre- and post-change compilers emit byte-identical C++ for the
    compiler's own tree, `bun tools/stress.js` **44/44**, and both bootstrap fixed points hold.
  - **`linSpliceIsSafe` is the same story.** The splice test in `flattenPass` re-walked every
    statement's subtree for jumps per candidate block (291,097 us / 13,108 calls instrumented).
    Hoisting the jump collection to once per item (`linJumpNames` + a jump list per item) is
    output-neutral on the compiler tree and **perf-neutral** too (min **1171.7 vs 1170.5 ms**):
    the subtrees are small and the walk inlines, so the instrumented row was call overhead, not
    work. Left alone - complexity for no measured gain. A lesson for the next reading: an
    instrumented row is a call count first and a time second (impl_specs/profiling.md).

- **A lambda's measured body is named as the reader wrote it.** The profiler table showed a
  synthesized closure class as `resources.resResourceFiles_closure1.operator()` - C++ spelling
  that reads like a type. `Emitter.prettySymbol` now maps `<owner>_closure<N>` (with or without
  the `::operator()` a registration adds) to `<owner>.lambda<N>`, so the row reads
  `resources.resResourceFiles.lambda1`. Only the `--profile` table changes.

- **A `when` over string literals tests a *view* of its subject, so the subject is not copied
  per label.** The length guard above turned N `memcmp`s into integer compares, but the subject
  itself was still read into a `Str` temporary for every label that got past its guard: a
  **place** subject that is not a name - the compiler's own `when (*name)` over a `Str*
  parameter is the shape - is bound by the expression lowering to a `Str` temp
  (`_sm_base1 = *(name)`), a heap copy once the text passes the 24-byte inline buffer, once per
  arm. `parseWhen` now binds a view first and tests against it:
  `_sm_when<n>_v = spanOfStr(<subject>)`, then `<view> == <label>` and `<view>[0]`, with the
  length read from the view (`_sm_when<n>_n = <view>.size()`). `spanOfStr` is total over the
  subject's two spellings now - a second `strview` overload returns a `StrView` as it stands
  (`src/rtl/_res.md`), beside the `Str*` one that borrows - so the desugar needs no type and
  a `StrView` subject (`viewKind` in `stress/when-strings`) views itself. The arms, their order,
  their bodies and the `else` are byte-identical to the old rewrite; only the tests moved onto
  the view. `--no-when-dispatch` still takes the whole guard off (the plain chain on the
  subject), and `--when-first-char`/`--when-copy-subject` are untouched.

  Verified: `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js`
  - both fixed points byte for byte; `bun tools/stress.js` **44/44**, the ten `expected.cpp`
  goldens refreshed for the new lowering and the `strview` comment.

- **A branch keeps its condition, a `Str`/literal comparison reads a view, and a repeated
  pure call is one call.** Four changes that share one thread - the emitted C++ should read
  the way the program does, and should not copy a string to ask what it is.

  - **The `if` fold is gone.** `linSimplifyBody` (`src/linear/Simplify.kt`) used to fold
    `ifTrue (c) goto A; goto B; A:` into `ifFalse (c) goto B;` - one jump fewer, but the
    emitted text then tested the negation of what the source wrote, and the arm was reached
    by falling into it. The fold is removed: a branch names the condition as written
    (`if (c) goto then; goto else; then:; ...`), which is the shape `Parser.kt`'s `when`
    desugar already emits (`impl_specs/linear-lowering.md`, "Simplification stage").
  - **`StrView[i]` is typed `Char`.** `SemInfer.infer`'s index rule now resolves the
    receiver's `typealias` first (`src/sema/TypeInfer.kt`), so `StrView` reaches
    `Span<Char>` and its element is `Char` instead of `?`. A `when` length-one guard therefore
    declares `Char _sm_expr` at the top of the body rather than an untyped `auto` in a block:
    a typed slot is declared once with the frame, an untyped one has to be scoped
    (`ilDeclaredAtTop`/`ilFolded`, `src/codegen/IlCodeGen.kt`).
  - **A string comparison against a literal compares views.** `Parser.parseExpr` wraps a
    *place* operand of a comparison with a string literal in `spanOfStr` (`Parser.kt`), so
    `name == "Int"` is `spanOfStr(name) == "Int"` - a view against a view, read in place -
    where the old shape bound `*name` to a `Str` temporary (a heap copy past the inline buffer)
    to compare it. Only a place is wrapped: a call's or an operation's result is materialised
    anyway. `when`'s own tests already did this; the two now agree.
  - **`ReusePure.kt`: a repeated pure call of an unchanged slot is merged into the first one.**
    The comparison rewrite turns `semIsBuiltinType`'s nineteen `name == "<type>"` tests into
    nineteen `spanOfStr(name)` calls; the pass keeps the first and every later one reads its
    slot, so the body builds **one** view and tests every label against it. It is at the IL
    (`src/linear/ReusePure.kt`, run beside `ilFuseConcatUnit`), where a slot's defs and uses
    are one list. It declines rather than guess: a call whose argument the body writes, an
    argument a callee receives as a raw pointer or counted reference (the callee may write
    through it - a by-value parameter is safe), a first call outside the body's first block
    (it would not dominate the uses), an untyped slot, an indirect callee, and a slot whose
    writers are not exactly the merged calls' own (the local merge re-uses a slot for another
    value, and reading it back would be the wrong value). `spanOfStr` is the only reusable
    callee today; the mechanism is the same for `name.size()` and the rest.

  Verified: `bun build.js --release --out src/simse_bootstrap.cpp` then
  `bun tools/bootstrap.js` - both fixed points byte for byte; `bun tools/stress.js` **44/44**
  with the ten `expected.cpp` goldens refreshed. The compiler's own transpile went 1.19 s to
  1.30 s (the emitted C++ is ~13% longer from the un-inverted branches), after the reuse pass's
  own scans were made one walk with a cached signature table - the first shape of the pass cost
  0.85 s of transpile time, none of it in the emitted program.

- **`List<T>.sort` takes its comparator by pointer, and a function passed by name reaches its
  prelude body.** `std::sort` hands each element to the comparator as a `T&`, but the prelude
  declared `sort(less: (T, T) -> Bool)` and the emitted closure took both elements *by value* -
  so every comparison deep-copied a `Str` (a heap copy past the inline buffer), which is exactly
  what a sort of `Str` calls per comparison. Three changes:

  - **The comparator takes `*T`.** `src/rtl/rtl.kt`'s `sort<T>(this: List<T>, less: (*T, *T) -> Bool)`
    hands the comparator its two elements by pointer, and `simse_list_sort` (`src/rtl/_res.md`)
    adapts `std::sort`'s `const T&` to that `T*` in the wrapper it passes, so no element is copied
    into the comparison. `compareLessThan(left: *Str, right: *Str)` is the `Str` ordering to pass
    (`spanOfStr(left) < spanOfStr(right)` - the bytes read in place); a `*Int` comparator compares
    through (`*l < *r`), a `*Tally` one reads a field in place (`left.count > right.count`). Every
    call site moved: the compiler's own `CgStringTable.sort` (which also now reuses one
    `left.size()`/`right.size()` pair), `collectPackages`, `driverGatherFiles`, `resResourceFiles`,
    `asyncDump`, and the stress/docs/benchmark programs. `specs/containers.md`, `impl_specs/rtl-abi.md`
    and `docs/how-it-works.md` carry the new signature.
  - **A bare name in an argument position is a reached name.** `collectNames`
    (`src/codegen/Codegen.kt`) now records `items.sort(compareLessThan)`'s `compareLessThan`.
    A function passed *as a value* is not a call, so its prelude body was never emitted and the
    generated C++ called an undeclared function - the same hole the "whole group is emitted"
    fallback had closed for calls.
  - **`ReusePure.kt`'s reuse set gained `size`/`isEmpty`** (`ilReuseCall`), so a comparator that
    asks a `*Str` for its size twice (`left.size() > right.size()` then `left.size() == right.size()`)
    keeps one call on each.

  Verified: `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte; `bun tools/stress.js` **44/44**, the eight `expected.cpp` goldens
  that embed the `dictops` forward text refreshed.

- **`data fun`: a declared-*pure* function the reuse pass may fold.** `ReusePure.kt` could only
  reuse three names hard-coded *in the pass* (`spanOfStr`, `size`, `isEmpty`), so every other
  accessor was opaque - the reuse `semIsBuiltinType` depends on worked only because `spanOfStr`
  happened to be on the list, and a user's `toLen`/`toString`/`toInt` got nothing. `data` now
  marks a function **pure**: no side effects, the result a function of its receiver and
  arguments. It is the writer's *promise*, trusted as given - the only source of truth for a
  body-less `@SmGen` function - and nothing is inferred yet; being conservative is the point.

  - **Syntax.** `Parser.parseDecl` accepts `data` before `fun` (`data class` is unchanged) and
    `parseAttributedDecl` accepts it beside an attribute (`@SmGen(...)` on the line above, or
    `data` first), so `data fun Str.toLen(): Int { ... }` and `data fun spanOfStr(...)` both
    parse. The declaration carries a new `AstNodeAttributeKind.IsPure` (`src/rtl/astxml.kt`
    and its `.hpp` mirror, appended last).
  - **Plumbing.** `Codegen.addFunction` reads the mark into `CgFn.isPure` and collects the names
    into the emitter's `pureCallees`; `IlCodeGen`'s two `ilReuseUnit` call sites pass the set, and
    `ReusePure.ilReuseCall` became a lookup in it. (The set no longer seeds `size`/`count` by
    hand - they are `data` declarations themselves now, `src/rtl/rtl.kt`.)
  - **Every reuse guard is unchanged** - an argument the body writes, one a callee may write
    through, a first call outside the first block, an untyped slot, an indirect callee, and a
    result slot with another writer all still refuse - so the change only *widens* what may be
    folded. The prelude marks `spanOfStr`, `StrView.size`/`isEmpty` and `Str.isEmpty`; the
    compiler's own `boolText` carries the mark too.
  - **Stress test.** `stress/pure-function` pins both directions: a `data fun Str.toLen()`
    called twice on one unchanged `Str` emits **one** call (`_sm_expr1 + _sm_expr1`), while an
    unmarked `Str.bump()` - it writes a file-level `var` - still emits both, and the stdout
    check reads their `5 + 1` then `5 + 2` (13).

  Verified: `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte; `bun tools/stress.js` **45/45** (`src/rtl/*.kt` is read at
  run time, so the marks needed a two-build: a debug compiler that *parses* `data`, then the
  release build that uses it). No existing `expected.cpp` moved - the marks enable exactly the
  reuses the old name whitelist already had, plus `count`, which no case folds twice.

- **The `native` generator: a P/Invoke-style binding to a shared library.** `@SmGen("native",
  library[, symbol])` declares a body-less method whose implementation is an exported symbol of a
  native DLL, resolved at run time - the C# `[DllImport]` shape, and the one FFI form the five
  generators did not have (`cpp` needs the C++ linked in, `res`/`kt` need a resource). One new
  file, `src/sourcegen/NativeInvokeGen.kt`, self-registers as `native` with
  `declaresPrototype`/`registersReceiver` both `false`.

  - **What it emits.** A shared loader into `support` (`__sm_nativeResolve`: `LoadLibraryA` once
    per library, cached in a 16-entry table, then `GetProcAddress`), `windows.h`/`cstring` into
    `includes`, and per reached declaration a thunk into `forward`/`bodies`:
    `static Fn fn = (Fn) __sm_nativeResolve("SDL2.dll", "SDL_Init");` where `Fn` is the function
    pointer the declaration's *own* signature builds. The `FARPROC` cast is where a
    compatible-but-different ABI type (`Uint32` for `Int`, `Uint8` for `Int`) is reconciled, and a
    `*T` is `void*` inside `Fn` and cast at the thunk's edge - which is why an opaque `SDL_Window*`
    is a `*Int8` in Simse, and why the caller writes the ABI's signature the way it writes a
    `[DllImport]` one. Nothing is linked and no header is needed; a missing library or symbol
    answers the declaration's default value (`0`, an empty `Str`, `nullptr`) rather than crashing.
  - **Reach-gated like `emit: reached`.** `Emit` returns without text when `ctx.isReached()` is
    false, so a module's binding costs a program only what it calls - and the compiler's own build
    pays nothing for a module it scans but never reaches.
  - **A union stays C++.** Simse has no pointer cast, so `SDL_Event` (a union of every event shape)
    is owned by a small `res` section in the wrapper's `_res.md`, which includes the real header
    and reinterprets the bytes (`SDL_Event*` for the type, `SDL_KeyboardEvent*` once the type says
    `SDL_KEYDOWN`).

  Verified: `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js`
  - both fixed points byte for byte; `bun tools/stress.js` **48/48**, the three new cases being
  `stress/native-invoke` (binds `kernel32.dll`'s `GetCurrentProcessId`/`GetCommandLineA`, so the
  loader is under test anywhere a Windows toolchain runs), `stress/diagnostic-native-no-library`,
  and `stress/sockets` (a loopback connection inside one process). The worked examples are
  `examples/sdl2` (a window that Escape quits) and `examples/http` (the `sockets`
  module - a blocking Winsock2 wrapper - with an HTTP/1.1 server and client on top), both built
  and run on this machine; the server reaches ~9k requests/s with one blocking connection and
  ~33k with ten (`examples/http/bench.bat`).
- **`RawPtr`, `PtrOf<T>` and `getAs<T>()`; the emitted program drops `<iostream>`.** Three
  changes that belong together, because each is a spelling that should not be invented twice.

  - **The handle is a type, not a byte pointer.** `RawPtr` is `void*` - an opaque native handle
    with no pointee - and `PtrOf<T>` is `*T` written with an angle bracket. The parser
    *desugars* both to the pointer node (`Parser.parseType`), so every stage downstream is
    right by construction: the compiler reads "is this a pointer?" in ~20 places (`kindOf`,
    `pointee`, `isHandleType`, `receiverParam`, `outerTypeName`, `unifyType`, the native
    generator's three mappings), and a *named* type would have to be mirrored into each. The
    display helpers (`semaTypeText`, `ilTypeText`, `ilReceiverTypeText`) spell `*Unit` back as
    `RawPtr`, so a diagnostic and the `--showLinearRepresentation` dump read as the language
    does. `src/rtl/types.hpp` carries the two C++ aliases, which is what lets a hand-written
    `_res.md` section name the handle type.
  - **The cast is the language's one cast.** `handle.getAs<T>()` answers `PtrOf<T>` and is the
    reinterpretation C++ will not make implicitly. A generic *member* call did not parse at all;
    `parsePostfix` now takes the same tentative path `parsePrimary` already uses for `name<...>`
    (the closer must be followed by `(`, or the `<` was a comparison - so `m.branch < 3` is
    untouched). The lowering turns it into the IL's `Cast`, whose target type is its
    *destination's*: the IL names a callee and never spells a signature, so the type argument
    cannot survive to the emitter, and it does not have to - `IlExtractor.call` fixes the
    destination from the type argument and `ilValueText` renders `reinterpret_cast<T*>(h)`. The
    op was declared but never emitted or rendered until now.
  - **Handles re-pointed.** The task protocol (`tasksEnqueue`/`tasksSpawn`/`tasksSuspendAt`/
    `tasksReleaseHandle`, the generated `<f>Task` factory and `<f>_smResult` accessor, and the
    lowering's own child-handle field) and the SDL wrapper now say `RawPtr` instead of `*Int8`.
    The `sockets` module keeps `*Int8` for its *byte* buffers, which is what a byte pointer is;
    its connection handle is an `Int64` beside that, and neither is opaque.
  - **`!print`.** `println`/`print` emitted `std::cout << std::boolalpha << ...`; a program that
    printed pulled in the standard streams' static construction for one value. A `!print`
    resource (forward-only, `emit: always`) writes one `fwrite`/`fputs` per value instead, so the
    emitted translation unit no longer includes `<iostream>` at all - measured at **2 KB** of the
    compiler's 2.36 MB (.text -976, .rdata -1,338), because the build is `/MD` and the STL lives
    in `msvcp140.dll`. The compiler is 2.0 MB of `.text` for 60k lines of generated C++, and no
    amount of dropping STL changes that.
  - **A pre-existing bug the `RawPtr` work surfaced.** `Task.kt` recursed into a block with
    `xmlChildren(stmt, AstNodeKind.Body)`, which returns the *body container* - a node with no
    category - rather than its statements, so the walker met `AstNodeCategory.None` and the IL
    recorded `Unsupported`. It bit exactly one shape: a suspension inside an `if` inside a loop
    (the async server's main), which had been emitting an `Unsupported` op - silently, because
    the driver still exits 0. `tskContainerStmts` descends one level the way the extractor's own
    `StmtBlock` case does, and `collectLocals` now uses it too.

  Verified: `bun tools/stress.js` **51/51**; `bun tools/bootstrap.js` fixed point byte for byte;
  the async server builds, serves `/`, `/json` and a 404 correctly (Simse client and `curl`), and
  the SDL demo runs; `getAs` is exercised by a probe that round-trips 41 through a `RawPtr` and
  prints 42.
- **Simple-expression CSE: a repeated pure, memory-independent expression is one value
  (`linear/ReuseExprs.kt`).** The first half of the value-numbering design in
  `impl_specs/expr-reuse.md` ("Purity, effects and value numbering"). The opcodes whose result is a
  function of their operands' *values* alone and which read no memory - `BinaryOp`, `UnaryOp`,
  `FieldAddr`, `IndexAddr`, `GetStaticAddr` (the doc's "pure, memory-independent" row) - are
  numbered by `(opcode, constant operands, each slot operand's last writer)`, and a later number
  equal to an earlier one **in the same basic block** becomes a read of it. The operands are
  compared by value (a slot contributes its number *and* the instruction that last wrote it, so an
  operand reassigned between the two occurrences keeps them apart); the kept and merged-away slots
  must each be written exactly once in the body, which is what makes redirecting every read of the
  merged-away slot sound where the local merge reuses a slot. The pass runs before `ReusePure`, so
  merging `&self->out` is what lets a later address derived from it (or a later read through it)
  match its twin, and it is iterated to a fixpoint for that cascade. It replaces an earlier
  address-only pass that scanned the whole body and would merge `&x.f` in the `then` arm with the
  `else` arm's - neither runs before the other - which miscompiled the compiler's own build
  (an `L2` block reading a `_sm_base<n>` the `L1` block alone assigned).

  What stayed out is the *memory-reading* class (`x.f`, `x[i]`, a `size`/`spanOfStr` call, `*p`):
  it needs the kill rule ("a write kills the numbers whose base may alias"), so the
  `isCompoundAssignOp` `||` chain still views and tests `op` per arm. Those sites lower to `Deref`
  (a borrow of a value parameter carries the opcode that also spells `*p`'s load), which is where
  the type-aware split the doc describes comes in.

  Verified: `bun build.js --release --no-lto` twice (the pass is visible in the emitted C++),
  `bun tools/stress.js` **52/52** (the one golden churn is `stress/objects`, a duplicate
  `_sm_base13` merged away), and `bun tools/bootstrap.js` fixed point byte for byte. The
  self-transpile drops 107 `simse_addressOf` sites (1963 -> 1856) and `simse_addressOf(self->out)`
  from 50 to 36.
- **Refcount promotion: a non-escaping `&T` local becomes a stack value
  (`src/linear/PromoteRefs.kt`).** The first two slices of `impl_specs/escape-analysis.md`. A
  counted-reference local written exactly once, used only in positions a raw pointer spells the same
  way, and whose payload has no destructor, is rewritten so the box is built on the stack and the
  handle is a raw pointer to it (`c = &_sm_stk0`) - one heap allocation and its refcount traffic
  gone, the value destroyed with the scope. The emitter needed no change: a `&T` and a `*T` already
  spell `c->value` the same way, a value receiver's C++ parameter already is the `T* self` that
  fits, and the box-vs-value ctor is already driven by the destination's type (`ilBoxedCtorText`).
  The pass appends a `*T` type entry (`ilPointerNode`) and repoints the slot in `vars` **and**
  `inferredTypes` (the emitter seeds its `localTypes`, and `receiverArg`/`ExprIndex` read a
  receiver's kind, from the latter).

  Two definitions promote, and they differ in where the value lives. `CallCtor c, T, args` (the box
  built in place) appends a value slot for the payload, retargets the construction to it (so it
  becomes `T{args}`), and follows it with a `Deref` - and requires the `CallCtor` in the body's first
  block, since it is a fresh temporary. `Box c, src` (`&src` boxing a copy) requires `src` to be a
  value slot read *nowhere* else, and then the copy is unnecessary: `Box c, src` becomes
  `Deref c, src` - no new slot, no copy, no temporary, so its destructor story is untouched. That is
  the author's `var valList = ...; var list = *valList;` shape, `&List<Int>()` through it.

  A **receiver** on the handle is safe when the callee declares it by value (the C++ parameter is
  `T* self`); `IlMethod.recvIsValue` carries that, recorded once per method in
  `IlExtractor.methodIndex` (a class member's receiver is its enclosing class, always a value; an
  extension's is the parameter named `this`, which may be a handle), and `*c` (a `Deref` of a
  counted reference is `.get()`, exactly the pointer a promoted handle already is - the op is
  rewritten to the plain assignment `d = c`). Every other use refuses, so an unmodeled use costs an
  allocation and never correctness: a counted-reference receiver, a `&T` argument, a
  store/`Pack`/capture/`return`, a `Box` whose source is read elsewhere, and any second definition
  (the author's rule - a doubly-assigned handle is not promoted, since `= null` says the object has a
  life of its own).

  The `CallCtor` payload's `unInit` is refused too, and that is not hypothetical:
  `stress/uninit`'s `oneOwner` is exactly a promotable `&Res` box, and promoting it would build the
  stack value from a temporary whose `~Res()` runs, then run it again at scope end - two `close 7`
  for one box. Unknown is not "safe": a payload that is not a plain named type the facts know is
  refused. (The `Box` shape is exempt - it reuses a value that already exists.)

  Verified: `bun tools/stress.js` **53/53** - `stress/ref-promote` pins all five shapes in its
  `expected.cpp` (the promoted `Cell _sm_stk0; Cell* c;`, the same with a receiver `ns1_add(c, 4)`,
  `*c` as `p = c`, the `Box` shape `List<Int>* xs; xs = &_sm_base4;`, and the returned handle left a
  `makeRef`) - and `bun tools/bootstrap.js` fixed point byte for byte. Before this work **nothing** in
  `src` or `stress` used a counted reference, so the whole `&T` path was untested; `ref-promote` is
  the first case that pins it.
- **Auto-borrow: a read-only parameter becomes a `*T` (`src/parser/BorrowParams.kt`).** A
  proof-of-concept whole-program rewrite, run from the driver right after `cpFoldConstParams` - the
  same **before-sema** AST shape, so the checker, the lowering, the emitter and every call site see
  the borrowed declaration and nothing downstream knows the optimization exists (the existing handle
  inference already turns a value argument into the address for a `*T` parameter). The parameter
  becomes `*T`, not `const T&`: `*T` is the language's borrow spelling, and one style of code beats
  a const that would forbid a mutation the spelling permits.

  The rule is the simplest sound one and refuses by default (*unsure means it escapes*): a body may
  call only a **pure** callee (`data`) - the same trust the value
  reuse rests on, since a callee can write through an alias the analysis cannot see; **any**
  assignment whose target is not a plain name (`x.f = ...`, `x[i] = ...`, `*x = ...`) borrows
  nothing anywhere in the body (the author's coarse guard); a parameter under `&`/`*`, assigned, or
  captured by a lambda is not borrowed (a capture would copy the *pointer* into the closure); and
  `this` is never borrowed, since the emitter already passes a value receiver as `T* self`. A
  candidate is a function or a `data class` method with a Simse body, not `main`, not native,
  declared exactly once, and never used as a *value*. Everything else a parameter can do is a read:
  `p.f`, `p[i]`, `p.size()`, `p` as a value, and `return p` (a value return copies, so the pointer
  does not escape). That is the authored shape - "string->size() and return".

  Where it pays: a body that only views or re-borrows the parameter loses the copy on *both* sides -
  `fun width(s: Str): Int { return s.size() }` is `Int ns1_width(Str* s) { ... = s->size(); }` and
  the caller passes `&w`, `spanOfStr`/`size` taking the pointer straight through. Where it is
  neutral: a *value* position still reads through (`pair(Str* a, Str* b)` called with addresses, but
  its `a + "-" + b` materializes `copy(a)`), and a literal argument materializes the call-site
  temporary (`_sm_base2 = __sm_stringTable[k]; _sm_base1 = &_sm_base2;`) - the "patch the call place
  with a new temporary" shape, at the cost the callee used to pay. Deliberately not done: no
  interprocedural summary, no size model, and only a type it can name as heavy (`Str`, a `data
  class`, a container) - never a scalar, a handle, or `Span`/`Array`.

  Verified: `bun tools/stress.js` **53/53**, `bun tools/bootstrap.js` fixed point byte for byte;
  `stress/pure-function` grew the shapes and pins them (`Int ns1_sum(ns1_Point* p)` and
  `Int ns1_width(Str* s)` borrowed, `Int ns1_bumpPoint(ns1_Point p)` and `ns1_impureTwice(Str s)`
  left by value, the call sites taking addresses `_sm_base2 = &p; ns1_sum(_sm_base2);`). Five corpus
  programs' `.cpp` moved when the borrow first fired, all with unchanged stdout.
- **`lenOf`: the length accessors become declared pure operations.** The optimizer's two
  `pureCallees.insert("size"/"count")` seeds (`Codegen.run`) and `BorrowParams`' twin
  `pure.insert` lines were the last *name whitelist*: `size`/`count` were built-ins with no
  declaration to mark. They are declarations now. `Str.size()` and `List.size()` - the two the
  language could not otherwise spell, because `Str` and `List` are raw types whose C++ `size()` is
  a member - get one operation, `lenOf` (`src/rtl/rtl.kt`), backed by a new `lenops` section of
  `src/rtl/_res.md`:

  ```cpp
  Int simse_lenOf(const Str& self);
  template <class T, int N> Int simse_lenOf(const SmallVector<T, N>& self);
  ```

  The receiver is borrowed (`const&`): `Str` and `List` are heavy values, and a by-value parameter
  would copy one per call.

  - **The declarations are `data`.** `data fun size(this: Str)`, `data fun size<T>(this: List<T>)`,
    and - for honesty - `data` on the already-declared `Array.count` and `Dictionary.size`
    (`StrView.size()` already carried it). Purity stays *name-keyed* as before; the difference is
    that every one of those names is now a `data` declaration rather than a hard-coded seed.
  - **No whitelist anywhere.** `Codegen.run` no longer seeds the set, and `BorrowParams`' `pure`
    set is exactly the `IsPure` marks it already collected - so an auto-borrow candidate's
    `s.size()` is trusted because `size` is declared pure, not because a list names it.
  - **Emission moves.** `s.size()` on a `Str`/`List` now emits `simse_lenOf(s)` where it emitted the
    C++ member call `s.size()`/`s->size()`; `simse_lenOf` is `inline` and returns `self.size()`, so
    the C++ compiler inlines it back. The eleven `stress/*/expected.cpp` goldens that reach the RTL
    forwards moved (the new `lenops` forward renders before `dictops`' `#include <algorithm>`);
    stdout is unchanged in all of them.

  Verified: `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then
  `bun tools/bootstrap.js` - both fixed points byte for byte; `bun tools/stress.js` **53/53**, the
  eleven moved `expected.cpp` goldens regenerated from `stress/.work/<case>/out.cpp`.
- **Borrowness: the read-only proof looks through bodies (`src/parser/BorrowParams.kt`).**
  Auto-borrow trusted a callee only by its `data` mark, so a body that called a *plain* helper
  borrowed nothing - the one limit the first slice named. It now proves the fact instead:
  `bpInferReads` runs a name-keyed fixpoint that starts from the `data` marks and adds every
  declaration whose body writes nothing observable (no field/index/deref store, **and now no
  file-level `var`**) and whose every call is to a name already in the set. It grows from below, so a
  recursive cycle is never assumed clean and nothing is added on a guess.

  - **Two flags, not one.** The set is *borrowness* - "the callee cannot write through a parameter" -
    and it is deliberately separate from the emitter's *purity* flag (`data`/`pureCallees`, the reuse
    pass's input). Borrowing needs only "writes nothing"; folding needs "the same value, and
    shareable" (an identity-free result, no file-level `var` read). One flag would have to be the
    weaker promise for one consumer and the stronger for the other.
  - **A write the rule used to miss.** `bpBorrowDecl` keyed a write on a non-name assignment target
    only; a *file-level `var`* write went unseen. That is a real hole: a caller may pass
    `&shared[i]`, and a callee that reassigned `shared` would dangle that pointer. `BpFacts` gained
    `staticWrite` and the module's `var` names travel as a set, so a body that writes one borrows
    nothing.
  - **Reach.** A body-less native can only be trusted by `data`, so `charAt`/`toString`/`substr`/... -
    read-only but unmarked - still stop a body that calls them (`charAt` gates `Str.startsWith` and
    `StrView.find`). A *second declaration flag* (borrowness without purity) is the next step; the
    fixpoint already covers every helper written in Simse.

  Verified: `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then
  `bun tools/bootstrap.js` - both fixed points byte for byte; `bun tools/stress.js` **53/53** with
  only `stress/pure-function` moving (it grew `viaSum`, pinned as `Int ns1_viaSum(ns1_Point* p)`).
  On the compiler's own tree the fixpoint newly borrows `ns7_yldFieldName(Str* name)` and
  `ns8_linMergeSharesBlock(..., ns8_LinUseDefs* useDefs, Str* typeKey, ...)`, and the self-transpile
  measured ~1748 ms -> ~1450 ms.
- **`borrow`, `--no-borrow`, `--showBorrow`: the second flag, its escape hatch and its view.** The
  borrowness proof could only trust a callee by a `data` mark, so a read-only *native* - `charAt`,
  `toString`, a `Dictionary` read - stopped every body that called one (the first slice's named
  limit), and auto-borrow barely fired.

  - **`borrow fun`** is the weaker sibling of `data` (`specs/functions.md`): the body reads its
    receiver and parameters and writes through neither, and it says nothing about the result, so a
    read-only `toString` may carry it without its calls being folded. `Parser.parseDecl`/
    `parseFunction` carry it as `AstNodeAttributeKind.IsBorrow` (appended last, so the values already
    in use do not move; no `.hpp` mirror - `astxml` is generated), and `bpMarked` seeds the borrow set
    from either mark. A body-less declaration needs a mark; one with a body is *proved*, so a
    `borrow` there is an override for a body the proof cannot see through.
  - **The RTL is marked** (`src/rtl/rtl.kt`, `StrView.kt`, `Span.kt`, `intrinsics.kt`): the string
    and character reads and conversions, the `List`/`Dictionary` reads, `iter`/`iterPtr` - and the
    compiler's own read-only `common` accessors (`src/common/xmlutil.kt`) plus `fmtStr`.
  - **The `for` machine is trusted** (`bpMachineStep`): `_sm_for<n>.advance()` is the desugar's own
    name (the same prefix sema keys its `iter` check on), and a machine can only come from an
    `iter`/`iterPtr` call in the same body - so the call that built it is what gets weighed, and the
    step only reads the container.
  - **`--no-borrow`** disables the rewrite (the analysis still runs, so the dump survives);
    **`--showBorrow`** prints `borrow+ <name> <params>` / `borrow- <name> <why>` per candidate to
    stderr, collected by `bpNote` and printed by the driver.

  Verified: `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then
  `bun tools/bootstrap.js` - both fixed points byte for byte, self-transpile ~1431 ms; `bun
  tools/stress.js` **53/53** - `stress/pure-function` grew `label`/`viaLabel` (the mark's caller-side
  effect, with `label` itself left by value) and `stress/collections` now carries
  `compiler-args: --no-borrow`, so its golden is the unborrowed shape and the flag is pinned.
  Borrowed parameters on the compiler's own tree: **6 -> 24** (`--showBorrow`).
- **Constructions and the `Opt`/`Res` tag test.** Two shapes kept `borrow-` lines in the dump that
  should not have been there.

  - **A construction with no type argument is not a call on a parameter.** The rule already allowed
    `Name<T>(args)` (an `ExprGenericName` callee) and `specs/functions.md` says a construction is
    not a call on the parameter - but a bare `AstXmlNode(...)`, `AstNodeAttribute(...)`, `Str(...)`
    was weighed as a call, so `xmlEmptyNode` and every body that builds a value bailed.
    `bpIsConstruct` now recognizes `Name(args)` when `Name` is a declared data class or a built-in
    type, plus the `Opt<T>.none()`/`.some(x)` and `Res<T>.ok(x)`/`.err(x)` statics (a member call
    whose receiver is a type name). A construction *copies* its arguments into the fields, and for
    the types a parameter may be borrowed *of* (`Str`, a container, an `Opt`/`Res`, a data class)
    the copy is deep - so nothing is written and nothing aliases.
  - **`Opt<T>.hasValue()` is declared** (`src/rtl/_res.md`'s `optops`, `simse_opt_hasValue`): a
    built-in member has no declaration to carry a mark, so a body that tested an optional and read
    its parameter refused. The declaration is `borrow`, and it is the `lenOf` treatment applied to
    the `Opt`/`Res` surface.
  - **`Res` members, since fixed.** A receiver may now be a type with an `unInit` (it is emitted as
    a pointer, never a copy; src/sema/Sema.kt), so `Res<T>.initByValue` is declared and
    `return (x)` constructs a `Res<T>`. `value()` still cannot be declared: it answers the type
    argument, and `memberCallReturn` returns a declaration's return type without substituting it, so
    a `T`-returning declaration would emit `T` where a concrete type belongs. Recorded in
    `impl_specs/escape-analysis.md`.

  Verified: `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then
  `bun tools/bootstrap.js` - both fixed points byte for byte, self-transpile ~1433 ms; `bun
  tools/stress.js` **53/53** (`stress/machines` and `stress/objects` goldens re-cut for the new
  `optops` forward). The dump's blocker list drops `append` 326 -> 161 and the construction names
  entirely; the borrowed count stays ~25, because what is left is the coarse rule's own writes -
  which is the next lever (the per-parameter write bail).

- **`XmlNode`/`Attribute` are generated, not a hand-written header.** The language-level tree
  (`specs/xml-node.md`) was the last value type whose C++ was a header (`src/rtl/xml.hpp`)
  for no reason other than history: `@SmGen("cpp")` on the `data class`es in
  `src/rtl/xml.kt` told the emitter to skip them. The recursion is broken by the
  `Array<XmlNode>` field exactly as the compiler's own `AstXmlNode` breaks its own, so dropping
  the two attributes (and the header, and the `#include "xml.hpp"` in `simse.hpp`) lets the
  emitter materialize both structs like any program's data class. What that buys is the layout
  rule (`specs/memory-model.md`): the generated aggregates are wrapped in
  `SIMSE_PACK_PUSH`/`SIMSE_PACK_POP`, so `XmlNode` is now **304 bytes, 4-byte aligned** (was
  312, host-aligned) and `Attribute` 64 - the divergence `impl_specs/rtl-abi.md` recorded
  ("user-program types keep host alignment") is gone.

  No C++ referenced either type (`resources.hpp`, the `_res.md` sections and the compiler's own
  tree all use `AstXmlNode`), so the only moves are the two declarations losing their attribute,
  the header's deletion, and `simse.hpp` losing the include. The emitted C++ for `src` is
  **unchanged** (`XmlNode` is unreached there - a prelude type is emitted only when a program
  holds one), so the bootstrap fixed point held with no refresh. `stress/objects` (the one case
  that builds an `XmlNode`) had its `expected.cpp` re-cut for the new struct lines; its stdout is
  unchanged. Verified: `./build.bat --release`, `bun tools/stress.js` **53/53**,
  `bun tools/bootstrap.js` - both fixed points byte for byte. `tools/size_probe.cpp`,
  `tools/probe_sizes.cpp` and `tools/array_layout_probe.cpp` (scratch, standalone-header probes)
  now define the generated shape locally instead of reaching for the deleted header.

- **String interpolation is a parser desugar to `fmtStrWith('@', ...)`.** A backtick string
  alone interpolates: `@name` (the marker only before a letter or `_`, so `a@ b` keeps its
  `@`) is reduced to its `@` and the name becomes one item of the call the literal is
  rewritten into - `` `a=@x` `` is `fmtStrWith('@', "a=@", x)` - so sema, the linear form and
  the emitter see a call a hand could have written, and the concatenation fusion turns it
  into one buffer like any other (`stress/raw-strings` pins the fused shapes). The separator
  is always `@` - no `fmtStr`/`fmtStrWith` choice and no search for a free byte - so every
  `@` of the text is a placeholder: a `@` that starts no name cannot line up and is a
  diagnostic, with the two spellings that work named in its message
  (`stress/diagnostic-interpolation` - a raw string with no `@name` at all stays a plain
  literal, `@`s and all). An item is the `Str` a written call takes, so a name of another
  type interpolates only while the fusion is on: a multi-line template carries an escape,
  which `ilConcatSplittable` refuses, and `@n` there needs `n.toString()`. Only `@name` is
  spelled - an expression is bound to a local first, per the user's call to keep the surface
  small. The scanner is untouched (`@` inside a string is still one byte); the whole feature
  is `src/parser/ParserInterp.kt` plus one call in `parsePrimary`, and
  `stringTokenText`'s literal path is what an interpolation-free raw string still takes.

  One self-hosting bite, caught by the refresh itself: `NativeInvokeGen.kt`'s generated-C++
  comment spelled `@SmGen("native", ...)`, which now interpolates - the refreshed bootstrap
  emitted a call against the then-undeclared name `SmGen` and did not compile. The comment
  was reworded (the generated text is prose, not code), and `tools/_interp_scan.mjs` scans a
  tree for `@name` inside backtick strings, which is the check a compiler source change of
  this shape wants.

  Verified: `./build.bat --release`, `bun tools/stress.js` **57/57**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte (14.90 s from the published file to a working compiler,
  1576 ms self-transpile).

- **`@(name)`, the parenthesized interpolation spelling (T84).** A name ends at the first
  byte an identifier cannot hold, so a name the separator of a generated name follows -
  `_sm_@(name)_@(n)`, the shadow-name shape - could not be spelled at all. `@(name)` ends
  at the `)`: the same `@` in the template, the same item, the same `fmtStrWith` desugar -
  the feature is `interpHasItem`/`parseInterpolatedRaw` in `src/parser/ParserInterp.kt`,
  and nothing downstream can tell the spellings apart. The plain spelling keeps working,
  and a `@(` before an identifier start makes a string interpolate, so a malformed `@(`
  (unclosed, or nothing name-like inside) is the same class of diagnostic -
  `stress/diagnostic-interpolation-paren` pins that message, and the existing case's
  message now names both spellings. `stress/raw-strings` grew `_sm_@(who)_@(n)`, `@(who)@(n)` and
  `(@(who))` (its `expected.cpp` re-cut by hand; stdout is the three new lines), and
  `tools/_interp_scan.mjs` reports `@(name)` too. `specs/built-in-types.md`,
  `docs/language-tour.md`, `README.md` and `docs/state-of-the-field.md` name the spelling.

  Verified: `./build.bat --release`, `bun tools/stress.js` **58/58**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte (14.16 s from the published file to a working compiler,
  1515 ms self-transpile).

- **The compiler's own source speaks interpolation (T85).** The ~300 `fmtStr` call sites in
  `src` are down to four: every other one is a backtick string now. Items that are not
  plain names are bound to `val <name>: Str` locals first (the surface is names only), and a
  placeholder followed by an identifier byte takes the `@(name)` spelling (T84). The four
  that stay are honest: `KtGen.kt`'s and `NativeInvokeGen.kt`'s `@SmGen` messages hold a
  literal `@` (a raw string cannot), and `ParserStmt.kt`'s and `SemaCall.kt`'s diagnostics
  hold backticks. Two rules were learned the hard way:

  - **A template whose pool spelling carries an escape is not fused**, so its items must be
    `Str` - a `name.toString()` stays a local rather than becoming `@name`. An `Int`
    interpolated in such a template reaches the runtime `fmtStrWith` as the unfilled
    template; `CgEmitType.kt`'s string-table `static_assert` caught exactly that in a build
    (the compiler's own preamble came out with the placeholder in it, which is a C++
    error), and the site keeps `totalText = total.toString()`.
  - **A template containing `\n` converts as an interpolated piece `+ "\n"`**; the fusion
    folds the join into one buffer like any other chain.

  One real bug surfaced on the way: `ilOpComment`'s `Call`/`CallVoid` arm had two `|` for
  three items, so every call comment in `--showLinearRepresentation` printed the unfilled
  `|(|)` template; the arm now reads `@dst@methodText(@argsText)`, and the dump shows
  `tasksJoin(4)`. Committed folder by folder (small folders, parser, sema, linear, codegen,
  compiler, json), each with its own build, corpus and bootstrap check.

  Verified: `./build.bat --release`, `bun tools/stress.js` **58/58**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte (15.02 s from the published file to a working compiler,
  1722 ms self-transpile).

- **A lambda is a data class and a free invoke, and its captures cross a call by copy.** The
  closure codegen no longer defines a local `struct ... { auto operator()(...) }` inside the
  function that builds it: the capture fields are a data class, `<sym>_invoke(self, params)`
  is a free function whose `self` is the instance passed by value, and both are emitted at
  namespace scope into their own `closures` section (after the prototypes, before the bodies),
  all classes before all methods. The class's one member converts into the callable
  representation, so a `Func<...>` slot still takes a lambda (`rtl/functional.hpp`'s
  `simse_closureFunc` binds the free method into the `std::function`), and a call through a
  statically known closure value goes straight to `_invoke`. A lambda inside a generic
  function makes both the class and the method templates; an omitted parameter type is
  supplied by the expected callable type (a piece naming the *callee's* own type parameter is
  not spellable at the lambda and is treated as absent, with the body's inference answering
  the result), and one that neither names is a positioned diagnostic at the lambda. `this`
  inside a lambda is now reported by sema instead of silently naming the closure (reference
  captures are deferred). Three older gaps closed on the way: a call through a closure or
  `Func` value answers the callee's own result type (a chained `f(x).toString()` no longer
  guesses an overload), a single-expression lambda body whose expression answers nothing
  (`{ println(x) }`) is a void call and a void return instead of a `void` slot, and an
  immediate `((x: Int) -> x + 1)(5)` lowers through the class instead of a call with an
  empty callee name. `simse_list_sort` converts its `F less` inside its body, because MSVC
  cannot deduce a template parameter through a dependent `std::function` parameter - which is
  also why a lambda passed to a *generic function's* callable parameter
  (`fun <T> twice(f: (T) -> T, ...)`) stays a known gap. The by-value `self` changes one
  semantic: a mutation of a capture inside a call is not visible to the closure value in the
  caller, nor across calls (`specs/memory-model.md`).
  Verified: `./build.bat --release`, `bun tools/stress.js` **60/60** (two new cases:
  `stress/closure-classes`, `stress/diagnostic-lambda-this`),
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte.

- **A callable argument to a generic function works: a forwarding overload plus a refused
  fold.** The gap left by the closure-class work was two-layered. `ConstParams.kt` folded a
  parameter every call site passes the same literal - for a generic function that parameter
  is how C++ deduction binds the type parameter, so `twice((x: Int) -> x + 1, 5)` folded
  `value: T` away and left nothing to say `T = Int`; the pass now refuses to fold a
  parameter whose declared type names one of the function's own type parameters
  (`cpMentionsTypeParam`). And MSVC will not deduce a type parameter through a dependent
  `std::function` parameter when the argument is a closure or a named function (a `Func<...>`
  argument is fine). So a generic function whose declared parameter type mentions its own
  type parameters gets a second, forwarding overload
  (`CgEmitFn.kt`'s `emitDeducedCallableOverload`): the callable is taken as its own template
  parameter, converted in the forwarding call, and the declared signature stays for
  `Func<...>` arguments - the overload is less specialized, so partial ordering keeps using
  the declared one there. It covers free functions, extension functions (the receiver rides
  along as the first argument) and the yielding factory (`emitYieldable`). What still does
  not work: a type parameter *only* a callable names (`fun <T> id(f: (T) -> T)` with a
  lambda - nothing can deduce it), and a string literal argument, which deduces `StrView`
  for `T` (bind it to a `Str` local first). `stress/generic-callable` pins the shapes.
  Verified: `./build.bat --release`, `bun tools/stress.js` **61/61**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte.

- **A generic call's result is a real type, and a resource's comments stop at the output.**
  Two follow-ups on the closure-class work. First, the inference: `sem/TypeInferCall` now
  binds a callee's type parameters from the *types of the arguments* (`semBindCallArgs`), not
  only from an explicit instantiation and the receiver, so `twice(f, 5)` is an `Int` and
  `twice(...).toString()` resolves against `Int` instead of an arbitrary overload; the
  lowering substitutes the same bindings into a callable parameter, which is what lets a
  lambda's *omitted* parameter types come from the argument that fixes `T`
  (`twice((x) -> x + 1, 5)`), and `CgCall.call` materialises a `Str` for a string literal
  where the parameter is a bare type parameter (the pool entry is a `StrView`, and C++ would
  deduce that). A parameter whose value C++ cannot deduce at all - `T` named only by a
  callable - is now a positioned `cannot infer type parameter` report from the lowering's
  deducibility check (`LinearFormCall.kt`'s `ilCppDeducible`, which skips member-call
  targets whose receiver pattern does not unify), with `peek<Int>(...)` as the escape; the
  `Unsupported` report now survives the untyped-slot path (`IlEmit.kt`). `stress/generic-callable`
  grew the inferred-lambda, literal-`Str`, chained-result and nested-call shapes, and
  `stress/diagnostic-lambda-infer` pins the report. Second, the comments: resource text is
  filtered as the `res` generator places it (`ResComments.kt`, `resGenAddSection`), so the
  RTL prose in `_res.md` no longer lands in every emitted program - a line comment alone on
  its line takes the line, a trailing one takes only itself, and `//` inside a string,
  character or raw-string literal is data (`stress/res-comments` pins all three). The
  emitter's own comments are not resource text and stay. Every golden refreshed for the
  comment change (eighteen `expected.cpp` files, comment-only diffs).
  Verified: `./build.bat --release`, `bun tools/stress.js` **63/63** (two new cases),
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte.

- **A callable-only type parameter is inferred and spelled, and a confusable overload is
  reported.** The follow-up to the deduction round: `LinearFormCall` binds a callable
  pattern's own type parameters from the lambda's *annotations* (`peek((x: Int) -> x + 1)`
  fixes `T = Int`, `ilBindLambdaParams`) and from a callable value's own type (`peek(fn)`,
  `ilBindCallableArg`); where C++ cannot deduce a parameter (`ilCppDeducible`) it spells the
  instantiation through the last such parameter as a `CallCtor` over the callee's generic
  name - `peek<Int>(...)`, the same shape a source-written `f<Int>(...)` already used. Only a
  parameter nothing at all fixes (an unannotated lambda with no other argument) is still a
  `cannot infer type parameter` report. And a lambda argument that fits *both* a plain `T`
  declaration and a callable one of the same name is now an `ambiguous call` report
  (`ilConfusingLambdaOverload`), because C++ would silently take the plain one - the probe
  printed `value` before; `pick<Int>(lambda)` disambiguates. `stress/generic-callable` grew
  both shapes; `stress/diagnostic-ambiguous-lambda` is new and
  `stress/diagnostic-lambda-infer` now uses the unannotated lambda (the annotated one works).
  The by-value `invoke` `self` stays as designed: a closure that must reach its owner
  captures a raw pointer (`var rawThis: *T = *this`), which the corpus probe shows mutating
  the original (`specs/memory-model.md`).
  Verified: `./build.bat --release`, `bun tools/stress.js` **64/64**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte.

- **Auto-borrow proves overloaded names, and the view stops shadowing the span.** Two
  changes to the same corner. `BorrowParams.kt` no longer skips a name declared more than
  once: a name joins the trusted set when *every* declaration of it is clean (a body proves;
  a bodyless declaration needs the author's `data`/`borrow` mark, tracked in a `blocked` set),
  and a declaration is rewritten only when its name is trusted and never used as a value.
  That is what the design in `impl_specs/escape-analysis.md` already described; the code now
  matches it. The borrow marks on Simse bodies are gone - `rtl.kt`, `Span.kt` and `StrView.kt`
  mark only their bodyless natives, and the fixpoint covers the rest (`slice` and friends
  prove through the span's documented bodies instead of needing a mark).
  `stress/borrow-overload` pins the conjunction: two clean `width` overloads make `use`'s
  `Str` parameter borrow, which the old "declared once" rule refused. A bodyless twin
  (`resources-compileonly`'s `@SmGen("kt")` prototype beside the generated body) keeps the
  signatures in step because the rewrite follows the fixpoint, not the body alone.
  And `StrView`'s `size`/`isEmpty`/`slice`/`charAt` resource passthroughs are deleted:
  `StrView` *is* `Span<Char>`, so the span's own members serve them and the emitter writes
  the C++ member call (`bytes.size()`), `charAt` is a Simse body over `at(index)`, and the
  `strview` section shrinks to `spanOfStr` (the borrow constructor, which cannot be Simse).
  A program that only used a view's `size` no longer carries the section at all.
  Verified: `./build.bat --release`, `bun tools/stress.js` **65/65**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte.

- **The prelude borrows, `StrView.startsWithPtr` is gone, and `startsWith` compares by intrinsic.**
  Three edits that are one story. `bpBorrowParams` rewrote only the program modules; the prelude
  kept its authored signatures because resource C++ may call a prelude function by its exact
  by-value signature. It now rewrites the prelude's Simse bodies too, with that interop made a
  per-name fact: `bpCppCalled` scans the resource bodies the emitted program carries and the
  runtime headers for `<name>(`, and a name the scan finds keeps its authored signature. The scan
  is coarse on purpose (a member call on another type counts), so it can only cost a borrow:
  `startsWith`/`endsWith`/`indexOf` take `*Str`; `find` stays by value (the `strops` section calls
  `self.find(`), which `--showBorrow` prints as `borrow- find C++ calls it (prelude)`. The driver
  rebuilds `mergedPrelude` from the rewritten modules, so the checker and the emitter both see
  them. `StrView.startsWith`'s body becomes the `memCompare` intrinsic over `strBytes(text)` - one
  `std::memcmp` for the prefix instead of a byte loop with a `charAt` call each step - and it is
  still proved read-only, so the scanner's `tableMatch` calls `startsWith(entry)` with the table
  pointer: the emitted code is what `startsWithPtr` generated, so the function and its spec
  mentions are deleted. A/B on the self-transpile (byte loop vs `memcmp`, same sources, release, 5
  interleaved runs): best/median **1.794/1.800 s vs 1.786/1.800 s** - a wash on this workload, so
  the intrinsic costs nothing and retires the duplicate. `stress/borrow-prelude` is new and pins
  the borrowed prelude signatures, the `find` refusal and the absence of `startsWithPtr`;
  `stress/objects`/`stress/raw-strings` goldens refreshed.
  Verified: `./build.bat --release`, `bun tools/stress.js` **66/66**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` - both
  fixed points byte for byte.

- **A read-only `for` variable borrows, when the element's copy is deep.** `for (x in c)` binds a
  copy per iteration; the pointer form `for (*x in c)` hands out the element's place. The parser
  picks the wrap before types are known, so the choice moved into sema:
  `SemaCall.promoteForLoops` rewrites the wrap to `iterPtr` when the receiver is a
  `List`/`Array`/`Span` with an `iterPtr` (a machine has none), the element is deep - a `Str`, or
  a data class with a `Str` field (`bpDeepClasses`/`bpDeepElement`) - and the body only reads `x`
  (`bpLoopReadOnly`, the parameter rule, fed the `reads`/`statics`/`types` sets the borrow pass now
  leaves behind). `--no-borrow` disables it with the rest. The gate is the measurement: on
  `List<Cell>` (a class with a `Str` field) a read-only walk goes 1,255,621 us -> 27,897 us (~45x);
  on `List<Small>` (four `Int`s) the forms are a wash, and on `List<AstXmlNode>` the value form is
  slightly ahead (`for.md`'s table), so those keep the value wrap. That is also why the compiler's
  own output is unchanged: its value-form loops call the emitter, which the coarse rule refuses.
  `stress/for-promote` pins all four shapes (deep-`Str`, deep-class, scalar, and a writing body).
  Verified: `./build.bat --release`, `bun tools/stress.js` **67/67**,
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` - both
  fixed points byte for byte. A/B on the self-transpile (escape analysis on vs `--no-borrow`):
  median 1.836 s vs 1.866 s (~1.6%), the same parameter-borrow win as before, so the promotion
  adds nothing there but costs nothing either.

- **A machine is a data class plus an extension `advance`, the shape a lambda already has.** The
  yielding function's machine no longer carries its stepping method as a C++ *member*:
  `emitMachine` (`src/codegen/IlMachine.kt`) writes the fields-only `struct M { ... };`, then a free
  `Bool advance(M<T>* self)` beside it (a template beside a generic machine's class), and the body
  is emitted with the extension frame (`inClosureMethod = false`) so its fields read `self->field`
  rather than `this->field`. A call site spells `advance(&m)` (`CgCall.kt`, the machine's C++ type is
  the lowering's so there is no collected declaration to resolve against), which is what a receiver
  function's call already lowers to. The `for` template and a hand-written `m.advance()` both reach
  it through the same IL `Method` call, so the reshape is one emission path and one spelling. This
  is the first step toward the machine being an ordinary class and `advance` an ordinary extension
  function everywhere: the class no longer has a member the type pass never saw, and the stepping
  body is a free function like a lambda's `_invoke`.
  The yield rewrite also goes through a named suspend point now: `linear::yldSuspendPoint` leaves a
  `sm_suspend_point(<branch>, <value>)` marker and `linear::yldExpandSuspend` is the single place
  it becomes the store, the branch write, the `return true` and the resumption label - the
  transformation is named instead of inlined per statement, so a later pass can see where a body
  suspends before those points are gotos. Emitted output is unchanged by it.
  Verified: `./build.bat --release`, `bun tools/stress.js` **67/67** (four emission goldens
  re-captured: `collections`, `for-promote`, `machines`, `when-strings` - the machine shape,
  comment-only or `this->` -> `self->` and an indent, nothing else),
  `bun build.js --release --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` - both fixed
  points byte for byte.

- **The `for` machine is one span machine; a container is rewritten to its span first.**
  The prelude declared `List<T>.iter`/`Array<T>.iter` (and the `iterPtr` twins) beside
  `Span<T>.iter`: six walks for what is one. They are gone. `SemaCall.spanForAt` rewrites the
  desugared `_sm_for<n> = c.iter()` receiver in place - `List` -> `spanOf(c)`, `Array` ->
  `spanOfArray(c)`, `Str` -> `spanOfStr(c)` (a `StrView` already *is* a `Span<Char>`) - so the
  call really is `Span<T>.iter()`, the machine class is `Span_iter_yieldable<T>`
  (`semMachineType` names it from the rewritten receiver), and a program carries the one class.
  `spanOfArray` is a Simse name of its own because the extractor refuses two same-arity
  overloads of a plain call, while both map to the overloaded C++ `simse_spanOf`. For the
  rewrite to reach its receiver, sema's `exprType` grew the shapes a loop nest reads through: a
  literal (`val s = "x"` is a `Str`), a field read (`this.functions`, `box.items`), a machine's
  element (`_sm_for1.current`), a member call (`xs.toArray()`, through `semaMemberCall`, which
  resolves either receiver spelling), and a construction. `promoteForLoops` now walks `Body`,
  `Then` and `Else` and runs inside each scope *before* it pops (`if` arms, `while` bodies),
  because `val xs = ...; for (x in xs)` resolves from a binding a function-level pass would
  find already gone. Container `for`s that resolve emit a spelled `Span_iter*_yieldable<T>`
  slot: in the compiler's own emission, `auto _sm_for` declarations and `List_iter`/`Array_iter`
  classes are both zero. `stress/collections` gained `for-str` (a `Str`, a `StrView`, an
  `Array` field, a chained `for` over a loop variable's field, and a `for` inside an `if`); the
  `collections`, `machines`, `objects`, `strings` and `smgen-res*` C++ goldens were re-captured
  for the new class names and the `spanOf(Array<T>*)` overload.
  Verified: `bun build.js --release --no-lto`, `bun tools/stress.js` **63/63**,
  `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte.

- **A machine can be a receiver; `src/modules/linq` is the pipeline built on it.**
  `fun ..*T.select<T, U>(f: (*T) -> U): ..*U` is written in the language, and the compiler
  had to learn two things to emit it. The receiver's machine class belongs to the *caller*
  (`Span_iterPtr_yieldable<Int>`), so a machine receiver makes the function a C++ template
  over it: the emitter spells the parameter `_SmIter* self`, the machine class carries the
  class parameter (`fnTemplateParams`), and a nameless `..T` in the body's frame spells
  `_SmIter` (`type`). The call site cannot deduce its way there - `U` lives in a callable
  and `T` in the machine's class - so it spells every argument: `ilCallNode` attaches the
  type pass's bindings to the callee (the result type's arguments in order, then the
  receiver's machine type, `attachMachineCallArgs`), and the linear pass skips its
  C++-deducibility check for such a callee (`semMachineReceiverDecl`). Two supporting
  pieces: `SemInfer.infer` now types a lambda with the *result* its body infers (nothing
  else can bind `select`'s `U`; the callable binders gained a `TypeFunction` arm), and the
  step inside such a body addresses the machine the receiver already is (`advance(self)`,
  not `&self`; a machine behind a pointer is deref-wrapped in `ilCallNode`). The module
  (`src/modules/linq/linq.kt`, `import linq`, `--module src/modules/linq`) holds `select`,
  `where` (not `when`: a keyword), `take`, `skip` and `toList`, all over `..*T` so a chain
  copies no element; `select` stores the mapped value in a machine field and yields its
  place, keeping the chain pointer-typed. `stress/linq` pins the lambdas, the chains, a
  `Str` element, a view's bytes, an array's span, a temporary and an empty chain.
  Verified: `bun build.js --release --no-lto`, `bun tools/stress.js` **64/64**,
  `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js` -
  both fixed points byte for byte.

- **The iterator walks are named for what they hand out: `iterValues` and `iter`; two machine
  conversions join them.** The pointer walk - the one a LINQ-style pipeline starts from - took the
  short name: `Span<T>.iter<T>(): ..*T`, beside `Span<T>.iterValues<T>(): ..T` for the value walk.
  The parser writes `iterValues()` for `for (x in c)` and `iter()` for `for (*x in c)`; sema's
  identity rule moved to `iterValues` (a machine is its own value walk; `for (*x in m)` still
  reports that a machine yields values, not places), the auto-promotion rewrites
  `iterValues` -> `iter`, and `checkForIterable`/`spanForAt`/`semaMemberCall`/`memberReturn`/the
  codegen identity (`CgCall.kt`) follow. The linq module's entry is now `List<T>.iter<T>(): ..*T`,
  so a pipeline reads `xs.iter().select(...)`.
  Two prelude extensions move a machine's element between a copy and a place, and one direction
  feeds the other's operators: `..*T.toValues<T>(): ..T` (the copy lives in the machine's `value`
  field across the yield) and `..T.toPtrs<T>(): ..*T` (`yield *this.current` hands out the
  receiver's own field). Both are machines themselves, so a chain still copies nothing and
  `spanOf(xs).iterValues().toPtrs().where(...)` is one element at a time.
  `stress/linq` gained both directions - `select(...).toValues()` summed as `Int`s, and the
  `iterValues().toPtrs().where(...)` chain - and the `collections`, `machines` and `strings`
  emission goldens were re-captured; a canonical diff (every name mapped to a placeholder) over
  each is empty, so the move is the rename and nothing else. `stress/diagnostic-not-iterable`'s
  expected text follows the new wrap name.
  Verified: `bun build.js --release --no-lto` (two-build staged: first with the old prelude
  spelling so the running compiler could build the tree, then the final names),
  `bun tools/stress.js` **64/64**, `bun build.js --release --no-lto --out src/simse_bootstrap.cpp`
  then `bun tools/bootstrap.js` - both fixed points byte for byte.

- **`src/modules/http`: a WinINet web client, `httpGet(url): Res<List<Char>>`.** The
  `sockets` split applied to HTTP: the exports are `@SmGen("native", "wininet.dll", ...)`
  declarations (`InternetOpenA`/`InternetOpenUrlA`/`InternetReadFile`/`InternetCloseHandle`/
  `InternetSetOptionA`), so nothing is linked and no import library is needed, and the only C++
  (`httpglue`, `emit: reached`) holds the `wininet.h` constants, the read buffer, the two block
  copies (buffer -> `List<Char>`, `List<Char>` -> `Str`) and the error text (`GetLastError` +
  `FormatMessageA`, behind the step prefix `httpGet` writes). The download loop is Simse: one
  16 KB buffer, one `httpAppend` per chunk, both handles closed on every path, and a 15 s
  connect/receive bound through `InternetSetOptionA`, so a host that answers nothing cannot hold
  a caller for WinINet's own minute. The calls are the ANSI spellings - a `Str` is the byte
  string the `A`-suffixed APIs take, and a caller percent-encodes a non-ASCII URL. A non-2xx
  status is an `ok` (WinINet hands the body over either way); the raw natives are exposed for
  headers or the status code, and `httpGetText` returns the same bytes as an owned `Str`.
  `stress/http` is error-path-only and hermetic: a loopback port nothing listens on and a string
  with no URL shape answer `Res.err` whose text starts with the step (the platform's message is
  localized, so the case checks the shape and never the message). The success path was verified
  by hand outside the corpus: `https://example.com/` came back as 577 bytes containing
  `Example Domain` (WinINet reads `http:`/`https:` only - a `file:` URL is an invalid name to
  it - so a self-contained success case is not possible). The read buffer is an `init` on a
  local (`httpBufferInit`) rather than a returned `List<Char>`: the by-value return made MSVC
  trace the constant chunk size through the move's inline-arm `memcpy` and emit a C4789 false
  positive.
  Verified: `bun build.js --release --no-lto`, `bun tools/stress.js` **65/65**,
  `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` (the module's `_res.md` is
  embedded in the compiler's resources, so the published file moved) then `bun tools/bootstrap.js`
  - both fixed points byte for byte.

- **`native class` / `ref class`: the two class layout words.** `native class C(...)` is a data
  class whose *generated* struct is emitted with the host's own alignment: the emitter skips the
  `SIMSE_PACK_PUSH`/`SIMSE_PACK_POP` wrapping it applies to every other aggregate
  (`CgEmitType.emitDataClass`), which is what a class mirroring a native layout needs.
  `ref class C(...)` is the second word - parsed and recorded (`IsRefClass`), read by nothing
  yet. Either word stands where `data` does (`ParserDecl.parseDecl`; `parseDataClass` consumes
  the word and expects `class`), so `data` stays the 4-byte-packed default and `@SmGen` is not
  involved; `specs/memory-model.md` and `specs/declarations.md` carry the rule.
  `stress/native-class` pins the split in an emission golden: `SockAddr` is written outside the
  packing macros, `Handle` inside them.
  Verified: `bun build.js --release --no-lto`, `bun tools/stress.js` **66/66**,
  `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js`
  - both fixed points byte for byte.

- **`ref class` has no value form: a construction is `&C(...)`, or a diagnostic.** The second
  class word added last change now means what it exists for. Sema's expression walk marks an
  `ExprRef` operand as boxed (`SemaAnalyze.analyzeCall`'s flag), and `checkRefConstruction`
  reports every other construction of a ref class at the construction's position:
  `'Node' is a ref class: build it as '&Node(...)' - a ref class is held by '&Node' or '*Node'`.
  That is the rule the two use cases need: a recursive type cannot hold itself by value (a
  tree's child is `&Node`/`*Node`), and a resource-owning class is destroyed once, by the box
  (`unInit` gets the same guarantee from a destructor). Deliberately no type-position
  collection: only the construction is checked, so `&Node(1)` and `*h` stay legal while
  `Node(1)` in a local, an argument or a field initializer is not. `stress/diagnostic-ref-value`
  pins the error, and `stress/native-class`'s `Handle` is now built as `&Handle(11, 3)` - its
  emission golden shows the promoted box (`ns1_Handle _sm_stk3; ns1_Handle* handle;`).
  Verified: `bun build.js --release --no-lto`, `bun tools/stress.js` **67/67**,
  `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js`
  - both fixed points byte for byte.

- **A class with an `unInit` must be a `ref class`; `data class` + `unInit` is a diagnostic.**
  The destructor rule already held such a type only by `&T`/`*T`, and `ref class` is the word
  for that, so the declaration now carries it: `collectUninitTypes` reports
  `'Res' declares unInit: a class with a destructor must be a 'ref class'` at the method. A
  legal `ref class Res` gets both halves - the holder rule for *declared* value positions
  (`checkUninitHolder`, unchanged) and the ref construction rule for value constructions
  (`'Res' is a ref class: build it as '&Res(...)'`; the inferred-local hole closes with it).
  `stress/uninit` moved to `ref class` with no emission change (only `native class` moves the
  packing - the case's golden is the same file), and `stress/diagnostic-uninit-data-class`
  pins the new error. `checkValueConstruction` stays ref-only: the requirement is in the
  declaration, so no `unInit` branch is needed there.
  Verified: `bun build.js --release --no-lto`, `bun tools/stress.js` **68/68**,
  `bun build.js --release --no-lto --out src/simse_bootstrap.cpp` then `bun tools/bootstrap.js`
  - both fixed points byte for byte.

- **The iterate loop: `bun tools/iterate.js` (~22 s) and `--full` (~53 s) instead of four
  hand-run commands.** One JS-on-bun entry, every step's output captured: a passing run prints
  one line per step, a failing one prints the failing step's whole output (and stops). The fast
  loop builds with the new `build.js --fast` (`/MD /O1`, no `/GL`: ~10 s of cl.exe, and the
  binary still self-transpiles in ~2.4 s, where the `/Od` build took ~16 s), runs the corpus
  with `stress.js --quiet`, and checks the published bootstrap with the new
  `bootstrap.js --quick [--write]`: one transpile compared against the file (no cl.exe compile
  of the bootstrap), the file refreshed when the emission moved. `--full` is the commit loop:
  the release build, the corpus, `build.js --no-compile --out src/simse_bootstrap.cpp` (the
  refresh without its redundant second compile), and the full two-way fixed point with
  `bootstrap.js --fast` (the published file's own compile at `/O1`; optimization cannot move
  emitted bytes - the debug, fast and release compilers emit the same file, checked). Measured
  on the trunk with a version-string bump (`--version` is the new CLI flag carrying
  `simseVersion`): **~22 s fast, ~53 s full**, against **~91 s** for the four commands by hand.
  `build.js` also gained `--quiet`, and `stress.js` `--quiet` plus a total-time line. `cl`'s
  `/MP` is for multiple source files (the compiler is one translation unit), and `/cgthreads`
  (the intra-compile knob) takes the no-colon spelling on this toolchain and already defaults
  to its maximum - nothing there to turn up.
  Verified: `bun tools/iterate.js --full` - 68/68 and both fixed points byte for byte.

- **`union class` - a discriminated union (`specs/declarations.md`).**
  `union class U(var A: T, ...)` parses as a data class marked `IsUnionClass`. The parser
  synthesizes the implicit tag enum `Sm<Name>Types` (`None` + the field names in declaration
  order), carried as a `UnionTag` child and hoisted by `parseRoot` to the module, so sema and
  the emitter see an ordinary enum; it also synthesizes the tag surface as body-less method
  declarations marked `IsUnionGenerated` (`getTypeOf`, `isOfType`, `setNone`, per field a
  `set<Field>` and an `Opt<T>`-returning `get<Field>`, and an `initByValue` arm). The checker
  resolves them like any method (a user method reusing a generated name is a diagnostic); the
  emitter writes the struct (tag + anonymous union) and their C++ inline as free functions -
  the method convention, receiver first - and skips them in the prototype/body pass
  (`emitUnionClass`, `emitFunction`). The arm a generated method belongs to rides as its
  `Text` attribute. `U()` constructs `None`, `U(v)` picks the arm whose field type is `v`'s
  type - two fields of one type are a declaration diagnostic, two distinct types (two enums,
  say) are fine - and the construction routes through the existing `initByValue` convention
  in both declaration forms and in `return (v)`; other expression positions are reported as
  user errors by the extractor, not mis-built. Direct read/write of the fields is allowed and
  unchecked: a direct write moves the storage without moving the tag (`set<Field>` is the
  tag-aware write, `setNone` resets). No generic form (diagnostic) and no lifetime machinery -
  a `Str` arm makes the generated struct non-copyable under C++'s union rules, recorded as
  accepted breakage. `stress/unions` (tag, getters, setters, construction forms, direct
  access, body and extension methods, zero-field union, two enum arms, `when` over the tag;
  emission golden), `stress/diagnostic-union-same-type` and
  `stress/diagnostic-union-field-name` pin it.
  Verified: `bun tools/iterate.js --full` - 71/71 and both fixed points byte for byte.

- **`when` over a union directly, through generated tag operators.** `when (u)` with bare arm
  names is the `when` the user writes as `when (u.getTypeOf())`: the checker qualifies a bare
  arm name to its tag member (`IntValue` -> `SmUTypes.IntValue`), and the union class's
  generated C++ gains `operator==`/`operator!=` between the struct and its tag enum (value
  and pointer receivers - a borrowed parameter is a `U*`). The comparison itself is not
  rewritten and no `getTypeOf()` call is synthesized; `A` shadowed by a local, parameter or
  static stays that value, and an unbound name that is no arm is reported with the arm list.
  Along the way the checker's argument walk was fixed: `analyzeCall` iterated `xmlChildren`,
  i.e. *copies*, so any rewrite inside `f(u == A)` was dropped before the emitter - it now
  walks the call's children by pointer. `stress/unions` uses the shorthand in `label`, a
  `None` arm in `tagged`, the long form in `labelSide`, and pins `u == A`, `u != A` and
  `u == SmTypes.A`; the emission golden carries the operators.
  Verified: `bun tools/iterate.js --full` - 71/71 and both fixed points byte for byte.

- **`union class` arms that own storage are managed (`Str`, `List`, ...).** Every arm is
  classified by `unionArmManaged` (codegen): scalars, enums, pointers, `Span`/`StrView` and a
  data class - or union class - all of whose fields are trivial stay in the plain form, and
  anything else (`Str`, the containers, handles, `Opt` of a managed element, callables, an
  unknown name) switches the struct to the managed form. There the compiler writes what C++
  deletes for a union with a non-trivial member: a default constructor that starts and ends
  one arm so a fresh value is the empty `None`, `~U()` destroying the live arm by tag,
  copy/move constructors and assignments (`copyFrom`/`moveFrom`, placement new through the
  tag), and setters that destroy the arm they replace before placing the new one; `setNone`
  and the zero-argument `initByValue` destroy too. The new `simse_destroy`
  (src/rtl/types.hpp) is `if constexpr (!is_trivially_destructible_v<T>) value.~T()`, so one
  call site serves every arm kind as a no-op for scalars. Trivial unions keep the plain
  aggregate: the `unions` golden shows `DoubleOrFloat` with no destructor and `IntOrStr`
  with the managed members. `stress/unions` copies, returns, reassigns and `setNone`s a
  `Str` arm longer than the inline buffer and a `List` arm.
  Verified: `bun tools/iterate.js --full` - 71/71 and both fixed points byte for byte.

- **Generic `union class`es, and the `Res2<T>`/`Opt2<T>` prototypes.** A union class may take
  type parameters now: the tag enum stays non-generic (one `SmRes2Types` serves every
  instantiation), the struct and its generated members are emitted as C++ templates
  (`emitUnionClass`'s template clause, `Res2<T>` receivers), and a construction's explicit
  type arguments are substituted into the fields before type matching
  (`checkUnionConstruction`). `isUnionClassType`/`unionDeclOf` accept a `TypeGeneric`, so the
  explicit-type construction and the bare-arm `when` work for instantiated unions too.
  Two generic gaps surfaced and were fixed: the emitter's `classReceiver` gave a class
  method's type arguments the `Type` role instead of `TypeArg`, so `unifyType` could not
  match `Res2<T>` against `Res2<Int>` and every method call fell back to C++ member syntax;
  and a string literal passed to a bare type-parameter parameter was left a `StrView`, which
  C++ cannot deduce (`Opt2<Str>("text")`) - `cgMethodStrArgs` materializes `Str(...)` the way
  the plain-call path already did. `stress/unions` carries `Res2<T>` beside the built-in
  `Res<T>` and `Opt2<T>` beside `Opt<T>` (construction, `when`, setters, error and value
  reads, a `Str` payload through `Opt2`, a `List<Int>` payload through `Res2`).
  Known gap, recorded in `specs/declarations.md`: `Res2<Str>` (an instantiation whose
  argument equals another arm's type) collides in the generated overloads at C++ level.
  Verified: `bun tools/iterate.js --full` - 71/71 and both fixed points byte for byte.

- **The union class storage is chosen per instantiation.** The arms moved into a generated
  base (`Sm<Name>Storage`) and the class derives from it, so *which form* the storage takes
  follows the arms: a concrete union decides at emit time (`unionArmManaged`, unchanged),
  and a generic union emits `Sm<Name>Storage<SmManaged, T...>` with both partial
  specializations and names one from its base clause. The form comes from the new
  `SmUnionManaged<Ts...>` (src/rtl/types.hpp), so `Opt2<Int>` stays a trivially copyable
  aggregate while `Opt2<Str>` gets the destructor and copy/move members. The managed
  default constructor now starts no arm at all - the tag alone is `None`, proven legal for
  an anonymous union of non-trivial arms - instead of constructing and destroying a
  placeholder, and every arm write goes through the storage's own `set<Field>`, so the
  free-function bodies are the same C++ for both forms. `stress/unions` pins the forms
  with `std::is_trivially_copyable_v` facts on `Opt2<Int>`, `Opt2<Str>`, `DoubleOrFloat`
  and `IntOrStr`.
  Verified: `bun tools/iterate.js --full` - 71/71 and both fixed points byte for byte.

- **A colliding union instantiation resolves to the earlier arm.** An instantiation that
  makes two arms' types equal (`Res2<Str>`: `Value: T` and `Error: Str` are both `Str`)
  cannot be caught at the declaration, and the generated one-argument `initByValue` arms
  used to be an ambiguous C++ call. Every arm but the first now carries a `requires`
  clause excluding the earlier arms' types (`requires (!std::is_same_v<Str, T>)`), so the
  *earlier* arm wins: `Res2<Str>(text)` and `return (text)` build `Value`, the convention
  `Res<Str>` always had. A construction whose ambiguity is visible in the source - both
  arms spelled concretely, `Res<Str>(text)` - is still the "several fields have type"
  diagnostic. `stress/unions` constructs `Res2<Str>` and asserts the `Value` arm.
  Verified: `bun tools/iterate.js --full` - 71/71 and both fixed points byte for byte.

- **`Opt<T>` and `Res<T>` are prelude `union class`es, and `variant2.hpp` is gone.** The two
  core types are declared in `src/rtl/optres.kt` (`union class Opt<T>(var Value: T)` and
  `union class Res<T>(var Value: T, var Error: Str)`) and generated with the same two-form
  storage as any union, so `Opt<Int>` stays trivially copyable while `Res<T>` is managed.
  `variant2.hpp`, `optional.hpp`, `result.hpp` and the `_res.md` `optops` section are
  deleted; `types.hpp` keeps the forward declarations the hand-written C++ needs, and the
  `dictops`/`strops`/`ilestream` bodies build their `Opt`s through the generated setter.
  The member surface (`hasValue`, `isOk`, `value`, `error`) is declared in the union body
  under collision-safe `simse_*` names - a prelude function is bare in C++, and generated
  bodies are full of locals named `value` - with the checker renaming the calls it checks
  (`expandResOptMember`) and the emitter mapping the calls inside the desugared
  `return (...)` blocks, which the checker's statement walk does not visit. The static
  spellings (`Opt<T>.some(x)`, `Opt<T>.none()`, `Res<T>.ok(x)`, `Res<T>.err(m)`) are
  rewritten onto builder functions (`simse_optSome`, ...), by arm, so `Res<Str>` cannot make
  a construction ambiguous. Reach is type-driven for them: a named `Opt`/`Res` pulls its
  members' and builders' bodies, and a reached *section* pulls its signatures' types
  (`Opt<Int> simse_str_toInt(...)`), because a `return (...)` call is mapped only at
  emission, after the reach fixpoint. The `unInit` holder rule reads the declaration a
  name resolves to, so a program's own `ref class` shadowing a prelude name no longer
  marks the prelude type.
  Verified: `bun tools/iterate.js --full` - 71/71 and both fixed points byte for byte.

- **A prelude type's name may not be redeclared.** The shadowing rule (`specs/modules.md`)
  keeps letting a module replace a prelude *function*, but a declared prelude *type* is now
  an exception: `data class Res` in a program is a diagnostic
  (`stress/diagnostic-prelude-type`). The emitter's name -> package table is global, and the
  prelude's types are emitted under their bare names with its own generated code naming
  them (`Opt<Int> simse_str_toInt(...)`), so a second declaration of one type name would
  misname one of the two - exactly what a `ref class Res` did to the ported `Res` union
  before the check. `SemaInput` carries the prelude flag the check reads.
  Verified: `bun tools/iterate.js --full` - 73/73 and both fixed points byte for byte.

- **`FileStream` is the `streams` module's now, header and all.** `src/rtl/fs.kt` and
  `src/rtl/filestream.hpp` moved to `src/modules/streams/` (the file's package is `streams`,
  reached with `import streams` and `--module src/modules/streams`), and the six operations
  moved with the type out of `io`: `openFileStream`, `readLine`, `readLineInto`,
  `readLineView`, `close` and `fileSize` are `src/modules/streams/fs.kt`, and the `filestream`
  section (the open - formerly the `fileio` section's - plus the method bodies) is the
  module's `_res.md`, beside `filestreamhpp` (`emit: always`), which places
  `#include "src/modules/streams/filestream.hpp"` for every program that names the module.
  The header's RTL includes are `../../rtl/...` (relative to the header, since the include
  lands in arbitrary output directories); `simse.hpp` no longer includes it, `io` keeps the
  path and whole-file operations (`fileio`), and a program that reads lines names both modules
  (`stress/read-lines`, `benchmarks/onebrc`), one that only stats paths names `io` alone.
  Two compiler rules came with the move: **a materialized type keeps its declared name in any
  package** (`typeName`, src/codegen/CgCore.kt) - the emitter must generate neither the struct
  nor an `nsN_`-prefixed spelling of it, because the hand-written C++ cannot know the
  per-compilation prefix, so a module can carry a `@SmGen("cpp")` type exactly as the prelude
  does - and `semIsRtlTypeName` dropped `FileStream`, so an un-scanned module is a diagnostic
  rather than a bare C++ name with no declaration. The borrow pass scans module headers too
  (`Driver.kt`), the same protection the RTL's got.
  Verified: `bun tools/iterate.js --full` - 73/73 and both fixed points byte for byte.
  No `expected.cpp` moved (the stream text never was in one); the refreshed bootstrap carries
  the module include and the shifted `ns` prefixes (package `streams` sorts before `xml`).

- **`operator fun get`/`set`: the Kotlin indexer convention.** `operator` is a contextual
  declaration modifier like `borrow` (not a reserved word): `operator fun get(index)` and
  `operator fun set(index, value)` - in a class body or as an extension - are what the index
  syntax resolves against, so `x[i]` is `x.get(i)` and `x[i] = v` is `x.set(i, v)`
  (specs/functions.md, "Operator functions"). The parser accepts the modifier on its own, with
  `data`/`suspend`/`borrow`, and before an attribute; the declaration carries it as
  `IsOperator`, a new AST attribute (src/modules/compiler/astxml.kt). The checker validates the
  shape where the declarations are collected (`SemaCollect.checkOperators`): only `get`/`set`
  have a lowering, a top-level operator needs a receiver, and the arity is fixed - so a `plus`
  or a zero-parameter `get` is a diagnostic (`stress/diagnostic-operator-name`,
  `diagnostic-operator-arity`). Three parts resolve the syntax:
  - **Typing** (`TypeInferCall.operatorGetReturn`): the read's type is the matched `get`'s
    return type with the class's parameters substituted, so an unannotated
    `val first = numbers[0]` infers `Int` (`Span2<T>`).
  - **Emission** (`operatorIndexFn`/`operatorIndexGetText`/`operatorIndexSetText`,
    src/codegen/CgResolve.kt): a receiver whose type declares the operator is called through
    the method convention (`get(simse_addressOf(x), i)`), recording the reach the way a
    synthesized call must; arguments go through `cgMethodStrArgs`, so a string literal into a
    bare type parameter materializes `Str(...)` instead of failing C++ deduction. A write on a
    type with only `get` is a checker diagnostic (`diagnostic-operator-no-set`).
  - **Places** (src/linear/LinearFormStmt.kt): a read through `operator get` is a *value*, not
    a place into the receiver - `isOperatorIndex` keeps `receiverOf` and the address-of path
    (`*x[i]`) from taking an address that does not exist, which is what `borrow` parameters
    used to do (`simse_addressOf(get(...))`, a dangling temporary).
  A program-typed `Span2<T>` with both operators, an extension `Point.get/set`, compound
  assignment and a `Span2<Str>` write are `stress/operator-index`. Reach for a *prelude*
  operator is marked by its receiver type (`collectProgramNames`), because the index site has
  no call node for the walk to see.
  Verified: `bun tools/iterate.js --full` - 76/76 and both fixed points byte for byte.

- **The span's indexers are the `operator` extensions, and the pointer walk goes through
  `atPtr`.** `Span<T>`'s class body is documentation (`@SmGen("cpp")` is the hand-written
  header's marker), so its indexers are the extensions `operator fun Span<T>.get<T>(index): T`
  and `operator fun Span<T>.set<T>(index, value)` in `src/rtl/Span.kt` - emitted like any
  other function - and every `span[i]` read in a program now lowers to a `get(...)` call
  (a write, `set(...)`); the header's `operator[]` is no longer what the language spells.
  Two consequences, and one build note:

  **`atPtr` reads through the pointer field** (`*this.ptr[index]`, not `* this[index]`): an
  index through `operator get` is a *value* (specs/functions.md), so `* this[i]` would take
  the address of a temporary - the exact dropped-address-of the T83 note above recorded.
  The fix is `isPointerIndex` (src/linear/LinearFormStmt.kt, committed alone first): a
  raw-pointer index is always a place, whatever the rules can name its element, so the
  address-of path takes `IndexAddr` and emits `simse_addressOf(_sm_base2[index])`.

  **The pointer iterator yields `this.atPtr(i)`**, not `* this[i]`. In a machine's `advance`
  the old spelling had become `_sm_base9 = get(...); self->current = &_sm_base9` - a pointer
  to a local that dies when `advance` returns, which every `for (*x in ...)` in the
  compiler's own sources then read. `atPtr` keeps the place in the span.

  **The build needed a staged build.** The published bootstrap predated
  `isPointerIndex`, so it could not transpile the new prelude: it emitted the dropped
  address (`auto _sm_expr1 = _sm_base2[index]`) and the compiler built through that chain
  misparsed every `Span.kt` ("expected 'package' declaration" at 1:1 - the misleading
  poisoned-binary symptom). The way through: build the tree once with the *old* Span.kt
  (a compiler that has `isPointerIndex`), rebuild with the new prelude, refresh the
  bootstrap.
  Verified: `bun tools/iterate.js --full` - 77/77 and both fixed points hold; the six
  moved goldens (`collections`, `machines`, `objects`, `smgen-res`, `smgen-res-collision`,
  `strings`) carry only the `get`/`set` prototypes and bodies, the `get(...)` call sites,
  and the `atPtr`/`advance` rewrites.

- **The resource table's storage and install are the language's too.** `resources.hpp` is
  gone: `ResourceEntry` and `Resources` are ordinary prelude data classes (generated, packed
  like every aggregate), `resourceStore` is a file-level static in `src/rtl/resources.kt`,
  and `resourcesInstall(table, tableCount, index, count)` - the loop that appends a
  `ResourceEntry` per key and value, with the table bound as a `Span<StrView>` first - is a
  Simse body. The emitter writes only the table (`__sm_resourceIndex`, now non-`const`, and
  `__sm_resourceCount`) and one call, the first step of the generated initialization pass
  (`simse_initStatics`, specs/statics.md), where the old pre-main `__SmResourceInit` static
  called `Resources::install`. `entries()` follows the established `@SmGen("cpp", symbol)`
  shape: the member names `fun resourcesEntries(): Span<ResourceEntry>`, which is
  `spanOf(resourceStore)`; the `resources` section of `_res.md` is deleted, so the feature
  carries no C++ of its own at all. `specs/resources.md` has the new shape.

  Three emitter findings came out of it, all fixed on the way:
  - **A prelude static is reach-gated** like a prelude body (`CgStatic.prelude` and
    `Emitter.staticReached`): the storage costs a program only when reached code reads it.
    `collectNames` records calls, not variable reads, so the two readers
    (`resourcesInstall`, `resourcesEntries`) are the gate.
  - **A declaration with an explicit symbol is reached by its symbol, not its language
    name** (`collectProgramNames`): `Resources.get` shares the name `get` with `Span.get`,
    the operator, so the name alone carried `Resources` into every program that indexes a
    span (invisible before, because both types were `@SmGen("cpp")` and the emitter skips
    raw types). The flat `nativeSymbols` map holds one symbol per name, so `collectNames`
    no longer inserts a symbol for an explicit-`this` extension - `staticCallSymbol`
    supplies the right one per receiver.
  - **The section-reach loop only looks at `res` declarations**: a `cpp` declaration's
    argument was read as a *section* named after the symbol, a second path that let the
    name `get` leak reach into the resources natives.
  The install body's typed local (`var entry: ResourceEntry = ...`) is what reaches the
  generated type from the body; `resourcesEntries`' signature reaches it for the API.

  The build again needed staging: the published bootstrap's own C++ carries the old
  `simse_resources_entries` and `Resources::install`, so the header and the section could
  only go after a compiler built from the new prelude existed (compiler changes first, then
  the prelude switch, then the refresh).
  Verified: `bun tools/iterate.js --full` - 77/77 and both fixed points hold; the two moved
  goldens (`collections`: the deleted `simse_resources_entries` text; `res-comments`: the
  table comment, the non-`const` array, the generated install) carry nothing else.

- **The value operators: `compareTo`, `equals` and `plus`.** The operator table grew from
  the two indexers to the Kotlin operators behind `<`/`<=`/`>`/`>=`, `==`/`!=` and `+`
  (specs/functions.md, "Operator functions"). `operator` stays a contextual modifier with no
  parser change: one table (`semOperatorArity`) owns the names and arities, and
  `semBinaryOperatorName` owns the syntax-to-operator mapping, both in src/sema/SemaCollect.kt
  where codegen reads them too. The checker refuses a name with no lowering, a wrong
  parameter count, an operator with no receiver and - new - a `compareTo` whose answer is not
  `Int` or an `equals` whose answer is not `Bool` (`checkOperatorReturn`, aliases followed the
  way receiver matching follows them; `stress/diagnostic-operator-return`).

  A binary operator resolves against the **left operand's** type and is emitted as that call
  plus the syntax's derivation: `<` is `compareTo(...) < 0` (the other three comparisons the
  same way), `==` is `equals(...)`, `!=` its negation, `+` is `plus(...)`
  (`operatorFn`/`operatorBinaryText`, src/codegen/CgResolve.kt - the indexers' function
  renamed, since it is now both; typing in `SemInfer.operatorBinaryReturn` and the emitter's
  mirror). Two things the echo of the indexers' path does not cover: the right operand
  converts against the *emitted* parameter, which auto-borrow may have turned into a `*T`
  (the argument is then its address, the shape `convertArgument` gives a written call at
  linearing time), and a declared `plus` answers the expression's type where the built-in
  rule answered the left operand, so an unannotated local infers the operator's return type.

  `stress/operator-binary` is the fixture: class-body `compareTo`/`equals`/`plus` on a
  `Version` (all four comparisons, equality, `+`, `+=` and a condition) and an extension
  `Tag.plus` answering `Str`, which is also the different-return-type case.
  `diagnostic-operator-name` now pins `times` - a Kotlin name with no lowering yet - and the
  new operator list in its text; the tree at 79 cases. Verified: `bun tools/iterate.js --full`
  - 79/79 and both fixed points hold; no `expected.cpp` moved.

- **The view operators, and a `Str` operand read as a view.** `StrView` declares `compareTo`,
  `equals` and `plus` in the prelude (src/rtl/StrView.kt), so the six comparisons and `+` on
  strings are the language's own code over `memCompare`/`memCopy` - the overloads
  `strview.hpp` grew for the literal sites have a Simse owner now. One implicit conversion
  goes with them: a `Str` operand of an operator declared on a `Span<Char>` reads as a view
  of itself (`spanOfStr`), so `str == view`, `view + "lit"` and `f() < "lit"` all reach the
  same declaration without copying. A literal is a string-table entry already, a `Str`
  borrows by its address, a `*Str` passes as it is, a `&Str` unwraps - `operatorBinaryFn`'s
  view fallback and `isViewableStringOperand`/`stringOperandView`/`operatorParamIsView`
  (src/codegen/CgResolve.kt); the synthesized `spanOfStr` records its own reach
  (`simse_spanOfStr`), the rule the indexers follow. Typing needed no change: the
  comparisons answer `Bool` unconditionally, and the emitter's `+` inference mirrors the
  fallback (`CgExpr.inferType`), where the operator and the built-in rule agree on `Str`
  anyway.

  Two findings, neither fixed for its own sake:
  - **A prelude function is bare in the emitted C++**, so a local shadows it:
    `val equals: ExprNode` in the `when` lowering's `whenLabelCondition`
    (src/parser/ParserWhen.kt) made `ch == ""` emit `equals(...)` that named the local. The
    local is now `same`. The general hazard - a local named `get`/`equals`/`min`/
    `compareTo` in the same body as a call to the prelude function - stays for the operators
    added earlier the same way, and is a candidate for a general fix (a `::`-qualified call
    name for the prelude).
  - **A `var` initialized from a parameter's field does not type in the IL extractor**
    (`var common = other.len` reports "the slot 'common' has no type to assign", while
    `val x = b.len` works), so `compareTo` branches on the lengths instead of computing the
    common one into a local.

  `stress/operator-strview` is the fixture: view against literal and literal against view,
  both mixed directions, equal prefixes of different lengths, the empty view, a call's
  temporary, `*Str` operands, `+` with a literal on either side, and an unannotated local
  inferring `plus`'s `Str`. Verified: `bun tools/iterate.js --full` - 80/80 and both fixed
  points hold; twelve goldens moved (the three operator prototypes and bodies, and the
  comparisons they replaced).

- **`Span<T>` is generated, and the string table moves after the types.** `Span` lost its
  `@SmGen("cpp")` marker (src/rtl/Span.kt): the struct, its fields and its methods - free
  functions taking the receiver by pointer - are emitted into the program's `types` section
  like any other data class, and `span.hpp` is deleted. The string table is an array of
  `StrView`, so it cannot precede the generated span: the `strings` section moved after
  `types` (a pure move - the goldens kept the same lines), and `types` before
  `resources`/`forward` so a hand-written section may spell the alias. Two reach rules went
  with it: a handle field pulls its own type in (`emitTypeDeps`, so a struct naming a
  `Span<T>` declares it), and `Span`/`StrView` are emitted for *every* program
  (`computeEmittedTypes`) because the runtime's own sections name them - the role the
  header had.

  Three details the move surfaced:
  - **The class-body method bodies in `Span.kt` were documentation, not code.** They never
    emitted before; `slice` was written as `Span<T>(this.ptr, ...)` and now *is* the body,
    so every slice returned a view of the source's start - the poisoned-compiler symptom
    was `src/rtl/Span.kt:1:1: expected 'package' declaration` on every file. The bodies
    advance through the element's address (`*this.ptr[start]`), the language's spelling of
    `ptr + start`.
  - **The `StrView -> Str` converting constructor cannot live in a header any more**: the
    span is generated after every include, so its definition is the `strconv` section of
    src/rtl/_res.md (`emit: always`, placed with the bodies, where the type is complete);
    smstring.hpp keeps the declaration.
  - The two `Str`-boundary primitives stay in `strview.hpp`, which is now the alias and
    those two functions; `types.hpp` forward-declares `Span` for the hand-written C++ that
    names it early, and the `streams` module's header spells `Opt<Span<Char>>` in its
    declarations (it compiles with the includes, before the generated alias).

  The build needed staging: the running compiler emitted the string table before the types
  and could not build the new tree at all, so the section move landed first (its own
  commit), then the prelude switch. Verified: `bun tools/iterate.js --full` - 80/80 and both
  fixed points hold.

- **`strview.hpp` is gone.** Its alias is resolved by the emitter now: `type` follows a
  non-generic `typealias` to its target (`typeAliasTarget`, src/codegen/CgCore.kt),
  so every spelling of `StrView` is emitted as `Span<Char>` - the string table included,
  which was the one hardcoded `StrView` in the emitter's own text. The two `Str`-boundary
  primitives moved to smstring.hpp (they are `Str`'s internals: `simse_str_data`,
  `simse_str_setBytes`), and types.hpp carries a permanent `using StrView = Span<Char>;`
  for hand-written C++ that prefers the view's spelling. A *generic* alias keeps its name
  and its emitted `using` template - substituting its parameters is a job of its own.

  Staging: the previous compiler emitted the old spelling from its own compiled text, so
  the alias lived in types.hpp for one intermediate build; the final generated code spells
  `Span<Char>` and the `using` stays on purpose. Verified: `bun tools/iterate.js --full` -
  80/80 and both fixed points hold; the twenty goldens that spell the view moved `StrView`
  to `Span<Char>` line for line (the table declaration too), no other content.

- **`tools/` is the harness and its evidence probes.** The scratch that had accumulated -
  one-off migrations (`xmlnode-migrate.mjs`, `mkxmlcount.mjs`), superseded A/B and diff
  scripts (`_codecmp`, `_maskcmp`, `_symdiff`, `_quad`, `_interp_scan`, `_strtable_gain`,
  `_strtable_shapes`, `_merge_ab`, `_coalesce`, `_amalgdiff`, `_bench_out`, `_bench_run`,
  `_brc_ab`), the probe launchers (`_ab.bat`, `_cap_ab.bat`, `_hoist_ab.bat`, `_probe.bat`,
  `_probe_ab.bat`), the two perl checks, the probes the kept ones supersede
  (`constexpr_probe.cpp`, `constexpr_union_probe.cpp`, `constexpr_write_probe.cpp`,
  `compare_probe.cpp`, `str_diag.cpp`, `str_stress.cpp`, `size_probe.cpp`,
  `packed_alignment_probe.cpp`, `probe_sizes.cpp`, `_loop_protocol.cpp`) and the two
  committed `.exe` files - is removed. What stays is the five-file harness
  (`iterate.js`, `stress.js`, `bootstrap.js`, `vscheck.mjs`, `msvc.mjs`) and the standalone
  tools a current design doc cites as its evidence: `_bench_ab.mjs`, `_strtable_runs.mjs`,
  `_pe_sections.mjs`, `array_layout_probe.cpp`, `smallvector_stress.cpp`
  (`impl_specs/rtl-abi.md`), `statics_probe.cpp` (`impl_specs/statics.md`) and `memrun.cpp`
  (`benchmarks/onebrc/benchmark.md`). No build, test or doc reference changed; the log's
  older entries name a few of the removed one-offs, and the measurements they record stand.

- **The view comparison overloads are deleted from `strview.hpp`.** With the operators in
  the prelude, nothing reaches `simse_strView_compare`, the eighteen `operator` overloads or
  the three `operator+` any more, so they are gone - with `simse_strView_of`, the mixed
  overloads' only caller. What remains in the header is the alias, the converting
  constructor `SmString(const Span<Char>&)` and the two `Str`-boundary primitives
  (`simse_str_data`, `simse_str_setBytes`); `docs/how-it-works.md`,
  `impl_specs/rtl-abi.md` and `impl_specs/expr-reuse.md` say so now, and the header's own
  comment keeps the history. Verified: `bun tools/iterate.js --full` - 80/80 and both fixed
  points hold; no emission moved.

- **A union class's `get<Field>` hands back a raw pointer, and two fields may share a type.**
  The generated getter used to copy: it built an `Opt<T>` through the arm's own setter
  (`result.setValue(self->Field); return result;`), so a read in a hot loop copied the
  payload. It is now `getA(): *T` - `&self->A` when the tag is `A`, `nullptr` otherwise
  (`emitUnionMethodBody`) - and the parser synthesizes the pointer return type
  (`unionPtrType`, re-roling the field type into the pointer's `Inner`). A C++ union's arms
  share their address, so every matching getter returns that same pointer and nothing is
  copied, while a wrong-arm read is `null`; `Opt`/`Res`'s generated `getValue`/`getError`
  move with the shared generator. The same change lifts the declaration rule: two fields of
  one type are now allowed - the storage is one anonymous `union { Str User; Str Email; }`,
  the tag tells the arms apart, and `setUser`/`setEmail` move distinct tags. The one real
  C++ cost was the arm constructor: two same-typed arms would emit two identical
  `initByValue` overloads, so a *concrete* union emits only the first and the later arm's
  constructor is skipped (`unionArmTypeSeen`). `checkUnionConstruction` therefore drops its
  "several fields have type" diagnostic and accepts the earlier matching field - the very
  convention a generic `Res2<Str>` already had through `unionInitConstraint`. The `Res`
  shape is the motivating case: `Value` is first, so a by-value construction is `Value` and
  the failure arm is always set by name (`setError`). `stress/unions` gains a same-typed
  `UserOrEmail` part and moves to the pointer getters; `stress/diagnostic-union-same-type`
  is renamed `stress/union-same-type` and becomes a positive case (empty union,
  `setUser`/`setEmail`, null checking, earlier-arm construction).
  Verified: `./build.bat --release`, `bun tools/stress.js` **80/80**, and
  `bun tools/bootstrap.js` both fixed points byte for byte; seventeen `expected.cpp` goldens
  were re-captured (sixteen for the moved `Opt`/`Res` getter signature, plus `stress/unions`).

- **Protocols: `when T: P` constraints, checked at instantiation, dispatched statically.**
  A `protocol` declaration is a named method signature - `protocol Printable fun <T>
  T.toString(): Str`, with the type parameters after `fun`, the first one the subject, or
  the function spelling after the method name; an unnamed declaration takes the method's
  name. It is parsed as a body-less Function carrying a `Protocol` attribute (`parseProtocol`)
  and collected into one program-wide table - never a callable and never a type, which is
  what keeps `val x: Printable` an `unknown type` (there is deliberately no existential
  form). A generic function's `when T: Printable, Countable` clause parses into a `Protocols`
  attribute (`param:protocol` items); the checker resolves it (`checkProtocolDeclShape`,
  `checkProtocolConstraints`, `checkProtocolCall`) and every call with a bound type argument
  is checked at the call site - `'Rock' does not satisfy protocol 'Printable': no 'toString'
  matching 'fun T.toString(): Str' is in scope` - including the caller's own constraints
  when a type parameter is passed on. Inside a constrained body, `value.toString()` on a
  `*T` receiver has no declaration to name, so the emitter writes it against the protocol's
  *dispatch overload set*: one overload per implementation under
  `<pkg>_proto_<Protocol>_<method>`, forwarding to the concrete function (or a native's
  symbol, the receiver read through the pointer) - `ns1_Printable_proto_toString(ns1_Point*
  self)`, with a generic implementation's overload a template. C++ overload resolution picks
  the one matching the instantiated `T`, so dispatch stays direct and no vtable, no boxing
  and no dead overload per instantiation appear. `semProtocolMatches` is the one matcher the
  checker and the emitter share; two implementations rendering one C++ signature collapse
  (the prelude's `toString(Int)`/`toString(Int32)` aliases fold), only protocols a `when`
  clause names get a set, a prelude implementation a set reaches is marked reached before
  the prototype pass, and a closure's body keeps the enclosing constraints. An emitter
  report raised while spelling a body now survives as the positioned `unsupported:` message
  it is instead of being wrapped as `internal:` (the IL-reconstructed call node has no
  position, so `Emitter.fail` falls back to the declaration being emitted). Tests:
  `stress/protocols` (a class-body method and an extension satisfying two protocols, a
  value receiver, the generic two-parameter `Equality`, a prelude type, plus an
  `expected.cpp` golden) and five diagnostics (`missing`, `unknown`, `not-a-type`,
  `receiver`, `ambiguous`). Deferred, with the reasoning in `impl_specs/protocols.md`:
  blanket implementations, explicit type arguments on a protocol member call, per-package
  protocol visibility, more than one method per protocol.
  Verified: `./build.bat --release`, `bun tools/stress.js` **86/86**, and
  `bun tools/bootstrap.js` both fixed points byte for byte. The change also surfaced a
  build-harness limit: the compiler's one amalgamated translation unit crossed MSVC's
  65,534-section COFF limit in optimized builds (C1128), so `build.js` now passes
  `/bigobj` (object format only, no code change).

- **A protocol's name follows `fun`, and the old position is a migration bridge.** The
  canonical spelling is `protocol fun Printable<T> T.toString(): Str` - `protocol` and
  `fun` are the introducer, and the name (optional; the method's name when omitted) comes
  right after `fun`, its type parameters attached to it. The pre-`fun` position,
  `protocol Printable fun <T> T.toString(): Str`, stays accepted so uses can migrate; it is
  parsed the same way (an identifier before `fun` names the protocol, an identifier after
  `fun` does unless the receiver's `.` follows) and is reported as one name too many when
  both positions are written. All in-tree uses moved to the new spelling (`stress/protocols`,
  the diagnostics, `specs/declarations.md`, the tour, `ai/language.md`, the README);
  `stress/protocols-legacy` pins the old position and is deleted with it. Verified:
  `bun tools/iterate.js --full` - **87/87**, both fixed points.

- **The profiler writes a call tree, keyed by the whole stack.** The edge-keyed report read as a
  tree but was not one: a body expanded at its first occurrence showed its *incoming edge* on
  the line while the children beneath it were the body's *global* outgoing edges, so a small
  call site looked like it contained a huge subtree (`codegen.cgJoin`: one line at 22 us over
  58 calls, and under it `common.joinStrs` at 12.4 ms over 24,939 calls - the *global* edge,
  every `cgJoin` entry, not the 58's share). A node is now one *exact stack* - the pair (the
  node the stack is in, the body) - found-or-created in one `unordered_map<unsigned long long,
  Int>` keyed `(parent ordinal << 32) | body`, its ordinal standing for the whole path
  (`CallNode`, `nodes`, `nodeOf`; 0 is the root, the frame outside `main`). `ProfileScope`
  pushes the node and banks its elapsed time there, so a line is that path's inclusive time, a
  child's total is always inside its parent's, and two call sites of one body are two nodes -
  the file is a true call tree, one line per distinct path, with no `(recursive)`/`(shown
  above)` folding. The flat `FunctionData` table and `EdgeData` map are gone; the report drops
  `name,total_us,calls` for `name():<total> <us|ns>: <calls> calls` and one space of indent per
  level, and the default path is `simse_profile.txt`. `tools/_check_tree.mjs` walks a tree and
  checks the nesting invariant (every node's total is at least the sum of its children's).
  Verified: `bun tools/iterate.js --full` - **88/88** and both fixed points; a profiled release
  compiler over `--root src` writes 378,842 nodes at depth 143 (`main()` 32.3 s instrumented),
  and `_check_tree.mjs` reports **0 violations at tolerance 0** on it; `stress/linq` writes its
  tree to a named file, to stderr with `--profile-file -`, and in `ns` with `--profile-nanos`.

- **The profile report lists its top functions.** `impl_specs/profiling.md`: the report now
  opens with two summaries before the `tree:` line - the top 25 bodies by **inclusive total**
  (every one of a body's nodes summed: the number the old flat table carried) and the top 25 by
  **self time** (each node's total minus its direct children's: the time the body itself
  carried). Rows read `name  <total> <us|ns>: <calls> calls`, biggest first, and nothing is
  measured per entry for them: `reportTopLists` walks the finished node tree once at exit
  (totals and calls per body, self per node, all in that pass). A first cut of the self
  arithmetic subtracted each child's total from its body's aggregate instead of inside its
  parent node, which nets every body below the top level to zero - caught by
  `tools/_check_tree.mjs`, which now also recomputes both summaries from the tree and checks the
  printed lists against them (and that they descend), beside the nesting check. Verified:
  `bun tools/iterate.js --full` - **88/88** and both fixed points; a profiled release compiler
  over `--root src` writes a verified report (378,842 nodes, depth 143) whose top-25 lists read
  `codegen.emitProgram` 27.6 s total, and `atPtr` 5.0 s over 163.5 M calls (with
  `common.xmlAttr` 4.4 s and `equals` 3.0 s) by self.

- **The profiler's node map is the RTL Dictionary - and the RTL one is the faster one.** The
  runtime's `std::unordered_map<unsigned long long, Int>` became `Dictionary<Int64, Int>`, key
  unchanged: the parent node's ordinal and the body id packed `(parent << 32) | body`
  (`impl_specs/profiling.md`). This was measured, not assumed. `tools/_profile_ab.mjs` runs
  profiled builds round-robin and reports min/median of each report's `main():` line - and the
  two-build rule matters here: the emitted runtime text is the *running* compiler's, so each
  variant's release profiled compiler must be built by a fast compiler carrying that variant's
  text. The first attempt reused one `simse.exe` for all variants and compared identical
  runtimes (the giveaway: three variants "differing" only by noise). The proper run,
  `bun tools/_profile_ab.mjs --runs 5` on the three release profiled compilers over
  `--root src`: packed `Dictionary<Int64, Int>` min 31.09 s / median 32.27 s,
  `std::unordered_map` min 32.74 s / median 32.93 s (the RTL map faster in all five rounds),
  and `Dictionary<Str, Int>` keyed by the whole stack as text ("3,17,4", append on enter, cut
  at the last comma on leave) min 40.58 s / median 41.49 s - building the key on every entry
  costs about a quarter of the run, so the packed ordinal pair stayed and the string-keyed
  variant was dropped. Verified: `bun tools/iterate.js --full` - **88/88** and both fixed
  points.

- **The modules moved out of `src`, and `--root` became repeatable.** `src/modules/**` moved to
  `modules/**` at the repository root - the layout `specs/simse-md.md` names. The compiler's own
  build now names both of its trees: `--root src --root modules`. A repeated `--root` *appends*
  (the driver's single `rootDir`/`haveRoot` pair became entries in the same parallel lists
  `--module` already used); before, a second `--root` silently replaced the first, so the option
  had to grow with the layout. Both roots are *trees* because a generator's source is
  compiler-side and `--module` scans a module without its `generators/`: the compiler imports
  the `compiler` (AST), `io` and `linq` modules and carries the `json` generator, whose
  `modules/json/generators/JsonGen.kt` only a tree scan compiles in.
  The fallout is mechanical but wide: `build.js` transpiles `src` + `modules` by default and
  forwards repeatable `--root`/`--module` (the docs' `--module` commands work now); the
  bootstrap check and the VS project's F5 name both roots; the stress `compiler-args`, the
  examples, the benchmarks and the docs' paths point at `modules/...`; and the streams module's
  include moved with the directory (`#include "modules/streams/filestream.hpp"` in its
  `_res.md`, and `../../src/rtl/...` inside the header). The published bootstrap was refreshed
  by a compiler built *before* the CLI change: the old single-`--root` compiler was driven with
  `--module modules` plus the one generator file as an explicit input, which is the same file
  set the new build names as a second tree - the two emissions were compared byte for byte
  before the refresh.
  Verified: `bun tools/iterate.js --full` - **92/92** and both fixed points; `bun
  tools/bootstrap.js` compiles the published file and both directions reproduce it
  (18.6 s compile, 1.7 s self-transpile).

- **`data class` inheritance: `: Base`, field appending with static dispatch.** A class header
  may name one base (`data class Point3D(val z: Int) : Point2D`, before or after the field
  list); the derived object *is* the base's fields in the base's order, then the class's own, and
  every reader of a field list reads that one flattened list: the generated struct
  (`emitDataClass`), the type dependencies (`emitTypeByName`), a managed union arm's
  classification (`unionArmManaged`), a construction's argument order (`checkCallArity`, and the
  extractor's `paramNodes`, which now use `semAllFields`), and a value copy. `sema/Inherit.kt` is
  the single reader of the relation - `semaBaseName`/`semaBaseDecl`/`semDerivesFrom(Name)`/
  `semAllFields`/`semFindField`/`semClassTypeName` - so the checker, the type rules, the linear
  extractor and the emitter cannot disagree. Field lookup walks the chain (`semaFieldType`,
  `SemInfer.infer`, `Emitter.inferType`), method resolution matches a base receiver pattern
  (`Emitter.unifyType`, the extractor's `callTarget`), and a base's method on a derived receiver
  is the address reinterpreted (`receiverArg`). A derived value standing where a base is expected
  converts at the destination (`cgSubtypeText`/`cgSliceText`, reached from `expr` and the
  `ExprRef` branch, and from `convertArgument` for the positions only the extractor can see - a
  method argument): a value position copies the prefix (`Base{d.x, d.y}`), a `*Base` is the same
  address `reinterpret_cast`, and a `&Base` is `makeRef<Base>(...)` around a *snapshot* of the
  prefix - a box's C++ type is its own, so a derived object cannot be shared under a base handle
  without the vtables the language refuses; `&Derived` -> `*Base` is the box's pointer, cast.
  Declaration rules are diagnostics: the base must be a visible, non-generic plain `data class`
  without `unInit`, the chain must be acyclic and wholly in scope, and field names - or a
  method at the same arity - may not repeat down it (overriding is not part of the form). The
  auto-borrow analysis walks the chain too (`bpDeepClasses` via `bpClassDeep`), so a derived
  class whose base carries a managed field is passed by pointer like the base is. Cost: a
  program with no base pays one
  `typeBases.size()` test per converted position; a program with one already called
  `semAllFields`, and the new table is filled in `collect` beside `typePackages`. A program
  without inheritance emits the same C++ as before (the corpus goldens held byte for byte).
  Verified: `bun tools/iterate.js --full` - **99/99** and both fixed points; the new cases are
  `stress/inheritance` (value copy, pointer view and mutation through it, base method on a
  derived receiver, snapshot handle, value independence) and the three declaration diagnostics
  (`diagnostic-inherit-base`, `-cycle`, `-field`).

- **Ranges and the `in` operator: `a..b`, `until`/`downTo`/`step`, `x in c`.** Ranges landed
  as the parse-time sugar `for.md` had proposed: `a..b` is the member call `a.rangeTo(b)`,
  and the three Kotlin range words are the same shape as *identifier* operators at the `..`
  level (`a until b`, `a downTo b`, `r step n`), recognized only in operator position and on
  their own line, so the names stay usable as ordinary names (`ParserExpr`'s Pratt loop,
  `rangeSugarCallee` in `ParserOps`). The prelude owns the types (`src/rtl/Range.kt`):
  `Range(from, to)` inclusive-ascending and `SteppedRange(from, to, step)` with a sign that
  `step` preserves, each with an `iterValues` machine, so `for (i in 1..5)` needs no compiler
  stage beyond the sugar - it is the ordinary `iterValues` convention over a value, and the
  indexed `for ((v, i) in 1..5)` works by the same template. `in`/`!in` join the precedence
  table at the equality level (`x in c` is `c.contains(x)`, negated for `!in`, scanned as
  `!` + `in` and recognized in operator position), so a membership test resolves against
  whatever `contains` is in scope - the prelude's `List<T>` one, or a user extension. A
  user type gains both syntaxes the same way: write the extension. Cost: two table entries
  (`in` beside `==`, `..` beside the shifts - both desugared before emission, so `cgPrecedence`
  never sees them) and one branch in the Pratt loop; a program that spells no range or `in`
  parses identically. One emission note: prelude bodies are reached *by name*, so a program
  that iterates anything now also carries the two range machines (the goldens of `machines`
  and `strings` were refreshed for that, additive plus order).
  Verified: `bun tools/iterate.js --full` - **107/107** and both fixed points; the new case
  `stress/ranges` covers every word, empty and single-bound ranges, ranges as values
  (`from`/`to`/`step` fields), the indexed form, and a range built from an expression
  (`1..n + 1` binding as `1..(n + 1)`).

- **Trailing brace lambdas, `it`, and the value tail of a block body.** A call's final
  argument may be `{ ... }` (`f(x) { body }` is `f(x, { body })`), and with no other argument
  the brace opens the call itself (`twice { 41 }`); the brace never follows a complete
  expression otherwise, because blocks belong to the statement forms that consume them. The
  brace body is the multi-line lambda body - a parenthesized lambda's body must start on the
  arrow's line - with a tentative parameter list (`names ->`, annotatable, rewound when the
  `->` does not come) and the implicit `it`: a body with no declared parameter that names
  `it` gets it as its single parameter, decided by a body scan that stops at nested lambdas
  (`parseBraceLambda`, `nodeNamesIt`). The node is the same shape `tryParseLambda` builds, so
  the checker, the closure class and call inference read one lambda form; a `{` after a
  postfix expression or a `)` cannot take a block from anything, so existing parses are
  untouched. Two enablers landed with it: `ilLambdaLower` now rewrites the *last* statement
  of a value-returning body to the `return` it stands for (a single-expression body always
  did; a multi-statement body needed an explicit `return`, so Kotlin's `{ ...; result }` tail
  was a C++ error), and the prelude gained the canonical consumers `repeat(n) { it }` plus
  `List`/`Array` `forEach { it }` (`Unit`-callable bodies, whose last statement is a write or
  a call). Captures stay by value: a block that writes a captured local writes the closure's
  copy, and the stress case pins that reading.
  Verified: `bun tools/iterate.js --full` - **108/108** and both fixed points; the new case
  `stress/trailing-lambda` covers both call forms, annotated and implicit parameters, `it`
  shadowing across nesting, the value tail of a multi-statement body, a generic callee's
  explicit instantiation, and `repeat`/`forEach` with `Unit` bodies.

- **Subjectless `when`: `when { cond -> ... }`.** The parenthesized form's arm loop, with a
  condition where the labels are: `parseWhen` dispatches to `parseWhenSubjectless` when the
  `when` is followed by `{` instead of `(`, and the desugar is the same right-nested
  `if`/`else` chain the label tests build - no subject, so no template and no
  string-dispatch view, and a condition may be any expression (the range and membership
  sugar included). `else` keeps its one-arm, last-arm rules; a `break`/`continue` in an arm
  is the enclosing loop's, exactly as in the parenthesized form. Cost: one dispatch in
  `parseWhen`; a `when` followed by `{` was a parse error before, so no existing program
  changes meaning.
  Verified: `bun tools/iterate.js --full` - **108/108** and both fixed points;
  `stress/flow`'s new `when-subjectless` part covers order and single-body, a compound
  condition with `in`, a no-`else` fall-through, and `break`/`continue` from inside arms.

- **A prelude typealias reaches its target (`StrView` -> `Span`).** `collectTypeNames` now
  resolves a named prelude alias to its target when it fills `referencedTypes`, so naming
  `StrView` names `Span` - which is what lets `collectProgramNames`' operator rule fire for
  an index site: `x[i]` synthesizes its `get` at emission, so no call node exists for the
  name walk and only the receiver's type name can reach the operator. A prelude body that
  indexes its `StrView` parameter (`fmtStrWith`'s template walk) names only the alias, which
  never reached `Span` and left the emitted body calling a `get` nothing declared - a
  *minimal* interpolation program (``println(`n=@n`)`` and nothing else) did not compile,
  while every corpus case indexed something of its own and reached `get` for it. The alias
  is the only prelude one, so the change's reach is exactly the programs that name `StrView`;
  three goldens gained the two span operators (additive, plus the order shift of the range
  machines `strings` carries).
  Verified: `bun tools/iterate.js --full` - **109/109** and both fixed points; the new case
  `stress/interp-minimal` is the minimal program that used to fail.

- **`$name`/`${expr}` interpolation in ordinary quoted strings.** Kotlin's spelling, so a
  copied Kotlin string works as it stands: the same `fmtStrWith` desugar a backtick
  `@name` takes (`ParserInterp.kt`), with the differences the quoted form's own rules
  force. The template keeps the string's *source* bytes and is emitted as an ordinary
  literal, so the pool decodes escapes exactly as it would have decoded the original; the
  separator is *chosen* per string (`@` first, `|`/`~`/`^`/`%`, then `\x01`) from bytes the
  literal text does not contain, because a quoted string may hold a literal `@` where a
  raw string may not; `\$` is the escaped literal dollar and a `$` that starts no item is
  one as written. `${expr}` holds one expression - the fragment is scanned and parsed by
  the parser's own machinery from positions inside the original string, so a diagnostic in
  an item points where the user wrote it (a string literal is the one thing an item cannot
  hold: the token ends at the first quote). Two enablers landed with it:
  `ilConcatSplittable` no longer refuses a template with escapes - the split is on the
  source's own placeholder bytes and the pieces are re-pooled as written, so `"x\ty $n"`
  fuses into one buffer where it used to fall back to the runtime call (and an unfused
  non-`Str` item is silently wrong C++, `List<Str>{5}` being a *count* construction - the
  fusion is the correctness path for interpolation of numbers, not only the fast one);
  and the earlier alias-reach fix (above) is what lets a minimal interpolation program
  reach `fmtStrWith`'s `get` at all.
  Verified: `bun tools/iterate.js --full` - **110/110** and both fixed points; the new case
  `stress/interp-dollar` covers names, expressions, a literal `@`/`|` forcing the separator
  down the list, `\$`, a lone `$`, an escape that decodes to a separator byte, and a
  template with a tab fusing with an `Int` item.

- **Expression bodies: `fun f(): T = expr`.** The parser desugars the form to the block
  `return expr` (`parseFunction`), so every downstream stage sees the function it already
  knew - modifiers, attributes, class-body methods and extensions unchanged. The return
  type must be spelled (`an expression body needs the return type spelled`), because a
  named function's type is its declaration and only a lambda's result is inferred; the
  diagnostic says the spelling. A `Unit` answer is the expression as it stands
  (`fun announce(): Unit = println(...)`, the `return` branch's `isUnitValue` shape).
  Cost: one branch in `parseFunction`; `=` after a signature was a parse error before, so
  no existing program changes meaning.
  Verified: `bun tools/iterate.js --full` - **111/111** and both fixed points; the new case
  `stress/expr-body` covers a plain body, parameters, an interpolation in the expression,
  the `data` mark, a class-body method, an extension, and a `Unit` answer.

- **The compiler's own sources take the language's loop and membership shapes.** Two
  sweeps, both validated by the loop alone. First, the 693 self-increment and
  self-decrement statements (`i = i + 1`) became the step forms (`i++`), which the parser
  had always turned them into - and the emitter's compound fold arm, which knew only `+=`,
  learned to fold every compound op through its binary (a local `-=` used to print as the
  valid-but-wrong `at = at -= 1;`). Second, the 128 while-index walks that fit the
  `for` convention (the counter declared above, bounded by the container's size, stepped
  last, used only to read that one container) became `for` loops - the element binding
  replacing the read, the body's own first `val v = xs[i]` becoming the loop variable
  where there was one, the index kept through the indexed form where it was used beyond
  the indexing, and the walks that write back through the index or reuse one counter
  across loops left as `while`s on purpose. The same pass adopted the membership operator
  where a test read as one (`canon !in seen` for `!seen.contains(canon)`), and the
  prelude's `Str.toUpper`/`toLower` walks became `for (ch in this)`. Both sweeps were
  mechanical transforms over the strict shapes with every hunk reviewed; the hazards the
  transforms cannot see (a counter shared by reset-style loops, a body that writes through
  the index) surfaced as C++ errors and were resolved by hand - the reset loops that were
  themselves index walks became `for`s, and the two write-through walks kept their
  `while` with a comment saying why. Net 300 lines lighter, and every golden held byte
  for byte through the loop sweep (the `toUpper` machine shape moved one golden).
  Verified: `bun tools/iterate.js --full` after each sweep - **111/111** and both fixed
  points.

- **The `glob` module, and the operator reach a program's comparisons owe.** `modules/glob`
  is a `*`-only glob matcher built exactly on the shape the pattern gives it (no regex, no
  backtracking): `globCompile` splits the pattern at its `*`s into an exact word (no `*` at
  all - the match is one `==`), an anchored prefix and/or suffix (`Opt<Str>` each, absent
  when the pattern is `*`-open on that side), and the middle segments - each matched once,
  left to right, by `Str.findFrom` (`memchr` to the segment's first byte, one `memcmp`),
  bounded by the suffix's wall so the greedy walk is complete without backtracking
  (each leftmost fit lands at or before any placement's, inductively, and the end-anchored
  suffix closes the last gap). `minLen` - the segments' total - rejects before any byte is
  compared, and empty segments collapse (`a**b` is `a*b`). A match allocates nothing;
  compile once, match many (`globMatches` is the one-shot spelling). `?` and `[...]` are
  deliberately out: they would break the segment split, and a glob rich enough to want
  them is a regex.
  Landing it surfaced a latent emitter bug: a program whose only string `==` is between
  two variables emitted a call to the view's `equals` nothing reached - `collectNames`
  sees call nodes, and a binary's operator call is synthesized at emission
  (`operatorBinaryFn`). The fix follows the indexers' rule: `collectNames` now records the
  operator name when a comparison's operand may be a string, typed from the walk's own
  map (`reachLocalTypes`: var declarations, parameters and class fields - `localTypes` is
  seeded per body at emission, after the walk) and `inferType` (frame-free) for anything
  else. The string-operand test is what keeps a scalar `==` from pulling the view
  operators, which are the only prelude bodies named `equals`/`compareTo`/`plus`; four
  goldens (fold-const-params, machines, uninit, unions) gained the bodies additively -
  they compare strings and reach nothing else that names `Span`. One crash lesson en
  route: `getPtr` answers *null* for a missing key, and `xmlIsEmpty` reads through the
  pointer - the null test comes first.
  Verified: `bun tools/iterate.js --full` - **112/112** and both fixed points; the new case
  `stress/glob` (compiler-args `--module modules/glob`) covers exact, each anchor, both
  anchors, the middle walk with its wall (`a*bc*bc` on `abcbc` matching with the first
  `bc` flush against the suffix), the collapse, the length rejects, case sensitivity, and
  compile-once-match-many.

- **`Glob` is a tagged union: the pattern's shape is the tag.** The five parallel fields
  (`exact`/`prefix`/`suffix`/`middles`/`minLen`) became `union class Glob(var Exact: Str,
  var Parts: GlobParts)` - the matcher reads the tag first (`getTypeOf`, a `when` over
  `SmGlobTypes`) and runs that shape's rule: an exact word is one view `==` (both operands
  places - the arm's storage and the borrowed text), a `Parts` rule walks. `globCompile`
  builds the arm through the arm-constructor convention (`return (pattern)`; the union
  *owns* its `Str`, so the one copy the ownership needs happens on an owned local). No
  behavior change; the stress case's stdout held byte for byte.
  The EA work this pass attempted around it is **not landed**: marking the generated union
  methods `borrow` and aliasing the `Opt`/`Res` member surface (`hasValue` -> the
  collision-safe `simse_*` names the borrow fixpoint cannot see) made `matches` provably
  borrow-clean (`Str* text` in the emitted C++, the middles loop a pointer machine), but
  the same unlocks let the fixpoint borrow across the compiler's own sources, where three
  extractor conversion gaps surface as C++ errors - a borrowed `Str*` into the
  C++-resolved `initByValue` overloads (fixed en route: the arm-constructor call spells an
  explicit deref for pointer-slot names), the same into *ambiguous native overloads*
  (`parseModule`'s two shapes resolve no Simse target, so no conversion runs), and calls
  through callable *values* whose C++ signature the ABI pointerizes (a value read where
  the `Func<>` wants the pointer). The three gaps are enumerated for the follow-up that
  lands the unlock with them.
  Verified: `bun tools/iterate.js --full` - **112/112** and both fixed points.

- **Both matcher branches prove borrow-clean: the split is the proof.** The previous
  entry's "not landed" is now half-landed, the half the glob sample needs. Two changes.
  (1) The generated union surface (`getTypeOf`, `get<Field>`, `set<Field>`, `initByValue`,
  `isOfType`, `setNone`) carries `IsBorrow` - sound for the parameters the fixpoint asks
  about (the getters take nothing or a tag; the setters copy *into* the arm; a receiver is
  never borrowed, the emitter passes `T* self` regardless). Without the mark every one of
  them blocked the fixpoint by name, and every tag-dispatching function was borrow-dirty
  by association. (2) The arm-constructor call whose C++ is an overload set (no single
  Simse target to convert through) spells a name held as `*T` by the auto-borrow rewrite
  as an explicit deref - the value read the arm copies in; raw, `err2<T>(message: Str)`
  reached `initByValue(U*, Str)` holding a `Str*`.
  With those, `modules/glob` restructured into the shape the proof wants:
  `GlobParts.matchesText(text)` holds the walk (anchors as plain `Str` with `""` the
  `*`-open marker - an empty literal segment matches everywhere, so the sentinel is free,
  and no `Opt` surface calls remain in the hot path), and `Glob.matches` is the tag
  dispatcher. The method names differ *on purpose*: the fixpoint is name-keyed, so a
  dispatcher calling another method of the same name makes the name depend on itself -
  never provable. Distinct names prove independently, and the borrow report shows both:
  `borrow+ matches text`, `borrow+ matchesText text`; the emitted chain is
  `matches(Glob*, Str*)` -> `matchesText(GlobParts*, Str*)` -> `findFrom(text, place, at)`,
  with the middles walk a pointer machine - no copy, no allocation, anywhere between the
  caller's element and the scans. The compiler self-hosts with the mark (the only
  compiler-side callers of generated methods are `optres.kt`'s own bodies, which the mark
  is what makes provable), and the corpus needed only golden refreshes (`unions` gained
  the deref spelling; `json`/`machines`/`native-class`/`objects`/`protocols` and five more
  gained borrowed signatures additively).
  Still open, from the previous entry: the `Opt`/`Res` member-surface alias (`hasValue`
  -> the `simse_*` names) - the unlock with the wider blast radius, and its two remaining
  extractor gaps (calls through callable values; ambiguous native overloads) are the
  follow-up.
  Verified: `bun tools/iterate.js --full` - **112/112** and both fixed points.

- **Viral auto-borrow: the surface alias, the self-disqualifying loop, and `plus`.** Three
  unlocks that make the borrow proof grow through ordinary code, not just read-only
  helpers. (1) The `Opt`/`Res` member surface (`isOk`, `hasValue`, `value`, `error`) is
  declared under collision-safe `simse_*` names, and the checker renames a call onto the
  twin only after the borrow pass runs - so every function on the language's error path
  was borrow-dirty by name. The pass now aliases: a surface call is trusted when *every*
  twin it could resolve to proved and no declaration in the program shadows the name
  (sound both directions: the twins' own proofs stand, and a shadowing name's own proof
  governs). (2) The `for` promotion disqualified itself: the template's own first
  statement (`val x = machine.current`) counted as "written", so `bpLoopReadOnly` never
  passed and *no* value loop over a deep element ever promoted. The template's binding is
  now skipped in the walk - every other write to the name still disqualifies. With it,
  `iteratedType` also binds a generic wrap's return from its arguments (`spanOf(xs)` is
  `Span<T>` until `xs` names the element), so the deep-element test sees `Str`, not `T`.
  (3) `StrView.plus` is marked `borrow` (its parameters are read-only views; it writes
  only the fresh result - the parser now stacks `borrow operator fun`, a modifier stack
  the attribute-led form already had) - without it every `a + b`-returning function was
  dirty through the unmarked natives the operator calls. The mark is interim: the
  deduction - a call that writes only through arguments the body built fresh is safe - is
  the per-argument refinement the pass still lacks. A call through a callable *value*
  also converts against the callable's own signature now (the ABI pointerizes its
  parameters; the previous no-target default passed raw), which is what the wider trust
  needed to not break callback-style code.
  The new case `stress/escape-viral` pins the shapes real code is made of: `Res`/`Opt`
  paths, `+` chains, a `Point3D` by value, `List<Point3D>` and `List<Str>` walks, and
  build-and-return for `Str` and `List` - every parameter in it borrows (`Str*`,
  `Point3D*`, `List<...>*` in the emitted signatures), and both deep-element loops are
  pointer machines. Verified: `bun tools/iterate.js --full` - **113/113** and both fixed
  points. Still open, by size: the per-argument write refinement (deduce `plus` instead
  of marking it), and the return-slot work - a function whose every `return` hands out a
  freshly built value could take a hidden out-parameter (`void f(T* out)`), which is the
  Simse-level expression of "the return never escapes" and works for any value type the
  way the parameter borrow does; today the boundary is NRVO in the callee plus a move at
  the call (`Str` and `List` both move-assign), which the C++ compiler provides but the
  language does not yet claim.

- **The out-parameter ABI: a heavy return never crosses the boundary.** The return-value
  escape analysis the glob pass wrote up, landed: a free function whose every declaration
  returns one heavy value (a `Str`, a container, a user data class - a scalar returns in a
  register, a `Span` view copies two words, and neither is worth the ABI) is emitted as
  `void f(T* _sm_out, ...)`, its `return e;` as `*_sm_out = e; return;`, and a call with a
  destination as `f(&dst, args)` - the value is *written where it is going to live*,
  `printName`'s built string, `buildList`'s list and `makePoint`'s `Point3D` alike (the
  by-value C++ ABI's NRVO-plus-move already made this cheap in the callee; the point is
  the *language* now claims and provides it, type-generically). A statement call whose
  value is dropped gets a scoped scratch; multiple returns each store at their own.
  The eligibility is deliberately narrow: free functions with a body, non-generic (the
  forwarding overloads' own ABI), non-operator, non-suspending, non-machine, not a
  closure's `_invoke`, not prelude (hand-written C++ in a `_res.md` may call the authored
  signature - the same guard the borrow pass makes), never held as a value (`sort(cmp)`
  converts against the by-value `std::function`), never called from a file-level static's
  initializer (the statics emitter spells those outside the IL), and a name joins only
  when *every* declaration of it is eligible. Methods are excluded in this slice: their
  call sites spell as member calls the free-name rewrite cannot express.
  En route, the IL emitter's flag plumbing had to become leak-proof - the out-name state
  is cleared at every body-emitting boundary (a closure's `invoke`, a machine class) so no
  body inherits the previous one's ABI, and the scratch's return type comes from the
  collected set (`sretRets`) because a dst-less call's method-table entry carries none.
  `stress/escape-viral`'s `returns` part pins it: `printName`/`buildList`/`makePoint`/
  `classify` (multiple returns) all take `_sm_out` and their call sites pass `&dst`.
  Verified: `bun tools/iterate.js --full` - **113/113** and both fixed points; the
  compiler self-hosts through the ABI (its own builders - `Sections`, the scanner tables,
  the source-gen state - are sret'd or excluded by the guards above).

- **Deduced `plus`: the positional mutates mark and the fresh-argument relaxation.** The
  plan's Step 1, landed. `memCopy`/`memFill` carry the positional mark —
  `@SmGen("cpp", "simse_mem_copy", "mutates:0")`: writes only parameter 0 — parsed by
  `bpMutatesPositions` into a second set (`mutatesParams`, name -> positions), beside the
  receiver-only `mutates` set. A `resize(this: Str, count: Int)` declaration joins the
  prelude (`simse_str_resize` beside `simse_str_setBytes` in `smstring.hpp`; `resize` had
  no Simse declaration at all, which is why `plus` needed the hand mark). The relaxation,
  in both the rewrite walk and the pure walk: a positionally-marked callee is safe when
  every written position takes an argument `bpArgIsFresh` derives from the body's own
  storage — a declared-or-assigned local with no borrowed address in it, the deref of
  such, or a trusted (`data`) call of fresh arguments. `StrView.plus`'s hand `borrow`
  mark is **removed**: its `resize` (receiver-only mutates on a fresh local) and
  `memCopy` (positional, `strBytes(*result)` — a `data` call of a fresh deref) now
  deduce, and `shout(a, m) { return a + m + "!" }` proves `mark` borrowed through it.
  Two correctness notes: the relaxation refuses when a written position's argument is a
  parameter, a field, or an untrusted call (sound refusal), and the pure walk passes an
  empty `taken` set — its freshness taint is `fresh.remove` at the rebind, so sharing the
  fresh set for both roles made every fresh local look taken (the bug the first probe
  caught).
  Verified: `bun tools/iterate.js --full` - **113/113** and both fixed points; golden
  refreshes additive (borrowed signatures in protocols/res-comments/strings/uninit/
  unions and five more).

- **Step 2 of the EA plan: `print`/`println` trusted by the borrow fixpoint.** The
  emitter-spelled builtins are seeded into `reads` (`bpBorrowBuiltins`, the borrow twin
  of `linear/EscapeIl.kt`'s `epBuiltinBorrow`), so a body that only prints alongside reads is no
  longer borrow-dirty through them. Two guards the roll-out earned: `main` is skipped in
  `bpPurConsider` (its argv-form ABI is built-in; with `println` trusted, `main` proved
  for the first time and the rewrite broke the built-in signature — `bpConsider` already
  skipped it, the fact walk did not), and the seeded list is exactly `print`/`println`
  (there is no `eprintln` builtin). Verified: `bun tools/iterate.js --full` - **113/113**
  and both fixed points; golden refreshes additive (`strings` gained borrowed helpers).

- **Methods in the out-parameter ABI, resolved by the renderer's own lookup.** The EA
  plan's Step 3, landed in two moves. `sretEligible` drops its free-functions-only guard
  (a method's C++ is the free function `qualify(pkg, name)` taking the receiver first),
  and `ilSretKey`'s member-call lane is decided by the resolution the by-value rendering
  itself runs - `findExtensionFn`, then the receiver-function fallback - so the ABI a call
  spells and the head the renderer emits can never name two declarations: the
  package-table guessing that preceded it rewrote a bare name several packages declare
  (`sqlite`'s `insert` beside the RTL's `Dictionary.insert`) into the wrong ABI.
  Protocol dispatch thunks keep the protocol's by-value shape and hand an sret
  implementation the local it writes. Verified: `bun tools/iterate.js --full` and the
  fixed points; five emission goldens carried the new signatures.

- **Sema types a bare call from the overload its arguments pick, as the IL already does.**
  A bare name several packages declare with one parameter count is two C++ symbols, and
  `LinearFormExpr.callTarget` picks one by the arguments' own types; the checker's two
  typing walks (`semaPlainCallReturn`, `SemInfer.functionReturn`) picked the first match,
  so a call could be typed by a declaration the emitted call never names. Both now collect
  every arity match and keep the unique unifier, with two rules the roll-out earned:
  several unifiers answer only when every one returns the same type (a `@SmGen("kt")`
  bodyless declaration beside its generated implementation is one shape twice;
  `xmlSkipMisc`'s cursor-`Res`/parser-`Unit` pair is not), and a trailing-pack fact is
  answerable again - the substitution itself refuses a return naming an unbound parameter,
  so `fmtStrWith('@', t, a, b)` keeps its `Str` and every interpolation keeps its fusion
  (the early pack refusal had broken the self-transpile: untyped destinations refused the
  concat fusion and the fallback emitted number items into `List<Str>` unconverted). A
  body carrying the extractor's own `unsupported:` report now answers it over the
  dangling-slot shape message, so the ambiguity report of `pick(lambda)` is not masked by
  the slot its failed resolution left behind. Verified: `bun tools/iterate.js --full` -
  the corpus, both fixed points, and the published bootstrap refreshed (the compiler's
  own emission moved).

- **Deep-container elements take the place form in the `for` promotion.** The EA plan's
  Step 4. `bpDeepElement` answers true only for `Str` and the data classes holding one, so
  a `List<List<Str>>` element - a `TypeGeneric` - was never deep and its value-form loop
  copied the whole inner container per element. The generic arm recurses through the
  containers that own heap storage (`List`/`Dictionary`/`Opt`/`Res`: deep when any element
  they hold is; types are acyclic, so the recursion ends); `Span`/`Array` stay value-form
  as `for.md`'s measurement says for views and counted blocks. `escape-viral` gained the
  deep-containers part (`joinGrid`'s outer and inner walks both bind places, `iter(` not
  `iterValues(`), and `minui`'s golden moved where the rule reached real code: twenty-six
  lines of per-iteration `List<Attribute>` copies became `simse_addressOf` places.
  Verified: `bun tools/iterate.js --full` - **136/136** and both fixed points.

- **The fresh-handle twin ABI: `createUser` builds where it lives.** The EA plan's Step 5,
  the last and largest. A `&T`-returning free function whose every return is
  `&Ctor(...)` (`freshHandleEligible` - free, bodied, non-generic, lambda-free, the
  payload a plain class with no `unInit`) is emitted twice: the authored `Ref<T> f(...)`
  keeps its `makeRef` for the calls that keep the handle, and a value twin
  `void f_v(T* _sm_out, ...)` (`emitFreshTwin`) stores every construction into the
  caller's storage - `IlEmit`'s twin branches spell the aliased `&T` slot's non-declaration,
  the one store, and the plain return. The choice is the promotion's
  (`ilPromoteFind`'s fresh-call arm): a `&T` slot written once by a call to a fresh name
  whose handle never escapes is retargeted through a method clone named `f_v`, and the
  sret call arm spells `f_v(&_sm_stkN, args)`. `--no-escape` emits no twins at all.
  `stress/escape-twin` pins both spellings of one function in one program: stack storage
  and a raw pointer on the non-escaping path, one `makeRef` in the program at the stored
  call. Step 6 needed nothing: every verify shape it named already promotes (the sret ABI
  writes caller storage, a handle passed to a builder converts against the parameter's own
  type before the call, and every sret-eligible name has a body so the retention fixpoint
  always votes on its parameters), and both proposed seeds are unsound - sret constrains
  only the result channel. The plan records this. The compiler's own `jsonField` and
  `linEmptyUseDefs` run through their twins in the self-transpile. Verified:
  `bun tools/iterate.js --full` - **137/137** and both fixed points; the published
  bootstrap refreshed.

- **Callable-by-value parameters prove borrow-clean, and the two bugs that hid behind
  them.** The EA plan's first cleanup. A call to a callable parameter of the enclosing
  declaration is the caller's own function value invoked, and a signature whose every
  parameter is a value (`bpCallableParams`) cannot name a place through which to write -
  so `repeat`'s `body(i)` and `forEach`'s `f(x)` prove, their callers borrow through them
  (`escape-callable`'s `walk` borrowed its whole `List<Str>` at every call before), and a
  user combinator proves the same way. A `(*T) -> Unit` or `&T`-parameter signature stays
  opaque, and a parameter captured by a lambda is still never borrowed, so the consumer
  side keeps its guard. The new case walked into two pre-existing bugs, both fixed with
  it: a zero-name block (`repeat(n) { out = ... }`, the argument ignored) was typed as a
  zero-parameter lambda whose closure operator spelled `Func<void()>` and converted to
  nothing the callee accepts - the block now takes the callable's whole contract, every
  argument an unnamed `_sm_arg`; and a call through a callable *value* resolved same-named
  declarations in the emitter - a parameter named `step` matched `Range.step` and the
  receiver lane took the argument's address as that declaration's `self` - the value's own
  signature is the conversion truth now (`optres.kt`'s header gained the pointer at
  `bpCallTrusted`'s twin table the same week, so the next surface accessor does not
  silently un-borrow every caller). Verified: `bun tools/iterate.js --full` - **138/138**
  and both fixed points; the bootstrap refreshed.

- **An unresolved call over value-taking overloads spells the borrowed value.** The
  `initByValue`-targeted deref generalized: a call no single Simse target answers, where
  every same-arity declaration's parameter at the argument's position is a value
  (`ilOverloadsAllTakeValue`, read through `functionsByName`), spells an auto-borrowed
  name as the explicit deref - the value the C++ overload set resolves against, never the
  pointer a template parameter would otherwise deduce `T` from. A position where any
  overload takes a pointer or a handle (`parseModule(Span, *Str)`'s shape) keeps the raw
  spelling, a name no declaration records keeps it too, and the union arm constructor
  stays spelled by name (its arms are compiler-generated, all-value). Verified:
  `bun tools/iterate.js --full` - **138/138** and both fixed points; the union arms remain
  the corpus's pin for the rule.

- **The mutates relaxation proves only on a receiver the body built (a soundness fix).**
  The borrow fixpoint's `mutates` arm (`bpPureWalk`) trusted a receiver-mutating callee
  unconditionally - the comment said "on a fresh local", the code never checked - while the
  rewrite walk (`BpFacts.walk`) always applied the fresh-receiver test. The gap was a real
  miscompile: `f(p: *List<Str>) { p.append(x) }` proved borrow-clean by name, a caller `g`
  borrowed its by-value `q` on the strength of that proof, and `f`'s append reached the
  caller of `g` through the borrowed pointer (a probe printed the caller's list size as 2
  where the by-value boundary owes 1). The fixpoint arm now runs the same test
  (`bpFreshReceiver`): a fresh local or a place chain rooted at one is obligation-free,
  anything else - a parameter, `this`, an alias, a static - is the body's own write and
  refuses the proof. `stress/borrow-mutates-param` pins both halves: the miscompile shape
  (`g` keeps its copy, `mine` stays 1) and the positive control (`keep`'s append on a
  body-built local still borrows its list). The blast radius on the compiler's own build
  is four declarations - `Sections.appendText/appendLine/appendTo` (their `target` derives
  from `this` through a deref, which the coarse `fresh` set cannot see even though the
  rewrite walk's narrowed-provenance rule correctly allowed it) - and their `Str`
  parameters went back to by-value until the write-signature work models the receiver
  position. Verified: `bun tools/iterate.js --full` - **143/143** and both fixed points;
  the published bootstrap refreshed (the compiler's own emission moved).

- **The receiver-only mutators carry the `mutates` mark, and `sort`'s `borrow` was a
  miscompile.** A second probe of the same shape as the receiver-check fix, this one in
  the author's marks: `List.sort` was `borrow`-marked - "read-only receiver and
  parameters" - while `simse_list_sort` runs `std::sort(self.begin(), self.end(), ...)`
  in place. A body calling `xs.sort(cmp)` on its own parameter proved clean on that
  promise, the parameter borrowed, and the reorder reached the caller's list through the
  by-value boundary (`stress/borrow-mutates-sort`: `mine[0]` printed the reordered
  element, `ccc` where the boundary owes `a`). The mark is `mutates` now - the honest
  shape, the receiver written and nothing else - and the same mark landed on every
  unmarked receiver-only mutator the scan found: `Dictionary.insert/remove/clear`,
  `List.removeAt/removeRange`, `Str.initByValue`. On the compiler's own build `insert`
  stops blocking 288 bodies and the `strings` corpus case's count loop promotes to
  places (`word` binds `Str*`, no per-iteration copy); `minui-layout`'s `newFrame`
  borrows its `Size`. Verified: `bun tools/iterate.js --full` - **144/144** and both
  fixed points; two emission goldens refreshed additively; the published bootstrap
  refreshed.

- **The write-signature fixpoint: a name whose writes reach known parameter positions
  carries them, and callers that built the written storage still prove.** The borrow
  pass's boolean - clean or refused - is now two tables: the clean names (`reads`, as
  before) and a *signature* table, name -> the 0-based parameter positions its writes
  can reach (a method's receiver at 0, the author's `mutates` marks seeded in and
  normalized to the same indexing). A body's writes attribute through one classifier
  (`bpClassifyPlace`) both walks share: a write through a field/index/deref chain
  attributes to the position its root reaches - a parameter or the receiver - a local
  the body built costs nothing, and anything else (a static, an alias of many places)
  still refuses. A call is one precomputed event with every slot the callee could write
  classified, and the round consults the callee's signature: a fresh argument at a
  written position imposes nothing, a parameter's position propagates into the caller's
  own signature, and an unattributable slot refuses. The rewrite consults the same table
  (`slotsSafe`), so `Sections.appendText` - whose `target` derives from `this` through a
  deref - writes position 0 and borrows its `text` again (the precision the receiver-check
  fix cost), and the parser's `*At` builders, `xmlAddChild` (writes parameter 0), and
  `Cursor`-style receiver writers carry {0} for their callers. `stress/escape-signature`
  pins all three shapes: the {0} carrier whose own rewrite is refused, the fresh-argument
  caller that borrows the rest, and the parameter-at-the-written-position caller that
  stays by-value. On the compiler's own build: 141 borrowed declarations (26 fewer than
  the marks-era baseline - the builder family below), 275 signature-carrying names, and
  346 fewer dirty names (669 from 1015).
  Two soundness rules the design earned. (1) *Only an author's mark promises a result's
  provenance*: the fixpoint proves a name writes nothing, which says nothing about what
  its result aliases - a proved-clean `getSourceGens` hands back a static's storage, and
  a local initialized from it laundered the static into "fresh" (`bpResultTrusted` is the
  marked set; an unmarked callee's result is unattributable). `Array.toList` and
  `List.toArray` carry `borrow` marks for exactly this promise now - read-only, result
  built from the arguments - which is what recovers the `xmlAddChild` shape. (2) *The
  span hoist refuses a root whose index reads sit under a `*` or `&`* (`semaSpanPlace
  Context`): the rewrite turns `c[i]` into `spanOf(c).ptr[i]`, a chain rooted at a call
  is not a place the IL can address, and the deref materialized a *copy* - a latent
  hoist bug the signature unlock exposed as a live miscompile (`tgSuite`'s module drop
  wrote the copy, so a `--tests` build emitted two `main`s; `stress/for-promote`'s golden
  had pinned the broken spelling as expected output, and now pins the restored
  `simse_addressOf(items[i])`). Three probes of the by-value boundary stay sound through
  the whole change: the mutates chain, `sort`'s mark, and a typed alias handed back by a
  trusted call (`var v = leak(q); v.append(...)` mutated the caller's list before).
  The LTO-only divergence this entry feared turned out not to reproduce at that HEAD:
  building the committed compiler with `/GL`, and compiling the published bootstrap with
  `/GL` and asking it to self-transpile, both reproduce the file byte for byte (the
  span-hoist place fix in the same commit had closed the `/GL`-visible path too; checked
  again when the provenance fixpoint below landed - corpus, self-build and bootstrap
  directions, all byte-identical). Verified: `bun tools/iterate.js
  --full` - **145/145** and both fixed points; two emission goldens refreshed (one of
  them un-pinning the hoist bug); the published bootstrap refreshed.

- **The result-provenance fixpoint: a proved-clean callee's result stops needing an
  author's mark, and the builder-family borrows land.** The write fixpoint proves a name
  writes nothing observable; it says nothing about what the result *aliases*, which is
  why `bpClassifyPlace` refused every unmarked callee's result (`bpResultTrusted` was the
  marks-only set) and a body like `var attrs = this.posAttrs(...)` followed by a write
  through `attrs` was refused whole. The new fixpoint (`bpInferResults`) re-walks the
  proved-clean declarations' bodies each round and classifies every return with the same
  classifier: a body whose returns all classify to storage it built earns `fresh`, one
  whose returns reach exactly one parameter position (the receiver at 0) earns that
  position, anything else - a file-level `var` (`leakPool`), an unattributable callee's
  result, a lambda value - earns no entry at all. The classifier consults the table
  wherever the mark set misses, joining the entry's positions at the call site (the
  receiver at 0, the arguments after - `slotsSafe`'s indexing). The two fixpoints
  alternate to a joint fixed point: each round seeds the provenance table, re-collects
  the write facts against it (the classification inside `bpPureWalk` consults the table),
  and re-runs the write fixpoint from the marks; entries only widen or drop and drops
  cannot un-drop, so the alternation settles, with a conservative reset (empty table,
  the pass's prior behavior) as the never-taken cap. On the compiler's own build: **570
  provenance entries, 752 trusted names (from 719), 308 signatures (from 275), and 163
  borrowed declarations (from 141)** - the parser's builder family
  (`interpTemplateNode`, `namedTypeNode`, ...) borrows its `Str`/`SourcePos`/`AstXmlNode`
  parameters where it copied them before. The self-transpile pays for the re-walks:
  ~3.14 s to ~3.41 s on the release build. `stress/borrow-provenance` pins the three
  shapes with an emission golden: the receiver-derived view unlocks `restock`'s `label`
  (`Str*`), the fresh builder unlocks `tally`'s, and the static-laundering `leakPool`
  leaves `stain`'s by value - the soundness rule unchanged (*only a proved-clean name
  earns an entry; an author's mark stays the word for the body-less*). Verified:
  `bun tools/iterate.js --full` - **147/147** and both fixed points; the published
  bootstrap refreshed.

- **`iteratedType` reads through a deref, closing a transpile-clean miscompile.** A
  member call on an explicit deref as a `for`'s iterated expression
  (`for (word in (*text).split(","))`) reached `iteratedType`, which had no deref arm:
  the inference answered no type, `spanForAt` and the not-iterable diagnostic both
  silently skipped, and the emitter fell to its member fallback - `List.iterValues()`
  and `machine.advance()` as C++ member calls that cannot compile. The fix is the arm
  (deref/ref delegate to `exprType`, the pointee rule); the emitted loop is the span's
  own machine like any other container `for`. `stress/for-deref-receiver` pins it (the
  case's C++ fails to compile on the compiler before the fix). Found while spelling the
  provenance classifier's split loop (`for (part in (*provenance).split(","))` hit it
  in the compiler's own sources). Same commit.

- **The span binding: a storage-stable loop's span is bound once in the preheader, and
  the pointer-root store loop joins.** The span hoist's declaration-free rewrite bet on
  LICM - `spanOf(c)` planted at every `c[i]`, the optimizer expected to hoist the
  derivation - and `tools/_spanprobe/` (the blur kernel A/B'd in raw C++, five
  spellings) measured the bet losing three ways: MSVC hoists neither the per-access
  `set(&temp)` shape (-7% when the store's span is bound by hand), nor even one
  per-iteration derivation (today's name-root read shape, ~30% over a bound span), and
  with both paths bound the masked loads reach the flat-pointer row's speed - the mask
  was never the vectorizer's blocker, the recalculated internal span was
  (`SmString::operator[]` -> `raw()`, the inline-or-heap branch, per access). The
  binding is `hoistSpanAt`'s new emission: `var _sm_span<n> = <conversion>(root)`
  inserted before the `while` (the for-walk's container insert and `shift`
  bookkeeping - *not* the v2 body-prepend that miscompiled gzip; that history and the
  v3 lessons, role names and `spanDirect`, carry over), every `root[i]` in the
  condition and body through the slot. Name roots bind under the existing
  storage-stability proof unchanged. Pointer roots - `dst[i] = v` over a `*Str`
  parameter, the scan-kernel store - bind only when the whole loop is **immobile**:
  no call to a growing name on any receiver, no write through a deref
  (`semaSpanImmobile`); a refused pointer root keeps the per-access rewrite exactly as
  before. The growing names are the new `"grows"` author's mark (`@SmGen(...,
  "mutates", "grows")`) on the ten RTL mutators that can move a buffer (the append
  family, `reserve`, `resize`, `setBytes`, `initByValue` - not the buffer-preserving
  `removeAt`/`sort`), closed transitively over the bodies (`bpInferGrows`: a body
  calling a growing name grows) - the fact the write-signature table cannot express,
  since `mutates` says what is written, not whether the write moves it. Measured,
  old vs new compiler binaries interleaved: the blur row 152/164 -> 147/151 ms (its
  loads are helper-call-spelled, so only the store binds - the port's byteAt shape,
  which stays as written); an index-spelled read scan (4M built, 8 passes) 27/29 ->
  18/19.5 ms, **1.5x**; the compiler's own build binds throughout (the bootstrap
  refreshed). The corpus's emission goldens moved additively (one binding per hoisted
  loop; `minui-layout` additionally dropped the never-referenced `Range` family dead
  declarations - verified compiled and identical output). `stress/span-binding` pins
  the four shapes: the pointer-root store and the name-root read bind, the growing
  call on another container and the member-write through the pointer keep the
  per-access spelling. Verified: `bun tools/iterate.js --full` - **148/148** and both
  fixed points; the published bootstrap refreshed.

- **The math module and the math folds: `sin(0.0)` is `0.0`, and `x / 2.0` is
  `x * 0.5`.** `modules/math` (`--module modules/math`, `import math`) is the standard
  math library over `Float64` and `Float32` - twenty-one double and six float wrappers
  over `<cmath>` in `_res.md`'s `libm` section, each declared `data` (pure, read-only)
  so the borrow and purity machinery see them. `src/parser/FoldMath.kt` folds ahead of
  sema, the `ConstParams` whole-program shape: the **exact identities** only (the
  zero-preserving functions, `cos`/`cosh`/`exp` at zero, the logarithms at one,
  `sqrt`, `pow`'s C99 rules, `atan2(0, 1)`, `abs` dropping a literal's sign) - never
  an evaluated approximation, so a folded program is bit-identical to the unfolded
  one; and the **power-of-two division peephole** (`x / 2.0` -> `x * 0.5`,
  `x / 0.25` -> `x * 4.0`), bit-exact for every input because scaling a binary float
  by a power of two is exact both ways and the reciprocal's decimal spelling
  round-trips. The gate declines on any doubt: a name folds only when every
  declaration of it in the compiled set is the module's own body-less `@SmGen`
  wrapper with the matching symbol (a program's own `sin` is left alone). Two edges
  found on the way: `GeneratorArgs` carries the arguments *after* the generator name
  (the symbol sits at index 1 for `res`), and a same-name cross-package overload pair
  does not emit today (`findFunction` picks one) - a pre-existing emitter edge the
  gate stays sound through. The walk earned its own lesson, recorded in the spec: the
  fold signal must be a **fresh state per child**, not a shared one-way latch - the
  latch silently discarded every fold but the first declaration's. Measured honestly:
  the peephole is ~3% (noise) on this machine because MSVC lowers power-of-two literal
  float division itself (`fdiv=1 fmul=16` in both binaries by disassembly); it holds
  at `/Od` and on backends that decline it, and composes with the fold pipeline.
  `stress/fold-math` pins the folded literals in an emission golden, the unfolded
  `sin(0.75)` reaching libm at run time, and both reciprocal families. Verified:
  `bun tools/iterate.js --full` - **149/149** and both fixed points; the published
  bootstrap refreshed.

- **The expression-reuse pass works over linear regions, not basic blocks.**
  `ReuseExprs.kt`'s value-numbering tables used to stop at every label and
  branch; they now stop only where an occurrence's dominance actually ends. A
  conditional branch keeps them (it reads a condition and modifies nothing); a
  label keeps the entries recorded at or before its *earliest* jump
  (`ilReuseLabelFacts`) - every path to the label ran those - and a back edge
  (a loop) empties them, because the region runs again over slots the body has
  written. A callee the purity table proves writes nothing no longer splits the
  element-address classes (`ilReusePureCall`, the same trust `ReusePure`'s
  folds rest on): the arm's `&(*base)[i]` keeps the body's twin computed before
  a `spanOfStr`. The boundary is the `when` arm - entered after an earlier
  arm's test failed, so the join skips the earlier arm and the filter drops its
  entries; an undominated arm keeps its own computation rather than read a slot
  the surviving path never wrote. On the compiler's own tree: **539 address
  computations and 853 statements removed** (273 lines of the amalgamation) -
  the attribute-scan loop's three `&e->attributes` per iteration became one
  (the shape `AGENTS.md` names as the compiler's profile), and the IL
  extractor's dominated chains (`&op->operands` per test) collapsed into their
  first occurrence. The self-transpile A/B measured ~1%, inside noise: the win
  is the shape, and it holds wherever such loops run hot. `stress/reuse-region`
  pins both sides in one emission golden - the loop's merge (three reads of
  `n.attributes` per iteration keep the loop-top's one) and the `when` arm's
  refusal; `stress/minui-layout`'s golden moved with the merge (its per-arm
  node chains). Verified: `bun tools/iterate.js --full` - **150/150** and both
  fixed points; the published bootstrap refreshed.

- **The compiler's own emission is fully typed: zero `auto` declarations.** Measured
  first (the house rule): the amalgamation carried 42 `auto` slots, every one of them
  in *function* bodies - none in a closure's `_invoke` and none in a machine's
  `advance`, which settles the plan's premise: the optimization passes already run on
  lambda and machine bodies, and the type-gated refusals there had no live case in the
  compiler's own tree. The 42 fell to three causes, each closed by a one-rule fix in
  the type pass: **`*Unit` is spellable** (27 of them - `RawPtr` fields and FFI
  natives; a pointer to void is a value and `Emitter.type` already spells the C++
  `RawPtr` alias, so `spellable` was refusing a type the emitter can write; bare
  `Unit` stays unspellable), **a member read walks the receiver's `typealias`s**
  (`resolveTypeAliases`, the walk the destructuring bind already made - 9 of them,
  `StrView`'s extensions reading `this.len`), and **a call through a callable
  field** of a data class answers the callable's return type (`classMemberReturn`,
  the rule `callableReturn` applies to a value - 1, `LinOptPass.run`). The RawPtr
  typing exposed one rule the lowering had never needed: a raw pointer has no
  pointee *value*, so `binaryOperand` refuses the read-through it applies to a
  counted reference's operands - two `RawPtr`s compare as the pointers they are
  (`stress/raw-ptr-handle` caught it at compile time, and now carries an emission
  golden). The spec's old three-gaps paragraph is rewritten: two of its gaps died
  earlier (prelude methods are facts; `spanOf` is a plain native), the third is the
  callable-local case the lambda-parameter work owns. Verified:
  `bun tools/iterate.js --full` shape - **150/150**, both fixed points, the
  published bootstrap refreshed; the `auto` count is the headline (42 -> 0).

- **A lambda's parameters, proved by its own body.** `sema/LambdaInfer.kt` closes the
  last typing gap for closures: a parameter with neither an annotation nor an expected
  callable type (`val w = (n) -> width(n)`) is now inferred from the body's uses, by
  constraint fixpoint inside `IlExtractor.lambdaOf` (iterated with the lambda's own
  type pass, so one parameter's proof is another site's argument type). Four sites,
  each a proof rather than a guess because a Simse closure is *monomorphic* - it
  cannot stand for a polymorphic function: *pass-through* (argument `j` of a plain
  call, every arity-matching non-extension declaration agreeing on that parameter's
  type), *a member call's receiver* (`p.m(args)` where every member declaration that
  takes those arguments agrees on its receiver, type parameters bound from the
  argument types this round knows), *a member call's argument* (the same call, the
  known receiver picking the method: `xs.contains(seed)` proves `seed: Int` from
  `xs: List<Int>`), and *a field selector* (`p.f` where exactly one non-generic data
  class owns an `f`). `this:`-parameter native extensions join the candidate sets -
  their declarations carry the signatures. A candidate the callee spells as a borrow
  becomes the closure's by-value `T` (`width`'s borrowed `*Str` proves `n: Str`; the
  body's own call borrows the closure's storage) - the shape a literal argument at the
  closure's call converts to. A disagreement withdraws and permanently kills a
  parameter: the body's sites join to an answer or to the emitter's existing
  diagnostic, never to a prefix of themselves. `stress/lambda-infer` pins the
  provable shapes in an emission golden (`Str n`, `ns1_Point p`, `Int seed` - no
  `auto`, no diagnostic); `stress/lambda-infer-refuse` pins `s.size()` staying
  ambiguous (`Str`, `List`, `Span`, `Dictionary` all own it). Found on the way and
  left as a pre-existing edge: an expression-bodied lambda over a `Unit`-typed call
  materializes the call's `void` result (`void _sm_expr1 = simse_list_append(...);
  ();`) - reachable with annotated parameters long before this change. Verified:
  `bun tools/stress.js` **152/152**, the two-way bootstrap fixed point, the published
  bootstrap refreshed.

- **A plain call to a `this:` native resolves, spells, and types.** `count(ys)`,
  `append(xs, 3)`, `contains(xs, 3)` - a plain call whose first argument is the
  extension's receiver, the spelling the emitted C++ names - previously fell through
  every stage: the IL's `callTarget` counted the extension's arity without its `this`
  parameter (never a match), the emitter's unresolved fallback spelled the first
  same-name overload it found, and the type pass skipped extension facts outright.
  Three ports of one rule, checker-side already (`semaPlainCallReturn`, 283ca9c):
  `callTarget` counts the `this` parameter as the call's first argument
  (`plainExtOffset`) and *requires* that argument to unify with the receiver it names -
  a lone candidate no less than an ambiguous field (`count(xs)` on a `List` is
  `Array`'s, and refuses); `IlMethod` carries the native's own symbol beside the name
  (the emitter's native table is keyed by name alone, and `append` on `Str` and on
  `List` must not spell the last one registered - the `IlMethod.symbol` key keeps the
  two entries distinct), with `ilCallNode` spelling it unqualified (a symbol is
  global; the package qualification is for names); and `functionReturn` answers from
  the extension facts when no plain function of the name does, binding the receiver
  from the first argument through `semBindCallArgs`. One latent mis-spelling this
  corrects: the math module's `sin(0.75)` used to spell the Float32 wrapper
  (`simse_math_sinf`, the last `sin` registered) - harmless for the values the golden
  printed, wrong for the overload the argument names; `stress/fold-math`'s golden
  moves with it. `stress/plain-ext-call` pins the shape: both calls resolved, spelled
  to the receiver's declaration, and the inferred `val` typed (`Bool present`, no
  `auto`). Verified: `bun tools/stress.js` **153/153**, the two-way bootstrap fixed
  point, the published bootstrap refreshed.

- **A rewritten machine method's optimization runs to a fixed point.** `emitMachine`'s
  post-rewrite round over `advance` (`IlMachine.kt`) used to run `linOptimizeBody` +
  `linSimplifyBody` once; it now loops until neither moves - the interplay
  `linFinishForEmission` runs over an authored body (the optimizer's rounds expose
  jumps and stores the simplifier folds; a folded jump frees a label whose stores the
  next round reads). Measured: **no machine body in the compiler's tree or the corpus
  moves** - every rewritten `advance` converges in the first round (the optimizer
  iterates internally), so this is the guarantee made structural, not a win claimed
  today. Verified: `bun tools/stress.js` **153/153**, the two-way bootstrap fixed
  point, the published bootstrap refreshed (the amalgamation moves only for the loop's
  own source in `emitMachine`).

- **The typing frontier of lambdas and yieldables: the yield rewrite sees into blocks, a
  lambda's contract is checked, and a generic alias substitutes.** Three linked fixes, each
  found by probing the shapes the status doc named as the remaining weak spots. **The
  yield rewrite was blind to blocks**: `Yield.kt`'s walks read `xmlChildren(stmt, Body)` -
  which answers the container *node*, not the statements under it (the parser's
  `container` names them `Stmt`) - so the only blocks that survive the lowering (a local
  the hoisting cannot move: an `initByValue` construction, a lambda) had their statements
  invisible to field collection, mangled into the method body as an empty statement
  (`unsupported: statement`, the shape that hid the real cause), and their suspend points
  never expanded - the dispatcher jumped to a label nothing defined. `yldContainerStmts`
  is the one reader now (`collectLocals`, the `StmtBlock` arm; `linHasYield` - which also
  hardened the `suspend`-with-yield refusal - is deleted with the task's syntax refusal in
  the 2026-12-29 remainder slice), and `yldExpandSuspend` recurses into a block,
  expanding the suspension where it stands: legal C++, because the rewrite has made every
  user local a field by then, so the block declares only bare slots. A lambda local in a
  yielding body is the one honest refusal left (a closure class is not a type the machine's
  field can name), and it is the same positioned report wherever the lambda is declared -
  `stress/yield-block` pins the construction crossing a yield (emission golden, no
  `auto`), `stress/diagnostic-yield-lambda` the refusal that used to die as
  `unsupported: statement`. **A lambda's contract is checked where it is read**
  (`lambdaOf`): the annotations the lambda carries and its body's proved answer
  (`lambdaReturnOf`) must agree with the callable position's parameter and return types,
  and the disagreement travels on the closure (`IlClosure.error`) to `closureFail` - the
  compiler's report at the lambda, where a C++ conversion error used to surface at the call
  (`Func<Int(Int)>` against `Func<Str(Int)>`, C2664/C2440). A `Unit` on either side is the
  supported drop-the-value shape and is not compared. **A generic `typealias` now
  substitutes**: `semResolveTypeAlias` binds the alias's own type parameters from the
  arguments a use carries and substitutes them into the target (`Row<Int>`,
  `Row<T> = List<T>`, answers `List<Int>`; `Handler<Str>` answers `(Str) -> Unit`), and the
  six walkers that each carried a plain-name copy of the walk - a member call's receiver,
  the destructuring bind, a view parameter, an indirect call, the emitter's receiver
  match, the extractor's expected callable - share it. Member-call resolution unifies
  *both* sides through their chains (the receiver and the declaration's pattern), the
  asymmetry that first broke `borrow-prelude`: resolving only the receiver made
  `StrView.startsWith` stop matching a resolved `Span<Char>` receiver, and the un-promoted
  argument spelled a C++ the golden caught. `stress/type-alias-generic` pins the callable
  chain, the nested container alias and the call through an aliased value (emission
  golden, no `auto`), `stress/diagnostic-lambda-contract` and `-param` the two refusal
  sides. Measured on the compiler's own tree: the amalgamation keeps **zero `auto`
  declarations**. Verified: `bun tools/iterate.js --full` - **158/158** and both fixed
  points; the published bootstrap refreshed.

- **A lambda in a yielding body is a machine field, and its class is defined on the fly.**
  The last typing boundary of the yieldable: a lambda declared anywhere in a yielding body
  used to be refused (`the local 'f' has no type to make a field of`) because the closure
  class did not exist as a named type while the body was still an AST. `yldStampClosures`
  now names every lambda's class before the rewrite (`<machineClass>_closure<n>`, the
  `SmClosure` attribute; a lambda-initializer declaration takes the class as its type), so
  the field spells it and `lambdaOf` minting no symbol of its own keeps extraction and
  emission on one name - the stamp is the authority. The class is defined **right before
  the machine struct that holds the closure by value**: the machine is emitted in the
  `prototypes` section, which renders before `closures`, so `emitMachine` extracts the
  advance body once to learn the closures it constructs (a dry `ilExtractUnit` - fresh unit
  and counter per call, no shared state) and writes each class - forward declaration,
  invoke declaration, struct - inline, marking it emitted; the later `emitClosureClasses`
  writes only the invoke definitions. The found-by-the-way emitter rule that made this one
  line instead of ten: `Emitter.typeName` consults the unit's closure table, so *any*
  spelling of a closure class goes through one place. The capture is the machine's own
  storage: the lambda's free names resolve against the machine's fields (`selfDecl`, the
  fallback `hasVar` never had), the construction reads each one off the instance
  (`this.<name>`, the shape `exprAt`'s lambda mask preserves for the closure's own frame),
  and a call through the field (`f(i)`, a member call once `f` is a field) is materialized
  into a typed slot and spelled as the free invoke with the field read as its first
  argument - the extractor routes it flat, where a `Method` call would have spelled
  `self->f(args)` and a closure struct has no `operator()` to call. A generic machine's
  closure is a template over the machine's own parameters (`ilMachineMethod` threads
  `fnTemplateParams` into the body's `typeParams`), and the field spells `..._closure1<T>`
  from the table. OneSimse-node lesson the stamping pass paid for: a `for (*stmt in stmts)`
  loop variable is a *copy* - attribute writes through a `xmlChildPtr` reach the shared
  child array, an `xmlAddChild` on the loop variable detaches - so the pass rebuilds the
  declarations and blocks it changes and writes the list back, the optimizer's own
  convention. `stress/yield-lambda` pins the three shapes (before the loop, inside the loop
  with a capture, a generic machine) in an emission golden - zero `auto` - and replaces the
  refusal case the change retires. Verified: `bun tools/iterate.js --full` - **158/158**
  and both fixed points; the published bootstrap refreshed.

- **The promotion trace no longer lies: each loop is walked once, in the scope that
  declares its locals.** `promoteForLoops` used to descend into every `Body`/`Then`/
  `Else` child of every statement, so every nested loop was walked a second time by the
  function-level pass - *after* `analyzeStmt` had already promoted it while its scope was
  up and then popped that scope. The second walk could never bind anything the first had
  refused (the same structural gates re-run), but it re-asked every question with the
  roots' types gone: on the self-transpile, 168 of the 168 `hoistSpan ... type unknown`
  refusals and 102 of the 159 `template, receiver or static` ones (roots `_sm_spanN`, the
  slots of loops the first pass had already *bound and rewritten*) were phantoms - echoes
  that buried the real reasons (`storage not stable`, `no span view`) under noise a
  measurement could not see through. The recursion now covers the one statement list the
  analysis walk does not promote itself - a bare `StmtBlock`'s body, where the parser's
  `&&`/`||` desugar lives - and nothing else; the `if`/`while` arms and lambda bodies
  keep their own in-scope passes (`SemaAnalyze.kt`). Measured after: `type unknown` is 35
  real refusals (every one a root the type pass genuinely cannot name yet - the
  lambda-parameter and untyped-local shapes the typed-IL work owns), `template` is 57
  real `this` roots. Emission is byte-identical on unchanged trees - every
  `expected.cpp.out` golden passed untouched - because every decision the first pass
  made, it still makes alone. Verified: `bun tools/iterate.js --full` - **158/158** and
  both fixed points; the published bootstrap refreshed.

- **Every span-hoist refusal now names the gate that actually failed: `type unknown` is
  zero.** The 35 refusals the truthful walk left were two shapes of one hole: the root
  collector gathers indexed names from the loop's *whole body*, and a root that is a
  `val`/`var` of the body itself (`while (more) { var defCount = ...; defCount[i]++ }`)
  is per-iteration storage - unhoistable, but the stability walker only counted
  *assignments* as rebinds, so these roots fell through to the type question, which
  answers nothing (the checking pass runs after the body's scope popped - the name is a
  body-local). Two one-rule fixes: the syntactic gates (stability, place-context) run
  before the type question in `hoistSpanAt` - the reason printed is the first gate that
  genuinely fails, and neither proof needs a type - and `bpSpanWalk` counts a `StmtVarDecl`
  of the root inside the loop as the rebind it is (a fresh binding every iteration; the
  collected name refers to that inner declaration, so the fact holds wherever an outer
  one exists). The for-walk's span-stability gate shares the walker and gains the same
  truth. Measured on the self-transpile: `type unknown` 35 -> **0** (168 before the walk
  was fixed); every remaining refusal is structural (`storage not stable` 190, `template/
  receiver/static` 57, `pointer root not immobile` 46, `index under a deref` 19,
  `no span view` 14). Emission byte-identical - a root the new rule refuses was never
  bindable, the gates only reordered. Verified: `bun tools/iterate.js --full` - **158/158**
  and both fixed points; the published bootstrap refreshed.

- **The null placeholder is typed by its position, and the C++ never notices.** The
  largest measured residue of the typed-IL inventory (320 of the 342 `?` slots in the
  self-transpile's linear form) was the `SetVar_Null` materialization - `null` untyped on
  purpose because "the destination decides". The destination still decides the *spelling*;
  what the position now also names is the slot's *type*, three rules in: a null compared
  against a typed operand takes the other side's (`ui.window != null` reads over two
  `RawPtr` slots, 260 of the 320), a null argument against a nullable parameter takes the
  parameter's (`Ui(null, ...)` is `RawPtr` slots, 33), and `binaryOperand` never reads a
  null through - a typed `*Str` null has no pointee value, the one operand the handle
  rule refuses on principle (the `RawPtr` row generalized). The emission bridge:
  `ilFolded` folds a typed temp whose single definition is `SetVar_Null`, exactly as it
  always folded the untyped one - `null`'s C++ is spelled at its use by the consumer, so
  a declaration would only add a name nothing needed. That made a folded declare possible
  *inside* the hoisted run, which exposed a latent assumption in `ilDeclGroups`: a
  declaration run broke at a folded slot; it now skips it (a folded declare prints
  nothing, joins no group, breaks none), and the group lines land on the declarations
  that are storage - the accounting the first cut got wrong (the http case's undeclared
  identifiers) by placing a type's line on a position that never prints. Measured after:
  `?` slots 342 -> **39** (the `SetField`/`Return` nulls and the function-name references
  below are what is left); emission byte-identical, every `expected.cpp.out` golden
  untouched. Verified: `bun tools/iterate.js --full` - **158/158** and both fixed points;
  the published bootstrap refreshed.

- **A null takes the type of the place it fills, field and return included.** The two
  positions the first null pass measured but did not cover: a field write
  (`ui.sheet = null` in `uiClose` - the member read's type is the place's, the same
  `exprType` the comparison rule reads) and a plain `return null` (the declared return
  type; a *lambda* body's null keeps its `?`, its return proved after extraction by
  `lambdaReturnOf`). Fifteen more slots typed; `?` residue 39 -> **24**, every one of
  them now a function *name* reference (`matchNoToken` as a `ScanFunc`, `foldGlobalRule`
  as a `FoldRule`) - the `GetStatic` static-fallback shape the typed-IL inventory names,
  which wants its own rule because typing it changes what the emitter prints. One
  numbering lesson on the way: the SetField arm must extract its receiver before its
  value - a slot's number is its creation order, and `expected.cpp.out` compares the
  numbering byte for byte (the first cut renumbered `partControls_closure1`'s frame; the
  corpus caught it at minui-layout). Verified: `bun tools/iterate.js --full` - **158/158**
  and both fixed points; the published bootstrap refreshed.

- **A function name passed as a callable is typed by the position, and a static name
  folds at its use.** The last measured `?` population (24 slots): a function *name* in
  a callable argument position (`markScan(*table, " ", matchSpaces)` with `scan:
  ScanFunc`, `rules.append(foldGlobalRule)`) - the `GetStatic` static-fallback the
  typed-IL inventory names, because the type rules cannot type the reference itself and
  the name holds no slot. `convertArgument` now gives it the parameter's callable type
  (the same source a lambda's contract takes; `ilCallableOf` resolves the alias). The
  corpus then said what the emission should be: `sort(names, compareLessThan)` is the
  golden, not a declared `Func<...>` temp - so `ilFolded`'s typed exception grew from
  "a null the position typed" to "a placeholder whose single definition *is* its
  spelling": `SetVar_Null` and `GetStatic`. That folds every single-use typed static,
  function reference or enum constant alike, and the 34 goldens that moved all moved
  the same way - `SmOptTypes _sm_base1; _sm_base1 = SmOptTypes::Value;
  isOfType(self, _sm_base1)` is `isOfType(self, SmOptTypes::Value)`, the construction
  argument `UiEventKind.None` inline, the declaration groups re-flowing around the
  dropped names (every diff line classified; no other shape). Measured after: `?`
  slots **4** (from 342 at the start of this series), the C++ shorter by a declared
  temp per inlined static. Verified: `bun tools/iterate.js --full` - **158/158** and
  both fixed points; the published bootstrap refreshed.

- **A lambda body's IL row states its proved return.** The 14 closure bodies whose
  signature printed `-> ?` on the self-transpile were not untyped: the closure *record*
  (`IlClosure.returnType`, what the emitter spells - `Bool ns1_sort_closure1_invoke`) has
  carried the proved type since the lambda work landed. The *body's* row was baked by
  `begin` - which runs the inner extraction - before `lambdaReturnOf` proved the answer,
  so the one record the dump prints said `?` for a return everything else knew.
  `lambdaOf` now rewrites the body's signature from the proved `retText` where it builds
  the closure's, so the IL and its dump say one thing. Dump-only: no emission moves.
  Measured: `-> ?` 14 -> **0**. Verified in the same green loop as the entry above
  (`bun tools/iterate.js --full` - **158/158** and both fixed points).

- **A callable local shadows its name's declarations, alias and all.** `stress/
  callable-table`'s first cut found it: `step(10)` with `step` a local of
  `(Int) -> Int` (through `typealias Step`) resolved the prelude `Range.step`
  extension and spelled the argument as its receiver - `step(simse_addressOf(10))`, a
  `Range*` where the local's `operator()` wanted an `Int`. The callable-value rule
  was already in the emitter (`CgCall`: "the value's own signature is the conversion
  truth"), but its kind test read `inferType`'s answer raw, and a local typed through
  an alias answers the alias's *name* - `TypeNamed`, not `TypeFunction` - so the rule
  never fired and `findFunction` won. One rule, two places: the kind test resolves the
  alias first (`semResolveTypeAlias`, the walk every other alias reader uses), and the
  extractor's target resolution skips the declaration for a bare-name call whose name
  is a callable local (`ilCalleeIsCallableLocal`) so the IL's method entry is the
  value's call too - a member call (`xs.step(2)`) still resolves its extension; the
  receiver is the callee there, not any same-named local (the first cut of that guard
  broke every `this.`-extension call in the prelude - `contains`' `indexOf` - until
  the member arm was exempted; the corpus caught it at cl.exe). `stress/callable-
  shadow` pins all three spellings: the aliased local, a callable *parameter* named
  `step`, and a second value called bare. Verified: `bun tools/iterate.js --full` -
  **158/158** (159 with the new case) and both fixed points; the published bootstrap
  refreshed.

- **The linear form is fully typed: the slot residue is zero.** The four slots the
  function-name series left were one shape - a function name standing where an *element*
  does - and the element has two spellings, both now rules: a construction's fill
  argument takes the constructed type's (`List<Step>(4, twice)` names `Step` through the
  one type argument; a native template's parameters are in no table the extractor reads,
  so the position itself declared nothing), and an index store's value takes the
  receiver's (`table[i] = plusOne`, the same `List<Step>` read as the receiver's type).
  Both fold at their use exactly as the untyped slots did - `stress/callable-table`,
  built for exactly this fix, passes its emission golden byte for byte while its three
  slots gain `Step`. Self-transpile: `?` slots 4 -> **0** (342 when the series began);
  the one *type* left unnamed is the `..*T` machine-pattern receiver of `modules/linq`'s
  `toList`/`forEach` (`self: *?`) - a vocabulary the IL does not have yet, not a rule
  away. Verified: `bun tools/iterate.js --full` - **160/160** and both fixed points; the
  published bootstrap refreshed.

- **A receiver can be spelled through a protocol: `fun Yieldable<*T>.toList<T>()`.** The
  machine receiver's `..*T` sigil says what the machine *is* structurally; the protocol
  names the *contract* (`protocol fun Yieldable<TStateMachine, TItem>
  TStateMachine.advance(): Bool`, the prelude) and the receiver's argument binds the
  element the pattern yields - the subject `TStateMachine` is the pattern's wildcard,
  spelled by no one, exactly as `..*T` spells it. The compiler normalizes the spelling
  to the machine pattern **in place** right after `collectGlobal` (the tree node becomes
  `..<element>`, its `Name` replaced by a `MachineProtocol` attribute), so every reader
  of `..T` - the extension match, the body's `this`, the emitter's template over the
  machine class - reads it unchanged, and the authored spelling is what the IL carries:
  `ilReceiverTypeText` names `Yieldable<*T>` where the bare pattern read `*?`. Proven
  equivalent before landing: `fun Yieldable<*Int>.drain()` and `fun ..*Int.drain()`
  transpile byte for byte identically, and an unknown name still refuses
  (`unknown type 'Bogus'` - the pass touches only names the program's protocols carry).
  Still a constraint, not an interface (`impl_specs/protocols.md`): no value, no boxing,
  no vtable - the `tryAdvance` single-method surface is stage 2. Verified:
  `bun tools/iterate.js --full` - **160/160** and both fixed points; the published
  bootstrap refreshed.

- **The tree's machine receivers are spelled through the protocol, and the `*?` receiver
  is gone.** `modules/linq`'s six operators (`select`, `where`, `take`, `skip`,
  `toList`, `forEach`) and the prelude's own two (`toValues`, `toPtrs`) declare their
  receivers as `fun Yieldable<*T>....` / `fun Yieldable<T>....` - the sigil `..*T` no
  longer appears in a receiver position anywhere in the compiler's own tree. The IL
  names what they mean: `ns13_toList (Yieldable<*T> self) -> List<T>` where the dump
  read `(*? self)`; self-transpile `*?` receivers 8 -> **0**. One emitter lesson paid
  for on the way: the frame slot's *node* must stay the pointer-over-pattern the
  emitter mints `_SmIter*` from - a synthetic `Yieldable<...>` type node reached
  `typeName` through a position-less spelling path and the failure fell back to the
  declaration (`unsupported type 'Yieldable'` at linq.kt:41); the *text* carries the
  name and the node keeps the mintable shape, and no spelling path meets a name it
  cannot resolve. Emission byte-identical - every linq-touching golden (the `linq` and
  `zip` cases among them) passed untouched - and `stress/yieldable-receiver` pins a
  protocol-receiver pipeline end to end with an emission golden, the baseline stage 2
  (`tryAdvance`, the one-method surface) moves from. Verified:
  `bun tools/iterate.js --full` - **161/161** and both fixed points; the published
  bootstrap refreshed.

- **`tryAdvance(slot)`: the machine's one-method surface, generated and callable.** The
  `Yieldable` protocol now names the shape the design discussion wanted - `protocol fun
  Yieldable<TStateMachine, TItem> TStateMachine.tryAdvance(current: *TItem): Bool` -
  step, and the element lands in the caller's slot; the callee hands it out, no
  `current` read. Every machine class gains the generated wrapper beside its step
  (`Bool tryAdvance(M* self, E* out) { if (!advance(self)) return false; *out =
  self->current; return true; }`, `IlMachine`), and the three surfaces that special-case
  the machine ABI (`advance` in the type pass, the emitter's inference, and the
  emitter's spelling) answer `tryAdvance` the same way. Two costs the shape forced,
  both fixed where they belong: `&slot` as an argument *bound a `Ref<>` temporary at the
  lowering* (`exprIsSimple` now counts `&simpleName` as simple - the box is one
  operation where the argument stands, and `for-promote`/`strings` dropped their
  `Ref<Str>` temps), and the extractor hands the *slot itself* to a `tryAdvance` call on
  a machine receiver, the address taken at the call's spelling exactly as the step's
  receiver is - `tryAdvance(self, &item)`, zero allocation per element where the first
  cut boxed one per step. `advance()`/`current` remain the ABI the parse-time `for`
  desugar reads (it cannot spell `TItem` before types exist) and `toPtrs`'s
  place-of-the-source-field yield. Verified: `bun tools/iterate.js --full` - **161/161**
  and both fixed points; the published bootstrap refreshed.

- **The authored pipeline surface is `tryAdvance`: linq's six operators and `toValues`
  step through the one-method contract.** `select`, `where`, `take`, `skip`, `toList`,
  `forEach` (`modules/linq`) and the prelude's `toValues` now spell their loops as
  `var item: *T; while (this.tryAdvance(&item))` - the element arrives in the caller's
  slot, no `current` field read, `advance()`/`current` gone from every authored body
  (they remain the parse-time `for` desugar's ABI - it cannot spell `TItem` before types
  exist - and `toPtrs`' place-of-the-source-field yield). The road to green taught three
  lessons worth their cost. **One:** the machine rewrite spells the loop slot `this.item`
  and the receiver `_sm_self`, so the extractor's `tryAdvance` rule matches the *place*
  both ways - a frame name's slot, or an untyped member read that folds at the use into
  `self->x` - and the call takes the address at the spelling (`&(self->x)`), because a
  *typed* field read declares a temp and the address lands on the copy. **Two:** the
  borrow machinery has no "address of a pointer-typed slot" spelling (`*x` reads
  through, `FieldAddr` borrows), which is why the address is taken at the call, the way
  the step's receiver always was. **Three:** the first cut's miscompile (the callee
  filled a copy; the body dereferenced the null field) crashed *the compiler itself* -
  its own sema runs `decl.Children.iterOf().where(...)` - and a broken compiler cannot
  rebuild the tree, so the fix landed through the published bootstrap twice over (stage
  from it, build, restore the conversion, build again). `stress/yieldable-receiver`'s
  golden carries the new emission - the `item` fields and the `tryAdvance(self, &x)`
  calls - as stage 3's baseline. Verified: `bun tools/iterate.js --full` - **161/161**
  and both fixed points; the published bootstrap refreshed.

- **A packed call's element type is the elements' own.** The language's list literal is a
  packed call - `listOf("a", "b")` hands two arguments to one list-valued parameter - and
  neither type rule bound its element parameter: the type pass pairs each argument with
  the parameter at its index and stops at the last one (`semBindCallArgs`), and the
  checker only ever considered exact-arity overloads (`semaPlainCallReturn`); both said so
  in their comments ("a trailing-pack match, whose element type the call site alone
  knows, answers empty"). So the literal's type was theirs to refuse, and everything that
  consumed one in the same statement went untyped: `auto` in the C++ - five for a `for`
  over a literal - and that loop did not compile at all, the step it emitted being no
  member of the machine's class the `auto` deduced (`'advance': is not a member of
  'Span_iterValues_yieldable<Str>'`). A name in between hid it (`val xs = listOf(...)`,
  then `for (x in xs)`), which is why the compiler's own tree - zero `auto` since October
  - never met it; the `for` template's out slot (the next entry) has to be declared, and
  turned the silent `auto` into a report. One rule in each: the arguments that reach
  *past* the last parameter are the elements of the list it takes, and their common type
  binds the list's element parameter (one argument short of the parameters is an empty
  pack; elements a pass cannot name, or that disagree, bind nothing and answer as
  before). The first cut treated the argument *at* the last parameter as an element too
  - `spanOf(xs)` is not a pack of one - and typed every span `Span<List<T>>`; the
  measurement caught it, not the corpus. `stress/packed-call` pins the shapes: a member
  call on a literal, an index into one, a `for` over a literal (promoted to the pointer
  wrap like a named list's), and a literal of literals. Verified:
  `bun tools/iterate.js --full` - **162/162** and both fixed points; the published
  bootstrap refreshed.

- **The `for` desugar steps through the contract's one method.** The template is
  `var _sm_for<n> = m.<wrap>(); var _sm_item<n>;
  while (_sm_for<n>.tryAdvance(&_sm_item<n>)) { val v = _sm_item<n>; ... }`: the machine,
  an out slot its step fills, and the loop variable bound off that slot - a `val`, scoped
  to the body, exactly what a read of the machine's `current` was. `advance()` and
  `current` are gone from every loop the compiler generates: the self-transpile carries
  750 machine steps, all `tryAdvance`, none `advance(&_sm_for`, none `.current`. They
  remain what the lowering builds (the machine's own step, with `tryAdvance` a wrapper
  over it) and what a program may call by hand (`stress/machines`), so folding one into
  the other is a change to a surface programs use - a decision, not a cleanup
  (`impl_specs/yield.md`, "One protocol"); `toPtrs` stays on them by choice, since its
  yield is the place of the *source's* field. **The slot is declared with neither a type
  nor an initializer**, because its type is the machine's element and no parse knows it:
  the checker and the type pass each give it one at the declaration (`forItemMachine`,
  `semaMachineElement`), the type pass annotating it like any inferred local. Its name
  is its own prefix and not `_sm_for`'s - the readers tell a machine from its name
  (`semaIsForTemplateName` answers for `_sm_for1_item` too, and `semaForTemplateId`
  reads `1` off it). **The readers**: one binding predicate for the walk and the `for`
  promotion (`semaForElementBinding`, which were two copies of the shape), `bpMachineStep`
  trusting `tryAdvance`, and the walk taking the slot over as the value form's counter and
  dropping it in the indexed form (`semaWalkReplaceStmtAt`) - so the walk now inserts no
  statement and answers 0, or -1. **Two bugs, found because the slot has to be declared.**
  (1) *A miscompile*: the borrow classifier saw the slot as storage the body owns, where
  `m.current` carried the machine's provenance by construction, and lent `touch` the
  caller's list - `for (*p in items)` with a write through `p` printed 102 where the
  by-value boundary owes 2. The corpus had no such loop (`borrow-mutates-param` covers a
  receiver mutator, not a pointer *into* a parameter); the borrow report did - 380 of its
  lines had moved, in both directions. One rule in `bpClassifyPlace` (the classifier all
  seventeen call sites share) gives the slot its machine's classification, and the report
  is set-identical to the old template's again: `stress/borrow-for-pointer`, seen failing
  (3102) with the rule disabled. (2) The published compiler could not compile
  `for (w in listOf("ab", "cde"))` at all (the previous entry). **Proven equivalent, not
  assumed** - same tree, old template against new: 1,151 walk decisions with
  `--for-walk`, 0 differing by file and reason; the borrow decision set identical (2,198
  lines); the escape report identical; and the only trace delta a relabelling, verified
  on raw names to be the same candidates refused under another gate (`val x = m.current`
  is a place chain - "element is not deep"; `val x = slot` a plain name - "initializer is
  not a place"; +754 / -754). Eight goldens moved, in three shapes only: 56 steps, 54
  bindings, the slots. **And measured**, since `for-walk.md` records the old machine loop
  as the shape MSVC pattern-matches: the bench suite's sixteen Simse rows, built by both
  compilers with the harness's flags and run interleaved - geometric mean 0.986, identical
  output on all sixteen, every row within 1.5% but three; `particles` (the struct-pointer
  walk) consistently 2-4% faster, and `blur`'s first reading of 1.099 did not reproduce
  (0.989, 0.992, 1.005 on re-measurement). Two lessons of method: the walk is opt-in, so
  the first comparisons ran with it off and proved nothing about it - they were redone
  with `--for-walk`; and a zero-`auto` count is not a result until the types are read (the
  first cut of the packed-call rule typed every span `Span<List<T>>`). `stress/for-template`
  pins every form of the template with the walk on - the indexed list, the range, the
  inclusive range, the machine the walk refuses, the pointer form, nested indexed loops -
  with an emission golden. Verified: `bun tools/iterate.js --full` - **164/164** and both
  fixed points; the published bootstrap refreshed.

- **The measurement is true: the dump, the trace, and the walk's own corpus.** Step 0 of
  `impl_specs/linear-form-plan.md`. The IL dump's type table carried a `?` entry in 198 of
  the compiler's 1,905 bodies and not one of them was a slot's type: each was interned for a
  slot the rules typed afterwards and stayed, because an index is an identity. The dump now
  lists only what something still names - a slot, a method record's return or argument type,
  an op's type operand (`ilLiveTypes`) - so a `?` there is an untyped slot and nothing else:
  198 to 0, the untyped slots 0 before and after. All 609 `SetField`/`SetIndex` comments
  were wrong, because `ilOpComment` read a load's layout for a store (`a[i] = b` printed as
  `index[value] = ?p0` - 105 visibly, the rest an unrelated pool entry); both arms read the
  store's layout now. And every `sema` refusal named a file and no line:
  `semaPromoRefuse` and `semaWalkRefuse` take the node their 32 call sites already held
  (the `for`'s machine declaration, the binding's declaration, the loop) and print
  `line=N`, `?` when the node carries none - 5,266 refusals on the self-transpile, 0
  without a line. One thing the step's acceptance could not have known: a bare `grep -c '?'`
  over the dump never reaches 0, since the compiler's own source holds `?` inside literals;
  the type table is what the measurement reads. **The walk's own corpus.** `iterate --full`
  runs the corpus twice now: as the cases declare it, and once more with `--for-walk` for
  every case, comparing what each program prints and no golden (`stress.js`:
  `--compiler-arg`, `--work-sub`, `--no-emission-golden`; the C# twin's `walk` step;
  `stress/.work/walk/`). It had never run whole: **163 of 164, and the one was a
  miscompile** - `for ((v, index) in 7..9)` printed 77 where 70 was owed. Over a range the
  walk's counter starts at the range's first bound and *is* the element, and the indexed
  form bound the user's index to that counter: 7 on the first iteration. The walk's own
  indexed range started at 0, where the two coincide. The index is the counter's distance
  from the bound now (`counter - walk.from`); `stress/for-walk` pins `3..6` as
  `0:3 1:4 2:5 3:6`, seen printing `3:3 4:4 5:5 6:6` on the published compiler. One golden
  moved, `stress/for-template`, read in full: one `Int` temporary for `_sm_walk2.from`, the
  index binding a subtraction, the later `_sm_expr` slots renumbered by one; the other 39
  did not move, so no program's emission changed with the walk off. Verified: `bun
  tools/iterate.js --full` - **164/164**, then **164/164 with the walk on**, and both fixed
  points; the published bootstrap refreshed.

- **A `for` over a string literal iterates its bytes.** `for (ch in "abc")` did not
  transpile: `internal: the body of 'main' is not expressible in the IL (the slot
  '_sm_item1' has neither a type nor an initializer)`, on the default path, in the published
  compiler. A `for` over a container reaches the span machine through the checker's rewrite
  (`spanForAt`), which needs the receiver's type from the checker's *own* typing -
  `Analyzer.iteratedType`, one of the copies of the rule `impl_specs/linear-form-plan.md`
  counts. That copy had an arm for an integer literal (`0 until n`) and none for a string
  one, so the rewrite skipped the literal, the machine stayed a member `iterValues()` on
  it, and the template's out slot had nothing to take a type from. A name, a call and a
  list literal all worked (`ace50bb` fixed the last of the three); only the literal in the
  header failed. One arm, the `ExprIntLit` arm's rule. Found by accident: the *correct*
  control program for step 1's type-check probes was the one that did not compile.
  `stress/for-string-literal` pins the value, indexed and `*v` forms, `continue`, an empty
  literal, an escape, and a literal nested under a literal and under a list literal - seen
  failing on the published compiler at `8a3e179`, green with and without `--for-walk`
  after. The counts the docs cite for the corpus stopped being numbers (they were 99, 138
  and 164 within one day). Verified: `bun tools/iterate.js --full` - **165/165**, then
  **165/165 with the walk on**, and both fixed points; the published bootstrap refreshed.

- **A `for` over a string literal iterates its bytes.** `for (ch in "abc")` did not
  transpile: `internal: the body of 'main' is not expressible in the IL (the slot
  '_sm_item1' has neither a type nor an initializer)`, on the default path, in the published
  compiler. A `for` over a container reaches the span machine through the checker's rewrite
  (`spanForAt`), which needs the receiver's type from the checker's *own* typing -
  `Analyzer.iteratedType`, one of the copies of the rule `impl_specs/linear-form-plan.md`
  counts. That copy had an arm for an integer literal (`0 until n`) and none for a string
  one, so the rewrite skipped the literal, the machine stayed a member `iterValues()` on
  it, and the template's out slot had nothing to take a type from. A name, a call and a
  list literal all worked (`ace50bb` fixed the last of the three); only the literal in the
  header failed. One arm, the `ExprIntLit` arm's rule. Found by accident: the *correct*
  control program for step 1's type-check probes was the one that did not compile.
  `stress/for-string-literal` pins the value, indexed and `*v` forms, `continue`, an empty
  literal, an escape, and a literal nested under a literal and under a list literal - seen
  failing on the published compiler at `8a3e179`, green with and without `--for-walk`
  after. The counts the docs cite for the corpus stopped being numbers (they were 99, 138
  and 164 within one day). Verified: `bun tools/iterate.js --full` - **165/165**, then
  **165/165 with the walk on**, and both fixed points; the published bootstrap refreshed.

- **The compiler compares assignability - as reports (`--check-types`)**, step 1 of
  `impl_specs/linear-form-plan.md`. The comparison is `semArgumentReaches`
  (`src/sema/TypeCheck.kt`), the conversion table of `specs/functions.md` as one question,
  read by the conversion (`convertArgument`) and by the check alike: pointees against
  pointees through the callee's type parameters, derived-to-base allowed, `Str` reaching a
  view and a view reaching `Str`, numerics reaching numerics both ways (the C4244s that
  fall out are step 2's to spell), any `*T` widening to `RawPtr`. It runs where the two
  types already are: an argument in `convertArgument`; an initializer, an assignment and a
  return in the extractor's statement walk; a member read and a member call at the two
  `GetField`/call sites - reporting at the expression's own line, both sides in the
  language's names (`the argument is a Str and the parameter wants a Int` at the call, not
  cl.exe's `C2440: cannot convert from 'Span<Char>' to 'Int'` in the generated file).
  Reports never fail the transpile and the emitted C++ is unchanged; the flag exists to be
  measured, and the flip (step 1b) is the next commit. **The measurement is clean**: the
  corpus, 165 transpiled with the flag, 0 reports; the compiler's own tree, 0 reports. The
  exemptions each earned their place by a false positive on the tree: compound assignments
  (the raw operand is not the operation's type - `Str += Char` appends), the
  stringification builtins (`print`/`println` take any value; an `fmtStr` part reaches the
  runtime through its own typed helper), a field of the body's own class (a machine's
  `f(item)`, linq), the `Opt`/`Res` surface (`hasValue`/`isOk`), and a parameter naming a
  type nothing declares (`Opt2<T>.initByValue(value: T)`: the receiver or the explicit
  instantiation binds it, and comparing against the raw `T` is meaningless). **One bug
  found on the way, in the const-params fold**: a wrong-typed literal folded into the body
  (`twice("a")` specialized to `val n: Int = "a"`), moving the mistake from the call to a
  line inside the callee - the fold now declines a literal that does not reach the
  parameter it would become (`cpLiteralReaches`, the literal-only form of the same
  question), so the ordinary check reports it at the call. The corpus's pinned folds still
  fold (`stress/fold-const-params`, golden unchanged). Verified: `bun tools/iterate.js
  --full` - **165/165**, then **165/165 with the walk on**, and both fixed points; the
  published bootstrap refreshed.

- **Type mistakes are errors - the flip (step 1b).** The assignability check runs for every
  program: a comparison that fails is the compiler's error at the expression's own line,
  rendered like any diagnostic (position, source line, caret), and the transpile fails
  before anything is written. `--no-check-types` is the escape hatch. A program that
  compiled yesterday can now stop, which is the right outcome for a statically typed
  language and still a release note. Seven `stress/diagnostic-type-*` cases pin the shapes,
  one mistake per program - argument, initializer, assignment, return, member read, member
  call, a member on a scalar - each seen green (`transpile succeeded`) under step 1's
  report-only build and red now. The messages gained their articles (`an Int`, `a Str`) on
  the way into golden text. One simplification the flip forced: the slot hoisting turns an
  initialized declaration into a bare declaration plus an assignment before the IL exists,
  so there is no separate initializer comparison - `val x: Int = "a"` is the assignment's
  report, and the arm that would have compared one is deleted rather than left dead. The
  docs a reader checks now say so (`docs/state-of-the-field.md`'s error-messages row -
  which also finally admits the caret exists - `limitations.md`'s read-it-twice note,
  `ai/dx.md`'s `Str`-method note stays: an unknown method on a `Str` is still not the
  compiler's, because no Simse declaration of `Str` exists to check against). Measured
  before the flip: the seventeen bench programs transpile clean - they are not the
  corpus's, and the flip would have met them first at `bench/run.js`. Verified: `bun
  tools/iterate.js --full` - **172/172**, then **172/172 with the walk on**, and both
  fixed points; the published bootstrap refreshed.

- **A report points where it happened (step 2 of `impl_specs/linear-form-plan.md`).** An op
  now carries a column beside its line (`IlBody.cols`, through the extractor, the hoist and
  all four op-level passes, whose rebuilds carry the parallel list), the reconstructors
  stamp the op's position on every node they build (`ilPosAttrs`, eleven builders), and an
  extractor refusal is reported at the statement it stands on - with the hint that says
  what the shape wants instead - instead of at the enclosing declaration. The positioning
  had to survive `ilEmitOpsChecked`'s save/restore of the fail state, so the formed report
  travels on its own field (`ilRefusalError`) and `emitBodyAt` uses it as it stands. The
  six author's refusals gained their reader's wording (`an expression statement must be a
  call`, `the target is not a place`, `a type name is not a value`, `the cast needs a place
  to go`, `the construction needs a place`), each with a hint; `stress/diagnostic-*` pins
  four of them, one per shape, seen failing at the enclosing declaration before. The
  compiler's three - `statement`, `structured statement reached the IL`, `expression` -
  travel bare and keep the `internal:` wrap: a gap in the compiler is nobody's mistake to
  fix at a line. Two refusal sites turned out to be **unreachable** now - `type name in a
  value position` and `constructor call with no destination` (a bare `Point` and a
  statement `Point(1, 2)` both build, routed as constructions) - left in place, unpinned.
  **And the three `C4244`s are gone**: the prelude's digit bodies (`intToStr`,
  `Str.addInt`) spell their narrowings as the scalar conversions they are (`Int(rest %
  10)`, `Char('0' + digit)`, `Char('0' + Int(0 - rest))`), and a hello-world builds with
  **zero warnings**. 32 emission goldens carried the two bodies and moved, all of them by
  exactly that spelling - every changed golden line audited against the digit-body
  vocabulary before re-pinning. One plumbing lesson: a string literal in the compiler's own
  source may not hold a newline (the pool writes literals verbatim), so the hint's line
  break is spelled as a scalar conversion (`Char(10)`) - `diagHint`'s own `\n` stays where
  it is, in `src/errors`. Verified: `bun tools/iterate.js --full` - **176/176**, then
  **176/176 with the walk on**, and both fixed points; the published bootstrap refreshed.

- **The IL can say "the callee writes this" (step 3a of `impl_specs/linear-form-plan.md`).**
  `IlMethod` carries `writes` - the argument positions the callee writes, the receiver at 0 -
  and a new operand role `Out` names such an argument where it stands. The mask is filled
  once per record, in `methodIndex`, from three sources in order: the borrow fixpoint's own
  table (`bpWritesNames`, whose position indexing is the mask's); the callee's resolved
  declaration, whose parameter types are the callee's word on what it writes through - the
  fact the argument's slot type could not carry (the machine contract's
  `tryAdvance(current: *TItem)` writes its out slot whether the element is a value or a
  place); and over a machine receiver with one argument, the protocol contract itself, keyed
  on the receiver's `..T` type and not on any name. `ilPromoteInitReceiver` - the write
  accounting that tested the name `initByValue` - is deleted; PromoteRefs and ReusePure read
  the mask. Two soundness guards the corpus taught: an `Out` argument still counts as a use
  and is still escape-checked - a callee that *retains* what it writes (`leak`,
  `stress/escape-params`) makes the handle unsafe to promote whatever it wrote - and the
  promotion's init counting excludes callees whose record says `grows`, because the Box rule
  assumes the initialized slot's storage is stable and an `append`'s does not. `grows` rides
  the record from the resolved declaration's own mark (`bpGrowsMark`), which is what
  distinguishes the union's `initByValue` (a builder) from the Str's (a mover) - a
  distinction the name-level table cannot make. ReusePure's escape rule reads the mask, with
  a measurable win: a handle argument handed to a *proved-clean* callee no longer blocks the
  pure-call merge, and `Str.split`'s second `lenOf(separator)` folds away
  (`stress/strings`, `stress/minui-layout` goldens, re-pinned after reading - one line
  each). **The scan of section 3 now tells the truth**: `tools/_outscan.mjs` walks the dump
  classifying operands by role, and over the compiler's 1,938 bodies reports **0 reads
  before a write** with the masks - the same walk believing the old table reports 33, and
  the plan's original 1,859 was this measurement before the role existed, on a smaller
  tree. Two accounting decisions recorded in the tool: arguments arrive written, and a
  `Declare` defines its slot with the type's default value (`Str out;` constructs - the
  early `return out` on an empty path, `arrayEmpty`, reads a defined slot). What the scan
  cannot yet say is *on which paths* - step 4's verifier is the tool that answers that with
  real dataflow. Verified: `bun tools/iterate.js --full` - **176/176**, then **176/176 with
  the walk on**, and both fixed points; the published bootstrap refreshed.

- **`&place` is the out argument, by signature, and both `tryAdvance` name tests are gone
  (step 3b)**. The extractor's interceptor - the rule that matched the callee's *name* to
  hand the machine step its out slot raw - is deleted; the rule lives in `convertArgument`
  now, gated on the method record's write mask (`Out` position) instead of the name, and
  open to every callee the mask marks: an argument spelled `&x` at an `Out` position rides
  to the call as the *place* - a frame name's slot, or an untyped read that folds at the
  use into `self->x` - and the spelling takes its address. The rule runs before the
  parameter question, because the machine step resolves no declaration: its parameter is
  the contract's, not a node at the call. The extractor records the slots it handed over
  raw (`IlBody.outPlaces`), and the emitter's call spelling wraps exactly those - both
  facts, the recorded place *and* the mask's position, since slot indices are reused by the
  passes and a stale index alone would box a value (the corpus caught it:
  `action(item)` spelled as a `makeRef` of a lambda parameter). `CgCall`'s two machine-step
  arms - `tryAdvance` and `advance`, each gated on the callee's *name* - are one arm now,
  gated on the receiver's `..T` type and on the callee resolving to *no* declaration: the
  generated surface is what has no declaration; a declared machine-receiver extension
  (`select`, `where`) resolves and spells its own way. `Addr` is an opcode: the address the
  conversion to a `*T` parameter takes is said (`Addr dst, src`, spelled `&slot` as the
  `Deref`-over-a-value it replaces), not spelled - 4,565 of them over the compiler's own
  tree. **Emission is byte-identical**: no golden moved, in the corpus or in the
  self-transpile; the scan stays at **0 reads before a write** over 1,938 bodies. Two
  lessons of method from the landing: the restage-from-bootstrap recovery
  (`ai/building.md`) was needed twice when the compiler's own broken loops blocked the
  build of their own fix, and a debugging trace left in the compiler's own source is a
  build break of its own (a list literal of mixed types - the assignability check is
  report-only no more). The remaining `tryAdvance`/`advance` names in `CgExpr.kt` and
  `TypeInferCall.kt` are the *typing* twins, step 7 and 8's to retire. Verified: `bun
  tools/iterate.js --full` - **176/176**, then **176/176 with the walk on**, and both
  fixed points; the published bootstrap refreshed.

- **A rewrite that breaks a body names itself** (step 4 of
  `impl_specs/linear-form-plan.md`). Two layers, in `src/linear/VerifyIl.kt`. *Always on, at
  emission*: the structural checks - every operand inside the table it indexes (a literal's
  negative operand inside the pool too), the operand count against the signature row, a
  call's argument count against its method record, every jump on a label the body defines. A
  finding is a compiler bug and fails as `internal:`. *Under `--verify-il`*: after each
  op-level pass - the concat fusion, the reference promotion, the pure-call reuse - a
  must-defined analysis over the control flow is taken again, and a read that no write
  reaches on every path, which the pass added, fails the transpile naming the pass.
  **It is differential on purpose.** The language default-constructs a declared slot, so an
  unwritten read is a value - the program's own, read on a path that never assigned
  (`trim`'s `var out: Str`, returned empty when there is nothing to trim). The compiler's
  own tree carries 11 bodies with such reads, 19 between them. Zero of them is not the
  target; what is never right is a *pass* creating one. So the findings are taken on the
  form as extracted and each pass answers for what it adds. **The analysis is the greatest
  fixed point** - every block starts holding every slot and the joins only shrink. The first
  draft iterated the other way, upward from nothing, which computes the *least* fixed point:
  a slot defined before a loop and read inside it is self-justifying in the loop's
  equations, and the least answer says "never written" - **11,006 false findings** on the
  compiler's own tree. That was read for a day as a shape of the form, and an uncommitted
  linear walk stood in for the analysis (vacuous: every typed slot carries a hoisted
  `Declare`, and counting that a definition leaves nothing to find). **Seen catching a
  broken pass, twice** - each mutation built by a healthy compiler and run on the corpus
  case that pins the pass: the promotion dropping the handle's definition (`escape-params`:
  3 findings, `first after the reference promotion`), and the fusion dropping the fused
  concatenation (`strings`: 35 findings, `first after the concat fusion`) - each finding
  reported once, exit 1 with `internal: the IL verifier found N problem(s) a pass created`;
  the same two compilers without the flag transpile in silence. **And the walk found a real
  one on the way**: `emitFunction` read `fnNameDiag` on the path that lowers a function as
  a task, before the line that declares it, so `--diagnostics async` printed
  `fn  lowers as a task` with no name (`stress/suspend`); the name is taken where it is
  read. Measured: the compiler's own tree reports **0** over 1,949 bodies, at about a
  second; the corpus **176/176** with the flag, at the same 16 s. **The flag joins the
  commit loop**: `iterate --full`'s second pass runs `--for-walk --verify-il`, so every
  rewrite from here - the temporaries' folding, the element in the loop variable, the
  machine's out slot, `SpanOf` - is checked by the loop on the default path. Two lessons of
  method, both from the mutations. A compiler with one mutated pass built the next mutation,
  and the binary under test was itself miscompiled - blank report lines, from a compiler
  whose own concatenations the broken fusion had dropped: restage from the published
  bootstrap before each such build. And `git checkout` restores a file with CRLF, where an
  edit script anchored on LF matches nothing; one that does not assert applies no mutation
  at all, and the test then "passes" against the unmutated compiler. Verified: `bun
  tools/iterate.js --full` - **176/176**, then **176/176 with the walk and the verifier
  on**, and both fixed points; the published bootstrap refreshed.

- **A typed temporary folds at its use** (step 5 of
  `impl_specs/linear-form-plan.md`). `ilTypedTempFolds` (`src/codegen/IlSlot.kt`) decides
  once per body, after the counts. A compiler-made slot of kind `Temp` or `Expression`,
  one definition, one read, a pure definition (`ilFoldPureKind` - a read, a copy, an
  address, arithmetic), nothing between the two but other such definitions and a
  `Declare` - a label ends it, and so does a call, a store or a jump - and none of those
  writing a slot the definition reads; and the read is a read: not an `Out` argument, not
  the slot's address, not the place a store writes through. **The measurement was off by
  six.** The plan counted 1,138 typed single-use temporaries in the tree, 635 of them pure;
  the recipe it gives (`tools/_foldscan.mjs`, the frame's own counting) finds 20,069 and
  10,839. **The first cut did not compile the compiler.** Seven corpus cases and the tree
  itself failed in C++, and each failure was an emitter weakness a named temporary had been
  hiding: `inferType` over `copy(x)` answered the handle where the type pass says the
  pointee; a concatenation part that is an expression had `.data()` appended outside it
  (`*x.data()`); a member access on a rebuilt expression - a closure's captured field -
  guessed `.` or `->`. Each is fixed where it stands, and an inlined expression now carries
  its slot's declared type (`IlSlotType`), the first thing `inferType` reads. **Two gates
  came out of the same failures.** A `SetVar` from a literal never folds: a pool entry is
  a view and an integer literal is 32-bit, so a call would resolve against another
  overload. And where the emitter can infer a type for the built expression it must be the
  slot's - a temporary declared `*Base` over a derived value keeps the `reinterpret_cast`
  its definition applied. **The bench moved one row, and that decided the scope.** With
  every typed temporary folding, `graph` read +12% in both interleaved rounds. Not the
  core it landed on: pinned to one fast logical processor it was 896 against 1,041 ms, the
  same on another fast one - and nothing (+1%) on a slow one; this machine has six of
  those and twelve fast ones, 1.65x apart, which is what makes its unpinned harness noise.
  Not the image base: the same code at three bases timed alike. The machine code: 132 of
  133 functions byte-identical, `main` scheduled differently in its BFS loop. So the
  fold's sites in that function were put back by hand, a group at a time: all ten restored
  the row; the build loop's two changed nothing; all five of the BFS's restored it; **the
  three that copy a record restored it on their own, and the two scalar ones changed
  nothing on their own.** A record's copy stays a named object, then
  (`ilIsScalarOrHandle`): 12,635 temporaries inlined at emission where the full fold had
  14,398, and `graph` is the step-4 compiler's within 1%, pinned and unpinned. **Reading
  39 goldens was made mechanical first.** Three levels, each accepted only if the one
  before it holds: structure (a temporary's assignment goes, a declaration line changes, a
  use line changes in place, and nothing else), skeleton (a changed use line is the old one
  with a temporary's name grown), definition (what grew is what the temporary was defined
  as, in the same function). 1,944 temporaries' assignments gone, 692 changed, 717 use
  lines changed, 1,085 of 1,085 grown names confirmed, nothing left to read by eye.
  *Numbers:* the compiler's own tree 122,691 to 112,782 lines (3.69 MB), 34,049 to 26,163
  temporary assignments, 101,337 to 77,675 temporary-name mentions; the scan splits the
  pure scope 6,884 handle, 1,486 scalar, 2,469 record; deterministic, two runs
  byte-identical. `stress/by-value-copy` pins the by-value boundary the argument inlining
  was read against (a callee that writes its parameter keeps the C++ copy; a read-only one
  is lent the caller's variables). Found on the way and recorded, not fixed here: a member
  call on a file-level pointer takes the variable's address (`limitations.md`).
  Verified: `bun tools/iterate.js --full` - **177/177**, then **177/177 with the walk and
  the verifier on**, and both fixed points; the published bootstrap refreshed.

- **A file-level pointer is read for its value as a base** (found by step 5 of
  `impl_specs/linear-form-plan.md`, which read the compiler's own `ilStampTypes` through
  a local until this landed). `receiverOf` (`src/linear/LinearFormStmt.kt`) took a
  file-level name's own address for every base: right for a value (`plain.size()` on
  `var plain: List<Int>` - the method takes `*List<Int>`, and the variable is the list)
  and wrong for a handle - `names.size()` on `var names: *List<Str>` was extracted as
  `GetStaticAddr "names"`, typed `**List<Str>`, and the C++ refused it; a field read or
  write through the pointer failed the same way. A file-level handle is read for its value
  now, as a local handle's slot is: the rule the out-argument conversion already had, a
  pointer-typed slot is the value. `stress/global-ptr-list` pins a call, a call that
  mutates through the pointer, and a field read and a write through it, beside a
  value-typed static whose base is still its address; it is red on the previous compiler.
  With the workaround gone from `inferType`, the compiler's own tree spells
  `ilStampTypes.size()` through the pointer, so the bootstrap refresh exercises the rule.
  A second bug met while writing the pin is recorded in `limitations.md`, not fixed:
  `listOf(1, 2)` as a file-level initializer emits `simse_listOf(1, 2)`, which no
  overload matches. Verified: `bun tools/iterate.js --full` - **178/178**, then
  **178/178 with the walk and the verifier on**, and both fixed points; the published
  bootstrap refreshed.

- **The element lands in the loop variable, and out-place tracking moves onto `IlMethod` (step
  6 of `impl_specs/linear-form-plan.md`).** Every machine-driven `for` loop used to step into
  `var _sm_item<n>` and immediately copy `val v = _sm_item<n>` at the head of the loop body.
  Declaring `v` outside the `while` in `ParserStmt.parseFor` leaks `v` into the enclosing scope
  unless wrapped in a `StmtBlock` that sema, borrow analysis and `forWalkAt` do not handle.
  Instead, `parseFor` keeps the binding scoped inside the loop body, and `linMergeForElements`
  (`src/linear/SimplifyNames.kt`, keyed on `semaForElementSlot` in `src/sema/SemaCall.kt`)
  folds the binding into its out slot inside `linFinishForEmission`, right after
  `linRenameShadowed` has given every declaration a unique name and before slot hoisting and IL
  extraction: the slot takes the loop variable's name, the sibling step call writes `&v`, and
  the copy declaration is removed. **A latent step-3b bug surfaced during self-hosting and is
  fixed beside it:** `IlBody.outPlaces` recorded out-place arguments by slot index alone, which
  only held while `_sm_item<n>` was passed to `tryAdvance` and nowhere else. Once a pointer
  loop variable (`for (*lambda in unit.lambdas)`) became the out slot and was later passed to a
  mutating call (`ilReuseExprs(lambda, pure)`), `ilCallNode` saw both `outPlaces.has(slot)` and
  `method.writes` and wrapped `lambda` in `ExprRef` (`makeRef<...>(lambda)`). `IlBody.outPlaces`
  is removed in favor of `IlMethod.places` (comma-separated argument positions on the call
  record, keyed in `methodIndex`), so `&slot` applies only at the call and position where
  `convertArgument`'s place rule fired. *Numbers:* in the compiler's own IL dump, `2,770`
  `_sm_item<n>` lines and `762` `SetVar ..., _sm_item<n>` copies drop to **0** and **0**
  (`1,259` `tryAdvance` steps unchanged); the compiler's amalgamated C++ drops `113,158` to
  `112,128` lines on the same source tree (`112,127` lines, `3.67 MB`). Nine emission goldens
  moved (`collections`, `for-promote`, `for-template`, `machines`, `minui-layout`, `strings`,
  `yield-block`, `yield-lambda`, `yieldable-receiver`, `55` copies gone), audited mechanically
  (7 clean; the 4 remaining hunks in `collections` and `minui-layout` are storage reuse no
  longer aliasing the out-slot loop variable, two unused `Char` loop variables keeping their
  source names, and one newly fused `strCountDigits`/`strAddInt` in `collections`).
  `stress/diagnostic-for-val` pins `cannot assign to val 'v'` on a loop variable. Benchmarks
  (P-core pinned, interleaved, 3 reps, step 5 vs step 6): `particles` `0.989`, `sum` `1.003`,
  `records` `1.012`, `graph` `0.981`, `strlist` `0.994`, `words` `1.002`. Verified:
  `bun tools/iterate.js --full` - **179/179**, then **179/179 with the walk and the verifier
  on**, and both fixed points; the published bootstrap refreshed.

- **Step 6b measured and not kept: machine writes through its out slot (`impl_specs/linear-form-plan.md`,
  decision D1).** Lowered `yldExpandSuspend` (`src/linear/Yield.kt`) to write `*out` directly
  from `tryAdvance(self, out)` and generated `advance(self)` as `return tryAdvance(self,
  &self->current)` (`src/codegen/IlMachine.kt`). Built stage 1 and stage 2 cleanly, passed
  179/179 stress cases, and shaved 52 lines off the compiler's C++ (`112,138` to `112,086`).
  Interleaved P-core-pinned benchmarks across all 12 `for`-using rows (`cpu 10`, 3 reps:
  `particles` `0.944`, `sum` `0.973`, `push` `0.958`, `strlist` `1.001`, `records` `0.991`,
  `tree` `0.972`, `interp` `1.013`, `graph` `0.992`, `words` `0.971`, `sexp` `0.992`, `scene`
  `1.004`, `blur` `1.009`), followed by a 7-rep confirmation pass on `cpu 12` to remove cold
  first-run warmup: `particles` `261` vs `259` ms (`0.995`, min `259` vs `257`), `push` `90`
  vs `91` ms (`1.010`), `sum` `152` vs `153` ms (`1.010`), `words` `829` vs `859` ms
  (`1.036`, min `787` vs `779`). MSVC `/O2 /Ob3 /GL` already inlines `advance(self)` into
  `tryAdvance(self, out)` and eliminates the intermediate `self->current` copy, so no row
  moved; reverted per D1 ("measured before kept").

- **One type oracle: `SemInfer.infer` (step 7 of `impl_specs/linear-form-plan.md`, two
  commits).** Not one of the 17 expression kinds was typed by a single implementation: the
  type pass, the checker and the emitter each carried the rules. **7a - the emitter.** The
  plan's default was to delete the arms of `Emitter.inferType` as their counters reached
  zero; every one still fired, so the frame answers instead: each slot node the
  reconstructors build carries its `IlSlotType` stamp, and `inferType` is that stamp, then
  `semTypeOfExpr` over the program's facts. The 17 arms, `functionReturn` and
  `memberCallReturn` are deleted - on the compiler's tree 75,545 questions read the stamp
  and 58,841 asked the oracle. Three goldens moved (`objects`, `type-alias-generic`,
  `unions`, five hunks): the oracle substitutes a generic field's type and sees through a
  generic alias, which the emitter's copy could not, so five more single-use temporaries
  fold. **7b - the checker.** `exprType` and `iteratedType` name the kinds each question
  asks about and delegate (`oracleType`: the checker's scopes as the oracle's frame,
  flattened once per scope change). Eight helpers that were a second copy of the call,
  member and literal rules went with them (314 lines), `unionArgType`'s literal arms, and
  `semPointeeOf`, which was `semPointee` under another name (20 call sites). **Two things
  the first cut taught.** A rule had lived only in the checker - a container's wrap,
  `xs.iterValues()` as the machine over its span's element - because the checker asks
  before `spanForAt` rewrites the receiver to a span; it is the oracle's now
  (`semWrapElement`). And the facts the checker hands the oracle have to be the emitter's:
  with no package on a function the machine it builds has no class to spell (the self-build
  refused `ilDecideTypedFolds`), and a native extension has to be among the extensions.
  *Equivalence* (`build/probes/sematrace.mjs`, the decision traces as sets): on the corpus
  one case differs, `json-read` - two bindings in `modules/jsonnode` are now promoted to
  a place (`node`, `text`: the oracle types an element the checker's own rules could not,
  and the read-only proof passes), and three refusals name the gate that decides them; on
  the tree the same two and two in `src/lex/Scanner.kt`. No `spanFor`, `promoteFor`,
  `forWalk` or `hoistSpan` decision moved; the 42 goldens are byte-identical, and the 16
  bench rows' C++ differs only in its path comments. *Numbers:* the compiler's own C++
  112,127 to 110,730 lines (3.63 MB); the self-transpile 3,622 against 3,726 ms (min of
  seven alternating runs), **+2.9%** - the checker's questions now go through overload
  resolution; 6.2% before the frame was cached. Verified: `bun tools/iterate.js --full` -
  **179/179**, then **179/179 with the walk and the verifier on**, and both fixed points;
  the published bootstrap refreshed. One `task-lifetime` run under the 16-wide harness
  printed another number once and never again (8 of 8 right on either compiler, then the
  loop green twice); it is a timing-sensitive program, not this change.


- **Calls from a record, part 1: the record and its stamp (step 8 of
  `impl_specs/linear-form-plan.md`).** Seven tests of a callee's name decided in the
  emitter what a call was when no declaration answered it - `x.iterValues()` on a machine
  (the identity), `x.toInt()`, `E.fromInt(v)`, the four `Opt`/`Res` arm builders - and
  the checker spelled the builders' four names a second time (`expandResOptCtor`). The
  decision is the extractor's now: `IlMethod.surface` (`IlCallSurface`), set once by the
  one rule (`src/linear/CallSurface.kt`) from the receiver slot's type and the receiver as
  a type name, and `ilCallNode` stamps the rebuilt call with its record
  (`AstNodeAttributeKind.IlCallRecord`, an index into the body's `methods`) for the emitter
  to read. The rule stays in the emitter for one path only - a static initializer is
  spelled from syntax, with no IL - and that path asks the same function; the builders'
  names are one table (`semArmBuilder`), read by the checker's rewrite, by the rule and by
  the spelling. *Measured before it was trusted:* the old name rule left beside the stamp
  on every IL-built call disagreed nowhere - the corpus carries 90 surfaces other than
  `Declared` (`iterValues` 22, `toInt` 63, `fromInt` 5), the tree 12, and an arm builder
  once in a probe (it takes `return (Opt<Int>.some(x))`; the authored spellings are
  rewritten before extraction) - and the emission is byte-identical: the 42 goldens, and
  the whole compiler tree under the step-7b compiler and under this one. The
  self-transpile 3,666 against 3,662 ms (min of seven alternating runs) - parity. The
  compiler's own C++ is 110,992 lines. Verified: `bun tools/iterate.js --full` -
  **179/179**, then **179/179 with the walk and the verifier on**, the fixed point, the
  published bootstrap refreshed.

- **Calls from a record, part 2: the declaration a member call spells (step 8 of
  `impl_specs/linear-form-plan.md`).** The emitter resolved every member call a second
  time, at each spelling - `findExtensionFn` walked the name's declarations for the first
  whose receiver unifies with the receiver's type at the call's arity, and `ilSretKey`
  walked it once more for the ABI. The extractor asks that rule once (`spellingTarget`)
  and the record carries the answer (`IlMethod.declAt`, an index into the function facts,
  which the emitter fills from its own `functions` list in order). *It is a second
  question from `callTarget`:* that one is the declaration the arguments convert against,
  and it declines an ambiguity; this one only names the C++ the spelling reaches.
  *Measured with both answers beside each other on every member call* (15,227 spellings,
  tree and corpus): the conversion target and the emitter's lookup disagreed on 86 - it
  declines the ambiguity of `toJson`, `splitIter` and the generated `initByValue` that the
  spelling must still name, and with a single same-named candidate it never looks at the
  receiver, so a protocol's dispatch (`T.countItems()`) resolved to the one concrete
  `Crate.countItems` - a finding about the extractor, not this change. The spelling target
  disagreed on 3. *The record is preferred, not trusted blindly:* a record that names none
  falls back to the lookup, so the two shapes the extraction cannot see stay spelled as
  before - `counts[0].value()`, whose name only the emitter renames, and a `ref class`
  field receiver (`this.id.toString()`). *Numbers:* the lookup still runs on 6,406 of the
  15,227 spellings, 6,350 of them a native's member (`xs.append(x)`) - the next kind to
  carry; emission byte-identical (the 42 goldens, and the whole compiler tree under the
  part-1 compiler and under this one, 111,171 lines); the self-transpile 3,718 against
  3,699 ms (min of seven alternating runs) - parity. The eighth name-keyed site
  (`IlConcat.kt`'s reach scan for `fmtStr`/`fmtStrWith`) stays: it is a scan over a
  declaration's syntax before extraction, so no record exists for it, and `fmtStr` is a
  prelude function authored code calls as well. Verified: `bun tools/iterate.js --full` -
  **179/179**, then **179/179 with the walk and the verifier on**, the fixed point, the
  published bootstrap refreshed.

- **Calls from a record, part 3: the native extension a member call spells (step 8 of
  `impl_specs/linear-form-plan.md`).** The largest share of what still looked a name up
  was a native's member (`xs.append(x)`, 6,350 spellings): `findNativeExt` walked the
  name's native overloads for the first that takes the call's arity and whose receiver
  unifies. The extractor asks that rule once (`nativeSpellingTarget`) - only when no
  declared function answers, the one case in which the emitter reads on - and
  `IlMethod.nativeAt` is the answer, an index into the name's native overloads (the
  emitter's facts fill that list from its own table in order; the fact needed the arity,
  `SemExtFact.argCount`). A record that names a native extension is known not to name a
  declared one, so `findExtensionFn` is not asked for it either. *Measured as in part 2:*
  on every member call the record and `findNativeExt` agreed - 6,348 found in both, 53
  none in both, 0 apart. The record is preferred, the lookup the fallback. *Numbers:*
  both lookups now run on 56 of the 15,227 member-call spellings (a native declared
  inside a class, `List.reserve`; a machine's step; a protocol's dispatch; the three
  receivers the extraction cannot type); emission byte-identical (the 42 goldens, and the
  whole compiler tree under the part-2 compiler and under this one, 111,314 lines); the
  self-transpile 3,726 against 3,724 ms (min of seven alternating runs) - parity. Asked
  for both rules on every call it read +1.9% on the median, which is why the native rule
  runs only when no declared function answers. Verified: `bun tools/iterate.js --full` -
  **179/179**, then **179/179 with the walk and the verifier on**, the fixed point, the
  published bootstrap refreshed.

- **Calls from a record, part 4: the operator an operation spells (step 8 of
  `impl_specs/linear-form-plan.md`).** A `BinaryOp` carried an operator text and nothing
  else, so the emitter resolved `a + b`, `a == b` and `x[i]` again at every spelling -
  `operatorBinaryFn` and `operatorFn`, each `findExtensionFn` and then the string-view
  fallback for a `Str` operand. The class was never in the step's inventory, because it
  is not a `calleeText ==` site: 8,473 spellings in the compiler's own IL, the largest
  left. The four operations now carry the answer: `BinaryOp`, `GetIndex`, `SetIndex` and
  `IndexAddr` end with an `Operator` operand - the operator function's record (`plus`,
  `equals`, `compareTo`, `get`, `set`), or -1 for the built-in spelling - on a new
  operand kind that no analysis reads as a slot. The extractor asks the emitter's whole
  rule once (`operatorRecord`, `indexOperatorRecord`), view fallback included, and the
  rebuilt node carries it under the stamp a call does. The verifier checks the operand
  like any other, so a pass that dropped it would fail as `internal:`; the dump names the
  operator in its operand column (`equals` on 1,486 operations of the compiler's own IL,
  `get` on 371, `set` on 43, `compareTo` on 5; `-` is the built-in). *Measured before it
  was trusted, on every spelling:* the record and the lookup disagreed nowhere - 13,841
  binary spellings (1,835 to a declared operator) and 2,702 index spellings (332
  declared), tree and corpus - so this record is trusted where it is stamped, with no
  fallback. The lookup remains for a node spelled from syntax, for the compound fold
  (`x += y`, re-spelled as `x + y`), and on the error path of an index write; and
  `isOperatorIndex` still walks the same declarations to decide whether an index is a
  place. *Numbers:* emission byte-identical (the 42 goldens, and the whole compiler tree
  under the part-3 compiler and under this one, 111,898 lines). The self-transpile was
  not measured for this part: a local model server held about half the machine's CPU at
  the time, and one unloaded sample read 3.79 s against 3.7 s before. Verified: `bun
  tools/iterate.js --full` - **179/179**, then **179/179 with the walk and the verifier
  on** (the verifier is what an instruction-shape change leans on), the fixed point, the
  published bootstrap refreshed.

- **Calls from a record, part 5: a protocol's dispatch is no concrete declaration (step 8
  of `impl_specs/linear-form-plan.md`).** A finding of part 2, fixed on its own.
  `callTarget` - the declaration a call's arguments convert against - checked the
  receiver only to break a tie between same-named candidates. With one candidate it never
  looked, so `value.countItems()` on a `T` with `T: Countable` resolved to the one
  concrete `Crate.countItems`. The C++ was right (the emitter's own lookup refuses a type
  parameter as a receiver); the extractor's answer was not. The receiver now narrows a
  single candidate too when it is a bare type parameter of the enclosing body; a
  declaration made on a type parameter of its own is still reached. *Measured:* the rule
  applies in exactly three places, all in `stress/protocols` (`countItems` twice,
  `equalsWith` once), and nowhere in the compiler's tree or the rest of the corpus; the
  compiler tree (111,928 lines) and that case's C++ are byte-identical under the previous
  compiler and this one. Verified: `bun tools/iterate.js --full` - **179/179**, then
  **179/179 with the walk and the verifier on**, the fixed point, the published bootstrap
  refreshed.

- **Calls from a record, part 6: the list literal in a static's initializer (step 8 of
  `impl_specs/linear-form-plan.md`).** The static initializer is the last path spelled
  from syntax, with no IL, and it had a known symptom: `var xs: List<Int> = listOf(1, 2)`
  emitted `simse_listOf(1, 2)`, which no overload matches - the literal is not a call
  (its declaration exists so the checker has a signature to read), and only the
  extraction knew that, building a `Pack`. The syntax path spells it the same way now
  (`List<Int>{1, 2}` with the elements as the pool spells them; the type is the
  variable's declared one, or the call's own argument), behind the literal's one
  identity (`ilIsListLiteralSymbol`, beside the extractor's test). The expected type
  reaches the call spelling for it (`Emitter.call` takes the position's type).
  `stress/statics-list` pins it - it fails on the previous compiler with the overload
  error and passes on this one - and the corpus is **180** cases. The compiler's own
  tree has no such initializer, so it is byte-identical under the previous compiler and
  this one (112,081 lines), as are the 42 goldens. What stays open is the path itself:
  an initializer gets none of the lowering a body gets. Verified: `bun
  tools/iterate.js --full` - **180/180**, then **180/180 with the walk and the verifier
  on**, the fixed point, the published bootstrap refreshed.

- **Calls from a record, part 6, the first cut's gap: a literal nested in an expression.**
  Part 6 typed the literal from the variable's declaration or the call's argument, so
  `listOf(10, 20).size()` in a static's initializer - no declaration to take a type from
  - still came out as the call. The syntax path asks the extraction's own rule now
  (`ilListOfType`, with the emitter's inference): the argument the call wrote, else its
  first element's type, and only then the declared type. `stress/statics-list` gained the
  nested forms (it fails on the part-6 compiler, two C++ errors, and passes); the
  compiler tree (112,103 lines) and the 42 goldens are byte-identical. Verified: `bun
  tools/iterate.js --full` - **180/180**, then **180/180 with the walk and the verifier
  on**, the fixed point, the published bootstrap refreshed.

- **An opcode's operand tokens are split once: the passes read a table (the cost of
  "calls from a record, part 4").** Step 8 part 4 was not timed when it landed; timed
  after on a quiet machine it cost about 1% of the self-transpile (4,036 against 3,999 ms,
  mean of fifteen alternating runs; a layout perturbation of the same source moved 0.14%,
  so it was work). Timers in both compilers on the same input found it: the operator
  resolution costs what the emitter's lookup used to (25 against 21 - a wash; a memo of
  the resolution was built, measured at nothing and dropped), while the concat fusion
  read 1.21 times and the structural check 1.12 - neither asks about operators. Both ask
  `ilOperandKind` for every operand of every instruction, and it split the opcode's
  signature string on every question, a token list built character by character; a
  `BinaryOp` with a fifth operand asked a fifth time and split a longer spec each time.
  The tokens are one table now (`ilOperandTokenTable`, a row per opcode, built once
  beside the signature table), read by `ilOperandKind`, the structural check and the dump;
  `ReusePure`'s private copy of the same cache is gone, and so is a split the dump printer
  made and never read. One cost of the fifth operand is left as it is: `List<T>` is
  `SmallVector<T, 4>`, so a five-operand instruction allocates when it is built and when
  a pass copies it. *Numbers:* emission byte-identical (the tree under the previous
  compiler and this one, 112,093 lines, and the 42 goldens); the self-transpile read 8,127
  against 7,875 ms, **-3.1%**, in fifteen alternating runs on a loaded machine (about half
  of it held by a local model server) - 1.9% under the part-3 compiler. Verified: `bun
  tools/iterate.js --full` - **180/180**, then **180/180 with the walk and the verifier
  on**, the fixed point, the published bootstrap refreshed.

- **The structural check spells nothing until it finds something - and the wall time
  cannot say whether that helped.** The second half of what step 8 part 4 exposed:
  `ilVerifyStructure` runs on every body, always on, and per instruction it copied the
  `IlOp` (a heap allocation for five operands, `List<T>` being `SmallVector<T, 4>`),
  formatted the source line and formatted the opcode's name - for a finding that almost
  never comes. It reads the op through its pointer now, collects one `problem` per
  instruction and spells the line where it returns. The messages are unchanged, checked
  against the previous check on 1,167 corrupted bodies (a temporary hook: twelve
  corruptions, cycling by body; every finding path but "an op with no signature", which
  no opcode reaches) - the same message on every one, and the same C++. *Timers, both
  compilers on one input, alternating runs (with the signature-token table before it):*
  the fusion 93 -> 20 ms, the structural check 44 -> 9, emission 620 -> 475, the five IL
  phases 1,399 -> 1,144. *The finding that matters more:* the wall time of one build per
  side does not measure a change this size. Fix 1's binary read 3,961 ms and this one
  4,079 (ten alternating runs each); the same two sources with two functions moved within
  one file - the same code, another layout - read 3,949 and 3,918. Best layout against
  best, this tree is 0.8% under fix 1's, as its timers say; the binary it builds as
  written is 3% slower than the previous commit's, by placement alone. Source is not
  reordered to buy a layout (one build per layout is not evidence); what follows from it
  is that every "parity" and "costs N%" wall number in these entries sits inside that
  spread unless timers back it, and that a profile-guided build is the real fix.
  *Numbers:* emission byte-identical (the tree under the previous compiler and this one,
  112,096 lines, and the 42 goldens). Verified: `bun tools/iterate.js --full` -
  **180/180**, then **180/180 with the walk and the verifier on**, the fixed point, the
  published bootstrap refreshed.

- **`--diagnostics time`: where a compile's time goes, in one line.** The two fixes
  above could not be judged by the wall time of a build, so the timers became a topic:
  the compile's stages (reading and parsing, generators, the rewrites before the
  analysis, analysis, emission), the emission's steps (collection, tables, types,
  statics, prototypes, initializers, bodies, generators), a body's stages (lowering, type
  inference, finishing, then the IL's extraction, concat fusion, reference promotion,
  pure-call reuse, spelling) and what the body pass spends outside them. The three
  stages on the syntax are timed where they are defined, so every caller's is counted (a
  function, its fresh-handle twin, a destructor, a machine's method, a task); off, the
  path is one test per stage, and the emitted C++ does not change with the flag.
  *First reading, the self-transpile on a quiet machine (about 4.0 s):* emission 3,039 ms,
  of which the body pass is 2,905 - and inside it **`linFinishForEmission` is 1,329 ms**,
  a third of the compile: the shadow renaming, the use-def cache and its rewrite loop
  over the lowered syntax (`src/linear/SimplifyNames.kt`), more than the entire IL after
  it (extraction 436, fusion 14, promotion 11, reuse 25, spelling 361 - 847 together).
  The lowering before it is 564 and the type inference 94. On the way, a language
  defect: an enum's `.toInt()` on anything but a plain local or parameter is emitted as a
  cast of its *address* - a file-level variable, a member, a list element all fail in C++
  (`C2440`; reproduced in `build/probes/enumtoint`, and fixed in the next commit).
  *Numbers:* emission byte-identical (the tree under the previous compiler and this one,
  112,659 lines, and the 42 goldens). Verified: `bun tools/iterate.js --full` -
  **180/180**, then **180/180 with the walk and the verifier on**, the fixed point, the
  published bootstrap refreshed.

- **An enum's `toInt()` on any receiver: the conversion reads the value, not its
  address.** Found with `--diagnostics time` (a file-level enum's `.toInt()` failed in
  C++), and it was general: the conversion compiled only when its receiver was a plain
  local or a parameter. A declared member function takes `self` by pointer, so the
  extraction lowers a receiver that is a place - a field, an element, a file-level
  static - to its address (`receiverOf`), and `toInt()` inherited that receiver though
  it has no declaration and no `self`: `static_cast<Int>(simse_addressOf(b.c))`,
  `static_cast<Int>(&g)`, C++ error `C2440`. The corpus worked around it
  (`stress/minui-dispatch`: "the kind as a local first"), and so did the compiler's own
  sources, in six places. The extraction asks `receiverIsValue` before it produces the
  receiver: an enum's `toInt()` reads the value (`GetField`, `GetStatic`, `GetIndex`),
  and the emitter's arm receives a value. The workarounds are retired from the sources -
  the compiler now uses the shapes that failed, which is its own test - and
  `stress/enum-toint` pins the language: a static, a member, a member through a pointer,
  a nested member, a list element, a call's result, a static's initializer. *Numbers:* on
  the whole compiler tree the previous compiler and this one differ in ten lines, every
  one a `static_cast<Int>(&x)` that became `static_cast<Int>(x)` (and the previous one
  cannot compile this tree, so the fix is built first and the retirement with it); the 42
  goldens are byte-identical; the corpus is 181 cases. Verified: `bun tools/iterate.js
  --full` - **181/181**, then **181/181 with the walk and the verifier on**, the fixed
  point, the published bootstrap refreshed.

- **The lowering settles, or says which body does not: a value short-circuit of plain
  operands hung the compiler.** `c = a || b` - a `&&`/`||` in a value position whose
  operands are all plain names or literals - made the compiler loop forever, and had since
  the file's first commit (2026-10-02), so no compiler the repository published could
  compile the shape. The expression lowering (`ExpressionLowering.lowerShortCircuit`) bound
  the chain to one slot and a guard jump, appended those statements to the statement's
  temporaries, and then handed the statement back *as it stood*: a statement is rebuilt
  only when something under it was rebuilt (`touched`), and a plain operand rebuilds
  nothing. The temporaries were dropped, and the pass still answered "changed" over the
  body it had left alone, so every round found the same body and did the same work to it.
  The inner loop had no bound. It went unnoticed because the compiler's own tree never
  holds the shape: one operand that is not plain - a comparison, a call, a member -
  rebuilds the statement for another reason. *The fix is one line:* the lowering marks the
  statement touched, because the statement is rebuilt around the temporaries. *And the
  class of bug is a report now.* Both loops are bounded, and a bound reached fails the
  transpile with `internal: the lowering of N body(ies) did not settle`, naming each
  body's function, its file and the stage that kept answering - every caller of
  `linLowerForEmission` names its body (`cgLowerWhere`; a lambda is its closure class in
  its enclosing function; a line on its own finds nothing in a program of many files).
  Checked by building the fix out again with the bound left in: the report comes in 0.16 s
  where the compiler hung. `--diagnostics time` gained the rounds (5,754 over 2,025 bodies
  on the compiler's own tree, 1,825 of them after the block folding), and the `lowering`
  trace says per body how many it took. *What the shape lowers to had never been checked,
  since it had never compiled:* the neighbours were probed by transpiling, compiling and
  running each - an assignment, a declaration, a `return`, an expression body, a lambda,
  a generic, a condition, a call's argument, a member and an element as the target, a chain
  of five, two operators nested, and a hit counter proving that an operand the operator
  skips is never evaluated - and each prints what its source says.
  `stress/short-circuit-value` pins 32 lines of that, every one computed by hand from the
  source (the previous compiler hangs on the file). *Found on the way, both older than
  this change and not fixed by it:* a `for` over a container inside a generator
  (`for (x in xs) { yield x }`) yields the first element for every element - the loop's
  iterator became a field of the machine, but the span it steps through by pointer is a
  local of the step, dead after the first suspension - where `impl_specs/yield.md` says a
  `for` inside a yielding body is diagnosed; and a member call on a machine that is a
  call's result (`flags(xs).toList()`) is spelled as the machine's step. *Numbers:* the 42
  goldens are byte-identical, and so is the compiler's own tree under the previous
  compiler and under this one (113,015 lines, 3.71 MB - 310 lines over the previous
  bootstrap, the guard and its report); the corpus is **182** cases. Verified: `bun
  tools/iterate.js --full` - **182/182**, then **182/182 with the walk and the verifier
  on**, the fixed point, the published bootstrap refreshed.

- **A `for` around a suspension compiles: a lowering's slot is a field when a field holds
  its address, or when it lives across the suspension.** The yield rewrite and the task
  rewrite make every declared local a field of the machine, and left the lowering's
  `_sm_expr<n>` slots as locals of the step, on the assumption that a slot is one statement's
  temporary. A `for` is not one, and nothing said so: a `for` over a container or a range with
  a `yield` or a suspending call inside was miscompiled - `for (x in xs) { yield x }` over
  `[true, false]` answered `true, true`, a list made in the loop's header gave garbage, the
  indexed form crashed, `suspend fun total(n: Int)` with `for (i in 0 until n) { ... one()
  ... }` answered 29890 for 6 - and the report `impl_specs/yield.md` promised for it ("a `for`
  over a machine cannot cross a yield") had stopped firing when the iterator classes got a
  type to spell. *Found* while pinning the value short-circuit (the previous entry): a
  generator in that case printed four `true`s, and came out of it. *Before the fix was
  written*, eleven shapes were transpiled, compiled and run against what their source says:
  seven wrong or a crash; right - a loop that completes before the yield, the `while` form, a
  declared `Span` as the iterable, a `for` over a machine. *Two causes, found one at a time.*
  (1) The iterator is a declared local, so a field, and it holds the *address* of the iterable
  - the span `spanOf(src)` left in a slot - reading it on every resume after the step that
  made it returned. Nothing in the body's own code reads that span, so it is an address
  question and not a liveness one. `yldHeldSlots`: a slot is a field when a field holds its
  address, through what the field was made from (a span views the list that owns the storage);
  a copy is *followed*, not kept, so the `for` template's copy temporaries stay locals.
  (2) The commit loop's second pass - the corpus with the walk and the verifier on - then
  failed the new case where the first pass had passed it: under the walk the range `for` is an
  index loop whose element sits in a slot *live across* the suspension (`total` answered
  512). `yldLiveSlots` is liveness over the statement list, and a slot live into a resume
  point is a field. It is not only loops: `pairOf(g(7), one())` read a dead frame too
  (487743281 for 701). *What the corpus taught.* The first cut failed `stress/spawn` with
  "the local '_sm_expr1' has no type to make a field of" - a handle passed by value, which the
  address rule keeps because it asks nothing about the callee - so a slot the type pass could
  not type stays the local it was. And one golden moved (`stress/yieldable-receiver`): the
  `Int` count that `slice` takes by value is a field of `Str.splitIter`'s machine now, read
  and re-pinned. A scalar is not exempt from the address rule, because a bare `Int` name is
  addressed into a `*Int` parameter (`inc(x)` changes `x`); the exact answer is each
  argument's conversion on the call record (step 8), which these rewrites run too early to
  read. *Numbers:* `stress/yield-for` pins twelve shapes - ten of a `yield`, two of a
  `suspend`, by range and by list pointer - in both configurations of the loop, every line
  computed by hand; the previous compiler crashes on its first. On the compiler's whole tree
  the previous compiler and this one differ in those 38 lines, no others. The other 41
  goldens are byte-identical; the corpus is **183** cases. *Found on the way - four
  rejections, all older, none a wrong answer, each with its workaround in
  `impl_specs/async.md` and `docs/state-of-the-field.md`:* a container argument to a
  `suspend fun` is handed to the factory by value where it declares a pointer (`C2664`; a
  pointer parameter works, and the case uses it); a suspension in a condition is rejected
  with a report that points into the prelude; a boxed machine cannot be stepped; a generator
  over a generator declared after it names a class the emitter has not defined yet. Verified:
  `bun tools/iterate.js --full` - **183/183**, then **183/183 with the walk and the verifier
  on**, the fixed point, the published bootstrap refreshed.

- **A view yielded out of a temporary is kept: a `yield` is the definition of one more
  field.** Found in the correctness review that followed the previous entry - by the primary
  agent's own reading of the rule, and confirmed independently by a second reviewer with a
  sibling shape. The address rule (`yldHeldSlots`) asks whether a *field* holds a slot's
  address, and read only the stores the body makes. One store is made after the walk: a
  `yield`'s value goes to the machine's `current`. So `yield spanOf(listOf(i, i + 10))`, the
  list in one slot and the span in another, left `current` holding the address of a local of
  a step that had returned: a probe of it crashed its consumer, and `stress/yield-span`
  answers `0:128 1:128 2:128` for `0:10 1:11 2:12` on the previous compiler. Older than the
  previous entry (the `4af373a` compiler does the same). *The fix:* `yldDefinitions` reads a
  `yield` as the definition of one more field (`yldStoredName`, a name no source can
  declare), and the worklist starts from it; what it stores is followed like any copy, and
  what that was made from is kept. *Numbers:* `stress/yield-span` pins five shapes in both
  configurations of the loop - a list made in the loop, a slice of it, a call's result, two
  loops deep, and the `while` form, whose list was a field all along - every line computed
  by hand; four of the five crash or answer wrong on the previous compiler. The corpus is
  **184** cases. On the compiler's whole tree the previous compiler and this one emit the
  same bytes (no generator in it yields a view of a slot). *Two shapes near it, recorded and
  not fixed, each with its workaround in `impl_specs/yield.md`, `impl_specs/async.md` and
  `docs/state-of-the-field.md`:* a view yielded from a *literal*
  (`yield spanOfStr("wxyz")`) - there is no slot to keep, because the storage is the IL
  frame's (`_sm_base<n>`), made after the rewrite; and a `suspend fun` returning a view of
  its own storage - the caller copies the result out and releases the task, so it is dead on
  arrival whatever the task kept it in (the borrow rule, not a slot question). *Checked and
  holding:* a generator that also awaits is refused (the task lowering refuses a body that
  yields), through a plain call and through a lambda alike, so the liveness rule's empty
  await table is sound. *Also corrected:* the refusal of a body that both yields and awaits
  justified itself with "a `for` machine is a local and cannot cross a suspension", which
  the previous entry made untrue; it says what the restriction is (a `yield` returns to the
  consumer, an await to the scheduler). Verified: `bun tools/iterate.js --full` -
  **184/184**, then **184/184 with the walk and the verifier on**, the fixed point, the
  published bootstrap refreshed.

- **An enum's `toInt()` reads through a pointer to the enum too.** Found by the
  correctness review of the five commits above (a second reviewer, reading each against
  its own claim). "On any receiver" had one receiver left out: a pointer to the enum
  itself. `receiverIsValue` reads the enum through the pointer (`semPointee`) and takes the
  value path, and the value of `p: *Color` is the pointer - `static_cast<Int>(p)`, C++
  error `C2440`, as before that commit and since. `p.c.toInt()` compiled; `p.toInt()` did
  not. The emitter's arm reads the receiver's own type now: through a pointer, the value
  is what it points at - on the IL path and on the syntax path alike, since a static's
  initializer is spelled from syntax. *Numbers:* `stress/enum-toint` pins four shapes more
  - a pointer to a member, a pointer into a span (`atPtr`), a pointer a function answers,
  and a static's initializer through a pointer - seventeen lines computed by hand; the
  previous compiler fails the case in C++. The corpus is **184** cases, and on the
  compiler's whole tree the two compilers emit the same bytes. Verified: `bun
  tools/iterate.js --full` - **184/184**, then **184/184 with the walk and the verifier
  on**, the fixed point, the published bootstrap refreshed.

- **The liveness rule reads a compound assignment's target.** The second reviewer's
  finding on the two slot-to-field rules (three entries above), latent: `yldWholeWrite`
  names the target of any assignment as a whole write, and `yldReadSlots` then did not
  read it - but `x += e` and `i++` (one statement in the parser) read what they write, so
  a slot written before a suspension and read only by a compound assignment after it
  would have stayed a local. *Counted, not assumed - and the first count was wrong.*
  A print in the new branch keyed on `Op != "="` reported four hits in
  `stress/yield-for`: the assignments the short-circuit lowering writes with no `Op` at
  all (`linAssign`), which the extraction's own predicate (`isCompoundAssignOp`) calls
  plain. With that predicate: no compound assignment takes a slot for its target
  anywhere - the compiler's own tree and all 184 cases, in both configurations - while
  the same print with the slot restriction lifted fires 164 times in the corpus, all on
  declared locals. So the hole is unreachable as the tree stands, and closed before
  something reaches it. The walk reads the target of a compound assignment now; the
  compiler's own emission is byte-identical under both compilers. Verified: `bun
  tools/iterate.js --full` - **184/184**, then **184/184 with the walk and the verifier
  on**, the fixed point, the published bootstrap refreshed.

- **A literal a call takes by address is a field of the machine or the task (step 10 of the
  linear-form plan, its first commit).** A view yielded from a *literal* - `yield
  spanOfStr("wxyz")` - compiled, and the consumer read `4` and then whatever was in the
  frame. On record as known and not rejected; repaired now. *The hole is wider than the
  plan wrote it.* Four programs were run on the tree's compiler before anything was built:
  the literal in the `yield`'s own value, the literal through a declared local of the view
  (a field all along, viewing the literal's storage), a view of the literal *held across a
  suspension* in a `suspend fun`, and the task's returned view - the first three read a dead
  frame, each. *What says a literal gets storage:* the IL's frame makes a local of the step
  for one shape of argument, a literal bound to a pointer-typed parameter
  (`convertArgument`), and the callee's declaration spells which positions those are. So the
  test is by signature (`yldArgumentAddressed`): some declaration of the callee's name takes
  the position as a pointer, or nothing declares the name. It asks for no type, so nothing in
  it needs to know what a view is. *The binding:* before the fields are collected, both
  rewrites bind every such literal in the body to a declared local ahead of its statement
  (`yldBindAddressedLiterals`, `_sm_yld<n>`), and a declared local is a field by the rule
  that already existed. It is bound where its statement is, at any depth: the plan's default
  was to refuse this shape too, on a probe that bound the *slot's* definition as a
  top-level declaration - right for the plain shape, and the loop's did not compile
  (`C2065`) - and the binding of the literal's argument, made in place, is what the loop
  pinned as right (inside a loop, two loops deep behind a condition, both configurations).
  *A third miscompile, found because the repair reached it:*
  `stress/spawn` failed under the binding, and the previous compiler fails the same way with
  no literal - `val k: Int = 3; tasksSpawn(workTask(k))` answers `1 2 0 done`. The lowering's
  slot for a factory's handle had no type (the factories are declared after the program's
  facts are collected), kept its initializer, and was hoisted above the dispatcher with it:
  the call ran at the top of every entry, before the statement that sets `k`. The slot takes
  the factory's type (`tskFactoryHandleType`) and splits like any typed slot. *The trace:*
  `--diagnostics lowering` now covers a body that becomes a machine or a task. *Numbers:*
  `stress/yield-span` ten shapes (the literal at the top of a body, inside a loop, two loops
  deep behind a condition, through a declared local, bound by hand), `stress/yield-for`
  thirteen, `stress/spawn` a local's
  value - each failing on the previous compiler in both configurations; the corpus **184**,
  no golden moved; the compiler's whole tree emitting the same bytes under both compilers,
  with the walk as without. Verified: `./build.bat --release`, `bun tools/stress.js` -
  **184/184**, then **184/184 with the walk and the verifier on**. *Not verified, and owed
  when the commit reaches `main`:* the published bootstrap. The amalgamation is 114,947
  lines against the published 114,233, so the file moves; it was not refreshed from the
  branch (a second session held the main checkout and the sibling checkout), and the fixed
  point is checked both ways after the refresh there. Until then `bun tools/bootstrap.js`
  reports the published file stale, as it is.

- **A `suspend fun` does not return a view of its own storage (step 10 of the linear-form
  plan, its second commit).** `return spanOf(listOf(n, n + 1))` compiled, and the caller read
  `1 1` for `7 8`: it takes the result out of the task and then releases the task, so a view
  of the task's storage is dead on arrival whatever field kept it. On record as known and not
  rejected; the compiler's report now, at the `return`, naming the two ways out. *The rule
  reads every value by the type the type pass gives it* (`semTypeOfExpr`, one expression under
  the body's names): a value holding an indirection - a view, a pointer, a handle, read out of
  a name or out of a part of one - reaches storage of its own, and where it points is asked of
  the name's definitions; anything else is where the place is, and a callee reading through
  it is lent that storage. *Corrected before it was built:* the first cut read every local of
  the task as its storage whole, and a probe found it refusing a right program - `val box =
  Box(spanOf(xs)); return box.view`, `xs` a pointer parameter, `1 2` on the previous compiler -
  the natural "split the caller's text, return one piece". The typed rule reads what the first
  cut could not, too: a view handed to a callee by value (which read a dead frame under the
  first cut), a store into a name through a method with arguments (by those arguments), a
  callee the name is handed to by address, and a method of a class the program declares. With
  it two repairs to the signature test (`yldArgumentAddressed`): a call's result at a pack
  position is taken by address, not copied, and arguments packed beyond the parameter are by
  value. *Measured:* thirty-seven throwaway shapes, each transpiled, compiled and run under
  the previous compiler and this one - seventeen that read a dead frame are refused at their
  `return`, thirteen that were right build and answer what they did, seven are another
  question's. *The seven, recorded:* a view *inside* what a task returns (`Opt<Span<Int>>`, a
  data class's field) is not read - the declared return type is not a view - and nor is a
  plain function's, which is the borrow rule's hole in every function (`impl_specs/async.md`);
  a `for` over a generator cannot be written in a `suspend fun`; and **a machine kept in a
  local of a `suspend fun` does not build** (`C3646`: the field is typed, and every task's
  struct is emitted before every machine's) - a right program, found here and recorded for
  step 12. *Pinned:* `stress/diagnostic-task-view`, `-local`, `-literal`, `-stored` and
  `-by-value`, each a program that transpiled on the previous compiler; `stress/task-view`
  nine shapes, all answering the same under the previous compiler. *Numbers:* the corpus
  **190**, no golden moved; the compiler's whole tree emitting the same bytes under both
  compilers, with the walk as without; the amalgamation 116,019 lines, 1,072 of them this
  walk's. Verified: `./build.bat --release`, `bun tools/stress.js` - **190/190**, then
  **190/190 with the walk and the verifier on**. The published bootstrap moves as with any
  change to the compiler's source; it is refreshed where the commits land, as the entry above
  says of the first commit's.
- **A container argument to a `suspend fun` builds (step 11 of the linear-form plan).**
  `suspend fun sizeOf(text: Str)`, called `sizeOf(s)`, did not compile: the factory takes the
  callee's parameters as the borrow rewrite left them (a container the body only reads is a
  pointer), and the task rewrite built its call from the argument nodes as they stood,
  converting nothing - so a `Str` reached a `Str*` (`C2664`), a packed call reached one
  parameter as three arguments (`C2660`), and nothing was ever copied. *The reading, which
  corrected the plan's default:* every conversion is made per call from the callee's
  declaration, and the factory has none the lowering can read - it is registered in the
  emitter's table after the facts are collected. The task rewrite already made a lowering's
  slot named in a suspension a field, and an ordinary borrowed call in a task already took a
  *field's* address; the factory call was the one call that never asked. And the runtime draws
  the line: an awaited child holds its caller while it runs, so borrowing into it is sound; a
  spawned child is parentless, so a container it reads must be a copy. *The rule*
  (`TskMachinery.factoryArgument`, `src/linear/Task.kt`): a pointer parameter gets the address
  of a place rooted at a field of the caller's task, or at a static; anything else is copied
  into a field of its own first. By value the argument stays the callee's copy. A pack is the
  compiler's report at the call. And the constant-parameter fold declines a parameter the body
  writes (`cpParamWritten`), which is what had refused a writing callee its own assignment
  (`cannot assign to val 'text'`). *Read in the emitted C++*, since the risk was a repair that
  builds and is wrong: every factory call takes `simse_addressOf(this->_sm_f<n>)` or
  `&<static>`. *A slip caught before it landed:* an index named `at` shadowed the suspension's
  number, and `--verify-il` refused the misnumbered labels ("a jump to `LT1`, which the body
  never defines") - right by coincidence for a one-argument call. *Numbers:* twenty-four
  throwaway shapes; `stress/task-argument` and `stress/diagnostic-task-pack` new; the corpus
  **192**, no golden moved (nothing the change alters could build before); the compiler's whole
  tree emitting the same bytes under both compilers; the amalgamation 116,417 lines. Verified:
  `./build.bat --release`, `bun tools/stress.js` - **192/192**, then **192/192 with the walk
  and the verifier on**.

- **A machine in a `suspend fun` builds, and so does a generator over one declared after it
  (step 12's first commit of the linear-form plan).** A task keeps a machine as a field by
  value - one declared in a local, one a `for` iterates, one a lowering's slot a call reads by
  address - and the machine's class was written where *its* function stands on the prototype
  pass. A task declared before the generator it held named a class C++ had not seen (`C3646`,
  from the emitted file, no report of the compiler's, and no way out in the source when the
  machine was a module's); so did a generator declared before the one it looped over, the
  field page's own row. *The first move was the count*, as the plan asks of a repair that
  could move goldens: read from the emitted C++, the tree (its own roots) has 143 structs, 13
  machines and no task; the corpus has 34 task structs and 23 task fields of machine type,
  all in `stress/yield-for` and each already after its machine; no file has a by-value field
  naming a later struct, and a stable dependency order prints every one as it stands. So the
  repair moved no golden and no byte of the tree. *The rule* (`Emitter.structWaits`,
  `src/codegen/CgEmitFn.kt`): a struct goes after the structs its fields name by value - on the
  prototype pass one whose machine a later function writes waits, is written once that
  function has been, and again while one written is what another waits for (`chain` for
  `outer`, `outer` for `inner`). What still waits at the pass's end names a machine the pass
  never writes, and is written there for C++ to refuse by name as it would have: nothing can
  come out wrong that compiles. One rule serves both structs, which the count's probes added:
  the sibling was the same hole. *Read in the emitted C++:* against the previous compiler's
  file, three struct entries moved and nothing else. *Found by the case's first cut, and
  recorded as the next right program:* a linq call on a machine the task *holds* reaches the
  call a pointer deep (`_SmIter = M*`, `C2664`); the case reads its machines with a `for`
  instead, and `.toList()` on a `..Int` machine is the "resolves to nothing" report of the
  step's next item, not a right program. *Numbers:* `stress/task-machine` new; the corpus
  **193**; the amalgamation 116,720 lines; the `prototypes` step 18 to 22 ms against 19 to 23.
  Verified: `./build.bat --release`, `bun tools/stress.js` - **193/193**, then **193/193 with
  the walk and the verifier on**; no golden moved; the tree byte-identical under both
  compilers.

- **A linq call on a machine a task holds builds (step 12's second commit of the linear-form
  plan).** With a machine in a task's field building, `val m = ptrGen(ys)`, a suspension,
  `m.toList()` was refused one step later, by C++ (`C2664`): the receiver slot is the
  field's *address*, typed `M*`; `ilCallNode` reads through it for the call's argument ("a
  machine behind a pointer"), and `attachMachineCallArgs` attached that same slot's type as
  the call's `_SmIter` argument - the pointer, where the template takes the class. In a plain
  function the same call always built (the local's slot is typed the machine itself). *The
  first move was a reading*, which also corrected the plan's own step 8 note that "no template
  arguments are attached" for a pointer-to-machine receiver: they were attached, wrongly.
  *The rule* (`src/codegen/IlSlot.kt`): `attachMachineCallArgs` reads the slot type through a
  pointer whose pointee is a machine - `ilCallNode`'s own condition - and nothing else. *Read
  in the emitted C++:* `ns1_toList<Int, ns2_ptrGen_yieldable>(simse_addressOf((*
  simse_addressOf(this->_sm_f2))))` - the class for `_SmIter`, on the argument as before.
  *Numbers:* `stress/task-machine` gained `held: 4` and `slotLinq: 3` (the machine a module's
  function made, in a lowering's slot); the corpus **193**, no golden moved; the tree
  byte-identical under both compilers; the amalgamation 116,736 lines. Verified:
  `./build.bat --release`, `bun tools/stress.js` - **193/193**, then **193/193 with the walk
  and the verifier on**.

- **A container handed to a spawned task is a copy the child owns (step 12's fourth commit of
  the linear-form plan).** `tasksSpawn(sizeOfTask(s))`, with `suspend fun sizeOf(text: Str)`,
  was refused by C++ (`C2664`): the factory takes the borrow rule's pointer, and the source
  passes a value. That was the sound side - a spawned child is parentless, so nothing keeps
  the spawner alive for it - but the copy had no way in. *The first move was the count:* ten
  source-level factory calls in six files, every one a scalar or a pointer the program wrote
  itself; none a container by value, no emission golden with a task struct, none in the tree.
  *The rule* (`Emitter.emitTaskTwin`, `src/codegen/CgTask.kt`): a factory the program spells
  itself - `collectProgramNames` has the name before any rewrite does - gets a twin overload
  taking the borrowed containers by value (pointers to `Str`, `List`, `Array`, `Dictionary`;
  never a view, whose copy still looks into the original's). Each is copied into a field the
  task owns (`_sm_own<n>`), the borrowed field is pointed at the copy, and C++ picks the
  overload by the argument: by value the twin, by address the original, which is the
  programmer's own pointer. An awaited call never spells the factory and is emitted as it
  always was - the corpus's five task cases byte for byte. *Read in the emitted C++*, since
  the risk was a repair that builds and reads a dead frame: the struct's two owned fields
  beside the borrowed pointers, the twin's `task->_sm_own0 = text;` and
  `task->_sm_f0 = simse_addressOf(task->_sm_own0);`. *Found on the way, cause unread:* a
  *plain* `main` that awaits a task which spawns a child and then calls `tasksDrain()` never
  returns, before this change and with a scalar; a suspending `main` runs it. *Numbers:*
  `stress/task-spawn-copy` new (a plain function enqueues and returns; `child: alpha 6`); the
  corpus **195**, no golden moved; the tree byte-identical under both compilers; the
  amalgamation 117,099 lines. Verified: `./build.bat --release`, `bun tools/stress.js` -
  **195/195**, then **195/195 with the walk and the verifier on**.

- **A member call on a machine that resolves to nothing is the compiler's report (step 12's
  fifth commit of the linear-form plan).** `flags(xs).toList()`, with `flags` a `..Bool`
  machine: `toList` is declared on `Yieldable<*T>` alone, so on this receiver it resolves to
  nothing - and the emitter's arm for a machine receiver whose callee resolves to nothing was
  the generated surface, and never looked at the name. Any member call on a machine was
  spelled `advance(&m)` or `tryAdvance(&m, ...)`, for C++ to refuse (`C2679`; `T=Bool` and
  `C2672` for the same shape from a program's own generator). *The first move was the count:*
  a print in the arm, over the tree and the whole corpus in both configurations - `advance`
  with no argument, seven times; `tryAdvance` with one, 1,044 times and 464 with the walk;
  and no other name. *The rule:* `MachineStep` joins `IlCallSurface`, decided in
  `ilCallSurface` by name (`advance`, `tryAdvance`) and by the receiver being a machine, for
  a call built from the IL and for one spelled from syntax alike; the arm requires the stamp,
  and what has none is refused at the call - *no member `toList` on a machine that yields
  `Bool` (a machine's own members are `advance` and `tryAdvance`; the linq methods take one
  that yields through a pointer, `..*T`)*. *Numbers:* `stress/diagnostic-machine-member` and
  `-local` new; the corpus **197**, no golden moved; the tree byte-identical under both
  compilers; the amalgamation 117,149 lines. Verified: `./build.bat --release`, `bun
  tools/stress.js` - **197/197**, then **197/197 with the walk and the verifier on**.

- **A `suspend fun` has no value: naming one as a value is the compiler's report (step 12's
  sixth commit of the linear-form plan).** `applyIndirect(leaf, 7)`, with `fun
  applyIndirect(f: () -> Int, n: Int)` and a `suspend fun leaf()`: `leaf` lowers to a task,
  and no function of its name is left to call, so the program transpiled and C++ refused the
  name (`C2065: 'ns1_leaf': undeclared identifier`). *The plan's default was misdirected:*
  a report on "an indirect call in a body colored as suspending" would not have fired on the
  plan's own example, whose indirect call is in a plain body. What is wrong is one step
  earlier - a `suspend fun` named where a value is expected - and that is where no indirect
  call can be hidden. *The rule* (`asyncRefuseAsValue`, `src/codegen/CgTask.kt`): once the
  suspending names are known, `collectAsync` walks the program and refuses such a name that
  is not a call's callee, at that use - unless the type pass gives it another type, so a
  local that shadows the name stands. The run is the count: no program of the tree, the
  corpus or the two task examples names a suspending function as a value. *Numbers:*
  `stress/diagnostic-task-value` new (`main.kt:17:42`, at `leaf`); the corpus **198**, no
  golden moved; the tree and both task examples byte-identical under both compilers; the
  amalgamation 117,265 lines. Verified: `./build.bat --release`, `bun tools/stress.js` -
  **198/198**, then **198/198 with the walk and the verifier on**. With it step 12's two
  wrong programs are the compiler's reports and its three right programs build; a pack to a
  `suspend fun` is the step's item left.

- **A packed call to a `suspend fun` builds: the list is made in a field of the caller (step
  12's seventh commit of the linear-form plan).** `totalOf(1, 2, 3)`, to a callee taking
  `List<Int>`: the factory takes the callee's parameters, and the pack is one fresh list,
  which the callee reads when *its* task runs - so it could not be a local of the caller's
  step. It reached C++ as three arguments for one (`C2660`), then was the compiler's report.
  *The reading:* the rewrite already hands a field's value to a factory (step 11), so a pack
  needs only the list made in a field of the caller's task before the factory call.
  *The rule* (`suspension`, `src/linear/Task.kt`): `this->_sm_arg<n> = listOf(elements...)`,
  a statement shape the rewrite emits for every declared local - the elements lowered like
  any argument, the list typed as the callee's own parameter - and the place handed on as
  `factoryArgument` ends: the field's address for a pointer parameter, the field itself for
  a value one. *A slip caught in the emitted C++:* the place was first passed through
  `factoryArgument`'s front door, which lowers its argument once more - and a `this` member
  node is the rewrite's final shape - so it came out `this->._sm_f6` (`C2059`). *Numbers:*
  `stress/task-pack` replaces the diagnostic case (a pack of literals, of a local, inside a
  suspending caller, to a callee that writes its list, and a list passed whole as the
  control); the corpus **198**, no golden moved; the tree and the four task cases
  byte-identical under both compilers; the amalgamation 117,421 lines. Verified:
  `./build.bat --release`, `bun tools/stress.js` - **198/198**, then **198/198 with the walk
  and the verifier on**. With it step 12 is in: its three right programs build, its two
  wrong ones are the compiler's reports, its stale record is pinned.

- **The `time` topic reads the finishing's loop (step 13's first commit of the linear-form
  plan).** The finishing is the largest of a body's stages, and its loop - four stages run
  again and again to almost no effect - could be read only by probes that patched functions
  by text. *The rule* (`linFinishReport`, `src/linear/SimplifyNames.kt`): beside the
  lowering's rounds, the `time` line carries the loop's rounds over its bodies and the most
  one body took; each stage's runs and the runs that changed something; and the four
  stages' time (the hoisting, the peephole, the flattening, the optimizer). The counters are
  unconditional; the clocks run only under the topic, and the finishing reads 1,600 to
  1,631 ms under either compiler. *Read on the tree, the compiler's own roots:* 4,361 rounds
  over 1,949 bodies, the most 3; hoisting 4,361 runs and 1,889 moved, peephole 4,361 / 523,
  flattening 4,361 / 1,319, optimizer 4,361 / 1,322; hoisting 102 ms, peephole 146,
  flattening 266, optimizer 737 - of 1,251. With every module, 4,669 rounds over 2,108
  bodies: the same 2.2 rounds a body as the plan's own 4,524 over 2,046. Every stage runs
  once per round in today's loop, which is what the schedule (the step's second commit)
  changes. Verified: the emission byte-identical under both compilers, with the walk as
  without (117,631 and 118,680 lines); `bun tools/stress.js` - **198/198**, then **198/198
  with the walk and the verifier on**.

- **The finishing's loop runs a stage again only when what it reads moved, or its guard
  stopped it (step 13's second commit of the linear-form plan).** `linFinishForEmissionInner`
  (`src/linear/SimplifyNames.kt`) used to run all four stages on every round until a whole
  round moved nothing. Hoisting now runs once up front - it moves declarations to the top, and
  nothing after it makes one, and its own change does not keep the loop alive - and each of
  the peephole, the flattening and the optimizer runs on the first round, then again only when
  another moved since it last ran or its own guard stopped it before it settled. *Three-valued
  progress* (`LinProgress` in `src/linear/Linear.kt`: `Unchanged`, `Settled`, `Bounded`): both
  `linOptimizeBody` (`src/optimizations/Optimize.kt`) and `LinSimplifier.run` (via
  `LinSimplified`) now report when the 16-round guard ended them while still moving, so a
  bounded stage runs again even if nothing else moved (preserving `uiKey`'s fold in
  `modules/minui/tree.kt`). The other two callers (`emitMachine`, `linLowerForEmissionInner`)
  are updated to treat `Bounded` as *again* and stay unchanged otherwise. The stashed
  `wip: in-place simplifier` was inspected read-only and left untouched for its owner. *Read,
  both release builds alternating on one input:* compiler roots (five pairs, 1,949 bodies) -
  finishing 2,229 to 2,247 ms to **1,858 to 1,871** (-17.0%), body stages together 4,757 to
  4,814 to 4,391 to 4,421 (-8.3%); rounds 4,362 to 3,356 (most 3 to 2); runs hoisting 4,362 to
  1,949, peephole 4,362 to 3,356, flattening 4,362 to 3,271, optimizer 4,362 to 2,473. With
  every module (three pairs, 2,108 bodies) - finishing 2,340 to 2,361 ms to **1,948 to 1,957**
  (-16.9%); rounds 4,670 to 3,597 (most 3, with `uiKey`'s one bounded re-run: optimizer 4,670
  to 2,645). Verified: emission byte-identical under both compilers across compiler roots
  (117,701 / 118,750 lines) and every module (126,007 / 126,990 lines); `bun tools/stress.js`
  - **198/198**, then **198/198 with the walk and the verifier on**.

- **The optimizer's inner loop runs a pass again only when what it reads moved, and reports
  its written facts up to the finishing loop (step 13's third commit of the linear-form plan).**
  A throwaway probe on the 13.2 compiler showed round 2+ inside `linOptimizeBody` costing
  158 ms on compiler roots (14.4% of finishing) and 181 ms on all modules (15.4%) - driven by
  `mergeLocals` moving last in round 1 (1,307/2,499 calls) and triggering a full round 2 of all
  eight passes plus round 2 of `peephole` and `flattening` with zero hits on `mergeLocals`-only
  bodies. *The rule:* `Optimize.kt` defines a reads/writes bitmask table (`EXPR`, `USE`, `DEF`,
  `JUMP`, `LABEL`, `STMT`, `RENAME`) over all eight passes; `linOptimizeBody` runs all passes in
  round 1, then only passes whose read bits were written since they last ran, returning
  `LinOptResult(progress, written)` (preserving `Bounded` when the 16-round guard stops with any
  pass pending). `MergeLocals.kt` sets `linMergeDroppedInBody` only if a dropped bare `VarDecl`
  sat past the leading declaration prefix (so leading-prefix drops write `RENAME` only, while a
  body drop also writes `STMT`). `linFinishForEmissionInner` wakes `peephole` on
  `JUMP | LABEL | STMT` and `flattening` on `JUMP | LABEL`. *Read, alternating release builds:*
  compiler roots (five pairs, 1,953 bodies) - finishing 1,813 to 1,858 ms to **1,557 to 1,582**
  (-14.8%, median -273 ms), optimizer 913 to 941 to **667 to 675** (-27.6%), flattening runs
  3,279 to 2,576, body stages together 4,284 to 4,409 to 4,046 to 4,100 (-6.2%). With every
  module (three pairs, 2,112 bodies) - finishing 1,968 to 2,049 to **1,655 to 1,671** (-15.7%),
  optimizer 999 to 1,017 to **717 to 720** (-29.1%), rounds 3,605 to 3,519 (most 3 to 2).
  Verified: emission byte-identical under both compilers across all four configurations
  (compiler roots 117,925 / 118,974 lines; every module 126,231 / 127,214 lines); `bun
  tools/stress.js` - **198/198**, then **198/198 with the walk and the verifier on**.

- **The expression folds read a statement before they rebuild it (step 13's fourth commit of
  the linear-form plan).** `foldExprsUnder` returns every node it visits by value, so a body
  with nothing to fold paid for a copy of every expression in it: on the compiler's own roots
  `foldAll` read 179,949 statements in a compile and had something to fold in 57. Each rule is two
  functions now (`FoldExprs.kt`, `FoldGlobals.kt`, `PassFoldArith.kt`, `PassFoldCompare.kt`,
  `PassFoldToString.kt`, `PassFoldConst.kt`): its condition, read without building, and the node
  it builds once the condition holds. `foldHasWork` walks a statement through pointers asking
  the conditions; `foldExprsInList` and `linFoldConstBody` send only a statement with
  something to fold through the walk that rebuilds. The read is exact - a rule folds a node
  only for literals that node already holds, and the walk is bottom-up - so the emission is
  byte-identical. *Read* (throwaway instrumentation): 179,949 statements read in 43 to 45 ms
  on the compiler's own roots and 57 rebuilt; 197,025 and 436 with every module. *Seven
  alternating release pairs, 1,961 bodies:* the optimizer 414 to 428 ms to **319 to 337**
  (-22%) on the fast cores and 1,500 to 1,576 to 1,164 to 1,215 on the slow ones; the finishing
  -6 to -15% a pair (median -9.6%); no run count moved. Verified: the emission byte-identical
  under both compilers in the four configurations (118,145 / 119,194 / 126,451 / 127,434
  lines); `bun tools/stress.js` - **198/198**, then **198/198 with the walk and the verifier
  on**. *Found and set aside:* with each statement's folds written back (the latch
  `impl_specs/fold-math.md` makes fresh per child) the emission moves - a dozen places, all
  folds the old order lost - which is a commit of its own.

- **A file-level variable is no longer folded past a class's member function.** The analysis
  that decides which names are constant (`src/optimizations/FoldGlobals.kt`: a name is its
  literal only while nothing writes it, takes its address, binds it, or passes it to a function
  with a handle parameter) walked a module's top-level functions alone, so a *member* function's
  write, a member's parameter or local that shadowed the name, and a name handed to a member
  function through a pointer parameter were all invisible - and every read of the name became
  its initial literal. Three shapes answered wrong on the compiler before the fix: `late =
  late + 1` in a member emitted `ns1_late = 1;` (`0` where the program says `2`); a parameter
  and a local named like a constant read as the constant (`return budget + budget` emitted
  `return 6;` for a parameter of `7`, and a local of `50` answered `3`); and `box.setAt(score)`
  handed the callee a temporary's address (`0` for `5`). Found by a timing probe for step 13's
  fifth candidate, whose own counter read `0`. *The rule:* one walk over the whole module -
  every function's body, a class's member functions included, and a file-level initializer -
  marks bound names, writes, addresses and borrows; the handle table takes every function at
  any depth; and the borrow rule reaches a member call. The analysis stays by name over the
  whole program (one binding anywhere retires the name everywhere), which is why it had been
  hiding: `x.toString()` marks a name addressed and a name passed to any function with a
  pointer parameter marks it borrowed, so the first probes printed the right answer by
  accident. `stress/statics-member` pins the three shapes with expectations computed by hand,
  the previous compiler answering `late: 0` - and the fold that still reaches a member
  (`return 4;`), with an emission golden; the corpus **199**, goldens **43**. The compiler's
  own emission is byte-identical under the fix (118,108 lines; its sources never hit the
  hole). Verified: `bun tools/stress.js` - **199/199**, then **199/199 with the walk and the
  verifier on**.

- **The flattening's jump-name collection stays as it is (step 13's fifth candidate, ended by
  the stop rule).** `flattenPass` (`src/linear/Simplify.kt`) collects the jump names of every
  item of every list, and only `linSpliceIsSafe` reads them, for the items before a block that
  holds a declaration. *Read* (a throwaway instrumentation): the whole collection costs 36 to
  46 ms on the compiler's own roots - 383,704 items in 37,563 lists - and 46 ms with every
  module, 4% of the flattening and 1.2% of the finishing; a lazy collection would still need
  102,303 of the items (27%), so under 1% of the finishing is to be had where the plan's stop
  rule is 3%. Not built. (The probe's first reading said 0 ms - its counter was folded to its
  initial literal by the hole closed just above.)

- **The fold walk writes back every statement's folds (the linear-form plan's commit after
  step 13).** `foldExprsUnder` (`src/optimizations/FoldExprs.kt`) kept one `changed` flag for a
  whole statement list: once set it stayed set, nothing visited later was rebuilt, and one run
  folded one statement's expressions - the latch `impl_specs/fold-math.md` had already learned
  to make fresh per child for its own walk. It cost code and not answers: `mergeLocals` runs
  later in the same optimizer round and could merge a temp into another *before the constant
  the temp held was folded*, and a name written twice is out of `foldConst`'s reach for good.
  So `return 0 - 1` in a block of its own emitted `_sm_expr5 = -1; return _sm_expr5;`, and
  `value < (0 - 2147483647)` emitted `value < digit` (`Str.toInt`). *The rule:* on return
  `state.changed` says whether that one subtree folded - a child, or the node itself - and the
  parent reads it before it visits the next child; one run folds everything the list holds.
  `stress/fold-walk` pins both shapes with an emission golden (the previous compiler fails it
  on its first `return -1;`). *What moved:* on the tree 12 places with the compiler's own
  roots and 13 with every module (40 and 43 lines, 10 and 11 fewer) - `Str.findFrom`,
  `Str.lastIndexOf`, `Str.toInt`, `uiHitTestNode` and the two pass tables - every one a
  literal that arrived after a merge; six goldens moved (`collections`, `lambda-infer`,
  `minui-layout`, `objects`, `plain-ext-call`, `strings`), every line of them one of the two
  prelude shapes and none of a case's own code. The one body that reached the optimizer's
  guard (`uiKey`) no longer does (with every module the optimizer runs 2,658 times for
  2,659). Time is within the noise of a machine in use, and no count of the outer loop moved.
  *Found, and left:* a constant spelled over three statements can still stop at two -
  `foldConst` leaves an operation between literals that only `foldAll`'s next round folds, and
  `mergeLocals` runs first. Verified: `bun tools/stress.js` - **200/200**, then **200/200
  with the walk and the verifier on**; the corpus **200**, goldens **44**.

- **A file-level variable's initializer is a body (the linear-form plan's step 14).** It was
  spelled from the syntax alone (`emitStaticInit` called `expr` on the initializer), which
  gave it none of the lowering a body gets - `unsupported: a lambda outside a closure
  construction` at a lambda, `unsupported: construct a union class in a 'var'/'val'
  declaration` at a union class's construction - and which was the one path left asking the
  call rule a second time, with the emitter's tables (`callSurfaceFromSyntax`). *The count,
  first:* the compiler's own roots hold 97 initializers (55 with a call or a construction,
  38 literals, 4 other), the corpus 42 (17, 17, 8), and none holds a lambda. The default had
  guessed the ones with no call might be cheaper left as they were; it is the other way
  round - a literal and a name are byte-identical from the IL, and a call's value goes
  through a declared temporary (a call's result stays one, step 5) - so all go through.
  *The build:* each file's initializers are the statements `name = initializer`
  (`cgStaticInitStmt`), run by `cgStaticInitBody` through the lowering, the type pass, the
  finishing and `emitBodyAt`, on a declaration made for the body (the destructor's is the
  precedent), spelled in a block of its own inside `simse_initStatics()`. *The block is
  load-bearing:* a first cut used the function's own scope, and the compiler could not
  compile itself - each body numbers its temporaries from the first, so `Bool _sm_base1`
  met `List<Str> _sm_base1` (39 bodies on the tree). *Three holes the pin opened*
  (`stress/statics-init`): a lambda written into a static had no type to convert into -
  `assign`'s static arm hands it the static's declared type (`staticTypeNode`) as a local's
  arm hands the slot's; a call through a static of callable type was spelled by bare name
  and C++ refused it (`C3861`, on main too) - the extraction reads the value into a slot
  (`ilCalleeIsCallableStatic`); and `collectSretFns` kept every name an initializer mentions
  by value - 15 functions on the tree take the out-parameter ABI now. *Gone:*
  `callSurfaceFromSyntax`, `Emitter.callSurface` (a probe found no member call left without
  a record, in the corpus and the tree, either walk), `listLiteralText` and
  `listLiteralType` (part 6's syntax spelling of the literal; the `Pack` spells it),
  `sretMarkAllNames`. *Found, and left:* `expr` still spells by name the call nodes the
  emitter builds itself (1,489 on the compiler's roots: constructions 1,322, the `Res`/`Opt`
  arm builders 161). *What moved:* on the tree 44 hunks, 144 lines out and 341 in - the pass
  100 to 282 lines (39 blocks; 43 stores byte-identical, 55 through a temporary) and the 15
  signatures; six goldens (`borrow-provenance`, `escape-params`, `global-ptr-list`,
  `minui-layout`, `pure-function`, `statics-member`), every line the block or a call's
  temporary. *Time:* nine pairs at parity (wall medians 13,224 against 13,095 ms on a
  machine in use); 39 bodies more. Verified: `bun tools/stress.js` - **201/201**, then
  **201/201 with the walk and the verifier on**; the corpus **201**, goldens **45**; the
  bootstrap 118,193 lines.

- **`SpanOf`: the span conversions are one operation (the linear-form plan's step 9, its
  first commit).** `spanOf(c)`, `spanOfArray(c)` and `spanOfStr(c)` were spelled as calls
  and recognized by name - 1,800 `Call` ops on the compiler's own roots, 11% of its 16,340
  calls, each on an `Addr` of what it borrows. They are `SpanOf dst, method, src` now: the
  operands the call had under their own opcode (`LinearFormSig.kt`: the row, the dump,
  `ilWritesDestination`), spelled by the emitter through the arm `Call` takes, so the
  emission is byte-identical - the tree plain and with the walk (118,380 lines), the 130
  corpus cases that emit and the reports of the 71 that do not, each pair `cmp`-equal against
  the landed compiler; the 45 goldens unmoved. `ilIsSpanConversion` reads the declaration's
  shape (a `borrow` or `data` function, one pointer parameter, a span answered), not a name.
  The passes that read a call's record or arguments (`ReusePure`, `ReuseExprs`,
  `PromoteRefs`, the verifier's argument count) ask `ilCallLike` and treat the op as the
  call it spells. The always-on structural check states the op's own fact - one argument,
  an address; a span for the destination - and found the identity conversion while the
  commit was built (`spanOfStr(v)` on a `StrView` answers the view; it stays a call,
  `ilSpanBorrowsStorage`); a literal source is an operand, not a slot. Verified:
  `bun tools/stress.js` - **201/201**, then **201/201 with the walk and the verifier on**.

- **The for-walk on the form: the finding and the proof, traced (the linear-form plan's
  step 9, its second commit, first half).** The walk's tree-level twin
  (`forWalkAt`, `bpSpanStableNode`, the `_sm_for` prefix) decides on the syntax before
  types exist; `src/linear/ForWalkIl.kt` is its replacement's first half - it finds each
  loop by its ops and proves it, and rewrites nothing. Under `--diagnostics walk`, on
  every body after the extraction, one line per loop (`forWalkIl file= line= walked |
  other | refused <why> kind= form= placement= root=`). *Finding, with no name read:* the
  step as the loop's first op (a `Call` of two arguments whose callee writes its second,
  before the jump on its answer); the machine from the call that defines it; the indexed
  form by the counter the template set to -1 and the body bumps; the header optional. The
  template's two placements - slots in a plain body, fields of the state object in one the
  flattening made (the machine read through its address, the counter read-bumped-written,
  the loop variable's field written through a `GetField` slot) - are one shape to it.
  *Proving:* storages as keys (a slot, a field of one, an element, a file-level variable;
  overlap at a `.`), found through the chain that bound the span; the gates refuse a
  rebind, a field written, a store through an address, an element of the container, a call
  no record names, an unplaced callee, a written position, a closure's capture, a kept
  address or handle. *The record carries what the proof needed:* `IlMethod.unplaced`
  (`ilCallUnplaced`; the machine's step is placed by the contract at the call site) - the
  syntax's "refuse a call in no table" is load-bearing: a callee in no table can write a
  file-level variable that is the loop's root (`sourceGenEmit` over
  `sourceGenState.requests`). *The ops that are the loop:* reached forward from the header
  (a return a stop) together with those that reach a jump back - a yield is a return, and
  a resume jumps to the header from before it. *Three wrong first cuts, each caught by a
  hazards program written to compute its expectation by hand* (`build/probe13/` is not
  kept; the shapes are under `impl_specs/for-walk.md`, "The walk on the form"): the
  natural loop alone, and the span to the exit label alone, each traced loops "walked"
  with none of their ops proved or swept an else-branch in; the exit label was looked up
  after the step only; and the counter's bump was never matched (a binary operator's text
  is a pool index, not a literal - 261 corpus loops read as the value form, every
  `for ((v, i) in xs)` among them, invisible until the rewrite would have read it).
  *The two walks on the same sources*, decisions paired by file and line: the compiler's
  own tree, 824 in both - **480** walked by both, **332** refused by both, 7 neither, 5
  refused by the tree-level and walked here (`this.<field>` roots with a sibling call or
  another field appended to: precise storages, final records), **0** the other way; the
  corpus, 195 cases - **128**, **13**, 58, 22 (bodies that yield or are empty, which the
  tree-level's rewrite cannot run on) and 1 (a `suspend fun` calling one: `<f>Task` and
  `<f>_smResult`, names the lowering makes up). Emission byte-identical to the landed
  compiler on all 195 cases, each with its own compiler arguments. Verified:
  `bun tools/stress.js` - **201/201**, then **201/201 with the walk and the verifier on**;
  the bootstrap 121,211 lines. *Owed:* the rewrite under its own flag, in both
  placements; the suspension's two synthesized callees placed; then the twin and the
  prefix go.

- **The verifier's blocks end where control leaves them** (the plan's step 4, corrected
  2026-12-18). `ilVerifyFindings` split a body into blocks at its labels only, and a
  jump in the middle of a block carried the state at the block's *end* to its target -
  with it everything the run defined after the jump. A flattened body has that shape
  throughout: its entry dispatch jumps from the top of its first run to each resume
  label, and the slots its preheader writes below it read as written on the resume path,
  where nothing wrote them. *Found by the for-walk's rewrite on the form* (the entry
  after this one): an indexed `Range` loop in a generator, its range reached through the
  address of its field, taken once before the loop - after the first yield the loop read
  through a slot that held nothing, and `stress/for-walk-form` answered `20` for
  `20 31 42` with `--verify-il` silent. *The fix is one rule:* a block also ends after
  an op control leaves by - the three jumps and the two returns - so a jump carries the
  state where it stands, and the fall-through of a conditional jump is the run after it.
  Each block keeps its own predecessors now, instead of every block scanning every edge
  of the body on every round; there are more blocks to join. *Seen catching it*, as
  step 4's two mutations were seen: the rewrite before its fix, built on the same
  sources - `'ns1_rangeYield_yieldable::advance' line 319: '_sm_base8' is read where no
  write reaches it on every path - first after the for-walk'`, exit 1, and nothing else
  in that program. *What the sound model sees in the form as extracted, which is the
  program's own:* the compiler's tree carried 13 bodies with 19 unwritten reads; 14 with
  21 now - `prettySymbol`'s bare `var digits: Str`, read by `digits.size()` on the path
  where the loop's body never ran, the empty string its author meant. The corpus's own
  programs carry none under either model. *What it reports a pass created:* **0**, over
  the corpus's 196 cases with the walk off and with the syntax's walk, and over the
  compiler's own sources with the walk on the form. *Time:* medians of five interleaved
  runs on the compiler's own sources with the walk on the form and the verifier on -
  13.6 s before, 13.5 s after, the verifier's share under the noise. Emission is not
  touched: the change is inside `--verify-il`. Verified: `bun tools/stress.js` -
  **201/201** with the emission goldens, then **201/201 with the syntax's walk and the
  verifier on**; the fixed point both ways.

- **The for-walk on the form: the rewrite** (the linear-form plan's step 9, its second
  commit, second half; 2026-12-18). Under `--for-walk-il` each loop the proof accepts
  loses its machine and becomes the counter walk (`src/linear/ForWalkRewrite.kt`; the
  shapes are under `impl_specs/for-walk.md`, "The walk on the form: the rewrite").
  *The counter is bumped at the top of the header*, where the step stood: a `continue` -
  and a flattened body's resume, which jumps to the header - lands before the bump, and
  no jump is retargeted; in the indexed form it is the template's own counter, a field
  in a flattened body. *What the form taught, each a wrong emission first:* (1) The
  element's read carries the span's `get` operator as its record, as an index syntax's
  does - a `StrView` is no `Span` to the emitter's direct rule, and `for (ch in "abc")`
  emitted a raw `[`, which is not C++ on a `Span<Char>` (six corpus cases). (2) A
  type's text can sit in the table with no node behind it - `Int`, first named by a
  callee's argument - and the walk's counter, typed by that index alone, was an `auto`
  with nothing to assign (`ilForType` gives the text its node). (3) In a flattened body
  the step's record says `?` for the element and its slot has no type: a `*Str` loop
  variable in a generator was read by value, and an indexed loop in a `suspend fun` was
  kept. The element's type is what the machine yields now - its declaration's `..T`
  with the arguments the construction bound - which also tells a read of the element's
  place from one by value with no name read. (4) A `Range` in a flattened body was
  reached through a slot the preheader filled, and after a yield the loop read through
  what that slot held - `20` for `20 31 42` - under a verifier that was silent because
  its blocks were only labels (the entry before this one); the header takes the address
  again now. *Found by probing what no case covered:* the corpus was 201/201 with the
  walk on when five flattened shapes were added to `stress/for-walk-form`, and the first
  of them failed. *A flattened body:* the header reads on every entry what it needs -
  the span from its field, a range's address again, the indexed counter from its field
  - and the value form, whose counter is a slot of the walk's, is refused while the
  loop holds a return (28 loops in the corpus's traces), which the syntax's rewrite
  leaves to the machine as well. *Read against the syntax's walk:* the same loop - one
  span, one counter, the length in the header, the element through the pointer; this
  one bumps at the top and copies no span. The syntax's three cases give their expected
  output under this walk, and the new case under either walk and under both. *The
  numbers:* the corpus's own programs, 196 cases - 232 loops read, **137** rewritten
  (125 in a plain body, 12 in a flattened one), 30 refused, 65 not its shape, **0**
  kept by the rewrite; the compiler's own sources - 836, **489** rewritten, 335
  refused, 12 not its shape. Emission byte-identical to the landed compiler with the
  walk off: all 196 cases and the compiler's own sources. Verified:
  `bun tools/stress.js` - **202/202** with the emission goldens, **202/202** with the
  syntax's walk and the verifier, **202/202** with `--for-walk-il --verify-il`; the
  bootstrap 122,852 lines. *Owed:* the switch - `--for-walk` runs this walk, the twin
  and the prefix go, the walk's cases are re-pinned - and the measurement on the new
  form; the suspension's two synthesized callees placed.

- **`--for-walk` is the walk on the form, and the tree-level walk goes** (the linear-form
  plan's step 9, its third commit; 2026-12-18; `impl_specs/for-walk.md`, "The switch").
  One walk: the flag runs the finding, the proof and the rewrite on the body's ops
  (`src/linear/ForWalkIl.kt`, `ForWalkRewrite.kt`), `--for-walk-il` is gone, and with it
  the tree-level walk - `forWalkAt`, its flag, the id helper, its node builders, its call
  in `promoteForLoops`, 613 lines of `src/sema/SemaCall.kt` - and 1,098 lines of the
  compiler's own C++. The helpers it shared with the span hoist and the name simplifier
  stay; the ones named for the walk say what they do (`semaRenameNode`, `semaRenameAll`,
  `semaPosAttrs`, `semaNameExpr`). *With the flag off the emission is byte-identical:*
  the 131 corpus cases that emit and the reports of the 71 that do not. *One golden
  moved,* `for-template`'s - the one case with the flag and a golden - read hunk by
  hunk: each walked loop the counter walk, the refused loop its machine. *The reading
  found what the switch costs:* a walked loop's machine is still emitted. The emitter's
  reach is a fixpoint over the syntax (`collectProgramNames`) and it runs before the body
  pass, where the walk is; the tree-level walk had removed the call before the fixpoint
  saw it. Over the corpus's 131 cases that emit, with the walk on, the tree-level walk
  stood 1,976 lines under the walk off and this one stands 189 over - the walk's shape is
  three lines a value-form loop where the machine had two, and the rest is the machines
  left behind - and a
  name reaches its whole family (`task-chain`: one loop, walked, three machines kept). Owed next. *Measured on the form, the step's
  accept* (`bench/run.js` against its twin, medium sizes, reps 3, two rounds each,
  interleaved by whole runs; the tree-level walk is main's compiler through the same
  twin): `sum` 200 / 213 ms off, 126 / 159 and 154 / 129 walked; particles 405 / 495,
  393 / 386 and 393 / 409 - the old ledger's cost is not there; the self-transpile in
  nine triples 6,008, 5,857 and 5,845, faster than off in all eighteen runs. `push` read
  +12% in the table; the same program emitted three ways and run interleaved twelve
  rounds at the row's size gives 176.5 / 179 / 177 - parity, and the counter's shape
  (the bump at the top of the header) makes no difference when changed by hand. *A
  probe's lesson:* the harness rewrites the size line (`// BENCH_N`); a hand probe that
  keeps the source's size times other loops. The walk stays off by default - the flip
  waits for the Linux twin and for the reach. Verified: `bun tools/stress.js` -
  **202/202** with the emission goldens, **202/202** with `--for-walk --verify-il`; the
  compiler's own sources under the walk and the verifier, no report; the bootstrap
  121,754 lines.

- **The type oracle asks a binary expression's operands once** (2026-12-19). Found while
  debugging: the compiler's time in one concatenation was exponential in its pieces -
  246 ms at six, 966 at seven, 7.5 s at eight, 72 s at nine, and ten did not finish in
  nine minutes. The stage was the emitter's collection (`--diagnostics time`: 7,406 of
  7,422 ms at eight): its reach walk asks the oracle at every `+` whether an operand is
  a string (`reachOperandStringy`; the walk is gone since 2026-12-29 - the reach reads an
  operator off the op's record), and the oracle's rule for `a + b` inferred the left
  operand's type three times and the right one's again per operator candidate - once to
  find a declared operator (`operatorBinaryReturn`), again for the wider numeric type,
  again for the result - with no memo, so a left-nested chain cost three times its tail
  per `+`. Each operand is inferred once now, and `operatorBinaryReturn` takes the types.
  *The case, `stress/concat-pieces`:* twenty literals in a line, names and call results
  between literals, a balanced tree four levels deep, and a twelve-piece initializer; its
  expected output by hand. On the compiler before it did not finish in two minutes; 153 ms
  after. The generated programs: 150 ms at eight pieces, 145 at nine, 147 at ten, 152 at
  sixteen. *Other nested shapes probed* (calls in calls, a right-nested sum, a chain of
  call results, nested string calls): under 200 ms at depths 16 and 24. The reach walk
  still asks once per node and each answer costs its subtree, so it is square in the
  pieces. Emission byte-identical to the landed compiler: all 132 corpus cases that
  emit, with the walk off and with it on, the reports of the 71 that do not, and the
  compiler's own sources both ways; the self-transpile at parity (6,028 against 6,019
  ms). *Found next to it, and older:* the compiler dies of a stack overflow on deeply
  nested syntax - about sixty nested `+` terms, or a hundred and twenty nested calls or
  `if`s, with the default 1 MB stack (`0xC00000FD`, no diagnostic; the compiler before
  reaches it too). The entry after this one is that. Verified: `bun tools/stress.js` -
  **203/203** with the emission goldens, **203/203** with `--for-walk --verify-il`; the
  bootstrap 121,747 lines.

- **The compiler is linked with a 64 MB stack** (2026-12-19). Found next to the entry
  before: the compiler dies of a stack overflow on deeply nested syntax - with the
  linker's default 1 MB, at about sixty nested `+` terms (thirty `n + k` pairs), or a
  hundred and twenty nested calls, indexings or `if`s. `0xC00000FD`, no diagnostic, the
  Windows exit code read with `cmd /v:on /c "... & echo !errorlevel!"`; the compiler
  before reaches it in 169 ms, and it was not seen because smaller concatenations took
  minutes first (the entry before). The last trace line is the emission's start: the
  emitter's reach walk recurses on a body's expressions, and asks the oracle, which
  recurses again, frame upon frame - each wide, a slot per temporary live for the whole
  function. *Measured by patching the reserve into copies of one binary* (the optional
  header's `SizeOfStackReserve`, no rebuild):

  | stack | nested `+` terms | nested calls, `if`s |
  | --- | --- | --- |
  | 1 MB | dies at 60 | die at 120 |
  | 8 MB | die at 800 | die at 1,500 |
  | 64 MB | 3,000 compile (39 s) | 1,500 compile (under a second) |

  So the reserve is the fix: `/F67108864` in `build.js` (`STACK_BYTES`), in
  `tools/bootstrap.js`, and in the command `docs/getting-started.md` gives for a build by
  hand; on Linux the shell's limit stands in (`ulimit -s 65536`,
  `docs/building-on-linux.md`). A reserve nobody touches costs address space. *The case,
  `stress/deep-nesting`:* three hundred operands in one sum, two hundred calls in calls,
  two hundred `if`s, the expected output by hand; on the compiler before, "transpile
  failed". The time is square in the depth in some pass (3,000 terms: 39 s) - not
  touched here. Emission unchanged: the flag is the linker's. Verified: `bun
  tools/stress.js` - **204/204** with the emission goldens, **204/204** with `--for-walk
  --verify-il`; the bootstrap unchanged at 121,747 lines.

- **A template part is a fact on the node, not a spelling** (the linear-form plan's step
  9, its fourth commit; 2026-12-19; `impl_specs/for.md`). The `for` desugar's parts were
  recognized by the spellings of the names the parser made for them - `_sm_for<n>`,
  `_sm_item<n>` - at nine places. The parser stamps each part where it makes it now:
  `ForTemplate` is `machine`, `slot`, `binding` or `step` (the step call's callee), and
  `ForMachine` carries the machine's name on the slot and on the binding. *The readers:*
  the `for` promotion, the span conversion and the iterable check (`semaIsForMachine`);
  the element binding and the lowering's fold of it (`semaForElementBinding`,
  `semaForElementSlot`); the checker's and the type pass's typing of the slot; the borrow
  pass's trusted step (`bpMachineStep`, by the stamp where it read the receiver's prefix);
  the two flattenings' "a `for` cannot cross a yield or a suspension". *One reader had
  only a name:* the borrow pass's provenance classified a use of the slot by its machine,
  which `forItemMachine` gave it from the spelling - now the slot's *declaration* takes
  its machine's class (`bpClassifyDecl`), the machine being declared right above it, and
  every use reads that. The names stay (unique, and `_sm_` the compiler's);
  `forItemMachine` and `semaIsForTemplateName` are gone, and of step 1's 34 prefix
  literals four remain, each asking whether a name is the compiler's own at all.
  *Emission byte-identical* to the landed compiler: the 133 corpus cases that emit, with
  the walk off and with it on, the reports of the 71 that do not, and the compiler's own
  sources both ways. Verified: `bun tools/stress.js` - **204/204** with the emission
  goldens, **204/204** with `--for-walk --verify-il`; the bootstrap 121,724 lines.

- **A local is visible only from its declaration onward** (2026-12-19; the linear-form
  plan's step 12, its eighth commit). Found on `main`'s compiler while reading how a
  local's name is bound: `specs/declarations.md` says a local is not hoisted, but the
  renamer named a whole statement list before walking it, so a use that stood before a
  shadowing local was renamed with it - and the emitted C++ declares every local at the
  top of its function. Three right programs answered wrong, each read from its source:
  `val count = count + 1` after a parameter `count` printed the uninitialized local plus
  one (`1` for 11); a block's `val total = 40` was folded under the outer `total`'s
  constant (`2 40 30` for `30 40 30`); a file-level `val` read before a local of its
  name, and a function passed by name before one, were rejected with reports about types
  (eight, `Int has no method 'toString'` among them). The rename also stood *after* the
  lowering's rounds, which fold by name. Now `SimRenamer.inList` walks a list in order -
  a declaration answers from where it stands, its initializer is rewritten first, and a
  use that no declaration in scope answers marks the name used, which is what makes the
  later declaration give way - and the rename is the first step of
  `linLowerForEmission`, which takes the reserved names from the seven places a body
  enters the pipeline; the finishing keeps its rename for the declarations made after
  that front. Which of two carries the suffix is the file's order, as before
  (`SimRenameScope.declared`). `stress/local-scope` pins the shapes. *The slip the next
  build caught:* a scope's mapping was written into the value that had been appended to
  the renamer's stack - a copy, an aggregate in a list being one - so a declaration was
  renamed and its uses were not; the compiler could not compile its own `CgCall.kt` (35
  reports, four shapes reduced to one: a loop variable beside a local of its name). A
  scope is written where it sits in the stack. *Emission:* the 133 other corpus cases
  that emit are byte-identical with the walk off and with it on, the 71 reports are the
  same, and the compiler's own sources move in 19 hunks, all in three functions, where
  the numbers of renamed locals swap between sibling scopes. *Owed:* a local read before
  its declaration, or after its block - a program the language refuses - is no longer
  bound to the hoisted slot in silence (the name is left as written and `cl.exe` reports
  it, `C2065`), but the compiler's own report is the next commit. Verified:
  `bun tools/stress.js` - **205/205** with the emission goldens, **205/205** with
  `--for-walk --verify-il`; the bootstrap 121,783 lines.

- **A local used before its declaration, or after its block, is reported** (2026-12-19;
  the linear-form plan's step 12, its ninth commit). The spec's rule - a local is visible
  only from its declaration onward (`specs/declarations.md`, "Hoisting") - had no
  report: the compiler accepted a local read before its `val` and bound it to the slot
  the emitted C++ declares at the top of the function (until the eighth commit, which
  left the name as written for `cl.exe` to refuse, `C2065`), and accepted a local read
  after its block, running it on the stale value. The checker's walk keeps scopes and
  walks a body in order, so the rule lives there now (`src/sema/SemaLocals.kt`): when a
  body's walk begins, every local it declares at any depth is counted as one not reached
  yet; a declaration the walk meets is the scopes' from there on; a scope that pops leaves
  its locals out of scope; and a name used where no scope binds it is reported when the
  body declares it elsewhere - *'b' is used before its declaration: a local is visible
  only from its declaration onward*, *'z' is not in scope here: the block that declares
  it has ended* - unless the module answers for the name (a function, a file-level val, a
  type), which is what the use says then. *Pinned:*
  `stress/diagnostic-use-before-declaration` (an initializer, a plain read, a read inside
  an `if`, an assignment) and `stress/diagnostic-use-after-block` (an `if`'s local and a
  loop's variable); the compiler before accepted both. *One noise, caught by the
  emission comparison:* the three destructuring cases the checker already refuses gained
  a second report on their next line - a refused bind declares no binders, so the binders
  stayed "later locals"; they are marked reached when the walk meets the declaration,
  refused or not. *Emission byte-identical:* the 134 corpus cases that emit, with the walk
  off and with it on, and the compiler's own sources both ways; the self-transpile at
  parity (minimum 3,766 ms against 3,807 ms in nine alternating pairs). *Left as it was:*
  a name that no local of the body shares anywhere is still C++'s to refuse. Verified:
  `bun tools/stress.js` - **207/207** with the emission goldens, **207/207** with
  `--for-walk --verify-il`; the bootstrap 122,111 lines.
- **The emitter's reach over the walked form** (2026-12-19; the linear-form plan's step
  9, its fifth commit). A `for` loop the for-walk rewrote still named its machine's wrap
  and step in the syntax - `iterValues`/`iter`, then `tryAdvance` - and the emitter's
  reach is a fixpoint over the syntax (`collectProgramNames`), run before the body pass
  where the walk is; a name reaches its whole family (`reachesPreludeBody`), so the
  machine's class and functions stayed in the file (`stress/task-chain`: one loop,
  walked, three machines kept; over the corpus's 134 cases that emit the walk stood 189
  lines over the walk off). Under `--for-walk` the program's ordinary definitions are
  written once before anything depends on the reach - before the types are decided - into
  a capture `Sections` keeps whole, its text and its writes to named sections alike
  (`impl_specs/generators.md`), which the bodies pass performs where each definition
  stands (`src/codegen/CgReach.kt`): the file is the one it was. With the forms known, a
  template's name that nothing makes any more is left out of a second collection of the
  reach, names and types. *With the walk off the emission is byte-identical:* the 134
  corpus cases that emit, each with its own arguments, the reports of the 73 that do not,
  and the compiler's own sources. *With the walk on, 21 files are smaller and none
  larger:* over the 134 cases the walk stood 222,960 lines against 222,771 with it off,
  and stands 221,037 - 1,734 under; `task-chain` 1,552 to 1,372, its three machines gone;
  `for-template` 1,549 to 1,497, the pointer form's. The compiler's own sources are
  identical both ways, its refused loops keeping every name. *One golden moved,*
  `for-template`'s: two hunks of deletions, read and copied over by hand. *Found by the
  reading:* the pointer form's walk spells `atPtr`, which no syntax names - it was reached
  only through the machine's `advance`, and went with the machine until the forms' own
  calls were made seeds of the second collection. *What stays, by rule, is the step's next
  commits' work:* a refused loop keeps the name's whole family, and what is not planned -
  prelude bodies, file-level initializers, destructors, tasks - keeps its machines. The
  self-transpile is at parity (minimum 3,853 against 3,699 ms in nine
  alternating pairs, the walk off; 3,813 against 3,797 with it on).
  Verified: `bun tools/stress.js` - **207/207** with the emission goldens, **207/207**
  with `--for-walk --verify-il`; the bootstrap 123,104 lines.
- **A machine's wrap is reached per machine, not by its name's family** (2026-12-19; the
  linear-form plan's step 9, its sixth commit). The reach over the walked form kept a
  template's name while anything made it, and a name reaches its whole family
  (`reachesPreludeBody`): `stress/for-template`'s one refused loop builds
  `Span_iterValues_yieldable` and kept `Range`'s machine with it - the class, `advance`,
  `tryAdvance` and the factory - though no loop builds one. Under `--for-walk`, when every
  wrap call of a name stood in a planned declaration and nothing else calls the name, the
  IL counter reads the type of each wrap call's destination - the machine built - and in
  the second collection of the reach a wrap's prelude body is reached only by the machine
  it lowers to (`yieldClassName`). One call outside the plan, or one that is not a wrap's,
  keeps the name's rule. *With the walk off the emission is byte-identical:* the 134 corpus
  cases that emit, the reports of the 73 that do not, and the compiler's own sources. *With
  the walk on, 8 files are smaller by 43 to 103 lines and none larger:* over the 134 cases
  the walk stands at 220,487 lines against 222,771 with it off; `for-template` 1,497 to
  1,454, `Range`'s machine gone and the refused loop's own kept. The compiler's own
  sources, with the walk on: 123,896 to 123,789. One golden moved again,
  `for-template`'s: two hunks of deletions, read and copied over by hand. The
  self-transpile is at parity (minimum 3,930 against 3,847 ms in nine alternating pairs,
  the walk off; 3,959 against 3,947 with it on). Verified: `bun tools/stress.js` -
  **207/207** with the emission goldens, **207/207** with `--for-walk --verify-il`; the
  bootstrap 123,240 lines.
- **The walked loop's element reaches the loop variable before the body reads it**
  (2026-12-19; the linear-form plan's step 9, its seventh commit; `impl_specs/for-walk.md`,
  "The index nothing reads"). In a flattened body the rewrite read the index binding by
  its offset - the two ops after the write-back - and the finding makes the indexed form
  there by the counter alone, which stands whether or not the index is read. An index
  nothing reads has no binding, and the element went wherever the fifth op after the step
  stood: after the body's first read of the loop variable, a step late (a task answered
  `4` for `7`; a generator `0 1 2` for `1 2 3`, unseen by `--verify-il`, whose finding is
  of slots), or past an inner loop's label, into a read of the walk's slots after a resume
  (a crash; this one the verifier names). Under `--for-walk` only. The binding is asked
  for by what it is now (`ilForBindAt`), and with none the element follows the test itself;
  a plain body is as it was, an unread index making the value form there. Found while
  placing the suspension's callees. *With the walk off the emission is byte-identical* -
  the 134 corpus cases that emit, the reports of the 73 that do not, and the compiler's own
  sources; *with it on no corpus case moved.* `stress/for-walk-index` pins both shapes,
  each expectation by hand, and fails on the compiler before. Owed: a verifier finding
  for a field read before its write on a resume's path. The self-transpile is at parity
  (minimum 3,903 against 4,040 ms in nine alternating pairs, the walk off; 3,946 against
  4,076 with it on). Verified: `bun tools/stress.js` - **208/208** with the emission
  goldens, **208/208** with `--for-walk --verify-il`; the bootstrap 123,309 lines.
- **The suspension's two synthesized callees are placed** (2026-12-19; the linear-form
  plan's step 9, its eighth commit; `impl_specs/for-walk.md`, "The suspension's callees").
  The task lowering spells a suspending call as `<f>Task(args)`, then `tasksSuspendAt`, a
  `return`, a resume label and `<f>_smResult(handle)`, and the protocol's three natives
  beside them - names no table placed, every call's IL record `unplaced`, every loop a
  suspension stood in refused by the for-walk's proof. They are placed where they are made
  (`src/linear/TaskCallees.kt`), by what the callee writes: the factory as its callee is,
  by the three tables a call's record reads; the reader of the answer writes nothing; a
  protocol call writes its task. A loop with a suspension in it is walked or refused as
  the same call would be without `suspend`; the value form keeps its machine, its counter
  being a slot the suspension's `return` drops. A walked step is right across the resume
  because its header re-reads the span from its field and the counter is the template's
  field. *With the walk off the emission is byte-identical* - the 136 corpus cases that
  emit, the reports of the 73 that do not, and the compiler's own sources; *with it on one
  case moved*, the new `stress/for-walk-suspend` (2,822 to 2,823 lines), whose golden is
  the emission and which fails on the compiler before. *Surveyed with it:* 24 of the 209
  cases keep a prelude machine with the walk on - 45 refused loops in 14 cases (27 the
  value form in a flattened body), 68 loops not of the walk's shape in 8, and 116 wraps
  outside the plan in 15, among them the prelude's own `resourcesGet` and `resourcesHas`,
  walked and keeping `Span_iterValues_yieldable` in every case that reaches them. Owed
  next: the prelude bodies' plan, then a generator's and a task's; the value form's counter
  a field in a flattened body; a verifier finding for a field read before its write. The
  self-transpile is at parity (minimum 3,705 against 3,852 ms in nine alternating pairs,
  the walk off; 4,038 against 4,185 with it on). Verified: `bun tools/stress.js` -
  **209/209** with the emission goldens, **209/209** with `--for-walk --verify-il`; the
  bootstrap 123,407 lines.
- **A reached prelude body is planned, and counted once** (2026-12-19; the linear-form
  plan's step 9, its ninth commit; `impl_specs/for-walk.md`, "The prelude bodies"). The
  resource table is read by `resourcesGet` and `resourcesHas`, two prelude loops that the
  walk rewrites, and every program that reached them kept `Span_iterValues_yieldable` with
  its `advance`, `tryAdvance` and factory: the plan left prelude bodies out. A prelude body
  is planned now as the bodies pass emits it, only where the program reaches it. With that
  alone nothing moved: the first collection returns to every reached prelude body on each
  round of its closure - the rounds are for the names - and the template-call counters are
  not reset per round, so a prelude loop counted four times in `resources` to the plan's
  one per declaration; a body's template calls are counted on the round that first reaches
  it now (`cgReachHoldCount`). *With the walk off the emission is byte-identical* - the 137
  corpus cases that emit, the reports of the 73 that do not, and the compiler's own
  sources; *with it on six files are smaller and none larger*: `resources`,
  `resources-binary`, `resources-compileonly`, `strings` and the new case lose the whole
  machine (52 lines each), `escape-callable` two of its three (107). Over the 137 cases
  the walk stands at 226,664 lines, 367 under where it stood. `stress/for-walk-prelude`
  pins it, its golden the emission, and it fails on the compiler before. Owed next: a
  generator's and a task's plan, whose state class still declares the machine's field. The
  self-transpile is at parity (minimum 3,878 against 3,989 ms in nine alternating pairs,
  the walk off; 3,946 against 4,101 with it on). Verified: `bun tools/stress.js` -
  **210/210** with the emission goldens, **210/210** with `--for-walk --verify-il`; the
  bootstrap 123,428 lines.
- **The verifier reads a state object's fields, on a resume's path** (2026-12-19; the
  linear-form plan's step 9, its tenth commit; `impl_specs/for-walk.md`, "A field read
  before its write on a resume's path"). `--verify-il`'s finding was of slots, and a body
  the flattening made keeps its named locals in fields of its state object: the seventh
  commit's bug - the loop variable's field written a step late, a generator answering `0 1
  2` for `1 2 3` - was silent. A field is not tracked as a slot is: the first walked loop
  reads the span from its field at the header, where a resumption enters from the dispatch,
  on whose path nothing wrote it, though the preheader ran in the call before the yield. The
  dispatcher is read off the body's first ops - after the hoisted storage, a chain of tests
  of one field of one slot against literals, two at least - and where it is, the state
  object's fields are storages after the slots, reading at a join every edge but the
  dispatcher's jumps, and each return's edge to the label its own literal resumes at. A slot
  standing for a field - the step's untyped `GetField`, spelled `&self->x` where the callee
  fills it - is read where the slot is read and written where the callee fills it. *Seen
  catching the bug built again in a probe:* 2 findings on `stress/for-walk-index`, which the
  verifier before left silent, and 4 on `stress/for-walk-form` beside its one of a slot.
  *The emission does not move*, the analysis running under the flag alone: with the walk off
  the 137 corpus cases that emit, the reports of the 73 that do not, and the compiler's own
  sources are byte-identical; with it on no case moves. `--verify-il` reports nothing over
  the corpus with the walk off and with it on, nor over the compiler's own sources. Over the
  corpus 148 flattened bodies read a dispatch, carrying 506 findings of their own among
  their fields - the dispatch's reads of `branch`, the receiver's and the parameters' -
  which no pass is blamed for. The self-transpile is at parity (minimum 3,916 against 4,024
  ms in nine alternating pairs, the walk off; 4,053 against 4,163 with it on). Verified:
  `bun tools/stress.js` - **210/210** with the emission goldens, **210/210** with
  `--for-walk --verify-il`, and **210/210** with `--verify-il` alone; the bootstrap 124,286
  lines.
- **The second collection's seed is a name the first collection had** (2026-12-19; the
  linear-form plan's step 9, its eleventh commit; `impl_specs/for-walk.md`, "The seed is a
  name the first collection had"). Under `--for-walk` the reach's second collection was
  seeded with every name the planned forms' IL calls - `size` and `simse_lenOf` among them,
  which the emitter spells inline, so their bodies were reached and nothing called them; in
  36 cases `bitWidth64`, harmless for the same reason. Found by the next piece's experiment,
  where a task's and a generator's bodies stand in the plan. The seed is for a name only a
  gone machine's body reached (`atPtr`), so a name is seeded when a declaration answers it
  and the first collection had it (`cgReachAfterNames`). *Byte-identical everywhere:* with
  the walk off the 137 corpus cases that emit, the reports of the 73 that do not, and the
  compiler's own sources; with it on no case moves. The self-transpile is at parity (minimum
  3,859 against 3,963 ms in nine alternating pairs, the walk off; 4,030 against 4,086 with it
  on). Verified: `bun tools/stress.js` - **210/210** with the emission goldens, **210/210**
  with `--for-walk --verify-il`; the bootstrap 124,278 lines.
- **A generator's and a task's bodies are planned** (2026-12-19; the linear-form plan's
  step 9, its twelfth commit; `impl_specs/for-walk.md`, "A generator's and a task's bodies
  in the plan"). The for-walk's plan refused the flattened bodies; their loops were walked
  in the bodies pass all the same, but their wraps counted outside the plan, so the
  machine's class stayed in the file with the state class still declaring its field. The
  experiment - the two refusals deleted - shrank five cases and broke 26: a generator's
  machine class was replayed into the bodies section after the code using it; a prelude
  generator's machine, planned and never written, seeded `size` and `simse_lenOf` into the
  reach; and the state class declared a machine's field typed by a class gone from the file.
  A generator's machine is written by the prototype pass as before - in the plan it runs dry
  (`Sections.dry`), writing and marking nothing, giving the plan its walk and its calls; a
  prelude generator is not planned; and the rewrite records the state object's field it
  leaves dead (`ilForWalkDeadFields`), which the prototype pass leaves out of the class.
  *With the walk off the emission is byte-identical* - the 138 corpus cases that emit, the
  reports of the 73 that do not, and the compiler's own sources; *with it on, six files are
  smaller by 54 to 104 lines and none larger*: `task-spawn-copy` 1,859 to 1,755 and
  `for-walk-index` 2,283 to 2,183, each losing the whole of `Span_iterValues_yieldable`;
  over the 138 cases the walk stands at 228,350 lines against 231,522 with it off.
  `stress/for-walk-plan` is new, its golden the emission with no machine in it; one golden
  moved, `for-walk-suspend`'s, 59 deletions. 17 of the 211 cases keep a prelude machine
  now, none for a wrap outside the plan. The self-transpile is at parity (minimum 3,967 ms
  against 4,019 and median 4,026 against 4,097, the walk off; minimum 8,153 ms against 8,146
  and median 8,407 against 8,591 with it on, a series the machine ran at about half its
  speed, both of a pair alike). Verified: `bun tools/stress.js` - **211/211** with the
  emission goldens, **211/211** with `--for-walk --verify-il`; the bootstrap 124,402 lines.
- **The value form's counter is a field in a flattened body** (2026-12-19; the linear-form
  plan's step 9, its thirteenth commit; `impl_specs/for-walk.md`, of that name). In a task's
  or a generator's body the for-walk's counter in the value form was a slot of its own,
  which a yield drops, so the proof refused those loops - 26 in the corpus - and their
  machines stayed in the file: with the refusal deleted alone, the verifier reports
  `'_sm_iw' is read where no write reaches it` eleven times on `yield-for`, and without the
  verifier the program never ends. Where the loop holds a return the counter is kept now in
  the field the machine went into, the one the walk leaves dead - read at the top of the
  header on every entry and written back after the bump - which the prototype pass writes an
  `Int`; the record of it is the planning stage's, the first walk over a body. *With the
  walk off the emission is byte-identical* - the 139 corpus cases that emit, the reports of
  the 73 that do not, and the compiler's own sources; *with it on, five of the older cases
  move and no other*: `yield-for` 3,061 to 3,020, `yield-span` 2,218 to 2,169,
  `task-machine` 3,178 to 3,135, `for-walk-form` 3,516 to 3,432 and `for-walk-suspend` by
  one hunk. 13 of the 212 cases keep a prelude machine, from 17. `stress/for-walk-counter`
  is new, its golden the emission with no machine in it. The self-transpile is at parity
  (minimum 6,281 ms against 6,388 and median 6,358 against 6,517, the walk off; minimum
  6,233 ms against 6,297 and median 6,423 against 6,568 with it on). Verified:
  `bun tools/stress.js` - **212/212** with the emission goldens, **212/212** with
  `--for-walk --verify-il`; the bootstrap 124,557 lines.
- **`shr` places: the three u64 arithmetic natives are marked `borrow`** (2026-12-19; the
  linear-form plan's step 9, its fourteenth commit; `impl_specs/for-walk.md`, of that name).
  Two loops - `gzCrc32`'s `for (byte in bytes)`, in `gzip` and in `zip` - were refused by
  the for-walk as `call: unplaced shr`: four declarations share the name, and `UInt64.shr`,
  a body-less native with no mark, blocked it in the borrow analysis. `UInt64.shr`, `uDiv`
  and `uMod`, each one `uint64_t` operation writing only its result, are `borrow fun` now,
  as `listOf` is: the name is trusted with an empty mask and the loops walk. The mark is the
  reference promotion's word too, so `gzCrc32`'s and its callers' `List` and `Str`
  parameters are passed by reference where they were copied: with the walk off the emission
  moves in `gzip`, in `zip` and in the compiler's own sources (+727 -724, 124,560 lines),
  everywhere else byte-identical and every output kept. `stress/for-walk-callee` is new, its
  golden the emission without the machine. 11 of the 213 cases keep a prelude machine, from
  13. The self-transpile, each compiler in its own tree, is a little ahead (minimum 3,811 ms
  against 3,858 and median 3,849 against 3,917, the walk off; minimum 3,922 ms against 3,981
  and median 3,950 against 4,000). Verified: `bun tools/stress.js` - **213/213** with the
  emission goldens, **213/213** with `--for-walk --verify-il`; the bootstrap 124,560 lines.
- **The span binding's classifier on the form, under `--span-hoist`** (2026-12-20; the
  linear-form plan's step 9, its fifteenth commit; `impl_specs/for-walk.md`, "The span
  binding on the form: the classifier, traced"). The span binding ran on the syntax alone;
  `src/linear/SpanHoistIl.kt` reads the same loops off the body's ops - by the back edge, a
  flattened body's included - and weighs each root as the tree does, refusal for refusal and
  in its order; nothing is rewritten yet, and on the flag the tree's pass answers nothing.
  *The two decision traces are the same sets*: the corpus's own files 213 of 213 cases (59
  lines in 22), the prelude and the modules 74 of 74 lines, the for-walk off and on; the
  compiler's own sources 658 lines in both of 665 and 682, the rest four families read to
  their ops. `--showLinearRepresentation` dumps every body now. *With the flag off the
  emission is byte-identical*: the 213 corpus cases, the walk off and on under
  `--verify-il`, and the compiler's own sources. Under the flag the corpus passes, 213 of
  213, its outputs kept. The self-transpile is at parity (3,981 ms at best and 3,983 at
  median against 4,085 and 4,105, three runs each - a little ahead). Verified:
  `bun tools/stress.js` - **213/213** with the emission goldens, **213/213** with
  `--for-walk --verify-il`, **213/213** under `--span-hoist`, its emission goldens off; the
  bootstrap 127,906 lines.
- **A counted reference to a container is read through before a span conversion**
  (2026-12-20; the linear-form plan's step 9, its sixteenth commit;
  `impl_specs/for-walk.md`, of that name). The span conversions take a raw pointer and a
  `&T` argument is not read through for a `*T` parameter; the `for` promotion and the span
  hoist wrote `spanOf(c)` whatever `c`'s type was, so no `for` over a `&List<T>` and no loop
  indexing one compiled: `cannot infer type parameter 'T' of 'spanOf'`. The argument is `*c`
  now, the box's raw pointer. Found while the span binding's classifier was read against the
  tree's trace. `stress/span-reference` is new, its golden the emission; the corpus is 214
  cases, 51 with a golden. With the walk off the emission is byte-identical everywhere else.
  The self-transpile is at parity (3,993 ms at best and 4,009 at median against 4,056 and
  4,121, three runs each). Verified: `bun tools/stress.js` - **214/214** with the emission
  goldens, **214/214** with `--for-walk --verify-il`, **214/214** under `--span-hoist`, its
  emission goldens off; the bootstrap 127,960 lines.
- **An index that is a base stays on the container when a loop's span is bound**
  (2026-12-20; the linear-form plan's step 9, its seventeenth commit;
  `impl_specs/for-walk.md`, of that name). The span binding rewrote every `c[i]` of a bound
  loop to the span's index, and an index read on a span is the getter's value:
  `c[i].tag = v` stored into a copy and was lost, in the compiler's own
  `semInferLambdaParams` too. A base is not rewritten now, and a loop whose every read is a
  base binds nothing. `stress/span-place` is new, its golden the emission; two goldens move.
  The corpus is 215 cases, 52 with a golden. The self-transpile is ahead (3,972 ms at best
  and 3,980 at median against 4,258 and 4,280, three runs each). Verified:
  `bun tools/stress.js` - **215/215** with the emission goldens, **215/215** with
  `--for-walk --verify-il`, **215/215** under `--span-hoist`, its emission goldens off; the
  bootstrap 127,973 lines.
- **An index read that is a call's argument stays on the container under the span
  binding** (2026-12-20; the linear-form plan's step 9, its eighteenth commit;
  `impl_specs/for-walk.md`, of that name). An argument a `*T` parameter takes the address of
  was a copy's once rewritten to the span's index: the callee read a copy and held a
  temporary's pointer. A call's argument is a base role now. 32 goldens move, each read; the
  prelude's Span operator `get` is no longer reached in most programs. The corpus is 215
  cases, 52 with a golden. The self-transpile is ahead (3,714 ms at best and 3,753 at median
  against 3,875 and 3,894, three runs each). Verified: `bun tools/stress.js` - **215/215**
  with the emission goldens, **215/215** with `--for-walk --verify-il`, **215/215** under
  `--span-hoist`, its emission goldens off; the bootstrap 127,748 lines.
- **An assignment's target stays on the container under the span binding** (2026-12-20;
  the linear-form plan's step 9, its nineteenth commit; `impl_specs/for-walk.md`, of that
  name). An element written whole was still rewritten to the span's, and a `Str` element
  assigned a character literal did not compile - the emitter's span spelling reads a type
  node, not through the `StrView` alias, and the operator call has a `T` the receiver and
  the literal disagree on. The write is on the container now. Two goldens move, each read.
  The self-transpile is at parity (3,935 ms at best and 3,964 at median against 4,000 and
  4,074, three runs each). Verified: `bun tools/stress.js` - **215/215** with the emission
  goldens, **215/215** with `--for-walk --verify-il`, **215/215** under `--span-hoist`, its
  emission goldens off; the bootstrap 127,632 lines.
- **The span binding's shape corpus is a stress case** (2026-12-20; the linear-form plan's
  step 9, its twentieth commit; `impl_specs/for-walk.md`, of that name).
  `stress/span-shapes`: fifty loops, one shape each - the classifier's thirty-one and
  nineteen that take an element whole on every root a span can be taken of - the
  expectations by hand, the golden the tree's emission, read shape by shape. No compiler
  change; the corpus is 216 cases, 53 with a golden. Verified: `bun tools/stress.js` -
  **216/216** with the emission goldens, **216/216** with `--for-walk --verify-il`,
  **216/216** under `--span-hoist`, its emission goldens off.
- **The span binding is made on the form** (2026-12-20; the linear-form plan's step 9, its
  twenty-first commit; `impl_specs/for-walk.md`, of that name). Under `--span-hoist` a loop
  the proof accepts reads one span bound before it, bound by `ilSpanApply`
  (`src/linear/SpanHoistIl.kt`) on the body's ops: a fresh local in the hoisted storage, the
  conversion before the header's label, the header split where a jump enters the loop past
  it, each read's base and record replaced by the span's; a loop that suspends inside takes
  the conversion before each read. The tree's pass is the default path until it is deleted.
  `stress/span-join` pins the split header. With the flag off the emission is byte-identical
  to main's for the 144 cases that emit and the reports of the 73 that do not; the form's
  decisions are the tree's as sets on 216 of 217 cases. The `Span` type is not marked: a
  program that only binds reaches no `Span` operator. In the compiler's own emission under
  the flag the spans bound are 120 to the tree's 123. The corpus is 217 cases, 53 with a
  golden. Verified: `bun tools/stress.js` - **217/217** with the emission goldens,
  **217/217** with `--for-walk --verify-il`, **217/217** under `--span-hoist`, its emission
  goldens off, **217/217** under the flag with the walk and the verifier; the self-compile
  under the verifier, each flag, no finding; the bootstrap fixed point holds with the flag
  on too.
- **A task's span across a suspension is a field of its state** (2026-12-20; the
  linear-form plan's step 9, its twenty-second commit; `impl_specs/for-walk.md`, of that
  name). Under `--span-hoist` a loop of a task that suspends inside keeps its span in a
  field of the state: the task's emitter reads the body once, before the class is written
  and its type registered (`ilSpanReadTask`), and appends the fields the reading needs to
  the lowering's; the body pass writes the field before the header and reads through it. A
  loop that does not suspend keeps a local. `stress/span-task` pins three shapes of the
  field. The verifier passes over a pass's read of a field the body never writes
  (`ilVerifyNeverWritten`). With the flag off the emission is byte-identical to main's for
  the 145 cases that emit. The corpus is 218 cases, 53 with a golden. Verified:
  `bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
  `--for-walk --verify-il`, **218/218** under `--span-hoist`, its emission goldens off,
  **218/218** under the flag with the walk and the verifier; the self-compile under the
  verifier, each flag, no finding; the bootstrap fixed point holds with the flag on too.
- **A place goes through the span** (2026-12-20; the linear-form plan's step 9, its
  twenty-third commit; `impl_specs/for-walk.md`, of that name). Under `--span-hoist` an
  element's place in a bound loop - a member's base, the element's own field, its method's
  receiver, an inner index's base, the address a `*T` argument takes - is taken through the
  span as a read is: the emitter spells a span's index through its pointer, an lvalue. The
  tree's binding keeps it on the container, by the spec's getter's value. A loop that holds
  only places binds now. `stress/span-task` gains a place in a suspending loop, through the
  field of the state. With the flag off the emission is byte-identical to main's for the 145
  cases that emit. Verified: `bun tools/stress.js` - **218/218** with the emission goldens,
  **218/218** with `--for-walk --verify-il`, **218/218** under `--span-hoist`, its emission
  goldens off, **218/218** under the flag with the walk and the verifier; the self-compile
  under the verifier, each flag, no finding; the bootstrap fixed point holds with the flag
  on too.
- **The tree's pass is deleted: the binding is the form's alone** (2026-12-20; the
  linear-form plan's step 9, its twenty-fourth commit; `impl_specs/for-walk.md`, of that
  name). The span binding is made in one place, on the linear form
  (`src/linear/SpanHoistIl.kt`), for every compile: the tree-level pass, its proof and the
  flag `--span-hoist` are gone, and the default path is what the flag's was - 218 of the 218
  corpus cases against the compiler before under the flag. Thirteen emission goldens change
  in content, each rewritten and read. Verified: `bun tools/stress.js` - **218/218** with
  the emission goldens, **218/218** with `--for-walk --verify-il`; the self-compile under
  the verifier, the walk off and on, no finding; the bootstrap fixed point holds.
- **A loop that takes nothing is not bound** (2026-12-20; the linear-form plan's step 9,
  its twenty-fifth commit; `impl_specs/for-walk.md`, of that name). A root the proof accepts
  of which the loop holds no read the rewrite takes was traced `bound` and numbered, and its
  emission made nothing - nine of every twenty `bound` lines on the compiler's own sources.
  It is traced `nothing taken` now and spends no number; the emission is the same with the
  slots' numbers set aside. Five goldens are renumbered and read. Verified:
  `bun tools/stress.js` - **218/218** with the emission goldens, **218/218** with
  `--for-walk --verify-il`; the self-compile under the verifier, the walk off and on, no
  finding; the bootstrap fixed point holds, the walk off and on.
- **An option the driver does not know is refused by name** (2026-12-20; found at the
  linear-form plan's step 9, its twenty-fourth commit; `stress/diagnostic-unknown-option`).
  An argument that matched no option was taken for a source file, and the compile failed
  inside it as in a file nobody wrote; it is `simse: unknown option '<it>' (try --help)`
  now, exit 2, before a source is read. The corpus is 219 cases, 53 with an emission golden.
  Verified: `bun tools/stress.js` - **219/219** with the emission goldens, **219/219** with
  `--for-walk --verify-il`; the bootstrap fixed point holds.
- **The walk is on by default, and the flag is gone** (2026-12-21; the linear-form plan's step 9,
  its flip; `impl_specs/for-walk.md`, "The flip: the walk is on by default"). The for-walk runs
  for every compile: `--for-walk` is refused by name and `--no-for-walk` turns the walk off. The
  flip waited for the corpus with the walk on by the twin on Linux, a run not made here; by the
  owner's word it does not wait. The walk's cost in self-transpile time was read first - two to
  three per cent of the median at each of the machine's speeds, nine alternating pairs. The
  default emission is what the flag's was, byte for byte; eleven emission goldens are rewritten
  and read, 30,728 to 30,072 lines; the compiler's own C++ is 129,397 lines. The loop's first
  corpus pass runs under `--verify-il` and its second with the walk off. Verified:
  `bun tools/stress.js` - **219/219** with the walk on and the verifier, **219/219** with the walk
  off; the self-compile under the verifier, each way, no finding; the bootstrap fixed point holds
  with the walk on.
- **A link past the fold's depth is a named slot** (2026-12-21; found while probing a note of
  `ai/status.md`; `stress/deep-member-chain`; `impl_specs/linear-form-plan.md`, step 5, "The
  bound". The emitter rebuilds a run of inlined temporaries by recursion, to twenty-four levels,
  and answered an empty node for a link asked deeper: a member chain of twenty-five links was
  refused as
  `internal: the body of 'ns1_f' is not expressible in the IL ('GetField' cannot be expressed yet)`.
  The depth of every inlined link is decided once per body now, and a link that would stand at the
  bound stays a named slot. The 145 corpus cases that emit are byte-identical; the corpus is 220
  cases. Verified: `bun tools/stress.js` - **220/220** with the emission goldens under
  `--verify-il`, **220/220** with the walk off; the self-compile under the verifier, no finding;
  the bootstrap fixed point holds.
- **A prelude that is not there is refused by name** (2026-12-21; found at the linear-form plan's
  step 9, its fifth found item; `stress/diagnostic-missing-prelude`). Run from a directory with no
  `src/rtl`, the compiler found no prelude and said nothing: every `for` loop failed as
  `internal: the body of 'ns1_f' is not expressible in the IL`. It refuses by name now, exit 2,
  before a source is read - the default path and a directory with no `.kt` alike. The corpus is
  221 cases, 53 with an emission golden; no golden moved. Verified: `bun tools/stress.js` -
  **221/221** with the emission goldens under `--verify-il`; the self-compile under the verifier,
  no finding; the bootstrap fixed point holds.
- **A literal to a counted-reference parameter is boxed from a slot** (2026-12-21; found at the
  linear-form plan's step 9, its fourth found item; `stress/literal-reference-arg`). The
  extraction gave `Box` a literal's pool operand where a slot is required, and the transpile
  failed as `internal: ... (a slot operand out of the frame)`; the literal is materialized into a
  typed slot first now. The corpus is 222 cases, 53 with an emission golden; no golden moved.
  Verified: `bun tools/stress.js` - **222/222** with the emission goldens under `--verify-il`; the
  self-compile under the verifier, no finding; the bootstrap fixed point holds.
- **An unused val initialised with listOf compiles** (2026-12-21; found at the linear-form plan's
  step 9, its first found item; `stress/dead-val-list`). A dead `val xs: List<Int> = listOf(1, 2)`
  failed as `internal: ... (unsupported type 'T')`: the pack's slot was typed from the
  declaration, a literal with no destination had none, and `listOf()` named no element. The call's
  bindings are substituted into the pack, a literal nothing takes has a slot of its own, and a
  dead store of one is kept whole. The corpus is 223 cases, 53 with an emission golden; no golden
  moved. Verified: `bun tools/stress.js` - **223/223** with the emission goldens under
  `--verify-il`; the self-compile under the verifier, no finding; the bootstrap fixed point holds.
- **A spawned task's own reference is dropped once** (2026-12-21; the task runtime,
  `src/rtl/_res.md`; `impl_specs/async.md`, "The runtime"; found while closing the linear form's
  records, whose twelfth item blamed the harness for a program that printed nothing). Whichever
  runner saw `Done` after `run()` used to drop it, and two runners can: the worker that ran the
  task's last suspension, delayed just past `run()`'s return while another resumes the task and
  runs it to the end, and that one. Both dropped, the count went one short, and the second freed
  the frame under its own guard and wrote its release into it - a heap-use-after-free in 97 of
  1600 runs of `stress/task-lifetime` under AddressSanitizer, sixteen at a time, all on the
  worker's guard release; in a plain build about one run in 300 ended with the program's own
  output lost, exit 0. `finish()` drops that reference now, under the guard of the thread that
  runs the body to its end; a runner drops its guard and nothing else; and `finish()` completes
  once, so the step-aside path of a generated body counts a task once. The compiler does not use
  the task runtime, so its own C++ did not move. Five goldens move, each by the runtime's own text
  and nothing else: for-walk-counter, for-walk-plan, for-walk-suspend, span-place, span-shapes.
  The corpus is 223 cases, 53 with an emission golden. Verified: `bun tools/stress.js` -
  **223/223** with the emission goldens under `--verify-il`; the self-compile under the verifier,
  no finding; the bootstrap fixed point holds.
- **A `suspend fun`'s name no longer colors a prelude extension of it** (2026-12-21; the coloring
  pass, `src/sema/Async.kt`; the second found item of `impl_specs/linear-form-next-session.md`,
  closed; `stress/suspend-name-collision`). The coloring colored by the name a call spells, one
  node for every declaration of it, so a program's `suspend fun at` put the prelude's `Span<T>.at`
  in the async set beside it and `emitTask` refused the extension -
  `src/rtl:23:5: suspend: an extension function is not supported yet` - failing the whole
  transpile from a program the prelude's bodies never enter; every prelude extension name did it.
  Two cuts through the fixed point and a decision per declaration: a member call colors the node
  `.f` and a plain call the node `f`; a call a body makes through its own names is not an edge;
  and a declaration lowers as a task only when the color is its own - it declares `suspend`, or
  its own body reaches a colored node (`asyncOwnsDecl`) - the type `asyncFns` carries being the
  owning declaration's. The case pins four suspending functions named `at`, `size`, `get` and
  `toList` over prelude extensions of the same names. The corpus is 224 cases, 53 with an emission
  golden; no golden moved. Verified: `bun tools/stress.js` - **224/224** with the emission goldens
  under `--verify-il`; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **A suspending callee's effect is derived from what its body calls** (2026-12-22; the borrow
  proof, `bpBodyWritesOf` in `src/parser/BorrowParams.kt`, read by `tskPlaceFactory`; the third
  found item of `impl_specs/linear-form-next-session.md`, closed;
  `stress/for-walk-suspend-callee`). The task lowering places a suspension's synthesized `<f>Task`
  factory by what the callee writes, read off the three tables a call's record reads, and a callee
  in none of them - one whose body only calls a mutator - left the factory unplaced, refusing
  every loop a call to it stood in (`call: unplaced growTask`): sound, and less than the proof
  could say, since the factory runs the callee's body with the arguments as the borrow rewrite
  left them. The derivation is one level deep over the facts the fixpoint itself weighed - every
  call of the body placed by the proof's own tables, the written positions mapped through the
  slots its classification recorded - and refuses wherever the proof would: a write through what
  the body cannot attribute, an opaque call, a call no table places. The fixpoint could not answer
  it itself, its signatures growing only from `bpWritesNames`. The case pins a recursive `sort`
  beside a callee `shrink` that no table carries: the loop handing it another list is walked, the
  loop handing it the walked list is refused for what the factory writes, and the answers are the
  compiler before's. The corpus is 225 cases, 53 with an emission golden; no golden moved.
  Verified: `bun tools/stress.js` - **225/225** with the emission goldens under `--verify-il`, and
  with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **A member call no declaration of the receiver's type takes is refused** (2026-12-22; the type
  check, `tcReceiverDeclaresName` in `src/sema/TypeCheck.kt` and `tcCheckMemberCall`; the sixth
  found item of `impl_specs/linear-form-next-session.md`, closed;
  `stress/diagnostic-member-undeclared`). A member call the checker resolved to nothing about kept
  silent whenever the name was one anything declared: the check read the whole program's name
  index and walked away in the overload zone, so `kids.insert(0, 3)` spelled the C++ container's
  own member - the iterator-taking insert, which read 0 as a null position - and `List.getPtr`
  reached cl.exe; worse, `callTarget` bound a single same-named declaration by the arity alone, so
  the insert resolved to `Dictionary.insert` and the check's own guard never opened. The overload
  zone is narrowed to the receiver now: a call stays with C++ only when some declaration of the
  name - a class-body method, an extension, a native's - takes the receiver's type, both sides
  through their alias chains, a base through the derivation. The compiler's own tree carried the
  fault: `PromoteRefs` prepended through `ops.insert(0, ...)` (three sites, built through fresh
  lists now - the language's `List` has no positional insert), and the prelude and the tree called
  `List.clear` and `List.reserve` undeclared; both are declared now, in a `liststorage` section of
  their own. Thirty-three goldens move: each by that section's fifteen lines, `collections` and
  `minui-layout` also by a `reserve` call re-spelled to the native. No corpus case is refused by
  the stricter check. The corpus is 226 cases, 53 with an emission golden. Verified:
  `bun tools/stress.js` - **226/226** with the emission goldens under `--verify-il`, and with the
  walk off; the self-compile under the verifier, no finding; the bootstrap fixed point holds.
- **A bare name read as a value that nothing answers is refused at the name** (2026-12-28; the
  scope check's fall-through, `checkLocalInScope` -> `moduleAnswers` -> `diagUnknownName` in
  `src/sema/SemaLocals.kt`/`SemaCollect.kt`; `stress/diagnostic-unknown-name`). Unknown calls
  (`unknown function`, the hint beside it) and unknown members were the compiler's reports; a
  bare value read was C++'s (`C2065`, rows away from the source). The fall-through asks what
  `moduleAnswers` holds - a function any package declares, a file-level static
  (`declaresStaticAnywhere`, the cross-file `var` the oracle's val-only answer missed), a type
  or type parameter, the oracle's file-level vals - and reports `unknown name 'x'`, the closest
  declared name hinted, the builtins (`Int(x)`, `print`) excluded as the emitter's own
  spellings. A comparison's right side stays the union-tag test's (`expandUnionTagTest`
  qualifies a bare arm name and reports a wrong one), so a `when` label keeps its shape.
  Valid programs emit byte-identically - the check only refuses; no golden moved. Verified:
  corpus **243/243** both passes under `--verify-il`, the self-compile under the verifier
  clean, the bootstrap fixed point holds at 120,622 lines (4,075,551 bytes).
- **A resource section is reached by its symbols, and its text is not an `Opt` coupling**
  (2026-12-28; the section loop of `collectProgramNames` and the receiver-typed symbol in
  `collectNames`, `src/codegen/CgEmitType.kt`; `Str.tryToFloat`/`toFloat` and the `dictget`
  section, `src/rtl/rtl.kt`/`_res.md`; `stress/smgen-cpp` names the new symbol; the record
  is `impl_specs/linear-form-next-session.md`, "Step 8's record"). The section loop took a
  declaration's language *name*, so `Str.reserve` (`listops`) reached `liststorage` for
  every string-building program. Symbol-first, that exposed the real coupling: a section's
  text is spelled whole, and `strops`' `simse_str_toFloat` and `dictops`' `simse_dict_get`
  named `Opt` in their signatures, so every program that spelled either section spelled
  the Opt/Res machinery - 110 corpus cases carried 350 lines each they never used. On the
  owner's word the float parse is TryParse-shaped: `Bool simse_str_tryToFloat(const Str&,
  Float64*)` is the native and `toFloat()` a prelude body over it, so `Opt` is spelled only
  where a program parses a float; `get` keeps its native in a section of its own. **Found on
  the way:** an extension body's receiver is the dot form (`fun Str.toFloat()`), and a
  pointer parameter takes the local directly (`f(value)` spells `&value`; `&value` written
  is the counted reference, a box the callee writes through and loses). **Measured:** the
  corpus's emission 233,050 to 204,694 lines over the 159 emitting cases (-12%); 81 cases
  move by the Opt/Res block alone, each read; 31 goldens re-pinned. Verified: corpus
  **243/243** both passes under `--verify-il`, the self-compile under the verifier clean,
  the bootstrap fixed point holds at 120,694 lines (4,078,161 bytes).
- **A `this:`-form extension resolves like the dot form's** (2026-12-28; one rule for each
  reader - `semFnReceiverPattern` (`src/sema/TypeCheck.kt`) for the facts, read by the
  checker, `spellingTarget`, `memberReturn`, `operatorGetReturn`, `operatorBinaryReturn`,
  `implicitThisReturn`, the lowering's operator fallback and the for-walk's two sites;
  `ilFunctionReceiver` (`src/linear/LinearFormFrame.kt`) for the oracle's `this` - and
  `Dictionary.get` a body over `getPtr`, `dictget` gone; `stress/extension-this-generic`;
  the record is `impl_specs/linear-form-next-session.md`, "Step 9's record"). An extension
  is written two ways, and `SemFnFact` keeps them apart: the dot form's receiver in
  `receiver`, the `this:` form's - the prelude's for every generic method on a builtin - in
  its first parameter, `receiver` empty. Nine sites read `receiver` alone and skipped the
  declaration: the call site of such a body fell to the C++ member spelling (`C2039`), a
  member call on its result lost its type, and the lowering's oracle typed `this` as
  nothing, so `for (x in this)` failed its loop variable as untyped. **The step-8 find it
  closes:** `Dictionary.get` as a body, which step 8 had to leave a native for a section of
  its own. **Found and left:** the dot form for generics (`fun List.firstOr<T>`) is refused
  inside its own body and at the call - a third hole. **Measured:** 154 corpus cases
  byte-identical, 5 moved by the `get` respelling (`counts.get(word)` is
  `get(simse_addressOf(counts), word)`, a chained `.value()` through a named temporary),
  37 goldens re-pinned (32 of them the Opt machinery a `get` call had under-reached through
  the native); the compiler's own C++ 120,694 -> 120,725 lines. Verified: corpus **244/244**
  both passes under `--verify-il`, the self-compile under the verifier clean, the bootstrap
  fixed point holds at 120,725 lines (4,079,185 bytes).
- **An enum's member report names the way its value prints** (2026-12-22; the type check's enum
  branch, `tcCheckMemberCall`; the tenth found item of `impl_specs/linear-form-next-session.md`,
  closed; `stress/diagnostic-enum-tostring`). A member call on an enum value the language has
  nothing for (`c.toString()`) was refused since the receiver's check by the plain `has no method`
  report every other receiver gets; before that the generated C++ read `c.toString()` on a plain
  enum and cl.exe refused it (`C2228`). The report now names the way out:
  `Color has no method 'toString' (an enum's value prints through 'toInt()')`, as the
  machine-member report names the machine's own members. `c.toInt().toString()` builds, and
  `println(c)` prints the value. The corpus is 227 cases, 53 with an emission golden; no golden
  moved. Verified: `bun tools/stress.js` - **227/227** with the emission goldens under
  `--verify-il`, and with the walk off; the self-compile under the verifier, no finding; the
  bootstrap fixed point holds.
- **A store or an address an index read would lose is refused** (2026-12-22; the type check,
  `tcReportIndexTemp` at the member-store arms of the assignment extraction and at the
  pointer-parameter conversion, `src/linear/LinearFormStmt.kt` and `LinearFormExpr.kt`; the eighth
  found item of `impl_specs/linear-form-next-session.md`, closed; `stress/diagnostic-span-place`).
  By the spec (`specs/functions.md`) an index read is the getter's value, so a field store through
  one (`span[0].x = 9`) wrote the getter's temporary and was lost, and a `*T` parameter was handed
  a temporary's address (`bump(span[0])` spelled `_t = span.ptr[0]; bump(&_t)`) - both silently.
  The two shapes are the compiler's report now, at the store or the argument, naming the place
  form:
  `'span[0]' is the getter's value, not a place: this store writes a temporary; index the place with 'span.atPtr(0)'`,
  and `the call takes a temporary's address`. An `Out` position keeps its silence - there the
  callee fills the temporary, which is the write landing where the call sends it - and that is
  what keeps the yield machinery's own derefs clean. The shapes that read as values and work stay
  as they were, run-pinned by the corpus: the element write (`span[i] = v`), the compound on an
  element, a nested index store (`outer[0][1] = 42` lands through the copied view's pointer), and
  `s[i] = x` on a `Str`. No corpus case is refused by the new check. The corpus is 228 cases, 53
  with an emission golden; no golden moved. Verified: `bun tools/stress.js` - **228/228** with
  the emission goldens under `--verify-il`, and with the walk off; the self-compile under the
  verifier, no finding; the bootstrap fixed point holds.
- **The emitter's span rule reads a span through its alias** (2026-12-22; `CgCall.kt`'s `ExprIndex`
  and `IlEmit.kt`'s `spanDirect`, both through `resolveAlias`; the seventh found item of
  `impl_specs/linear-form-next-session.md`, closed; `stress/span-alias-write`). The rule asked the
  type node for `Span` and did not look through a `typealias`, so a `StrView` - which *is*
  `Span<Char>`, `src/rtl/StrView.kt` - was not a span to it: a read through one was the operator's
  call, and a write through one went out as `set` against the alias, which cl.exe refused
  (`C2664`: a right program that did not build, where the spec says `span[i] = v` works on a
  `Span<T>` and on a `StrView` alike). Both sites resolve the alias first, and a view spells its
  element through the pointer as a `Span<T>` does. Thirteen corpus cases move by that one
  spelling, `get(simse_addressOf(v), i)` to `(v.ptr[i])`, and by nothing else: `collections`,
  `escape-viral`, `expr-body`, `flow`, `for-string-literal`, `for-walk-counter`, `for-walk`,
  `interp-dollar`, `interp-minimal`, `json-read`, `objects`, `strings` and `zip`, five of them
  goldens (`collections`, `expr-body`, `for-walk-counter`, `objects`, `strings`), each read line
  by shape. The case pins `view.ptr[1] = 'X'` and three reads through a view, with its golden; on
  the compiler before it fails in cl.exe. The corpus is 229 cases, 54 with an emission golden.
  Verified: `bun tools/stress.js` - **229/229** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **Fourteen functions nothing calls are deleted** (2026-12-22; found by a scan of the compiler's
  roots for a top-level name that appears once in all the sources - its own declaration - once
  the linear form's plan was all in). Each was read before it went: `xmlHasImports`,
  `sourceGenArg`, the scanner's two table accessors `reservedWords` and `multiCharOperators`,
  `readFileAndSkipSpacesTokens` and the `readFileAsTokens` only it called, the IL's `ilDumpBody`
  and `ilSignature` (the operand tokens' `ilOperandKind` is what the verifier and the printer
  read, and `impl_specs/linear-il.md` names the row by it now), `yldOptionalCall`, `ilPointerOf`,
  `semProtocolSubject` and `semaPacksCall`. 130 lines of source. No case's emission moves: 151
  identical and 78 refused by both, against the compiler before. The compiler's own C++ is
  130,265 lines, 303 fewer. The corpus is 229 cases, 54 with an emission golden; no golden moved.
  Verified: `bun tools/stress.js` - **229/229** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **The local merge is on the form, and the statement pass is deleted** (2026-12-22; the first
  pass of `src/optimizations/` to move onto the instruction list: `src/linear/MergeSlotsIl.kt`
  over the facts `src/linear/OptimizeIl.kt` takes of a body; `impl_specs/linear-il.md`, "The
  optimizer on the form"). The form is what every body is spelled from, but a body is still
  projected - its statements are lowered and optimized first, and the form is extracted from what
  they leave - so each statement pass is given a twin over the instructions, measured against the
  compiler before it, and deleted when the twin holds. The local merge stands last of all the
  passes, after the fusion and the reuse: those take the single-use temporaries they need before
  any slot is shared (after the extraction, where it went first, the fusion declined every
  `toString` a merged slot fed, and `task-argument` grew by nine lines). Unlike the statement
  merge it stands after the constant folds, so a `when` subject written once with a literal is
  shared like any other. Over the corpus's 151 cases that emit: 247,327 lines against 248,371,
  112 cases byte-identical, and of the 39 that moved 31 smaller, 7 as long and one a line longer
  (`ref-container`, where the fusion folds digits into a concatenation now). Twelve goldens
  moved - `collections`, `fold-const-params`, `fold-walk`, `for-template`, `machines`,
  `minui-layout`, `objects`, `reuse-region`, `span-place`, `span-shapes`, `strings` and
  `yieldable-receiver` - each read line by line: the concatenation's expansion restructured over
  slots the merge renumbered, digits it folds now, declarations dropped or renumbered, and
  temporaries renumbered. The compiler's own C++ is 129,911 lines, 354 fewer.
  `src/optimizations/usedef/MergeLocals.kt` is gone, and the use-def table the statements keep
  (`UseDefs.kt`) is two lists again. The corpus is 229 cases, 54 with an emission golden.
  Verified: `bun tools/stress.js` - **229/229** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **Dead stores and dead locals are on the form, and the statement passes are deleted**
  (2026-12-22; `src/linear/DeadIl.kt`, the first of the passes after the extraction; the second
  pass of `src/optimizations/` to move onto the instruction list). A store to a slot the body
  declares and nothing in the body reads goes: a call keeps running without its destination,
  anything else goes whole - a construction and a pack among them, since on the form their
  arguments are instructions of their own, each keeping its own call - then what the dropped
  instructions read, one walk over a list, and last the declarations nothing names. Not a
  liveness analysis, as the statement pass was not. `src/optimizations/usedef/` is gone with
  them - `DeadStores.kt`, `DeadLocals.kt` and the use-def table only they read - and what the
  table hung on: the finishing's `signature` key and the renamer's flag for the table's rename.
  With the statement passes gone, the corpus is 145 cases byte-identical of the 151 that emit,
  `dead-val-list` six lines smaller and five machine cases 32 lines larger, 247,353 lines
  against 247,327. Every larger line is one shape, found and left open: a store to a field of a
  machine that the program never reads (`self->i = self->_sm_index1`), which the statement pass
  dropped as a dead local before the machine was built - on the form a `SetField`, and whether
  a field is read asks for every method of the class at once. Three goldens moved - `machines`,
  `for-walk-plan`, `for-walk-suspend` - every line one of those stores or a field renumbered
  behind one. The compiler's own C++ is 129,532 lines, 379 fewer. Found on the way, and closed:
  a call through a slot of callable type names the slot by its method record, not by an
  operand, and neither the facts nor the verifier saw the read - the first dead-store pass
  dropped `scan`'s store in the compiler's own `Scanner.kt`, which the loop's build refused,
  and then a closure's `self.custom(...)` in three `minui` cases, a `CallVoid` whose record is
  its first operand. `ilNamedCallee` (`LinearFormSig.kt`) is the one place that reads it: the
  facts count the read and hand the slot out, and the verifier reads it. The corpus is 229
  cases, 54 with an emission golden.
  Verified: `bun tools/stress.js` - **229/229** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **The jump cleanup is on the form, and the statement passes are deleted** (2026-12-22;
  `src/linear/JumpsIl.kt`, the first of the passes after the extraction; the third pass of
  `src/optimizations/` to move onto the instruction list). A jump to `L` lands on the first
  label of the run `L` stands in, or, when a `goto T` follows the run, wherever `T` lands, and
  every jump names that label; then what no path reaches goes - a jump to the label right
  after it, the instructions after a `goto` or a `return` up to the next label, and a label no
  jump names - to a fixed point under a guard. It is the statement `threadJumps` and
  `foldLabels` and the peephole's two passes in one; nothing is reordered. With the statement
  passes gone, the corpus is 247,353 lines, as it was: 146 cases byte-identical of the 151 that
  emit and 5 renumbered, a temporary's or a label's number and nothing else (`linq`,
  `span-join`, `span-task`, `task-machine`, `yieldable-receiver`). One golden moved,
  `yieldable-receiver`, by renumbering only. It could not land before the dead stores: tried
  first, with the statement passes deleted, it left the temporaries of each dropped
  dispatcher branch behind - a machine's `if (branch == 1) goto LY1` retargeted onto the label
  after it and dropped after the extractor had made its two slots - ten lines over those five
  cases. The compiler's own C++ is 129,667 lines, 135 more: the pass is forty lines of source
  more than the two files it replaces, and on the same sources both compilers answer 129,532
  lines. Three statement passes are left, the constant folds. The corpus is 229 cases, 54 with
  an emission golden.
  Verified: `bun tools/stress.js` - **229/229** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **Constants and branches are on the form, and the statement passes are deleted** (2026-12-22;
  `src/linear/ConstIl.kt`, between the jump cleanup and the dead stores, the three to a fixed
  point; the fourth pass of `src/optimizations/` to move onto the instruction list, and the
  last with a rule). A slot written once with a literal is that literal at every read after
  it that takes its value, an operation over two `Int` or two `Bool` literals is its value,
  `toString` on an `Int` or a `Bool` literal is the string, a constant global is its literal
  (the program-wide scan is `src/linear/ConstGlobals.kt`), and a branch on a literal is the
  `goto` it always takes. "Takes its value" is read by the call's record and the operand's
  kind, not by "is an argument" as the statement pass and the facts read it: a by-value
  argument stands for its literal where it did not (`out += text`, `makeRef<Cell>(10)`, a
  closure's capture), and three reads are not one - a receiver (but for the `toString` the
  pass takes whole), a `Pack` element of another type (a `List<Str>`'s item is the literal's
  text), and a slot whose narrow `Int` cannot hold the literal. Deleted: `FoldExprs.kt`,
  `FoldGlobals.kt`, `PassFoldAll.kt`, `PassFoldArith.kt`, `PassFoldCompare.kt`,
  `PassFoldToString.kt`, `PassFoldConst.kt`, `PassFoldBranch.kt`. With them gone, the corpus
  is 247,036 lines against 247,353: 111 cases byte-identical of the 151 that emit and 40
  moved, 35 smaller and 5 as long, none larger. Eleven goldens moved and were re-pinned. The
  compiler's own C++ is 129,509 lines, 158 fewer: eight files of folds are two, and the folds
  find more. What the corpus taught on the way: a literal is not put into a divisor (the
  statement pass wrote `10 / 0`, a C++ error, where the program divided at run time), and a
  string literal the pass writes is spelled a `Str` (`StringTable.spelling`), the literal
  alone being a `const char*` that `println` reads as a `bool`. Left open, and there before:
  an unfused `Pack` of `List<Str>` with an item that is not a `Str`
  (`impl_specs/linear-form-next-session.md`). The corpus is 229 cases, 54 with an emission
  golden.
  Verified: `bun tools/stress.js` - **229/229** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **The statement optimizer's folder is deleted** (2026-12-22; `src/optimizations/` with
  `linOptimizeBody`, its registry and the reads/writes table, and the fifteen
  `import optimizations` lines that stayed for it). The finishing's loop
  (`linFinishForEmission`) keeps three stages - the hoisting, the peephole and the
  flattening - where its fourth ran the optimizer over the lowered statements; and
  `emitMachine` no longer re-cleans a machine's methods, which was the peephole to a fixed
  point over each method body after `linOptimizeBody` had become empty. What the re-clean took
  out - a jump through a suspend point's trampoline (`LYk: goto Lx`), the label it orphans
  and the unreachable `goto` it guarded - the jump cleanup takes on the form, and the dead
  stores after it. With all of it gone the corpus's emission is byte-identical, 151 cases of
  151, and no golden moves. The compiler's own C++ is 129,275 lines, 234 fewer. The migration
  is done - the local merge, the dead stores and dead locals, the jump cleanup, and the
  constants and the branches: the corpus is 247,036 lines against 248,371 where it began,
  and the compiler's own C++ 129,275 lines against 130,265. The corpus is 229 cases, 54 with
  an emission golden.
  Verified: `bun tools/stress.js` - **229/229** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **An item a string interpolation takes is its text, fused or not** (2026-12-23; the item
  left open at the constants' move, "What is left" of
  `impl_specs/linear-form-next-session.md`). The stringification builtins' items
  (`fmtStr`/`fmtStrWith`, and every `"..."` interpolation through them) reached the `Pack` as
  they were typed, and the concat fusion was the one thing standing between them and a list
  C++ reads by count: where it declined - a template or a separator read from a name - the
  emitter wrote `List<Str>{n}` and the item was gone, the template printed unfilled
  (`fmtStr(tpl, twice(a))` printed `x|y` for `x14y`); a float never compiled, fused or not
  (`"$f"` on a `Float64`: `C2398`, narrowing); a type with no text of its own was cl.exe's
  refusal (`C2440`); and a literal item was wrong in every spelling, `"x${5}y"` printing
  `x@y`, because the constants pass stringified a slot's literal and a literal riding on the
  pack had no slot. Nothing in the corpus or the compiler's own sources holds a wrong shape -
  the 34 calls the runtime answers between them all pack `Str`s - so the corpus's emission
  is byte-identical, 151 cases of 151, with the walk on and with it off, and no golden moves;
  the shapes were found by a probe, one program per item type, fused and unfused. An item is
  its text at each layer that meets it (`impl_specs/linear-il.md`, the `Pack` bullet): the
  extractor makes an item of a type no concatenation appends its `toString`, a member call
  written for it and extracted like any other, so a type without one is the compiler's member
  report at the item (`List<Int> has no method 'toString'`), and a lone argument is the list
  itself only while it is a list of `Str`s; the constants pass makes a literal number or bool
  on the pack a string literal, as far as `Int64`'s range (`ilIntLiteralText`); and after the
  fusion a pack left for the runtime has each item of a part type made a one-part `Concat`
  where the pack stands, spelled by the expansion that writes the same item inside a fused
  chain - so the fused and the unfused answer alike, a `Char` being its byte in both. Under
  `--no-concat`, which the loop does not run, three cases move (`for-walk-counter`,
  `interp-dollar`, `strings`), each wrong or unbuilt there before. The compiler's own C++ is
  129,816 lines, 541 more, and its emission of the same sources is byte-identical to the
  compiler before's. `stress/interp-items` pins every item type both ways, its expectation by
  hand, and `stress/diagnostic-interp-item` the report. The corpus is 231 cases, 54 with an
  emission golden. **Found on the way, and left** (each small, in the next-session file): the
  concat preamble's count temporary for a `Bool` part, which uses none; and on the flag's
  path a separator hidden in an escape and `Str + Char`.
  Verified: `bun tools/stress.js` - **231/231** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **The concat preamble declares no count for a `Bool` part** (2026-12-23;
  `ilConcatPoolOf`, `src/codegen/IlConcat.kt`). The preamble is read in one pass over a
  body's `Concat`s - whether any chain writes a byte (the shared `Char*` cursor), whether any
  is in place (the `at` temporary), and how many integer counts the widest chain needs - "so
  the body declares exactly what it uses". The pass counted a `Bool` among the numbers
  (`ilConcatNumberOk` lists it for the fold's sake), where `ilConcatStatements` writes a bool
  through `strBoolView(@value).len` three times and takes no `__sm_catC`: a chain of a bool
  and a number declared two counts and read one, and a chain of bools alone declared one and
  read none. Found as `C4101 '__sm_catC0': unreferenced local variable` on the compiler's own
  `linLowerForEmissionInner`, and counted before it was touched: one body in the compiler's
  own emission, five over the corpus, six declarations nothing read. Only a number is counted
  now. Against the compiler before: 147 cases byte-identical of the 152 that emit and five
  moved, every moved line the one declaration - `native-out-param`,
  `native-struct-pointer`, `operator-strview` and `raw-ptr-handle` one line shorter,
  `interp-items` by the second name on its line; 248,528 lines against 248,532. One golden
  moved, `raw-ptr-handle`, re-pinned after that reading; the other 53 stand. The compiler's
  own C++ is 129,821 lines, one fewer, its emission of the same sources differs from the
  compiler before's by that one line, and the warning is out of its build. The corpus is 231
  cases, 54 with an emission golden.
  Verified: `bun tools/stress.js` - **231/231** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **An enum item is its value, and `println` prints one** (2026-12-23; `ilStringItem`,
  `src/linear/LinearFormExpr.kt`; `simse_write`, `src/rtl/_res.md`). Two faults in one rule.
  *The item:* an enum has no `toString` by design, so `"$e"` was the compiler's member
  report (`Color has no method 'toString' (an enum's value prints through 'toInt()')`) where
  it had been cl.exe's refusal - though the member report's own comment says the value's
  integer "is what prints (`println(c)`, interpolation too)". The item is `e.toInt()` now:
  an `Int` item like any other, whose digits the fusion writes into its one buffer or a
  one-part `Concat` writes where the pack stands, so no `toString` is called at all. *The
  print:* the control line written to pin it, `println(e)`, did not compile - `C2665` on
  `simse_write`, which has an overload for every scalar and none for an enum - so
  "enums print their integer value" was true of `e.toInt()` alone; no corpus case prints a
  raw enum. One constrained overload takes them all now,
  `template <class T> requires std::is_enum_v<T>`, and `<type_traits>` is the third line of
  every generated file. **What the first cut taught:** the item was spelled
  `e.toInt().toString()`, the way the enum's report suggests. That needs the prelude's
  `Int.toString()`, a body the emitter reaches by the syntax that calls it - and a call the
  extractor writes is in no syntax: on a program spelling no `toString` of its own the call
  went out unqualified and the overload was never emitted (`C3861`). The stress case hid it,
  declaring a `toString` of its own; the probe's bare program found it. A scan that reaches
  the family for every interpolating function, as the concat trio is reached, would put
  those bodies in nearly every program; the cast alone needs none. **Measured:** the
  compiler's change moves `interp-items` alone, which transpiles where the compiler before
  refused it, and the other 151 cases that emit are byte-identical. The runtime block is in
  every program that prints (the resource text is read at run time, so a comparison of two
  compilers in one tree does not show it): the 54 goldens gain the same seven lines and
  lose nothing - two alignments of one block, read by classification (`goldblock.py`) and
  re-pinned together. The compiler's own C++ is 129,862 lines, 41 more: the block and the
  item's code. The item probe is 50 rows that run with the fused and the unfused answer
  alike, 6 refused at the item, none left for cl.exe. The corpus is 231 cases, 54 with an
  emission golden.
  Verified: `bun tools/stress.js` - **231/231** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **A field named bare in a method is the compiler's report** (2026-12-25; `checkBareField`,
  `src/sema/SemaLocals.kt`). *The fault:* the language spells a method's fields through
  `this`, and nothing bound the bare name - it reached C++ as it stood, for cl.exe to refuse
  in its own words (`C2065 'x': undeclared identifier`, then `C3536` for the temporary it was
  initializing). `ai/language.md`'s class example spelled it so (`Point(x+dx, y)`), found
  when the example became a stress case. *The report:* asked of a bare name no scope binds,
  before the emitter has it - a field of the enclosing class (a derived class's with its
  base's; an extension's receiver too) that nothing else answers for is reported at the name
  with the way out; a name a function, a file-level val or a type answers for is not this, as
  before. *What the first cut taught:* inside a lambda the report offered `this.x`, which the
  checker itself refuses there (`this` is not reachable from a lambda) - the report names the
  lambda's way out instead, a pointer bound outside it; followed, it compiles and runs. A
  name that resolves to nothing at all is still cl.exe's (`C2065`), as before: the oracle
  would have to say that nothing answers, native symbols included. **Measured:** no corpus
  case and nothing in the compiler's own sources held one - the corpus's emission is
  byte-identical, 152 cases of 152, and no golden moves; the new case alone moves, from
  cl.exe's refusal to the report. The compiler's own C++ is 129,979 lines, 117 more: the
  function and its declaration (the string pool gains two strings, and every index after
  them shifts). The corpus is 232 cases, 54 with an emission golden.
  Verified: `bun tools/stress.js` - **232/232** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **An interpolation's separator is chosen against the decoded text** (2026-12-25;
  `litTextDenotes` and `litEscapeByte`, `src/common/literals.kt`; `parseInterpolatedQuoted`,
  `src/parser/ParserInterp.kt`). *The fault:* a quoted string's desugar picks the first
  candidate its template lacks - `@`, `|`, `~`, `^`, `%`, `\x01` - because the runtime
  counts every separator byte of the template against the items; it asked that of the source's
  bytes, and the string pool decodes the template before anyone counts. `"A \x40 tail ${n}"`
  chose `@`, the decoded template held two for one item, and the count rule answered with the
  template itself, unfilled (`A @ tail @`). The fusion alone answered it right - its split is
  on the source's bytes - so the corpus never met it; `--no-concat` did, at the interpolation
  items. *The fix:* the same walk as `litByteLength`, asked of a byte instead of its cost - a
  plain byte is itself, a single-character escape its byte, `\xHH` and an octal run their
  value - and an escape whose byte cannot be said (`\u`, a run past a byte) counts as
  denoting, since a byte has to be free and a maybe is not free. *The trade, taken with open
  eyes:* a text that denotes all six candidates (`"@|~^% \x01 ${n}"`) is refused by name now
  (`no separator byte is free in the template`), where the fusion alone used to answer it and
  the runtime's count did not - the desugar's rule is that the runtime's answer is right, the
  fusion a speedup. Growing the list would need a control byte for the separator, a newline
  or a CR among them, spelled through an escape in the template and in its `Char`; not worth
  a shape no program has. **Found on the way:** the new function's local `run` turned the
  driver's `run` by-value - `sretMarkValueUses` marks every bare name that is not a call's
  callee, a local's read included, and a marked name keeps its by-value ABI (`Res<Str>
  ns1_run(...)`, 13 lines fewer in C++). Renamed (`runValue`); closed 2026-12-28 (the
  linear-form plan's step 6): the marking reads the bodies' name tables
  (`IlBody.namePackages`/`nameSymbols`, which only a name no local or static binds
  reaches), and the rename is back (`run`).
  **Measured:** one corpus case's emission moves, `interp-dollar`, by one byte (its `\x40`
  line takes `~` for its separator); the other 151 cases that emit are byte-identical, and
  the compiler's own sources emit the same with either compiler. No golden moves. The
  compiler's own C++ is 130,147 lines, 168 more: the two functions (180 lines) and their
  declarations, less the sixteen lines the byte scan had. `stress/interp-separator` (run with
  `--no-concat`, its `compiler-args`) fails on the compiler before at three of its eight
  shapes and passes after; `stress/diagnostic-interp-separator` pins the refusal. The corpus
  is 234 cases, 54 with an emission golden.
  Verified: `bun tools/stress.js` - **234/234** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **A machine's dead field stores are gone** (2026-12-25; `ilMachineDeadFields`,
  `ilDropDeadFieldStores`, `src/linear/DeadIl.kt`; `emitMachine` and the factory,
  `src/codegen/IlMachine.kt`). The gap the dead stores' move left, and the form's last: a field
  no method of the machine reads was still written, because whether a field is read is a
  question for the whole class and the dead-store pass sees one body. The machine answers it
  where it is made - every method extracted once, as the closures already were, on the
  planning stage's run too - and a field nothing reads is left out of the struct, out of the
  factory, and its stores out of the methods, before the optimizer, which then takes what a
  store alone kept alive. `current` is always read (`tryAdvance`). **What the first cut
  taught:** a read is not only a `GetField` or a `FieldAddr` - a callable the machine holds
  is called as a method of `self` (`Call f(self, x)`), and the first cut dropped `f` and
  `keep` from the linq machines; the emission compare caught it before anything ran, and the
  form spells a pointer `*M` where the emitter writes `M*`. **Measured:** at the move this was
  32 lines over five cases; today 6 lines over two (`for-walk-index` 4, `for-walk-plan` 2),
  the counter field the walk leaves and its store. The other 151 cases that emit are
  byte-identical; the compiler's own emission does not move. One golden re-pinned,
  `for-walk-plan`, its two lines read. The compiler's own C++ is 130,553 lines, 406 more.
  Verified: `bun tools/stress.js` - **234/234** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **An expression slot folds at its read, and a call's result where C++ sequences it**
  (2026-12-25; `ilScalarConversionOp`, `ilCallBearingFolds`, `src/codegen/IlSlot.kt`). The
  first optimization decided on the finished form, and it closes what step 5 left: the first
  question was asked of every compiler-made slot, but `ilFolded` let only kind `Temp` take the
  answer, so the lowering's own expression slots (`_sm_exprN`) - the many - never folded, and a
  call's result never did either. Now an `Expression` slot folds on the answer taken for it
  (one definition, one read, pure, a scalar or a handle, the gates of step 5); a call between
  the built-in scalar types (`Int64(x)`, `Char(n)`) is a value like any pure one - named like
  a scalar is not enough, `UInt64(12345)` under `import unsafe` builds that module's class;
  and any other call's result folds into the very op that follows it, only where C++17
  sequences the call first: a `return`, a branch, a unary operator, the right-hand side of a
  store, a call's one argument or its receiver, an operand of a binary operator beside a
  literal. Everywhere else C++ leaves the order of two operands to the compiler, where the
  form's is explicit, so `i < c.size()` stays two lines. A chain that carries a call - its
  definition is one, or it reads a slot that does - is asked the same at its own read
  (`ilDecideTypedFolds`, the pass between the first question and the depth). **Measured:** the
  compiler's own C++ 130,553 to 128,217 lines (4.41 to 4.33 MB); the corpus's emission 250,393
  to 242,884 lines, 3.0%. **53 goldens re-pinned, read by classification first** (the
  classifier under `build/pack/`, not in the tree): 396 declaration hunks - the same names less
  a few `_sm_` ones, a declaration gone whole or re-wrapped; 1,138 fold hunks - every gained
  line rebuilt from the lost ones by substituting each folded temporary's right-hand side
  where it was read, parentheses and spaces ignored; and two read by eye: a re-wrapped
  declaration the differenter split across two hunks, and the concat fusion spelling a folded
  chain twice, once for the count and once for the add. Two things the classifier taught:
  a replacement string in Python's `re.sub` takes `'\n'` in a right-hand side for an escape;
  and a search that compares only at the end of a hunk is exponential in its folds - a kept
  line checked against the next gained line as it is emitted makes it linear. **The bench:**
  every checksum agrees, in four harness runs. Two rows read slower in the harness's two
  "after" runs (`interp` +57%, `scene` +19%) and are not: the harness times process spawn,
  19 to 70 ms for one binary. Pinned to one logical processor (`pinab.mjs`, under
  `build/pack/`), twelve interleaved runs each, every row is within the machine's own swing
  (mins -10% to +11%, medians -6% to +14%), and the four rows that stood out were asked again
  with forty runs - `graph`, `lru`, `tree`, `push`: mins -4%, -5%, -3% and +3%, medians -1%,
  +5%, -5% and -3%. `interp` is 23.1 against 23.3 ms on thirty, `scene` 41.4 against 42.3 on
  twenty, and `scene` with the old `compose` put back into the new emission 42.6. The
  compiler's own C++ is 128,217 lines, 2,336 fewer.
  Verified: `bun tools/stress.js` - **234/234** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding; the bootstrap fixed point
  holds.
- **A call's result folds beside a variable no call can write, and the fold says why it does
  not** (2026-12-26; `ilAddressedSlots`, `ilInertOperand`, `ilCallBearingFolds`,
  `ilFoldRefusals`, `src/codegen/IlSlot.kt`; the print beside the step-5 measurement in
  `src/compiler/Driver.kt`, under `--diagnostics il`). **The reading came first, and it is in
  the compiler now:** one count per reason a compiler-made slot does not fold. A scan of the
  dump had ranked first a rule that was worth nothing - it counted a slot's own `Declare` as
  a read, so single-use slots read "twice" - and the compiler's own count replaces it. Over
  the compiler's tree: 5,267 a record stays a named object, 4,077 not defined exactly once,
  1,542 read more than once, 1,174 an address with a call between it and its read, 701 a call
  in its expression read where C++ does not sequence it first, 667, 614 and 547 an aggregate
  (`CallCtor`, `Concat`, `SpanOf`), 474 a load through a pointer and a call between, 283 a
  call's result read later than the next op. **Over the sixteen benchmarks the call is the
  shape that matters** - 183 sites, 138 of them a comparison. A comparison's operand order is
  C++'s to choose, and it is the form's whenever the other operand observes nothing a call can
  change (`ilInertOperand`): a literal, or a named slot of a scalar or a handle type that
  nothing in the body addresses (`ilAddressedSlots`: the source of an `Addr`, a `Box`, a
  `Deref` over a value or a `SpanOf`, the place a store writes through, an `Out` argument) - a
  variable read. Lambdas capture by value, so no closure reaches such a slot either. Not a
  folded expression, which may read memory; not a record, which a call copies on the way. So
  `i < c.size()` folds, and `substr(self, 0, size(self))`; a concatenation's part still does
  not, being spelled three times, which is what keeps `strBoolView(transient !=
  simse_rawPtr(Int64(0)))` a named slot in `raw-ptr-handle`. A `SpanOf`'s source was not
  counted as addressed in the first cut, and 39 more sites folded; a span is a view into the
  slot's storage, so it is. **What the count rules out, with its number:** a pure value read
  several times - 1,542 sites, 21 of them inside one run of pure definitions, not worth a
  rule. **Measured:** the typed single-use temporaries inlined at their use 15,747 to 16,211
  over the compiler's tree; the compiler's own C++ 128,217 to 128,006 lines (4.33 MB, the
  count's strings in its pool); the corpus's emission 242,884 to 242,225 lines; the sixteen
  benchmarks 33,088 to 32,808. **31 goldens re-pinned, 255 hunks all classified:** 102
  declaration hunks (names that differ by `_sm_` names alone) and 153 fold hunks - the
  classifier (`goldclass2.py`, under `build/pack/`) learnt the shape this rule makes, a part
  of a line given a new name: `_sm_expr3 = size(bytes)` and `slice(bytes, at, _sm_expr3 - at
  - 1)` become `_sm_expr5 = size(bytes) - at - 1` and `slice(bytes, at, _sm_expr5)`. **The
  bench:** every checksum agrees in the harness, and pinned to one logical processor
  (`pinab.mjs`) twelve interleaved runs put every row's min between -4% and +5%; the four
  whose medians stood out (`words` +11%, `push`, `particles`, `calc`) were asked again with
  forty runs - mins +1%, -3%, -3% and +1%, medians -3%, +4%, +1% and +3%.
  Verified: `bun tools/stress.js` - **234/234** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding, its emission the
  same as without it; the bootstrap fixed point holds.
- **An invariant address folds across anything that runs, and a handle a callee writes
  through is read** (2026-12-28; `ilInvariantAddress`, `ilAddressReads`, `ilOpWritesAny`,
  `ilOperandIsPlace`, `ilOpWritesThrough`, `src/codegen/IlSlot.kt`; landed from the patch
  parked at `5df0897`, which applies unchanged - the fold's record is
  `impl_specs/linear-form-next-session.md`, "Taken (2026-12-28)"). A temporary whose single
  definition is a slot's, a static's, or a field's address over a base no call can rewrite
  inlines at its read across calls, labels and stores; refused only where something between
  writes a pointer the address reads. A handle handed to a callee as an `Out` that is not a
  `places` position is the value handed on, not a loss of it. **Measured:** the typed
  temporaries inlined 15,478 to 17,897 over the compiler's tree; the compiler's own C++
  123,772 to 120,483 lines (5,389 deletions, 2,100 insertions); the corpus 116 identical,
  43 moved - every one smaller, one shape (`_sm_expr12 = &b; ns1_bump(_sm_expr12)` is
  `ns1_bump(&b)`), 18 goldens re-pinned and read. **The bench** (`pinab.mjs`, mask `0x2`):
  twelve interleaved runs over the seven rows, mins -4% to +3%; the four that stood out
  asked again with forty - `sum` 11.0 -> 10.8 min, `push` 11.2 -> 10.9, `sexp` 201.2 ->
  200.3, `interp` 6.8 -> 7.2 - within the rows' own swing, nothing believed.
  Verified: corpus **242/242** under `--verify-il` with the goldens on, and with the walk
  off; the self-compile under the verifier clean; the bootstrap fixed point holds at
  120,483 lines (4,070,938 bytes).
- **A body goes from the syntax to the ops** (2026-12-26; `ilLowerUnit`,
  `src/linear/LinearFormLower.kt`; `emitSyntaxAt`, `src/codegen/IlMachine.kt`; the reading and
  the record are `impl_specs/linear-form-next-session.md`, "Step 1's reading" and "Step 1's
  record"). The first step of the owner's priority after the form was finished - the old code
  that is not the form's goes - and its gate. A body the parser wrote went through three
  statement stages before the form read it: the lowering and its rounds (control flow to
  labels, every expression deeper than one operation to a temporary, a peephole over
  statements), a type pass over the statements, and the finishing (the rename, the hoisting,
  the peephole and the folding again). None runs for it now: one pass reads the statements to
  ops. A stack of scopes resolves a name; a frame name is the program's own unless the flat
  frame cannot hold it, and then `_sm_<name>_<n>`, the spelling the rename made and the span
  binding reads back; the receiver is held by its slot; a captured variable is the closure's
  field only where no scope binds the name; the frame the type rules read is rebuilt from the
  scopes; a declaration is typed as it is made and placed as the hoisting placed it; `if`,
  `while`, `break`, `continue` and the short-circuits keep their shapes. The stages stay for a
  machine's bodies alone - 19 in the compiler, 57 lowering rounds where 6,055 ran over 2,141 -
  until the machines are made from the ops. **What it closes:** a miscompile the old path had.
  A local read after its block ended was handed to the block's local - stale, or never written
  - where a file-level name was due; the compiler before prints `local` for `static`
  (`stress/local-after-block`), and `local-shadows-parameter` and `local-named-self` pin the
  two names beside it. **Found and closed on the way**, each latent in the tree before: the
  type rules refused a one-element list literal its type (`listOf(1)` at a `*List<T>`
  parameter, and the callee took no address - `for-walk-callee`); a call's method record read
  as a slot by two passes when its index equalled a slot's number (`ilReadsByValue`,
  `ilForOperandOf`: `protocols`' `n.toString()` stayed a call); a literal the constants pass
  folded into the argument of a call no table placed, which the emitter may borrow
  (`task-spawn-copy`); a destructor's record handing the type rules the class's *emitted* name
  as the receiver's (`uninit`: its concatenation unfused); a copy of every `for`'s element
  each iteration, the element binding lowered as a second declaration of its variable; and a
  report inside a folded expression naming the reading op's line instead of the expression's
  own. **Tried and put back:** a jump cleanup rule inverting a conditional jump over a `goto`
  (`if (c) goto A; goto B; A:;` to `if (!(c)) goto B;`) - one jump fewer and 14,800 lines fewer
  in the compiler's own C++, its goldens re-pinned - until `linear-lowering.md`, read for the
  re-scoping, said the fold had been removed on purpose: a branch keeps the condition it was
  given. **Measured,** both compilers release, in one sitting: the emission 3,149 → 2,348 ms
  and its bodies 3,018 → 2,209 - the statement stages 1,203 → 2, the lowering from the syntax
  (timed under `extraction`) 614 → 1,013, the passes after it as they were; the whole
  transpile 4.38 → 3.58 s by the wall. The compiler's own C++ 128,006 → 128,094 lines (4.33 →
  4.36 MB); the sixteen benchmarks 32,808 → 32,744. **50 of the 54 goldens re-pinned, read
  first by classification** (a declaration read as a set and every compiler-made name numbered
  by its use, then per hunk: the same lines in another order, a temporary's assignment folded
  into its read or the reverse, a declaration lost or gained; and per function the ordered
  calls, stores and returns): 2,042 hunks over 474 shapes - a branch's position and label
  numbers, a temporary's family and number, the local merge sharing a source local's slot, a
  call folded into its consumer or a temporary placed where it is read, declarations grouped
  by type and ordered by first use, a list built by appending each element as it is made.
  Twenty-five functions have their calls in another textual order, each read: the same calls
  on the same values. **The bench:** every benchmark's output agrees between the two
  compilers, and pinned to one logical processor (`pinab.mjs`) twelve interleaved runs put the
  mins between -5.7% and +6.2% (their sum +0.3%) and the medians between -13.7% and +7.8%;
  six rows asked again with forty runs on an idle machine - `sum` +2.5% and +3%, `push` +0.5%
  and -2%, `scene` -0.6% and -2%, `sexp` +0.9% and -2%, `respond` +0.6% and +1.5%, `graph` -9%
  and +1% (mins and medians) - where `graph`, asked once with other work running beside it,
  read +21% and +8%: the row's own swing, for the same binaries.
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the self-compile under the verifier, no finding, its emission the
  same as without it; the bootstrap fixed point holds.
- **The unfused concatenation goes** (2026-12-27; `--no-concat` and `ilNoConcat`,
  `src/linear/MergeConcat.kt`). The owner's word after step 1: delete the code a good
  default covers, the non-optimized concatenation among it. The flag skipped the fusion
  pass and nothing more - the emitter spells a `Concat` op one way, fused or not - so what
  it kept was the lowering's own shape for a chain, which could not build `Str + Char` and
  was run by one case. `stress/interp-separator` loses its `compiler-args` and runs fused;
  its shapes are the parser's choice either way. No golden moves.
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **The `when`-lowering's experiment switches go** (2026-12-27; `whenDispatchFlag`,
  `whenFirstCharFlag`, `whenCopySubjectFlag`, `src/parser/ParserOps.kt`). The owner's word
  after the concatenation's: a switch is for making the executed code faster, and a slower
  alternative behind one goes. Of the `when` over string literals (`specs/functions.md`),
  `--no-when-dispatch` turned the guard off - a label's test guarded by the subject's length,
  and for one byte by that byte - so the chain compared every label; `--when-copy-subject`
  forced the template for a place subject, the A/B the copy was measured by ("not a mode to
  ship"); and `--when-first-char` was the one opt-in, a first-byte guard on a longer label,
  measured and not paying. The lowering as it ships is unchanged, and no golden moves. The
  `--show*` flags stay, by the same word: they show, they choose nothing.
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **Nine functions nothing calls are deleted** (2026-12-27). A scan for a definition whose
  name appears nowhere else in `src`, `modules` and `tools` - taken once the four plain-body
  callers of the statement stages were gone - finds 47, and 38 of those are a module's or the
  prelude's own surface, a program's to call. The nine in the compiler: `ilLambdaLower` (a
  lambda in the label form goes through the three stages where it is met, `lambdaOf`);
  `ilUnsupportedReason`, `expectedCallable`, `isUnitType` and `namedType` (the old printers'
  helpers); `semaYieldElement`; `SemInfer.spellableName` (the free `semSpellableName` is what
  is asked); and the parser's `boolLiteralAt` and `breakNode`. No emission moves: 237/237
  with the goldens; the compiler's own C++ 127,971 to 127,837 lines.
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **The spelling writes the ops** (2026-12-27; `IlPrint.kt`, `IlPrintCall.kt`,
  `src/codegen/`; `callValueType`, `src/linear/LinearFormCall.kt`; the reading and the record
  are `impl_specs/linear-form-next-session.md`, "Step 2's reading" and "Step 2's record"). The
  second step of the owner's priority after the form was finished - the old code that is not
  the form's goes. The emitter rebuilt a syntax node for every operand it spelled and printed
  it with the expression printers, which resolved each call again by name and asked the type
  oracle for every type a rebuilt node did not carry: 61,019 questions over the compiler's own
  sources, 12,515 of them answered empty. A value being spelled is an `IlVal` now - a slot by
  name, a constant, a member, an index, a dereference, a borrow, an operation or a call over
  operands - and its text and its type are both read off the form; a call is spelled from its
  record, an index and a binary from their operator's. **The reading** (the oracle's answer
  muted one node shape at a time, the emission compared): `this` moves 1,327 lines of the
  compiler's own C++ and 88 corpus cases; a call's natural return type 357 lines; a member's
  type 11 lines in 3 cases; a dereference's pointee 6 lines in 13; an index's type one line;
  any other name 3 cases; a binary, a unary, a copy, a box, a generic name and every literal
  kind move nothing. So five answers come off the form: the receiver's class; a call's value
  type - `IlMethod.valueType`, new, `returnType` being the destination's type all along - and
  a member's, an index's and a dereference's types, the oracle's own arms made free functions
  over a type (`semMemberType`, `semIndexElementType`, `semDerefType`, `semOperatorGetReturn`)
  and asked by the oracle and the printer alike. **Deleted:** the sixteen node builders and the
  stamp globals (`IlSlot.kt`, 591 lines), `CgCall.kt` (968), the expression printers of
  `CgExpr.kt` and `CgResolve.kt` (223 and 370), `cgPrecedence`, the node `protocolCall`, the
  `IlSlotType` and `IlCallRecord` attribute kinds, and `Emitter.inferType` - the oracle's
  bridge at emission. What stays of the two printer files is what other passes ask. **Held to
  the emission:** nothing moves - the 156 corpus cases that emit byte-identical, plain and
  under `--verify-il`; main's whole tree under the compiler before and under this one (127,837
  lines); the fixed point at 128,400 lines. **An adversarial review** - a second agent, the
  first cut frozen beside the compiler before, its own probes - moved one program outside the
  corpus and the tree, closed before the commit: an index value the extraction had not asked
  about (a store's span-direct target, no record and no destination) answered the element's
  type where the oracle asks a declared `operator get` first; it asks the oracle's question
  now. **Found, open:** a span write whose element declares `operator get` and no `operator
  set` is spelled as a store into what the by-value getter returns - C++ that did not build
  before either; the refusal the non-span path makes is skipped when the write went
  span-direct. **Measured,** both compilers release, in one sitting: the spelling 596 -> 514
  ms, the extraction 886 -> 902 (one question per call into a declared slot), the emission
  2,024 -> 1,949; the whole transpile 3,099 -> 3,045 by the wall. The compiler's own C++
  127,837 -> 128,400 lines (4.37 MB); the printer is 2,293 lines of Simse beside the 2,152 of
  builders and printers it replaces. No golden moves.
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **The lowerer lowers three shapes the statement path lowered for a machine** (2026-12-28;
  `call`, `closureReachesCallable`, `src/linear/LinearFormCall.kt`;
  `typeBinaryFromOperands`, `src/linear/LinearFormExpr.kt`; `SemInfer.binaryFromTypes`,
  `semTypeOfBinary`, `src/sema/TypeInferCall.kt` and `TypeInfer.kt`). The first cut of the
  machine's lowering to the ops (the entry after this one) was probed against the compiler
  before by a second agent, old against new, and three shapes came back that the statement
  rewrite lowered and the lowerer did not - each already wrong in a plain function on the
  compiler before, so each is fixed here, first and on its own. **A call whose callee is an
  expression** (`fs[0](5)`): the lowerer read a callee's name, found none on an index
  expression, and the call went out under an empty one - spelled as its own argument list,
  `fs[0](5)` answering `5` silently, in a plain function too. The callee is read into a slot
  and the call names it, as a lambda called where it stands; the arguments convert against the
  callable's own signature. **A lambda local passed to a callable parameter**
  (`applyTwice(f, 1)`): the closure struct's `operator Func<...>()` is what makes it reach, and
  the type rules cannot see a class the lowering makes, so the argument check refused what the
  emission did; the check asks the closure table last. **A binary over an operand the rules
  cannot read** (`inner(a) + 1`, `inner` a lambda local): the destination was `?` and a lambda
  whose result it was answered nothing (`C2562`, `C2440`). The binary rule is one function over
  two operand types now, asked by the rule with the types it infers and by the lowerer with the
  types the frame gave the operand slots when the rules' answer over the syntax is empty.
  **Measured first:** no indexed callee in the corpus or the tree; no binary with an untyped
  destination over the compiler's own IL (2,327 bodies); three over the corpus's (6,009), all
  with an operand that is itself untyped, which the rule leaves alone. Nothing that compiled
  moves.
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **An argument the rules cannot name is typed by the frame, and packed** (2026-12-28;
  `argumentType`, `packStart`, `loneIsList`, `packArguments`, `packArgument`,
  `ilStringItem`, `ilListOfType`, `convertArgument`, `src/linear/LinearFormExpr.kt`;
  `typeValueFromFrame`, `src/linear/LinearFormLower.kt`, `valueOf`, `LinearFormStmt.kt`). The
  class of the entry on the three shapes, continued, and found twice: by the hunter's sweep in
  a machine (`yield "f=${f(1)}"`, `C2664` - a lone argument of a pack parameter the rules
  cannot name, passed as it stood), then by its next sweep as a *lost* shape (`listOf(f(1))`
  in a machine ran on the compiler before's rewrite path, whose type pass typed the call, and
  the lowerer refused it by name). An argument's type is read frame first now - a call through
  a local by its callee's own type, a binary, a member read or an index over such operands by
  the rules' own arms - by the pack's decision, the `listOf` element, a generic callee's
  bindings and the argument conversion; a lone list argument at `listOf` is the list itself
  and types its destination; a value slot the rules left untyped is typed after the lowering
  by the same question. **Found, the other way round:** the whole family compiles in plain
  functions too, refused on the compiler before. **Not held:** a `for` over a list whose
  literal holds such an item - the parser's desugar asks the analyzer, which cannot type it;
  refused on the compiler before alike (`ai/status.md`). The compiler's own C++ 128,579 ->
  128,850 lines (4.38 MB).
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **A lambda with no value given reaches a callable that answers `Unit`** (2026-12-28;
  `closureReachesCallable`, `src/linear/LinearFormCall.kt`). The closure table the argument
  check asks (the entry on the three shapes) left the return out of a lambda's callable type
  when the body gives no value, so an empty-bodied lambda local passed where `(Int) -> Unit` is
  wanted was refused by name in a plain function, on the compiler before too; the refusal
  stands where a value is wanted. The compiler's own C++ 128,850 -> 128,854 lines (4.38 MB).
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **The slot minter never takes a name the frame holds** (2026-12-28; `freshSlot`,
  `freshExprSlot`, `src/linear/LinearFormFrame.kt`). `freshSlot` and `freshExprSlot` named a
  temporary from a counter without asking the frame, and a source may write one of the family
  (`var _sm_base7: Int`): the flat frame answers for a name, so a call the temporary named wrote
  the local - `fs[0](5)` answered `5` for `1005`, silently, on the compiler before. The minter
  takes the next name the frame does not hold. Found by the adversarial review of the machine's
  move to the ops. The compiler's own C++ 128,854 -> 128,883 lines (4.38 MB).
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.
- **A yielding body is lowered to the ops** (2026-12-28; `LinearFormMachine.kt`,
  `MachineIl.kt`, `src/linear/`; `ilLowerYieldable`, `emitMachineLowered`,
  `src/codegen/IlMachine.kt`; `ilVerifyMachineStep`, `src/linear/VerifyIl.kt`; the reading,
  the plan and the record are `impl_specs/linear-form-next-session.md`, "Step 3's reading",
  "Step 3's plan" and "Step 3's slice-1 record"; the design is `impl_specs/yield.md`). The
  first slice of step 3, and the first of "the old code that is not the form's goes" that
  deletes a rewrite. A function that yields was a statement rewrite: the body lowered to the
  label form, the type pass run over it, and `Yield.kt` (1,522 lines) reading it statement by
  statement to decide which names became `this-><name>` fields, stamping a lambda's class for
  it, expanding a suspend marker. It is lowered now as any body is - by the lowerer every
  plain function goes through, in the frame a method has - with a kit writing what a body has
  not (a `yield` is a store, a branch number, a `return` and the resumption label; the
  dispatcher, a chain of tests, is built last once the count of suspensions is known) and a
  pass making the instance from the ops: every parameter and local is a field; a lowering
  temporary is one when it is live at a resume (liveness over the ops to a fixed point -
  nothing reaches the rule today; it stays for the task's kit, and the verifier reports the
  shape if the rule is ever wrong) or when a field's definition keeps its address (a worklist
  over definitions, seeded by the stores into fields, reading the call record's own `places`
  and `writes` where the rewrite over-approximated "any argument that was a name"); and every
  use of a field goes through `self` in the shapes the label-form extractor already made - a
  store after the definition, the field's address for a receiver or an object, an untyped
  read inlined where the op takes the place - plus a typed read for everything else, because
  two readers decide by a slot's type and the pass runs before them. **Deleted:** the yield's
  rewrite (`Yield.kt` 1,522 -> 876; what stays has a caller in `Task.kt`), `emitMachine`, the
  old `registerMachineType`, `ilMachineMethod`, the stamp branch of `lambdaOf`; the three
  statement stages run for a task's bodies alone. **Held to behaviour:** the corpus 237/237
  under `--verify-il` with the goldens off and with the for-walk off; with the goldens on 227
  byte-identical and ten machine cases moved, each read by classification before it was
  pinned - names and field order, a field the held rule keeps that the rewrite did not, a
  direct index for a bound span, a `Str` store that is the copy itself, temporaries in their
  block, a call through a typed copy of a callable field. The compiler's own emission differs
  from the compiler before's in 28 hunks, all in the nine machines. **The adversarial
  review** - seven rounds before the code moved - and **a hunter**, old against new over 155
  programs in three configurations and then a sweep of 59 shapes of the class "what the
  statement path lowered and the lowerer does not", closed before the commit: an internal
  error on an untyped local (refused at the local now), a flaky `&x` (a per-slot table read
  past its marks), a dead bare-name statement refused where a plain function takes it (only
  the kit's refusals are taken before the pass now), and what they found in the lowerer -
  three shapes the rewrite lowered and the lowerer did not (`e705671`), a lone pack argument
  the rules cannot name, a `Unit`-answering lambda refused, a minter that could take a
  source's name - fixed there first, the four entries above. **Found, the other way round:** a
  `select`/`where` chain drained inside a yielding body compiles here and not on the compiler
  before; a lambda nested two deep runs here and is refused by the compiler before's machine.
  **Not held:** the emission, and which temporary is a field. The compiler's own C++
  128,883 -> 129,886 lines (4.41 MB).
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.

- **A task body is lowered to the ops** (2026-12-28; `LinearFormTask.kt`,
  `LinearFormMachine.kt`, `MachineIl.kt`, `src/linear/`; `ilLowerTaskable`, `emitTask`,
  `src/codegen/CgTask.kt`, `src/codegen/IlMachine.kt`; the record is
  `impl_specs/linear-form-next-session.md`, "Step 3's slice-2 record"). The second slice of
  step 3. A `suspend fun` was a statement rewrite: the body lowered to the label form, the
  type pass run over it, and `Task.kt` (1,482 lines, on what was left of `Yield.kt`) reading it
  statement by statement to make its fields, hoist its temporaries and rewrite its
  suspensions. It is lowered now as any body is, in the frame a method has, with a task kit
  writing the suspension (`fTask(args)`, `tasksSuspendAt(handle, k)`, a `return`, the label
  `LTk`, `<f>_smResult(handle)`, `tasksReleaseHandle(handle)`, `handle = null`), the
  completion (`tasksFinish()` and a `void` return), the result field and the dispatcher; the
  pass makes the instance from the ops (`_sm_f<id>` fields: every parameter and local, the
  result, each handle, the temporaries that cross a resume or whose address a field holds).
  The returned view is refused on the form (`ilTaskReturnRefusal`, a taint over the ops) at
  the `return`. **Deleted:** `Task.kt` and `Yield.kt` (`Task.kt` 1,482 lines, `Yield.kt` 876),
  the old statement rewrite; `CgTask.lowerTask` lowers from the syntax and `emitTask` emits
  the unit. **Held to behaviour:** the corpus 237/237 under `--verify-il` with the goldens off
  and with the for-walk off; with the goldens on, 232 byte-identical and five task cases
  (`for-walk-counter`, `for-walk-plan`, `for-walk-suspend`, `span-place`, `span-shapes`)
  moved, read by classification before they were pinned - field order and numbering, the held
  rule's address fields, and the for-walk's placement of the synthesized factory and accessor.
  **Found on the way, closed:** a task handle was left a local of the step because
  `tasksReleaseHandle`'s record counts its argument as written - the handle is a field of its
  own now; the synthesized factory and accessor were not placed for the for-walk's proof -
  the task kit places them as the rewrite did (`TaskCallees.kt`); the returned-view taint
  reads a deref of a value as its address and a pack of tainted items as tainted. The
  compiler's own C++ 129,886 -> 127,023 lines (4.31 MB), under the verifier clean; the fixed
  point holds.
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.

- **The statement stages are deleted** (2026-12-28; `src/linear/LinearFormNode.kt`,
  `LinearFormCall.kt`, `LinearFormFrame.kt`, `LinearFormStmt.kt`; `src/sema/TypeInfer.kt`,
  `TypeInferExpr.kt`; `src/codegen/`, `src/compiler/`; the record is `impl_specs/linear-form-next-session.md`,
  "Step 3's slice-3 record"). The last slice of step 3: every body is now lowered by the
  one lowerer - a plain body by `ilLowerUnit`, a machine's method by `LinearFormMachine.kt`
  and `MachineIl.kt`, a task's `run` by `LinearFormTask.kt` - so nothing goes through the
  statement lowering or the type pass over statements. **Deleted:** `Linear.kt` (494
  lines), `Simplify.kt` (405), `SimplifyNames.kt` (602), `ExpressionLowering.kt` (470),
  1,971 lines in all; `semInferTypes` and its statement walk (`stmts`, `stmt`,
  `destructureStmt`, `markCtorFallback`, `isCtorCall`, `isCtorReturn`, `isInitByValueCtor`,
  `isUnionClassType`, `isInitByValueType`, `declarable`, `SemInfer.spellable`,
  `resolveTypeAliases`, `semWithType`); the unstructured extraction (`ilExtractUnit`,
  `IlExtractor.structured`, `dumpIlUnit`, `emitBodyAt`, `ilSpanReadBody`); the dead
  diagnostics (`cgLowerWhere`, `cgDiagStmt`/`cgDiagStmts`, the `lowering` topic, the
  rounds/finishing reports, the `Lower`/`Infer`/`Finish` time slots); the label-form arms
  (`StmtLabel`, `StmtGoto`, `StmtIfTrue`/`StmtIfFalse`, `ilCategoryName`); and
  `impl_specs/linear-lowering.md` (593 lines), its still-true shapes moved to
  `linear-il.md`. The node helpers the form still uses are in `LinearFormNode.kt`;
  a lambda's body is lowered straight from the syntax. **Held to behaviour:** the corpus
  237/237 under `--verify-il` with the emission goldens on, and 237/237 with
  `--no-for-walk --verify-il`; no golden moved. The self-compile under `--verify-il` is
  clean, and the fixed point is 127,023 -> 122,012 lines (4,312,044 -> 4,134,144 bytes).
  Verified: `bun tools/stress.js` - **237/237** with the emission goldens under `--verify-il`,
  and with the walk off; the bootstrap fixed point holds.

- **The span write's target is built-in pointer indexing** (2026-12-28; `IlEmit.kt`'s
  `SetIndex` arm, `SemaCall.kt`'s `exprType`; the record is
  `impl_specs/linear-form-next-session.md`, "Step 4's slice-1 record"; cases
  `stress/span-element-operator`, `stress/diagnostic-span-getter-local`,
  `stress/diagnostic-span-getter-write`). `Span<Box>` with `Box.operator get(index)` and no
  `operator set` emitted `ns1_get(s.ptr, 0) = ...` (C2440): the span's synthetic
  `base.ptr[i]` store target was a generic `Index` that looked up the pointee's getter.
  It is marked as a built-in pointer element index (`record = -1`) and typed as the
  pointee now, so the target is `s.ptr[i]` with type `T`. `Analyzer.exprType` sends
  `ExprIndex` to the oracle, so an inferred local from an index keeps its type and
  `checkOperatorIndexWrite` reports `'set' is not declared for this receiver...` for
  `s[0][0] = 2` and `val b = s[0]; b[0] = 2` instead of the emitter's internal error.
  A rule making source-level `*T`/`&T` indexing built-in was tried and refused: automatic
  dereference applies the pointee's operator (`specs/memory-model.md`), and 15 corpus
  cases failed; only the synthetic span target and the checker's missing index type were
  wrong. `stress/objects`' golden moved by classification (the checker now types
  `counts[0]` as `Opt<Int>`, so `expandResOptMember` rewrites `counts[0].value()` and the
  address passes inline; two fewer temporaries, same output). The compiler's own C++
  122,012 -> 122,017 lines (4,134,144 -> 4,134,402 bytes).
  Verified: `bun tools/stress.js` - **240/240** with the emission goldens under
  `--verify-il`, and with the walk off; the bootstrap fixed point holds.

- **The plain call's record answers the spelling** (2026-12-28; `LinearFormCall.kt`,
  `IlPrintCall.kt`, `IlEmit.kt`; the record is `impl_specs/linear-form-next-session.md`,
  "Step 4's slice-2 record"). `LinearFormCall.kt` now puts the resolved declaration's index
  into `IlMethod.declAt` on plain function call records; `IlPrintCall.kt`'s `Name` arm
  reads the declaration for parameter types and receiver, `IlMethod.symbol` for a resolved
  native and `IlMethod.packageName` for a resolved declaration (including an empty prelude
  package; `ilSretKey` reads the symbol and package first too). The
  `findFunction`/`functionPackage`/`nativeSymbols` lookups remain counted fallbacks: over
  the 240 corpus cases and the 13 compiler roots the `--diagnostics il` fallback lines
  count `findFunction` 1,286 (60 compiler), `functionPackage` 1,040 (60), `nativeSymbols`
  1,445 (862), and `ilSretKey`'s `functionPackage` 786 (60) - scalar/`Str` conversions and
  generated task helpers have no declaration, and `@SmGen` natives keep their symbol in
  the emitter table (`spanOf` is 854 compiler hits). No golden moved; the compiler's own
  C++ 122,017 -> 122,273 lines (4,134,402 -> 4,142,531 bytes). The self-compile under
  `--verify-il` is clean and the fixed point holds. Verified: `bun tools/stress.js` -
  **240/240** with the emission goldens under `--verify-il`, and with the walk off.

- **Constructions, static calls and native extensions come from the record** (2026-12-28;
  `LinearFormCall.kt`, `LinearFormExpr.kt`, `LinearFormStmt.kt`, `IlPrintCall.kt`,
  `IlPrint.kt`, `IlEmit.kt`, `IlCodeGen.kt`, `SpanHoistIl.kt`, `TypeInfer.kt`,
  `CgCore.kt`, `Codegen.kt`; the record is `impl_specs/linear-form-next-session.md`,
  "Step 4's slice-3 record"). A plain data-class construction (non-raw) is recorded as
  `IlMethodKind.Constructor` with its type index in `staticBase`, and the printer spells
  the aggregate brace form from that type node; `dataClassNames` is deleted
  (`ilDataClassDecl` answers over `types`). A static call carries its symbol in
  `IlMethod.symbol` (`staticNativeSymbol` at extraction) and the printer reads it;
  `staticCallSymbol` stays for the reach walk. A member record for a native extension
  carries the symbol and whether its receiver pattern is a handle (`nativeRecvHandle`,
  keyed into the method table); `ilFindNativeExt` is deleted and `ilMemberDeclaration`
  returns -1 for a non-`Declared` surface. Compound `+=` on a local writes the
  `plusAssign` record into its op (read by `IlEmit.kt`, the facts by `IlCodeGen.kt`).
  `SemExtFact` carries the symbol (`fillFacts` from `CgNativeExt`), `SemFacts.nativeSymbols`
  carries each native declaration's symbol (read by plain calls, protocol calls and
  `ilSpanMethod`), and the printer's `nativeSymbols` fallback is deleted; `ilSretKey`
  answers "" for a `Constructor`. The removed lookups counted `nativeExtensions member`
  7,549, `staticCallSymbol` 4,790 (hit 38), `plusAssign param` 2,870, `plusAssign emit`
  1,787, `dataClassNames` 1,489 plain / 53 generic, `ilMemberDeclaration` 798 (hit 362)
  and `nativeSymbols` 1,447; what remains is `findFunction` 1,286, `functionPackage`
  1,040, `sret functionPackage` 786, `ilMemberDeclaration` 32 (hit 2, compiler) and
  `receiverFnByName` 3. No golden moved; the compiler's own C++ 122,273 -> 122,633 lines
  (4,142,531 -> 4,154,081 bytes). The self-compile under `--verify-il` is clean and the
  fixed point holds. Verified: `bun tools/stress.js` - **240/240** with the emission
  goldens under `--verify-il`, and with the walk off.

- **A name used as a value carries its resolution on the body** (2026-12-28;
  `LinearForm.kt`, `LinearFormStmt.kt`, `IlPrint.kt`, `TypeInfer.kt`, `CgCore.kt`; case
  `stress/callable-native`; the record is `impl_specs/linear-form-next-session.md`,
  "Step 4's slice-4 record"). `ilNameText` searched the emitter's `functionPackage` and
  `nativeSymbols` tables for every non-local name it spelled - the shape of a function
  or prelude native standing as a callable value. Over the 240 cases and the 13 compiler
  roots the `--diagnostics il` reading counted `functionPackage` 31 (22 compiler:
  `plusOne`, `twice`, `matchName`, the code generators) and `nativeSymbols` 0; the
  remaining raw names were the builtin callee texts `ilSretKey` spells (`println`,
  `Char`, `Int`, `Str`, ...) and package-less prelude names. `SemFacts` now carries the
  emitter's `functionPackages`, `IlBody` has `namePackages`/`nameSymbols`, and `nameOf`
  records a non-local, non-static name's resolution there (`noteValueName`);
  `ilNameText(il, name)` reads the body's tables and the two lookups are deleted. A new
  case, `stress/callable-native`, passes the native `bitWidth64` as a callable value and
  pins `simse_bit_width64`. No golden moved; the corpus is 241 cases; the compiler's own
  C++ 122,633 -> 122,719 lines (4,154,081 -> 4,157,211 bytes). The self-compile under
  `--verify-il` is clean and the fixed point holds. Verified: `bun tools/stress.js` -
  **241/241** with the emission goldens under `--verify-il`, and with the walk off.

- **The constant globals are decided on the form** (2026-12-28; `IlConstScan.kt`,
  `ConstGlobals.kt`, `ConstIl.kt`, `LinearForm.kt`, `Codegen.kt`, `CgTask.kt`,
  `IlMachine.kt`, `CgEmitFn.kt`, `CgEmitType.kt`; the record is
  `impl_specs/linear-form-next-session.md`, "Step 4's slice-5 record"). The candidate
  globals stay the module-level declarations (`ilConstCandidate`); whether one stays
  constant is now read off the lowered ops of every emitted body - `SetStatic` writes the
  name, `GetStaticAddr` takes its address (a method's receiver and a handle argument
  alike), a `GetStatic` alone is a read - so the AST body walk and its name-based
  `bound`/`borrowed`/`handleFns` dictionaries are deleted. `IlConstScan.kt` lowers every
  emitted body before the optimizer's first constant fold and keeps each plain body's and
  destructor's unit in `Emitter.ilHeldUnits` for its own `emitSyntaxAt`; nothing is
  lowered twice. Measured on the compiler's own roots interleaved with the previous
  compiler: emission 2,210 -> 2,265 ms (+2.5%) - a dry pass without the cache was +72%
  and was refused. The form's table differs from the syntax walk's in 30 names (it keeps
  what the name-based rules refused - `budget`, `N`, `self`, `IL_MACHINE_YIELD`,
  `IL_MACHINE_TASK`, the SDL/SK constants of `minui-*` - and refuses `EditPrintable`,
  whose index read is a `GetStaticAddr`); on the form 10 programs keep 132 constants and
  the fold fires 191 times (compiler: 6 constants, 29 folds). One golden moved,
  `stress/minui-layout`, classified: a folded constant writes a typed temporary
  (`_sm_base19 = 372645892;`) by the literal-`SetVar` rule, the same values, same stdout;
  re-pinned. No program's output changed; the compiler's own C++ 122,719 -> 123,027 lines
  (4,157,211 -> 4,168,666 bytes). The self-compile under `--verify-il` is clean and the
  fixed point holds. Verified: `bun tools/stress.js` - **241/241** with the emission
  goldens under `--verify-il`, and with the walk off.

- **The old stages' leftovers are cleared** (2026-12-28; comments in `IlCodeGen.kt`,
  `IlMachine.kt`, `LinearForm*.kt`, `MachineIl.kt`, `OptimizeIl.kt`, `TaskCallees.kt`,
  `VerifyIl.kt`; `tools/_foldscan.mjs`; the record is
  `impl_specs/linear-form-next-session.md`, "Step 4's slice-6 record"). Comments that
  still pointed at a deleted stage or file (`Yield.kt`, `Task.kt`, `label-form`, `the
  statement rewrite`, `src/optimizations/`, the finishing loop) now name what holds the
  code (`LinearFormMachine.kt`, `LinearFormTask.kt`, `MachineIl.kt`, the form and step
  3). `IlEmit.kt`'s `SetIndex` arm was re-read after slice 1: the span-direct target is
  the built-in pointer index (`record = -1`, typed by the pointee) and the no-setter
  refusal sits at the getter lookup, so no change was needed. `tools/_foldscan.mjs` is
  kept as a measurement tool (nothing in the compiler depends on it) with its header
  saying `--diagnostics il`'s `ilTypedTempFolds` count is authoritative. Comment-only:
  the emission is byte-identical at 123,027 lines (4,168,666 bytes); no golden moved.
  Verified: `bun tools/stress.js` - **241/241** with the emission goldens under
  `--verify-il`, and with the walk off; the fixed point holds.

- **A callable value is the callee, and the record answers the plain call's spelling**
  (2026-12-28; `TypeInferCall.kt`, `ConstParams.kt`, `LinearFormCall.kt`,
  `LinearFormExpr.kt`, `IlPrintCall.kt`, `IlEmit.kt`, `CgCore.kt`, `CgResolve.kt`,
  `Codegen.kt`, `LinearForm.kt`; case `stress/callable-sret`; the record is
  `impl_specs/linear-form-next-session.md`, "Step 5's slice-1 record"). A callable
  parameter/local/static whose name a top-level function owns is typed by the binding
  (`SemInfer.callReturn`), not the declaration; the old name fallback in
  `IlEmit.ilSretKey` rewrote its call into the declaration's out-parameter ABI
  (`f(&_sm_expr1, 3)` on a `Func<Str(Int)>`, C++ C2064), and `ConstParams` counted it as
  a call site of `fun f` and dropped the argument (`ff()` on a `Func<Int(Int)>`). The
  pass tracks the bound names of a function, class and lambda (`cpCollectBound`,
  `cpAddBinding`, `cpCopyBound`, `cpOpensScope`), and skips and never rewrites a shadowed
  call. The spelling's name lookups are gone - `findFunction`, `findReceiverFnByName`,
  `functionPackage` and the `sret` fallbacks, `receiverFnByName`, and
  `ilMemberDeclaration` reads the record's `declAt`; the tables nothing else reads
  (`plainFunctionNames`, `receiverFnNames`) are deleted. `callTarget` settles the
  `@SmGen("kt")` declaration/generated pair on the non-native one; the Opt/Res surface
  rename is asked at extraction (`simse_optValue`); an explicit generic callee's
  package/symbol rides `IlBody.namePackages`/`nameSymbols`; a source call to a generated
  task helper takes the suspend function's package. `stress/statics-init`'s golden moved
  and was re-pinned (the callable static call is typed now, so the `Str` temporary stays
  named; same stdout), and three cases fold a constant parameter they used to decline
  because the value-use walk no longer reads a prelude local as a use of a program
  function (`task-condition`, `yield-for`, `yield-span`; same stdout). No program's output
  changed; the compiler's own C++ 123,027 -> 123,297 lines (4,168,666 -> 4,176,085
  bytes); the corpus is 242 cases. The self-compile under `--verify-il` is clean and the
  fixed point holds. Verified: `bun tools/stress.js` - **242/242** with the emission
  goldens under `--verify-il`, and with the walk off.

- **The operator records answer the spelling, and the scan's lowerings are kept for
  emission** (2026-12-28; `IlPrint.kt`, `IlEmit.kt`, `LinearFormStmt.kt`,
  `LinearFormSig.kt`, `IlConstScan.kt`, `Codegen.kt`, `CgTask.kt`, `IlMachine.kt`,
  `CgEmitType.kt`; the record is `impl_specs/linear-form-next-session.md`, "Step 5's
  slice-2 record"). `ilOperatorFn`, `ilFindExtensionFn` and `ilOperatorBinaryFn` are
  deleted; `ilIndexOperator`/`ilBinaryOperator` read the value's record, with a negative
  record the built-in spelling. `SetIndex` carries the `get` operator's record beside the
  `set` one: the extraction asks it only when no `set` exists, and the emitter uses it for
  the read-only refusal and the built-in target's index spelling. A local compound
  assignment records the native `plusAssign` first, else the binary it folds to
  (`operatorRecord(binOp)`), and the emitter's compound fold spells from that record. The
  constant-global scan keeps the tasks, machines and static initializer units it lowers
  (`ilHeldTasks`, `ilHeldMachines`, `ilHeldStatics`), and the emission passes take copies
  (`ilTaskLowered`, `ilMachineMadeFor`, `cgStaticInitBody`'s held unit), so the held form
  stays untouched and no body is lowered twice; the static scan applies the emission's
  prelude reach filter so groups line up. Emission is byte-identical to the previous
  compiler over the 159 emitting corpus cases and the compiler's own C++; no golden moved.
  The compiler's own C++ is 123,289 lines (4,175,484 bytes); the fixed point holds. The
  self-compile under `--verify-il` is clean. Verified: `bun tools/stress.js` - **242/242**
  with the emission goldens under `--verify-il`, and with the walk off.

- **The escape (retention) analysis moves onto the form** (2026-12-28;
  `src/linear/EscapeIl.kt`, `src/codegen/IlEscapeScan.kt`, `CgTask.kt`, `Driver.kt`,
  `PromoteRefs.kt`, `BorrowParams.kt`; `src/parser/EscapeParams.kt` deleted). The pre-sema
  syntax walk is gone: the same name-keyed fixpoint grows from below over the ops of the
  held units `ilConstScanForm` already lowered. Each unit's scan keeps per-slot provenance
  (an address derivation `Addr`/`FieldAddr`/`IndexAddr`/`Box`/handle `Deref` roots at the
  declaration parameter; a value read `GetField`/`GetIndex`/arithmetic drops the root), so
  call arguments and stores/returns/captures map to the right tree parameter (receiver 0,
  `<this:>` extensions and machine/task `self` slot-1 shifts preserved). The declared
  handle type (`&T`/`*T`/`PList`/bare type parameter) decides the store rule, so a value
  copy of a value parameter no longer escapes (the old tree pass escaped every stored
  parameter); implicit borrow addresses are no longer mistaken for explicit `&`/`*`.
  `--showEscape`/`--diagnostics escape`/`--no-escape` and `print`/`println` borrow
  mapping are unchanged. Emission is byte-identical over the 244-case corpus, both passes
  with `--verify-il`; the self-compile under `--verify-il` is clean and the fixed point
  holds. Verified: `bun tools/stress.js` - **244/244** with the emission goldens under
  `--verify-il`, and with the walk off (`--no-for-walk`).

- **The remainders around the form go: fresh-handle eligibility, task yield refusal and the
  concat reach read the held units** (2026-12-29; `CgCore.kt`, `CgTask.kt`, `IlConcat.kt`,
  `EscapeIl.kt`, `LinearFormStmt.kt`, `LinearFormTask.kt`; the work `impl_specs/il-only-plan.md`
  was written around). `freshReturnCount`'s AST walk is replaced by `ilFreshReturns` over the
  held unit's ops (every return is a `CallCtor` destination and an `IlVarKind.Expression`
  temporary, at least one return, no lambdas/closures); `collectFreshHandles` runs after
  `ilConstScanForm` (the reach's own lowering since the 2026-12-29 reach entry). `linHasYield`
  and `ilContainerStmts` are deleted - the lowerer refuses a `StmtYield` in a task
  (`IL_MACHINE_TASK`) - and `TskTask` keeps only `fields`; `EpProv.hasRoot` is deleted.
  `ilConcatCapable`'s syntax walk is replaced by `ilConcatCapableBody`/`Unit` over the held
  units: a `+` or `fmtStr`/`fmtStrWith` whose destination type is `Str` (the rule
  `plusParts`/`fmtParts` apply), so a machine's expanded `i++` on an `Int` slot is no
  candidate. Twenty-two goldens were re-pinned after classification: each is only the
  unused concat trio (`strAddInt`/`strCountDigits`/`strBoolView`) and its `"false"`/`"true"`
  pool entries dropping out of programs whose only `+` is arithmetic; no program's output
  changed. The corpus is 244/244 with the emission goldens under `--verify-il` and 244/244
  with `--no-for-walk --verify-il`; the self-compile under `--verify-il` is clean (no stderr
  bytes), the fixed point holds at 121,029 lines (4,079,978 bytes), and the full iterate
  loop is green. Left: the syntax reachability walk (`collectProgramNames`/`collectNames` -
  deleted the same day, the next entry), operator operands in `EscapeIl` and dot-form
  generics.

- **The reach reads the held units: the last syntax walk over bodies is gone** (2026-12-29;
  `src/codegen/IlReach.kt` new, `src/linear/ReachIl.kt`, `CgEmitType.kt`, `CgEmitFn.kt`,
  `CgExpr.kt`, `CgReach.kt`, `CgTask.kt`, `Codegen.kt`, `IlConcat.kt`, `IlConstScan.kt`,
  `LinearFormStmt.kt`; the plan, and where the build left it, is `impl_specs/il-only-plan.md`).
  The reach - what the program reaches of the prelude: the bodies, sections and generators
  emitted, the types the emitted set is seeded from, the literals the string table pools, the
  for-walk's template counters - was `collectProgramNames`/`collectNames`, a walk over every
  program module and every reached prelude body's tree. It is read off the held units now, in
  two commits. The lowerer records what only the syntax says (`IlBody.sourceLiterals`,
  `forWraps`, `forSteps`, `spanIndexed`), and `ilReachOfUnit` folds a unit into an
  `IlReachFacts`: each call's name and symbol by its record, a native's symbol, the declared
  operator riding a `BinaryOp`/`GetIndex`/`SetIndex`, a function read as a value, the head of
  every type the frame's tables name, a construction's type. `collectReach` lowers every
  program body once, folds, and closes the prelude's declaration rules to a fixed point -
  lowering a prelude body on the round that first reaches it, so an unreached one is never
  lowered, and taking each unit's facts before a pass rewrites the form (the second reach and
  the plan's template counts, `ilReachTemplates`, read the facts). The concat trio, reached
  after the fixpoint by `ilConcatReachScan`, is lowered for its `sourceLiterals` alone
  (`ilConcatPoolHelperLiterals`). Deleted: `collectNames`, `collectProgramNames`,
  `reachOperandStringy`, `reachNameIsStr`, `staticCallSymbol`, `reachLocalTypes`,
  `cgOracleTypeIn`, `cgCountForTemplates` with the syntax for-template helpers,
  `cgReachHoldCount`, `ilConcatPoolLiterals`, `ilConstScanForm`, `ilAsyncUnitOf`.
  **Two of the walk's over-approximations were rules, and went:** a body reached by name for a
  receiver that "named nothing" (a `this:`-form extension) made `get` - reached for a span's
  operator - carry `Dictionary.get`, `Resources.get` and the `Opt`/`Res` union machinery into
  every such program (`reachesPreludeBody`/`preludeReceiverNamed` read the receiver through
  `cgReceiverPattern` now); and every prelude operator of a named type was reached, which on
  the exact form pulled `Span.get`/`set` and a `strops` section into programs spelling neither.
  **Found on the way:** the second reach's seeds were wiped by the new pass resetting the sets
  it was handed (`yield-for` did not compile: `atPtr`, a name only the walk spells) - the
  reset is the first reach's now; and a prelude function handed by name
  (`sort(compareLessThan)`) was reached by the walk as a bare name and by nothing since - the
  lowerer records it under the empty package (`noteValueName`). **The goldens:** 53 re-pinned
  after classification, 13,109 lines fewer in all and each net smaller, no program's output
  changed: 17 lose the 6-line `Str` `set` operator body that no store through a string index
  reaches; 28 lose 356 to 591 lines of the `Opt`/`Res` union machinery (one of them,
  `span-binding`, gains the 3 lines of `Span.set`, which a store spells and the walk reached
  late); 8 lose 12 to 179 lines of bodies a noise name reached - `Span.at` for a local named
  `at`, `Dictionary.get`, a `Range` with its `contains`, the list storage section.
  **`--diagnostics reach`** prints the sets, sorted. The bar was the owner's: the same class
  of conservative analysis, not the walk's bytes. The corpus is 244/244 with the emission
  goldens under `--verify-il` and 244/244 with `--no-for-walk --verify-il`; the self-compile
  under `--verify-il` is clean (no stderr bytes), the fixed point holds at 121,236 lines
  (4,087,603 bytes), and the full iterate loop is green. Left: operator operands in `EscapeIl`
  and dot-form generics.
