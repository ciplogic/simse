// SimplifyNames.kt
//
// The linear form's name analysis: which names a body binds or uses, and the merges and
// renames the peephole (Simplify.kt) needs.

package linear
import compiler

import common
import optimizations


// Every name a body binds, at any depth. A use inside a lambda belongs to the lambda, so the
// enclosing scopes must not rewrite it, and the lambda's own pass names it.
fun simBoundNames(body: *AstXmlNode, bound: List<Str>): List<Str> {
    var names: List<Str> = bound
    val stmts: List<AstXmlNode> = xmlChildren(body, AstNodeKind.Stmt)
    for (*stmt in stmts) {
        if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
            names.append(xmlAttr(stmt, AstNodeAttributeKind.Name))
        }
        names = simBoundNames(xmlChildPtr(stmt, AstNodeKind.Body), names)
        names = simBoundNames(xmlChildPtr(stmt, AstNodeKind.Then), names)
        names = simBoundNames(xmlChildPtr(stmt, AstNodeKind.Else), names)
    }
    return names
}

data class SimRenamer(
    var scopes: List<SimRenameScope>,

    var used: Dictionary<Str, Bool>,

// Whether a name no scope in the walk binds - a use that stands before any declaration of
// it - counts as used from that use on. `linRenameShadowed` wants it (at the lowering's front
// and in the finishing): a later declaration of that name would else take the use with it,
// and the use means what the enclosing scopes bind (specs/declarations.md, "Hoisting"). The
// use-def cache's rename (`LinUseDefs.rename`) runs on a body whose names are unique already
// and wants none of it.
    var seesFree: Bool
) {
    // The innermost scope that renames this name, if any: "" when none does.
    fun renamedTo(name: *Str): Str {
        var i: Int = this.scopes.size() - 1
        while (i >= 0) {
            val scope: *SimRenameScope = *this.scopes[i]
            val renamed: *Str = scope.renamed.getPtr(name)
            if (renamed != null) {
                return *renamed
            }
            i--
        }
        return ""
    }

    // The name a shadowed declaration gets: `_sm_` plus the original name, then the counter
    // *after an underscore*, so a rename cannot collide with a name the compiler generates
    // itself (`_sm_expr1`).
    fun shadowName(name: Str): Str {
        var n: Int = 2
        var candidate: Str = `_sm_@(name)_@n`
        while (this.used.has(candidate)) {
            n++
            candidate = `_sm_@(name)_@n`
        }
        return candidate
    }

    // Whether a list enclosing the one being walked declares `name` anywhere in it. The
    // enclosing declaration keeps the name then and this one gives way: which of two carries
    // the suffix is the file's order, as it was when a list was named before it was walked.
    fun enclosingDeclares(name: *Str): Bool {
        var i: Int = this.scopes.size() - 2
        while (i >= 0) {
            val scope: *SimRenameScope = *this.scopes[i]
            if (scope.declared.has(name)) {
                return true
            }
            i--
        }
        return false
    }

    // One statement list, in order: a declaration is named where it stands and answers from
    // there on, and its initializer is rewritten before it answers (`val x = x + 1` names what
    // `x` meant before). A use that stands before the declaration of its name in this list is
    // not that declaration's: it is what the scopes up to there bind, so it is left alone.
    fun inList(stmts: *List<AstXmlNode>): List<AstXmlNode> {
        var scope: SimRenameScope = SimRenameScope(Dictionary<Str, Str>(), Dictionary<Str, Bool>())
        // What the list declares is known from its start, for the lists nested in it.
        for (*stmtNode in stmts) {
            if (xmlKind(stmtNode) == AstNodeCategory.StmtVarDecl) {
                scope.declared.insert(xmlAttr(stmtNode, AstNodeAttributeKind.Name), true)
            }
        }
        this.scopes.append(scope)
        // The scope is written where it sits in the stack, never through the value that was
        // appended: that one is a copy, and the uses that follow are answered from the stack.
        val depth: Int = this.scopes.size() - 1
        var out: List<AstXmlNode> = List<AstXmlNode>()
        for (*stmtNode in stmts) {
            if (xmlKind(stmtNode) == AstNodeCategory.StmtVarDecl) {
                val original: Str = xmlAttr(stmtNode, AstNodeAttributeKind.Name)
                val rewritten: AstXmlNode = this.rewrite(*stmtNode, true)
                var name: Str = original
                if (this.used.has(original) || this.enclosingDeclares(*original)) {
                    name = this.shadowName(original)
                    val scope: *SimRenameScope = *this.scopes[depth]
                    scope.renamed.insert(original, name)
                }
                this.used.insert(name, true)
                rewritten.attributes = simNameAttrs(*rewritten, name)
                out.append(rewritten)
            } else {
                out.append(this.rewrite(*stmtNode, true))
            }
        }
        this.scopes.removeAt(this.scopes.size() - 1)
        return out
    }

    // A list inside a lambda body: the declarations there are the lambda's own, so this
    // pass rewrites the uses and names nothing.
    fun listOf(stmts: *List<AstXmlNode>, nameNested: Bool): List<AstXmlNode> {
        if (nameNested) {
            return this.inList(stmts)
        }
        var out: List<AstXmlNode> = List<AstXmlNode>()
        for (*stmt in stmts) {
            out.append(this.rewrite(stmt, false))
        }
        return out
    }

    // Its expressions rewritten and the statement lists inside it named (or, in a lambda
    // body, uses only).
    fun rewrite(node: *AstXmlNode, nameNested: Bool): AstXmlNode {
        val kind: AstNodeCategory = xmlKind(node)
        val masked: Bool = kind == AstNodeCategory.ExprLambda
        // Inside a lambda body this body names *nothing*: the lambda is a body of its own, so its
        // declarations are its own pass's to name (otherwise two lambdas in one body that each
        // declare the same local would see the *second* one renamed, the enclosing `used` having
        // already seen the first).
        var nested: Bool = nameNested
        if (masked) {
            nested = false
        }
        if (masked) {
            // A lambda is a body of its own, so its own declarations are not this body's to
            // name - but a name it does not bind is captured from *this* body, and that is
            // the name the scopes decide.
            var inner: SimRenameScope = SimRenameScope(Dictionary<Str, Str>(), Dictionary<Str, Bool>())
            val params: List<Str> = xmlLambdaParams(node)
            for (param in params) {
                inner.renamed.insert(param, param)
            }
            val names: List<Str> = simBoundNames(xmlChildPtr(node, AstNodeKind.Body), List<Str>())
            for (boundName in names) {
                inner.renamed.insert(boundName, boundName)
            }
            this.scopes.append(inner)
        }
        var kids: List<AstXmlNode> = List<AstXmlNode>()
        for (childNode in node.Children) {
            val child: *AstXmlNode = *childNode
            if (child.name == AstNodeKind.Body || child.name == AstNodeKind.Then
                || child.name == AstNodeKind.Else
            ) {
                val stmts: List<AstXmlNode> = xmlChildren(child, AstNodeKind.Stmt)
                if (stmts.size() > 0) {
                    kids.append(
                        exprReplaceRole(
                            child, AstNodeKind.Stmt,
                            this.listOf(*stmts, nested)
                        )
                    )
                } else {
                    kids.append(this.rewrite(child, nested))
                }
            } else {
                kids.append(this.rewrite(child, nested))
            }
        }
        var out: AstXmlNode = exprLike(node, kids)
        if (kind == AstNodeCategory.ExprName) {
            val original: Str = xmlAttr(node, AstNodeAttributeKind.Name)
            val mapped: Str = this.renamedTo(original)
            if (mapped != "") {
                out.attributes = simNameAttrs(node, mapped)
            } else if (this.seesFree) {
                this.used.insert(original, true)
            }
        }
        if (masked) {
            this.scopes.removeAt(this.scopes.size() - 1)
        }
        return out
    }
}

