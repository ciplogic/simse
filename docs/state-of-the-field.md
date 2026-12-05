# State of the field

An honest snapshot: what Simse does today, what it does badly, what it does not
do at all, and where it sits among the alternatives. Numbers come from
[`impl_specs/capability-matrix.md`](../impl_specs/capability-matrix.md) and the
harnesses in `tools/`; the plan for the rest is
[`impl_specs/user-language-roadmap.md`](../impl_specs/user-language-roadmap.md).

## What is real today

**The language.** Scalars (`Int8`..`Int64`, `Float32/64`, `Char`, `Bool`), `Str`
with a string library, `List<T>`, `Array<T>`, `SmallVector<N, T>`,
`Dictionary<K, V>`, `Span<T>`, `Opt<T>`, `Res<T>`, `XmlNode`/`Attribute` (the
`xml` module),
`data class` (with methods), `union class` (a discriminated union: one field live at a time
under a generated `Sm<Name>Types` tag enum), `enum class` (with explicit values and
`toInt`/`fromInt`),
`typealias`, functions, methods, extension methods, lambdas (by-value capture),
`val`/`var` locals, file-level `var`/`val` statics, `if`/`else`, `when`, `while`,
`break`/`continue`, `return`, `yield` (a body that yields becomes a state
machine) and `for` (two forms, over anything with an `iterValues` - the `*x` form's `iter` -
be it a container, or a machine itself),
`null` for handles, memory operators (`&T` handles, `*T` pointers, `copy`),
reified generics, packages and imports, `main()` and `main(args)`, and an
`@SmGen` attribute to reach the implementation of a declaration wherever it lives: hand-written
C++ (`cpp`), a resource section (`res`), generated Simse source (`kt`, `json`), or a native
shared library's symbol resolved at run time (`native` - the P/Invoke shape:
`examples/sdl2` a window, `examples/http` a blocking socket library and an HTTP/1.1
server).

**The compiler.** Self-hosted to a fixed point: the published bootstrap
(`../simse_bootstrap/builds/simse_bootstrap.cpp`) builds a compiler with a C++ compiler
alone, and that compiler transpiles the sources back into the same file byte for byte. One
implementation, checked by `bun tools/iterate.js --full` - the bootstrap fixed
point and the end-to-end stress corpus (one folder per program under `stress/`) in one
command, with
`tools/bootstrap.js` and `tools/stress.js` as the tools underneath.

**The performance story.** Transpiling the compiler's own 50,212-line source
tree takes ~3.8 s (release, ~13k lines/s) with ~128 MB peak working set, and
the emitted 4.05 MB translation unit takes `cl.exe` ~30 s to optimize and
LTCG-link - the compiler's own share of a build is the small one. The runtime's dictionary is
the RTL's own: `SmDictionary` keeps one row per entry, with the cached hash and
chain link next to the key and value, so a probe touches one cache line and
iteration is a pointer walk (measured ~8x and deep copies ~5x the
`std::unordered_map` it replaced, and ~6% faster end to end on this workload);
its weak spot is hit lookups in cache-resident tables, where the
bucket-as-row-index indirection costs ~1.8x.

- **A straight-line program, measured.** `benchmarks/onebrc` has the naive 1 Billion
  Row Challenge - read 10M `station;temperature` lines (127.7 MiB), aggregate per
  station, print the report - written twice for the comparison: in Simse, parsing
  each line in place through `readLineView()`/`StrView`, and in C++ with the STL
  (`getline` + `stod`). A JavaScript aggregate validates both reports, which come
  out byte-identical:

| Implementation | Time | Throughput |
| --- | --- | --- |
| **Simse: in-place parse (`readLineView()`) and in-place aggregate (`getPtr`)** | **1157 / 1167 ms** | **116 / 115 MB/s** |
| C++ STL baseline (`getline` + `stod`) | 1340 / 1360 ms | 100 / 98 MB/s |
| Bun reference aggregate | 673 / 677 ms | 199 / 198 MB/s |

So the naive Simse program is **1.16x faster** than the naive C++ one on the same
data (the ratio has run 1.16-1.40x across sessions - the C++ baseline varies more
than the Simse program), and 1.72x behind the JS reference. Reading the line into a fresh `Str` per
line (`readLine()`) or into a recycled one (`readLineInto`) costs 116-66 MB/s on
the same program, which is why the in-place reader is the one the benchmark keeps.
The one gap that was squarely the *library*'s has since closed: `Dictionary.getPtr`
hands back the value's place, so the aggregate is updated where it lives instead of
`get`ting a copy and `insert`ing it back - two lookups per line where the C++ one does
one - and that was worth 7% of the loop (1246 / 1256 ms against 1157 / 1167 ms, the
same source and the same interleaved rounds). What remains is that the station name
and the temperature still become `Str` values. `benchmarks/onebrc/benchmark.md` has
the method, the numbers per reader and how to reproduce them.

