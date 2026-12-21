// Yield.kt
//
// `yield` is a rewrite, not a semantic feature (impl_specs/yield.md): a yielding body
// becomes a state machine of `branch`/`this.<name>` fields, run on the linear body after
// the type pass. The dispatcher is a chain of `if (branch == n) goto LYn;` jumps; a yield
// stores and returns `Opt<T>.some(e)`, and a `return` closes the machine.

package linear
import compiler

import common
import sema

// One field of the machine: the values that live across a yield.
data class YldField(
    var name: Str,

    var typeNode: AstXmlNode
)

// One parameter of a machine method (`advance`'s `value: *T`).
data class YldParam(
    var name: Str,

    var typeNode: AstXmlNode
)

// One way of advancing the machine: `advance()`, which steps it and answers whether there
// was a value.
data class YldMethod(
    var name: Str,

    var params: List<YldParam>,
    var body: List<AstXmlNode>,
    var yieldCount: Int
)

data class Yielded(
    var fields: List<YldField>,

    var methods: List<YldMethod>,
    var error: Str
)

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

fun yldBoolLiteral(value: Bool): AstXmlNode {
    var node: AstXmlNode = yldExpr(AstNodeCategory.ExprBoolLit)
    var text: Str = "false"
    if (value) {
        text = "true"
    }
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Value, text))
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

// `Opt<T>.some(value)` / `Opt<T>.none()`: a static call on the RTL's optional, which the
// emitter spells (`Opt<Int>::some(...)`).
fun yldOptionalCall(elementType: AstXmlNode, method: Str, args: *List<AstXmlNode>): AstXmlNode {
    var base: AstXmlNode = yldExpr(AstNodeCategory.ExprGenericName)
    base.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Opt"))
    var typeArg: AstXmlNode = elementType
    typeArg.name = AstNodeKind.TypeArg
    xmlAddChild(base, typeArg)
    return yldCall(yldMember(base, method), args)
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

fun yldReturn(value: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = yldStmt(AstNodeCategory.StmtReturn)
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

// The name of the marker a `yield` lowers to before its machine mechanics replace it
// (`YldMachinery.method`).
fun yldSuspendPointName(): Str {
    return "sm_suspend_point"
}

// `sm_suspend_point(<branch>, <value>)` - a `yield` as a *named* suspend point. The branch
// travels as the marker's `Text`, the yielded value as its one argument. Keeping the point
// distinct from what it lowers to means the control flow around a suspension and the
// suspension itself are lowered separately: the store into `current`, the branch write, the
// `return true` and the resumption label live in one place, and a later pass can see where a
// body suspends before those points become gotos.
fun yldSuspendPoint(branch: Int, value: AstXmlNode): AstXmlNode {
    var callee: AstXmlNode = yldExpr(AstNodeCategory.ExprName)
    callee.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, yldSuspendPointName()))
    var args: List<AstXmlNode> = List<AstXmlNode>()
    args.append(value)
    var call: AstXmlNode = yldCall(callee, args)
    call.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Text, branch.toString()))
    return yldExprStmt(call)
}

// The statements under one container child (`Body`, `Then`, `Else`): the container holds
// them directly, named `Stmt` (the parser's `container`, the same shape `linBlockStmts`
// reads), so asking for the child by name would answer the container *node* itself.
fun yldContainerStmts(stmt: *AstXmlNode, role: AstNodeKind): List<AstXmlNode> {
    return xmlChildren(xmlChildPtr(stmt, role), AstNodeKind.Stmt)
}

