// LinearFormStmt.kt
//
// `IlExtractor`'s statement walk: statements, assignments and the operand/place readers.
// Extension methods on `IlExtractor` (LinearForm.kt); LinearFormFrame.kt has the frame.

package linear

import compiler

import common
import sema

fun IlExtractor.stmts(list: *List<AstXmlNode>): Unit {
    for (*stmt in list) {
        this.statement(stmt)
    }
}

fun IlExtractor.statement(stmt: *AstXmlNode): Unit {
    this.line = xmlLine(stmt)
    this.col = xmlColumn(stmt)
    val kind: AstNodeCategory = xmlKind(stmt)
    when (kind) {
        AstNodeCategory.StmtVarDecl -> {
            // The parser's declaration: typed and placed as it is lowered. A `for`'s
            // element binding is the out slot itself, named for the loop variable where
            // the template declared the slot (`bindLoopElement`): nothing is left to lower.
            if (this.isElementBinding(stmt)) {
                return
            }
            this.lowerDecl(stmt)
            return
        }

        AstNodeCategory.StmtAssign -> {
            val target: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Target)
            val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
            // The check (impl_specs/linear-form-plan.md, step 1): the value against the
            // target's own type, where the target is a name or a field - the shapes whose
            // type the rules answer from the frame. A compound assignment is not compared:
            // its value is the raw right-hand operand, and the operation's own typing
            // (`Str += Char` appends) is the emitter's `+=` resolution. Anything else (an
            // index, a deref) is not compared either: the element/place typing is the
            // passes' business, and a report that guesses is worse than none.
            if (semCheckTypes()
                && !isCompoundAssignOp(xmlAttr(stmt, AstNodeAttributeKind.Op))
                && (xmlKind(target) == AstNodeCategory.ExprName
                        || xmlKind(target) == AstNodeCategory.ExprMember)
                && xmlKind(value) != AstNodeCategory.ExprLambda
            ) {
                val wanted: AstXmlNode = this.exprType(target)
                this.tcCheckValue(value, wanted, xmlLine(stmt), xmlColumn(stmt))
            }
            this.assign(stmt, target, value)
            return
        }

        AstNodeCategory.StmtReturn -> {
            val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
            if (xmlIsEmpty(value)) {
                this.emitReturn(false, -1)
            } else if (this.isUnitValue(value)) {
                // `return println(x)` (or any call that answers nothing): the call is the
                // statement and the return answers nothing - a `void` slot is not a value
                // the emitter can declare.
                this.call(-1, value)
                this.emitReturn(false, -1)
            } else {
                val retSlot: Int = this.operandOf(value)
                // `return null`: the declared return type is the place the value fills. A
                // lambda body's return is proved after extraction (`lambdaReturnOf`), so a
                // null there keeps its `?` until then.
                if (xmlKind(value) == AstNodeCategory.ExprNullLit && !xmlIsEmpty(this.fn.decl)) {
                    val declared: AstXmlNode = xmlChild(this.fn.decl, AstNodeKind.ReturnType)
                    if (!xmlIsEmpty(declared) && ilIsHandleType(declared)) {
                        this.setSlotType(retSlot, declared)
                    }
                }
                // The check (impl_specs/linear-form-plan.md, step 1): the returned value
                // against the declared return, where one is written and neither side is a
                // machine or nothing (a lambda body has no declaration - its contract is
                // checked at its own extraction).
                if (semCheckTypes() && !xmlIsEmpty(this.fn.decl)) {
                    val declared: AstXmlNode = xmlChild(this.fn.decl, AstNodeKind.ReturnType)
                    if (!xmlIsEmpty(declared)
                        && xmlKind(declared) != AstNodeCategory.TypeYield
                        && !semReturnsNothing(declared)
                    ) {
                        val given: AstXmlNode = this.exprType(value)
                        if (!semArgumentReaches(
                                this.fn.decl, declared, given, this.fn.facts.types, this.fn.typeParams
                            )
                        ) {
                            val givenText: Str = semaTypeText(given)
                            val givenArticle: Str = tcArticleText(given)
                            val declaredText: Str = semaTypeText(declared)
                            val declaredArticle: Str = tcArticleText(declared)
                            tcReport(
                                this.out.file,
                                xmlLine(stmt),
                                xmlColumn(stmt),
                                `the value is @givenArticle @givenText and the function returns @declaredArticle @declaredText`
                            )
                        }
                    }
                }
                if (this.machine == IL_MACHINE_TASK && this.taskHasValue) {
                    this.taskReturns.append(IlTaskReturn(retSlot, xmlLine(stmt), xmlColumn(stmt)))
                }
                this.emitReturn(true, retSlot)
            }
            return
        }

        AstNodeCategory.StmtExprStmt -> {
            val expr: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Expr)
            if (xmlKind(expr) == AstNodeCategory.ExprCall) {
                this.call(-1, expr)
                return
            }
            // A read with no destination: keep it visible rather than dropping it.
            this.unsupported("expression statement")
            return
        }

        AstNodeCategory.StmtBlock -> {
            // The parser's block: a scope of its own - unless it is the construction a
            // parenthesized `return` desugars to, which collapses to the return
            // (`lowerCtorBlock`).
            if (this.lowerCtorBlock(stmt)) {
                return
            }
            this.lowerBranch(xmlChildPtr(stmt, AstNodeKind.Body))
            return
        }

        AstNodeCategory.StmtIf -> {
            this.lowerIf(stmt)
            return
        }

        AstNodeCategory.StmtWhile -> {
            this.lowerWhile(stmt)
            return
        }

        AstNodeCategory.StmtBreak, AstNodeCategory.StmtContinue -> {
            // A jump to the innermost loop's end, or to its condition. Sema is the only place
            // that checks the legality: a parser's statement outside every loop is not a
            // program that got this far.
            var target: Str = this.breakTo
            if (xmlKind(stmt) == AstNodeCategory.StmtContinue) {
                target = this.continueTo
            }
            if (target != "") {
                this.emit(IlOpKind.Goto, ilOps1(this.labelIndex(target)))
                return
            }
            this.unsupported("structured statement reached the IL")
            return
        }

        AstNodeCategory.StmtYield -> {
            // A machine's suspension (`LinearFormMachine.kt`); in any other body it is not
            // a program that got this far.
            if (this.machine != 0 && this.lowerYield(stmt)) {
                return
            }
            if (this.machine == IL_MACHINE_TASK) {
                this.unsupported(
                    "suspend: a body that both yields and awaits is not supported (a `yield` returns to the consumer, an await to the scheduler: one body cannot be lowered as both)"
                )
                return
            }
        }
    }
    this.unsupported("statement")
}

// The end of a path: `retSlot` the value returned when `hasValue`, a slot or a literal's
// operand. A machine's body ends its paths through the instance instead (`machineReturn`,
// LinearFormMachine.kt).
fun IlExtractor.emitReturn(hasValue: Bool, retSlot: Int): Unit {
    if (this.machine == IL_MACHINE_TASK) {
        // A task answers by its `result` field, and finishes with `tasksFinish()`.
        if (hasValue && this.taskHasValue) {
            this.emit(IlOpKind.SetVar, ilOps2(this.taskResultSlot, retSlot))
        }
        this.taskCompletion()
        return
    }
    if (this.machine != 0) {
        if (hasValue && this.machine == IL_MACHINE_YIELD) {
            // A machine that yields answers its values by `yield`; one a `return` carries has
            // nowhere to go, and dropping it would hide a mistake. Every valued path meets
            // here - the constructor sugar's among them (`lowerCtorBlock`).
            this.unsupported(
                "yield: a `return` with a value in a machine that yields: the value has nowhere to go - `yield` it, or write `return` to finish the machine"
            )
            return
        }
        this.machineReturn(hasValue, retSlot)
        return
    }
    if (!hasValue) {
        this.emit(IlOpKind.ReturnVoid, List<Int>())
    } else {
        this.emit(IlOpKind.Return, ilOps1(retSlot))
    }
}

