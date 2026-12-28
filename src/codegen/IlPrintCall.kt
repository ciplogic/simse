// IlPrintCall.kt
//
// A call, spelled from its record: the callee (a method's receiver, a closure's `<symbol>`
// `_invoke` with the instance by copy, a native's symbol, a static's type, a package's
// prefix), the receiver as its declaration takes it, each argument against the parameter it
// binds (the borrow by address, the `places` spelled `&`, a string literal made a `Str`), and
// the surfaces `IlCallSurface` names - the machine identity, `toInt`/`fromInt`, a `Resources`
// call, `print`/`println`, a data class's construction. The reach a synthesized call needs is
// recorded where it is spelled, as the indexers' is.
//
// Extension methods on `Emitter` (Codegen.kt).

package codegen

import compiler

import sema
import common
import linear
import profiling

// The arguments of a call value, after its callee (`kids[1..]`), the closure's instance first
// for a call through one.
fun ilCallArgs(v: IlVal): List<IlVal> {
    var args: List<IlVal> = List<IlVal>()
    var i: Int = 1
    while (i < v.kids.count()) {
        args.append(v.kids[i])
        i++
    }
    return args
}

// A call instruction as the value it computes: the callee, the receiver and
// each argument, read off the op and its record. An operand that is no value leaves `ilWhy`
// and answers none.
fun Emitter.ilCallVal(il: *IlBody, frame: *IlFrame, opIndex: Int): IlVal {
    val op: *IlOp = *il.ops[opIndex]
    val hasDst: Bool = this.ilDst(op) >= 0
    var methodAt: Int = 0
    if (hasDst) {
        methodAt = 1
    }
    val methodIndex: Int = this.ilOpOperand(op.operands, methodAt)
    if (methodIndex < 0 || methodIndex >= il.methods.size()) {
        this.ilWhy = "a call with no callee"
        return ilValNone()
    }
    val method: *IlMethod = *il.methods[methodIndex]
    // A span conversion has no call in the syntax when the binding made it on the form
    // (SpanHoistIl.kt), and the reach is recorded where it is spelled - the rule the indexers
    // follow (`ilOperatorIndexGetText`): by its name and, for a native, by the symbol its
    // declaration spells.
    if (op.kind == IlOpKind.SpanOf && method.declAt >= 0) {
        this.referencedNames.insert(method.name, true)
        if (method.symbol != "") {
            this.referencedNames.insert(method.symbol, true)
        }
    }
    val line: Int = this.ilAtLine
    val col: Int = this.ilAtCol
    var first: Int = methodAt + 1
    var callee: IlVal = ilValNone()
    var closureCall: Str = ""
    var recvSlot: Int = -1
    if (method.kind == IlMethodKind.Method) {
        recvSlot = this.ilOpOperand(op.operands, first)
        var recv: IlVal = this.ilSlotVal(il, frame, recvSlot, 0)
        if (recv.kind == IlValKind.Empty) {
            val methodNameText: Str = method.name
            this.ilWhy = `the receiver of '@methodNameText'`
            return ilValNone()
        }
        // A machine behind a pointer (`this` in a machine-receiver function): the call wants
        // the machine itself, so the pointer is read through - the step's `&` then addresses
        // the machine, not the slot that holds the pointer to it.
        val recvType: AstXmlNode = this.ilSlotTypeNode(il, recvSlot)
        if (xmlKind(recvType) == AstNodeCategory.TypePointer
            && xmlKind(xmlChildPtr(recvType, AstNodeKind.Inner)) == AstNodeCategory.TypeYield
        ) {
            recv = IlVal(
                IlValKind.Deref, -1, 0, "", -2, 0, 0, xmlEmptyNode(), List<AstXmlNode>(),
                ilValKidsOne(recv)
            )
        }
        callee = this.ilValOver(IlValKind.Member, recv, method.name, -2)
        first++
    } else if (method.staticBase >= 0) {
        val baseType: AstXmlNode = ilTypeNode(il, method.staticBase)
        if (xmlIsEmpty(baseType)) {
            val methodNameText: Str = method.name
            this.ilWhy = `the type '@methodNameText' is reached through`
            return ilValNone()
        }
        // A static call's base is generic only when the source wrote one.
        var base: IlVal = this.ilValLeaf(IlValKind.Name, xmlAttr(baseType, AstNodeAttributeKind.Name), 0)
        if (xmlKind(baseType) == AstNodeCategory.TypeGeneric
            && xmlChildren(baseType, AstNodeKind.TypeArg).size() > 0
        ) {
            base = this.ilValLeaf(IlValKind.Generic, xmlAttr(baseType, AstNodeAttributeKind.Name), 0)
            base.line = 0
            base.col = 0
            base.typed = baseType
        }
        callee = this.ilValOver(IlValKind.Member, base, method.name, -2)
    } else {
        // A call through a closure-typed value reaches the free method its class carries:
        // `<symbol>_invoke(x, args)`, the instance passed by copy. A `Func<...>` value is not
        // one - it calls as it stands.
        closureCall = this.ilClosureNameOf(method.name)
        if (closureCall != "") {
            callee = this.ilValLeaf(IlValKind.Name, closureCall + "_invoke", 0)
        } else if (method.symbol != "") {
            // A resolved native spells its declaration's own symbol: the name-keyed native
            // table cannot tell two natives that share one (`append` on `Str` and `List`).
            callee = this.ilValLeaf(IlValKind.Name, method.symbol, 0)
        } else {
            callee = this.ilValLeaf(IlValKind.Name, method.name, 0)
        }
    }
    var typeArgs: List<AstXmlNode> = List<AstXmlNode>()
    if (recvSlot >= 0) {
        typeArgs = this.ilMachineCallArgs(il, op, recvSlot, method.name, op.operands.size() - first)
    }
    var kids: List<IlVal> = List<IlVal>()
    kids.append(callee)
    if (closureCall != "") {
        kids.append(this.ilValLeaf(IlValKind.Name, method.name, 0))
    }
    var i: Int = first
    while (i < op.operands.size()) {
        var arg: IlVal = this.ilOperandVal(il, frame, op.operands[i], 0)
        if (arg.kind == IlValKind.Empty) {
            val methodNameText: Str = method.name
            this.ilWhy = `an argument of '@methodNameText'`
            return ilValNone()
        }
        // An argument the extractor handed over as the *place* (`IlMethod.places` - an argument
        // the callee fills) is spelled `&`: the reference value the call spelling takes the
        // address through (`impl_specs/linear-form-plan.md`, step 3b). Keyed on the call's
        // record and position, so a slot written by an out call (`tryAdvance(&m, &x)`) and
        // later passed as a pointer (`f(x)`) wraps only at the out call.
        var placeOffset: Int = 0
        if (method.kind == IlMethodKind.Method) {
            placeOffset = 1
        }
        if (ilWritesHas(method.places, i - first + placeOffset)) {
            arg = this.ilValOver(IlValKind.Ref, arg, "", -2)
        }
        kids.append(arg)
        i++
    }
    return IlVal(
        IlValKind.Call, opIndex, methodIndex, "", -2, line, col, xmlEmptyNode(), typeArgs, kids.toArray()
    )
}

