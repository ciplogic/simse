// Linear.kt
//
// Structured control flow lowered to labels and gotos (impl_specs/linear-lowering.md); the
// emitter sees only these forms. A body is wrapped in a block where a jump would otherwise
// bypass a declaration in scope at its target; labels restart at L1 per body, so C++'s
// per-function scope cannot collide across bodies.
package linear
import compiler

import common

fun linStmt(kind: AstNodeCategory, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = listOf<AstNodeAttribute>(
        AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()),
        AstNodeAttribute(AstNodeAttributeKind.Column, column.toString())
    )
    return AstXmlNode(AstNodeKind.Stmt, kind, attrs, Array<AstXmlNode>())
}

// The same node under a new structural role; roles live in the element name
// (impl_specs/ast-xmlnode.md), so a reused expression must be re-rooted.
fun linRole(child: *AstXmlNode, role: AstNodeKind): AstXmlNode {
    var renamed: AstXmlNode = child
    renamed.name = role
    return renamed
}

fun linLabel(name: *Str, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = linStmt(AstNodeCategory.StmtLabel, line, column)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    return node
}

fun linGoto(name: *Str, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = linStmt(AstNodeCategory.StmtGoto, line, column)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    return node
}

// The condition is re-rooted under `Cond`: a lowering-*built* jump carries `Expr`, and the
// emitter finds its condition by role.
fun linCondJump(kind: AstNodeCategory, cond: *AstXmlNode, name: *Str, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = linStmt(kind, line, column)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    xmlAddChild(node, linRole(cond, AstNodeKind.Cond))
    return node
}

fun linBlock(body: *List<AstXmlNode>, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = linStmt(AstNodeCategory.StmtBlock, line, column)
    xmlAddChild(node, AstXmlNode(AstNodeKind.Body, AstNodeCategory.None, List<AstNodeAttribute>(), body.toArray()))
    return node
}

// An untyped `VarDecl`: the emitter spells it `auto`.
fun linSubjectDecl(name: *Str, init: *AstXmlNode, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = linStmt(AstNodeCategory.StmtVarDecl, line, column)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.IsVar, "false"))
    xmlAddChild(node, linRole(init, AstNodeKind.Init))
    return node
}

// Like `linSubjectDecl`, but a `var`: a value short-circuit's temporary is assigned
// twice (the left operand, then the right), so the assignment must be legal.
fun linVarDecl(name: *Str, init: *AstXmlNode, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = linStmt(AstNodeCategory.StmtVarDecl, line, column)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.IsVar, "true"))
    xmlAddChild(node, linRole(init, AstNodeKind.Init))
    return node
}

// `target = value`, the plain linear assignment (no `Op`): what a short-circuit writes
// its second operand into.
fun linAssign(target: *Str, value: *AstXmlNode, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = linStmt(AstNodeCategory.StmtAssign, line, column)
    xmlAddChild(node, linName(AstNodeKind.Target, target, line, column))
    xmlAddChild(node, linRole(value, AstNodeKind.Value))
    return node
}

fun linName(role: AstNodeKind, name: *Str, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = listOf<AstNodeAttribute>(
        AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()),
        AstNodeAttribute(AstNodeAttributeKind.Column, column.toString()),
        AstNodeAttribute(AstNodeAttributeKind.Name, name)
    )
    return AstXmlNode(role, AstNodeCategory.ExprName, attrs, Array<AstXmlNode>())
}

// One stage's output: the body, and whether that stage changed anything. Every stage has to
// report the work it did *not* do: the stages loop until a whole round changes nothing.
data class LinLowered(
    var body: List<AstXmlNode>,

    var changed: Bool
)

// How a bounded fixpoint stage ended: nothing moved, it moved and settled on its own, or its
// guard stopped it while still moving (not a fixed point - a caller that schedules stages by
// what moved has to run it again, even if nothing else moved since).
enum class LinProgress {
    Unchanged,
    Settled,
    Bounded
}

// Output of a bounded fixpoint stage that returns a rebuilt body (`linSimplifyBody`).
data class LinSimplified(
    var body: List<AstXmlNode>,

    var progress: LinProgress
)