// Whether the statement is a `for` template's element binding that lowered to its slot: the
// binding shape (`semaForElementSlot`), the merge the *enclosing* list recorded for the loop
// (the loop is a statement there; the body's own scope holds the merges of loops nested in
// it), and the variable bound in the loop body to the slot its machine's step fills
// (`bindLoopElement`). Read at the body's level, the merge is never found, and every
// iteration copies its element into a second slot of the variable's name.
fun IlExtractor.isElementBinding(stmt: *AstXmlNode): Bool {
    val itemName: Str = semaForElementSlot(stmt)
    val loopName: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
    if (itemName == "" || this.elements.size() < 2) {
        return false
    }
    val merges: *Dictionary<Str, Str> = *this.elements[this.elements.size()-2]
    val merged: *Str = merges.getPtr(itemName)
    if (merged == null || * merged != loopName) {
        return false
    }
    val slot: Int = this.scopeSlot(itemName)
    return slot >= 0 && this.scopeSlot(loopName) == slot
}

// Whether an expression answers nothing (`Unit`): a declared `Unit` result, or one of the
// two builtins the emitter lowers with no value at all (`print`/`println`). `flat` keeps a
// void call in place (`exprIsVoidCall`), so the extractor sees it here.
fun IlExtractor.isUnitValue(expr: *AstXmlNode): Bool {
    if (exprIsVoidCall(expr)) {
        return true
    }
    val proven: AstXmlNode = this.valueType(expr)
    if (xmlIsEmpty(proven)) {
        return false
    }
    return ilTypeText(proven) == "Unit"
}

// The check (impl_specs/linear-form-plan.md, step 1) for a value stored into a place whose
// type the frame names - an assignment's target, a declaration's written type (`lowerOneDecl`):
// the value against the place's own type, reported where the store stands. The rules' answer
// for the value is asked once here; a place the rules cannot name is not compared.
fun IlExtractor.tcCheckValue(value: *AstXmlNode, wanted: AstXmlNode, line: Int, column: Int): Unit {
    if (xmlIsEmpty(wanted)) {
        return
    }
    val given: AstXmlNode = this.exprType(value)
    if (semArgumentReaches(this.fn.decl, wanted, given, this.fn.facts.types, this.fn.typeParams)) {
        return
    }
    val givenText: Str = semaTypeText(given)
    val givenArticle: Str = tcArticleText(given)
    val wantedText: Str = semaTypeText(wanted)
    val wantedArticle: Str = tcArticleText(wanted)
    tcReport(
        this.out.file, line, column,
        `the value is @givenArticle @givenText and the target is @wantedArticle @wantedText`
    )
}

fun IlExtractor.assign(stmt: *AstXmlNode, target: *AstXmlNode, value: *AstXmlNode): Unit {
    val op: Str = xmlAttr(stmt, AstNodeAttributeKind.Op)
    if (isCompoundAssignOp(op)) {
        // The raw compound form travels: the emitter resolves `+=` against a `plusAssign`
        // declaration before folding to the binary (`IlEmit`'s `+=` arm).
        this.assignCompound(target, op, value)
        return
    }
    val targetKind: AstNodeCategory = xmlKind(target)
    when (targetKind) {
        AstNodeCategory.ExprName -> {
            val name: Str = xmlAttr(target, AstNodeAttributeKind.Name)
            // A write to a captured variable writes the closure's field - unless a local or
            // a parameter has the name in scope, which is then what the name says.
            if (this.fn.captures.has(name) && this.scopeSlot(name) < 0) {
                this.emit(
                    IlOpKind.SetField, ilOps3(
                        this.selfSlot, this.poolIndex(name),
                        this.operandOf(value)
                    )
                )
                return
            }
            // A parameter of handle type is its *pointee* for a plain assignment as well:
            // `out = x` on an `out: *T` writes through the pointer - the short spelling of
            // `*out = x`, the same place-ness `out += x` gives a handle below, and the one
            // `p.x` already reads with ("Automatic dereference": a handle in a position
            // whose type is known is the value it denotes). A value that is itself the
            // handle type still rebinds the borrow, so the guard compares the pointee. The
            // name must *be* the parameter's: a local of the same name (`var expected:
            // AstXmlNode` in a function of an `expected: *AstXmlNode`) is the target.
            val slot: Int = this.varIndex(name)
            var handleAt: Int = 0
            while (handleAt < this.fn.paramNames.size() && slot >= 0
                && this.out.vars[slot].kind == IlVarKind.Argument
            ) {
                if (this.fn.paramNames[handleAt] == name) {
                    val paramType: AstXmlNode = this.fn.paramTypes[handleAt]
                    val paramKind: AstNodeCategory = xmlKind(paramType)
                    if (paramKind == AstNodeCategory.TypePointer
                        || paramKind == AstNodeCategory.TypeReference
                    ) {
                        val pointee: AstXmlNode = semPointee(paramType)
                        val valueType: AstXmlNode = this.exprType(value)
                        if (!xmlIsEmpty(pointee) && !xmlIsEmpty(valueType)
                            && ilTypeText(pointee) == ilTypeText(valueType)
                        ) {
                            this.emit(
                                IlOpKind.Store, ilOps2(
                                    this.operandOf(target), this.operandOf(value)
                                )
                            )
                            return
                        }
                    }
                    break
                }
                handleAt++
            }
            if (slot >= 0) {
                // At the statement's position, where the lowered assignment stood.
                this.intoAt(slot, value)
                return
            }
            // A lambda written into a static converts into the static's declared type, as one
            // written into a local converts into the local's (`into(slot, ...)` hands the
            // slot's type over): that type is where an omitted parameter type comes from.
            if (xmlKind(value) == AstNodeCategory.ExprLambda) {
                val staticType: AstXmlNode = this.staticTypeNode(name)
                if (!xmlIsEmpty(staticType)) {
                    val temp: Int = this.freshSlotText("?")
                    this.lambdaOf(value, temp, staticType, xmlEmptyNode())
                    this.emit(IlOpKind.SetStatic, ilOps2(this.poolIndex(name), temp))
                    return
                }
            }
            this.emit(IlOpKind.SetStatic, ilOps2(this.poolIndex(name), this.operandOf(value)))
            return
        }

        AstNodeCategory.ExprMember -> {
            val lhs: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Receiver)
            val fieldName: Str = xmlAttr(target, AstNodeAttributeKind.Name)
            if (this.isTypeBase(lhs)) {
                val baseText: Str = this.baseText(lhs)
                this.emit(
                    IlOpKind.SetStatic, ilOps2(
                        this.poolIndex(`@baseText.@fieldName`),
                        this.operandOf(value)
                    )
                )
                return
            }
            // The receiver is extracted first - a slot's number is its creation order, and
            // the numbering is emission (`expected.cpp.out` compares it byte for byte).
            // A store through an index read (`span[i].f = v`) lands in the getter's
            // temporary - the read is a value (specs/functions.md) - so the write is lost,
            // and the check speaks before the lowering builds it.
            if (xmlKind(lhs) == AstNodeCategory.ExprIndex && this.isOperatorIndex(lhs)) {
                this.tcReportIndexTemp(lhs, target, `this store writes a temporary`)
            }
            val recvSlot: Int = this.receiverOf(lhs)
            // The value read into the position's own type, when the rules cannot name the
            // value and the position can: `e = listOf()` on a `List<Int>` field - no
            // argument and no written type argument names the element, so the call's
            // rules-type is empty, and the field is the element type's only source. Left to
            // the generic path the call would spell the literal as the native the
            // declaration names, typed by the declaration's own `List<T>`, which no frame
            // can spell. Gated to the literal - asked of the declaration the call resolves
            // to (`ilCallIsListLiteral`), never of its spelling - because a value the rules
            // cannot name otherwise (a machine's own `?`-typed result among them) stays as
            // it is.
            var fieldSlot: Int = -1
            if (xmlKind(value) == AstNodeCategory.ExprCall
                && xmlIsEmpty(this.exprType(value))
                && this.ilCallIsListLiteral(value)
            ) {
                val fieldType: AstXmlNode = this.exprType(target)
                if (!xmlIsEmpty(fieldType) && this.ilCallIsListLiteral(value)) {
                    fieldSlot = this.freshSlot(ilTypeText(fieldType), fieldType)
                    this.intoAt(fieldSlot, value)
                }
            }
            if (fieldSlot < 0) {
                fieldSlot = this.operandOf(value)
            }
            // `ui.sheet = null`: the field's type is the place's, and the null takes it.
            this.ilTypeNullOperand(value, target, fieldSlot)
            this.emit(
                IlOpKind.SetField, ilOps3(
                    recvSlot, this.poolIndex(fieldName),
                    fieldSlot
                )
            )
            return
        }

        AstNodeCategory.ExprIndex -> {
            // The receiver, the index, then the value: a slot's number is its creation
            // order, and the emission compares the numbering byte for byte.
            this.noteIndex(target)
            val storeBase: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Receiver)
            val storeIndex: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Index)
            val storeRecv: Int = this.receiverOf(storeBase)
            val storeAt: Int = this.operandOf(storeIndex)
            val storeVal: Int = this.operandOf(value)
            this.ilTypeElementStore(xmlChildPtr(target, AstNodeKind.Receiver), value, storeVal)
            var storeTypes: List<Int> = List<Int>()
            storeTypes.append(this.operandType(storeRecv, storeBase))
            storeTypes.append(this.operandType(storeAt, storeIndex))
            storeTypes.append(this.operandType(storeVal, value))
            val storeSet: Int = this.indexOperatorRecord("set", storeRecv, storeBase, 2, storeTypes)
            var storeGet: Int = -1
            if (storeSet < 0) {
                storeGet = this.indexOperatorRecord("get", storeRecv, storeBase, 1, storeTypes)
            }
            this.emit(
                IlOpKind.SetIndex, ilOps5(
                    storeRecv, storeAt, storeVal, storeSet, storeGet
                )
            )
            return
        }

        AstNodeCategory.ExprDeref -> {
            // `*p = v`.
            this.emit(
                IlOpKind.Store, ilOps2(
                    this.operandOf(xmlChildPtr(target, AstNodeKind.Operand)),
                    this.operandOf(value)
                )
            )
            return
        }
    }
    this.unsupported("assignment target")
}

