// build.js - build the self-hosted Simse compiler with cl.exe.
//
//   bun build.js [options] [<output.exe>]
//
// Simse is written in Simse: the compiler is the `.kt` sources under `src` plus the
// reusable modules under `modules` (the compiler imports `io`, `linq` and its own AST
// module, and carries the `json` generator), and the only hand-written C++ is the runtime's
// headers (`src/rtl/*.hpp`) and the published bootstrap. Every operation a program reaches -
// the runtime primitives, the platform's file I/O, the clocks - is generated into the
// program's own translation unit from the modules' `_res.md` (`impl_specs/generators.md`).
// So this script is a two-step build:
//
//   1. transpile the compiler's own trees (`--root src --root modules`) into one C++ file,
//      with a Simse compiler (`--root` repeats, `--out` names the file). The compiler it
//      uses is `./simse.exe` when it exists, and otherwise the published bootstrap
//      compiled on the spot - which is what makes a fresh checkout buildable with a C++
//      compiler alone.
//   2. compile that one file into `simse.exe`.
//
// The *published* bootstrap is generated C++, so it lives in the sibling `simse_bootstrap`
// checkout, not in this tree (`tools/bootstrap-path.mjs` resolves it; `SIMSE_BOOTSTRAP` and
// `SIMSE_BOOTSTRAP_REPO` point elsewhere). `--bootstrap` writes a refresh there, and it must
// stay a fixed point (the compiler it builds transpiles `src` and `modules` back into the
// same bytes - `bun tools/bootstrap.js` checks exactly that).
//
// Options:
//   --cpp <file>      compile this C++ file instead of regenerating (implies --no-gen)
//   --exe <file>      executable name/path (default: simse.exe)
//   --out <file>      generated C++ name/path (default: simse_out.cpp)
//   --bootstrap       write the refresh to the published bootstrap (the sibling
//                     `simse_bootstrap` checkout; `--no-compile` skips the build)
//   --root <dir>      a source tree to transpile, relative to the repo; repeatable
//                     (default: the compiler's own roots, tools/roots.mjs - src and the
//                     module directories the compiler is built from)
//   --module <dir>    a module of the build, scanned without its `generators/`;
//                     repeatable (a `--module <dir>` beside `--root`)
//   --compiler <exe>  the Simse compiler to transpile with (default: ./simse.exe,
//                     else the bootstrap compiled for this build)
//   --no-gen          skip transpiling; compile the existing/--cpp file
//   --profile         transpile with --profile: the emitted program carries the
//                     instrumented profiler and writes its call tree at the end of main
//                     (impl_specs/profiling.md)
//   --profile-file <f>  where that tree goes (default simse_profile.txt; '-' is stderr)
//   --profile-nanos   measure nanoseconds (the ns unit) instead of microseconds
//   --quiet           hide cl.exe's output and the step lines: one summary line on
//                     success, the captured output only when something fails
//   --no-compile      transpile only (with --out/--bootstrap this refreshes the published
//                     bootstrap without compiling a compiler that was already built)
//   --fast            a quick iteration build: /MD /O1, no /GL - between --debug and
//                     --release. The emitted C++ is the same either way; what changes is
//                     how long cl.exe takes and how fast the compiler runs
//   --release         release build: /O2 /Ob3 /DNDEBUG, with whole-program
//                     optimization (/GL, whose link-time codegen is LTCG) unless
//                     --no-lto says otherwise
//   --debug           debug build (the default)
//   --no-lto          skip the release build's /GL: a quicker build, a slightly slower
//                     compiler
//   --pdb             keep debug info in a release build (/Zi /DEBUG; the .pdb lands
//                     in the build folder), for a profiler or a debugger
//   --arch <arch>     vcvarsall target architecture (default: the host's)
//   --define <m[=v]>  add a preprocessor define to the compile (repeatable), e.g.
//                     --define SIMSE_NO_PACK4. It reaches the one translation unit a
//                     program is, headers and generated code together, so the RTL's
//                     layout choices can never disagree with the compiler's.
//   -h, --help        show this help
//
// Objects and intermediate files go to `build/<debug|release>/`. The generated file
// includes "src/rtl/simse.hpp", so the repository root is on the include path.

import { $ } from "bun";
import { existsSync, mkdirSync, readdirSync, statSync } from "node:fs";
import * as path from "node:path";
import { compilerRoots } from "./tools/roots.mjs";
import { bootstrapFile } from "./tools/bootstrap-path.mjs";

