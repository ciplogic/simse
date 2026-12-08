// Optimize.kt
//
// The linear form's optimization passes (impl_specs/linear-lowering.md): a table each pass fills
// from its own file, and `linOptimizeBody`, the entry point the pipeline calls once per round of
// its fixpoint loop. A pass rewrites one body's statement list in place and answers honestly
// whether it changed it, and sees only a fully linear body (impl_specs/linear-il.md).

package optimizations
import compiler

import common
import linear

// What kinds of facts a pass reads or writes (bitmask). Computed via pure helpers so static
// self-registrations in any file order see the exact bits without depending on static init order.
//
//   EXPR   (1): expressions and literals - a node replaced by a literal
//   USE    (2): local reads and escapes removed - a local substituted or a dead store dropped
//   DEF    (4): local writes removed - an assignment dropped or stripped to a call
//   JUMP   (8): jumps retargeted, replaced with `goto`, or dropped
//   LABEL (16): labels removed or conditional-branch block boundaries dropped
//   STMT  (32): a non-label statement dropped between control points (may expose adjacent
//               labels, `L: goto`, or `goto L; L:`)
//   RENAME(64): locals renamed and their leading bare declarations dropped (`mergeLocals`)
//
// Pass reads / writes table:
//   foldAll     reads EXPR                    writes EXPR
//   foldBranch  reads EXPR                    writes JUMP | LABEL | STMT
//   foldConst   reads EXPR | USE | DEF        writes EXPR | USE
//   threadJumps reads JUMP | LABEL | STMT     writes JUMP
//   foldLabels  reads STMT                    writes JUMP | LABEL
//   deadLocals  reads USE | DEF               writes STMT
//   deadStores  reads USE                     writes USE | DEF | STMT
//   mergeLocals reads USE | DEF | LABEL       writes RENAME (+ STMT if a dropped decl sat past
//                                             the leading declaration prefix)
//
// External readers (one level up, in `linFinishForEmissionInner`):
//   peephole    reads JUMP | LABEL | STMT
//   flattening  reads JUMP | LABEL            (no optimizer pass drops a `VarDecl` inside a
//                                             `StmtBlock`; top-level non-jump/non-label drops
//                                             leave every jump/decl/label order invariant)
fun linOptPassReads(name: *Str): Int {
    if (name == "foldAll") {
        return 1
    }
    if (name == "foldBranch") {
        return 1
    }
    if (name == "foldConst") {
        return 1 | 2 | 4
    }
    if (name == "threadJumps") {
        return 8 | 16 | 32
    }
    if (name == "foldLabels") {
        return 32
    }
    if (name == "deadLocals") {
        return 2 | 4
    }
    if (name == "deadStores") {
        return 2
    }
    if (name == "mergeLocals") {
        return 2 | 4 | 16
    }
    return 127
}

fun linOptPassWrites(name: *Str): Int {
    if (name == "foldAll") {
        return 1
    }
    if (name == "foldBranch") {
        return 8 | 16 | 32
    }
    if (name == "foldConst") {
        return 1 | 2
    }
    if (name == "threadJumps") {
        return 8
    }
    if (name == "foldLabels") {
        return 8 | 16
    }
    if (name == "deadLocals") {
        return 32
    }
    if (name == "deadStores") {
        return 2 | 4 | 32
    }
    if (name == "mergeLocals") {
        return 64
    }
    return 127
}

fun linOptPeepholeReads(): Int {
    return 8 | 16 | 32
}

fun linOptFlattenReads(): Int {
    return 8 | 16
}

// One pass: its name, the facts it reads and writes, and the rewrite, which answers whether the
// body it was given changed. The use-def box is the body's own cache (`UseDefs.kt`); a pass that
// does not read it ignores it.
data class LinOptPass(
    var name: Str,
    var reads: Int,
    var writes: Int,
    var run: (*List<AstXmlNode>, &LinUseDefs) -> Bool
)

// The optimizer's answer over one body: how the loop ended (`LinProgress`), and the union of
// fact bits written by every pass that moved during the call.
data class LinOptResult(
    var progress: LinProgress,
    var written: Int
)

var linOptPasses: List<LinOptPass>

fun getLinOptPasses(): *List<LinOptPass> {
    return * linOptPasses
}

// One pass's self-registration, so registering reads as one line at the end of its own file.
// It answers `Bool` because a static's initializer is an expression - the value is never read.
fun registerLinOptPass(name: Str, run: (*List<AstXmlNode>, &LinUseDefs) -> Bool): Bool {
    getLinOptPasses().append(LinOptPass(name, linOptPassReads(*name), linOptPassWrites(*name), run))
    return true
}

// Every registered pass, over one body: all passes run in the first round, then a pass runs
// again only when a pass that wrote what it reads moved since it last ran. The guard bounds a
// bug, not the work. The body's use-def cache starts invalid (this call's body may have changed
// since the last one) and is dropped whenever a pass reports a change, so a pass that found
// nothing leaves the facts for the next one. Answers `Bounded` when the guard stopped it while
// at least one pass is still pending.
fun linOptimizeBody(stmts: *List<AstXmlNode>, useDefs: &LinUseDefs): LinOptResult {
    var changed: Bool = false
    var totalWritten: Int = 0
    val passes: *List<LinOptPass> = getLinOptPasses()
    val count: Int = passes.size()
    var pending: List<Bool> = List<Bool>(count, true)
    var anyPending: Bool = count > 0
    var guard: Int = 0
    linUseDefsInvalidate(useDefs)
    while (anyPending && guard < 16) {
        guard++
        anyPending = false
        var i: Int = 0
        while (i < count) {
            if (pending[i]) {
                pending[i] = false
                val optPass: *LinOptPass = *passes[i]
                if (optPass.run(stmts, useDefs)) {
                    changed = true
                    linUseDefsInvalidate(useDefs)
                    var wrote: Int = optPass.writes
                    if (optPass.name == "mergeLocals" && linMergeDroppedInBody) {
                        wrote = wrote | 32
                    }
                    totalWritten = totalWritten | wrote
                    var j: Int = 0
                    while (j < count) {
                        if ((passes[j].reads & wrote) != 0) {
                            pending[j] = true
                            if (j <= i) {
                                anyPending = true
                            }
                        }
                        j++
                    }
                }
            }
            i++
        }
    }
    if (anyPending) {
        return LinOptResult(LinProgress.Bounded, totalWritten)
    }
    if (changed) {
        return LinOptResult(LinProgress.Settled, totalWritten)
    }
    return LinOptResult(LinProgress.Unchanged, totalWritten)
}

// The name of the pass at `index`, or "".
fun linOptPassName(index: Int): Str {
    val passes: *List<LinOptPass> = getLinOptPasses()
    if (index < 0 || index >= passes.size()) {
        return ""
    }
    return passes[index].name
}