// `x op= v` (and `x++`/`x--`, the parser's `x += 1`/`x -= 1`): the target's place is located
// once, its value read out of it, folded and written back through it - so an index with a
// side effect runs once and a write cannot land in a copy.
fun IlExtractor.assignCompound(target: *AstXmlNode, op: Str, value: *AstXmlNode): Unit {
    // The binary op the fold paths use (`+=` folded to `+`); the local-slot path keeps
    // the raw form so the emitter can resolve `plusAssign` first.
    val binOp: Str = compoundBinaryOp(op)
    val targetKind: AstNodeCategory = xmlKind(target)
    when (targetKind) {
        AstNodeCategory.ExprName -> {
            val name: Str = xmlAttr(target, AstNodeAttributeKind.Name)
            // A captured variable lives in the closure's object: read and write its field -
            // unless a local or a parameter has the name in scope.
            if (this.fn.captures.has(name) && this.scopeSlot(name) < 0) {
                val base: Int = this.selfSlot
                val field: Int = this.poolIndex(name)
                val current: Int = this.readField(target, base, field)
                this.emit(
                    IlOpKind.SetField,
                    ilOps3(base, field, this.fold(current, binOp, value, target))
                )
                return
            }
            // A parameter of handle type is its *pointee* for a compound assignment:
            // `out += x` on an `out: *Str` reads and writes through the pointer - the
            // short spelling of `*out += x`, the same read-through every value position
            // gives a handle, and the one that keeps `+` meaning the pointee's operator
            // rather than pointer arithmetic the language does not have. The name must be
            // the parameter's own (`assign`'s rule).
            val named: Int = this.varIndex(name)
            var handleAt: Int = 0
            while (handleAt < this.fn.paramNames.size() && named >= 0
                && this.out.vars[named].kind == IlVarKind.Argument
            ) {
                if (this.fn.paramNames[handleAt] == name) {
                    val paramType: AstXmlNode = this.fn.paramTypes[handleAt]
                    val paramKind: AstNodeCategory = xmlKind(paramType)
                    if (paramKind == AstNodeCategory.TypePointer
                        || paramKind == AstNodeCategory.TypeReference
                    ) {
                        // `p += x` with a matching `plusAssign` for the pointee: the
                        // in-place call, spelled as the member call `p.plusAssign(x)` so
                        // the emitter's own native resolution adapts the pointer receiver
                        // (the `out.append(ch)` precedent) and C++ binds the reference.
                        if (op == "+=" && this.fn.plusAssignParams.has(name)) {
                            // The synthetic `p.plusAssign(x)`: children carry their roles by
                            // name (`attach`'s rename idiom), because `call` reads them by
                            // role - Callee, Receiver, Arg.
                            var recvPA: AstXmlNode = *target
                            recvPA.name = AstNodeKind.Receiver
                            var calleePA: AstXmlNode = AstXmlNode(
                                AstNodeKind.Expr, AstNodeCategory.ExprMember,
                                List<AstNodeAttribute>(), Array<AstXmlNode>()
                            )
                            calleePA.attributes.append(
                                AstNodeAttribute(AstNodeAttributeKind.Name, "plusAssign")
                            )
                            xmlAddChild(calleePA, recvPA)
                            var callPA: AstXmlNode = AstXmlNode(
                                AstNodeKind.Expr, AstNodeCategory.ExprCall,
                                List<AstNodeAttribute>(), Array<AstXmlNode>()
                            )
                            calleePA.name = AstNodeKind.Callee
                            xmlAddChild(callPA, calleePA)
                            var argPA: AstXmlNode = *value
                            argPA.name = AstNodeKind.Arg
                            xmlAddChild(callPA, argPA)
                            this.call(-1, *callPA)
                            return
                        }
                        // The temp and the fold type as the *pointee*: a deref-shaped node
                        // of the target is what infers that (`*p`'s type), the same node
                        // form the explicit deref path builds.
                        var pointee: AstXmlNode = AstXmlNode(
                            AstNodeKind.Expr, AstNodeCategory.ExprDeref,
                            List<AstNodeAttribute>(), Array<AstXmlNode>()
                        )
                        xmlAddChild(pointee, *target)
                        val pointer: Int = this.operandOf(target)
                        val current: Int = this.freshValueSlot(*pointee)
                        this.emit(IlOpKind.Deref, ilOps2(current, pointer))
                        this.emit(IlOpKind.Store, ilOps2(pointer, this.fold(current, binOp, value, *pointee)))
                        return
                    }
                    break
                }
                handleAt++
            }
            // A local slot *is* the place: `i = i + 1` is one instruction.
            val slot: Int = this.varIndex(name)
            if (slot >= 0) {
                // The native `plusAssign` first (the emitter's `+=` arm), else the record
                // of the binary the compound folds to: the emitter spells the compound
                // forms from that record.
                val compoundValue: Int = this.operandOf(value)
                var compoundRecord: Int = -1
                if (op == "+=") {
                    compoundRecord = this.plusAssignRecord(slot, compoundValue, value)
                }
                if (compoundRecord < 0) {
                    compoundRecord = this.operatorRecord(binOp, slot, slot, target, compoundValue, value)
                }
                this.emit(
                    IlOpKind.BinaryOp, ilOps5(
                        slot, this.poolIndex(op), slot, compoundValue, compoundRecord
                    )
                )
                return
            }
            // A file-level `var` lives in static storage: read, fold, write back through the name.
            val staticName: Int = this.poolIndex(name)
            val current: Int = this.readStatic(target, staticName)
            this.emit(
                IlOpKind.SetStatic,
                ilOps2(staticName, this.fold(current, binOp, value, target))
            )
            return
        }

        AstNodeCategory.ExprMember -> {
            val lhs: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Receiver)
            val fieldName: Str = xmlAttr(target, AstNodeAttributeKind.Name)
            if (this.isTypeBase(lhs)) {
                val baseText: Str = this.baseText(lhs)
                val field: Int = this.poolIndex(`@baseText.@fieldName`)
                val current: Int = this.readStatic(target, field)
                this.emit(IlOpKind.SetStatic, ilOps2(field, this.fold(current, binOp, value, target)))
                return
            }
            // The base is located once; the read and the write both name the field on it.
            // A compound store through an index read (`span[i].x += 1`) loses the fold the
            // same way a plain one loses the write: the read and the write land on the
            // getter's temporary, and the check speaks.
            if (xmlKind(lhs) == AstNodeCategory.ExprIndex && this.isOperatorIndex(lhs)) {
                this.tcReportIndexTemp(lhs, target, `this store writes a temporary`)
            }
            val base: Int = this.receiverOf(lhs)
            val field: Int = this.poolIndex(fieldName)
            val current: Int = this.readField(target, base, field)
            this.emit(IlOpKind.SetField, ilOps3(base, field, this.fold(current, binOp, value, target)))
            return
        }

        AstNodeCategory.ExprIndex -> {
            // The base and the index are evaluated once, into operands the read and the write share.
            this.noteIndex(target)
            val indexBase: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Receiver)
            val indexAt: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Index)
            val base: Int = this.receiverOf(indexBase)
            val index: Int = this.operandOf(indexAt)
            val current: Int = this.freshValueSlot(target)
            var readTypes: List<Int> = List<Int>()
            readTypes.append(this.operandType(base, indexBase))
            readTypes.append(this.operandType(index, indexAt))
            val readGet: Int = this.indexOperatorRecord("get", base, indexBase, 1, readTypes)
            this.emit(
                IlOpKind.GetIndex, ilOps4(
                    current, base, index, readGet
                )
            )
            val folded: Int = this.fold(current, binOp, value, target)
            var writeTypes: List<Int> = List<Int>()
            writeTypes.append(this.operandType(base, indexBase))
            writeTypes.append(this.operandType(index, indexAt))
            writeTypes.append(this.out.vars[folded].typeIndex)
            this.emit(
                IlOpKind.SetIndex, ilOps5(
                    base, index, folded,
                    this.indexOperatorRecord("set", base, indexBase, 2, writeTypes),
                    readGet
                )
            )
            return
        }

        AstNodeCategory.ExprDeref -> {
            // `*p += 1`: the pointer *is* the place; the load and the store both go through it.
            val pointer: Int = this.operandOf(xmlChildPtr(target, AstNodeKind.Operand))
            val current: Int = this.freshValueSlot(target)
            this.emit(IlOpKind.Deref, ilOps2(current, pointer))
            this.emit(IlOpKind.Store, ilOps2(pointer, this.fold(current, binOp, value, target)))
            return
        }
    }
    this.unsupported("compound assignment target")
}

