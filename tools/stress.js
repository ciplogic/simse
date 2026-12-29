// stress.js - the end-to-end stress harness.
//
//   bun tools/stress.js [options]
//
// Every folder under `stress/` is one small Simse project: `src/` holds the
// sources (the transpiler's `--root`), and the folder's `expected.*` files say
// what the project must do. The harness transpiles the project with the Simse
// compiler, compiles the generated C++ with cl.exe, runs the program, and
// compares its output. One folder, one project, one expectation - so a failing
// case can be copied out and debugged on its own, and adding a case is adding a
// folder.
//
// What a case can declare (all but `expected.stdout` are optional):
//   src/                      the project sources (required)
//   expected.stdout           the program's stdout (required; else see below)
//   expected.stderr           the program's stderr
//   expected.exit             the program's exit code (default 0)
//   expected.cpp.out          the transpiled amalgamation (line endings aside)
//   expected.transpile-error  substring of the transpiler's stderr; the case
//                             passes when the transpile fails and prints it
//                             (no compile or run happens)
//   args                      one line of arguments for the program
//   compiler-args             one line of extra arguments for the *transpiler*, after
//                             `--root src -o out.cpp` (a `--module <dir>`, say)
//   stdin                     fed to the program on stdin
//
// Options:
//   --filter <text>   only cases whose path contains <text> (repeatable)
//   --simse <exe>     compiler to test (default: ./simse.exe; build it with
//                     `bun build.js`)
//   --release         compile the generated programs with /O2 /Ob3 (default: /MDd)
//   --define <d[=v]>  extra preprocessor define for the compile (repeatable)
//   --arch <arch>     vcvarsall target architecture (default: the host's)
//   --jobs <n>        cases to run at once (default: 1 - one at a time, because the
//                     worker pool's overlapping spawns flake on some machines
//                     (`uv_spawn` EUNKNOWN, a different case each run); pass a
//                     count to overlap on a machine where they hold)
//   --quiet           print only the failures and the summary line (the iterate loop's
//                     output: a run that passes says one line)
//   --update          rewrite `expected.stdout`/`.stderr`/`.exit` from this run
//                     (`expected.cpp.out` is not machine-updated: a changed amalgamation is
//                     read, then copied over by hand from `stress/.work/<case>/out.cpp`)
//   --list            list the cases and their expectations, then exit
//   --keep-going      report every failure instead of stopping at the first
//   --verbose         print the commands, and each program's output
//   --compiler-arg <text>  one more argument for the *transpiler*, after the case's own
//                     `compiler-args` (repeatable). The commit loop uses it: `--verify-il`
//                     on its first pass, and `--no-for-walk` with `--verify-il` on its
//                     second - the whole corpus once more with the walk off
//   --work-sub <name> write under `stress/.work/<name>/` instead of `stress/.work/`, so a
//                     second pass does not overwrite the first one's files
//   --no-emission-golden  do not compare `expected.cpp.out`: for a pass whose extra
//                     compiler argument changes the emission by design, which then
//                     checks what the program *does* and leaves the golden to pass one
//   -h, --help        this text
//
// One case at a time by default, and a case whose *harness* plumbing failed (a process
// that would not spawn) is retried once: the machine's process spawner fails at random,
// and the corpus must not fail on its own plumbing. A comparison failure is never
// retried - that result is the program's.
//
// The compiler under test is the point: the harness runs `./simse.exe`, the compiler
// built from the published bootstrap, and every program it compiles is one translation
// unit - the runtime is generated into it, so there is nothing to link beside the program.

import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import * as path from "node:path";

import { developerEnv, fail as failTool, hostArch, normalizeArch, REPO, whichCl } from "./msvc.mjs";

const TOOL = "stress";
const fail = (message) => failTool(TOOL, message);
const STRESS = path.join(REPO, "stress");
const WORK = path.join(STRESS, ".work");

function usage() {
  const header = readFileSync(import.meta.path, "utf8");
  const start = header.indexOf("// stress.js");
  const end = header.indexOf("\nimport ");
  console.log(header.slice(start, end).replace(/^\/\/ ?/gm, "").trim());
}

