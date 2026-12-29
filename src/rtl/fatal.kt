// fatal.kt — the fatal-error path (specs/functions.md): `panic` reports a bug and stops the process;
// `assert` panics unless `cond` holds; nothing unwinds, `Res<T>` being the shape for handled failures.
// Explicit `simse_` symbols (a prelude function is bare in C++; `assert` would meet the C macro).

package rtl

// `panic(message)`: the bug path. The message is on stderr as `panic: <message>`, then
// the process aborts.
@SmGen("res", "fatal", "simse_panic")
fun panic(message: Str): Unit

// `assert(cond, message)`: a fact about correct code. Panics - `panic: assert failed:
// <message>` on stderr - unless `cond` holds.
@SmGen("res", "fatal", "simse_assert")
fun assert(cond: Bool, message: Str): Unit