// The current value of a field, as one instruction; the base is the one the write uses.
fun IlExtractor.readField(whole: *AstXmlNode, base: Int, field: Int): Int {
    val slot: Int = this.freshValueSlot(whole)
    this.emit(IlOpKind.GetField, ilOps3(slot, base, field))
    return slot
}

fun IlExtractor.readStatic(whole: *AstXmlNode, name: Int): Int {
    val slot: Int = this.freshValueSlot(whole)
    this.emit(IlOpKind.GetStatic, ilOps2(slot, name))
    return slot
}

// `current <op> value`, in a slot of the target's own type.
fun IlExtractor.fold(current: Int, op: Str, value: *AstXmlNode, whole: *AstXmlNode): Int {
    val slot: Int = this.freshValueSlot(whole)
    val right: Int = this.operandOf(value)
    this.emit(
        IlOpKind.BinaryOp, ilOps5(
            slot, this.poolIndex(op), current, right,
            this.operatorRecord(op, slot, current, whole, right, value)
        )
    )
    return slot
}

// A slot for the value of `e`, typed the way `valueOf` types its slots.
fun IlExtractor.freshValueSlot(e: *AstXmlNode): Int {
    val typeNode: AstXmlNode = this.valueType(e)
    return this.freshSlot(this.slotTypeText(typeNode), typeNode)
}

// The type of the value in `slot`, which came from `e`: a place already carries one, so the
// common operand costs a lookup; anything untyped is the rules' expensive question.
fun IlExtractor.operandValueType(slot: Int, e: *AstXmlNode): AstXmlNode {
    val carried: AstXmlNode = ilVarType(this.out, slot)
    if (!xmlIsEmpty(carried)) {
        return carried
    }
    return this.exprType(e)
}

// One operand of a binary operation: read through the handle it is, because the operation
// is on *values* (`out + separator` with `separator: *Str` is `out + *separator`; the
// `*T -> T` row of impl_specs/linear-il.md). A handle against a different type, or against
// `null`, is left alone.
fun IlExtractor.binaryOperand(me: *AstXmlNode, other: *AstXmlNode, slot: Int): Int {
    if (xmlKind(me) == AstNodeCategory.ExprNullLit) {
        // `null` is typed from the position it stands in (`ilTypeNullOperand`), but it has
        // no pointee *value* to read through - the one operand the handle rule never
        // touches, typed or not.
        return slot
    }
    val mine: AstXmlNode = this.operandValueType(slot, me)
    if (xmlIsEmpty(mine) || !ilIsHandleType(mine)) {
        return slot
    }
    if (xmlIsRawPtrType(mine)) {
        // A raw pointer has no pointee *value* to read through (`void` has none): two
        // `RawPtr`s compare as the pointers they are, the C++ the emitter writes.
        return slot
    }
    val theirs: AstXmlNode = this.exprType(other)
    if (xmlIsEmpty(theirs)) {
        return slot
    }
    val pointee: AstXmlNode = semPointee(mine)
    val otherValue: AstXmlNode = semPointee(theirs)
    if (xmlIsEmpty(pointee) || xmlIsEmpty(otherValue)
        || ilTypeText(pointee) != ilTypeText(otherValue)
    ) {
        return slot
    }
    return this.readThrough(pointee, slot)
}

// The value `expr` produces, as an operand: a frame slot, a literal (a negative operand),
// or - when the position holds more than a name - a slot the extractor synthesizes.
fun IlExtractor.operandOf(expr: *AstXmlNode): Int {
    val kind: AstNodeCategory = xmlKind(expr)
    when (kind) {
        AstNodeCategory.ExprStrLit -> {
            // The source's literal, pooled for the string table as it is lowered
            // (`IlBody.sourceLiterals`), then riding the instruction as any constant does.
            val text: Str = xmlAttr(expr, AstNodeAttributeKind.Text)
            this.out.sourceLiterals.append(text)
            return this.literalOperand(text)
        }

        AstNodeCategory.ExprIntLit, AstNodeCategory.ExprFloatLit, AstNodeCategory.ExprCharLit -> {
            // A literal in a value position rides the instruction as an operand: the pool holds
            // the token's own text, so a backend prints `i > 0` and not a slot.
            return this.literalOperand(xmlAttr(expr, AstNodeAttributeKind.Text))
        }

        AstNodeCategory.ExprBoolLit -> {
            return this.literalOperand(xmlAttr(expr, AstNodeAttributeKind.Value))
        }

        AstNodeCategory.ExprNullLit -> {
            // `null`'s spelling depends on the expected type, which only the destination slot's
            // type states for certain - so it is materialised, untyped, and the backend inlines it.
            val slot: Int = this.freshSlotText("?")
            this.emit(IlOpKind.SetVar_Null, ilOps1(slot))
            return slot
        }

        AstNodeCategory.ExprName -> {
            return this.nameOf(expr)
        }

        AstNodeCategory.ExprMember, AstNodeCategory.ExprIndex,
        AstNodeCategory.ExprCall, AstNodeCategory.ExprBinary,
        AstNodeCategory.ExprUnary, AstNodeCategory.ExprRef,
        AstNodeCategory.ExprDeref, AstNodeCategory.ExprCopy -> {
            // The parser's expression, as deep as it was written (`lowerValue`).
            return this.lowerValue(expr)
        }

        AstNodeCategory.ExprLambda -> {
            return this.lambdaOf(expr, -1, xmlEmptyNode(), xmlEmptyNode())
        }

        AstNodeCategory.ExprGenericName -> {
            this.unsupported("type name in a value position")
            return this.freshSlotText("?")
        }
    }
    this.unsupported("expression")
    return this.freshSlotText("?")
}