data class LinLowerer(
    var next: Int,
    var changed: Bool
) {
    fun nextId(): Int {
        val id: Int = this.next
        this.next++
        return id
    }

    fun freshLabel(): Str {
        return "L" + this.nextId().toString()
    }

    // One body in, one linear body out; the input statements are not modified (only copied
    // or re-rooted).
    fun lowerBody(stmts: *List<AstXmlNode>): LinLowered {
        var out: List<AstXmlNode> = List<AstXmlNode>()
        this.lowerStmts(stmts, "", "", out)
        return LinLowered(out, this.changed)
    }

    // breakTo/continueTo are empty when no enclosing construct accepts them.
    fun lowerStmts(stmts: *List<AstXmlNode>, breakTo: *Str, continueTo: *Str, out: *List<AstXmlNode>): Unit {
        for (*stmt in stmts) {
            this.lowerStmt(stmt, breakTo, continueTo, out)
        }
    }

    fun lowerStmt(stmt: *AstXmlNode, breakTo: *Str, continueTo: *Str, out: *List<AstXmlNode>): Unit {
        val kind: AstNodeCategory = xmlKind(stmt)
        when (kind) {
            AstNodeCategory.StmtIf -> {
                this.changed = true
                this.lowerIf(stmt, breakTo, continueTo, out)
                return
            }

            AstNodeCategory.StmtWhile -> {
                this.changed = true
                this.lowerWhile(stmt, breakTo, continueTo, out)
                return
            }

            AstNodeCategory.StmtBreak -> {
                if (breakTo != "") {
                    this.changed = true
                    out.append(linGoto(breakTo, xmlLine(stmt), xmlColumn(stmt)))
                    return
                }
                out.append(stmt)
                return
            }

            AstNodeCategory.StmtContinue -> {
                if (continueTo != "") {
                    this.changed = true
                    out.append(linGoto(continueTo, xmlLine(stmt), xmlColumn(stmt)))
                    return
                }
                out.append(stmt)
                return
            }
        }
        out.append(stmt)
    }

    // A region needs its own C++ scope only when it declares a variable at its own level; a
    // jump may not bypass an initialization still in scope at the target.
    fun appendBody(body: *List<AstXmlNode>, line: Int, column: Int, out: *List<AstXmlNode>): Unit {
        if (this.declares(body)) {
            out.append(linBlock(body, line, column))
            return
        }
        for (*stmt in body) {
            out.append(*stmt)
        }
    }

    fun declares(body: *List<AstXmlNode>): Bool {
        for (*stmt in body) {
            if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
                return true
            }
        }
        return false
    }

    // Whether an expression contains `&&` or `||` anywhere, including inside a call's
    // arguments, where nothing here can decompose it.
    fun containsShortCircuit(e: *AstXmlNode): Bool {
        if (xmlKind(e) == AstNodeCategory.ExprBinary) {
            val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
            if (op == "&&" || op == "||") {
                return true
            }
        }
        val kids: List<AstXmlNode> = e.Children.toList()
        for (*kid in kids) {
            if (this.containsShortCircuit(kid)) {
                return true
            }
        }
        return false
    }

    // A condition that is nothing but `&&`/`||`/`!` over leaves with no short-circuit
    // inside them: what this pass can decompose into jumps.
    fun isDecomposable(e: *AstXmlNode): Bool {
        if (xmlKind(e) == AstNodeCategory.ExprBinary) {
            val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
            if (op == "&&" || op == "||") {
                return this.isDecomposable(xmlChildPtr(e, AstNodeKind.Lhs))
                        && this.isDecomposable(xmlChildPtr(e, AstNodeKind.Rhs))
            }
        }
        if (xmlKind(e) == AstNodeCategory.ExprUnary && xmlAttr(e, AstNodeAttributeKind.Op) == "!") {
            return this.isDecomposable(xmlChildPtr(e, AstNodeKind.Operand))
        }
        return !this.containsShortCircuit(e)
    }

    // A boolean condition as conditional jumps, one per leaf, `&&`/`||` short-circuiting
    // as the `if`/`while` they came from (impl_specs/linear-lowering.md, "Short-circuit
    // operators"). A leaf is tested with whichever of `IfTrue`/`IfFalse` matches its value,
    // so no negation is spelled out here.
    fun lowerCondition(
        cond: *
        AstXmlNode,
        trueTarget: *Str,
        falseTarget: *Str,
        line: Int,
        column: Int,
        out: *
        List<AstXmlNode>
    ): Unit {
        if (xmlKind(cond) == AstNodeCategory.ExprBinary) {
            val op: Str = xmlAttr(cond, AstNodeAttributeKind.Op)
            if (op == "&&" || op == "||") {
                val mid: Str = this.freshLabel()
                if (op == "&&") {
                    // Both operands must hold: the first that does not jumps past the rest.
                    this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Lhs), mid, falseTarget, line, column, out)
                    out.append(linLabel(mid, line, column))
                    this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Rhs), trueTarget, falseTarget, line, column, out)
                } else {
                    // The first operand that holds jumps to the target.
                    this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Lhs), trueTarget, mid, line, column, out)
                    out.append(linLabel(mid, line, column))
                    this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Rhs), trueTarget, falseTarget, line, column, out)
                }
                return
            }
        }
        if (xmlKind(cond) == AstNodeCategory.ExprUnary && xmlAttr(cond, AstNodeAttributeKind.Op) == "!") {
            // `!x` is `x` with its outcomes swapped; `IfTrue`/`IfFalse` covers both
            // polarities.
            this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Operand), falseTarget, trueTarget, line, column, out)
            return
        }
        val leaf: AstXmlNode = linRole(cond, AstNodeKind.Cond)
        out.append(linCondJump(AstNodeCategory.StmtIfTrue, leaf, trueTarget, line, column))
        out.append(linGoto(falseTarget, line, column))
    }

    fun lowerIf(stmt: *AstXmlNode, breakTo: *Str, continueTo: *Str, out: *List<AstXmlNode>): Unit {
        val thenLabel: Str = this.freshLabel()
        val elseLabel: Str = this.freshLabel()
        val line: Int = xmlLine(stmt)
        val column: Int = xmlColumn(stmt)
        val cond: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Cond)
        if (this.containsShortCircuit(cond) && this.isDecomposable(cond)) {
            this.lowerCondition(cond, thenLabel, elseLabel, line, column, out)
        } else {
            out.append(linCondJump(AstNodeCategory.StmtIfTrue, cond, thenLabel, line, column))
            out.append(linGoto(elseLabel, line, column))
        }
        out.append(linLabel(thenLabel, line, column))
        var thenOut: List<AstXmlNode> = List<AstXmlNode>()
        this.lowerStmts(
            xmlChildren(xmlChildPtr(stmt, AstNodeKind.Then), AstNodeKind.Stmt),
            breakTo,
            continueTo,
            thenOut
        )
        this.appendBody(thenOut, line, column, out)
        if (xmlHasChild(stmt, AstNodeKind.Else)) {
            val endLabel: Str = this.freshLabel()
            out.append(linGoto(endLabel, line, column))
            out.append(linLabel(elseLabel, line, column))
            var elseOut: List<AstXmlNode> = List<AstXmlNode>()
            this.lowerStmts(
                xmlChildren(xmlChildPtr(stmt, AstNodeKind.Else), AstNodeKind.Stmt),
                breakTo,
                continueTo,
                elseOut
            )
            this.appendBody(elseOut, line, column, out)
            out.append(linLabel(endLabel, line, column))
        } else {
            out.append(linLabel(elseLabel, line, column))
        }
    }

    fun lowerWhile(stmt: *AstXmlNode, breakTo: Str, continueTo: Str, out: *List<AstXmlNode>): Unit {
        val condLabel: Str = this.freshLabel()
        val endLabel: Str = this.freshLabel()
        val line: Int = xmlLine(stmt)
        val column: Int = xmlColumn(stmt)
        var bodyOut: List<AstXmlNode> = List<AstXmlNode>()
        this.lowerStmts(
            xmlChildren(xmlChildPtr(stmt, AstNodeKind.Body), AstNodeKind.Stmt),
            endLabel,
            condLabel,
            bodyOut
        )
        out.append(linLabel(condLabel, line, column))
        val cond: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Cond)
        if (this.containsShortCircuit(cond) && this.isDecomposable(cond)) {
            // Where a holding operand lands; `linSimplifyBody` folds it away when one jump
            // remains.
            val bodyLabel: Str = this.freshLabel()
            this.lowerCondition(cond, bodyLabel, endLabel, line, column, out)
            out.append(linLabel(bodyLabel, line, column))
        } else {
            out.append(linCondJump(AstNodeCategory.StmtIfFalse, cond, endLabel, line, column))
        }
        this.appendBody(bodyOut, line, column, out)
        out.append(linGoto(condLabel, line, column))
        out.append(linLabel(endLabel, line, column))
    }
}