// The closure class a machine body's lambda takes, stamped on the node before the rewrite:
// `<machineClass>_closure<n>`, numbered in the order the IL extractor will meet them
// (statements in order, expressions left to right). The stamp makes the class a *named
// type* while the body is still an AST - a machine field can hold the closure - and
// `lambdaOf` minting no symbol of its own keeps extraction and emission on one name.
// A lambda nested inside another is not stamped: its class is not a machine field, and
// `lambdaOf` names it after the closure that owns it. A generic machine's closure is a
// template over the machine's own parameters (`closure.templateParams`, threaded through
// `ilMachineMethod`), so every spelling of the class goes through the emitter's closure
// table, which carries the arguments.
data class YldStamper(
    var machineClass: Str,
    var counter: Int
) {

    fun stamp(node: *AstXmlNode): Str {
        val n: Int = this.counter + 1
        this.counter = n
        val mc: Str = this.machineClass
        val symbol: Str = mc + "_closure" + n.toString()
        var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
        for (*existing in node.attributes) {
            attrs.append(*existing)
        }
        attrs.append(AstNodeAttribute(AstNodeAttributeKind.SmClosure, symbol))
        node.attributes = attrs
        return symbol
    }

    // One statement list, rewritten in place: a declaration whose initializer *is* a lambda
    // is rebuilt with the class as its type (the field the machine makes of it), and a block
    // whose walk changed is rebuilt around its statements. Every expression is walked for
    // lambdas - a call argument's lambda is stamped too (its closure is constructed in the
    // advance body, so its class must be defined before the machine).
    fun statements(stmts: *List<AstXmlNode>): Unit {
        var out: List<AstXmlNode> = List<AstXmlNode>()
        var changed: Bool = false
        for (*stmt in stmts) {
            var current: AstXmlNode = *stmt
            val kind: AstNodeCategory = xmlKind(stmt)
            if (kind == AstNodeCategory.StmtVarDecl) {
                val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
                val declared: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Type)
                if (!xmlIsEmpty(init) && xmlKind(init) == AstNodeCategory.ExprLambda
                    && xmlIsEmpty(declared)
                ) {
                    val symbol: Str = this.stamp(init)
                    var kids: List<AstXmlNode> = stmt.Children.toList()
                    kids.append(ilNamedTypeNode(symbol))
                    current = exprLike(stmt, kids)
                    changed = true
                } else {
                    this.expr(init)
                }
            } else if (kind == AstNodeCategory.StmtBlock) {
                var inner: List<AstXmlNode> = yldContainerStmts(stmt, AstNodeKind.Body)
                var before: Int = this.counter
                this.statements(inner)
                if (this.counter != before) {
                    val bodyNode: AstXmlNode =
                        exprLike(xmlChildPtr(stmt, AstNodeKind.Body), inner)
                    current = exprReplaceRole(stmt, AstNodeKind.Body, linOne(bodyNode))
                    changed = true
                }
            } else {
                this.expr(xmlChildPtr(stmt, AstNodeKind.Target))
                this.expr(xmlChildPtr(stmt, AstNodeKind.Value))
                this.expr(xmlChildPtr(stmt, AstNodeKind.Init))
                this.expr(xmlChildPtr(stmt, AstNodeKind.Expr))
                this.expr(xmlChildPtr(stmt, AstNodeKind.Cond))
            }
            out.append(current)
        }
        if (!changed) {
            return
        }
        stmts.clear()
        for (*stmt in out) {
            stmts.append(stmt)
        }
    }

    // One expression tree, left to right, in the order the extractor meets the nodes. A
    // lambda is stamped and *not* entered: its own body's lambdas are the closure's own.
    fun expr(node: *AstXmlNode): Unit {
        if (xmlIsEmpty(node)) {
            return
        }
        if (xmlKind(node) == AstNodeCategory.ExprLambda) {
            this.stamp(node)
            return
        }
        for (*child in node.Children) {
            this.expr(child)
        }
    }
}

