// Yield.kt
//
// What the task's rewrite still uses of the yield's (`Task.kt`): the statement builders, the
// walks that decide which slots of a statement body live across a suspension (`yldHeldSlots`,
// `yldLiveSlots` and the readers they share), the binder of the literals a call takes by
// address (`YldBinder`), and `linHasYield`. The yield machine itself is lowered from the
// syntax to the ops now (`LinearFormMachine.kt`, `MachineIl.kt`; `impl_specs/yield.md`), and
// this file goes when the task is too (`impl_specs/linear-form-next-session.md`, step 3).

package linear
import compiler

import common
import sema

fun yldExpr(kind: AstNodeCategory): AstXmlNode {
    return AstXmlNode(AstNodeKind.Expr, kind, List<AstNodeAttribute>(), Array<AstXmlNode>())
}

fun yldStmt(kind: AstNodeCategory): AstXmlNode {
    return linStmt(kind, 0, 0)
}

fun yldIntLiteral(value: Int): AstXmlNode {
    var node: AstXmlNode = yldExpr(AstNodeCategory.ExprIntLit)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Text, value.toString()))
    return node
}

// The statement with its children replaced, keeping its own kind, attributes and source
// position.
fun yldWithChildren(like: *AstXmlNode, children: *List<AstXmlNode>): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(like.name, like.kind, like.attributes, Array<AstXmlNode>())
    for (childNode in children) {
        var child: AstXmlNode = copy(childNode)
        xmlAddChild(node, child)
    }
    return node
}

fun yldNamedType(name: Str): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypeNamed,
        List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    return node
}

// `this.<field>`: the machine's own value, read or written.
fun yldThisMember(field: Str): AstXmlNode {
    var base: AstXmlNode = linName(AstNodeKind.Receiver, "this", 0, 0)
    return yldMember(base, field)
}

fun yldMember(base: AstXmlNode, field: Str): AstXmlNode {
    var node: AstXmlNode = yldExpr(AstNodeCategory.ExprMember)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, field))
    var receiver: AstXmlNode = base
    receiver.name = AstNodeKind.Receiver
    xmlAddChild(node, receiver)
    return node
}

fun yldBinary(op: Str, lhs: AstXmlNode, rhs: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = yldExpr(AstNodeCategory.ExprBinary)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Op, op))
    var left: AstXmlNode = lhs
    left.name = AstNodeKind.Lhs
    xmlAddChild(node, left)
    var right: AstXmlNode = rhs
    right.name = AstNodeKind.Rhs
    xmlAddChild(node, right)
    return node
}

fun yldDeref(inner: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = yldExpr(AstNodeCategory.ExprDeref)
    var operand: AstXmlNode = inner
    operand.name = AstNodeKind.Operand
    xmlAddChild(node, operand)
    return node
}

fun yldCall(callee: AstXmlNode, args: *List<AstXmlNode>): AstXmlNode {
    var node: AstXmlNode = yldExpr(AstNodeCategory.ExprCall)
    var target: AstXmlNode = callee
    target.name = AstNodeKind.Callee
    xmlAddChild(node, target)
    for (argNode in args) {
        var arg: AstXmlNode = copy(argNode)
        arg.name = AstNodeKind.Arg
        xmlAddChild(node, arg)
    }
    return node
}

fun yldAssign(target: AstXmlNode, value: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = yldStmt(AstNodeCategory.StmtAssign)
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Op, "="))
    var targetNode: AstXmlNode = target
    targetNode.name = AstNodeKind.Target
    xmlAddChild(node, targetNode)
    var valueNode: AstXmlNode = value
    valueNode.name = AstNodeKind.Value
    xmlAddChild(node, valueNode)
    return node
}

fun yldExprStmt(expr: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = yldStmt(AstNodeCategory.StmtExprStmt)
    var exprNode: AstXmlNode = expr
    exprNode.name = AstNodeKind.Expr
    xmlAddChild(node, exprNode)
    return node
}