import {
  developerEnv,
  fail as failTool,
  hostArch,
  normalizeArch,
  REPO,
  runCl,
  whichCl,
} from "./tools/msvc.mjs";

const fail = (message) => failTool("build", message);
const BOOTSTRAP = bootstrapFile();
const BOOTSTRAP_LABEL = path.relative(REPO, BOOTSTRAP) || BOOTSTRAP;

function usage() {
  console.log(`usage: bun build.js [options] [<output.exe>]

  --cpp <file>      compile this C++ file instead of regenerating (implies --no-gen)
  --exe <file>      executable name/path (default: simse.exe)
  --out <file>      generated C++ name/path (default: simse_out.cpp)
  --bootstrap       write the refresh to the published bootstrap (sibling checkout)
  --root <dir>      a source tree to transpile, relative to the repo; repeatable
                    (default: the compiler's own roots, tools/roots.mjs)
  --module <dir>    a module of the build, scanned without its generators/; repeatable
  --compiler <exe>  the Simse compiler to transpile with (default: ./simse.exe,
                    else the bootstrap compiled for this build)
  --no-gen          skip transpiling; compile the existing/--cpp file
  --profile         transpile with --profile (impl_specs/profiling.md)
  --profile-file <f>  profile tree path (default simse_profile.txt; '-' is stderr)
  --profile-nanos   measure nanoseconds instead of microseconds
  --quiet           one summary line: cl output is captured, shown only on failure
  --no-compile      transpile only (refresh the --out/--bootstrap file without recompiling)
  --fast            quick iteration build: /MD /O1, no /GL
  --release         release build: /O2 /Ob3 /DNDEBUG, with whole-program
                    optimization (/GL, whose link-time codegen is LTCG) unless
                    --no-lto says otherwise
  --debug           debug build (the default)
  --no-lto          skip the release build's /GL: a quicker build, a slightly slower
                    compiler
  --pdb             keep debug info in a release build (/Zi /DEBUG; the .pdb lands
                    in the build folder), for a profiler or a debugger
  --arch <arch>     vcvarsall target architecture (default: the host's)
  --define <m[=v]>  add a preprocessor define to the compile (repeatable)
  -h, --help        show this help`);
}

function parseArgs(argv) {
  const opts = {
    roots: [],
    modules: [],
    out: "simse_out.cpp",
    exe: "simse.exe",
    gen: true,
    profile: false,
    profileFile: null,
    profileNanos: false,
    release: false,
    fast: false,
    debug: false,
    lto: true,
    pdb: false,
    quiet: false,
    compile: true,
    arch: null,
    compiler: null,
    defines: [],
  };
  const value = (i) => {
    if (i + 1 >= argv.length) fail(`missing value for ${argv[i]}`);
    return argv[i + 1];
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    switch (arg) {
      case "--cpp": opts.cpp = value(i); opts.gen = false; i++; break;
      case "--exe": opts.exe = value(i); i++; break;
      case "--out": opts.out = value(i); i++; break;
      case "--bootstrap": opts.out = BOOTSTRAP; break;
      case "--root": opts.roots.push(value(i)); i++; break;
      case "--module": opts.modules.push(value(i)); i++; break;
      case "--compiler": opts.compiler = value(i); i++; break;
      case "--no-gen": opts.gen = false; break;
      case "--profile": opts.profile = true; break;
      case "--profile-file": opts.profileFile = value(i); i++; break;
      case "--profile-nanos": opts.profileNanos = true; break;
      case "--release": opts.release = true; opts.fast = false; break;
      case "--fast": opts.fast = true; break;
      case "--debug": opts.release = false; opts.fast = false; opts.debug = true; break;
      case "--quiet": opts.quiet = true; break;
      case "--no-compile": opts.compile = false; break;
      case "--lto": opts.lto = true; break;
      case "--no-lto": opts.lto = false; break;
      case "--pdb": opts.pdb = true; break;
      case "--arch": opts.arch = value(i); i++; break;
      case "--define": opts.defines.push(value(i)); i++; break;
      case "-h": case "--help": opts.help = true; break;
      default:
        if (arg.startsWith("-")) fail(`unknown option '${arg}' (try --help)`);
        opts.exe = arg;
    }
  }
  return opts;
}

