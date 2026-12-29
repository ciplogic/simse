// LinearFormLower.kt
//
// The lowerer: the parser's statements read straight to ops, in one pass. A body used to go
// through three statement stages before the extractor read it - the lowering and its rounds
// (control flow to labels, every value bound to a temporary), a type pass over the
// statements, the finishing (a rename, the `for` bindings, the hoisting) - all deleted with
// step 3 (`impl_specs/linear-form-next-session.md`); the ops are made here, and the form's
// own passes finish the job (`impl_specs/linear-il.md`, "The optimizer on the form"). What
// it does, in the order a body meets it:
//
//   - a name resolves through the body's scopes (`varIndex`): a local is its slot from its
//     declaration to the end of its block, by the name the source wrote it under, and the
//     tree is never renamed. A name the frame cannot take as it is is spelled
//     `_sm_<name>_<n>` in the frame alone (`frameNameFor`).
//   - `if`, `while`, `break` and `continue` are labels and jumps; a short-circuit condition
//     is a jump per leaf.
//   - a declaration is typed by the rules and placed with the frame (`lowerOneDecl`); the
//     three statement shapes the parser makes are recognized before they lower: the
//     `_sm_ctor` block a parenthesized `return` desugars to, a destructuring bind, and a
//     `for`'s element binding, which is its slot.
//   - a value that is not one operation is the lowerer's expression slot (`freshExprSlot`),
//     typed by the rules; a short-circuit in a value position is one slot and a guard jump
//     per operand but the last.
//
// Extension methods on `IlExtractor` (LinearForm.kt). Every body is lowered here; there is
// no label form left to read.

package linear

import compiler

import common
import sema

// ---- scopes -------------------------------------------------------------------------------

// The scope a statement list opens: nothing bound yet. `noteDeclarations` follows for a
// list's own names, so a list nested in it can give way to one of them.
fun IlExtractor.pushScope(): Unit {
    this.scopes.append(Dictionary<Str, Int>())
    this.declaredIn.append(Dictionary<Str, Bool>())
    this.elements.append(Dictionary<Str, Str>())
    this.frameNamesStale = true
}

fun IlExtractor.popScope(): Unit {
    this.scopes.removeAt(this.scopes.size() - 1)
    this.declaredIn.removeAt(this.declaredIn.size() - 1)
    this.elements.removeAt(this.elements.size() - 1)
    this.frameNamesStale = true
}

// A source name and the slot it means, in the innermost scope.
fun IlExtractor.bindName(name: *Str, slot: Int): Unit {
    val scope: *Dictionary<Str, Int> = *this.scopes[this.scopes.size()-1]
    scope.insert(name, slot)
    this.frameNamesStale = true
}

// What a statement list declares at its own level: its declarations' names, and - for each
// `while` it holds - the `for` template's out slot that the loop's first statements bind
// their loop variable to (`ilLoopElementBinding`), by that variable's name. `container` is
// the node whose children are the statements.
fun IlExtractor.noteDeclarations(container: *AstXmlNode): Unit {
    if (xmlIsEmpty(container)) {
        return
    }
    val depth: Int = this.declaredIn.size() - 1
    val declared: *Dictionary<Str, Bool> = *this.declaredIn[depth]
    val merges: *Dictionary<Str, Str> = *this.elements[depth]
    for (*stmt in container.Children) {
        if (stmt.name != AstNodeKind.Stmt) {
            continue
        }
        if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
            declared.insert(xmlAttr(stmt, AstNodeAttributeKind.Name), true)
        }
        if (xmlKind(stmt) == AstNodeCategory.StmtWhile) {
            val binding: *AstXmlNode = ilLoopElementBinding(stmt)
            if (!xmlIsEmpty(binding)) {
                val itemName: Str = semaForElementSlot(binding)
                val loopName: Str = xmlAttr(binding, AstNodeAttributeKind.Name)
                if (itemName != "" && loopName != "") {
                    merges.insert(itemName, loopName)
                }
            }
        }
    }
}

// A body the parser wrote, lowered: its own declarations noted - a list nested in the body
// gives way to one of them, wherever it stands - then its statements read.
fun IlExtractor.loweredRun(body: *List<AstXmlNode>): IlBody {
    var root: AstXmlNode = AstXmlNode(
        AstNodeKind.Body, AstNodeCategory.None, List<AstNodeAttribute>(), body.toArray()
    )
    this.noteDeclarations(*root)
    return this.run(body)
}