// A null literal compared against a typed operand: the placeholder slot takes the other
// side's type, so the instruction reads over two typed slots instead of a `?` (the
// comparison is over handles of one shape - `ui.window != null` is `RawPtr != RawPtr`). The
// C++ is unchanged: the slot still folds at its use (`ilFolded`), where the destination
// spells the null.
fun IlExtractor.ilTypeNullOperand(me: *AstXmlNode, other: *AstXmlNode, slot: Int): Unit {
    if (xmlKind(me) != AstNodeCategory.ExprNullLit || slot < 0 || slot >= this.out.vars.size()) {
        return
    }
    if (!xmlIsEmpty(ilVarType(this.out, slot))) {
        return
    }
    val theirs: AstXmlNode = this.exprType(other)
    if (xmlIsEmpty(theirs) || !ilIsHandleType(theirs)) {
        return
    }
    this.setSlotType(slot, theirs)
}

// The element of a one-argument generic (`List<Step>` is `Step`): the type a fill
// argument fills and an index store writes. A generic with more arguments
// (`Dictionary<K, V>`) names no single element and answers empty.
fun ilGenericElementOf(built: AstXmlNode): AstXmlNode {
    if (xmlKind(built) != AstNodeCategory.TypeGeneric) {
        return xmlEmptyNode()
    }
    val args: List<AstXmlNode> = xmlChildren(built, AstNodeKind.TypeArg)
    if (args.size() != 1) {
        return xmlEmptyNode()
    }
    return args[0]
}

// Whether `arg` is a bare function *name* - a reference, not a local and not a capture:
// the shape the type rules cannot answer for itself.
fun IlExtractor.ilIsFunctionRef(arg: *AstXmlNode): Bool {
    if (xmlKind(arg) != AstNodeCategory.ExprName) {
        return false
    }
    val nameText: Str = xmlAttr(arg, AstNodeAttributeKind.Name)
    return this.varIndex(nameText) < 0 && !this.fn.captures.has(nameText)
}

// A construction's fill argument (`List<Step>(4, twice)`) stands where an *element* does:
// the constructed type names the element, and a function-name reference takes it when the
// position itself declared nothing (a native template's parameters are in no table the
// extractor reads). The slot still folds at its use, so the C++ is the name spelled where
// it always was.
fun IlExtractor.ilTypeElementFill(callee: *AstXmlNode, arg: *AstXmlNode, slot: Int): Unit {
    if (slot < 0 || slot >= this.out.vars.size() || !xmlIsEmpty(ilVarType(this.out, slot))) {
        return
    }
    if (!this.ilIsFunctionRef(arg)) {
        return
    }
    val element: AstXmlNode = ilGenericElementOf(this.calleeToType(callee))
    if (xmlIsEmpty(element) || xmlIsEmpty(this.ilCallableOf(element))) {
        return
    }
    this.setSlotType(slot, element)
}

// `table[i] = plusOne`: the stored value fills an element, and the receiver's type names
// it (`List<Step>` is `Step`) - the same source the fill argument's rule reads.
fun IlExtractor.ilTypeElementStore(recv: *AstXmlNode, value: *AstXmlNode, slot: Int): Unit {
    if (slot < 0 || slot >= this.out.vars.size() || !xmlIsEmpty(ilVarType(this.out, slot))) {
        return
    }
    if (!this.ilIsFunctionRef(value)) {
        return
    }
    val element: AstXmlNode = ilGenericElementOf(this.exprType(recv))
    if (xmlIsEmpty(element) || xmlIsEmpty(this.ilCallableOf(element))) {
        return
    }
    this.setSlotType(slot, element)
}

// Writes `e` into `slot`, one instruction per operation: a value the lowering produces is
// one operation deep. In a body lowered from the syntax the ops are written at `e`'s own
// position - a receiver that is a call, an argument that is one (`m.toList().size()`): the
// nested `into`s each take their node's and give the position back - so a report the
// spelling makes of one names the expression it was read from. A synthesized node carries no
// position (0), and the position stands.
fun IlExtractor.into(slot: Int, e: *AstXmlNode): Unit {
    if (xmlLine(e) <= 0) {
        this.intoAt(slot, e)
        return
    }
    val line: Int = this.line
    val column: Int = this.col
    this.at(xmlLine(e), xmlColumn(e))
    this.intoAt(slot, e)
    this.at(line, column)
}

