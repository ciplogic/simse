// tools/iterate.js - the one-command iteration loop.
//
//   bun tools/iterate.js [--full] [--filter <text>] [--quiet] [--js]
//
// With dotnet on the PATH this is a front door for the C# twin (tools/iterate/, .NET 8+):
// the same loop, but the corpus runs through a pool of Tasks, 16 cases at a time, and the
// twin's own options pass straight through (--jobs, --serial, --keep-going, ...). The argv
// is forwarded as written, output streams live, and the exit code is the twin's. `--js`
// (or no dotnet) runs the all-JS steps below; on Linux the twin skips the build step and
// tests the compiler as built (docs/building-on-linux.md).
//
// Fast (the default) is the loop for a change whose effect you want to see:
//
//   1. build      the fast compiler (cl /O1 - a cheap compile that still runs the
//                 self-transpile at speed; --release is the commit loop's)
//   2. stress     the whole corpus, quietly (only failures print in full)
//   3. bootstrap  one transpile: is the published file still what the tree emits? When the
//                 emission moved, the file is refreshed and the line says so
//
// `--full` is the commit loop: the release build, the corpus with `--verify-il` (the goldens
// compared, and no op-level pass having broken a body's IL), the corpus once more with the
// for-walk off (`--no-for-walk`, impl_specs/for-walk.md: what each program does without it -
// the walk changes the emission by design, so that pass compares no golden), the bootstrap
// refresh and the two-way fixed point (including the published file's own compile). Run it
// before committing; iterate with the fast loop.
//
// Every step's output is captured: a passing run prints one line per step and the total, and
// a failing step's whole output. `--quiet` prints only the total. All of this is JS on bun -
// there is no perl or bash in the loop.

import { statSync } from "node:fs";
import * as path from "node:path";

import { fail as failTool, REPO } from "./msvc.mjs";

const TOOL = "iterate";
const fail = (message) => failTool(TOOL, message);

// `dotnet` on the PATH, or null: the C# twin is the loop's parallel form when it is there
// (the same PATH walk msvc.mjs's whichCl does for cl.exe; a missing entry is skipped, as
// the shell's would be).
function findDotnet() {
  const names = process.platform === "win32" ? ["dotnet.exe", "dotnet"] : ["dotnet"];
  for (const dir of (process.env.PATH ?? "").split(path.delimiter)) {
    if (dir.length === 0) continue;
    for (const name of names) {
      try {
        if (statSync(path.join(dir, name)).isFile()) return path.join(dir, name);
      } catch {
        // not there; the next entry is the question
      }
    }
  }
  return null;
}

function usage() {
  console.log(`usage: bun tools/iterate.js [options]

  --full            the commit loop: release build + corpus (--verify-il) + corpus with
                    --no-for-walk + bootstrap refresh + fixed point
                    (default: the fast loop - debug build + corpus + bootstrap in-sync check)
  --filter <text>   only stress cases whose path contains <text> (repeatable)
  --quiet           only the final line
  --js              run the all-JS steps (the sequential bun corpus), not the dotnet twin
  -h, --help        this text

With dotnet on the PATH (the default), the options of the C# twin pass through too:
--jobs <n>, --serial, --keep-going, --list, --update, --simse <exe> (its --help has them).`);
}

function parseArgs(argv) {
  const opts = { full: false, filters: [], quiet: false, help: false };
  const value = (i) => {
    if (i + 1 >= argv.length) fail(`missing value for ${argv[i]}`);
    return argv[i + 1];
  };
  for (let i = 0; i < argv.length; i++) {
    switch (argv[i]) {
      case "--full": opts.full = true; break;
      case "--filter": opts.filters.push(value(i)); i++; break;
      case "--quiet": opts.quiet = true; break;
      case "--js": break; // already honored: this IS the JS loop
      case "-h": case "--help": opts.help = true; break;
      default: fail(`unknown option '${argv[i]}' (try --help)`);
    }
  }
  return opts;
}