// The body with one name per declaration: the first declaration of a name keeps it, and
// every later one - in any scope of the body - is renamed with its uses. A declaration also
// gives way when the body met its name before it: as a parameter's (`reserved`), or as a use
// no declaration in scope answered - which is what the enclosing scopes bind, a file-level
// val or a function - because a local is visible only from its declaration onward
// (specs/declarations.md, "Hoisting"). The emitted C++ declares the locals at the top of the
// function, so this is where the two are told apart: by name, before any frame is keyed by it.
fun linRenameShadowed(body: *List<AstXmlNode>, reserved: *List<Str>): List<AstXmlNode> {
    var used: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (word in reserved) {
        used.insert(word, true)
    }
    var renamer: SimRenamer = SimRenamer(List<SimRenameScope>(), used, true)
    return renamer.inList(*body)
}

// Whether a declaration is one the hoisting can move: it must be writable bare, which needs
// its whole type - `auto x;` is not a declaration, and the inference leaves some slots
// partly unknown (`*?`). A machine's `..T` is spellable once the call that created it named
// the class (`semMachineType`); an anonymous one keeps its block.
fun linIsSpellableType(typeNode: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(typeNode)
    when (kind) {
        AstNodeCategory.TypeNamed, AstNodeCategory.TypeGeneric -> {
            return xmlAttr(typeNode, AstNodeAttributeKind.Name) != ""
        }

        AstNodeCategory.TypeIntLit -> {
            return true
        }

        AstNodeCategory.TypeYield -> {
            if (xmlAttr(typeNode, AstNodeAttributeKind.Name) == "") {
                return false
            }
            val args: List<AstXmlNode> = xmlChildren(typeNode, AstNodeKind.TypeArg)
            for (arg in args) {
                if (!linIsSpellableType(arg)) {
                    return false
                }
            }
            return true
        }

        AstNodeCategory.TypeReference, AstNodeCategory.TypePointer -> {
            return linIsSpellableType(xmlChildPtr(typeNode, AstNodeKind.Inner))
        }

        AstNodeCategory.TypeFunction -> {
            if (!linIsSpellableType(xmlChildPtr(typeNode, AstNodeKind.ReturnType))) {
                return false
            }
            val params: List<AstXmlNode> = xmlChildren(typeNode, AstNodeKind.ParamType)
            for (param in params) {
                if (!linIsSpellableType(param)) {
                    return false
                }
            }
            return true
        }
    }
    return false
}