function parseArgs(argv) {
  const opts = {
    filters: [],
    simse: null,
    release: false,
    defines: [],
    arch: null,
    jobs: 0,
    quiet: false,
    update: false,
    list: false,
    keepGoing: false,
    verbose: false,
    compilerArgs: [],
    workSub: null,
    noEmissionGolden: false,
    help: false,
  };
  const value = (i) => {
    if (i + 1 >= argv.length) fail(`missing value for ${argv[i]}`);
    return argv[i + 1];
  };
  for (let i = 0; i < argv.length; i++) {
    switch (argv[i]) {
      case "--filter": opts.filters.push(value(i)); i++; break;
      case "--simse": opts.simse = value(i); i++; break;
      case "--release": opts.release = true; break;
      case "--define": opts.defines.push(value(i)); i++; break;
      case "--arch": opts.arch = value(i); i++; break;
      case "--jobs": opts.jobs = Number(value(i)); i++; break;
      case "--quiet": opts.quiet = true; break;
      case "--update": opts.update = true; break;
      case "--list": opts.list = true; break;
      case "--keep-going": opts.keepGoing = true; break;
      case "--verbose": opts.verbose = true; break;
      case "--compiler-arg": opts.compilerArgs.push(value(i)); i++; break;
      case "--work-sub": opts.workSub = value(i); i++; break;
      case "--no-emission-golden": opts.noEmissionGolden = true; break;
      case "-h": case "--help": opts.help = true; break;
      default: fail(`unknown option '${argv[i]}' (try --help)`);
    }
  }
  // One at a time by default. The pool's overlapping spawns flake on some machines -
  // `uv_spawn` fails with EUNKNOWN mid-run, a different case every time, each fine on a
  // rerun - and a harness that fails at random is worse than a slower one. `--jobs <n>`
  // opts back into the overlap.
  if (opts.jobs === 0) opts.jobs = 1;
  if (opts.jobs < 0 || !Number.isFinite(opts.jobs)) fail("--jobs wants a count");
  return opts;
}

// Every directory under stress/ that has a src/ is a case. `.work` holds the
// harness's own outputs and is never a case.
function findCases(filters) {
  if (!existsSync(STRESS)) fail(`no ${path.relative(REPO, STRESS)} directory`);
  const cases = [];
  for (const entry of readdirSync(STRESS, { withFileTypes: true })) {
    if (!entry.isDirectory() || entry.name.startsWith(".")) continue;
    const dir = path.join(STRESS, entry.name);
    if (!existsSync(path.join(dir, "src"))) continue;
    if (filters.length > 0 && !filters.some((filter) => entry.name.includes(filter))) continue;
    cases.push({ name: entry.name, dir });
  }
  cases.sort((a, b) => a.name.localeCompare(b.name));
  return cases;
}

function readIfPresent(file) {
  return existsSync(file) ? readFileSync(file, "utf8") : null;
}

// Text comparison ignores the platform's line endings: the same program prints
// whatever its own newline convention is, and a golden must not care.
function normalize(text) {
  return text.replace(/\r\n/g, "\n");
}

function firstDifference(actual, expected) {
  const mine = normalize(actual).split("\n");
  const theirs = normalize(expected).split("\n");
  const count = Math.max(mine.length, theirs.length);
  for (let i = 0; i < count; i++) {
    if (mine[i] !== theirs[i]) {
      return `line ${i + 1}\n  expected: ${JSON.stringify(theirs[i] ?? "<no line>")}\n` +
          `  actual:   ${JSON.stringify(mine[i] ?? "<no line>")}`;
    }
  }
  return "identical";
}

function pickCompiler(explicit) {
  if (explicit) {
    const resolved = path.resolve(REPO, explicit);
    if (!existsSync(resolved)) fail(`compiler not found: ${explicit}`);
    return resolved;
  }
  const selfHosted = path.join(REPO, "simse.exe");
  if (existsSync(selfHosted)) return selfHosted;
  fail("no compiler to test: build one with `bun build.js` (or point --simse at one)");
}