// The explicit C++ template arguments a member call to a machine-receiver function carries
// (`fun ..*T.select<T, U>(...)`): C++ deduces neither the function's own parameters (they live
// in the machine's class, or in a callable argument) nor the machine's class itself. The
// bindings are the result type's arguments - what the type pass substituted (`semMachineType`)
// - and last the receiver's machine type, the parameter the class template adds (`_SmIter`).
fun Emitter.ilMachineCallArgs(
    il: *IlBody, op: *IlOp, recvSlot: Int, name: *Str, argCount: Int
): List<AstXmlNode> {
    var recvType: AstXmlNode = this.ilSlotTypeNode(il, recvSlot)
    if (xmlIsEmpty(recvType) || !this.machineReceiverFnNames.has(name)) {
        return List<AstXmlNode>()
    }
    // A machine behind a pointer - a field reached through `this` (a task's), or `this` in a
    // machine-receiver function: the slot is typed the machine's address, and the call reads
    // it through to address the machine for the call. The class is what the template takes,
    // not the pointer to it.
    if (xmlKind(recvType) == AstNodeCategory.TypePointer
        && xmlKind(xmlChildPtr(recvType, AstNodeKind.Inner)) == AstNodeCategory.TypeYield
    ) {
        recvType = xmlChild(recvType, AstNodeKind.Inner)
    }
    val fnIndex: Int = this.findExtensionFnByType(name, recvType, argCount)
    if (fnIndex < 0) {
        return List<AstXmlNode>()
    }
    val fn: *CgFn = *this.functions[fnIndex]
    if (!semMachineReceiver(fn.receiver)) {
        return List<AstXmlNode>()
    }
    val dstArgs: List<AstXmlNode> = xmlChildren(
        this.ilSlotTypeNode(il, this.ilDst(op)), AstNodeKind.TypeArg
    )
    var wanted: List<AstXmlNode> = List<AstXmlNode>()
    if (dstArgs.size() >= fn.templateParams.size()) {
        var i: Int = 0
        while (i < fn.templateParams.size()) {
            wanted.append(dstArgs[i])
            i++
        }
    } else if (!this.machineCallArgsFromReceiver(fn, recvType, wanted)) {
        // The result names no parameter (a `Unit` terminal) and the receiver does not yield
        // the element: leave the call as C++ sees it, the way it was before.
        return List<AstXmlNode>()
    }
    wanted.append(recvType)
    return wanted
}