fun linIsHoistable(stmt: *AstXmlNode): Bool {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return false
    }
    // A constructed declaration (`var x = T(a)`) stays with its initializer: the backend routes
    // it through `T.initByValue` rather than hoisting the initializer into an assignment.
    if (xmlAttr(stmt, AstNodeAttributeKind.InitByValue) == "true") {
        return false
    }
    return linIsSpellableType(xmlChildPtr(stmt, AstNodeKind.Type))
}

// One list rewritten: every declaration becomes an assignment (when it had an initializer)
// and is collected in `decls` for the top of the body. Blocks keep their place; a lambda is
// a body of its own, so the walk does not enter one. A declaration already at the top is not
// collected - it is where the hoisting puts one.
fun linHoistInList(stmts: *List<AstXmlNode>, decls: *List<AstXmlNode>, atTop: Bool): List<AstXmlNode> {
    var out: List<AstXmlNode> = List<AstXmlNode>()
    for (*stmt in stmts) {
        if (linIsHoistable(stmt)) {
            val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
            val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
            if (!xmlIsEmpty(init)) {
                var assignment: AstXmlNode = linStmt(AstNodeCategory.StmtAssign, xmlLine(stmt), xmlColumn(stmt))
                assignment.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Op, "="))
                xmlAddChild(assignment, linName(AstNodeKind.Target, name, xmlLine(stmt), xmlColumn(stmt)))
                xmlAddChild(assignment, linRole(init, AstNodeKind.Value))
                out.append(assignment)

                val none: List<AstXmlNode> = List<AstXmlNode>()
                decls.append(exprReplaceRole(stmt, AstNodeKind.Init, none))
            } else if (!atTop) {
                // Nothing is left where it stood: a default construction is an
                // initialization too, so a jump may not skip it.
                val none: List<AstXmlNode> = List<AstXmlNode>()
                decls.append(exprReplaceRole(stmt, AstNodeKind.Init, none))
            } else {
                out.append(stmt)
            }
        } else if (linIsBlock(stmt)) {
            val inner: List<AstXmlNode> = linHoistInList(linBlockStmts(stmt), decls, false)
            val bodyNode: AstXmlNode = exprLike(xmlChildPtr(stmt, AstNodeKind.Body), inner)
            out.append(exprReplaceRole(stmt, AstNodeKind.Body, linOne(bodyNode)))
        } else {
            out.append(stmt)
        }
    }
    return out
}

fun linHoistSlots(body: *List<AstXmlNode>): LinLowered {
    var decls: List<AstXmlNode> = List<AstXmlNode>()
    val rewritten: List<AstXmlNode> = linHoistInList(body, decls, true)
    if (decls.size() == 0) {
        return LinLowered(rewritten, false)
    }
    var hoisted: List<AstXmlNode> = List<AstXmlNode>()
    for (decl in decls) {
        hoisted.append(decl)
    }
    for (stmt in rewritten) {
        hoisted.append(stmt)
    }
    return LinLowered(hoisted, true)
}