// Every generated program is one translation unit: the runtime's primitives, the platform's
// file I/O and the clocks are generated into it from `src/rtl/_res.md`
// (`impl_specs/generators.md`), so there is no shared object to compile once per flag set
// and nothing to link beside the program itself.

// Async on purpose: a case transpiles, compiles and runs, and `--jobs` cases overlap only
// if each step is awaited on the real process. `Bun.spawnSync` here made the worker pool
// below a no-op - every case ran one at a time whatever `--jobs` said.
async function runProcess(command, options) {
  const started = performance.now();
  const proc = Bun.spawn(command, {
    cwd: options.cwd ?? REPO,
    env: options.env,
    stdin: options.stdin ? new TextEncoder().encode(options.stdin) : undefined,
    stdout: "pipe",
    stderr: "pipe",
  });
  const [stdout, stderr] = await Promise.all([
    new Response(proc.stdout).text(),
    new Response(proc.stderr).text(),
  ]);
  const exit = await proc.exited;
  return { exit: exit ?? 1, stdout, stderr, ms: performance.now() - started };
}

// One case: transpile, compile, run, compare. Returns { name, ok, detail, ms }.
async function runCase(build, study) {
  const { name, dir } = study;
  const work = path.join(build.work, name);
  rmSync(work, { recursive: true, force: true });
  mkdirSync(work, { recursive: true });

  const expectedCpp = readIfPresent(path.join(dir, "expected.cpp.out"));
  const expectedTranspileError = readIfPresent(path.join(dir, "expected.transpile-error"));
  const expectedOut = readIfPresent(path.join(dir, "expected.stdout"));
  const expectedErr = readIfPresent(path.join(dir, "expected.stderr"));
  const expectedExit = readIfPresent(path.join(dir, "expected.exit"));
  const args = (readIfPresent(path.join(dir, "args")) || "").trim().split(/\s+/).filter((part) => part.length > 0);
  const compilerArgs = (readIfPresent(path.join(dir, "compiler-args")) || "").trim().split(/\s+/).filter((part) => part.length > 0);
  const stdin = readIfPresent(path.join(dir, "stdin"));

  const outCpp = path.join(work, "out.cpp");
  const transpile = await runProcess([build.simse, "--root", path.join("stress", name, "src"), "-o", outCpp,
    ...compilerArgs, ...build.opts.compilerArgs], {
    env: build.env,
  });
  const verbose = build.opts.verbose ? `\n${transpile.stdout}${transpile.stderr}` : "";

  if (expectedTranspileError !== null) {
    const wanted = normalize(expectedTranspileError).trim();
    if (transpile.exit === 0) {
      return { name, ok: false, detail: `expected the transpile to fail with '${wanted}', but it succeeded${verbose}` };
    }
    if (!normalize(transpile.stderr).includes(wanted)) {
      return { name, ok: false, detail: `transpile diagnostic mismatch\n  expected: ${JSON.stringify(wanted)}\n` +
          `  actual:   ${JSON.stringify(normalize(transpile.stderr).trim())}` };
    }
    if (build.opts.update) rmSync(path.join(dir, "expected.stdout"), { force: true });
    return { name, ok: true, detail: `transpile rejected as expected (${transpile.ms.toFixed(0)} ms)` };
  }

  if (transpile.exit !== 0) {
    return { name, ok: false, detail: `transpile failed (exit ${transpile.exit})\n${transpile.stderr}${verbose}` };
  }
  if (expectedCpp !== null && !build.opts.noEmissionGolden
    && normalize(readIfPresent(outCpp)) !== normalize(expectedCpp)) {
    return {
      name, ok: false,
      detail: `the emitted C++ differs from expected.cpp.out\n${firstDifference(readIfPresent(outCpp), expectedCpp)}`,
    };
  }

  const exe = path.join(work, "prog.exe");
  const compileArgs = ["cl", "/nologo", "/std:c++20", "/EHsc", "/W3", "/D_CRT_SECURE_NO_WARNINGS", ...build.flags,
    `/I${REPO}`, `/Fo${work}${path.sep}`, `/Fe${exe}`, outCpp];
  if (build.opts.verbose) console.log(`  ${compileArgs.join(" ")}`);
  const compiled = await runProcess(compileArgs, { env: build.env });
  if (compiled.exit !== 0) {
    const log = `${compiled.stdout}${compiled.stderr}`.split("\n").slice(0, 40).join("\n");
    return { name, ok: false, detail: `cl.exe failed (the generated C++ did not compile)\n${log}` };
  }

  const program = await runProcess([exe, ...args], { env: build.env, stdin });
  const actualOut = normalize(program.stdout);
  const actualErr = normalize(program.stderr);

  // A case without an expectation is not a passing case: it is an unfinished
  // one. `--update` is how a new case gets its expectations, from a run whose
  // output has been read.
  if (expectedOut === null) {
    if (build.opts.update) {
      writeFileSync(path.join(dir, "expected.stdout"), actualOut);
      if (actualErr.length > 0) writeFileSync(path.join(dir, "expected.stderr"), actualErr);
      if (program.exit !== 0) writeFileSync(path.join(dir, "expected.exit"), `${program.exit}\n`);
      return { name, ok: true, detail: `expected.stdout written from this run (${actualOut.length} bytes)` };
    }
    return { name, ok: false, detail: "no expected.stdout; read this program's output, then capture it with --update" };
  }

  const expectedCode = expectedExit === null ? 0 : Number(normalize(expectedExit).trim());
  const ok = actualOut === normalize(expectedOut) &&
      (expectedErr === null || actualErr === normalize(expectedErr)) &&
      program.exit === expectedCode;
  if (ok) {
    return { name, ok: true, detail: `${program.ms.toFixed(0)} ms, ${actualOut.length} bytes of stdout` };
  }

  if (build.opts.update) {
    writeFileSync(path.join(dir, "expected.stdout"), actualOut);
    if (actualErr.length > 0) writeFileSync(path.join(dir, "expected.stderr"), actualErr);
    if (program.exit !== 0) writeFileSync(path.join(dir, "expected.exit"), `${program.exit}\n`);
    return { name, ok: true, detail: "expected.* rewritten from this run" };
  }

  const problems = [];
  // What the run itself did, ahead of what differed (the twin prints the same line): an
  // empty capture at the right exit code is told from a wrong output at a glance.
  problems.push(`the run: exit ${program.exit}, ${program.ms.toFixed(0)} ms, ` +
    `stdout ${Buffer.byteLength(program.stdout, "utf8")} bytes, ` +
    `stderr ${Buffer.byteLength(program.stderr, "utf8")} bytes`);
  if (actualOut !== normalize(expectedOut)) {
    problems.push(`stdout differs\n${firstDifference(actualOut, expectedOut)}`);
  }
  if (expectedErr !== null && actualErr !== normalize(expectedErr)) {
    problems.push(`stderr differs\n${firstDifference(actualErr, expectedErr)}`);
  }
  if (program.exit !== expectedCode) {
    problems.push(`exit code ${program.exit}, expected ${expectedCode}`);
  }
  return { name, ok: false, detail: problems.join("\n") };
}