// The name a place is rooted at - `x`, `x.y`, `x[i]`, `(*x).y` - or "" when the expression is
// not a place (`f(x)`, `a + b`, a literal).
fun yldRootName(e: *AstXmlNode): Str {
    var node: *AstXmlNode = e
    var guard: Int = 0
    while (guard < 64) {
        guard++
        val kind: AstNodeCategory = xmlKind(node)
        when (kind) {
            AstNodeCategory.ExprName -> {
                return xmlAttr(node, AstNodeAttributeKind.Name)
            }

            AstNodeCategory.ExprMember, AstNodeCategory.ExprIndex -> {
                node = xmlChildPtr(node, AstNodeKind.Receiver)
            }

            AstNodeCategory.ExprDeref -> {
                node = xmlChildPtr(node, AstNodeKind.Operand)
            }

            else -> {
                return ""
            }
        }
    }
    return ""
}

// The lowering's slots (`_sm_expr<n>`) whose address `e` hands to a call: the receiver of a
// member call, and an argument that is a name or `&name` - the two spellings that reach a `*T`
// parameter - or that `&` boxes. A lambda is not entered: its captures are fields already.
// This asks nothing about what the callee does with the address, so it keeps a little more
// than is strictly needed (the `Int` count `slice` takes by value) and never less.
fun yldAddressedSlots(e: *AstXmlNode, out: *List<Str>): Unit {
    if (xmlIsEmpty(e)) {
        return
    }
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprLambda -> {
            return
        }

        AstNodeCategory.ExprRef -> {
            yldNoteSlot(yldRootName(xmlChildPtr(e, AstNodeKind.Operand)), out)
        }

        AstNodeCategory.ExprCall -> {
            val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
            if (xmlKind(callee) == AstNodeCategory.ExprMember) {
                yldNoteSlot(yldRootName(xmlChildPtr(callee, AstNodeKind.Receiver)), out)
            }
            for (*arg in xmlChildren(e, AstNodeKind.Arg)) {
                val argKind: AstNodeCategory = xmlKind(arg)
                if (argKind == AstNodeCategory.ExprName || argKind == AstNodeCategory.ExprRef) {
                    yldNoteSlot(yldRootName(arg), out)
                }
            }
        }
    }
    for (*child in e.Children) {
        yldAddressedSlots(child, out)
    }
}

// `name` joins `out` when it is a slot not already there.
fun yldNoteSlot(name: Str, out: *List<Str>): Unit {
    if (!linIsSlotName(name)) {
        return
    }
    for (known in out) {
        if (known == name) {
            return
        }
    }
    out.append(name)
}

// Whether `names` has `name`.
fun yldHasName(names: List<Str>, name: Str): Bool {
    for (known in names) {
        if (known == name) {
            return true
        }
    }
    return false
}

// One definition of a name: what its declaration was initialized with, or what an assignment
// to it (or to a part of it) stored. `target` is the place's root name.
data class YldDefinition(
    var target: Str,

    var value: AstXmlNode
)

// The field the rewrite fills itself: a `yield`'s value goes to the machine's `current`, a
// store made after this walk - so the walk reads it as the definition of one more field. Not
// a name a source can declare (no identifier has a space in it), so no declaration answers for
// it. A task's return value is not one: it goes to the task's result field, and the caller
// takes it and releases the task - a view of the task's own storage has died by then, whatever
// it was kept in, which is the borrow rule and not a slot question.
fun yldStoredName(): Str {
    return "the stored value"
}

// Every definition in the body, statements in order and blocks unfolded. The depth guard is
// the task lowering's (`TskMachinery.collectLocals`): a body nested past it is a cycle.
fun yldDefinitions(stmts: *List<AstXmlNode>, out: *List<YldDefinition>, depth: Int): Unit {
    if (depth > 128) {
        return
    }
    for (*stmt in stmts) {
        val kind: AstNodeCategory = xmlKind(stmt)
        when (kind) {
            AstNodeCategory.StmtVarDecl -> {
                val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
                if (!xmlIsEmpty(init)) {
                    out.append(
                        YldDefinition(xmlAttr(stmt, AstNodeAttributeKind.Name), xmlChild(stmt, AstNodeKind.Init))
                    )
                }
            }

            AstNodeCategory.StmtAssign -> {
                val target: Str = yldRootName(xmlChildPtr(stmt, AstNodeKind.Target))
                if (target != "") {
                    out.append(YldDefinition(target, xmlChild(stmt, AstNodeKind.Value)))
                }
            }

            AstNodeCategory.StmtYield -> {
                if (!xmlIsEmpty(xmlChildPtr(stmt, AstNodeKind.Value))) {
                    out.append(YldDefinition(yldStoredName(), xmlChild(stmt, AstNodeKind.Value)))
                }
            }

            else -> {
                yldDefinitions(yldContainerStmts(stmt, AstNodeKind.Body), out, depth + 1)
            }
        }
    }
}

