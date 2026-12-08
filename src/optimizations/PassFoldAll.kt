// PassFoldAll.kt
//
// The literal folds as one pass. The four rules live with their subject (`FoldGlobals.kt`,
// `PassFoldArith.kt`, `PassFoldCompare.kt`, `PassFoldToString.kt`); what is here is the single
// traversal that offers all of them (`foldAllRules`, `FoldExprs.kt`) and its registration.
//
// It is one pass and not four because the walk is the cost: each rule is a bottom-up rewrite of
// the same nodes, so a walk per rule visited every node in every body four times a round, and the
// fixpoint runs the round until nothing moves.

package optimizations
import compiler

import common

// Built once: the walk reads it per body and the list never changes.
var foldAllRuleList: List<FoldRule> = foldAllRules()

// Whether one of the four rules folds `e` as it stands - each rule's own condition, by the
// node's kind, read without building. `foldHasWork` asks it of every node to say whether a
// statement is worth the walk that rebuilds.
fun foldAllFolds(e: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(e)
    if (kind == AstNodeCategory.ExprBinary) {
        val arith: Opt<Int> = foldArithValue(e)
        if (arith.hasValue()) {
            return true
        }
        val compared: Opt<Bool> = foldCompareResult(e)
        return compared.hasValue()
    }
    if (kind == AstNodeCategory.ExprName) {
        return foldGlobalFolds(e)
    }
    if (kind == AstNodeCategory.ExprCall) {
        return foldToStringFolds(e)
    }
    return false
}

fun linFoldAllBody(stmts: *List<AstXmlNode>, useDefs: &LinUseDefs): Bool {
    return foldExprsInList(stmts, *foldAllRuleList, foldAllFolds)
}

// Self-registration (`Optimize.kt`). The fold walk reads no use-def facts, so the box passes
// through untouched.
val linFoldAllPass: Bool = registerLinOptPass("foldAll", linFoldAllBody)