// One child step of the loop: bun runs one of the tools, output captured. `process.execPath`
// is the bun running this script, so the loop needs nothing on PATH.
async function runStep(args) {
  const started = performance.now();
  const proc = Bun.spawn([process.execPath, ...args], {
    cwd: REPO,
    stdout: "pipe",
    stderr: "pipe",
  });
  const [stdout, stderr] = await Promise.all([
    new Response(proc.stdout).text(),
    new Response(proc.stderr).text(),
  ]);
  const exit = await proc.exited;
  return { exit, stdout, stderr, seconds: (performance.now() - started) / 1000 };
}

const seconds = (value) => `${value < 10 ? value.toFixed(1) : Math.round(value)}s`;

function lastLine(text) {
  const lines = text.split(/\r?\n/).filter((line) => line.trim().length > 0);
  return lines.length > 0 ? lines[lines.length - 1].trim() : "";
}

async function main() {
  const raw = process.argv.slice(2);
  const wantsJs = raw.includes("--js");
  const dotnet = wantsJs ? null : findDotnet();
  if (wantsJs || dotnet === null) {
    if (!wantsJs && !raw.includes("--quiet")) {
      console.log("iterate: no dotnet on the PATH - the all-JS steps (the sequential corpus)");
    }
    return jsLoop(raw);
  }
  // The C# twin, live: same loop, parallel corpus. The argv forwards as written (minus
  // nothing - the twin's options are a superset of this script's), and the exit code is
  // its own.
  const proc = Bun.spawn(
    [dotnet, "run", "--project", "tools/iterate", "--", ...raw],
    { cwd: REPO, stdout: "inherit", stderr: "inherit" },
  );
  const exit = await proc.exited;
  return exit === 0 ? 0 : 1;
}

async function jsLoop(raw) {
  const opts = parseArgs(raw);
  if (opts.help) {
    usage();
    return 0;
  }

  const filterArgs = opts.filters.flatMap((filter) => ["--filter", filter]);
  // The stress step runs under `--verify-il` (impl_specs/linear-form-plan.md, step 4): the
  // goldens are compared, and an op-level pass that broke a body's IL fails the case.
  // The walk-off step is the corpus once more with the for-walk off (`--no-for-walk`;
  // impl_specs/for-walk.md - on by default): what each program does without it, verified
  // too. The walk changes the emission by design, so that pass compares no golden - the one
  // before it did - and it writes `stress/.work/nowalk/` to keep that pass's files.
  const stressArgs = ["tools/stress.js", "--quiet", "--compiler-arg", "--verify-il", ...filterArgs];
  const walkOffArgs = ["tools/stress.js", "--quiet", "--compiler-arg", "--no-for-walk", "--compiler-arg", "--verify-il",
    "--work-sub", "nowalk", "--no-emission-golden", ...filterArgs];
  const steps = opts.full
      ? [
        ["build", ["build.js", "--release", "--no-lto", "--quiet"]],
        ["stress", stressArgs],
        ["nowalk", walkOffArgs],
        ["refresh", ["build.js", "--release", "--no-compile", "--bootstrap", "--quiet"]],
        ["bootstrap", ["tools/bootstrap.js", "--fast"]],
      ]
      : [
        ["build", ["build.js", "--fast", "--quiet"]],
        ["stress", ["tools/stress.js", "--quiet", ...filterArgs]],
        ["bootstrap", ["tools/bootstrap.js", "--quick", "--write"]],
      ];

  const totalStart = performance.now();
  for (const [label, args] of steps) {
    const step = await runStep(args);
    if (step.exit !== 0) {
      console.log(`${TOOL}: ${label} FAILED (${seconds(step.seconds)}, exit ${step.exit})`);
      const output = `${step.stdout}${step.stderr}`.trim();
      if (output.length > 0) console.log(output);
      console.log(`${TOOL}: stopped at '${label}'; nothing after it ran`);
      return 1;
    }
    if (!opts.quiet) {
      console.log(`${TOOL}: ${label} - ${lastLine(step.stdout)}`);
    }
  }
  const total = (performance.now() - totalStart) / 1000;
  console.log(`${TOOL}: ${opts.full ? "full" : "fast"} loop ok (${steps.length} steps, ${seconds(total)})`);
  return 0;
}

// Set the code and let the runtime exit naturally: `process.exit` here raced the pipe's
// pending writes, so the failing step's last lines could land after the shell's next command.
process.exitCode = await main();