// Every declared type in the body by name - the lowering's slots included, since the type pass
// typed their declarations.
fun yldDeclaredTypes(stmts: *List<AstXmlNode>, out: *Dictionary<Str, AstXmlNode>, depth: Int): Unit {
    if (depth > 128) {
        return
    }
    for (*stmt in stmts) {
        if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
            val declared: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Type)
            if (!xmlIsEmpty(declared)) {
                out.insert(xmlAttr(stmt, AstNodeAttributeKind.Name), xmlChild(stmt, AstNodeKind.Type))
            }
        }
        yldDeclaredTypes(yldContainerStmts(stmt, AstNodeKind.Body), out, depth + 1)
    }
}

// `name` joins `out` when it is not already there.
fun yldAddName(names: *List<Str>, name: Str): Unit {
    for (known in names) {
        if (known == name) {
            return
        }
    }
    names.append(name)
}

fun yldSameNames(a: List<Str>, b: List<Str>): Bool {
    if (a.size() != b.size()) {
        return false
    }
    for (name in a) {
        if (!yldHasName(b, name)) {
            return false
        }
    }
    return true
}

// Every statement of a body in one sequence, blocks unfolded: the list the liveness reads.
fun yldFlattenStmts(stmts: *List<AstXmlNode>, out: *List<AstXmlNode>, depth: Int): Unit {
    if (depth > 128) {
        return
    }
    for (*stmt in stmts) {
        if (xmlKind(stmt) == AstNodeCategory.StmtBlock) {
            yldFlattenStmts(yldContainerStmts(stmt, AstNodeKind.Body), out, depth + 1)
        } else {
            out.append(stmt)
        }
    }
}

// The slot a statement writes *as a whole*, which is what makes its earlier values dead: a
// declaration with an initializer, or an assignment to the bare name - a compound one
// included (`x += e`, `i++`: the parser's one statement for both), which reads the slot as
// well (`yldReadSlots`). A write into a part of it (`x.f = e`, `x[i] = e`) leaves the rest
// standing, so it reads the slot instead - as does `&x` handed to a callee that fills it,
// which is the safe side to be wrong on: a write taken for a read keeps a slot a field, and
// the reverse loses a value.
fun yldWholeWrite(stmt: *AstXmlNode): Str {
    val kind: AstNodeCategory = xmlKind(stmt)
    when (kind) {
        AstNodeCategory.StmtVarDecl -> {
            if (!xmlIsEmpty(xmlChildPtr(stmt, AstNodeKind.Init))) {
                return xmlAttr(stmt, AstNodeAttributeKind.Name)
            }
            return ""
        }

        AstNodeCategory.StmtAssign -> {
            val target: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Target)
            if (xmlKind(target) == AstNodeCategory.ExprName) {
                return xmlAttr(target, AstNodeAttributeKind.Name)
            }
            return ""
        }
    }
    return ""
}

// Every slot an expression reads, a lambda's body aside (its frame is its own).
fun yldExprReads(e: *AstXmlNode, out: *List<Str>): Unit {
    if (xmlIsEmpty(e) || xmlKind(e) == AstNodeCategory.ExprLambda) {
        return
    }
    if (xmlKind(e) == AstNodeCategory.ExprName) {
        yldNoteSlot(xmlAttr(e, AstNodeAttributeKind.Name), out)
    }
    for (*child in e.Children) {
        yldExprReads(child, out)
    }
}