fun IlExtractor.intoAt(slot: Int, e: *AstXmlNode): Unit {
    if (exprIsShortCircuit(e)) {
        // A short-circuit in a value position: its operands are evaluated conditionally, so
        // it is the jump shape, written into the slot (`lowerShortCircuit`).
        this.emit(IlOpKind.SetVar, ilOps2(slot, this.lowerShortCircuit(e)))
        return
    }
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprStrLit -> {
            // Pooled for the string table as it is lowered (`IlBody.sourceLiterals`); the
            // lowering's own literals never come here.
            val text: Str = xmlAttr(e, AstNodeAttributeKind.Text)
            this.out.sourceLiterals.append(text)
            this.emit(IlOpKind.SetVar, ilOps2(slot, this.literalOperand(text)))
            return
        }

        AstNodeCategory.ExprIntLit, AstNodeCategory.ExprFloatLit, AstNodeCategory.ExprCharLit -> {
            this.emit(
                IlOpKind.SetVar,
                ilOps2(slot, this.literalOperand(xmlAttr(e, AstNodeAttributeKind.Text)))
            )
            return
        }

        AstNodeCategory.ExprBoolLit -> {
            this.emit(
                IlOpKind.SetVar,
                ilOps2(slot, this.literalOperand(xmlAttr(e, AstNodeAttributeKind.Value)))
            )
            return
        }

        AstNodeCategory.ExprNullLit -> {
            this.emit(IlOpKind.SetVar_Null, ilOps1(slot))
            return
        }

        AstNodeCategory.ExprName -> {
            this.emit(IlOpKind.SetVar, ilOps2(slot, this.nameOf(e)))
            return
        }

        AstNodeCategory.ExprMember -> {
            val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
            val fieldName: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            if (this.isTypeBase(lhs)) {
                val baseText: Str = this.baseText(lhs)
                this.emit(
                    IlOpKind.GetStatic,
                    ilOps2(slot, this.poolIndex(`@baseText.@fieldName`))
                )
                return
            }
            // The check (impl_specs/linear-form-plan.md, step 1): a member the receiver's
            // own type does not declare.
            if (semCheckTypes()) {
                this.tcCheckMemberRead(lhs, fieldName, e)
            }
            this.emit(IlOpKind.GetField, ilOps3(slot, this.receiverOf(lhs), this.poolIndex(fieldName)))
            return
        }

        AstNodeCategory.ExprIndex -> {
            this.noteIndex(e)
            val readBase: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
            val readIndex: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Index)
            val readRecv: Int = this.receiverOf(readBase)
            val readAt: Int = this.operandOf(readIndex)
            var types: List<Int> = List<Int>()
            types.append(this.operandType(readRecv, readBase))
            types.append(this.operandType(readAt, readIndex))
            this.emit(
                IlOpKind.GetIndex, ilOps4(
                    slot, readRecv, readAt,
                    this.indexOperatorRecord("get", readRecv, readBase, 1, types)
                )
            )
            return
        }

        AstNodeCategory.ExprBinary -> {
            val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Lhs)
            val rhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Rhs)
            val opText: Str = xmlAttr(e, AstNodeAttributeKind.Op)
            val leftSlot: Int = this.operandOf(lhs)
            val rightSlot: Int = this.operandOf(rhs)
            if (opText == "==" || opText == "!=") {
                this.ilTypeNullOperand(lhs, rhs, leftSlot)
                this.ilTypeNullOperand(rhs, lhs, rightSlot)
            }
            // Before the handle operands are read through (`binaryOperand`): the operands'
            // own slots are what the frame typed, and the rule reads a handle itself.
            this.typeBinaryFromOperands(slot, opText, leftSlot, lhs, rightSlot, rhs)
            val left: Int = this.binaryOperand(lhs, rhs, leftSlot)
            val right: Int = this.binaryOperand(rhs, lhs, rightSlot)
            this.emit(
                IlOpKind.BinaryOp, ilOps5(
                    slot, this.poolIndex(opText), left, right,
                    this.operatorRecord(opText, slot, left, lhs, right, rhs)
                )
            )
            return
        }

        AstNodeCategory.ExprUnary -> {
            this.emit(
                IlOpKind.UnaryOp, ilOps3(
                    slot, this.poolIndex(xmlAttr(e, AstNodeAttributeKind.Op)),
                    this.operandOf(xmlChildPtr(e, AstNodeKind.Operand))
                )
            )
            return
        }

        AstNodeCategory.ExprRef -> {
            val operand: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Operand)
            if (this.isBoxedConstruction(operand)) {
                // `&Ctor(args)` is one box built in place: the construction's own
                // destination is the `&C` slot, which the backend spells
                // `makeRef<C>(args...)`. No temporary, so no destructor runs on one.
                this.call(slot, this.asConstruction(operand))
                return
            }
            this.emit(IlOpKind.Box, ilOps2(slot, this.boxSource(operand)))
            return
        }

        AstNodeCategory.ExprDeref -> {
            // `*x` is the address of what `x` denotes: of a value's own storage (or `&name`), of a
            // counted reference's pointee (`.get()`), or the load through a raw pointer. A place that
            // is a chain already *is* its address, so it is copied; other forms are read first.
            val operand: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Operand)
            val operandName: Str = xmlAttr(operand, AstNodeAttributeKind.Name)
            if (xmlKind(operand) == AstNodeCategory.ExprName && this.isStaticName(operandName)) {
                // A file-level static is not a frame slot, so its address is its own instruction -
                // writing it into a slot first would take the address of a copy.
                this.emit(IlOpKind.GetStaticAddr, ilOps2(slot, this.poolIndex(operandName)))
                return
            }
            if ((xmlKind(operand) == AstNodeCategory.ExprMember
                        || xmlKind(operand) == AstNodeCategory.ExprIndex
                        || xmlKind(operand) == AstNodeCategory.ExprDeref)
                && !this.isHandleExpr(operand)
                && !this.isOperatorIndex(operand)
            ) {
                // A chain that is a place: the address *is* the place slot. (A call's result is not a
                // place.) A deref's slot is the pointer it reads through (`receiverOf`), so `*(*p)`
                // is `p` - never the address of a copy of the pointee, which is what an argument
                // converted to a `*T` parameter used to build. An operator index is not a place:
                // the value slot below is addressed instead.
                this.emit(IlOpKind.SetVar, ilOps2(slot, this.receiverOf(operand)))
                return
            }
            this.emit(IlOpKind.Deref, ilOps2(slot, this.valueOf(operand)))
            return
        }

        AstNodeCategory.ExprCopy -> {
            this.emit(IlOpKind.CopyValue, ilOps2(slot, this.operandOf(xmlChildPtr(e, AstNodeKind.Operand))))
            return
        }

        AstNodeCategory.ExprCall -> {
            this.call(slot, e)
            return
        }

        AstNodeCategory.ExprLambda -> {
            // A lambda whose value is dropped still constructs its class; a destination with a
            // type (`val f: F = lambda`) states the callable type it converts into.
            this.lambdaOf(e, slot, ilVarTypeNode(this.out, slot), xmlEmptyNode())
            return
        }

        AstNodeCategory.ExprGenericName -> {
            this.unsupported("type name in a value position")
            return
        }
    }
    this.unsupported("expression")
}

// A read of a place: the value behind it, as a slot, read through `receiverOf` - so
// reading `a[i].f` borrows the element rather than copying it into a temporary. A value the
// rules could not type is typed once lowered, where the frame's question names it
// (`typeValueFromFrame`).
fun IlExtractor.valueOf(e: *AstXmlNode): Int {
    if (xmlKind(e) == AstNodeCategory.ExprName) {
        return this.nameOf(e)
    }
    val typeNode: AstXmlNode = this.valueType(e)
    val slot: Int = this.freshSlot(this.slotTypeText(typeNode), typeNode)
    this.into(slot, e)
    if (xmlIsEmpty(typeNode)) {
        this.typeValueFromFrame(slot, e)
    }
    return slot
}

// Whether an expression's *value* is already a handle (`&T`/`*T`/`PList`): such a value
// denotes storage, so it *is* the place - its address would be the address of the pointer.
fun IlExtractor.isHandleExpr(e: AstXmlNode): Bool {
    val typeNode: AstXmlNode = this.exprType(e)
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    return ilIsHandleType(typeNode)
}

// Whether a base needs an explicit address instruction: it is an inline value of a type the
// rules can name. A handle (or an unnameable type) keeps the value form.
fun IlExtractor.needsPlace(e: *AstXmlNode): Bool {
    val typeNode: AstXmlNode = this.exprType(e)
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    return !ilIsHandleType(typeNode)
}

// Whether the index's receiver is a raw pointer (`p[i]`): the element is the pointee and
// the index is a place at that address, whatever the rules can name it.
fun IlExtractor.isPointerIndex(e: *AstXmlNode): Bool {
    if (xmlKind(e) != AstNodeCategory.ExprIndex) {
        return false
    }
    val recvType: AstXmlNode = this.exprType(xmlChildPtr(e, AstNodeKind.Receiver))
    return !xmlIsEmpty(recvType) && xmlKind(recvType) == AstNodeCategory.TypePointer
}

// The type through a `typealias` (`StrView` is `Span<Char>`): a receiver pattern matches
// the alias's target, the way the emitter's `resolveAlias` does before its own match.
fun ilAliasTarget(facts: *SemFacts, typeNode: AstXmlNode): AstXmlNode {
    var current: AstXmlNode = typeNode
    var guard: Int = 0
    while (xmlKind(current) == AstNodeCategory.TypeNamed) {
        guard++
        if (guard >= 100) {
            break
        }
        val decl: *AstXmlNode = facts.types.getPtr(xmlAttr(current, AstNodeAttributeKind.Name))
        if (decl == null || decl.name != AstNodeKind.TypeAlias) {
            break
        }
        val target: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.TargetType)
        if (xmlIsEmpty(target)) {
            break
        }
        current = * target
    }
    return current
}

// Whether `e[i]` reads through an `operator get` (specs/functions.md): the result is the
// getter's *value* - a temporary - not a place into the receiver, so the address-of paths
// must not take its address. `set` needs no such check here: an index write is lowered
// base-and-index, never by taking the whole index's address.
fun IlExtractor.isOperatorIndex(e: *AstXmlNode): Bool {
    if (xmlKind(e) != AstNodeCategory.ExprIndex) {
        return false
    }
    val recvType: AstXmlNode = this.exprType(xmlChildPtr(e, AstNodeKind.Receiver))
    if (xmlIsEmpty(recvType)) {
        return false
    }
    val resolved: AstXmlNode = ilAliasTarget(this.fn.facts, recvType)
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr("get")
    if (named == null) {
        return false
    }
    for (index in named) {
        val fn: *SemFnFact = *this.fn.facts.functions[index]
        if (fn.paramCount != 1 || fn.isNative) {
            continue
        }
        if (xmlAttr(fn.decl, AstNodeAttributeKind.IsOperator) != "true") {
            continue
        }
        // Bound first: the matcher takes pointers, and `*` of a field of a pointed-to fact
        // is the copy trap (`agents.md`).
        val pattern: AstXmlNode = fn.receiver
        val params: List<Str> = fn.templateParams
        if (semaUnifyReceiver(*pattern, *resolved, *params)) {
            return true
        }
    }
    return false
}

