// LinearFormCall.kt
//
// `IlExtractor`'s call lowering (arguments, packs, conversions) and the lambda construct.
// Extension methods on `IlExtractor` (LinearForm.kt).

package linear

import compiler

import common
import sema

// `dst < 0` means the result is dropped (`CallVoid`).
// Whether `name` is a frame slot of *callable* type: a call by that bare name goes through
// the value - the local shadows every same-named declaration (`step(10)` with a
// `step: (Int) -> Int` local is the local's call, not the prelude `Range.step` extension
// spelled as a plain call with its receiver as the first argument). A local of any other
// type does not shadow: `step` held as an `Int` and called `step(10)` is the function's
// call exactly as before.
fun IlExtractor.ilCalleeIsCallableLocal(name: Str): Bool {
    val at: Int = this.varIndex(name)
    if (at < 0) {
        return false
    }
    val typeNode: AstXmlNode = ilVarType(this.out, at)
    return !xmlIsEmpty(this.ilCallableOf(typeNode))
}

// Whether `name` is a file-level static of *callable* type: a call by that bare name goes
// through its value the same way - a static shadows every same-named declaration for a
// read, and a call is no different.
fun IlExtractor.ilCalleeIsCallableStatic(name: Str): Bool {
    val declared: AstXmlNode = this.staticTypeNode(name)
    if (xmlIsEmpty(declared)) {
        return false
    }
    return !xmlIsEmpty(this.ilCallableOf(declared))
}

// The type of the value a call answers, for its record (`IlMethod.valueType`). The
// destination's own type is that answer wherever the rules typed the destination from this
// call - an expression slot, a temporary, a fresh destination the call itself typed
// (`callType`). A destination a *declaration* typed may differ from it: a `Str` slot written
// by a call answering `*Str` (read through where it is spelled), a base-typed slot written by
// a derived value. There, and only there, the rules are asked once for the call as written.
// -1 when they name none.
fun IlExtractor.callValueType(dst: Int, e: *AstXmlNode, returnType: Int, callType: AstXmlNode): Int {
    if (!xmlIsEmpty(callType)) {
        return this.typeIndex(ilTypeText(callType), callType)
    }
    if (dst >= 0 && dst < this.out.vars.size()) {
        val kind: IlVarKind = this.out.vars[dst].kind
        if (kind == IlVarKind.Local || kind == IlVarKind.Argument) {
            val natural: AstXmlNode = this.exprType(e)
            if (!xmlIsEmpty(natural)) {
                return this.typeIndex(ilTypeText(natural), natural)
            }
        }
    }
    return returnType
}

// `this.<field>`: a read of the machine's own member, the shape a lambda's capture takes
// when the capture is a field of the instance rather than a frame slot.
fun ilSelfFieldRead(field: Str): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprMember,
        List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, field))
    var base: AstXmlNode = AstXmlNode(
        AstNodeKind.Receiver, AstNodeCategory.ExprName,
        List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    base.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, "this"))
    xmlAddChild(node, base)
    return node
}