// A call as C++, by its callee: a type's name with arguments (a construction's, a
// static call's), a plain name, or a member of a receiver.
fun Emitter.ilCallText(il: *IlBody, frame: *IlFrame, v: IlVal, expected: *AstXmlNode): Str {
    val callee: IlVal = v.kids[0]
    when (callee.kind) {
        IlValKind.Generic -> {
            var args: List<Str> = List<Str>()
            var argVals: List<IlVal> = ilCallArgs(v)
            for (*argVal in argVals) {
                args.append(this.ilValText(il, frame, *argVal, 0, xmlEmptyNode()))
            }
            val name: Str = callee.text
            var calleeName: Str = this.qualify(this.functionPackage(name), name)
            val nativeOpt: Opt<Str> = this.nativeSymbols.get(name)
            val hasPlainFunction: Bool = this.plainFunctionNames.has(name)
            if (!hasPlainFunction && nativeOpt.hasValue()) {
                calleeName = nativeOpt.value()
            }
            if (this.dataClassNames.has(name)) {
                if (this.unionConstructionUnsupported(name, v)) {
                    return "/*unsupported*/"
                }
                // A construction is the aggregate's brace form, with the type arguments
                // spelled (`ns1_Box<Int>{1}`); CTAD covers the bare-name arm below.
                val qualifyText: Str = this.qualify(this.typePackage(name), name)
                val typeArgsStringText: Str = this.typeArgsString(
                    name, xmlChildren(callee.typed, AstNodeKind.TypeArg)
                )
                val cgJoinText: Str = cgJoin(args, ", ")
                return `@qualifyText<@typeArgsStringText>{@cgJoinText}`
            }
            val typeArgsStringText: Str = this.typeArgsString(
                name, xmlChildren(callee.typed, AstNodeKind.TypeArg)
            )
            val cgJoinText: Str = cgJoin(args, ", ")
            return `@calleeName<@typeArgsStringText>(@cgJoinText)`
        }

        IlValKind.Name -> {
            val name: Str = callee.text
            if (name == "println" || name == "print") {
                var arg: Str = ""
                if (v.kids.count() > 1) {
                    // The printer takes the value by `const T&`, so a handle is read through -
                    // `print(x)` on a `&Str`/`*Str` prints the pointee. The promotion pass
                    // relies on the same reading (`PromoteRefs.kt`).
                    var expectedPrint: AstXmlNode = xmlEmptyNode()
                    val have: AstXmlNode = this.ilValType(il, frame, v.kids[1])
                    val haveKind: AstNodeCategory = xmlKind(have)
                    if (haveKind == AstNodeCategory.TypeReference || haveKind == AstNodeCategory.TypePointer) {
                        expectedPrint = xmlChild(have, AstNodeKind.Inner)
                    }
                    arg = this.ilValText(il, frame, v.kids[1], 0, expectedPrint)
                }
                // C stdio, not `std::cout` (the `print` resource): one `fwrite` per value.
                if (name == "println") {
                    return `simse_println((@arg), stdout)`
                }
                return `simse_print((@arg), stdout)`
            }
            // A call through a callable *value* (a parameter, a local of function type): the
            // value's own signature is the conversion truth, never a same-named declaration's.
            // The name is a local here, so no package can own it either. A local typed through
            // a `typealias` answers the alias's target - the kind test sees through it.
            val valueSig: AstXmlNode = semResolveTypeAlias(this.ilValType(il, frame, callee), *this.types)
            if (xmlKind(valueSig) == AstNodeCategory.TypeFunction) {
                var valueArgs: List<Str> = List<Str>()
                val sigParams: List<AstXmlNode> = xmlChildren(valueSig, AstNodeKind.ParamType)
                var argVals: List<IlVal> = ilCallArgs(v)
                for ((*argVal, i) in argVals) {
                    var expectedValue: AstXmlNode = xmlEmptyNode()
                    if (i < sigParams.size()) {
                        expectedValue = sigParams[i]
                    }
                    valueArgs.append(this.ilValText(il, frame, *argVal, 0, expectedValue))
                }
                val valueArgsText: Str = cgJoin(valueArgs, ", ")
                return `@name(@valueArgsText)`
            }
            val argVals: List<IlVal> = ilCallArgs(v)
            // The declaration the extraction chose (`IlMethod.declAt`), else the lookup for a
            // record that names none.
            var method: *IlMethod = null
            if (v.b >= 0 && v.b < il.methods.size()) {
                method = *il.methods[v.b]
            }
            var target: AstXmlNode = xmlEmptyNode()
            if (method != null && method.kind == IlMethodKind.Function && method.declAt >= 0
                && method.declAt < this.functions.size()
            ) {
                val fn: *CgFn = *this.functions[method.declAt]
                target = fn.decl
            } else {
                if (diagOn("il") && method != null && method.kind == IlMethodKind.Function
                    && !this.dataClassNames.has(name)
                ) {
                    diagTrace("il", `il fallback: findFunction '@name'`)
                }
                target = this.findFunction(name, argVals.size())
            }
            var args: List<Str> = List<Str>()
            val targetParams: List<AstXmlNode> = xmlChildren(target, AstNodeKind.Param)
            val targetReceiver: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Receiver)
            for ((*argVal, i) in argVals) {
                var expectedArg: AstXmlNode = xmlEmptyNode()
                if (!xmlIsEmpty(target) && i < targetParams.size()) {
                    expectedArg = xmlChild(targetParams[i], AstNodeKind.Type)
                }
                // A receiver function called by name takes the receiver first, a value
                // receiver as its address (`T* self`).
                if (i == 0 && !xmlIsEmpty(targetReceiver)
                    && xmlAttr(target, AstNodeAttributeKind.HasReceiver) == "true"
                    && !this.isHandleType(targetReceiver)
                ) {
                    args.append(this.ilReceiverArg(targetReceiver, il, frame, *argVal))
                } else {
                    var argText: Str = this.ilValText(il, frame, *argVal, 0, expectedArg)
                    // A string literal is a `Str`: where the parameter is one of the callee's
                    // bare type parameters, C++ deduces `StrView` from the pool entry and
                    // instantiates the call at the wrong type. Materialise the value so
                    // deduction sees `Str` (`stress/generic-callable`).
                    if (ilValIsStrLit(*argVal) && semIsBareTypeParam(target, expectedArg)) {
                        argText = `Str(@argText)`
                    }
                    // A string literal where the parameter was *borrowed* (`Str*`, the
                    // auto-borrow rewrite): the pool entry is a `Span<Char>`, and the owned
                    // `Str` the pointer needs is materialized here, its address taken - the
                    // temporary lives to the end of the call, which is the whole of the
                    // borrow's promise.
                    if (ilValIsStrLit(*argVal) && !xmlIsEmpty(expectedArg)
                        && xmlKind(expectedArg) == AstNodeCategory.TypePointer
                    ) {
                        argText = `simse_addressOf(Str(@argText))`
                    }
                    args.append(argText)
                }
            }
            // The callee the record names: its symbol for a resolved native, its package for
            // a resolved declaration; the table lookups are the fallback for a record that
            // names none.
            var calleeName: Str = ""
            if (method != null && method.symbol != "") {
                calleeName = method.symbol
            } else {
                var resolvedPackage: Str = ""
                var namedDecl: Bool = false
                if (method != null && method.kind == IlMethodKind.Function
                    && (method.packageName != ""
                            || (method.declAt >= 0 && method.declAt < this.functions.size()))
                ) {
                    resolvedPackage = method.packageName
                    namedDecl = true
                } else {
                    if (diagOn("il") && method != null && method.kind == IlMethodKind.Function
                        && !this.dataClassNames.has(name)
                    ) {
                        diagTrace("il", `il fallback: functionPackage '@name'`)
                    }
                    resolvedPackage = this.functionPackage(name)
                }
                calleeName = this.qualify(resolvedPackage, name)
                var nativeLookup: Bool = true
                if (namedDecl && method != null && method.declAt >= 0
                    && method.declAt < this.functions.size()
                ) {
                    val fn: *CgFn = *this.functions[method.declAt]
                    if (!fn.isNative) {
                        nativeLookup = false
                    }
                } else {
                    nativeLookup = !this.plainFunctionNames.has(name)
                }
                if (nativeLookup) {
                    val nativeOpt: Opt<Str> = this.nativeSymbols.get(name)
                    if (nativeOpt.hasValue()) {
                        if (diagOn("il") && method != null && method.kind == IlMethodKind.Function
                            && !this.dataClassNames.has(name)
                        ) {
                            diagTrace("il", `il fallback: nativeSymbols '@name'`)
                        }
                        calleeName = nativeOpt.value()
                    }
                }
            }
            if (this.dataClassNames.has(name)) {
                if (this.unionConstructionUnsupported(name, v)) {
                    return "/*unsupported*/"
                }
                // A construction without type arguments: the brace form, with C++20 aggregate
                // CTAD deducing them.
                val qualifyText: Str = this.qualify(this.typePackage(name), name)
                val cgJoinText: Str = cgJoin(args, ", ")
                return `@qualifyText{@cgJoinText}`
            }
            val cgJoinText: Str = cgJoin(args, ", ")
            return `@calleeName(@cgJoinText)`
        }

        IlValKind.Member -> {
            // A member callee always comes from a call's record.
            val method: *IlMethod = *il.methods[v.b]
            val recv: IlVal = callee.kids[0]
            var args: List<Str> = List<Str>()
            var argVals: List<IlVal> = ilCallArgs(v)
            for (*argVal in argVals) {
                args.append(this.ilValText(il, frame, *argVal, 0, xmlEmptyNode()))
            }
            var calleeText: Str = method.name
            // A member of the ported `Opt`/`Res` is declared under a collision-safe name
            // (src/rtl/optres.kt); the checker renames the calls its statement walk checks,
            // and this maps the rest - a call inside the desugared `return (...)` block, which
            // the walk does not visit - so every emitted call reaches the declared function and
            // no bare `value` ever lands in C++.
            calleeText = this.ilResOptMemberName(il, frame, recv, calleeText)

            // What the call is when no declaration answers it: the record's answer
            // (`IlMethod.surface`), the one the extraction decided (`ilCallSurface`).
            val surface: IlCallSurface = method.surface
            // `x.iterValues()` on a machine *is* `x` - the wrap a `for` puts around what it
            // iterates; `..T` is not spellable, so the identity is the backend's
            // (impl_specs/for.md).
            if (surface == IlCallSurface.MachineIdentity) {
                return this.ilValText(il, frame, recv, 0, xmlEmptyNode())
            }
            // Enum conversions: `x.toInt()` and `Enum.fromInt(v)`. The receiver is the enum's
            // *value*: the extraction reads one as that (`receiverIsValue`), where a declared
            // member function's arrives as its address.
            if (surface == IlCallSurface.EnumToInt) {
                val enumText: Str = this.ilValText(il, frame, recv, 12, xmlEmptyNode())
                // Through a pointer to the enum (`p.toInt()`, `p: *Color`): the receiver is
                // the pointer, and the value is what it points at - a pointer does not cast
                // to `Int` (C2440).
                if (xmlKind(this.ilValType(il, frame, recv)) == AstNodeCategory.TypePointer) {
                    return `static_cast<Int>(*(@enumText))`
                }
                return `static_cast<Int>(@enumText)`
            }
            if (surface == IlCallSurface.EnumFromInt) {
                val enumName: Str = recv.text
                val qualifyText: Str = this.qualify(this.typePackage(enumName), `simse_@(enumName)_fromInt`)
                val cgJoinText: Str = cgJoin(args, ", ")
                return `@qualifyText(@cgJoinText)`
            }
            // The `Resources` API (`src/rtl/resources.kt`, specs/resources.md): a call on a
            // *type name*, like `Enum.fromInt` above; the declaration's symbol is what the
            // call reaches.
            if (recv.kind == IlValKind.Name) {
                val staticSymbol: Str = this.staticCallSymbol(recv.text, calleeText)
                if (staticSymbol != "") {
                    val cgJoinText: Str = cgJoin(args, ", ")
                    return `@staticSymbol(@cgJoinText)`
                }
            }
            if (recv.kind == IlValKind.Generic) {
                val genericName: Str = recv.text
                // A static constructor spelling (`Opt<Int>.some(x)`, `Res<Str>.err(m)`) the
                // checker's `return (...)` block hid from `expandResOptCtor`: build through
                // the prelude's arm builders, exactly as the rewritten call would
                // (src/rtl/optres.kt).
                if (surface == IlCallSurface.ArmBuilder) {
                    val factory: Str = semArmBuilder(genericName, calleeText)
                    this.referencedNames.insert(factory, true)
                    val factoryArgs: Str = this.typeArgsString(
                        genericName, xmlChildren(recv.typed, AstNodeKind.TypeArg)
                    )
                    val cgJoinFactory: Str = cgJoin(args, ", ")
                    return `@factory<@factoryArgs>(@cgJoinFactory)`
                }
                val qualifyText: Str = this.qualify(this.typePackage(genericName), genericName)
                val typeArgsStringText: Str = this.typeArgsString(
                    genericName, xmlChildren(recv.typed, AstNodeKind.TypeArg)
                )
                val cgJoinText: Str = cgJoin(args, ", ")
                return `@qualifyText<@typeArgsStringText>::@calleeText(@cgJoinText)`
            }
            // The declared receiver function this call spells, decided once: the record's
            // (`IlMethod.declAt`), the lookup for a record that names none. A machine's step
            // and a native's member name none.
            val declared: Int = this.ilMemberDeclaration(method, il, frame, recv, calleeText, args.size())
            val receiverType: AstXmlNode = this.ilValType(il, frame, recv)
            val receiver: AstXmlNode = this.pointee(receiverType)
            if (!xmlIsEmpty(receiver)) {
                // A machine's step is an *extension* function on its class, not a member
                // (`impl_specs/yield.md`): spell the call the way any receiver function's is
                // spelled, `advance(&m)`. The machine's C++ type is the lowering's, so no
                // declaration is collected to resolve against here.
                // The one-method surface (`Yieldable`'s `tryAdvance(slot)`, generated per
                // machine beside `advance`): the same receiver-address rule as the step's,
                // with the caller's out slot riding after it. The slot argument is an
                // *address*, not a reference value - `&slot` spells the raw address the
                // wrapper writes through, the same spelling the step's own receiver takes
                // (a `Ref<T>` box would allocate on every call). An `Out` argument arrives as
                // the place itself (`IlMethod.places`, the `Ref` value), so the `&` spells the
                // raw address the wrapper writes through.
                if (xmlKind(receiver) == AstNodeCategory.TypeYield && declared < 0) {
                    // The generated surface, by the record (`IlMethod.surface`: `advance` is the
                    // step, `tryAdvance` the one-method contract) - and nothing else is. A
                    // member call on a machine that resolves to nothing and is none of those is
                    // refused for C++.
                    if (surface != IlCallSurface.MachineStep) {
                        var machineText: Str = ""
                        val elementDiag: *AstXmlNode = xmlChildPtr(*receiver, AstNodeKind.Inner)
                        if (!xmlIsEmpty(elementDiag)) {
                            val elementTextDiag: Str = this.type(elementDiag)
                            machineText = " that yields `" + elementTextDiag + "`"
                        }
                        this.ilFailAt(
                            v,
                            `unsupported: no member '@calleeText' on a machine@machineText (a machine's own members are 'advance' and 'tryAdvance'; the linq methods take one that yields through a pointer, '..*T')`
                        )
                        return ""
                    }
                    var recvText: Str = ""
                    if (recv.kind == IlValKind.Deref) {
                        val operand: IlVal = recv.kids[0]
                        if (ilValIsName(operand) && ilValName(operand) == "this" && this.selfKind == NameKind.Value) {
                            recvText = this.selfPointer()
                        } else if (xmlKind(this.ilValType(il, frame, operand)) == AstNodeCategory.TypePointer) {
                            recvText = this.ilValText(il, frame, operand, 12, xmlEmptyNode())
                        }
                    }
                    if (recvText == "" && ilValIsName(recv) && ilValName(recv) == "this"
                        && this.selfKind == NameKind.Value
                    ) {
                        recvText = this.selfPointer()
                    }
                    if (recvText == "") {
                        recvText = "&" + this.ilValText(il, frame, recv, 12, xmlEmptyNode())
                    }
                    if (args.size() == 0) {
                        // The step: `advance(&m)`.
                        return `advance(@recvText)`
                    }
                    // The one-method contract: `tryAdvance(&m, &slot)` - the out slot's
                    // address, whether the place is a frame name, a machine field read that
                    // folded to `self->x`, or the wrapper's own spelling of `&x`.
                    var slotArgs: List<Str> = List<Str>()
                    for (*argVal in argVals) {
                        if (argVal.kind == IlValKind.Ref) {
                            slotArgs.append("&" + this.ilValText(il, frame, argVal.kids[0], 0, xmlEmptyNode()))
                        } else {
                            slotArgs.append("&" + this.ilValText(il, frame, *argVal, 0, xmlEmptyNode()))
                        }
                    }
                    val argsText: Str = cgJoin(slotArgs, ", ")
                    return `tryAdvance(@recvText, @argsText)`
                }
                if (declared >= 0) {
                    val fn: *CgFn = *this.functions[declared]
                    val fixedArgs: List<Str> = this.ilLiteralBorrowFix(
                        fn, *argVals, *this.ilMethodStrArgs(fn, *argVals, *args)
                    )
                    val all: Str = cgReceiverArgs(this.ilReceiverArg(fn.receiver, il, frame, recv), fixedArgs)
                    val qualifyText: Str = this.qualify(fn.packageName, fn.name)
                    // A machine-receiver callee's explicit template arguments: C++ cannot
                    // deduce them through a machine.
                    if (v.typeArgs.size() > 0) {
                        val explicitText: Str = this.typeArgsString(fn.name, v.typeArgs)
                        return `@qualifyText<@explicitText>(@all)`
                    }
                    return `@qualifyText(@all)`
                }
                val extIndex: Int = this.ilNativeExtension(method, il, frame, recv, calleeText, args.size())
                if (extIndex >= 0) {
                    val extensions: *List<CgNativeExt> = this.nativeExtensions.getPtr(calleeText)
                    val ext: *CgNativeExt = *extensions[extIndex]
                    // Record the reach: a native extension call is a symbol use, so the
                    // section that defines it must be emitted.
                    this.referencedNames.insert(ext.symbol, true)
                    val all: Str = cgReceiverArgs(this.ilNativeReceiverArg(ext.receiver, il, frame, recv), args)
                    val extSymbol: Str = ext.symbol
                    return `@extSymbol(@all)`
                }
                // A member call on a constrained type parameter is a protocol call: the
                // receiver's type is only known at instantiation, so the call names the
                // protocol's dispatch overload set (`CgProtocol.kt`) and C++ picks the
                // implementation. A parameter no protocol covers is the diagnostic below
                // instead of a C++ error about a missing member.
                val protocolText: Str = this.ilProtocolCall(il, frame, recv, calleeText, *args)
                if (protocolText != "") {
                    return protocolText
                }
                val bareParam: Str = this.ilBareTypeParamReceiver(il, frame, recv)
                if (bareParam != "") {
                    if (this.activeConstraints.has(bareParam)) {
                        this.ilFailAt(
                            v,
                            `unsupported: no protocol of '@bareParam' declares '@calleeText'; add it to a protocol in the 'when' clause`
                        )
                    } else {
                        this.ilFailAt(
                            v,
                            `unsupported: '@calleeText' on type parameter '@bareParam' needs a protocol: 'fun f<@bareParam>(...) when @bareParam: P'`
                        )
                    }
                    return "/*unsupported*/"
                }
                val memberAccessText: Str = this.ilMemberAccess(il, frame, recv, calleeText)
                val cgJoinText: Str = cgJoin(args, ", ")
                return `@memberAccessText(@cgJoinText)`
            }
            // A receiver whose type the frame does not name: a receiver function spelled by
            // its name (`receiverFnNames`), its head the same `functionPackage` qualification
            // the call carries.
            if (this.receiverFnNames.has(calleeText)) {
                val byName: Int = this.findReceiverFnByName(calleeText)
                var receiverText: Str = ""
                if (byName >= 0) {
                    val caller: *CgFn = *this.functions[byName]
                    receiverText = this.ilReceiverArg(caller.receiver, il, frame, recv)
                } else {
                    receiverText = this.ilValText(il, frame, recv, 12, xmlEmptyNode())
                }
                val all: Str = cgReceiverArgs(receiverText, args)
                val qualifyText: Str = this.qualify(this.functionPackage(calleeText), calleeText)
                return `@qualifyText(@all)`
            }
            val extensions: *List<CgNativeExt> = this.nativeExtensions.getPtr(calleeText)
            if (extensions != null) {
                if (extensions.size() > 0) {
                    this.referencedNames.insert(extensions[0].symbol, true)
                    val all: Str = cgReceiverArgs(this.ilValText(il, frame, recv, 12, xmlEmptyNode()), args)
                    val symbolText: Str = extensions[0].symbol
                    return `@symbolText(@all)`
                }
            }
            val memberAccessText: Str = this.ilMemberAccess(il, frame, recv, calleeText)
            val cgJoinText: Str = cgJoin(args, ", ")
            return `@memberAccessText(@cgJoinText)`
        }
    }
    this.ilFailAt(v, "unsupported: call target")
    return "/*unsupported*/"
}

// The declared receiver function a member call spells, as its index into `functions`
// : the extraction's answer (`IlMethod.declAt`); a native extension is
// not a declared one (`nativeAt`); the lookup remains for a record that names none - a
// machine's step, a protocol's dispatch, and the rare receiver the extraction cannot type.
// -1 when nothing is declared.
fun Emitter.ilMemberDeclaration(
    method: *IlMethod, il: *IlBody, frame: *IlFrame, recv: IlVal, calleeText: Str, argCount: Int
): Int {
    if (method.declAt >= 0) {
        return method.declAt
    }
    if (method.nativeAt >= 0) {
        return -1
    }
    return this.ilFindExtensionFn(calleeText, il, frame, recv, argCount)
}

// The native extension a member call spells, as its index into the name's overloads
// : the extraction's answer (`IlMethod.nativeAt`), the lookup for a record
// that names none. -1 when nothing is declared.
fun Emitter.ilNativeExtension(
    method: *IlMethod, il: *IlBody, frame: *IlFrame, recv: IlVal, calleeText: Str, argCount: Int
): Int {
    if (method.nativeAt >= 0) {
        return method.nativeAt
    }
    return this.ilFindNativeExt(calleeText, il, frame, recv, argCount)
}