// cl.exe's arguments for one configuration. `--release` and `--pdb` are separate on
// purpose: `--release --pdb` is the pair a profiler wants (optimized code, full symbols),
// which is what the deleted MSBuild profiling project used to provide.
//
// A release build links with whole-program optimization by default: the compiler is one
// 46k-line translation unit, so the cross-function inlining LTCG buys is exactly the
// shape it can use. `/GL` alone is the whole request - `cl` ignores a bare `/LTCG`
// (D9002) because the link-time codegen is implied by linking `/GL` objects, which is
// also why the link prints "Generating code". `--no-lto` is there for a quick build:
// LTCG dominates a release build's time, and what it buys is run time.
function compileFlags(opts) {
  // `/bigobj` is not optional: the compiler is one amalgamated translation unit, and an
  // optimized build of it crosses the 65,534-section limit of the default COFF object
  // (C1128). It changes no code, only the object format's section count.
  const flags = opts.release ? ["/bigobj", "/MD", "/O2", "/Ob3", "/DNDEBUG"]
      : opts.fast ? ["/bigobj", "/MD", "/O1", "/DNDEBUG"] : ["/bigobj", "/MDd", "/Od"];
  if (opts.pdb) flags.push("/Zi", "/DEBUG");
  else if (!opts.release && !opts.fast) flags.push("/Zi");
  if (opts.release && opts.lto) flags.push("/GL");
  flags.push(`/F${STACK_BYTES}`);
  return flags;
}

// The stack the compiler runs on, as a linker reserve (`/F` is cl's spelling of the
// linker's `/STACK`). The compiler walks a body's expressions and statements recursively,
// in every pass, and its frames are wide - a slot per temporary, live for the whole
// function - so the default 1 MB overflowed at about sixty nested `+` terms, or a hundred
// and twenty nested calls or `if`s: a stack overflow, 0xC00000FD, with no diagnostic
// (`stress/deep-nesting`). With 64 MB three thousand nested terms compile. A reserve
// nobody touches costs address space and nothing else, so every amalgamation this script
// links gets it (`tools/bootstrap.js` links the published one the same way).
const STACK_BYTES = 64 * 1024 * 1024;

// Whether `compiler` is older than the prelude sources. The prelude is a *directory
// read at run time* (`src/rtl/*.kt`), so an older compiler sees a new declaration it
// may not know how to emit - a trap worth a warning, never a failure: the build below
// is what fixes it.
function preludeNewerThan(compiler) {
  if (!existsSync(compiler)) return false;
  const stamp = statSync(compiler).mtimeMs;
  const prelude = path.join(REPO, "src", "rtl");
  for (const entry of readdirSync(prelude)) {
    if (entry.endsWith(".kt") && statSync(path.join(prelude, entry)).mtimeMs > stamp) return true;
  }
  return false;
}

// Run cl.exe. A quiet build captures the output and prints it only on failure: cl's warnings
// and the linker's chatter are what an iterate loop should not have to parse. A normal build
// inherits stdio, exactly as it always did.
function runClWith(env, args, quiet) {
  if (!quiet) return { code: runCl(env, args), output: "" };
  const result = Bun.spawnSync(args, { cwd: REPO, env, stdout: "pipe", stderr: "pipe" });
  const output = result.stdout.toString() + result.stderr.toString();
  return { code: result.exitCode ?? 1, output };
}