fun IlExtractor.call(dst: Int, e: *AstXmlNode): Unit {
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    val hasDst: Bool = dst >= 0
    var returnType: Int = -1
    if (hasDst) {
        returnType = this.out.vars[dst].typeIndex
    }
    val member: Bool = xmlKind(callee) == AstNodeCategory.ExprMember
    val lhs: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    var staticCall: Bool = false
    if (member) {
        staticCall = this.isTypeBase(lhs)
    }
    val calleeName: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    // The `for` template's step (`tryAdvance`): the callee says so (`ForTemplate`), and the
    // emitter's reach counts it by name (`IlBody.forSteps`).
    if (calleeName != "" && xmlAttr(callee, AstNodeAttributeKind.ForTemplate) == "step") {
        ilCountBump(*this.out.forSteps, calleeName)
    }
    val argNodes: List<AstXmlNode> = xmlChildren(e, AstNodeKind.Arg)
    // A call whose callee is a *value*: a lambda called where it stands, or one of the
    // lambda's own captured function fields. The value is materialized into a slot first, so
    // the backend makes it a normal call through a local - a free invoke reads the capture
    // as `self.f`, which C++ member lookup used to spell for a member class.
    var callName: Str = calleeName

    // The receiver is evaluated first, and a `Method` call carries it as its first argument, so
    // the `Var` operands after the callee match `IlMethod::argCount`.
    var receiverCall: Bool = member && !staticCall
    var recvSlot: Int = -1
    if (receiverCall) {
        if (this.receiverIsValue(calleeName, lhs)) {
            recvSlot = this.valueOf(lhs)
        } else {
            recvSlot = this.receiverOf(lhs)
        }
    }

    // A call through a closure-typed *field* of the machine this body advances
    // (`this.f(args)` - the shape the yield rewrite gives `f(args)` once `f` is a field):
    // the field read is materialized into a typed slot and the call goes flat, the free
    // invoke taking the instance as its first argument - the same shape a captured callable
    // takes below. Left as a `Method` call the C++ would be `self->f(args)`, and a closure
    // struct has no `operator()` to call.
    if (receiverCall && !xmlIsEmpty(this.fn.selfDecl)
        && xmlKind(lhs) == AstNodeCategory.ExprName
        && xmlAttr(lhs, AstNodeAttributeKind.Name) == "this"
    ) {
        val fieldType: AstXmlNode = this.exprType(callee)
        if (xmlKind(fieldType) == AstNodeCategory.TypeNamed) {
            val className: Str = xmlAttr(fieldType, AstNodeAttributeKind.Name)
            var closure: *IlClosure = null
            for (*held in this.unit.closures) {
                if (held.symbol == className) {
                    closure = held
                    break
                }
            }
            if (closure != null) {
                val field: Int = this.freshSlot(ilTypeText(fieldType), fieldType)
                this.emit(
                    IlOpKind.GetField,
                    ilOps3(field, recvSlot, this.poolIndex(calleeName))
                )
                callName = this.out.vars[field].name
                receiverCall = false
                if (hasDst && xmlIsEmpty(ilVarTypeNode(this.out, dst))
                    && !xmlIsEmpty(closure.returnType)
                ) {
                    this.setSlotType(dst, closure.returnType)
                    returnType = this.out.vars[dst].typeIndex
                }
            }
        }
    }

    if (!member && !staticCall) {
        if (xmlKind(callee) == AstNodeCategory.ExprLambda) {
            val instance: Int = this.lambdaOf(callee, -1, xmlEmptyNode(), xmlEmptyNode())
            callName = this.out.vars[instance].name
        } else if (!calleeName.isEmpty() && this.fn.captures.has(calleeName)
            && this.scopeSlot(calleeName) < 0
        ) {
            var captureType: AstXmlNode = xmlEmptyNode()
            val found: *AstXmlNode = this.fn.captureTypes.getPtr(calleeName)
            if (found != null) {
                captureType = * found
            }
            var typeText: Str = "?"
            if (!xmlIsEmpty(captureType)) {
                typeText = ilTypeText(captureType)
            }
            val field: Int = this.freshSlot(typeText, captureType)
            this.emit(
                IlOpKind.GetField,
                ilOps3(field, this.selfSlot, this.poolIndex(calleeName))
            )
            callName = this.out.vars[field].name
        } else if (this.ilCalleeIsCallableStatic(calleeName)) {
            // A call through a callable *static* (`handler(hit, event)` on a file-level
            // variable): its value is read into a slot and the call goes through that, the
            // shape a captured callable takes just above. The name used to stand as a
            // function's, spelled unqualified, and C++ refused it.
            val staticType: AstXmlNode = this.staticTypeNode(calleeName)
            val field: Int = this.freshSlot(ilTypeText(staticType), staticType)
            this.emit(IlOpKind.GetStatic, ilOps2(field, this.poolIndex(calleeName)))
            callName = this.out.vars[field].name
        } else if (xmlKind(callee) != AstNodeCategory.ExprName
            && xmlKind(callee) != AstNodeCategory.ExprGenericName
        ) {
            // A call through a *value* that is an expression of its own (`fs[0](5)`,
            // `handler()(x)`): the callee is read into a slot first and the call names that
            // slot, the shape a lambda called where it stands takes just above. Its kind is
            // one the call never looked at, and the call went out under an empty name -
            // spelled as its own argument list, so `fs[0](5)` answered `5`.
            val valueSlot: Int = this.valueOf(*callee)
            callName = this.out.vars[valueSlot].name
        }
    }

    // A call through a value answers what the value's own type says, so a chained call
    // (`f(41).toString()`) resolves against the result instead of guessing an overload.
    if (hasDst && !member && xmlKind(callee) != AstNodeCategory.ExprMember
        && xmlIsEmpty(ilVarTypeNode(this.out, dst))
    ) {
        val calleeSlot: Int = this.varIndex(callName)
        if (calleeSlot >= 0) {
            val calleeType: AstXmlNode = ilVarType(this.out, calleeSlot)
            val result: AstXmlNode = this.callResultTypeOf(calleeType)
            if (!xmlIsEmpty(result) && ilTypeText(result) != "Unit") {
                this.setSlotType(dst, result)
                returnType = this.out.vars[dst].typeIndex
            }
        }
    }

    // `h.getAs<T>()`: the language's one cast (specs/memory-model.md, "Memory operators on
    // types"). `RawPtr` is a `void*` and C++ will not narrow one implicitly, so this is the
    // single place the language spells the reinterpretation. The *destination's* type is what
    // the instruction carries - the `Cast` the IL declares - and the type argument is what
    // fixes that destination here, so the emitter never needs to see it (`ilValueText`).
    if (member && !staticCall && calleeName == "getAs") {
        val typeArgs: List<AstXmlNode> = xmlChildren(callee, AstNodeKind.TypeArg)
        if (typeArgs.size() == 1 && argNodes.size() == 0) {
            if (!hasDst) {
                this.unsupported("a cast with no destination")
                return
            }
            var pointed: AstXmlNode = typeArgs[0]
            if (xmlKind(pointed) != AstNodeCategory.TypePointer
                && xmlKind(pointed) != AstNodeCategory.TypeReference
            ) {
                pointed = ilPointerNode(pointed)
            }
            this.setSlotType(dst, pointed)
            this.emit(IlOpKind.Cast, ilOps2(dst, recvSlot))
            return
        }
    }

    // The trailing arguments may pack into a list-valued last parameter. A static call
    // (`Res<Str>.ok(x)`) is not looked up: its callee is a type. A member call resolves its
    // extension however the receiver reads - a same-named local is not the callee there -
    // while a bare-name call through a callable local is the *value's* call, and no
    // declaration can stand for it (`step(10)` with a `step: (Int) -> Int` local is the
    // local's call, not the prelude `Range.step` extension's).
    var target: AstXmlNode = xmlEmptyNode()
    var targetPackage: Str = ""
    // The declaration's index into the facts, for the record (`IlMethod.declAt`).
    var targetAt: Int = -1
    if (!staticCall && callName == calleeName
        && (receiverCall || !this.ilCalleeIsCallableLocal(callName))
    ) {
        var receiverNode: AstXmlNode = xmlEmptyNode()
        if (receiverCall) {
            receiverNode = lhs
        }
        targetAt = this.callTarget(callee, receiverNode, argNodes, receiverCall)
        if (targetAt >= 0) {
            val fact: *SemFnFact = *this.fn.facts.functions[targetAt]
            target = fact.decl
            targetPackage = fact.packageName
        }
    }
    val packFrom: Int = this.packStart(target, argNodes)

    // A source call to a generated task helper (`workTask(i)` in a spawner,
    // `<f>_smResult(h)`): the helper is added to the functions after the facts are
    // collected (`CgTask.addTaskHelpers`), so its package comes from the suspend function
    // it is made for.
    if (xmlIsEmpty(target) && !receiverCall && !staticCall && this.fn.facts != null) {
        val helperPackage: Str = this.taskHelperPackage(callName)
        if (helperPackage != "") {
            targetPackage = helperPackage
        }
    }

    // A lambda argument to a name several declarations share: the compiler picked none of them
    // (`callTarget` answers nothing when the arity alone does not choose), and the C++ overload
    // resolution would silently take the *plain* parameter - an exact match, no conversion -
    // while the call plainly asks for a callable. Report it, with the instantiation that
    // disambiguates (`pick<Int>(lambda)` picks the callable one).
    if (xmlIsEmpty(target) && packFrom < 0 && callName == calleeName && !staticCall
        && xmlKind(callee) != AstNodeCategory.ExprGenericName
    ) {
        val ambiguity: Str = this.ilConfusingLambdaOverload(callee, receiverCall, *argNodes)
        if (ambiguity != "") {
            this.unsupported(ambiguity)
            return
        }
    }

    // The check (impl_specs/linear-form-plan.md, step 1): a member call on a receiver
    // whose type the rules can name. Run whether a target resolved or not: `callTarget`
    // binds a *single* same-named declaration by the arity alone - `kids.insert(0, 3)`
    // resolved to `Dictionary.insert` - so a target is no answer to whether this
    // receiver's type declares the name at all; `tcCheckMemberCall` asks the receiver.
    if (semCheckTypes() && receiverCall && packFrom < 0 && callName == calleeName) {
        this.tcCheckMemberCall(lhs, calleeName, e)
    }

    // `listOf<T>(a, b, c)` is the language's list literal: the same `Pack` a packed call builds,
    // so its elements convert the same way. It is not a call - the native it names exists only
    // so the checker has a signature to read - so a literal whose value nothing takes (a dead
    // store's kept initializer) is the literal too, built into a slot of its own, never the
    // call the generic path below would spell. A lone argument that is a list is the list
    // itself (`packStart`: no pack, `listOf(xs)` is `xs`), and where the rules gave the call
    // no type - the argument a call through a local lambda - the literal's type is the
    // destination's, for the reads that follow it.
    if (!xmlIsEmpty(target) && this.ilIsListOf(target)) {
        var listType: AstXmlNode = this.ilListOfType(callee, argNodes, packFrom)
        if (xmlIsEmpty(listType) && hasDst && packFrom >= 0) {
            // The elements and the written type argument name no element type (`listOf()`):
            // the declaration the value binds to is the position's answer.
            listType = ilVarType(this.out, dst)
        }
        if (packFrom < 0) {
            if (hasDst && !xmlIsEmpty(listType) && xmlIsEmpty(ilVarType(this.out, dst))) {
                this.setSlotType(dst, listType)
            }
        } else if (!xmlIsEmpty(listType)) {
            var packDst: Int = dst
            if (!hasDst) {
                packDst = this.freshSlot(this.slotTypeText(listType), listType)
            }
            this.setSlotType(packDst, listType)
            var element: AstXmlNode = xmlEmptyNode()
            if (xmlCount(listType, AstNodeKind.TypeArg) > 0) {
                element = xmlChildPtr(listType, AstNodeKind.TypeArg)
            }
            var packing: List<Int> = List<Int>()
            packing.append(packDst)
            var p: Int = packFrom
            while (p < argNodes.size()) {
                packing.append(this.convertArgument(target, element, argNodes[p], false))
                p++
            }
            this.emit(IlOpKind.Pack, packing)
            return
        }
    }

    var args: List<Int> = List<Int>()
    var argTypes: List<Int> = List<Int>()
    var plain: Int = argNodes.size()
    if (packFrom >= 0) {
        plain = packFrom
    }
    // The parameters the arguments convert against, and the declaration that owns them: the
    // callee's, or a prelude data class's *fields* (a construction seen as a plain call).
    var paramOwner: AstXmlNode = xmlEmptyNode()
    var paramNodes: List<AstXmlNode> = List<AstXmlNode>()
    var paramOffset: Int = 0
    // A plain data-class construction's type, for its `Constructor` record
    // (`IlMethod.staticBase`); -1 for anything else.
    var ctorType: Int = -1
    if (!xmlIsEmpty(target)) {
        paramOwner = target
        paramNodes = xmlChildren(target, AstNodeKind.Param)
        paramOffset = semReceiverParams(target)
    } else {
        val decl: AstXmlNode = this.dataClassDecl(calleeName)
        if (!xmlIsEmpty(decl)) {
            paramOwner = decl
            // A derived class's construction takes every *flattened* field, base first: the
            // object is the base's fields and then the class's own
            // (specs/declarations.md, "Inheritance").
            paramNodes = semAllFields(*this.fn.facts.types, decl)
            // A type whose C++ is hand-written keeps the name-based call spelling; the rest
            // are aggregate constructions marked on their record.
            val generator: Str = xmlAttr(decl, AstNodeAttributeKind.Generator)
            if (generator != "cpp" && generator != "res") {
                ctorType = this.typeIndex(this.baseText(callee), this.calleeToType(callee))
            }
        } else if (xmlKind(callee) == AstNodeCategory.ExprName || callName != calleeName) {
            // A call through a callable *value* (`handler(hit, event)`, `f(x)` on a
            // `Func<...>`; a value that is an expression, `fs[0](x)`): the value's own
            // signature is the conversion truth, the way a resolved declaration's would be - a
            // pointer parameter stays the pointer the C++ `std::function` wants, a value
            // parameter reads its pointee. Without it every argument fell to the no-target
            // default, which passes names as they stand - and an auto-borrowed `*T` reached a
            // callable wanting `T` raw. Each `ParamType` child is wrapped as a `Param`
            // carrying its `Type`, the shape `convertArgument` reads.
            val at: Int = this.varIndex(callName)
            if (at >= 0) {
                val slotType: AstXmlNode = ilVarType(this.out, at)
                if (xmlKind(slotType) == AstNodeCategory.TypeFunction) {
                    paramOwner = slotType
                    for (*pt in xmlChildren(slotType, AstNodeKind.ParamType)) {
                        var holder: AstXmlNode = AstXmlNode(
                            AstNodeKind.Param, AstNodeCategory.None,
                            List<AstNodeAttribute>(), Array<AstXmlNode>()
                        )
                        var asType: AstXmlNode = pt
                        asType.name = AstNodeKind.Type
                        xmlAddChild(holder, asType)
                        paramNodes.append(holder)
                    }
                }
            }
        }
    }
    // A `union class` construction has no aggregate spelling and no plain-call form: it is
    // built through the generated `initByValue` arms. The lowerer routes the two authored
    // declaration forms (`var x = U(v)`, `return (value)`) through them; an
    // expression destination that is a *value* (`&U(v)`, `f(U(v))`, `x = U(v)`) reaches
    // here, so the same arms are the construction - the aggregate spelling the generic
    // branch below would build puts the argument in the tag, not in the arm.
    if (this.ilIsUnionCtor(callee, paramOwner)) {
        if (hasDst) {
            val dstType: AstXmlNode = ilVarType(this.out, dst)
            if (!xmlIsEmpty(dstType) && !ilIsHandleType(dstType)) {
                val setter: AstXmlNode = this.ilInitByValueStmt(this.out.vars[dst].name, e)
                if (!xmlIsEmpty(setter)) {
                    this.call(-1, setter)
                    return
                }
            }
        }
        this.unsupported(
            "construct a union class in a 'var'/'val' declaration ('var x = U(...)') or as 'return (value)'"
        )
        return
    }
    // The receiver's declared kind (see `IlMethod.recvIsValue`); an unresolved callee is
    // treated as the unsafe shape.
    var recvIsValue: Bool = false
    if (!receiverCall) {
        recvIsValue = true
    } else if (!xmlIsEmpty(target)) {
        if (semReceiverParams(target) == 0) {
            recvIsValue = true
        } else {
            val recvType: AstXmlNode = semExtensionReceiver(target)
            recvIsValue = !ilIsReceiverRef(recvType)
        }
    }
    // A generic callee's bindings, as far as this call fixes them: used below to substitute a
    // callable parameter's type, so a lambda's *omitted* parameter types can come from the
    // argument that fixes the type parameter (`twice((x) -> x + 1, 5)`), and to spell an
    // explicit instantiation where C++ cannot deduce (`peek((x: Int) -> x + 1)`).
    var genericParams: List<Str> = List<Str>()
    var genericBindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    // The last type parameter C++ cannot deduce at this call (a callable parameter names it,
    // and MSVC deduces nothing through a `std::function` shape). The compiler's own binding for
    // it is spelled as an explicit instantiation through this index; -1 means nothing to spell.
    var explicitNeeded: Int = -1
    if (!xmlIsEmpty(target)) {
        genericParams = xmlTypeParamNames(target)
        if (genericParams.size() > 0) {
            val typeArgs: List<AstXmlNode> = xmlChildren(callee, AstNodeKind.TypeArg)
            var t: Int = 0
            while (t < typeArgs.size() && t < genericParams.size()) {
                semBindOne(*genericBindings, genericParams[t], typeArgs[t])
                t++
            }
            var recvType: AstXmlNode = xmlEmptyNode()
            if (receiverCall && recvSlot >= 0) {
                recvType = ilVarType(this.out, recvSlot)
            }
            var argTypes: List<AstXmlNode> = List<AstXmlNode>()
            for (argNode in argNodes) {
                // As an argument's type is read everywhere the pack asks (`argumentType`): the
                // frame's answer where the rules have none.
                argTypes.append(this.argumentType(argNode))
            }
            semBindCallArgs(target, recvType, *argTypes, *genericParams, *genericBindings)
            // A lambda's own annotations bind what no argument could (`peek((x: Int) -> x + 1)`),
            // and a callable *value* binds the callable pattern it is passed into (`peek(fn)`).
            var g2: Int = 0
            while (g2 < argNodes.size() && paramOffset + g2 < paramNodes.size()) {
                val pattern: AstXmlNode = xmlChildPtr(paramNodes[paramOffset + g2], AstNodeKind.Type)
                if (xmlKind(argNodes[g2]) == AstNodeCategory.ExprLambda) {
                    this.ilBindLambdaParams(pattern, argNodes[g2], *genericParams, *genericBindings)
                    this.ilBindLambdaReturn(pattern, argNodes[g2], *genericParams, *genericBindings)
                } else if (g2 < argTypes.size() && !xmlIsEmpty(argTypes[g2])) {
                    this.ilBindCallableArg(pattern, argTypes[g2], *genericParams, *genericBindings)
                }
                g2++
            }
            // What *C++* can deduce is less: MSVC deduces no template parameter through a
            // `std::function` shape, so a parameter only a callable names has nothing to
            // instantiate the template with. The compiler's binding for it is spelled as an
            // explicit instantiation (`peek<Int>(...)`) when the call can carry one - a plain
            // call with a destination and no type arguments of its own - and reported
            // otherwise, rather than left to fail under MSVC's own wording.
            //
            // The target is found by name (and receiver, when the names collide), so a member
            // call's target must first *be* this call's callee: `list.clear()` on a `List`
            // resolves to the one `clear` fact there is (`Dictionary.clear`), and those type
            // parameters are not this call's.
            var targetIsCallee: Bool = true
            if (receiverCall && recvSlot >= 0) {
                var recvPattern: AstXmlNode = xmlChild(target, AstNodeKind.Receiver)
                if (xmlIsEmpty(recvPattern)) {
                    recvPattern = semExtensionReceiver(target)
                }
                if (!xmlIsEmpty(recvPattern)) {
                    targetIsCallee = semUnifyType(
                        recvPattern, ilVarType(this.out, recvSlot), *genericParams
                    )
                }
            }
            if (targetIsCallee && packFrom < 0 && !semMachineReceiverDecl(target)) {
                var deducible: Dictionary<Str, AstXmlNode> = this.ilCppDeducible(
                    target, recvType, *argTypes, xmlChildren(callee, AstNodeKind.TypeArg), *genericParams
                )
                var needed: Int = -1
                var m: Int = 0
                while (m < genericParams.size()) {
                    if (!deducible.has(genericParams[m])) {
                        needed = m
                    }
                    m++
                }
                if (needed >= 0) {
                    var haveAll: Bool = typeArgs.size() == 0
                    var k: Int = 0
                    while (k <= needed) {
                        if (!genericBindings.has(genericParams[k])) {
                            haveAll = false
                        }
                        k++
                    }
                    if (haveAll && hasDst && plain == argNodes.size() && !receiverCall) {
                        explicitNeeded = needed
                    } else {
                        var missing: Str = ""
                        var missingCount: Int = 0
                        m = 0
                        while (m < genericParams.size()) {
                            if (!deducible.has(genericParams[m])) {
                                missingCount++
                                if (missing != "") {
                                    missing = missing + ", "
                                }
                                missing = missing + "'" + genericParams[m] + "'"
                            }
                            m++
                        }
                        var what: Str = "type parameter "
                        var them: Str = "it"
                        if (missingCount > 1) {
                            what = "type parameters "
                            them = "them"
                        }
                        this.unsupported(
                            `cannot infer @what@missing of '@calleeName': no argument names @them (a callable argument does not); pass @them explicitly ('@calleeName<...>(...)')`
                        )
                        return
                    }
                }
            }
        }
    }
    // What the call is when no declaration answers it: asked once, here, from the facts the
    // emitter would have spelled it by (`IlExtractor.callSurface`). The record carries the
    // answer, and the emitter reads it instead of deciding from the name again.
    var surfaceSlot: Int = -1
    if (receiverCall) {
        surfaceSlot = recvSlot
    }
    val surface: IlCallSurface = this.callSurface(lhs, surfaceSlot, calleeName, staticCall)
    // The receiver's type as the printer spells by it (`IlVal.typed`): the slot's, else the
    // rules' answer for the expression - what the spelling target is looked up against.
    var spellingType: AstXmlNode = xmlEmptyNode()
    if (receiverCall) {
        if (recvSlot >= 0) {
            spellingType = ilVarType(this.out, recvSlot)
        }
        if (xmlIsEmpty(spellingType)) {
            spellingType = this.exprType(lhs)
        }
    }

    // The write mask, before the arguments convert: an `Out` position's argument is the
    // place the callee fills, and the conversion hands the place instead of a converted
    // value (impl_specs/linear-form-plan.md, step 3b). Over a machine receiver with one
    // argument, the protocol contract is the answer - the step fills the caller's out
    // slot (`tryAdvance(current: *TItem)`, the one method the `Yieldable` surface
    // names), whatever the element's own type spells.
    var writesMask: Str = ""
    // Whether the machine contract is what answers: no table places the step, and none
    // has to - the record carries the contract (`IlMethod.unplaced`).
    var machineStep: Bool = false
    if (receiverCall) {
        writesMask = ilWritesOf(calleeName, List<Int>(), this.out, target)
        if (recvSlot >= 0 && argNodes.size() == 1
            && (xmlKind(this.exprType(lhs)) == AstNodeCategory.TypeYield
                    || xmlKind(semPointee(ilVarType(this.out, recvSlot))) == AstNodeCategory.TypeYield
                    || (!xmlIsEmpty(this.fn.selfDecl)
                    && xmlKind(lhs) == AstNodeCategory.ExprName
                    && xmlAttr(lhs, AstNodeAttributeKind.Name) == "this"))
        ) {
            // The machine contract wins over whatever the name tables answered: the
            // generated surface's one method fills the caller's out slot.
            writesMask = "1"
            machineStep = true
        }
    }
    var placesMask: Str = ""
    var i: Int = 0
    while (i < plain) {
        var param: AstXmlNode = xmlEmptyNode()
        if (paramOffset + i < paramNodes.size()) {
            param = xmlChildPtr(paramNodes[paramOffset + i], AstNodeKind.Type)
        }
        var argNode: AstXmlNode = argNodes[i]
        if (xmlIsEmpty(param) && xmlIsEmpty(paramOwner)
            && xmlKind(argNode) == AstNodeCategory.ExprName
            && this.ilOverloadsAllTakeValue(calleeName, i, argNodes.size())
        ) {
            // A call no single Simse target answers, where every same-arity declaration's
            // parameter at this position is a *value* - the C++ overload set the call
            // hands the argument to resolves against value parameters. An auto-borrowed
            // name (`return (message)` in `err2<T>(message: Str)`, held as `*Str`) is
            // therefore spelled as the explicit deref, the value the set copies in; raw,
            // the pointer would reach an overload wanting `Str`. A set that takes a
            // pointer there (`parseModule(Span, *Str)`) keeps the raw spelling, and so
            // does a name no declaration records - except the union arm constructor,
            // whose arms are generated all-value (`initByValue`).
            val at: Int = this.varIndex(xmlAttr(argNode, AstNodeAttributeKind.Name))
            if (at >= 0 && xmlKind(ilVarType(this.out, at)) == AstNodeCategory.TypePointer) {
                argNode = ilDerefNode(argNode)
            }
        }
        if (xmlKind(argNodes[i]) == AstNodeCategory.ExprLambda && genericParams.size() > 0
            && !xmlIsEmpty(param)
        ) {
            val mapped: AstXmlNode = semSubstitute(param, *genericBindings, *genericParams)
            if (!xmlIsEmpty(mapped)) {
                param = mapped
            }
        }
        // The parameter with the call's bindings substituted: a generic parameter's slot must
        // be typed with `*List<Int>`, not the declaration's `*List<T>` (there is no `T` at the
        // call).
        var paramType: AstXmlNode = param
        if (!xmlIsEmpty(param) && genericParams.size() > 0 && genericBindings.size() > 0) {
            val mapped: AstXmlNode = semSubstitute(param, *genericBindings, *genericParams)
            if (!xmlIsEmpty(mapped)) {
                paramType = mapped
            }
        }
        val slot: Int = this.convertArgument(
            paramOwner, paramType, argNode, receiverCall && ilWritesHas(writesMask, i + 1)
        )
        if (this.lastArgWasPlace) {
            var placePos: Int = i
            if (receiverCall) {
                placePos = i + 1
            }
            if (!placesMask.isEmpty()) {
                placesMask = placesMask + ","
            }
            placesMask = placesMask + ilIntText(placePos)
        }
        this.ilTypeElementFill(callee, argNodes[i], slot)
        args.append(slot)
        argTypes.append(this.operandType(slot, argNodes[i]))
        i++
    }
    if (packFrom >= 0 && !xmlIsEmpty(target)) {
        val slot: Int = this.packArguments(target, argNodes, packFrom, *genericBindings, *genericParams)
        args.append(slot)
        argTypes.append(this.out.vars[slot].typeIndex)
    }
    var fullTypes: List<Int> = List<Int>()
    if (recvSlot >= 0) {
        fullTypes.append(this.out.vars[recvSlot].typeIndex)
    }
    i = 0
    while (i < argTypes.size()) {
        fullTypes.append(argTypes[i])
        i++
    }
    // A call to a suspending function in a task's body is the suspension itself
    // (`LinearFormTask.kt`): the child's factory, the return and the resumption label, not
    // a call the program could make. `member` and `staticCall` are no suspension (the
    // coloring refuses them where the emitter lowers a task), and a callable local of the
    // name shadows it as everywhere.
    if (this.machine == IL_MACHINE_TASK && !member && !staticCall
        && xmlKind(callee) == AstNodeCategory.ExprName
        && this.asyncFns.has(calleeName)
        && !this.ilCalleeIsCallableLocal(calleeName)
        && !this.ilCalleeIsCallableStatic(calleeName)
    ) {
        this.lowerTaskSuspension(dst, calleeName, args, argTypes, targetPackage)
        return
    }

    var operands: List<Int> = List<Int>()
    if (hasDst) {
        operands.append(dst)
    }

    if (receiverCall) {
        // What the call spells, asked once (`args.size()` is the arity the rebuilt call
        // carries): the declared receiver function, and - only when none is declared, the
        // only case in which the emitter reads on - the native extension.
        var spellingName: Str = calleeName
        if (this.fn.facts != null) {
            spellingName = this.optResMemberName(calleeName, spellingType)
        }
        var spellingAt: Int = this.spellingTarget(spellingName, spellingType, args.size())
        var spellingNativeAt: Int = -1
        var spellingNativeSymbol: Str = ""
        var spellingNativeRecvHandle: Bool = false
        if (spellingAt < 0) {
            spellingNativeAt = this.nativeSpellingTarget(spellingName, spellingType, args.size())
            if (spellingNativeAt >= 0 && this.fn.facts != null) {
                val exts: *List<SemExtFact> = this.fn.facts.nativeExtensions.getPtr(spellingName)
                if (exts != null && spellingNativeAt < exts.size()) {
                    val ext: SemExtFact = (*exts)[spellingNativeAt]
                    spellingNativeSymbol = ext.symbol
                    spellingNativeRecvHandle = ilIsHandleType(ext.receiver)
                }
            }
        }
        // The mask was computed before the arguments converted; the record now carries it
        // with the argument types the record spells (`fullTypes` - the mask's positions
        // are the same numbering).
        if (writesMask.isEmpty()) {
            writesMask = ilWritesOf(calleeName, fullTypes, this.out, target)
        }
        // A fresh destination carries no type, and the method entry's return type is the
        // first caller's - the call node's own answer is the one that stays with the slot
        // (`x.trim().size()`: the size call reads the trim result's slot, whose type
        // decides every resolution downstream of it; impl_specs/typed-il.md).
        var callType: AstXmlNode = xmlEmptyNode()
        if (hasDst && xmlIsEmpty(ilVarTypeNode(this.out, dst))) {
            callType = this.exprType(e)
        }
        operands.append(
            this.methodIndex(
                calleeName, IlMethodKind.Method, -1, returnType,
                this.callValueType(dst, e, returnType, callType),
                fullTypes, recvIsValue, "", spellingNativeSymbol,
                writesMask, ilCallGrows(calleeName, target), placesMask, surface,
                spellingAt, spellingNativeAt, spellingNativeRecvHandle,
                ilCallUnplaced(calleeName, AstNodeCategory.ExprMember, surface) && !machineStep
            )
        )
        operands.append(recvSlot)
        i = 0
        while (i < args.size()) {
            operands.append(args[i])
            i++
        }
        if (!xmlIsEmpty(callType)) {
            this.setSlotType(dst, callType)
        }
        this.emitCall(hasDst, operands)
        return
    }
    if (staticCall) {
        // A static call (`Res<Str>.ok(x)`): the type is part of the method's identity.
        var staticSymbol: Str = ""
        if (xmlKind(lhs) == AstNodeCategory.ExprName) {
            staticSymbol = this.staticNativeSymbol(xmlAttr(lhs, AstNodeAttributeKind.Name), calleeName)
        }
        operands.append(
            this.methodIndex(
                calleeName, IlMethodKind.Function,
                this.typeIndex(this.baseText(lhs), this.calleeToType(lhs)),
                returnType, this.callValueType(dst, e, returnType, xmlEmptyNode()), argTypes, true, "",
                staticSymbol,
                ilWritesOf(calleeName, argTypes, this.out, target), ilCallGrows(calleeName, target), placesMask,
                surface, -1, -1, false, ilCallUnplaced(calleeName, xmlKind(callee), surface)
            )
        )
        i = 0
        while (i < args.size()) {
            operands.append(args[i])
            i++
        }
        this.emitCall(hasDst, operands)
        return
    }
    if (explicitNeeded >= 0) {
        // The callee's name is a function's, not a construction's: the body carries the
        // declaration's package, or a native's symbol, for the spelling's head - the table a
        // name used as a value has (`IlBody.namePackages`/`nameSymbols`).
        this.noteExplicitCallee(calleeName, target, targetPackage)
        // C++ cannot deduce these (a callable parameter names them) and the compiler knows the
        // binding: spell the instantiation, a prefix through the last parameter that needs one.
        // A `CallCtor` is how an explicit instantiation already rides the IL (`f<Int>(...)`).
        var explicitType: AstXmlNode = AstXmlNode(
            AstNodeKind.Type, AstNodeCategory.TypeGeneric,
            List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        explicitType.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, calleeName))
        var k: Int = 0
        while (k <= explicitNeeded) {
            val bound: *AstXmlNode = genericBindings.getPtr(genericParams[k])
            if (bound != null) {
                xmlAddChild(explicitType, semReRole(*bound, AstNodeKind.TypeArg))
            }
            k++
        }
        operands.append(this.typeIndex(calleeName, explicitType))
        i = 0
        while (i < args.size()) {
            operands.append(args[i])
            i++
        }
        this.emit(IlOpKind.CallCtor, operands)
        return
    }
    if (xmlKind(callee) == AstNodeCategory.ExprGenericName) {
        // A construction (`Point(1, 2)`) or a generic function call written with its type
        // arguments (`width<Str>(...)`): the type operand is the *node* the callee was, so a
        // backend can spell its type arguments as the source wrote them. A function callee
        // carries its resolution on the body, as an explicit instantiation does.
        this.noteExplicitCallee(calleeName, target, targetPackage)
        if (!hasDst) {
            this.unsupported("constructor call with no destination")
            return
        }
        // `List<T>()` is the empty list; `List<T>(n)`/`List<T>(n, v)` are the RTL's *count*
        // constructions. A literal is `listOf<T>(a, b, c)`, the `Pack` above.
        operands.append(this.typeIndex(this.baseText(callee), this.calleeToType(callee)))
        i = 0
        while (i < args.size()) {
            operands.append(args[i])
            i++
        }
        this.emit(IlOpKind.CallCtor, operands)
        return
    }
    // A plain function (or a native - the backend resolves the symbol). A callee that is a
    // value was materialized above, so its slot name is the method's own.
    // The package the resolution picked: a name several packages declare is two C++
    // functions, and the first-collected one is not always the call's.
    // A resolved native spells its own symbol: the emitter's native table is keyed by name, and
    // a name two natives share must not spell the last one registered.
    val nativeSymbol: Str = this.nativeDeclSymbol(target, callName)
    var plainKind: IlMethodKind = IlMethodKind.Function
    var plainBase: Int = -1
    if (ctorType >= 0) {
        plainKind = IlMethodKind.Constructor
        plainBase = ctorType
    }
    operands.append(
        this.methodIndex(
            callName, plainKind, plainBase, returnType,
            this.callValueType(dst, e, returnType, xmlEmptyNode()), argTypes, true, targetPackage, nativeSymbol,
            ilWritesOf(callName, argTypes, this.out, target), ilCallGrows(callName, target), placesMask,
            surface, targetAt, -1, false, ilCallUnplaced(callName, xmlKind(callee), surface)
        )
    )
    i = 0
    while (i < args.size()) {
        operands.append(args[i])
        i++
    }
    // A span conversion is the same operands under their own opcode: the borrow is the
    // operation, and the passes read it there (`SpanOf`). A value dropped spells the call,
    // and so does the identity - a source that is a span already.
    if (hasDst && ilIsSpanConversion(*target) && this.ilSpanBorrowsStorage(*args)) {
        this.emit(IlOpKind.SpanOf, operands)
        return
    }
    this.emitCall(hasDst, operands)
}