// The machine body with every lambda's class stamped (`YldStamper`), run between the type
// pass and the rewrite - the point where the class must exist as a name, because the rewrite
// is about to make the lambda's local a field of it.
fun yldStampClosures(body: *List<AstXmlNode>, machineClass: Str): Unit {
    var stamper: YldStamper = YldStamper(machineClass, 0)
    stamper.statements(body)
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

// Both rewrites (`Yield.kt`, `Task.kt`): a body about to become a machine or a task has its
// addressed literals bound first (`YldBinder`).
fun yldBindAddressedLiterals(body: *List<AstXmlNode>, facts: *SemFacts): Unit {
    var binder: YldBinder = YldBinder(facts, 0)
    binder.statements(body)
}

// Whether a statement is a suspend marker.
fun yldIsSuspendPoint(stmt: *AstXmlNode): Bool {
    if (xmlKind(stmt) != AstNodeCategory.StmtExprStmt) {
        return false
    }
    val expr: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Expr)
    if (xmlIsEmpty(expr) || xmlKind(expr) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(expr, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprName) {
        return false
    }
    return xmlAttr(callee, AstNodeAttributeKind.Name) == yldSuspendPointName()
}

// The marker's expansion: `current = value; branch = k; return true; LYk:;` - the one shape
// a suspend point lowers to (`impl_specs/yield.md`). The label *is* the resumption point.
// A suspend point inside a block (a local the hoisting could not move keeps its C++ scope)
// expands there: the `return` leaves the method from inside the scope, and the label the
// dispatcher jumps to is the one the block holds - legal C++, because the rewrite has made
// every user local a field, so the block declares only the lowering's bare slots.
fun yldExpandSuspend(stmt: AstXmlNode, out: *List<AstXmlNode>): Unit {
    if (yldIsSuspendPoint(stmt)) {
        val expr: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Expr)
        val branch: Int = xmlIntAttr(expr, AstNodeAttributeKind.Text, 0)
        var value: AstXmlNode = xmlChild(expr, AstNodeKind.Arg)
        out.append(yldAssign(yldThisMember(yldCurrentField()), value))
        out.append(yldAssign(yldThisMember(yldBranchField()), yldIntLiteral(branch)))
        out.append(yldReturn(yldBoolLiteral(true)))
        out.append(linLabel(yldLabel(branch), xmlLine(stmt), xmlColumn(stmt)))
        return
    }
    if (xmlKind(stmt) == AstNodeCategory.StmtBlock) {
        var inner: List<AstXmlNode> = List<AstXmlNode>()
        for (*child in yldContainerStmts(stmt, AstNodeKind.Body)) {
            yldExpandSuspend(child, inner)
        }
        out.append(linBlock(inner, xmlLine(stmt), xmlColumn(stmt)))
        return
    }
    out.append(stmt)
}

// Whether a receiver is a *handle*: a bare `this` is then already the value the caller
// passed, while a value receiver's `this` has to be read back out of the pointer the
// machine holds.
fun yldIsHandle(typeNode: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(typeNode)
    return kind == AstNodeCategory.TypeReference || kind == AstNodeCategory.TypePointer
}

// Whether a statement is one of the method's own storage declarations (`_sm_expr<n>`, no
// initializer, at the top of the body); a user's local became a field.
fun yldIsLocalDeclaration(stmt: *AstXmlNode): Bool {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return false
    }
    if (!linIsSlotName(xmlAttr(stmt, AstNodeAttributeKind.Name))) {
        return false
    }
    return xmlIsEmpty(xmlChildPtr(stmt, AstNodeKind.Init))
}

// The field for an extension function's receiver (`_sm_self`): the receiver is an ordinary
// parameter (`specs/functions.md`), so it crosses a yield like any other value.
fun yldReceiverField(): Str {
    return "_sm_self"
}

fun yldJumpWhen(cond: AstXmlNode, label: Str): AstXmlNode {
    return linCondJump(AstNodeCategory.StmtIfTrue, cond, label, 0, 0)
}

// The labels this pass makes, kept apart from the lowering's `L<n>`.
fun yldLabel(branch: Int): Str {
    return "LY" + branch.toString()
}

fun yldEndLabel(): Str {
    return "LYend"
}

fun yldBranchField(): Str {
    return "branch"
}