// The `for` template's element binding among the first statements of a loop's body - `val x
// = _sm_item<n>`, the slot its machine's step fills (`semaForElementSlot`) - or the missing
// node. Among the first three: the binding is first, or second when the indexed form's
// counter bump precedes it (`linElementBindingSlot` was this reading, on the statements).
fun ilLoopElementBinding(loop: *AstXmlNode): *AstXmlNode {
    val block: *AstXmlNode = xmlChildPtr(loop, AstNodeKind.Body)
    if (xmlIsEmpty(block)) {
        return * xmlMissingNode
    }
    var seen: Int = 0
    for (*child in block.Children) {
        if (child.name != AstNodeKind.Stmt) {
            continue
        }
        if (seen >= 3) {
            return * xmlMissingNode
        }
        if (semaForElementSlot(child) != "") {
            return child
        }
        seen++
    }
    return * xmlMissingNode
}

// The name a declaration's slot takes in the frame: the program's own, unless the frame
// cannot hold it so - a parameter or the body's C++ scope has it, an earlier slot has it,
// the body met it free before this declaration (a use that stood for a file-level val or a
// function, which the local would take once it is declared at the top), an enclosing list
// declares it, or its own initializer names it (`val x = x + 1` means what `x` meant
// before). Then it is `_sm_<name>_<n>`: the counter after an underscore, a shape none of
// the names the compiler makes for itself has, and one the span binding reads the program's
// name back from (`ilSpanSourceName`). The compiler's own names (`_sm_`) are unique in a
// body and are never spelled over. A name the body meets free *after* a local of it was
// declared gives that local way too, as it is met (`noteFreeName`).
fun IlExtractor.frameNameFor(source: Str, init: *AstXmlNode): Str {
    if (source.startsWith("_sm_")) {
        return source
    }
    var taken: Bool = this.reserved.has(source) || this.varAt.has(source) || this.freeNames.has(source)
    var depth: Int = this.scopes.size() - 2
    while (!taken && depth >= 0) {
        val enclosing: *Dictionary<Str, Bool> = *this.declaredIn[depth]
        taken = enclosing.has(source)
        depth--
    }
    if (!taken && !xmlIsEmpty(init)) {
        taken = ilMentionsName(init, source)
    }
    if (!taken) {
        return source
    }
    return this.shadowName(source)
}

// `_sm_<name>_<n>`, the first `n` (from 2) whose spelling no slot and no reserved name has.
fun IlExtractor.shadowName(source: Str): Str {
    var n: Int = 2
    var candidate: Str = `_sm_@(source)_@n`
    while (this.varAt.has(candidate) || this.reserved.has(candidate)) {
        n++
        candidate = `_sm_@(source)_@n`
    }
    return candidate
}

// A name the body met where no scope of it binds `name`: a file-level val, a function, a
// type - or a local of another block, whose block has ended. It is the enclosing scopes'
// from there on, so a declaration of it later gives way (`frameNameFor`); and a local the
// body already declared under that name gives way *now*: its slot is renamed, in the frame
// alone - every op names a slot by its index, so only the spelling moves, and the frame's
// name-keyed tables (the emitter's among them) read a static by its bare name again. A call
// record named as the slot (a call through a callable local) is renamed with it.
fun IlExtractor.noteFreeName(wanted: Str): Unit {
    if (this.freeNames.has(wanted)) {
        return
    }
    this.freeNames.insert(wanted, true)
    var slot: Int = 0
    while (slot < this.out.vars.size()) {
        if (this.out.vars[slot].name == wanted) {
            val fresh: Str = this.shadowName(wanted)
            this.out.vars[slot].name = fresh
            this.varAt.remove(wanted)
            this.varAt.insert(fresh, slot)
            val proved: *AstXmlNode = this.out.inferredTypes.getPtr(wanted)
            if (proved != null) {
                this.out.inferredTypes.remove(wanted)
                this.out.inferredTypes.insert(fresh, *proved)
            }
            for (*method in this.out.methods) {
                if (method.name == wanted && method.kind == IlMethodKind.Function) {
                    method.name = fresh
                }
            }
            this.frameChanged()
        }
        slot++
    }
}