// Whether this call is a `union class` construction: a bare callee naming the class whose
// fields the argument conversion is against (the shape a data class construction takes).
fun IlExtractor.ilIsUnionCtor(callee: *AstXmlNode, paramOwner: AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(callee)
    if ((kind != AstNodeCategory.ExprName && kind != AstNodeCategory.ExprGenericName)
        || xmlIsEmpty(paramOwner)
    ) {
        return false
    }
    if (xmlAttr(paramOwner, AstNodeAttributeKind.IsUnionClass) != "true") {
        return false
    }
    return xmlAttr(callee, AstNodeAttributeKind.Name) == xmlAttr(paramOwner, AstNodeAttributeKind.Name)
}

// Whether a span conversion's one argument is storage it borrows: an address, or a literal
// (whose storage the frame makes). A value that is a span already is the identity
// conversion - `spanOfStr(v)` on a `v: StrView` - which borrows nothing new.
fun IlExtractor.ilSpanBorrowsStorage(args: *List<Int>): Bool {
    if (args.size() != 1) {
        return false
    }
    if (args[0] < 0) {
        return true
    }
    val typeNode: AstXmlNode = ilVarType(this.out, args[0])
    return xmlIsEmpty(typeNode) || xmlKind(typeNode) == AstNodeCategory.TypePointer
}