// The `for` template's element binding folds into its slot (impl_specs/linear-form-plan.md,
// step 6). The desugar declares the slot the machine's step fills (`var _sm_item<n>`) beside
// the loop and binds the loop variable to it first thing in the loop body (`val x =
// _sm_item<n>`): a copy, made once per element. By now the checker and the type pass have
// scoped and typed `x` on the template as written, and every declaration has a name of its
// own (`linRenameShadowed`), so the slot can simply *be* `x`: it takes the loop variable's
// name where it is declared, the step fills it under that name, and the binding is gone -
// one declaration and no copy for the hoisting that follows. A binding with any other
// initializer is not the template's machine form and stays (`semaForElementSlot`).
//
// A statement list is walked with its blocks: a block's binding names a slot *this* list
// declares, since the template's loop and its slot are siblings; the block's own statements
// are then walked the same way, for the loops nested in it. A lambda is a body of its own.
// Everything is edited in place, through the tree's own nodes.
fun linMergeForElements(stmts: *List<AstXmlNode>): Unit {
    for (*stmt in stmts) {
        linMergeElementBlock(stmt, AstNodeKind.Body, stmts, * xmlMissingNode)
        linMergeElementBlock(stmt, AstNodeKind.Then, stmts, * xmlMissingNode)
        linMergeElementBlock(stmt, AstNodeKind.Else, stmts, * xmlMissingNode)
    }
}

// The statements of a nested block, the block's node as the list a slot is declared in.
fun linMergeElementsIn(container: *AstXmlNode): Unit {
    for (*stmt in container.Children) {
        linMergeElementBlock(stmt, AstNodeKind.Body, null, container)
        linMergeElementBlock(stmt, AstNodeKind.Then, null, container)
        linMergeElementBlock(stmt, AstNodeKind.Else, null, container)
    }
}

// One block of the statement `stmt` - the role names it - merged for a binding to a slot of
// `top` (a function body's own list) or of `nested` (a block's node); the other is empty.
// The step that fills the slot is a statement of that same list (the linear form has no
// `while`: the loop is a label, the step, a jump and the body's block), so the slot's new
// name is carried to every statement of the list, not to the block's own statement only.
fun linMergeElementBlock(
    stmt: *AstXmlNode, role: AstNodeKind, top: *List<AstXmlNode>, nested: *AstXmlNode
): Unit {
    val block: *AstXmlNode = xmlChildPtr(stmt, role)
    if (xmlIsEmpty(block)) {
        return
    }
    val itemName: Str = linElementBindingSlot(block)
    if (itemName != "") {
        var slotDecl: *AstXmlNode = * xmlMissingNode
        if (top != null) {
            slotDecl = linForSlotDeclTop(top, itemName)
        } else {
            slotDecl = linForSlotDeclIn(nested, itemName)
        }
        if (!xmlIsEmpty(slotDecl)) {
            val loopName: Str = linFoldElementBinding(block, itemName)
            if (loopName != "") {
                semaRenameNode(slotDecl, loopName)
                if (top != null) {
                    for (*sibling in top) {
                        semaRenameAll(sibling, itemName, loopName)
                    }
                } else {
                    for (*sibling in nested.Children) {
                        semaRenameAll(sibling, itemName, loopName)
                    }
                }
            }
        }
    }
    linMergeElementsIn(block)
}

// The slot a block's leading statements bind the loop variable to, among the first three
// (the binding is first, or second when the indexed form's counter bump precedes it); empty
// when there is none in its machine form.
fun linElementBindingSlot(block: *AstXmlNode): Str {
    var seen: Int = 0
    for (*child in block.Children) {
        if (child.name == AstNodeKind.Stmt) {
            if (seen >= 3) {
                return ""
            }
            val itemName: Str = semaForElementSlot(child)
            if (itemName != "") {
                return itemName
            }
            seen++
        }
    }
    return ""
}

// `var _sm_item<n>`: the template's slot, declared with no initializer of its own.
fun linIsForSlotDecl(stmt: *AstXmlNode, itemName: Str): Bool {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return false
    }
    if (xmlAttr(stmt, AstNodeAttributeKind.Name) != itemName) {
        return false
    }
    return xmlIsEmpty(xmlChildPtr(stmt, AstNodeKind.Init))
}

