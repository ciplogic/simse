package process

// The `process` module: run a command line and answer what it did. A command goes through the
// shell (the C `system`: `cmd /c` on Windows, `/bin/sh -c` elsewhere), so compound commands work
// as written. C++: the `_res.md` `process` section, `emit: reached`; use `--module modules/process`.

// Run `command` to completion and answer its exit code (0 = success; negative only when the
// command could not be run at all).
@SmGen("res", "process", "simse_process_run")
fun run(command: Str): Int

// Run `command` to completion and answer stdout and stderr merged in order; the exit code goes
// through `exitCode`.
@SmGen("res", "process", "simse_process_capture")
fun capture(command: Str, exitCode: *Int): Str