// Lowers one function-like body; the counter restarts per body.
fun linLowerBody(stmts: *List<AstXmlNode>): LinLowered {
    var lowerer: LinLowerer = LinLowerer(1, false)
    return lowerer.lowerBody(stmts)
}

// The lowering's own storage names (`_sm_expr<n>`): nothing the lowering generates came
// from the source, which is what the slot hoisting asks about.
fun linIsSlotName(name: Str): Bool {
    return name.startsWith("_sm_expr")
}

// The whole linear form of one function-like body, ready to emit: the stages run in a loop
// until none has work left, then the block folding runs and the loop starts over. Folding
// is what lets the next round see a flatter body. `where` is the body's name in its file,
// for the report of a body that does not settle (`linUnsettled`).
//
// One name per declaration comes first (`linRenameShadowed`): the rounds below read a body
// by name - a constant a local holds is folded into every use of its name - and a local that
// shares its name with what it shadows, or that the body names before it meaning something
// else, is folded with that. `reserved` is what the emitter declares in the body's scope (its
// parameters, `self`), the same list the finishing's rename takes for the declarations the
// lowering and the type pass make after this front.
fun linLowerForEmission(body: *List<AstXmlNode>, where: *Str, reserved: *List<Str>): List<AstXmlNode> {
    diagStageStart()
    val lowered: List<AstXmlNode> = linLowerForEmissionInner(
        linRenameShadowed(body, reserved), where
    )
    diagStageEnd(CompileStage.Lower)
    return lowered
}