fun linForSlotDeclTop(stmts: *List<AstXmlNode>, itemName: Str): *AstXmlNode {
    for (*stmt in stmts) {
        if (linIsForSlotDecl(stmt, itemName)) {
            return stmt
        }
    }
    return * xmlMissingNode
}

fun linForSlotDeclIn(container: *AstXmlNode, itemName: Str): *AstXmlNode {
    for (*stmt in container.Children) {
        if (linIsForSlotDecl(stmt, itemName)) {
            return stmt
        }
    }
    return * xmlMissingNode
}

// The binding leaves the block; the loop variable's name is the answer, empty when the block
// holds no such binding after all.
fun linFoldElementBinding(block: *AstXmlNode, itemName: Str): Str {
    var loopName: Str = ""
    var seen: Int = 0
    var removed: Bool = false
    var kept: List<AstXmlNode> = List<AstXmlNode>()
    for (*child in block.Children) {
        if (!removed && seen < 3 && semaForElementSlot(child) == itemName) {
            loopName = xmlAttr(child, AstNodeAttributeKind.Name)
            removed = true
            continue
        }
        if (child.name == AstNodeKind.Stmt) {
            seen++
        }
        kept.append(child)
    }
    if (removed) {
        block.Children = kept.toArray()
    }
    return loopName
}

// The second half of the pipeline for one body, run once `semInferTypes` has spelled the
// declarations: shadowing resolved, the `for` bindings folded into their slots, declarations
// hoisted to the top (which lets the folding fold the blocks they forced), then the peephole
// again. The loop is `linLowerForEmission`'s shape with hoisting in place of the rewriting
// stages. `reserved` is what the emitter has already declared in the body's scope (its
// parameters, `self`); `signature` is the body's emitted identity, the key its use-def cache
// box lives under (`UseDefs.kt`).
fun linFinishForEmission(body: *List<AstXmlNode>, reserved: *List<Str>, signature: *Str): List<AstXmlNode> {
    diagStageStart()
    val finished: List<AstXmlNode> = linFinishForEmissionInner(body, reserved, signature)
    diagStageEnd(CompileStage.Finish)
    return finished
}

// The finishing's loop, over every body (`--diagnostics time`, `linFinishReport`): its
// rounds, the most one body took, and each stage's runs and the runs that changed something.
// The order is the loop's: the hoisting, the peephole, the flattening, the optimizer.
var linFinishBodies: Int = 0
var linFinishRounds: Int = 0
var linFinishMostRounds: Int = 0
var linFinishRuns: List<Int> = linFinishCounters()
var linFinishMoved: List<Int> = linFinishCounters()

// Each stage's time, read only under the topic: a clock call per stage per round otherwise.
var linFinishMicros: List<Int64> = linFinishClocks()

fun linFinishCounters(): List<Int> {
    return listOf<Int>(0, 0, 0, 0)
}

fun linFinishClocks(): List<Int64> {
    val zero: Int64 = 0
    var clocks: List<Int64> = List<Int64>()
    clocks.append(zero)
    clocks.append(zero)
    clocks.append(zero)
    clocks.append(zero)
    return clocks
}

// One stage's run, banked: a run, a run that changed something, and its time under the topic.
fun linFinishStage(at: Int, changed: Bool, timed: Bool, mark: Int64): Unit {
    linFinishRuns[at] = linFinishRuns[at] + 1
    if (changed) {
        linFinishMoved[at] = linFinishMoved[at] + 1
    }
    if (timed) {
        linFinishMicros[at] = linFinishMicros[at] + (nowMicros() - mark)
    }
}