// Every slot a statement reads.
fun yldReadSlots(stmt: *AstXmlNode, out: *List<Str>): Unit {
    val kind: AstNodeCategory = xmlKind(stmt)
    when (kind) {
        AstNodeCategory.StmtVarDecl -> {
            yldExprReads(xmlChildPtr(stmt, AstNodeKind.Init), out)
        }

        AstNodeCategory.StmtAssign -> {
            yldExprReads(xmlChildPtr(stmt, AstNodeKind.Value), out)
            // A write into a part of the target reads it - and so does a compound assignment
            // (`x += e`, `i++`), whose read of the target is its own. The predicate is the
            // extraction's (`isCompoundAssignOp`): the lowering writes an assignment with no
            // `Op` at all, and that one is plain.
            if (yldWholeWrite(stmt) == "" || isCompoundAssignOp(xmlAttr(stmt, AstNodeAttributeKind.Op))) {
                yldExprReads(xmlChildPtr(stmt, AstNodeKind.Target), out)
            }
        }

        AstNodeCategory.StmtIfTrue, AstNodeCategory.StmtIfFalse -> {
            yldExprReads(xmlChildPtr(stmt, AstNodeKind.Cond), out)
        }

        AstNodeCategory.StmtReturn, AstNodeCategory.StmtYield -> {
            yldExprReads(xmlChildPtr(stmt, AstNodeKind.Value), out)
        }

        AstNodeCategory.StmtExprStmt -> {
            yldExprReads(xmlChildPtr(stmt, AstNodeKind.Expr), out)
        }
    }
}

// Whether a statement suspends: a `yield`, or - when `asyncNames` is the coloring's table - a
// call to a function that does. The rewrite returns from each, and re-enters after it.
fun yldSuspends(stmt: *AstXmlNode, asyncNames: *Dictionary<Str, AstXmlNode>): Bool {
    val kind: AstNodeCategory = xmlKind(stmt)
    when (kind) {
        AstNodeCategory.StmtYield -> {
            return true
        }

        AstNodeCategory.StmtVarDecl -> {
            return tskIsSuspension(xmlChildPtr(stmt, AstNodeKind.Init), asyncNames)
        }

        AstNodeCategory.StmtAssign -> {
            return tskIsSuspension(xmlChildPtr(stmt, AstNodeKind.Value), asyncNames)
        }

        AstNodeCategory.StmtExprStmt -> {
            return tskIsSuspension(xmlChildPtr(stmt, AstNodeKind.Expr), asyncNames)
        }

        AstNodeCategory.StmtReturn -> {
            return tskIsSuspension(xmlChildPtr(stmt, AstNodeKind.Value), asyncNames)
        }
    }
    return false
}

// Where control can go from the statement at `at`: the label a jump names, the statement after
// it, both for a conditional jump - and nothing from one that returns or suspends.
fun yldSuccessors(
    stmts: *List<AstXmlNode>, at: Int, labels: *Dictionary<Str, Int>,
    asyncNames: *Dictionary<Str, AstXmlNode>, out: *List<Int>
): Unit {
    val stmt: *AstXmlNode = *stmts[at]
    val kind: AstNodeCategory = xmlKind(stmt)
    if (yldSuspends(stmt, asyncNames) || kind == AstNodeCategory.StmtReturn) {
        return
    }
    if (kind == AstNodeCategory.StmtGoto || kind == AstNodeCategory.StmtIfTrue
        || kind == AstNodeCategory.StmtIfFalse
    ) {
        val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
        if (labels.has(name)) {
            out.append(*labels.getPtr(name))
        }
        if (kind == AstNodeCategory.StmtGoto) {
            return
        }
    }
    if (at + 1 < stmts.size()) {
        out.append(at + 1)
    }
}