fun IlExtractor.emitCall(hasDst: Bool, operands: *List<Int>): Unit {
    if (hasDst) {
        this.emit(IlOpKind.Call, operands)
    } else {
        this.emit(IlOpKind.CallVoid, operands)
    }
}

// The type parameters of `target` the *C++ call* can deduce: the explicit instantiation (if
// the source wrote one), the receiver, and the arguments whose parameter is not callable -
// MSVC deduces nothing through a `std::function` shape, whether the argument is a closure, a
// named function or a `Func<...>` value (`emitDeducedCallableOverload` is the other half:
// it lets an argument deduce a parameter, never a callable parameter deduce its own type).
fun IlExtractor.ilCppDeducible(
    target: *AstXmlNode, recvType: AstXmlNode, argTypes: *List<AstXmlNode>,
    explicitArgs: *List<AstXmlNode>, params: *List<Str>
): Dictionary<Str, AstXmlNode> {
    var found: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    var t: Int = 0
    while (t < explicitArgs.size() && t < params.size()) {
        semBindOne(*found, params[t], explicitArgs[t])
        t++
    }
    if (!xmlIsEmpty(recvType)) {
        var pattern: AstXmlNode = xmlChild(target, AstNodeKind.Receiver)
        if (xmlIsEmpty(pattern)) {
            pattern = semExtensionReceiver(target)
        }
        if (!xmlIsEmpty(pattern)) {
            semBindBestEffort(pattern, recvType, params, *found)
        }
    }
    val declParams: List<AstXmlNode> = xmlChildren(target, AstNodeKind.Param)
    val offset: Int = semReceiverParams(target)
    var i: Int = 0
    while (i < argTypes.size()) {
        val at: Int = offset + i
        if (at >= declParams.size()) {
            break
        }
        val pattern: *AstXmlNode = xmlChildPtr(declParams[at], AstNodeKind.Type)
        val actual: AstXmlNode = argTypes[i]
        i++
        if (xmlIsEmpty(pattern) || xmlIsEmpty(actual)) {
            continue
        }
        if (xmlKind(pattern) == AstNodeCategory.TypeFunction) {
            continue
        }
        if (!xmlIsEmpty(this.ilCallableOf(actual))) {
            continue
        }
        semBindBestEffort(semBindArgShape(*pattern, actual), actual, params, *found)
    }
    return found
}