// Whether any plain name under `node` is `name`: a declaration's own initializer using the
// name, a lambda's included (a capture of it is a use).
fun ilMentionsName(node: *AstXmlNode, name: Str): Bool {
    if (xmlKind(node) == AstNodeCategory.ExprName && xmlAttr(node, AstNodeAttributeKind.Name) == name) {
        return true
    }
    for (*child in node.Children) {
        if (ilMentionsName(child, name)) {
            return true
        }
    }
    return false
}

// The position the next ops are written at: a statement's own, restored after its
// expressions were read at theirs.
fun IlExtractor.at(line: Int, column: Int): Unit {
    this.line = line
    this.col = column
}

// ---- declarations -------------------------------------------------------------------------

// A declaration the parser wrote. A destructuring bind fans out first (`lowerDestructure`).
fun IlExtractor.lowerDecl(stmt: *AstXmlNode): Unit {
    val binders: Str = xmlAttr(stmt, AstNodeAttributeKind.Destructures)
    if (binders == "" || !this.lowerDestructure(stmt, binders)) {
        this.lowerOneDecl(stmt)
    }
}

// One declaration, as the type pass typed it and the hoisting placed it. The slot is made,
// then its initializer is read into it while the name still means what it meant before, and
// only then is the name bound in the scope.
fun IlExtractor.lowerOneDecl(stmt: *AstXmlNode): Unit {
    val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
    val declared: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Type)
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    // A `for` template's machine declaration: its initializer is the wrap call
    // (`<source>.iterValues()`), one of the template's two calls the emitter's reach counts
    // by name (`IlBody.forWraps`; the step is noted where a call lowers).
    if (xmlAttr(stmt, AstNodeAttributeKind.ForTemplate) == "machine"
        && xmlKind(init) == AstNodeCategory.ExprCall
    ) {
        val wrapName: Str = xmlAttr(xmlChildPtr(init, AstNodeKind.Callee), AstNodeAttributeKind.Name)
        if (wrapName != "") {
            ilCountBump(*this.out.forWraps, wrapName)
        }
    }
    // The type: the declared one; else the initializer's, where the value has one of its own
    // (a lambda's comes from the position it is used in, `null` has none); else - a `for`
    // template's out slot, declared with neither - the element of the machine above it.
    var typeNode: AstXmlNode = xmlEmptyNode()
    var byValue: Bool = false
    if (!xmlIsEmpty(declared)) {
        typeNode = * declared
                if (!xmlIsEmpty(init)) {
                    // The check every assignment gets (`tcCheckValue`): the initializer against the
                    // type the declaration writes. A lambda converts into it, as at an assignment.
                    if (semCheckTypes() && xmlKind(init) != AstNodeCategory.ExprLambda) {
                        this.tcCheckValue(init, *declared, this.line, this.col)
                    }
                    if (this.ilIsUnionClassType(declared) && this.ilIsInitByValueCtor(init)) {
                        byValue = true
                    }
                }
    } else if (!xmlIsEmpty(init)) {
        val initKind: AstNodeCategory = xmlKind(init)
        if (initKind != AstNodeCategory.ExprLambda && initKind != AstNodeCategory.ExprNullLit) {
            typeNode = this.valueType(init)
        }
        if (this.ilIsInitByValueCtor(init)) {
            byValue = true
        }
    } else if (xmlAttr(stmt, AstNodeAttributeKind.ForTemplate) == "slot") {
        val machine: Int = this.varIndex(xmlAttr(stmt, AstNodeAttributeKind.ForMachine))
        if (machine >= 0) {
            var machineType: AstXmlNode = ilVarType(this.out, machine)
            if (xmlIsEmpty(machineType)) {
                val proved: *AstXmlNode = this.out.inferredTypes.getPtr(this.out.vars[machine].name)
                if (proved != null) {
                    machineType = * proved
                }
            }
            if (!xmlIsEmpty(machineType)) {
                typeNode = semaMachineElement(machineType)
            }
        }
    }
    // A type a declaration can be written with: the declared one, or one the rules proved
    // and can spell in this body. An out-of-scope type parameter or an anonymous machine's
    // `..T` is proved and stays out of the declaration: the slot is an `auto`, and the record
    // alone carries what it holds.
    var spellable: Bool = !xmlIsEmpty(typeNode)
    if (spellable && xmlIsEmpty(declared)) {
        spellable = semSpellable(*typeNode, *this.fn.facts.types, this.fn.typeParams)
    }
    // A `for` template's out slot that a loop binds its variable to is that variable
    // (`noteDeclarations`): the slot takes the loop variable's name where the template
    // declares the slot, and the binding lowers to nothing (`bindLoopElement`).
    val merges: *Dictionary<Str, Str> = *this.elements[this.elements.size()-1]
    var frameName: Str = this.frameNameFor(name, init)
    val loopName: *Str = merges.getPtr(name)
    if (loopName != null) {
        frameName = this.frameNameFor(*loopName, *xmlMissingNode)
    }
    var slot: Int = -1
    if (spellable) {
        slot = this.addVar(frameName, ilTypeText(*typeNode), IlVarKind.Local, *typeNode)
    } else {
        slot = this.addVar(frameName, "?", IlVarKind.Local, xmlEmptyNode())
    }
    this.sourceNames[slot] = name
    if (loopName != null) {
        this.sourceNames[slot] = * loopName
    }
    if (!xmlIsEmpty(typeNode)) {
        this.out.inferredTypes.insert(frameName, typeNode)
    }
    if (byValue) {
        // `var x = T(a)`: the construction convention. The declaration stays with its
        // initializer, and the backend routes it through `T.initByValue` - a call on the slot
        // by name, so the name is bound first (its initializer cannot mean it: the frame
        // name above saw to that).
        this.emit(IlOpKind.DeclareInit, ilOps1(slot))
        this.bindName(name, slot)
        val setter: AstXmlNode = this.ilInitByValueStmt(name, init)
        if (xmlIsEmpty(setter)) {
            this.intoAt(slot, init)
        } else {
            this.call(-1, setter)
        }
        return
    }
    if (!spellable) {
        // Declared where it stands, an `auto`: with its initializer, or bare for a slot
        // nothing initializes before the machine's step fills it.
        if (xmlIsEmpty(init)) {
            this.emit(IlOpKind.Declare, ilOps1(slot))
        } else {
            this.emit(IlOpKind.DeclareInit, ilOps1(slot))
            this.intoAt(slot, init)
        }
        this.bindName(name, slot)
        return
    }
    // Declared at the top of the body with the frame (`run` writes the `Declare`s); the
    // initializer is an assignment where the declaration stood, so evaluation order does
    // not move.
    this.hoisted.append(slot)
    this.hoistedLines.append(this.line)
    if (!xmlIsEmpty(init)) {
        this.intoAt(slot, init)
    }
    this.bindName(name, slot)
}