function describe(caseDir) {
  const marks = [];
  if (existsSync(path.join(caseDir, "expected.transpile-error"))) marks.push("transpile-error");
  if (existsSync(path.join(caseDir, "expected.cpp.out"))) marks.push("cpp-golden");
  if (existsSync(path.join(caseDir, "args"))) marks.push("args");
  if (existsSync(path.join(caseDir, "compiler-args"))) marks.push("compiler-args");
  if (existsSync(path.join(caseDir, "stdin"))) marks.push("stdin");
  if (existsSync(path.join(caseDir, "expected.exit"))) marks.push("exit-code");
  if (existsSync(path.join(caseDir, "expected.stderr"))) marks.push("stderr");
  return marks.length > 0 ? ` [${marks.join(", ")}]` : "";
}

// One case, steadily: a *harness* error - the case never reached a comparison - is
// retried once, because the machine's process spawner fails at random (`uv_spawn`
// EUNKNOWN, a different case every run, sequential or not) and a validation harness
// must not fail on its own plumbing. A comparison failure is never retried: that
// result is the program's, not the harness's. `runCase` rebuilds the work directory
// from scratch, so a rerun starts clean.
async function runCaseSteady(build, study) {
  for (let attempt = 0; ; attempt++) {
    let result;
    try {
      result = await runCase(build, study);
    } catch (error) {
      result = { name: study.name, ok: false, detail: `harness error: ${error.message}` };
    }
    if (result.ok || attempt > 0 || !result.detail.startsWith("harness error:")) return result;
  }
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (opts.help) {
    usage();
    return;
  }
  const cases = findCases(opts.filters);
  if (cases.length === 0) fail("no cases matched" + (opts.filters.length > 0 ? ` (filters: ${opts.filters.join(", ")})` : ""));
  if (opts.list) {
    for (const study of cases) console.log(`${study.name}${describe(study.dir)}`);
    console.log(`${cases.length} cases`);
    return;
  }

  const simse = pickCompiler(opts.simse);
  const arch = normalizeArch(opts.arch || hostArch());
  const env = developerEnv(arch, TOOL);
  const flags = opts.release ? ["/MD", "/O2", "/Ob3", "/DNDEBUG"] : ["/MDd"];
  for (const define of opts.defines) flags.push(`/D${define}`);

  const extraArgs = opts.compilerArgs.length > 0 ? ` [+${opts.compilerArgs.join(" ")}]` : "";
  console.log(`${TOOL}: ${path.relative(REPO, simse)} (${opts.release ? "release" : "debug"} programs, ` +
      `${cases.length} cases${opts.jobs > 1 ? `, ${opts.jobs} at a time` : ""})${extraArgs}`);
  const build = {
    simse, env, flags, opts, started: performance.now(),
    work: opts.workSub ? path.join(WORK, opts.workSub) : WORK,
  };

  const results = new Array(cases.length);
  let next = 0;
  let stopped = false;
  const workers = Array.from({ length: Math.max(1, Math.min(opts.jobs, cases.length)) }, async () => {
    while (!stopped) {
      const at = next;
      next = next + 1;
      if (at >= cases.length) return;
      const study = cases[at];
      let result;
      try {
        result = await runCaseSteady(build, study);
      } catch (error) {
        result = { name: study.name, ok: false, detail: `harness error: ${error.message}` };
      }
      results[at] = result;
      // Stop the remaining work at the first failure unless asked to continue. Cases
      // already in flight finish; the ones never started are reported as skipped below.
      if (!result.ok && !opts.keepGoing) stopped = true;
    }
  });
  await Promise.all(workers);

  // Everything above ran overlapped and out of order; report in case order, at the end, so
  // the transcript reads the same however many ran at once.
  let passed = 0;
  let failed = 0;
  let skipped = 0;
  for (const result of results) {
    if (result === undefined) {
      skipped = skipped + 1;
      continue;
    }
    if (!result.ok || !opts.quiet) {
      console.log(`${result.ok ? "PASS" : "FAIL"} ${result.name}${result.detail ? `  (${result.detail})` : ""}`);
    }
    if (result.ok) passed = passed + 1;
    else failed = failed + 1;
  }
  if (skipped > 0) console.log(`(${skipped} case${skipped === 1 ? "" : "s"} not run${
    stopped && !opts.keepGoing ? ": stopped at the first failure" : ""})`);
  const seconds = (performance.now() - build.started) / 1000;
  console.log(`${TOOL}: ${passed} passed, ${failed} failed (${cases.length} cases, ` +
      `${seconds < 10 ? seconds.toFixed(1) : Math.round(seconds)}s)`);
  if (failed > 0) process.exitCode = 1;
}

await main();
