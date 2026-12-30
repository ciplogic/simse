// run-timeout.mjs - run a command under a wall-clock timeout.
//
//   bun tools/run-timeout.mjs <seconds> -- <command> [args...]
//
// A compiler under test can hang - a pass that never settles while transpiling, a program
// that loops forever - and the harnesses have no timeout of their own (tools/stress.js,
// tools/bootstrap.js, build.js). This wrapper runs the command with inherited output, kills
// its whole process tree when the timeout expires (taskkill /T on Windows, the process group
// elsewhere), prints what happened, and exits 124 so a caller can tell a timeout from a
// failure. A tool that prints only at the end (the corpus) says nothing on a timeout: find
// the case with --filter, one at a time.

import { spawn, spawnSync } from "node:child_process";

function usage() {
  console.error("usage: bun tools/run-timeout.mjs <seconds> -- <command> [args...]");
  process.exit(2);
}

const argv = process.argv.slice(2);
if (argv.length < 3) usage();
const sep = argv.indexOf("--");
if (sep !== 1) usage();
const seconds = Number(argv[0]);
if (!Number.isFinite(seconds) || seconds <= 0) usage();
const command = argv.slice(sep + 1);

const isWindows = process.platform === "win32";
const child = spawn(command[0], command.slice(1), {
  stdio: "inherit",
  detached: !isWindows,
});

let timedOut = false;
let settled = false;

function killTree(pid) {
  if (!pid) return;
  if (isWindows) {
    spawnSync("taskkill", ["/PID", String(pid), "/T", "/F"], { stdio: "ignore" });
  } else {
    try {
      process.kill(-pid, "SIGKILL");
    } catch {
      try {
        process.kill(pid, "SIGKILL");
      } catch {}
    }
  }
}

const timer = setTimeout(() => {
  if (settled) return;
  timedOut = true;
  console.error(`run-timeout: timed out after ${seconds}s; stopping process tree ${child.pid}`);
  killTree(child.pid);
  setTimeout(() => process.exit(124), 250);
}, seconds * 1000);

function onSignal(signal) {
  if (settled) return;
  killTree(child.pid);
  process.exit(signal === "SIGINT" ? 130 : 143);
}
process.on("SIGINT", () => onSignal("SIGINT"));
process.on("SIGTERM", () => onSignal("SIGTERM"));

child.on("error", (err) => {
  if (settled) return;
  settled = true;
  clearTimeout(timer);
  console.error(`run-timeout: ${err.message}`);
  process.exit(127);
});

child.on("exit", (code, signal) => {
  if (settled) return;
  settled = true;
  clearTimeout(timer);
  if (timedOut) process.exit(124);
  if (code !== null) process.exit(code);
  console.error(`run-timeout: stopped by ${signal}`);
  process.exit(1);
});