// `val (a, b, _) = e` (specs/declarations.md, "Destructuring bind"): the compiler's temp is
// declared like any value, then one declaration per binder, typed as the class declares its
// field and initialized by a read of the temp's - the shape the type pass fanned out
// (`SemInfer.destructureStmt`). Answers false where it cannot fan out - the value's class is
// not a declared data class with as many fields as binders - and the declaration is lowered
// as it stands, its diagnostic the checker's.
fun IlExtractor.lowerDestructure(stmt: *AstXmlNode, binders: Str): Bool {
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlIsEmpty(init) || this.fn.facts == null) {
        return false
    }
    val typeNode: AstXmlNode = this.valueType(init)
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val resolved: AstXmlNode = semResolveTypeAlias(typeNode, *this.fn.facts.types)
    val decl: *AstXmlNode = this.fn.facts.types.getPtr(xmlAttr(*resolved, AstNodeAttributeKind.Name))
    if (decl == null || decl.name != AstNodeKind.DataClass) {
        return false
    }
    val fields: List<AstXmlNode> = semAllFields(*this.fn.facts.types, *decl)
    val names: List<Str> = binders.split(",")
    if (fields.size() != names.size()) {
        return false
    }
    val tempName: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
    this.lowerOneDecl(stmt)
    val temp: Int = this.varIndex(tempName)
    for ((binder, i) in names) {
        if (binder == "_") {
            continue
        }
        val field: *AstXmlNode = *fields[i]
        val fieldType: *AstXmlNode = xmlChildPtr(field, AstNodeKind.Type)
        val frameName: Str = this.frameNameFor(binder, *xmlMissingNode)
        var slot: Int = -1
        if (!xmlIsEmpty(fieldType)) {
            // The field's type as the class declares it: a declared type, placed as one.
            slot = this.addVar(frameName, ilTypeText(fieldType), IlVarKind.Local, fieldType)
            this.sourceNames[slot] = binder
            this.out.inferredTypes.insert(frameName, *fieldType)
            this.hoisted.append(slot)
            this.hoistedLines.append(this.line)
        } else {
            slot = this.addVar(frameName, "?", IlVarKind.Local, xmlEmptyNode())
            this.emit(IlOpKind.DeclareInit, ilOps1(slot))
        }
        this.emit(
            IlOpKind.GetField, ilOps3(slot, temp, this.poolIndex(xmlAttr(field, AstNodeAttributeKind.Name)))
        )
        this.bindName(binder, slot)
    }
    return true
}