// A lambda argument's *annotated* parameter types bind the callable parameter's own type
// parameters (`peek((x: Int) -> x + 1)` fixes `T = Int`): C++ cannot deduce them through the
// callable, so the binding is what lets the emitter spell `peek<Int>`. A lambda whose
// parameter types are only partly written, or a pattern that is not a callable type, binds
// nothing here - the ordinary diagnostic covers it.
fun IlExtractor.ilBindLambdaParams(
    pattern: AstXmlNode, lambda: *AstXmlNode, params: *List<Str>,
    bindings: *Dictionary<Str, AstXmlNode>
): Unit {
    if (params.size() == 0 || xmlKind(lambda) != AstNodeCategory.ExprLambda) {
        return
    }
    val callable: AstXmlNode = this.ilCallableOf(pattern)
    if (xmlIsEmpty(callable)) {
        return
    }
    val annotated: List<AstXmlNode> = xmlChildren(lambda, AstNodeKind.ParamType)
    if (annotated.size() != ilSplitParams(xmlAttr(lambda, AstNodeAttributeKind.Params)).size()) {
        return
    }
    val expectedParams: List<AstXmlNode> = xmlChildren(callable, AstNodeKind.ParamType)
    var i: Int = 0
    while (i < expectedParams.size() && i < annotated.size()) {
        semBindBestEffort(expectedParams[i], annotated[i], params, bindings)
        i++
    }
}

// A lambda argument's *result* binds the callable pattern's return type where only the body
// can name it (`select<T, U>((x: *Int) -> *x * 2)` fixes `U = Int`): the type pass infers a
// lambda's result (`SemInfer.infer`'s ExprLambda case), and this is the one place the call
// can take it from.
fun IlExtractor.ilBindLambdaReturn(
    pattern: AstXmlNode, lambda: *AstXmlNode, params: *List<Str>,
    bindings: *Dictionary<Str, AstXmlNode>
): Unit {
    if (params.size() == 0 || xmlKind(lambda) != AstNodeCategory.ExprLambda) {
        return
    }
    val callable: AstXmlNode = this.ilCallableOf(pattern)
    if (xmlIsEmpty(callable)) {
        return
    }
    val patternReturn: *AstXmlNode = xmlChildPtr(callable, AstNodeKind.ReturnType)
    if (xmlIsEmpty(patternReturn)) {
        return
    }
    val inferred: AstXmlNode = this.exprType(lambda)
    if (xmlIsEmpty(inferred) || xmlKind(inferred) != AstNodeCategory.TypeFunction) {
        return
    }
    val actualReturn: *AstXmlNode = xmlChildPtr(inferred, AstNodeKind.ReturnType)
    if (xmlIsEmpty(actualReturn)) {
        return
    }
    semBindBestEffort(*patternReturn, *actualReturn, params, bindings)
}

