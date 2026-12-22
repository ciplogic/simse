// Diagnostics.kt
//
// `--diagnostics <topics>`: per-stage trace output, on stderr, off unless asked for. The
// flag takes a comma-separated topic list (`--diagnostics lowering,il`) or `all`. The
// topics are the stages in compile order:
//
// - `driver`  - the CLI's own spans: the output written, the wall time;
// - `parse`   - every file and prelude module parsed, with its declaration count;
// - `gen`     - the source generators: the generated modules, the resource sections;
// - `borrow`  - the auto-borrow pass: the fixpoint's tables, then what `--showBorrow`
//               reports (the flag bridges to that report);
// - `escape`  - the escape-parameter pass, bridged to `--showEscape` the same way;
// - `sema`    - the analysis and the rewrites: which `for` was span-converted, promoted,
//               place-promoted or refused (with the reason);
// - `async`   - the suspension coloring: how many task functions the program reached;
// - `lowering`- the linear stages per body: the statement head after each one;
// - `il`      - the extracted IL per body, op counts after the fusion and the reuse;
// - `codegen` - the emitter's phases: sections, reached names, task/prototype/body passes.
// - `time`    - one line at the end, in milliseconds: the compile's stages (reading and
//               parsing, generators, the rewrites before the analysis, analysis, emission),
//               the emission's steps (collection, tables, types, statics, prototypes,
//               initializers, bodies, generators), a body's stages (lowering, type
//               inference, finishing, extraction, the IL's optimizer, concat fusion,
//               reference promotion, pure-call reuse, spelling), the rest of the body pass,
//               the lowering's rounds (how many the three stages took, over how many
//               bodies), and the finishing's loop (`linFinishReport`: its rounds over its
//               bodies, the most one body took, each stage's runs and the runs that changed
//               something, and the four stages' time).
//
// Convention: `diagTrace(topic, text)` prints nothing unless the topic is on, but its
// arguments are built eagerly - so anything past a constant goes behind
// `if (diagOn(topic)) { ... }`, and the flag-off path pays nothing.

package compiler
import io

var diagEnabledTopics: List<Str> = List<Str>()

// The topic list from the flag's argument: comma-separated, spaces trimmed, empties dropped.
// Built by slicing (`substr`): a `Char` is a numeric scalar, so its `toString` is a number,
// not the glyph.
fun diagSetTopics(spec: Str): Unit {
    var out: List<Str> = List<Str>()
    var start: Int = -1
    var i: Int = 0
    while (i <= spec.size()) {
        val atEnd: Bool = i == spec.size()
        var boundary: Bool = atEnd
        if (!atEnd) {
            val ch: Char = spec[i]
            boundary = ch == ',' || ch == ' ' || ch == '\t'
        }
        if (boundary) {
            if (start >= 0 && i > start) {
                val topic: Str = spec.substr(start, i - start)
                if (!out.contains(topic)) {
                    out.append(topic)
                }
            }
            start = -1
        } else {
            if (start < 0) {
                start = i
            }
        }
        i++
    }
    diagEnabledTopics = out
}

fun diagOn(topic: Str): Bool {
    for (*enabled in diagEnabledTopics) {
        if (enabled == "all" || enabled == topic) {
            return true
        }
    }
    return false
}

// One trace line: `[diagnostics:<topic>] <text>`, only when the topic is on.
fun diagTrace(topic: Str, text: Str): Unit {
    if (diagOn(topic)) {
        eprintln(`[diagnostics:@topic] @text`)
    }
}

// The `time` topic's first table: the stages of a body, in the order it meets them - the
// linear lowering, the type inference and the finishing on the syntax; then the IL's
// extraction, its optimizer, its three passes and the spelling. The three on the syntax are
// timed where they are defined (`linLowerForEmission`, `semInferTypes`,
// `linFinishForEmission`), so every caller's is counted: a function, its fresh-handle twin,
// a destructor, a machine's method, a task. The emitter's steps are `CgStep`
// (src/codegen/CgTask.kt) and the compile's stages `DriverStage` (src/compiler/Driver.kt).
enum class CompileStage {
    Lower,
    Infer,
    Finish,
    Extract,
    Optimize,
    Fuse,
    Promote,
    Reuse,
    Emit
}

var diagStageMarkedAt: Int64 = 0
var diagStageMicros: List<Int64> = diagEmptyStageMicros()

fun diagEmptyStageMicros(): List<Int64> {
    val zero: Int64 = 0
    var totals: List<Int64> = List<Int64>()
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    return totals
}

// A stage begins: the mark. Nothing is read unless the topic is on.
fun diagStageStart(): Unit {
    if (diagOn("time")) {
        diagStageMarkedAt = nowMicros()
    }
}

// A stage ends: what elapsed since the mark is banked under it.
fun diagStageEnd(stage: CompileStage): Unit {
    if (diagOn("time")) {
        val at: Int = stage.toInt()
        diagStageMicros[at] = diagStageMicros[at] + (nowMicros() - diagStageMarkedAt)
    }
}

// The nine totals' sum.
fun diagStageTotal(): Int64 {
    return diagStageMicros[0] + diagStageMicros[1] + diagStageMicros[2] + diagStageMicros[3]
        + diagStageMicros[4] + diagStageMicros[5] + diagStageMicros[6] + diagStageMicros[7]
        + diagStageMicros[8]
}

// The nine in milliseconds and their sum: what the `time` topic prints for a body.
fun diagStageReport(): Str {
    val total: Int64 = diagStageTotal()
    val lowerText: Str = (diagStageMicros[0] / 1000).toString()
    val inferText: Str = (diagStageMicros[1] / 1000).toString()
    val finishText: Str = (diagStageMicros[2] / 1000).toString()
    val extractText: Str = (diagStageMicros[3] / 1000).toString()
    val optimizeText: Str = (diagStageMicros[4] / 1000).toString()
    val fuseText: Str = (diagStageMicros[5] / 1000).toString()
    val promoteText: Str = (diagStageMicros[6] / 1000).toString()
    val reuseText: Str = (diagStageMicros[7] / 1000).toString()
    val emitText: Str = (diagStageMicros[8] / 1000).toString()
    val totalText: Str = (total / 1000).toString()
    return `a body's stages in ms: lowering=@lowerText, type inference=@inferText, finishing=@finishText, extraction=@extractText, the optimizer=@optimizeText, concat fusion=@fuseText, reference promotion=@promoteText, pure-call reuse=@reuseText, spelling=@emitText - together @totalText`
}