// Whether `init` is `T(args)` for a type `T` that declares an `initByValue` extension: the
// construction convention (`var x = T(a)`), as against a plain constructor call
// (`SemInfer.isInitByValueCtor`).
fun IlExtractor.ilIsInitByValueCtor(init: *AstXmlNode): Bool {
    if (xmlKind(init) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(init, AstNodeKind.Callee)
    val calleeKind: AstNodeCategory = xmlKind(callee)
    if (calleeKind != AstNodeCategory.ExprName && calleeKind != AstNodeCategory.ExprGenericName) {
        return false
    }
    return this.hasInitByValueExt(xmlAttr(callee, AstNodeAttributeKind.Name))
}

// Whether a type names a `union class` declaration (a generic instantiation included): its
// construction routes through the generated `initByValue` arms even in the explicit-type
// form (`SemInfer.isUnionClassType`).
fun IlExtractor.ilIsUnionClassType(typeNode: *AstXmlNode): Bool {
    if (this.fn.facts == null) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return false
    }
    val decl: *AstXmlNode = this.fn.facts.types.getPtr(xmlAttr(typeNode, AstNodeAttributeKind.Name))
    if (decl == null) {
        return false
    }
    return xmlAttr(decl, AstNodeAttributeKind.IsUnionClass) == "true"
}

// The block a parenthesized `return (e)` desugars to (`ParserStmt.tryParseCtorReturn`): the
// temp `_sm_ctor<n>` of the function's return type, its `initByValue(e)`, and the return of
// the temp. Where the type declares no `initByValue` the parenthesized form is an ordinary
// value, and the construction collapses to `return e` (`SemInfer.markCtorFallback`). Answers
// false when the construction stands, and the block is lowered as it is.
fun IlExtractor.lowerCtorBlock(block: *AstXmlNode): Bool {
    val body: *AstXmlNode = xmlChildPtr(block, AstNodeKind.Body)
    if (xmlIsEmpty(body) || body.Children.count() != 3) {
        return false
    }
    var decl: *AstXmlNode = * xmlMissingNode
    var call: *AstXmlNode = * xmlMissingNode
    var ret: *AstXmlNode = * xmlMissingNode
    var seen: Int = 0
    for (*child in body.Children) {
        if (child.name != AstNodeKind.Stmt) {
            return false
        }
        if (seen == 0) {
            decl = child
        }
        if (seen == 1) {
            call = child
        }
        if (seen == 2) {
            ret = child
        }
        seen++
    }
    if (xmlKind(decl) != AstNodeCategory.StmtVarDecl || xmlKind(call) != AstNodeCategory.StmtExprStmt
        || xmlKind(ret) != AstNodeCategory.StmtReturn
    ) {
        return false
    }
    val temp: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
    val declared: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Type)
    if (!temp.startsWith("_sm_ctor") || xmlIsEmpty(declared)
        || this.hasInitByValueExt(xmlAttr(declared, AstNodeAttributeKind.Name))
    ) {
        return false
    }
    // The call is `<temp>.initByValue(<one argument>)`, the return `return <temp>`.
    val expr: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Expr)
    if (xmlKind(expr) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(expr, AstNodeKind.Callee)
    val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    if (xmlKind(callee) != AstNodeCategory.ExprMember
        || xmlAttr(callee, AstNodeAttributeKind.Name) != "initByValue"
        || xmlKind(receiver) != AstNodeCategory.ExprName
        || xmlAttr(receiver, AstNodeAttributeKind.Name) != temp
    ) {
        return false
    }
    var argument: *AstXmlNode = * xmlMissingNode
    var args: Int = 0
    for (*child in expr.Children) {
        if (child.name == AstNodeKind.Arg) {
            args++
            argument = child
        }
    }
    val value: *AstXmlNode = xmlChildPtr(ret, AstNodeKind.Value)
    if (args != 1 || xmlKind(value) != AstNodeCategory.ExprName
        || xmlAttr(value, AstNodeAttributeKind.Name) != temp
    ) {
        return false
    }
    val line: Int = xmlLine(ret)
    val column: Int = xmlColumn(ret)
    this.at(xmlLine(argument), xmlColumn(argument))
    val operand: Int = this.operandOf(argument)
    this.at(line, column)
    this.emitReturn(true, operand)
    return true
}