// The slots that are *live across a suspension*: written before it and read after the resume
// on some path, so the step that returns at the suspension is not the step that reads them
// (`yldHeldSlots` is the other reason a slot is a field). The rewrite re-enters at the
// statement after the suspending one, so a slot read before it is written on some path from
// there has to be in the instance. The for-walk of the syntax (the tree-level walk, before its
// rewrite moved to the form, `ForWalkRewrite.kt`) left exactly that in a body:
//
//     L1:;  _sm_expr1 = self->to;  ...  _sm_expr1 = i;  i++;  add = one();   <- suspends
//     LT1:; sum = sum + _sm_expr1 * add;                                   <- reads it
//
// `suspend fun total(n: Int)` with that loop answered 512 for 6.
//
// This is liveness over the statement list, the labels for the jumps: what each statement
// reads before it writes, on some path from it on, swept backwards until nothing changes.
fun yldLiveSlots(body: *List<AstXmlNode>, asyncNames: *Dictionary<Str, AstXmlNode>): List<Str> {
    var stmts: List<AstXmlNode> = List<AstXmlNode>()
    yldFlattenStmts(body, stmts, 0)
    val count: Int = stmts.size()
    var labels: Dictionary<Str, Int> = Dictionary<Str, Int>()
    var i: Int = 0
    while (i < count) {
        if (xmlKind(stmts[i]) == AstNodeCategory.StmtLabel) {
            labels.insert(xmlAttr(stmts[i], AstNodeAttributeKind.Name), i)
        }
        i++
    }
    var live: List<List<Str>> = List<List<Str>>(count)
    var changed: Bool = true
    // A sweep carries what it learns along every fall-through and forward jump, and across one
    // back edge, so the list settles within as many sweeps as it has back edges - fewer than
    // it has statements. One still changing past that is not a list this walk understands,
    // and it answers for every slot the body reads: too many fields, never a lost value.
    var guard: Int = 0
    while (changed && guard <= count + 1) {
        guard++
        changed = false
        i = count - 1
        while (i >= 0) {
            var next: List<Str> = List<Str>()
            var succs: List<Int> = List<Int>()
            yldSuccessors(stmts, i, labels, asyncNames, succs)
            for (at in succs) {
                for (name in live[at]) {
                    yldAddName(next, name)
                }
            }
            val write: Str = yldWholeWrite(stmts[i])
            var fresh: List<Str> = List<Str>()
            yldReadSlots(stmts[i], fresh)
            for (name in next) {
                if (name != write) {
                    yldAddName(fresh, name)
                }
            }
            if (!yldSameNames(fresh, live[i])) {
                live[i] = fresh
                changed = true
            }
            i--
        }
    }
    var out: List<Str> = List<Str>()
    if (changed) {
        i = 0
        while (i < count) {
            yldReadSlots(stmts[i], out)
            i++
        }
        return out
    }
    i = 0
    while (i < count) {
        if (yldSuspends(stmts[i], asyncNames) && i + 1 < count) {
            for (name in live[i + 1]) {
                yldAddName(out, name)
            }
        }
        i++
    }
    return out
}

// The slots a field holds the address of - one of the two reasons a slot is a field
// (`yldLiveSlots` has the other).
//
// Both rewrites (`Yield.kt`, `Task.kt`) make every declared local a field of the machine - it
// has to live in the instance, across the suspension - and leave the lowering's `_sm_expr<n>`
// slots as locals of the step, which holds while a slot is one statement's temporary, made
// again wherever it is read. A `for` is not that. Its iterator is a declared local, so a field,
// and it holds the *address* of what it iterates - `src.iterValues()` keeps the span that
// `spanOf(src)` left in a slot - and reads it on every resume, after the step that made the
// span has returned. `for (x in xs) { yield x }` stepped a dead stack slot, and answered the
// first element for every one of them. Nothing in the body's own code reads that span, which
// is why liveness alone cannot find it.
//
// So a slot is a field when a field holds its address - and, a span being itself made from the
// list it views, when a field holds the address of *its* ingredients, all the way down:
//
//     _sm_expr1 = List<Int>{10, 20, 30};     the list owns the storage       a field
//     _sm_expr2 = spanOf(_sm_expr1);         the span views it               a field
//     _sm_base3 = _sm_expr2.iterValues();    keeps `&_sm_expr2`
//     _sm_for4  = _sm_base3;                 a declared local: a field
//
// A copy (`_sm_for4 = _sm_base3`) holds what the value held, not the value's own address, so
// the copy's source is *followed* - its definitions are read as the copy's - and not kept.
// `fieldNames` are the names already decided to be fields; `retained` the expressions whose
// addressed slots a field will hold outright (a task's suspension calls: their arguments
// become the child's).
//
// One field the body never assigns: the rewrite fills it after this walk. A `yield`'s value
// goes to the machine's `current`, and what that value views has to be in the instance like
// any other held address. A span borrowed from a slot and yielded made `current` hold the
// address of a local of a step that had returned - `yield spanOf(listOf(i, i + 10))` crashed
// its consumer. That store is read as the definition of one more field (`yldStoredName`), a
// copy among them followed like any other.
fun yldHeldSlots(body: *List<AstXmlNode>, fieldNames: List<Str>, retained: *List<AstXmlNode>): List<Str> {
    var definitions: List<YldDefinition> = List<YldDefinition>()
    yldDefinitions(body, definitions, 0)
    var held: List<Str> = List<Str>()
    // Whose definitions have been read: the fields, the slots held, and the copies followed.
    var read: List<Str> = List<Str>()
    // The queue of names still to read; names join it as they are found.
    var pending: List<Str> = List<Str>()
    for (name in fieldNames) {
        pending.append(name)
    }
    pending.append(yldStoredName())
    for (*expr in retained) {
        var addressed: List<Str> = List<Str>()
        yldAddressedSlots(expr, addressed)
        for (slot in addressed) {
            if (!yldHasName(held, slot)) {
                held.append(slot)
            }
            pending.append(slot)
        }
    }
    var next: Int = 0
    while (next < pending.size()) {
        val name: Str = pending[next]
        next++
        if (yldHasName(read, name)) {
            continue
        }
        read.append(name)
        for (*definition in definitions) {
            if (definition.target != name) {
                continue
            }
            val value: *AstXmlNode = *definition.value
            val source: Str = yldRootName(value)
            if (source != "") {
                // A copy of it, or of a part of it (`f.g`, `a[i]`, `*p`): the source is
                // followed, not kept.
                pending.append(source)
                continue
            }
            var addressed: List<Str> = List<Str>()
            yldAddressedSlots(value, addressed)
            for (slot in addressed) {
                if (!yldHasName(held, slot)) {
                    held.append(slot)
                }
                pending.append(slot)
            }
        }
    }
    return held
}