function elapsed(startedMs) {
  const seconds = (performance.now() - startedMs) / 1000;
  return `${seconds < 10 ? seconds.toFixed(1) : Math.round(seconds)}s`;
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (opts.help) {
    usage();
    return;
  }
  const cwd = process.cwd();
  const mode = opts.release ? "release" : opts.fast ? "fast" : "debug";
  // The compiler's own build names its trees explicitly (`tools/roots.mjs`): the module set is
  // the compiler's dependency list, and a module for *programs* (`modules/minui`) is not in it.
  // Any `--root` given replaces the default, so a project's build names exactly what it was told
  // (plus its `--module`s).
  const roots = opts.roots.length > 0 ? opts.roots : compilerRoots;
  const work = path.join(REPO, "build", mode);
  const objDir = path.join(work, "obj");
  mkdirSync(objDir, { recursive: true });

  const outCpp = path.resolve(cwd, opts.out);
  const exe = path.resolve(cwd, opts.exe);
  // The output may name a directory (`--exe build/x/simse.exe`): cl.exe does not create it.
  mkdirSync(path.dirname(outCpp), { recursive: true });
  mkdirSync(path.dirname(exe), { recursive: true });
  const flags = compileFlags(opts);
  const defines = opts.defines.map((define) => `/D${define}`);

  const arch = normalizeArch(opts.arch || hostArch());
  const env = developerEnv(arch, "build");
  const cl = whichCl(env);
  if (!cl) fail(`cl.exe not found on the Visual Studio PATH (arch ${arch})`);
  const started = performance.now();
  if (!opts.quiet) {
    console.log(`build: ${mode} build for ${arch}`);
    console.log(`build: cl.exe ${cl}`);
  }

  // --- step 1: transpile the compiler source tree ----------------------------
  if (opts.gen) {
    let compiler = opts.compiler ? path.resolve(cwd, opts.compiler) : path.join(REPO, "simse.exe");
    if (!existsSync(compiler)) {
      // No working compiler yet: compile the published bootstrap. It is a complete
      // compiler, so this is the whole "from a C++ compiler alone" path.
      const bootstrap = BOOTSTRAP;
      if (!existsSync(bootstrap)) fail(`missing ${BOOTSTRAP_LABEL} (and no ./simse.exe)`);
      compiler = path.join(work, "simse_boot.exe");
      mkdirSync(path.join(work, "bootobj"), { recursive: true });
      if (!opts.quiet) {
        console.log(`build: no ./simse.exe; compiling the published bootstrap`);
        console.log(`build:            ${BOOTSTRAP_LABEL} -> ${path.relative(REPO, compiler)}`);
      }
      const boot = runClWith(env, [
        cl, "/nologo", "/std:c++20", "/EHsc", "/W3", "/D_CRT_SECURE_NO_WARNINGS", ...flags,
        ...defines, `/I${REPO}`,
        `/Fo${path.join(work, "bootobj")}${path.sep}`, `/Fe${compiler}`,
        `/Fd${path.join(work, "bootobj")}${path.sep}boot.pdb`,
        BOOTSTRAP,
      ], opts.quiet);
      if (boot.code !== 0) {
        if (boot.output) console.error(boot.output);
        fail("compiling the bootstrap failed");
      }
    }
    // Run from the repository root: the compiler's default prelude is the relative
    // path `src/rtl`, and the source-map comments in the output use the paths it
    // was given.
    if (!opts.compiler && preludeNewerThan(compiler)) {
      console.warn(`build: warning: ${path.basename(compiler)} is older than src/rtl, ` +
          "so it may not know every declaration the prelude has; this build replaces it");
    }
    if (!opts.quiet) {
      console.log(`build: transpiling ${roots.join(" + ")} -> ${outCpp}`);
      console.log(`build:            with ${path.relative(REPO, compiler)}`);
    }
    const transpileArgs = [compiler];
    for (const root of roots) transpileArgs.push("--root", root);
    for (const module of opts.modules) transpileArgs.push("--module", module);
    transpileArgs.push("-o", outCpp);
    if (opts.profile) transpileArgs.push("--profile");
    if (opts.profileFile) transpileArgs.push("--profile-file", opts.profileFile);
    if (opts.profileNanos) transpileArgs.push("--profile-nanos");
    const result = await $`${transpileArgs}`.cwd(REPO).nothrow();
    if (result.exitCode !== 0) fail(`transpiling failed (exit ${result.exitCode})`);
  }

  const cpp = opts.cpp ? path.resolve(cwd, opts.cpp) : outCpp;
  if (!existsSync(cpp)) fail(`C++ source not found: ${cpp} (pass --cpp or drop --no-gen)`);

  // --- step 2: compile the amalgamation --------------------------------------
  if (opts.compile) {
    if (!opts.quiet) {
      console.log(`build: compiling ${path.relative(REPO, cpp)}`);
      console.log(`build:            -> ${exe}`);
    }
    const args = [
      cl, "/nologo", "/std:c++20", "/EHsc", "/W3", ...flags,
      ...defines, `/I${REPO}`,
      `/Fo${objDir}${path.sep}`, `/Fe${exe}`,
      `/Fd${path.join(objDir, "build.pdb")}`,
      cpp,
    ];
    const compile = runClWith(env, args, opts.quiet);
    if (compile.code !== 0) {
      if (compile.output) console.error(compile.output);
      fail("cl.exe failed");
    }
  }
  if (!opts.quiet) {
    console.log(`build: wrote ${exe}`);
    return;
  }
  const what = path.relative(cwd, opts.compile ? exe : cpp);
  console.log(`build: ok ${what} (${mode}${opts.compile ? "" : ", no compile"}, ${elapsed(started)})`);
}

main();