// ---- control flow -------------------------------------------------------------------------

// `if (c) T else E`, as labels and jumps: the condition decides between two labels, the arms
// follow each behind its own, and the then-arm jumps past the else-arm.
fun IlExtractor.lowerIf(stmt: *AstXmlNode): Unit {
    val line: Int = this.line
    val column: Int = this.col
    val thenLabel: Str = this.freshLabel()
    val elseLabel: Str = this.freshLabel()
    this.lowerCondition(xmlChildPtr(stmt, AstNodeKind.Cond), thenLabel, elseLabel, line, column)
    this.at(line, column)
    this.emit(IlOpKind.Label, ilOps1(this.labelIndex(thenLabel)))
    this.lowerBranch(xmlChildPtr(stmt, AstNodeKind.Then))
    if (xmlHasChild(stmt, AstNodeKind.Else)) {
        val endLabel: Str = this.freshLabel()
        this.at(line, column)
        this.emit(IlOpKind.Goto, ilOps1(this.labelIndex(endLabel)))
        this.emit(IlOpKind.Label, ilOps1(this.labelIndex(elseLabel)))
        this.lowerBranch(xmlChildPtr(stmt, AstNodeKind.Else))
        this.at(line, column)
        this.emit(IlOpKind.Label, ilOps1(this.labelIndex(endLabel)))
    } else {
        this.at(line, column)
        this.emit(IlOpKind.Label, ilOps1(this.labelIndex(elseLabel)))
    }
}

// The statements of one branch (`Then`, `Else`, a loop's `Body`): a scope of their own.
fun IlExtractor.lowerBranch(container: *AstXmlNode): Unit {
    if (xmlIsEmpty(container)) {
        return
    }
    this.pushScope()
    this.noteDeclarations(container)
    for (*child in container.Children) {
        if (child.name == AstNodeKind.Stmt) {
            this.statement(child)
        }
    }
    this.popScope()
}

// A fresh label of the body, `L<n>` from 1 - the numbering every lowered body takes.
fun IlExtractor.freshLabel(): Str {
    val name: Str = "L" + this.nextLabel.toString()
    this.nextLabel++
    return name
}

// `while (c) B`: the condition's label, the test jumping past the loop, the body, the jump
// back. `break` jumps to the end label, `continue` to the condition's - the condition runs
// once per iteration, at the top.
fun IlExtractor.lowerWhile(stmt: *AstXmlNode): Unit {
    val line: Int = this.line
    val column: Int = this.col
    val condLabel: Str = this.freshLabel()
    val endLabel: Str = this.freshLabel()
    val cond: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Cond)
    this.emit(IlOpKind.Label, ilOps1(this.labelIndex(condLabel)))
    if (linContainsShortCircuit(cond) && linIsDecomposable(cond)) {
        // Where a holding operand lands; the form's jump cleanup folds what it can.
        val bodyLabel: Str = this.freshLabel()
        this.lowerCondition(cond, bodyLabel, endLabel, line, column)
        this.at(line, column)
        this.emit(IlOpKind.Label, ilOps1(this.labelIndex(bodyLabel)))
    } else {
        this.at(xmlLine(cond), xmlColumn(cond))
        val value: Int = this.operandOf(cond)
        this.at(line, column)
        this.emit(IlOpKind.IfFalse, ilOps2(value, this.labelIndex(endLabel)))
    }
    val body: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Body)
    this.pushScope()
    this.noteDeclarations(body)
    this.bindLoopElement(stmt)
    val savedBreak: Str = this.breakTo
    val savedContinue: Str = this.continueTo
    this.breakTo = endLabel
    this.continueTo = condLabel
    if (!xmlIsEmpty(body)) {
        for (*child in body.Children) {
            if (child.name == AstNodeKind.Stmt) {
                this.statement(child)
            }
        }
    }
    this.breakTo = savedBreak
    this.continueTo = savedContinue
    this.popScope()
    this.at(line, column)
    this.emit(IlOpKind.Goto, ilOps1(this.labelIndex(condLabel)))
    this.emit(IlOpKind.Label, ilOps1(this.labelIndex(endLabel)))
}