**The deployment story.** One amalgamated `.cpp` per program, no runtime to ship,
no garbage collector, no reflection metadata. Programs are native binaries built
by a normal C++ toolchain.

## What is rough

Found by writing the docs and the examples for them - each of these is a real
program a user would try to write:

| Rough edge | What happens | Workaround |
| --- | --- | --- |
| Method on a temporary | `"a b".words()` fails to compile: the emitted receiver is a non-const reference | bind it to a `val` first |
| Chained method on a generic call | a generic call's result is typed from its arguments now (`twice(f, 5).toString()` resolves against `Int`), and a method on a function's own type parameter resolves through a protocol when the declaration constrains it (`when T: Printable`) | a bare type parameter with no protocol has no method to resolve: constrain it, bind the value to a typed local, or annotate the call's type arguments (`f<Int>(...)`) |
| Lambda body placement | a parenthesized `(x: Int) ->` followed by a newline is a syntax error | keep the body on the arrow's line, open a block there, or use the trailing brace form `f(x) { ... }`, whose body spans lines |
| Enum printing | `println(Color.Red)` prints an integer; there is no automatic member name | write a `when`-based `label()` function |
| Float printing | `println` goes through C++'s default formatting | format manually; a defined shortest-round-trip rule is on the roadmap |
| Error messages | position, source line and caret; a type mistake (an argument, an initializer, an assignment, a return, a member) is the compiler's own error at its line | `--no-check-types` turns the assignability comparison off |
| Confusing overloads | a lambda argument that fits both a plain `T` and a callable parameter of the same-named declarations is reported instead of silently picking the plain one | pass the instantiation explicitly (`pick<Int>(...)`) |
| Vocabulary | no `foreach` over a container (only `for` over a machine), no `when` pattern labels, no default parameter values, no capture-by-reference, no `Set`, no `map`/`filter` | `while` + `Span`, explicit code, `List` helpers; interpolation is `@name` in a backtick string or `$name`/`${expr}` in a quoted one |
| A container handed to a *spawned* task | `tasksSpawn(sizeOfTask(s))`, with `suspend fun sizeOf(text: Str)`, does not compile (`C2664`): a spawned task does not keep its spawner alive, so it cannot borrow the caller's container. An awaited call (`sizeOf(s)`) takes one by value like any call | declare the parameter a pointer and pass storage that outlives the spawner (a static), or pass a scalar |
| A suspension in a condition | `while (i + one() <= n)`, with `one` a `suspend fun`, is rejected - with a report that points into the prelude rather than at the condition | bind the call to a local first (`val o: Int = one()`) |
| A boxed machine | `val m = &gen(xs)` then `m.advance()` does not compile: `advance` is declared for the machine, not for its box; `for (v in m)` refuses it | hold the machine itself (`val m = gen(xs)`) |
| A `suspend fun` returning a view | `return spanOf(listOf(1, 2))` is refused at the `return`: the caller takes the result and then releases the task, so a view of the task's own storage would be dead on arrival | return the owner (`List<Int>`), or view the caller's storage through a pointer parameter (`spanOf(*xs)`) |
| A linq call on a value-yielding machine | `early(xs).toList()`, with `fun early(xs: List<Int>): ..Int`, does not compile: the linq methods are declared for `Yieldable<*T>`, a machine that yields through a pointer, so on a `..Int` machine `toList` resolves to nothing and C++ refuses what is emitted | declare the generator `..*T` and yield the element's address (`yield *x`); a `for` takes either machine |
| A linq call on a machine a task holds | `val m = ptrGen(ys)` in a `suspend fun`, then `m.toList()` after a suspension, does not compile (`C2664`): the receiver reaches the call a pointer deep (`_SmIter = M*`); in a plain function the same call builds | iterate with `for`, or collect in a plain function and hand the task the list |
| Ownership and borrowing | `&x` on a local boxes a *copy*, so a handle does not alias the local; `&T` cycles are not collected | borrow with `*x` (a raw pointer) when you mean "the original"; break cycles by nulling a handle |

## What is missing

In rough order of how soon a user of the language notices (the roadmap phases
these):

1. **More iterables** - `for` iterates anything with an `iter`: a container has one
   per container type (the prelude writes `List<T>`, `Array<T>` and `Span<T>` ones in
   Simse), a state machine is its own identity, and ranges (`for (i in 1..5)`, with
   `a until b`, `a downTo b`, `r step n`) carry theirs (`src/rtl/Range.kt`). A
   `Dictionary` is next; walking one still means `for (k in d.keys())`.