// What the machine last yielded; `advance()` stores it and the `for` reads its loop variable
// from it, so the value never travels through a constructed `Opt` (`impl_specs/for.md`).
fun yldCurrentField(): Str {
    return "current"
}

// A body name colliding with the machine's own members (`branch`, `current`, the receiver,
// `advance`) is emitted mangled; this is the single place that decides, so a local named
// `branch` cannot silently alias the protocol.
fun yldFieldName(name: Str): Str {
    if (
        name == yldBranchField() || name == yldCurrentField()
        || name == yldReceiverField() || name == "advance"
    ) {
        return "_sm_f_" + name
    }
    return name
}

data class YldMachinery(
    var decl: *AstXmlNode,
    var elementType: AstXmlNode,

    var valueTypeText: Str,
    var fieldTypes: Dictionary<Str, AstXmlNode>,
    var fieldOrder: List<Str>,
    // The fields as the body spells them - `fieldOrder` carries the machine's renames
    // (`yldFieldName`), and the body has not been rewritten yet.
    var fieldSources: List<Str>,
    var yields: Int,
    var error: Str
) {

    fun fail(message: Str): Unit {
        if (this.error.isEmpty()) {
            this.error = message
        }
    }

    fun run(body: *List<AstXmlNode>): Yielded {
        var yielded: Yielded = Yielded(List<YldField>(), List<YldMethod>(), "")
        this.collectFields(body, yielded)
        if (!this.error.isEmpty()) {
            yielded.error = this.error
            return yielded
        }
        // `advance()` steps the machine and leaves what it yielded in `current`, answering
        // whether there was one; the `for` reads `current` itself (`impl_specs/for.md`).
        if (!this.valueTypeText.isEmpty()) {
            yielded.methods.append(this.method(this.valueTypeText, body))
        }
        if (!this.error.isEmpty()) {
            yielded.error = this.error
        }
        return yielded
    }

    // `branch`, the receiver (an extension function's `this` has to cross a yield like
    // anything else), the parameters, and every local the body declares that is not the
    // lowering's storage (those are per-statement and stay locals of the method).
    fun collectFields(body: List<AstXmlNode>, yielded: *Yielded): Unit {
        this.fieldTypes.insert(yldBranchField(), yldNamedType("Int"))
        this.fieldOrder.append(yldBranchField())
        // What `advance` yields: a field of its own, so a `for` reads one load.
        this.fieldTypes.insert(yldCurrentField(), this.elementType)
        this.fieldOrder.append(yldCurrentField())

        val receiver: *AstXmlNode = xmlChildPtr(this.decl, AstNodeKind.Receiver)
        if (!xmlIsEmpty(receiver)) {
            this.fieldTypes.insert(yldReceiverField(), ilReceiverTypeNode(receiver))
            this.fieldOrder.append(yldReceiverField())
            this.fieldSources.append(yldReceiverField())
        }

        val params: List<AstXmlNode> = xmlChildren(this.decl, AstNodeKind.Param)
        var i: Int = 0
        while (i < params.size()) {
            val param: *AstXmlNode = *params[i]
            val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
            i++
            if (name == "this") {
                // A `this` parameter cannot be a field; the receiver-form spelling
                // (`fun T.name`) is the one that can yield.
                this.fail("yield: a `this` parameter cannot be a field; write the receiver before the name (`fun T.name`) instead")
                return
            }
            if (this.fieldTypes.has(yldFieldName(name))) {
                continue
            }
            val typeNode: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
            if (xmlIsEmpty(typeNode)) {
                this.fail(`yield: the parameter '@name' has no type`)
                return
            }
            this.fieldTypes.insert(yldFieldName(name), typeNode)
            this.fieldOrder.append(yldFieldName(name))
            this.fieldSources.append(name)
        }
        this.collectLocals(body)
        if (!this.error.isEmpty()) {
            return
        }
        this.collectHeldSlots(body)
        for (fieldName in this.fieldOrder) {
            val fieldType: *AstXmlNode = this.fieldTypes.getPtr(fieldName)
            yielded.fields.append(YldField(fieldName, *fieldType))
        }
    }

    fun collectLocals(body: List<AstXmlNode>): Unit {
        var i: Int = 0
        while (i < body.size()) {
            val stmt: *AstXmlNode = *body[i]
            i++
            if (!this.error.isEmpty()) {
                return
            }
            if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
                val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
                if (!linIsSlotName(name) && !this.fieldTypes.has(yldFieldName(name))) {
                    val typeNode: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Type)
                    if (xmlIsEmpty(typeNode)) {
                        // A local that lives across a yield must be a field, and a field
                        // needs a type (the type pass spells it). A `for` machine type has no
                        // spelling (`..T` is not a value type).
                        if (semaIsForMachine(stmt)) {
                            var message: Str = "yield: a `for` over a machine cannot cross a yield "
                            message.appendStr("(the machine a call creates has no type to make a ")
                            message.appendStr("field of); collect the values into a `List` first")
                            this.fail(message)
                            return
                        }
                        this.fail(`yield: the local '@name' has no type to make a field of`)
                        return
                    }
                    this.fieldTypes.insert(yldFieldName(name), typeNode)
                    this.fieldOrder.append(yldFieldName(name))
                    this.fieldSources.append(name)
                }
            }
            this.collectLocals(yldContainerStmts(stmt, AstNodeKind.Body))
            this.collectLocals(yldContainerStmts(stmt, AstNodeKind.Then))
            this.collectLocals(yldContainerStmts(stmt, AstNodeKind.Else))
        }
    }

    // The lowering's slots a field holds the address of (`yldHeldSlots`), and those live across
    // a yield (`yldLiveSlots`): fields too, each with the type the type pass gave its
    // declaration. A slot the pass could not type stays the local it was: there is no field to
    // make of it.
    fun collectHeldSlots(body: List<AstXmlNode>): Unit {
        var retained: List<AstXmlNode> = List<AstXmlNode>()
        // Only a `yield` suspends here: a body that yields cannot also await.
        var asyncNames: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        val live: List<Str> = yldLiveSlots(body, asyncNames)
        var held: List<Str> = yldHeldSlots(body, this.fieldSources, retained)
        for (name in live) {
            yldAddName(held, name)
        }
        if (held.size() == 0) {
            return
        }
        var types: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        yldDeclaredTypes(body, types, 0)
        for (name in held) {
            val declared: *AstXmlNode = types.getPtr(name)
            if (declared == null) {
                continue
            }
            this.fieldTypes.insert(yldFieldName(name), *declared)
            this.fieldOrder.append(yldFieldName(name))
        }
    }

    // One method of the machine: it fills `current` and answers whether there was a value.
    fun method(name: Str, body: List<AstXmlNode>): YldMethod {
        var params: List<YldParam> = List<YldParam>()
        this.yields = 0
        var rewritten: List<AstXmlNode> = List<AstXmlNode>()
        for (bodyStmt in body) {
            this.statements(bodyStmt, rewritten)
        }
        var methodBody: List<AstXmlNode> = List<AstXmlNode>()
        // The hoisted storage first: a jump that skips a declaration is what C++ refuses
        // (C2362), so the dispatcher goes after it.
        var first: Int = 0
        while (first < rewritten.size() && yldIsLocalDeclaration(rewritten[first])) {
            methodBody.append(rewritten[first])
            first++
        }
        methodBody.append(
            yldJumpWhen(
                yldBinary(
                    "==", yldThisMember(yldBranchField()),
                    yldIntLiteral(-1)
                ), yldEndLabel()
            )
        )
        var branch: Int = 1
        while (branch <= this.yields) {
            methodBody.append(
                yldJumpWhen(
                    yldBinary(
                        "==", yldThisMember(yldBranchField()),
                        yldIntLiteral(branch)
                    ), yldLabel(branch)
                )
            )
            branch++
        }
        var i: Int = first
        while (i < rewritten.size()) {
            yldExpandSuspend(rewritten[i], methodBody)
            i++
        }
        methodBody.append(linLabel(yldEndLabel(), 0, 0))
        methodBody.append(yldAssign(yldThisMember(yldBranchField()), yldIntLiteral(-1)))
        methodBody.append(yldReturn(yldBoolLiteral(false)))
        return YldMethod(name, params, methodBody, this.yields)
    }

    fun statements(stmt: *AstXmlNode, out: *List<AstXmlNode>): Unit {
        if (!this.error.isEmpty()) {
            return
        }
        val kind: AstNodeCategory = xmlKind(stmt)
        when (kind) {
            AstNodeCategory.StmtYield -> {
                this.yields++
                val branch: Int = this.yields
                val value: AstXmlNode = this.expr(xmlChildPtr(stmt, AstNodeKind.Value))
                // A named suspend point; `method` expands it into the machine's mechanics.
                out.append(yldSuspendPoint(branch, value))
                return
            }

            AstNodeCategory.StmtReturn -> {
                // A `return` is `yield break`; a value (which the `..T` signature does not
                // allow) is still evaluated, so nothing silently disappears.
                val returnValue: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
                if (!xmlIsEmpty(returnValue)) {
                    out.append(yldExprStmt(this.expr(returnValue)))
                }
                out.append(yldAssign(yldThisMember(yldBranchField()), yldIntLiteral(-1)))
                out.append(yldReturn(yldBoolLiteral(false)))
                return
            }

            AstNodeCategory.StmtVarDecl -> {
                val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
                val declared: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Type)
                val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
                // A slot stays a local unless it had to be made a field (`collectHeldSlots`: a
                // field holds its address, or it lives across a yield); then it is a field
                // like any other, read and written as `this.<name>`.
                if (linIsSlotName(name) && !this.fieldTypes.has(yldFieldName(name))) {
                    // The lowering's storage stays a local: per-statement, re-initialised on
                    // every entry.
                    var children: List<AstXmlNode> = List<AstXmlNode>()
                    if (!xmlIsEmpty(declared)) {
                        var declaredChild: AstXmlNode = declared
                        declaredChild.name = AstNodeKind.Type
                        children.append(declaredChild)
                    }
                    if (!xmlIsEmpty(init)) {
                        var initChild: AstXmlNode = this.expr(init)
                        initChild.name = AstNodeKind.Init
                        children.append(initChild)
                    }
                    out.append(yldWithChildren(stmt, children))
                    return
                }
                // Everything else is a field; its initializer runs where it was, on the way
                // to the first yield (a resume past it does not run it again).
                if (!xmlIsEmpty(init)) {
                    out.append(yldAssign(yldThisMember(yldFieldName(name)), this.expr(init)))
                }
                return
            }

            AstNodeCategory.StmtAssign -> {
                var children: List<AstXmlNode> = List<AstXmlNode>()
                var target: AstXmlNode = this.expr(xmlChildPtr(stmt, AstNodeKind.Target))
                target.name = AstNodeKind.Target
                children.append(target)
                var value: AstXmlNode = this.expr(xmlChildPtr(stmt, AstNodeKind.Value))
                value.name = AstNodeKind.Value
                children.append(value)
                out.append(yldWithChildren(stmt, children))
                return
            }

            AstNodeCategory.StmtExprStmt -> {
                var children: List<AstXmlNode> = List<AstXmlNode>()
                var inner: AstXmlNode = this.expr(xmlChildPtr(stmt, AstNodeKind.Expr))
                inner.name = AstNodeKind.Expr
                children.append(inner)
                out.append(yldWithChildren(stmt, children))
                return
            }

            AstNodeCategory.StmtIfTrue, AstNodeCategory.StmtIfFalse -> {
                val cond: AstXmlNode = this.expr(xmlChildPtr(stmt, AstNodeKind.Cond))
                out.append(
                    linCondJump(
                        kind, cond, xmlAttr(stmt, AstNodeAttributeKind.Name),
                        xmlLine(stmt), xmlColumn(stmt)
                    )
                )
                return
            }

            AstNodeCategory.StmtBlock -> {
                var inner: List<AstXmlNode> = List<AstXmlNode>()
                val children: List<AstXmlNode> = yldContainerStmts(stmt, AstNodeKind.Body)
                for (*child in children) {
                    this.statements(child, inner)
                }
                out.append(linBlock(inner, xmlLine(stmt), xmlColumn(stmt)))
                return
            }
        }
        // Labels and gotos are the control flow, and `break`/`continue` are gone by now.
        out.append(stmt)
    }

    // A name that is a field is read and written as `this.<name>`, so values live in the
    // instance across calls. `base` says the node is a receiver of a member/index, where the
    // field itself is wanted (the spelling helpers dereference a pointer field:
    // `this._sm_self->size()`); anywhere else the object behind the receiver is meant.
    fun expr(node: *AstXmlNode): AstXmlNode {
        return this.exprAt(node, false)
    }

    fun exprAt(node: AstXmlNode, base: Bool): AstXmlNode {
        if (!this.error.isEmpty()) {
            return node
        }
        if (xmlKind(node) == AstNodeCategory.ExprLambda) {
            // A lambda is a body of its own: its free names resolve against its own frame at
            // extraction, its captures against the machine's fields - rewriting them here
            // (`this.i` inside the closure) would name fields the closure does not have. The
            // node carries its stamped class (`yldStampClosures`); leave the subtree as it
            // stands.
            return node
        }
        if (xmlKind(node) == AstNodeCategory.ExprName) {
            val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
            if (name == "this") {
                val receiver: *AstXmlNode = xmlChildPtr(this.decl, AstNodeKind.Receiver)
                val selfField: AstXmlNode = yldThisMember(yldReceiverField())
                if (!base && !xmlIsEmpty(receiver) && !yldIsHandle(receiver)) {
                    return yldDeref(selfField)
                }
                return selfField
            }
            if (this.fieldTypes.has(yldFieldName(name))) {
                return yldThisMember(yldFieldName(name))
            }
            return node
        }
        // Every child is rewritten in place, position included: the children keep the roles
        // they were read with.
        var copyNode: AstXmlNode = node
        var rebuilt: AstXmlNode = AstXmlNode(
            copyNode.name, copyNode.kind, copyNode.attributes,
            Array<AstXmlNode>()
        )
        // A member's or an index's receiver is a *place*, not a value: `this` there stays
        // the field.
        val bases: Bool = xmlKind(node) == AstNodeCategory.ExprMember || xmlKind(node) == AstNodeCategory.ExprIndex
        for (childNode in copyNode.Children) {
            var child: AstXmlNode = this.exprAt(childNode, bases)
            child.name = childNode.name
            xmlAddChild(rebuilt, child)
        }
        return rebuilt
    }
}

// A pointer type node around `inner` (`*T`), for `advance`'s value parameter.
fun ilPointerOf(inner: AstXmlNode): AstXmlNode {
    return ilPointerNode(inner)
}

// Whether a body yields anywhere: the one test the emitter needs to pick the machine path.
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

// The rewrite: one function-like body into the machine that yields its values. A literal a
// call takes by address is bound first (`yldBindAddressedLiterals`), so the field rules read
// its storage like any declared local's.
fun linLowerYield(
    decl: *AstXmlNode, elementType: AstXmlNode, linearBody: List<AstXmlNode>,
    valueTypeText: Str, facts: *SemFacts
): Yielded {
    var body: List<AstXmlNode> = linearBody
    yldBindAddressedLiterals(body, facts)
    var machinery: YldMachinery = YldMachinery(
        decl, elementType, valueTypeText,
        Dictionary<Str, AstXmlNode>(), List<Str>(), List<Str>(), 0, ""
    )
    return machinery.run(body)
}