// A loop body's element binding (`val x = _sm_item<n>`) is the out slot itself: the slot
// took the loop variable's name where the template declared it, and in the body the
// variable's name is that slot. The binding statement lowers to nothing (`statement`).
fun IlExtractor.bindLoopElement(loop: *AstXmlNode): Unit {
    val binding: *AstXmlNode = ilLoopElementBinding(loop)
    if (xmlIsEmpty(binding)) {
        return
    }
    val itemName: Str = semaForElementSlot(binding)
    val enclosing: *Dictionary<Str, Str> = *this.elements[this.elements.size()-2]
    if (!enclosing.has(itemName)) {
        return
    }
    val slot: Int = this.varIndex(itemName)
    if (slot < 0) {
        return
    }
    this.bindName(xmlAttr(binding, AstNodeAttributeKind.Name), slot)
}

// A boolean condition as conditional jumps, one per leaf, `&&`/`||` short-circuiting as the
// `if`/`while` they came from: a leaf is tested to its true target and jumps to the other,
// `!` swaps the two outcomes, and `&&`/`||` over leaves that hold no short-circuit of their
// own is one jump per leaf (`linIsDecomposable`). Any other condition is one leaf - a
// short-circuit inside it is the value shape (`lowerShortCircuit`), each operand evaluated
// only when the one before it lets it be.
fun IlExtractor.lowerCondition(
    cond: *AstXmlNode, trueTarget: Str, falseTarget: Str, line: Int, column: Int
): Unit {
    val kind: AstNodeCategory = xmlKind(cond)
    if (kind == AstNodeCategory.ExprBinary) {
        val op: Str = xmlAttr(cond, AstNodeAttributeKind.Op)
        if ((op == "&&" || op == "||") && linIsDecomposable(cond)) {
            val mid: Str = this.freshLabel()
            if (op == "&&") {
                // Both operands must hold: the first that does not jumps past the rest.
                this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Lhs), mid, falseTarget, line, column)
                this.at(line, column)
                this.emit(IlOpKind.Label, ilOps1(this.labelIndex(mid)))
                this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Rhs), trueTarget, falseTarget, line, column)
            } else {
                // The first operand that holds jumps to the target.
                this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Lhs), trueTarget, mid, line, column)
                this.at(line, column)
                this.emit(IlOpKind.Label, ilOps1(this.labelIndex(mid)))
                this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Rhs), trueTarget, falseTarget, line, column)
            }
            return
        }
    }
    if (kind == AstNodeCategory.ExprUnary && xmlAttr(cond, AstNodeAttributeKind.Op) == "!"
        && linIsDecomposable(cond)
    ) {
        this.lowerCondition(xmlChildPtr(cond, AstNodeKind.Operand), falseTarget, trueTarget, line, column)
        return
    }
    this.at(xmlLine(cond), xmlColumn(cond))
    val value: Int = this.operandOf(cond)
    this.at(line, column)
    this.emit(IlOpKind.IfTrue, ilOps2(value, this.labelIndex(trueTarget)))
    this.emit(IlOpKind.Goto, ilOps1(this.labelIndex(falseTarget)))
}

// ---- values -------------------------------------------------------------------------------