// The statements under one container child (`Body`, `Then`, `Else`): the container holds
// them directly, named `Stmt` (the parser's `container`, the same shape `linBlockStmts`
// reads), so asking for the child by name would answer the container *node* itself.
fun yldContainerStmts(stmt: *AstXmlNode, role: AstNodeKind): List<AstXmlNode> {
    return xmlChildren(xmlChildPtr(stmt, role), AstNodeKind.Stmt)
}

// The local a literal is bound to (`yldBindAddressedLiterals`). A declared local and not a
// slot, so the lowering's own prefix (`linIsSlotName`) keeps its numbering.
fun yldBoundName(n: Int): Str {
    return "_sm_yld" + n.toString()
}

// The type a literal is declared with when it is bound: the frame's own table for a literal
// operand (`literalTypeText`). "" for a literal with no storage of its own (a null).
fun yldLiteralType(e: *AstXmlNode): Str {
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprIntLit -> {
            return "Int"
        }

        AstNodeCategory.ExprFloatLit -> {
            return "Float64"
        }

        AstNodeCategory.ExprStrLit -> {
            return "Str"
        }

        AstNodeCategory.ExprCharLit -> {
            return "Char"
        }

        AstNodeCategory.ExprBoolLit -> {
            return "Bool"
        }
    }
    return ""
}