// The report for a place rooted at an index read (`span[i].f = v`, or `f(span[i])` at a
// `*T` parameter): the read is the getter's *value* (specs/functions.md), so the store or
// the address lands on a temporary and is lost. `clause` says which; the way out is the
// span's own `atPtr(i)`, named when the receiver is a span through its aliases. The check
// speaks and the lowering goes on - the transpile fails on the report, the way the type
// checks do.
fun IlExtractor.tcReportIndexTemp(index: *AstXmlNode, at: *AstXmlNode, clause: *Str): Unit {
    if (!semCheckTypes()) {
        return
    }
    val recv: *AstXmlNode = xmlChildPtr(index, AstNodeKind.Receiver)
    val atNode: *AstXmlNode = xmlChildPtr(index, AstNodeKind.Index)
    var indexText: Str = "i"
    if (xmlKind(atNode) == AstNodeCategory.ExprIntLit) {
        indexText = xmlAttr(atNode, AstNodeAttributeKind.Text)
    } else if (xmlKind(atNode) == AstNodeCategory.ExprName) {
        indexText = xmlAttr(atNode, AstNodeAttributeKind.Name)
    }
    var way: Str = ""
    var root: Str = ""
    val resolved: AstXmlNode = ilAliasTarget(this.fn.facts, this.exprType(recv))
    if (xmlKind(resolved) == AstNodeCategory.TypeGeneric
        && xmlAttr(resolved, AstNodeAttributeKind.Name) == "Span"
    ) {
        way = `; index the place with 'atPtr(@indexText)'`
        if (xmlKind(recv) == AstNodeCategory.ExprName) {
            root = xmlAttr(recv, AstNodeAttributeKind.Name)
            way = `; index the place with '@root.atPtr(@indexText)'`
        }
    }
    if (root != "") {
        tcReport(
            this.out.file, xmlLine(at), xmlColumn(at),
            `'@root[@indexText]' is the getter's value, not a place: @clause@way`
        )
        return
    }
    tcReport(
        this.out.file, xmlLine(at), xmlColumn(at),
        `this index reads the getter's value, not a place: @clause@way`
    )
}

// The address of an inline value's storage, as one instruction: the slot holds the pointer,
// typed from the rules. A place is never a copy.
fun IlExtractor.place(
    kind: IlOpKind, baseExpr: *AstXmlNode, whole: *AstXmlNode, field: *Str,
    indexExpr: *AstXmlNode
): Int {
    val pointee: AstXmlNode = this.exprType(whole)
    var typeNode: AstXmlNode = xmlEmptyNode()
    if (!xmlIsEmpty(pointee)) {
        typeNode = ilPointerNode(pointee)
    }
    var typeText: Str = "*?"
    if (!xmlIsEmpty(typeNode)) {
        typeText = ilTypeText(typeNode)
    }
    val slot: Int = this.freshSlot(typeText, typeNode)
    val base: Int = this.receiverOf(baseExpr)
    var operands: List<Int> = ilOps2(slot, base)
    if (kind == IlOpKind.FieldAddr) {
        operands.append(this.poolIndex(field))
    } else {
        val index: Int = this.operandOf(indexExpr)
        operands.append(index)
        // The operator a read through this address would spell, asked here as everywhere.
        var types: List<Int> = List<Int>()
        types.append(this.operandType(base, baseExpr))
        types.append(this.operandType(index, indexExpr))
        operands.append(this.indexOperatorRecord("get", base, baseExpr, 1, types))
    }
    this.emit(kind, operands)
    return slot
}

// The address of a file-level static (`&ns1_names`), never a copy of it.
fun IlExtractor.staticAddr(e: AstXmlNode): Int {
    val pointee: AstXmlNode = this.exprType(e)
    var typeNode: AstXmlNode = xmlEmptyNode()
    if (!xmlIsEmpty(pointee)) {
        typeNode = ilPointerNode(pointee)
    }
    var typeText: Str = "*?"
    if (!xmlIsEmpty(typeNode)) {
        typeText = ilTypeText(typeNode)
    }
    val slot: Int = this.freshSlot(typeText, typeNode)
    val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
    this.emit(IlOpKind.GetStaticAddr, ilOps2(slot, this.poolIndex(name)))
    return slot
}

// The check for a member read (impl_specs/linear-form-plan.md, step 1): a member the
// receiver's own type does not declare is a mistake C++ used to report, in C++'s names.
// The check speaks only where the rules can name both sides: the receiver's type resolves,
// names a declared class or one of the scalars, and mentions no type parameter of the
// enclosing body (a generic body resolves at instantiation). A machine or a closure class -
// which the lowering built, and which no declaration in the program names - reports
// nothing, and so does any type the facts do not hold.
fun IlExtractor.tcCheckMemberRead(lhs: *AstXmlNode, member: *Str, at: *AstXmlNode): Unit {
    val receiverType: AstXmlNode = this.exprType(lhs)
    if (xmlIsEmpty(receiverType) || xmlKind(receiverType) == AstNodeCategory.TypeYield) {
        return
    }
    if (tcTypeMentionsAny(receiverType, this.fn.typeParams)) {
        return
    }
    // A field of the body's own class - a machine's or a closure's, which no declaration in
    // the program names - is its context's, not a mistake.
    if (!xmlIsEmpty(this.ilSelfFieldType(member))) {
        return
    }
    val recvText: Str = semaTypeText(receiverType)
    val outer: AstXmlNode = semPointee(semResolveTypeAlias(receiverType, *this.fn.facts.types))
    val kind: AstNodeCategory = xmlKind(outer)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return
    }
    val typeName: Str = xmlAttr(outer, AstNodeAttributeKind.Name)
    if (typeName.isEmpty()) {
        return
    }
    if (tcIsScalarName(typeName)) {
        tcReport(
            this.out.file, xmlLine(at), xmlColumn(at),
            `@recvText has no member '@member'`
        )
        return
    }
    val decl: *AstXmlNode = this.fn.facts.types.getPtr(typeName)
    if (decl == null) {
        return // a machine or a closure class the lowering built, or a builtin with a surface
    }
    if (tcDeclaresMember(this.fn.facts, *decl, typeName, member)) {
        return
    }
    tcReport(
        this.out.file, xmlLine(at), xmlColumn(at),
        `@recvText has no member '@member'`
    )
}

// The check for a member call that resolved to no declaration (impl_specs/linear-form-plan.md,
// step 1). The overload zone is the name *this receiver's type* declares: several
// declarations of the name on one receiver answer one C++ overload set, and resolution
// among them is C++'s, so a report would guess. A name the receiver carries nowhere - not
// on its class, not as an extension, not as a native's - is the compiler's to refuse:
// `List.insert` was the shape that slipped (`Dictionary.insert` kept the check silent, and
// the call spelled the C++ container's own member, an iterator position), and so was
// `toString` on an enum (`Int.toString` kept it silent, and the C++ did not compile).
fun IlExtractor.tcCheckMemberCall(lhs: *AstXmlNode, calleeName: *Str, at: *AstXmlNode): Unit {
    val receiverType: AstXmlNode = this.exprType(lhs)
    if (xmlIsEmpty(receiverType) || xmlKind(receiverType) == AstNodeCategory.TypeYield) {
        return
    }
    if (tcTypeMentionsAny(receiverType, this.fn.typeParams)) {
        return
    }
    // A callable field of the body's own class (`f(item)` in a machine, once `f` is a
    // field): called through the class the lowering built, not through a declaration.
    if (!xmlIsEmpty(this.ilSelfFieldType(calleeName))) {
        return
    }
    val recvText: Str = semaTypeText(receiverType)
    val outer: AstXmlNode = semPointee(semResolveTypeAlias(receiverType, *this.fn.facts.types))
    val kind: AstNodeCategory = xmlKind(outer)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return
    }
    val typeName: Str = xmlAttr(outer, AstNodeAttributeKind.Name)
    if (typeName.isEmpty()) {
        return
    }
    // The overload zone, narrowed to the receiver: a declaration of the name that takes
    // this receiver's type keeps the call with C++ (`callTarget` declines an ambiguity;
    // the spelling reaches a same-named overload). No declaration of the name takes it -
    // `Dictionary.insert` beside a `List` receiver - and the call is refused here. A
    // scalar's every operation is an extension (`Int.toString`), so the question runs
    // before the scalar branch: a name no declaration takes on a scalar is the mistake.
    if (tcReceiverDeclaresName(this.fn.facts, calleeName, receiverType)) {
        return
    }
    if (tcIsScalarName(typeName)) {
        tcReport(
            this.out.file, xmlLine(at), xmlColumn(at),
            `@recvText has no method '@calleeName'`
        )
        return
    }
    // The enum's one member is `toInt` (the cast the call site spells, no declaration
    // behind it) and `fromInt` is the type's own static; anything else names nothing the
    // enum has, and the value's integer is what prints (`println(c)`, interpolation too).
    if (this.fn.facts.enumNames.has(typeName)) {
        if (calleeName != "toInt") {
            tcReport(
                this.out.file, xmlLine(at), xmlColumn(at),
                `@recvText has no method '@calleeName' (an enum's value prints through 'toInt()')`
            )
        }
        return
    }
    val decl: *AstXmlNode = this.fn.facts.types.getPtr(typeName)
    if (decl == null) {
        // A builtin the program does not declare (`List`, `Str`): its surface is the
        // prelude's declarations of it, and the question above answered for the name.
        if (tcIsBuiltinName(typeName)) {
            tcReport(
                this.out.file, xmlLine(at), xmlColumn(at),
                `@recvText has no method '@calleeName'`
            )
        }
        return // a machine or a closure class the lowering built
    }
    if (tcDeclaresMember(this.fn.facts, *decl, typeName, calleeName)) {
        return
    }
    tcReport(
        this.out.file, xmlLine(at), xmlColumn(at),
        `@recvText has no method '@calleeName'`
    )
}