// A value the body does not hold in a slot, read from the parser's expression as deep as it
// was written: the slot the rules type (`freshExprSlot`), or the extractor's untyped
// temporary where they name none - typed after the lowering when the frame's own question
// names it (`typeValueFromFrame`); the operation that writes it follows, its operands the
// same way, at the expression's own position.
fun IlExtractor.lowerValue(expr: *AstXmlNode): Int {
    val line: Int = this.line
    val column: Int = this.col
    this.at(xmlLine(expr), xmlColumn(expr))
    var slot: Int = -1
    if (exprIsShortCircuit(expr)) {
        slot = this.lowerShortCircuit(expr)
    } else {
        val typeNode: AstXmlNode = this.valueType(expr)
        if (!xmlIsEmpty(typeNode)) {
            slot = this.freshExprSlot(*typeNode)
        } else {
            slot = this.freshSlotText("?")
        }
        this.into(slot, expr)
        if (xmlIsEmpty(typeNode)) {
            this.typeValueFromFrame(slot, expr)
        }
    }
    this.at(line, column)
    return slot
}

// A value the rules could not type off the syntax, typed once it is lowered, when the frame's
// own question over the expression names it (`argumentType`): a member read or an index over
// a call through a local lambda - `g(1)[0]`, `f(3).x` - whose slot the lowering wrote with no
// type, where a reader by a slot's type (an interpolation's item, a receiver) then found `?`.
// A slot the lowering typed is left, and so is one a place rule wants untyped: only the two
// value roads ask (`lowerValue`, `valueOf`), never `into` itself.
fun IlExtractor.typeValueFromFrame(slot: Int, expr: *AstXmlNode): Unit {
    if (xmlIsEmpty(ilVarType(this.out, slot))) {
        val byFrame: AstXmlNode = this.argumentType(*expr)
        if (!xmlIsEmpty(byFrame)) {
            this.setSlotType(slot, byFrame)
        }
    }
}

// A `&&`/`||` in a *value* position: the operands are evaluated conditionally, so the value
// is one slot written from each operand of the chain and a guard jump past the rest after
// every operand but the last - `||` decided by a true one, `&&` by a false one; the last
// operand's value is the expression's. The shape `lowerShortCircuit` writes, as ops.
fun IlExtractor.lowerShortCircuit(e: *AstXmlNode): Int {
    val line: Int = this.line
    val column: Int = this.col
    this.at(xmlLine(e), xmlColumn(e))
    val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
    val typeNode: AstXmlNode = this.valueType(e)
    var slot: Int = -1
    if (!xmlIsEmpty(typeNode)) {
        slot = this.freshExprSlot(*typeNode)
    } else {
        slot = this.freshSlotText("?")
    }
    val end: Str = this.freshLabel()
    this.shortCircuitInto(slot, e, op, end, true)
    this.at(xmlLine(e), xmlColumn(e))
    this.emit(IlOpKind.Label, ilOps1(this.labelIndex(end)))
    this.at(line, column)
    return slot
}

// One operand of a `op` chain, into `slot`: a nested chain of the same operator is the same
// chain (its left operand is never last, its right one is what this one is), any other
// expression is an operand. `last` says no operand follows this one, so no guard does.
fun IlExtractor.shortCircuitInto(slot: Int, e: *AstXmlNode, op: Str, end: Str, last: Bool): Unit {
    val kind: AstNodeCategory = xmlKind(e)
    val here: Str = xmlAttr(e, AstNodeAttributeKind.Op)
    if (kind == AstNodeCategory.ExprBinary && here == op) {
        this.shortCircuitInto(slot, xmlChildPtr(e, AstNodeKind.Lhs), op, end, false)
        this.shortCircuitInto(slot, xmlChildPtr(e, AstNodeKind.Rhs), op, end, last)
        return
    }
    val line: Int = xmlLine(e)
    val column: Int = xmlColumn(e)
    this.at(line, column)
    val value: Int = this.operandOf(e)
    this.at(line, column)
    this.emit(IlOpKind.SetVar, ilOps2(slot, value))
    if (last) {
        return
    }
    // The operand just evaluated is the guard: `||` is decided by a true one, `&&` by a
    // false one.
    if (op == "||") {
        this.emit(IlOpKind.IfTrue, ilOps2(slot, this.labelIndex(end)))
    } else {
        this.emit(IlOpKind.IfFalse, ilOps2(slot, this.labelIndex(end)))
    }
}