fun linFinishReport(): Str {
    val roundsText: Str = linFinishRounds.toString()
    val bodiesText: Str = linFinishBodies.toString()
    val mostText: Str = linFinishMostRounds.toString()
    val hoistRunsText: Str = linFinishRuns[0].toString()
    val hoistMovedText: Str = linFinishMoved[0].toString()
    val hoistMsText: Str = (linFinishMicros[0] / 1000).toString()
    val peepholeRunsText: Str = linFinishRuns[1].toString()
    val peepholeMovedText: Str = linFinishMoved[1].toString()
    val peepholeMsText: Str = (linFinishMicros[1] / 1000).toString()
    val flattenRunsText: Str = linFinishRuns[2].toString()
    val flattenMovedText: Str = linFinishMoved[2].toString()
    val flattenMsText: Str = (linFinishMicros[2] / 1000).toString()
    val optimizeRunsText: Str = linFinishRuns[3].toString()
    val optimizeMovedText: Str = linFinishMoved[3].toString()
    val optimizeMsText: Str = (linFinishMicros[3] / 1000).toString()
    return `the finishing's loop: @roundsText rounds over @bodiesText bodies, the most @mostText | runs, and the runs that changed something: hoisting @hoistRunsText/@hoistMovedText, peephole @peepholeRunsText/@peepholeMovedText, flattening @flattenRunsText/@flattenMovedText, optimizer @optimizeRunsText/@optimizeMovedText | the stages in ms: hoisting=@hoistMsText, peephole=@peepholeMsText, flattening=@flattenMsText, optimizer=@optimizeMsText`
}

fun linFinishForEmissionInner(body: *List<AstXmlNode>, reserved: *List<Str>, signature: *Str): List<AstXmlNode> {
    var current: List<AstXmlNode> = linRenameShadowed(body, reserved)
    linMergeForElements(*current)
    val useDefs: &LinUseDefs = linUseDefsFor(signature)
    val timed: Bool = diagOn("time")
    // Hoisting runs once: it moves declarations to the top, and nothing after it makes one.
    // Its own change does not keep the loop alive (every stage below runs at least once).
    var mark: Int64 = 0
    if (timed) {
        mark = nowMicros()
    }
    val hoisted: LinLowered = linHoistSlots(current)
    current = hoisted.body
    linFinishStage(0, hoisted.changed, timed, mark)
    // Each remaining stage runs on the first round, then only when another stage moved since
    // it last ran or its own guard stopped it before it settled.
    var peepholePending: Bool = true
    var flattenPending: Bool = true
    var optimizePending: Bool = true
    var guard: Int = 0
    var rounds: Int = 0
    while ((peepholePending || flattenPending || optimizePending) && guard < 256) {
        guard++
        rounds++
        if (peepholePending) {
            if (timed) {
                mark = nowMicros()
            }
            val simplified: LinSimplified = linSimplifyBody(current)
            current = simplified.body
            val moved: Bool = simplified.progress != LinProgress.Unchanged
            linFinishStage(1, moved, timed, mark)
            peepholePending = simplified.progress == LinProgress.Bounded
            if (moved) {
                flattenPending = true
                optimizePending = true
            }
        }
        if (flattenPending) {
            if (timed) {
                mark = nowMicros()
            }
            val folded: LinLowered = linFlattenBlocks(current)
            current = folded.body
            linFinishStage(2, folded.changed, timed, mark)
            flattenPending = false
            if (folded.changed) {
                peepholePending = true
                optimizePending = true
            }
        }
        if (optimizePending) {
            if (timed) {
                mark = nowMicros()
            }
            // The linear form's own passes (src/optimizations) rewrite the body in place and
            // answer whether it stayed unchanged, settled, or hit its guard, plus which facts
            // moved: the peephole and the flattening re-run only when what they read moved.
            val optimized: LinOptResult = linOptimizeBody(*current, useDefs)
            val moved: Bool = optimized.progress != LinProgress.Unchanged
            linFinishStage(3, moved, timed, mark)
            optimizePending = optimized.progress == LinProgress.Bounded
            if ((optimized.written & linOptPeepholeReads()) != 0) {
                peepholePending = true
            }
            if ((optimized.written & linOptFlattenReads()) != 0) {
                flattenPending = true
            }
        }
    }
    linFinishBodies++
    linFinishRounds = linFinishRounds + rounds
    if (rounds > linFinishMostRounds) {
        linFinishMostRounds = rounds
    }
    return current
}

fun linSimplifyBody(body: *List<AstXmlNode>): LinSimplified {
    var simplifier: LinSimplifier = LinSimplifier(false)
    return simplifier.run(body)
}

// Folds nested blocks into their parent sequence.
fun linFlattenBlocks(body: *List<AstXmlNode>): LinLowered {
    var flattener: LinSimplifier = LinSimplifier(false)
    val flattened: List<AstXmlNode> = flattener.flattenPass(body)
    return LinLowered(flattened, flattener.changed)
}