// Whether a call may take its argument at `at` by address. The frame does that for one shape
// of argument, a literal bound to a pointer parameter (`convertArgument`: the literal is
// copied into a local of the step and its address is passed), and a parameter is spelled
// where the callee is declared: some declaration of the callee's name takes the position as
// a pointer, or nothing declares the name and nothing says it does not. It asks nothing
// about what the callee does with the address - the rule `yldAddressedSlots` follows, which
// keeps more than is needed and never less.
//
// `packs` says the call packs its trailing arguments into the callee's last parameter. When
// it does not - exactly that parameter's one argument, a list already (`spanOf(xs)`, the
// frame's own rule, `packStart`) - the argument is taken as the parameter spells it. What a
// call passes *beyond* that parameter it has packed, whatever `packs` says.
fun yldArgumentAddressed(facts: *SemFacts, callee: *AstXmlNode, at: Int, packs: Bool): Bool {
    if (facts == null) {
        return true
    }
    val named: *List<Int> = facts.functionsByName.getPtr(xmlAttr(callee, AstNodeAttributeKind.Name))
    if (named == null) {
        return true
    }
    val member: Bool = xmlKind(callee) == AstNodeCategory.ExprMember
    var found: Bool = false
    for (index in named) {
        val fact: *SemFnFact = *facts.functions[index]
        if (xmlIsEmpty(fact.decl)) {
            continue
        }
        val factMember: Bool = !xmlIsEmpty(fact.receiver) || (member && fact.isExtension)
        if (factMember != member) {
            continue
        }
        // The receiver of a `this:`-parameter extension is a plain call's first argument.
        var offset: Int = 0
        if (!member && fact.isExtension) {
            offset = semReceiverParams(fact.decl)
        }
        val params: List<AstXmlNode> = xmlChildren(fact.decl, AstNodeKind.Param)
        val position: Int = at + offset
        if (fact.packTarget && position >= params.size() - 1) {
            // What a pack takes is copied into a list of this body, by value.
            if (packs || position >= params.size()) {
                found = true
                continue
            }
        }
        if (position >= params.size()) {
            continue
        }
        found = true
        val paramType: AstXmlNode = semResolveTypeAlias(xmlChildPtr(params[position], AstNodeKind.Type), *facts.types)
        if (xmlKind(paramType) == AstNodeCategory.TypePointer) {
            return true
        }
    }
    return !found
}

// A literal a call takes by address has storage of the step, made after these rewrites by the
// IL's frame (`_sm_base<n>`, `LinearFormFrame.kt`), and nothing the walks read can name. A
// view made from it and held in a field - yielded, or live across a suspension - read a frame
// that was gone (`impl_specs/yield.md`, "The slots that become fields"): `yield
// spanOfStr("wxyz")` printed whatever was in the frame for `wxyz`, through a declared local
// of the view the same, and so did a `suspend fun` that held the view across a suspension.
//
// What the pages told the programmer to do by hand (`val t: Str = "wxyz"` first) is a binding
// the rewrite can make itself: the literal is bound to a declared local ahead of the statement
// it stands in, and a declared local is a field by the rule that already exists
// (`collectLocals`). The literal is bound wherever the statement is, not only where the value
// is stored: the store reads its value through copies (`yldHeldSlots` follows them), and a
// literal reached that way is as dead as one in the store itself.
//
// One statement list, rewritten in place. A binding goes ahead of the statement its literal
// stands in, and a block's list is walked the same way; a lambda is not entered (its frame is
// its own). `_sm_yld<n>`, numbered in the order they are met.
data class YldBinder(
    var facts: *SemFacts,

    var counter: Int
) {
    fun statements(stmts: *List<AstXmlNode>): Bool {
        var out: List<AstXmlNode> = List<AstXmlNode>()
        var changed: Bool = false
        for (*stmt in stmts) {
            var current: AstXmlNode = *stmt
            if (xmlKind(stmt) == AstNodeCategory.StmtBlock) {
                var inner: List<AstXmlNode> = yldContainerStmts(stmt, AstNodeKind.Body)
                if (this.statements(inner)) {
                    val bodyNode: AstXmlNode = exprLike(xmlChildPtr(stmt, AstNodeKind.Body), inner)
                    current = exprReplaceRole(stmt, AstNodeKind.Body, linOne(bodyNode))
                    changed = true
                }
            } else {
                var ahead: List<AstXmlNode> = List<AstXmlNode>()
                current = this.statement(stmt, ahead)
                for (*decl in ahead) {
                    out.append(decl)
                    changed = true
                }
            }
            out.append(current)
        }
        if (!changed) {
            return false
        }
        stmts.clear()
        for (*stmt in out) {
            stmts.append(stmt)
        }
        return true
    }

    // One statement with its expressions walked; the bindings of its literals join `ahead`.
    // The target of an assignment is a place and holds none.
    fun statement(stmt: *AstXmlNode, ahead: *List<AstXmlNode>): AstXmlNode {
        var kids: List<AstXmlNode> = List<AstXmlNode>()
        for (childNode in stmt.Children) {
            var child: AstXmlNode = childNode
            val role: AstNodeKind = childNode.name
            if (role == AstNodeKind.Init || role == AstNodeKind.Value
                || role == AstNodeKind.Expr || role == AstNodeKind.Cond
            ) {
                child = this.expr(childNode, stmt, ahead)
            }
            child.name = role
            kids.append(child)
        }
        return yldWithChildren(stmt, kids)
    }

    // One expression tree, left to right. A literal a call takes by address gives way to the
    // name of its binding; everything else is rebuilt around its children.
    fun expr(node: *AstXmlNode, stmt: *AstXmlNode, ahead: *List<AstXmlNode>): AstXmlNode {
        if (xmlIsEmpty(node) || xmlKind(node) == AstNodeCategory.ExprLambda) {
            return *node
        }
        val call: Bool = xmlKind(node) == AstNodeCategory.ExprCall
        val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
        var at: Int = 0
        var kids: List<AstXmlNode> = List<AstXmlNode>()
        for (childNode in node.Children) {
            var child: AstXmlNode = childNode
            val role: AstNodeKind = childNode.name
            if (call && role == AstNodeKind.Arg) {
                // A literal is never a list, so a call with one at a pack position packs.
                if (yldLiteralType(childNode) != "" && yldArgumentAddressed(this.facts, callee, at, true)) {
                    child = this.bind(childNode, stmt, ahead)
                } else {
                    child = this.expr(childNode, stmt, ahead)
                }
                at++
            } else {
                child = this.expr(childNode, stmt, ahead)
            }
            child.name = role
            kids.append(child)
        }
        return yldWithChildren(node, kids)
    }

    // `_sm_yld<n>: <the literal's type> = <literal>`, at the literal's position (the
    // statement's where the lowering left none on it); the name stands where the literal did.
    fun bind(literal: *AstXmlNode, stmt: *AstXmlNode, ahead: *List<AstXmlNode>): AstXmlNode {
        this.counter++
        val name: Str = yldBoundName(this.counter)
        var line: Int = xmlLine(literal)
        if (line == 0) {
            line = xmlLine(stmt)
        }
        var column: Int = xmlColumn(literal)
        if (column == 0) {
            column = xmlColumn(stmt)
        }
        var decl: AstXmlNode = linStmt(AstNodeCategory.StmtVarDecl, line, column)
        decl.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
        decl.attributes.append(AstNodeAttribute(AstNodeAttributeKind.IsVar, "false"))
        var typeNode: AstXmlNode = yldNamedType(yldLiteralType(literal))
        typeNode.name = AstNodeKind.Type
        xmlAddChild(decl, typeNode)
        xmlAddChild(decl, linRole(literal, AstNodeKind.Init))
        ahead.append(decl)
        return linName(AstNodeKind.Arg, name, line, column)
    }
}