2. **String formatting** - `fmtStr`/`fmtStrWith` and interpolation in both spellings -
   `@name` in a backtick string, Kotlin's `$name`/`${expr}` in an ordinary one - cover the
   template case, and a protocol (`Printable`) is now the way to
   write your own type's rendering - but the prelude protocols and a `println` that goes
   through them are not there yet, so values of a `data class` are still built with `+` and
   `toString()`.
3. **Pattern matching** - `union class` landed (a discriminated union, `specs/declarations.md`),
   so "one of these shapes" payloads exist; an exhaustive `when` is not planned - matching is
   `when (u)` with bare arm names (a comparison against a union value is its tag comparison),
   or `when (u.getTypeOf())`. Richer pattern labels (`is T`, `in 1..5`) are still open.
4. **The standard protocols** - the mechanism landed (`protocol` signatures and
   `when T: P` constraints, `specs/declarations.md`), so a `Printable`/`Hashable`/
   `Comparable` of your own is a declaration away and resolves at reification with no
   runtime support. What is missing is the *prelude* set (`Displayable`, `Hashable`,
   `Comparable` that `Dictionary`/`sort`/JSON read) and `data class` satisfying them
   implicitly.
5. **JSON** - `json.encode`/`json.decode<T>` generated from the types, plus a
   `JsonValue` for dynamic payloads. This is the flagship "Node-like" feature.
6. **Bytes and buffers** - endian-aware `Buffer`, hex/base64, checksums; HTTP
   bodies and binary formats need them.
7. **Sockets and HTTP** - a single-threaded `poll`-based service layer with a
   router. No threads, no TLS in-tree by design.
8. **Toolchain** - `simse init/build/run/test` for a user project, **Linux and
   macOS**, module manifests with versions, a formatter, an LSP with caret
   diagnostics, in-language tests.
9. **Runtime ownership** - the rest of the RTL moves from hand-written C++ into
   Simse (`object` declarations, `specs/statics.md` slices 2-5), so a user program
   is Simse plus a small prelude; and user-visible FFI, so performance work can
   drop to C for one function.

Also known, and recorded rather than fixed: a single file with tens of thousands
of declarations makes **sema quadratic** (~25 µs/line at 16k lines, ~99 µs/line
at 64k, one file) although the per-file stages are linear; the amalgamated
translation unit for the compiler is ~1.4 MB, so compiling the *output* is not
free; and the language is byte-oriented, with ASCII-only case mapping.

The toolchain is **Windows/MSVC only** today. The emitted C++ is portable in
principle; nothing has been exercised on another platform.

## How it compares

| If you reach for | Simse gives you | Simse does not give you |
| --- | --- | --- |
| **Node.js / Python** for a small JSON service or a CLI tool | types, a native binary, no runtime to install, no GC pauses, ~50x less memory than a runtime that carries an interpreter | threads, an ecosystem of packages, a REPL, hand-rolled dynamic dispatch, `JSON.parse` of anything (yet) |
| **Go** | similar simple syntax and static dispatch, with protocol constraints playing the method-set role; smaller surface; a transpiled artifact you can profile and step through | goroutines, channels, a GC, a `go build`-sized toolchain, interfaces as values |
| **Rust** | the same "no GC, no runtime" spirit; far fewer concepts (no lifetimes, no traits as types, no macros, no unsafe blocks to write); output is C++ you can inspect | the borrow checker's safety guarantees, the crate ecosystem, `cargo`, exhaustive pattern matching, zero-cost abstractions at Rust's level |
| **C++** | no UB-by-default, no template metaprogramming, no build system archaeology, one output file with source maps | the full language, libraries, and tooling; manual control over allocation and layout |
| **Kotlin / C#** | a familiar surface (data classes, extensions, `List`/`Dictionary`/`Opt`/`Res`) with a native, allocation-light backend | interfaces with dynamic dispatch, generics without reification, exceptions, an IDE today |
| **Lua / embedded scripting** | a typed alternative for plugins you would rather compile | interpretation, sandboxing, hot reload |

The honest summary of the niche: **a language for tools and small services whose
author wants static types, static dispatch and a native binary, and is willing to
trade away exceptions, threads, dynamic dispatch and a large standard library to
keep the whole system - compiler, runtime and output - small enough to read.**

## What "good" would look like

The roadmap defines a gate per phase; taken together, the language is "there"
when all of these are true on a fresh machine (Windows *and* Linux):

1. `simse init`, write a program, `simse run` - without knowing what `cl.exe` is.
2. A CLI tool with `for` loops, interpolation, protocols and JSON round-tripping
   a nested structure.
3. A single-threaded JSON HTTP service: `simse run server`, curl it, and see
   request logs with timings.
4. The compiler's own source tree still transpiling byte-identically with itself,
   faster than today, with the RTL mostly in Simse rather than C++.
5. Every feature claim in this file either true or clearly marked as a non-goal.