// A callable *value* passed into a callable pattern binds the pattern's own parameter and
// return types (`peek(fn)` with `fn: (Int) -> Int` fixes `T = Int`); both sides follow their
// `typealias` first. A callable pattern never binds through `semBindTypes` (it has no
// `TypeFunction` arm), which is why this is here and not in the shared binder.
fun IlExtractor.ilBindCallableArg(
    pattern: AstXmlNode, actualType: AstXmlNode, params: *List<Str>,
    bindings: *Dictionary<Str, AstXmlNode>
): Unit {
    val patternCallable: AstXmlNode = this.ilCallableOf(pattern)
    if (xmlIsEmpty(patternCallable)) {
        return
    }
    val actualCallable: AstXmlNode = this.ilCallableOf(actualType)
    if (xmlIsEmpty(actualCallable)) {
        return
    }
    val patternParams: List<AstXmlNode> = xmlChildren(patternCallable, AstNodeKind.ParamType)
    val actualParams: List<AstXmlNode> = xmlChildren(actualCallable, AstNodeKind.ParamType)
    var i: Int = 0
    while (i < patternParams.size() && i < actualParams.size()) {
        semBindBestEffort(patternParams[i], actualParams[i], params, bindings)
        i++
    }
    val patternReturn: *AstXmlNode = xmlChildPtr(patternCallable, AstNodeKind.ReturnType)
    val actualReturn: *AstXmlNode = xmlChildPtr(actualCallable, AstNodeKind.ReturnType)
    if (!xmlIsEmpty(patternReturn) && !xmlIsEmpty(actualReturn)) {
        semBindBestEffort(*patternReturn, *actualReturn, params, bindings)
    }
}