// The task's rewrite (`Task.kt`): a body about to become a task has its addressed literals
// bound first (`YldBinder`). The yield machine is lowered with each such literal a slot of its
// own, which the held rule keeps (`impl_specs/yield.md`, "The instance").
fun yldBindAddressedLiterals(body: *List<AstXmlNode>, facts: *SemFacts): Unit {
    var binder: YldBinder = YldBinder(facts, 0)
    binder.statements(body)
}

// A conditional jump statement: the task's dispatcher (`Task.kt`).
fun yldJumpWhen(cond: AstXmlNode, label: Str): AstXmlNode {
    return linCondJump(AstNodeCategory.StmtIfTrue, cond, label, 0, 0)
}

// The `branch` field's name, which a machine and a task share: the span binding reads a
// dispatcher's test off the field it reads (`SpanHoistIl.kt`).
fun yldBranchField(): Str {
    return "branch"
}

// Whether a body yields anywhere: a task's body that also yields is refused (`CgTask.kt`).
fun linHasYield(body: List<AstXmlNode>): Bool {
    for (*stmt in body) {
        if (xmlKind(stmt) == AstNodeCategory.StmtYield) {
            return true
        }
        if (linHasYield(yldContainerStmts(stmt, AstNodeKind.Body))) {
            return true
        }
        if (linHasYield(yldContainerStmts(stmt, AstNodeKind.Then))) {
            return true
        }
        if (linHasYield(yldContainerStmts(stmt, AstNodeKind.Else))) {
            return true
        }
    }
    return false
}