// One entry per body whose lowering did not settle, for the driver to fail with `internal:`
// (`Driver.kt`): which body it is and which stage kept answering "changed". The stages
// loop until a whole round changes nothing, so a stage that answers "changed" over a body
// that stays as it is would loop forever: the loops are bounded instead, and a bound reached
// is recorded here.
var linUnsettled: List<Str> = List<Str>()

// The first entries of `linUnsettled`, as many as one line carries.
fun linUnsettledReport(): Str {
    var out: Str = ""
    var i: Int = 0
    while (i < linUnsettled.size() && i < 3) {
        if (i > 0) {
            out = out + "; "
        }
        out = out + linUnsettled[i]
        i++
    }
    if (linUnsettled.size() > 3) {
        val more: Int = linUnsettled.size() - 3
        out = out + "; and " + more.toString() + " more"
    }
    return out
}

// The body (`where`, as its caller named it) and its first statement's line, with what kept
// it going: a line alone finds nothing in a program of many files.
fun linUnsettledAt(body: *List<AstXmlNode>, where: *Str, stages: Str): Str {
    var line: Int = 0
    if (body.size() > 0) {
        line = xmlLine(*body[0])
    }
    val lineText: Str = line.toString()
    return `@where, line @lineText (@stages)`
}

// The lowering's rounds: the last body's (`--diagnostics lowering`) and every body's
// (`--diagnostics time`). A round is one turn of the three stages; the block folding starts
// them over when it changed something.
var linLowerLastRounds: Int = 0
var linLowerLastSettled: Bool = true
var linLowerRounds: Int = 0
var linLowerBodies: Int = 0
var linLowerFolds: Int = 0

fun linLowerRoundsReport(): Str {
    val roundsText: Str = linLowerRounds.toString()
    val bodiesText: Str = linLowerBodies.toString()
    val foldsText: Str = linLowerFolds.toString()
    return `the lowering's rounds: @roundsText over @bodiesText bodies, @foldsText of them after the block folding`
}

fun linLowerForEmissionInner(body: *List<AstXmlNode>, where: *Str): List<AstXmlNode> {
    var current: List<AstXmlNode> = body
    var canChange: Bool = true
    var guard: Int = 0
    var rounds: Int = 0
    var folds: Int = 0
    // Empty while both loops ended on their own; a bound reached says which it was.
    var unsettled: Str = ""
    // The last round's answers, kept for a body that does not settle.
    var lowerChanged: Bool = false
    var simplifyChanged: Bool = false
    var exprsChanged: Bool = false
    // The loops end on their own only while every stage answers honestly: one that reports
    // "changed" over a body it left as it was keeps the rounds going forever (the value
    // short-circuit of plain operands did - `ExpressionLowering.kt`). The bounds turn that
    // into a report (`linUnsettled`) instead of a hang, and name the stage.
    while (canChange && guard < 256) {
        guard++
        var canExtract: Bool = true
        var inner: Int = 0
        while (canExtract && inner < 256) {
            inner++
            rounds++
            canExtract = false
            val lowered: LinLowered = linLowerBody(current)
            current = lowered.body
            lowerChanged = lowered.changed
            canExtract = canExtract || lowered.changed
            val simplified: LinSimplified = linSimplifyBody(current)
            current = simplified.body
            simplifyChanged = simplified.progress != LinProgress.Unchanged
            canExtract = canExtract || simplifyChanged
            val extracted: LinLowered = linLowerExprs(current)
            current = extracted.body
            exprsChanged = extracted.changed
            canExtract = canExtract || extracted.changed
        }
        if (canExtract) {
            unsettled = "the stages, 256 rounds on: lower=" + lowerChanged.toString()
                + ", simplify=" + simplifyChanged.toString() + ", expressions="
                + exprsChanged.toString()
            break
        }
        val flattened: LinLowered = linFlattenBlocks(current)
        current = flattened.body
        canChange = flattened.changed
        if (canChange) {
            folds++
        }
    }
    if (unsettled == "" && canChange) {
        unsettled = "the block folding, 256 times"
    }
    linLowerLastRounds = rounds
    linLowerLastSettled = unsettled == ""
    if (unsettled != "") {
        linUnsettled.append(linUnsettledAt(body, where, unsettled))
    }
    linLowerRounds = linLowerRounds + rounds
    linLowerFolds = linLowerFolds + folds
    linLowerBodies++
    return current
}