// The report for a lambda argument that several of a name's declarations both accept: the
// compiler picked none of them (`callTarget` answers nothing when the arity alone does not
// choose), and the C++ overload resolution would silently take the *plain* parameter - the
// exact match, no conversion - while the call plainly asks for a callable. The candidate
// sets must stay apart: one declaration that takes both shapes does not make a call
// ambiguous. "" when the call is not this shape.
fun IlExtractor.ilConfusingLambdaOverload(
    callee: *AstXmlNode, member: Bool, argNodes: *List<AstXmlNode>
): Str {
    if (this.fn.facts == null) {
        return ""
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    var callableCandidates: Int = 0
    var valueCandidates: Int = 0
    // Only this name's declarations can match (`SemFacts.functionsByName`).
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr(name)
    if (named == null) {
        return ""
    }
    for (fi in named) {
        val fact: *SemFnFact = *this.fn.facts.functions[fi]
        if (xmlIsEmpty(fact.decl)) {
            continue
        }
        val factMember: Bool = !xmlIsEmpty(fact.receiver) || (member && fact.isExtension)
        if (factMember != member) {
            continue
        }
        if (fact.paramCount != argNodes.size()) {
            continue
        }
        val params: List<AstXmlNode> = xmlChildren(fact.decl, AstNodeKind.Param)
        val offset: Int = semReceiverParams(fact.decl)
        var takesCallable: Bool = false
        var takesValue: Bool = false
        var a: Int = 0
        while (a < argNodes.size()) {
            if (xmlKind(argNodes[a]) == AstNodeCategory.ExprLambda) {
                val at: Int = offset + a
                if (at < params.size()) {
                    val pattern: *AstXmlNode = xmlChildPtr(params[at], AstNodeKind.Type)
                    if (!xmlIsEmpty(pattern)) {
                        if (!xmlIsEmpty(this.ilCallableOf(*pattern))) {
                            takesCallable = true
                        } else if (semIsBareTypeParam(fact.decl, pattern)) {
                            takesValue = true
                        }
                    }
                }
            }
            a++
        }
        if (takesCallable && !takesValue) {
            callableCandidates++
        }
        if (takesValue) {
            valueCandidates++
        }
    }
    if (callableCandidates > 0 && valueCandidates > 0) {
        return `ambiguous call of '@name': a lambda argument fits a declaration taking a callable and one taking a plain value (C++ would silently take the plain one); pass the type arguments explicitly ('@name<...>(...)')`
    }
    return ""
}

// Whether every same-arity declaration of `name` takes its `at`-th parameter by *value*:
// the C++ overload set an unresolved call hands the argument to resolves against value
// parameters then, so an auto-borrowed name must arrive as its value (`ilAllOverloads`'s
// caller spells the deref). A position where any overload takes a pointer or a handle -
// `parseModule(Span, *Str)` - answers false, and so does a name no declaration records:
// nothing proves the set wants the value. The union arm constructor is the one exception
// spelled by name: its arms are compiler-generated, every one copying its value in, and
// no declaration of them is collected.
fun IlExtractor.ilOverloadsAllTakeValue(name: Str, at: Int, argCount: Int): Bool {
    if (name == "initByValue") {
        return true
    }
    if (this.fn.facts == null) {
        return false
    }
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr(name)
    if (named == null) {
        return false
    }
    var sawAny: Bool = false
    for (fi in named) {
        val fact: *SemFnFact = *this.fn.facts.functions[fi]
        if (xmlIsEmpty(fact.decl) || fact.paramCount != argCount) {
            continue
        }
        sawAny = true
        val params: List<AstXmlNode> = xmlChildren(fact.decl, AstNodeKind.Param)
        val pos: Int = semReceiverParams(fact.decl) + at
        if (pos >= params.size()) {
            return false
        }
        val paramType: *AstXmlNode = xmlChildPtr(params[pos], AstNodeKind.Type)
        if (xmlIsEmpty(paramType)) {
            return false
        }
        val kind: AstNodeCategory = xmlKind(paramType)
        if (kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference) {
            return false
        }
    }
    return sawAny
}

// The symbol prefix a synthesized class takes: the body's own emitted name.
fun IlExtractor.ownerSymbol(): Str {
    if (this.fn.symbol.isEmpty()) {
        return "_closure_owner"
    }
    return this.fn.symbol
}

// A lambda: a data class with one field per captured variable and a free method. `dst < 0`
// means the value goes nowhere (the class is still constructed); `expected` is the callable
// type the lambda is used against, when the position names one - it supplies omitted
// parameter types and the result type. `owner` is the declaration the expected type came
// from (a generic callee), whose type parameters are not spellable at the lambda's site.
fun IlExtractor.lambdaOf(e: *AstXmlNode, dst: Int, expected: AstXmlNode, owner: AstXmlNode): Int {
    // The class is named after the body being lowered, numbered per unit. A machine's
    // body carries its class's symbol (`ilMachineFor`), so a lambda in it is
    // `<machineClass>_closure<n>`, and the machine's field for it spells that.
    val counter: Int = this.closureCounter[0]
    this.closureCounter[0] = counter + 1
    val ownerSymbolText: Str = this.ownerSymbol()
    val ilIntTextText: Str = ilIntText(counter)
    val symbol: Str = `@(ownerSymbolText)_closure@ilIntTextText`

    var read: List<Str> = List<Str>()
    var readSeen: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var declared: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var paramNames: List<Str> = ilSplitParams(xmlAttr(e, AstNodeAttributeKind.Params))
    for (paramName in paramNames) {
        declared.insert(paramName, true)
    }
    val bodyContainer: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Body)
    var bodyList: List<AstXmlNode> = List<AstXmlNode>()
    for (child in bodyContainer.Children) {
        bodyList.append(child)
    }
    ilCollectStmtNames(bodyList, declared, read, readSeen)

    // The callable type the lambda is used against: it supplies the parameter types the
    // lambda omitted (a `typealias` is followed) and the result type. A piece that names one
    // of the *callee's* type parameters (`apply<T>(...)` with `T` bound at the call) is not
    // spellable where the lambda stands, so it is treated as absent.
    val callable: AstXmlNode = this.ilCallableOf(expected)
    var unspellable: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*typeParam in xmlTypeParamNames(owner)) {
        unspellable.insert(typeParam, true)
    }

    // The parameter types: the lambda's own annotations when it has one per name, else the
    // callable type's. A lambda with neither is reported by the emitter, at the lambda -
    // and a block with no names and no annotations of its own is the *contract's* shape to
    // take (`paramNames.size() == 0` below), not a zero-parameter lambda.
    var paramTypes: List<AstXmlNode> = xmlChildren(e, AstNodeKind.ParamType)
    if (paramTypes.size() != paramNames.size()
        || (paramNames.size() == 0 && paramTypes.size() == 0)
    ) {
        paramTypes = List<AstXmlNode>()
        if (!xmlIsEmpty(callable)) {
            val expectedParams: List<AstXmlNode> = xmlChildren(callable, AstNodeKind.ParamType)
            if (expectedParams.size() == paramNames.size()) {
                for (*expectedParam in expectedParams) {
                    if (ilTypeMentions(expectedParam, *unspellable)) {
                        paramTypes.append(xmlEmptyNode())
                    } else {
                        paramTypes.append(expectedParam)
                    }
                }
            } else if (paramNames.size() == 0 && expectedParams.size() > 0) {
                // A block that names no parameter ignores every argument, so it takes the
                // callable's whole list as unnamed ones: the closure's signature is the
                // contract's, which is the only shape its conversion operator may spell -
                // `repeat(4) { out = out + "!" }` never names the index, and its box
                // converts to `Func<void(Int)>` only when it is one.
                var at: Int = 0
                for (*expectedParam in expectedParams) {
                    paramNames.append("_sm_arg" + at.toString())
                    if (ilTypeMentions(expectedParam, *unspellable)) {
                        paramTypes.append(xmlEmptyNode())
                    } else {
                        paramTypes.append(expectedParam)
                    }
                    at++
                }
            }
        }
    }

    // The parameters neither an annotation nor the callable type named: the body's own uses may
    // prove them (`sema/LambdaInfer.kt`) - a pass-through argument, a member call's receiver, a
    // field's one owner - with the enclosing frame's types for the captured names seeding the
    // first round. A parameter the sites disagree on stays untyped, and the emitter's own
    // diagnostic answers for it: the closure is monomorphic, so ambiguity is a refusal.
    while (paramTypes.size() < paramNames.size()) {
        paramTypes.append(xmlEmptyNode())
    }
    var missing: Bool = false
    var missingAt: Int = 0
    while (missingAt < paramTypes.size()) {
        if (xmlIsEmpty(paramTypes[missingAt])) {
            missing = true
        }
        missingAt++
    }
    if (missing) {
        var known: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        for (readName in read) {
            if (declared.has(readName) || !this.hasVar(readName)) {
                continue
            }
            val frameType: AstXmlNode = ilVarTypeNode(this.out, this.varIndex(readName))
            if (!xmlIsEmpty(frameType)) {
                known.insert(readName, frameType)
            }
        }
        semInferLambdaParams(bodyList, *paramNames, *paramTypes, *known, this.fn.facts)
    }

    // The closure: what the body reads that the *enclosing* frame holds. A static, a type or a
    // function is not captured. In a machine's method the enclosing storage is the machine's
    // own fields (`selfDecl`), so a name the frame does not carry is still captured when the
    // class declares it - the closure copies the machine field, the way it copies a local.
    var captured: List<Str> = List<Str>()
    for (name in read) {
        if (declared.has(name)) {
            continue
        }
        if (name == "this") {
            continue
        }
        if (!this.hasVar(name) && xmlIsEmpty(this.ilSelfFieldType(name))) {
            continue
        }
        captured.append(name)
    }

    var info: IlFunction = IlFunction(
        xmlEmptyNode(), xmlEmptyNode(), symbol, this.fn.statics, xmlEmptyNode(),
        paramNames, paramTypes, symbol,
        Dictionary<Str, Bool>(), Dictionary<Str, AstXmlNode>(),
        this.fn.facts, this.fn.typeParams, *ilNoTypes,
        this.fn.plusAssignParams, Dictionary<Str, Str>()
    )
    for (capturedName in captured) {
        val name: Str = capturedName
        info.captures.insert(name, true)
        // The field's type is the enclosing slot's (or the machine field's, when the
        // enclosing storage is the machine), so a read in the body is typed without
        // inference.
        var slotType: AstXmlNode = xmlEmptyNode()
        val at: Int = this.varIndex(name)
        if (at >= 0) {
            slotType = ilVarTypeNode(this.out, at)
        }
        if (xmlIsEmpty(slotType)) {
            slotType = this.ilSelfFieldType(name)
        }
        if (!xmlIsEmpty(slotType)) {
            info.captureTypes.insert(name, slotType)
        }
    }

    // The type context the lambda's result is read against (`lambdaReturnOf`): its own
    // parameters and its captures, the closure's fields.
    val lambdaSemantics: SemBody = SemBody(
        xmlEmptyNode(), this.fn.typeParams, ilNamedTypeNode(symbol), xmlEmptyNode(),
        paramNames, paramTypes, info.captureTypes
    )

    // The lambda's body has a frame of its own, so it is lowered here, with that frame
    // (`ilLambdaStatements`): parameters and captures, straight from the syntax. A `Unit`
    // result keeps a single expression a statement instead of making it the return value.
    val unitResult: Bool = !xmlIsEmpty(callable)
            && semReturnsNothing(xmlChildPtr(callable, AstNodeKind.ReturnType))
    val lowered: List<AstXmlNode> = ilLambdaStatements(bodyList, unitResult)

    // The lambda's result: the callable type's when it names one that stands where the
    // lambda does.
    var returnType: AstXmlNode = xmlEmptyNode()
    if (!xmlIsEmpty(callable)) {
        val declaredReturn: AstXmlNode = xmlChild(callable, AstNodeKind.ReturnType)
        if (!xmlIsEmpty(declaredReturn) && !ilTypeMentions(declaredReturn, *unspellable)) {
            returnType = semReRole(declaredReturn, AstNodeKind.Type)
        }
    }

    // Type context for the inner extractor, borrowed as `unit` and `closureCounter` are.
    var innerContext: SemBody = ilEmptySemantics()
    var inner: IlExtractor = ilNewExtractor(
        info, this.unit, this.closureCounter, *innerContext, *paramNames
    )
    inner.begin(this.out.file)
    val innerBody: IlBody = inner.loweredRun(lowered)
    // What the lambda's frame proves a `return`'s value: the frame as the lowerer left it,
    // the body's own names in scope.
    val provedFrame: *Dictionary<Str, AstXmlNode> = inner.frameTypes()

    // The type pass could not name every return a plain expression spells is one thing; what
    // the extractor proved (`null`, a nested lambda) is the last word.
    if (xmlIsEmpty(returnType)) {
        returnType = this.lambdaReturnOf(lowered, *lambdaSemantics, provedFrame, *innerBody)
    }

    // The contract check: a lambda used against a callable type must agree with it, and the
    // disagreement used to surface as a C++ conversion error at the call (`Func<Int(Int)>`
    // against `Func<Str(Int)>`). Both sides are known here - the lambda's own annotations and
    // its body's proved answer, against the callable position's - so the refusal is the
    // compiler's, at the lambda. A `Unit` on either side of the answer is the supported
    // drop-the-value shape (`repeat(n) { out.append(...) }`), and a piece the position could
    // not spell (a callee's type parameter) is not compared at all.
    var contractError: Str = ""
    if (!xmlIsEmpty(callable)) {
        val expectedParams: List<AstXmlNode> = xmlChildren(callable, AstNodeKind.ParamType)
        val ownAnnotations: List<AstXmlNode> = xmlChildren(e, AstNodeKind.ParamType)
        var at: Int = 0
        while (at < expectedParams.size() && at < ownAnnotations.size()) {
            val own: AstXmlNode = ownAnnotations[at]
            val wanted: AstXmlNode = expectedParams[at]
            if (!xmlIsEmpty(own) && !xmlIsEmpty(wanted) && !semSameType(own, wanted)) {
                val ownText: Str = ilTypeText(own)
                val wantedText: Str = ilTypeText(wanted)
                var nameText: Str = ""
                if (at < paramNames.size()) {
                    nameText = paramNames[at]
                }
                contractError =
                    `the lambda's parameter '@nameText' is @ownText, the callable position takes @wantedText`
                break
            }
            at++
        }
        if (contractError.isEmpty() && !xmlIsEmpty(returnType)) {
            val bodyReturn: AstXmlNode = this.lambdaReturnOf(lowered, *lambdaSemantics, provedFrame, *innerBody)
            if (!xmlIsEmpty(bodyReturn)
                && ilTypeText(returnType) != "Unit"
                && ilTypeText(bodyReturn) != "Unit"
                && !semSameType(returnType, bodyReturn)
            ) {
                val returnText: Str = ilTypeText(returnType)
                val bodyText: Str = ilTypeText(bodyReturn)
                contractError = `the lambda's body answers @bodyText, the callable position answers @returnText`
            }
        }
    }

    var closure: IlClosure = IlClosure(
        symbol, "", captured, List<AstXmlNode>(),
        List<IlVar>(), List<AstXmlNode>(), returnType, this.fn.typeParams,
        xmlLine(e), xmlColumn(e), this.unit.lambdas.size(), contractError
    )
    for (capturedName in captured) {
        val capturedType: *AstXmlNode = info.captureTypes.getPtr(capturedName)
        if (capturedType != null) {
            closure.captureTypes.append(*capturedType)
        } else {
            closure.captureTypes.append(xmlEmptyNode())
        }
    }
    for (*slot in innerBody.vars) {
        if (slot.kind == IlVarKind.Argument && slot.name != "self") {
            closure.params.append(slot)
        }
    }
    for ((paramName, ci) in paramNames) {
        if (ci < paramTypes.size()) {
            closure.paramTypes.append(paramTypes[ci])
        } else {
            closure.paramTypes.append(xmlEmptyNode())
        }
    }
    var paramTexts: List<Str> = List<Str>()
    for (*slot in innerBody.vars) {
        if (slot.kind != IlVarKind.Argument || slot.name == "self") {
            continue
        }
        var typeText: Str = "?"
        if (slot.typeIndex >= 0 && slot.typeIndex < innerBody.types.size()) {
            typeText = innerBody.types[slot.typeIndex]
        }
        val slotNameText: Str = slot.name
        paramTexts.append(`@typeText @slotNameText`)
    }
    var retText: Str = "void"
    if (!xmlIsEmpty(returnType)) {
        retText = ilTypeText(returnType)
    }
    val joinStrsText: Str = joinStrs(captured, ", ")
    val paramsText: Str = joinStrs(paramTexts, ", ")
    closure.signature = `(@joinStrsText) (@paramsText) -> @retText`
    // The body's own row was baked by `begin` before the return was proved, so it still
    // says `?` - the proved answer is what the IL should state, and the dump should print.
    var bodyParams: List<Str> = List<Str>()
    for (*slot in innerBody.vars) {
        if (slot.kind == IlVarKind.Argument) {
            var slotTypeText: Str = "?"
            if (slot.typeIndex >= 0 && slot.typeIndex < innerBody.types.size()) {
                slotTypeText = innerBody.types[slot.typeIndex]
            }
            val bodySlotName: Str = slot.name
            bodyParams.append(`@slotTypeText @bodySlotName`)
        }
    }
    val bodyParamsText: Str = joinStrs(bodyParams, ", ")
    innerBody.signature = `(@bodyParamsText) -> @retText`
    this.unit.lambdas.append(innerBody)
    this.unit.closures.append(closure)

    // The value: a construction of the class with the captured values.
    val classType: AstXmlNode = ilNamedTypeNode(symbol)
    var target: Int = dst
    if (dst < 0) {
        target = this.freshSlot(symbol, classType)
    } else if (xmlIsEmpty(ilVarTypeNode(this.out, dst))) {
        // `val f = <lambda>`: the closure class *is* the value's type, so the slot is
        // declared with it - no `auto` in the emitted C++, and a call reaches `_invoke`.
        this.setSlotType(dst, classType)
    }
    var operands: List<Int> = listOf<Int>(target, this.typeIndex(symbol, classType))
    for (capturedName in captured) {
        // The capture is a slot of *this* frame, so the construction passes it by index; a
        // machine field is not a slot - it is read off the instance the method advances
        // (`this.<name>`), the copy the closure carries from there on.
        val at: Int = this.varIndex(capturedName)
        if (at >= 0) {
            operands.append(at)
        } else {
            val fieldRead: AstXmlNode = ilSelfFieldRead(capturedName)
            operands.append(this.valueOf(fieldRead))
        }
    }
    this.emit(IlOpKind.CallCtor, operands)
    return target
}