// An index over a plain name - through a pointer's deref or not - the shape the span binding
// may take on the form (src/linear/SpanHoistIl.kt): noted for the emitter's reach
// (`IlBody.spanIndexed`), at every road an index lowers by - a value, a place, a store's
// target, a compound assignment's.
fun IlExtractor.noteIndex(e: *AstXmlNode): Unit {
    var recv: AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
    if (xmlKind(recv) == AstNodeCategory.ExprDeref) {
        recv = xmlChildPtr(recv, AstNodeKind.Operand)
    }
    if (xmlKind(recv) == AstNodeCategory.ExprName) {
        this.out.spanIndexed = true
    }
}

// A base through which something is reached. A plain name *is* that base; a handle value is
// one too; an inline value must have its address taken - what `FieldAddr`/`IndexAddr` are -
// which is what keeps a read from copying an aggregate and a write from being lost.
fun IlExtractor.receiverOf(e: *AstXmlNode): Int {
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprName -> {
            // A file-level static is not a frame slot: as a base it is its own *address*, so a call
            // that mutates it reaches the storage (`names.append(x)` appends to `names`) - unless
            // the static is itself a handle, when its *value* is the base, as a local handle's is
            // (`stress/global-ptr-list`: `names.size()` on `var names: *List<Str>` took the
            // variable's address, `**List<Str>`, for a receiver the method takes as `*List<Str>`).
            val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            if (this.isStaticName(name)) {
                if (ilIsHandleType(*this.exprType(e))) {
                    return this.readStatic(e, this.poolIndex(name))
                }
                return this.staticAddr(e)
            }
            return this.nameOf(e)
        }

        AstNodeCategory.ExprMember -> {
            val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
            if (this.isTypeBase(lhs)) {
                return this.valueOf(e)
            }
            if (!this.needsPlace(e)) {
                return this.valueOf(e)
            }
            return this.place(
                IlOpKind.FieldAddr, lhs, e,
                xmlAttr(e, AstNodeAttributeKind.Name), xmlEmptyNode()
            )
        }

        AstNodeCategory.ExprIndex -> {
            // An index through `operator get` is a value, not a place into the receiver
            // (specs/functions.md): its address does not exist, so it is read as a value.
            // A raw-pointer index is always a place, even when the element's type has no
            // name the rules can spell (`atPtr` over `Span<T>`'s `*T ptr`).
            this.noteIndex(e)
            if (this.isOperatorIndex(e) || (!this.needsPlace(e) && !this.isPointerIndex(e))) {
                return this.valueOf(e)
            }
            return this.place(
                IlOpKind.IndexAddr, xmlChildPtr(e, AstNodeKind.Receiver), e, Str(),
                xmlChildPtr(e, AstNodeKind.Index)
            )
        }

        AstNodeCategory.ExprDeref -> {
            return this.operandOf(xmlChildPtr(e, AstNodeKind.Operand))
        }
    }
    return this.valueOf(e)
}

fun IlExtractor.nameOf(e: *AstXmlNode): Int {
    val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
    // A captured variable is a field of the closure, not a frame slot: read through `self` -
    // unless a local or a parameter has the name in scope.
    if (this.fn.captures.has(name) && this.scopeSlot(name) < 0) {
        var text: Str = "?"
        var captureNode: AstXmlNode = xmlEmptyNode()
        val capturedType: *AstXmlNode = this.fn.captureTypes.getPtr(name)
        if (capturedType != null) {
            // The node is read through the pointer: the table is not copied from.
            captureNode = * capturedType
                    text = ilTypeText(capturedType)
        }
        val slot: Int = this.freshSlot(text, captureNode)
        this.emit(IlOpKind.GetField, ilOps3(slot, this.selfSlot, this.poolIndex(name)))
        return slot
    }
    if (name == "this") {
        // In a machine's body the receiver is its own slot (`LinearFormMachine.kt`): `self`
        // there is the instance.
        if (this.receiverSlot >= 0) {
            return this.receiverSlot
        }
        // By its slot, never by the name `self`: a local the program calls `self` shadows
        // that name wherever it is in scope.
        if (this.selfSlot >= 0) {
            return this.selfSlot
        }
    }
    val slot: Int = this.varIndex(name)
    if (slot >= 0) {
        return slot
    }
    // A file-level static, or a name only the backend can resolve (`GetStatic` either way). The
    // slot carries a type, so the backend declares it with the frame.
    val typeNode: AstXmlNode = this.exprType(e)
    var typeText: Str = "?"
    if (xmlIsEmpty(typeNode)) {
        val staticType: *Str = this.fn.statics.getPtr(name)
        if (staticType != null) {
            typeText = * staticType
        }
    } else {
        typeText = ilTypeText(typeNode)
    }
    if (!this.fn.statics.has(name)) {
        this.noteValueName(name, xmlLine(e), xmlColumn(e))
    }
    val fresh: Int = this.freshSlot(typeText, typeNode)
    this.emit(IlOpKind.GetStatic, ilOps2(fresh, this.poolIndex(name)))
    return fresh
}

// A non-local name that is no static, read as a value: a top-level function or a native
// standing as an argument. Its resolution is recorded on the body for the spelling
// (`IlBody.namePackages`/`nameSymbols`), the answer the emitter's tables used to be
// searched for; where it stands is recorded beside it (`IlBody.nameUseLines`/`nameUseCols`),
// for the report a suspending function's name used as a value makes. A function of the merged
// prelude, which carries no package, is recorded under the empty one: its body is reached by
// the name like any call's (`codegen/IlReach.kt` reads it there). A name no fact answers
// records nothing - the raw name is what is spelled.
fun IlExtractor.noteValueName(name: Str, line: Int, col: Int): Unit {
    if (this.out.namePackages.has(name) || this.out.nameSymbols.has(name)) {
        return
    }
    if (this.fn.facts == null) {
        return
    }
    val pkg: *Str = this.fn.facts.functionPackages.getPtr(name)
    if (pkg != null && *pkg != "") {
        this.out.namePackages.insert(name, *pkg)
        this.out.nameUseLines.insert(name, line)
        this.out.nameUseCols.insert(name, col)
        return
    }
    val symbol: *Str = this.fn.facts.nativeSymbols.getPtr(name)
    if (symbol != null) {
        this.out.nameSymbols.insert(name, *symbol)
        this.out.nameUseLines.insert(name, line)
        this.out.nameUseCols.insert(name, col)
        return
    }
    if (pkg != null) {
        this.out.namePackages.insert(name, *pkg)
        this.out.nameUseLines.insert(name, line)
        this.out.nameUseCols.insert(name, col)
    }
}