// The type of the machine's own field `name`, when this body is a machine's method - the
// class the lowering built travels as `selfDecl`. Empty when this body has no such class or
// the name is none of its fields.
fun IlExtractor.ilSelfFieldType(name: Str): AstXmlNode {
    if (xmlIsEmpty(this.fn.selfDecl)) {
        return xmlEmptyNode()
    }
    for (*field in xmlChildren(this.fn.selfDecl, AstNodeKind.Field)) {
        if (xmlAttr(field, AstNodeAttributeKind.Name) == name) {
            return xmlChild(field, AstNodeKind.Type)
        }
    }
    return xmlEmptyNode()
}

// Whether a type node names one of the given type parameters, at any depth.
fun ilTypeMentions(node: *AstXmlNode, names: *Dictionary<Str, Bool>): Bool {
    if (names.size() == 0) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.TypeNamed || kind == AstNodeCategory.TypeGeneric) {
        if (names.has(xmlAttr(node, AstNodeAttributeKind.Name))) {
            return true
        }
    }
    for (*child in node.Children) {
        if (ilTypeMentions(child, names)) {
            return true
        }
    }
    return false
}

// What a value of `typeNode` answers when it is called: a callable type's result, or a
// closure class's own lambda result. Empty for anything else.
fun IlExtractor.callResultTypeOf(typeNode: AstXmlNode): AstXmlNode {
    val callable: AstXmlNode = this.ilCallableOf(typeNode)
    if (!xmlIsEmpty(callable)) {
        val declaredReturn: AstXmlNode = xmlChild(callable, AstNodeKind.ReturnType)
        if (!xmlIsEmpty(declaredReturn)) {
            return semReRole(declaredReturn, AstNodeKind.Type)
        }
    }
    if (xmlKind(typeNode) == AstNodeCategory.TypeNamed) {
        val symbol: Str = xmlAttr(typeNode, AstNodeAttributeKind.Name)
        for (*closure in this.unit.closures) {
            if (closure.symbol == symbol && !xmlIsEmpty(closure.returnType)) {
                return closure.returnType
            }
        }
    }
    return xmlEmptyNode()
}

// Whether a value of a closure's class stands where a callable is wanted and the closure's
// contract agrees with the parameter's - a lambda *local* passed on (`applyTwice(f, 1)`). The
// closure struct converts to the callable (`emitClosureStruct`'s `operator Func<...>()`), but
// a class the lowering makes is in no table of the rules', so `semArgumentReaches` says no
// and the argument check would refuse what the emission does. Asked only after it.
fun IlExtractor.closureReachesCallable(actual: *AstXmlNode, param: *AstXmlNode): Bool {
    if (xmlKind(*actual) != AstNodeCategory.TypeNamed) {
        return false
    }
    val wanted: AstXmlNode = this.ilCallableOf(*param)
    if (xmlIsEmpty(wanted)) {
        return false
    }
    val symbol: Str = xmlAttr(*actual, AstNodeAttributeKind.Name)
    for (*closure in this.unit.closures) {
        if (closure.symbol != symbol) {
            continue
        }
        var fnType: AstXmlNode = AstXmlNode(
            AstNodeKind.Type, AstNodeCategory.TypeFunction, List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        for (*pt in closure.paramTypes) {
        xmlAddChild(fnType, semReRole(*pt, AstNodeKind.ParamType))
    }
        // A body with no value given answers `Unit`, as the callable it converts to says.
        var returnType: AstXmlNode = closure.returnType
        if (xmlIsEmpty(returnType)) {
            returnType = ilNamedTypeNode("Unit")
        }
        xmlAddChild(fnType, semReRole(returnType, AstNodeKind.ReturnType))
        return tcCallablesAgree(wanted, fnType, this.fn.facts.types, this.fn.typeParams)
    }
    return false
}

// The callable type a lambda is used against, following a `typealias` chain the way the
// type rules do (`semResolveTypeAlias`, so a *generic* alias carries its arguments into
// the target: `Handler<Int>`, `Handler<T> = (T) -> Unit`, answers `(Int) -> Unit`); empty
// when the type is not one.
fun IlExtractor.ilCallableOf(expected: AstXmlNode): AstXmlNode {
    if (xmlIsEmpty(expected)) {
        return xmlEmptyNode()
    }
    val resolved: AstXmlNode = semResolveTypeAlias(expected, *this.fn.facts.types)
    if (xmlKind(resolved) == AstNodeCategory.TypeFunction) {
        return resolved
    }
    return xmlEmptyNode()
}

// A lambda's result where the callable type did not name one: the type of the first `return`
// the type pass proved, else what the extractor's own slots carry (a `null`, a nested
// lambda's class). Empty means the lambda answers nothing.
fun IlExtractor.lambdaReturnOf(
    lowered: *List<AstXmlNode>, ctx: *SemBody, names: *Dictionary<Str, AstXmlNode>,
    body: *IlBody
): AstXmlNode {
    for (*stmt in lowered) {
        val fromStmt: AstXmlNode = ilFirstReturnType(stmt, this.fn.facts, ctx, names)
        if (!xmlIsEmpty(fromStmt)) {
            return fromStmt
        }
    }
    var i: Int = 0
    while (i < body.ops.size()) {
        val op: *IlOp = *body.ops[i]
        i++
        if (op.kind != IlOpKind.Return || op.operands.size() == 0) {
            continue
        }
        val typeNode: AstXmlNode = ilVarTypeNode(*body, op.operands[0])
        if (!xmlIsEmpty(typeNode)) {
            return typeNode
        }
    }
    return xmlEmptyNode()
}

// The type of the first `return` in one statement, at any depth; a nested lambda is its own
// body and does not answer this one.
fun ilFirstReturnType(
    stmt: *AstXmlNode, facts: *SemFacts, ctx: *SemBody, names: *Dictionary<Str, AstXmlNode>
): AstXmlNode {
    if (xmlKind(stmt) == AstNodeCategory.ExprLambda) {
        return xmlEmptyNode()
    }
    if (xmlKind(stmt) == AstNodeCategory.StmtReturn) {
        val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
        if (xmlIsEmpty(value)) {
            return xmlEmptyNode()
        }
        val proven: AstXmlNode = semTypeOfExpr(value, facts, ctx, names)
        if (!xmlIsEmpty(proven)) {
            return semReRole(proven, AstNodeKind.Type)
        }
        return xmlEmptyNode()
    }
    for (*child in stmt.Children) {
        val found: AstXmlNode = ilFirstReturnType(child, facts, ctx, names)
        if (!xmlIsEmpty(found)) {
            return found
        }
    }
    return xmlEmptyNode()
}
