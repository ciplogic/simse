// LinearFormExpr.kt: `IlExtractor`'s expression, place and call lowering, and the lambda/pack helpers
// it uses - extension methods on `IlExtractor` (LinearForm.kt).

package linear

import compiler

import common
import sema


// `x.initByValue(args)` for `val/var x = T(args)` when `T` declares an `initByValue`
// extension; empty otherwise. `initByValue` is an extension on the instance, so `x`
// (already default-built) is its receiver.
fun IlExtractor.ilInitByValueStmt(x: *Str, e: *AstXmlNode): AstXmlNode {
    if (xmlKind(e) != AstNodeCategory.ExprCall) {
        return xmlEmptyNode()
    }
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    val calleeKind: AstNodeCategory = xmlKind(callee)
    if (calleeKind != AstNodeCategory.ExprName && calleeKind != AstNodeCategory.ExprGenericName) {
        return xmlEmptyNode()
    }
    val typeName: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (!this.hasInitByValueExt(typeName)) {
        return xmlEmptyNode()
    }
    var recvAttrs: List<AstNodeAttribute> = listOf<AstNodeAttribute>(
        AstNodeAttribute(AstNodeAttributeKind.Name, x)
    )
    var recv: AstXmlNode = AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprName, recvAttrs, Array<AstXmlNode>())
    var member: AstXmlNode =
        AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprMember, List<AstNodeAttribute>(), Array<AstXmlNode>())
    member.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, "initByValue"))
    xmlAddChild(member, linRole(recv, AstNodeKind.Receiver))
    var call: AstXmlNode =
        AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprCall, List<AstNodeAttribute>(), Array<AstXmlNode>())
    xmlAddChild(call, linRole(member, AstNodeKind.Callee))
    for (*arg in xmlChildren(e, AstNodeKind.Arg)) {
        xmlAddChild(call, linRole(arg, AstNodeKind.Arg))
    }
    return call
}

// Whether the type declares an `initByValue` extension (the construction convention).
fun IlExtractor.hasInitByValueExt(typeName: *Str): Bool {
    if (this.fn.facts == null) {
        return false
    }
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr("initByValue")
    if (named == null) {
        return false
    }
    for (index in named) {
        val fact: *SemFnFact = *this.fn.facts.functions[index]
        if (xmlAttr(this.receiverPattern(fact), AstNodeAttributeKind.Name) == typeName) {
            return true
        }
    }
    return false
}

fun IlExtractor.isTypeBase(e: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(e)
    if (kind == AstNodeCategory.ExprGenericName) {
        return true
    }
    if (kind != AstNodeCategory.ExprName) {
        return false
    }
    val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
    if (name == "this" || this.hasVar(name)) {
        return false
    }
    if (this.fn.captures.has(name)) {
        return false
    }
    return !this.fn.statics.has(name)
}

// A name that is file-level static storage rather than a slot of the frame.
fun IlExtractor.isStaticName(name: *Str): Bool {
    if (this.hasVar(name)) {
        return false
    }
    return this.fn.statics.has(name)
}

// The type a file-level static was declared with - what a value written into it converts
// into, and what a call through it answers. Empty for a name that is not one, and for a
// body extracted without the facts.
fun IlExtractor.staticTypeNode(name: Str): AstXmlNode {
    if (this.fn.facts == null || !this.isStaticName(*name)) {
        return xmlEmptyNode()
    }
    val declared: *AstXmlNode = this.fn.facts.statics.getPtr(name)
    if (declared == null) {
        return xmlEmptyNode()
    }
    return * declared
}

fun IlExtractor.baseText(e: *AstXmlNode): Str {
    if (xmlKind(e) == AstNodeCategory.ExprName) {
        return xmlAttr(e, AstNodeAttributeKind.Name)
    }
    return ilTypeText(this.calleeToType(e))
}

// The type a `GenericName` names: a fresh generic node from its name and type arguments.
fun IlExtractor.calleeToType(e: *AstXmlNode): AstXmlNode {
    val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
    if (xmlKind(e) == AstNodeCategory.ExprGenericName) {
        var node: AstXmlNode = AstXmlNode(
            AstNodeKind.Type, AstNodeCategory.TypeGeneric,
            List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
        val args: List<AstXmlNode> = xmlChildren(e, AstNodeKind.TypeArg)
        for (*typeArg in args) {
            var arg: AstXmlNode = typeArg
            arg.name = AstNodeKind.TypeArg
            xmlAddChild(node, arg)
        }
        return node
    }
    return ilNamedTypeNode(name)
}

// A literal expression's type: a literal operand is a value with a type like any other, so
// the method table's `argTypes` read the same for a slot or a constant.
fun IlExtractor.literalTypeText(e: *AstXmlNode): Str {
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
    return "?"
}

fun IlExtractor.operandType(slot: Int, expr: *AstXmlNode): Int {
    if (slot >= 0) {
        return this.out.vars[slot].typeIndex
    }
    if (xmlIsEmpty(expr)) {
        return this.typeIndexText("?")
    }
    return this.typeIndexText(this.literalTypeText(expr))
}

// A binary the rules could not type off its syntax, typed by its operands. They are slots by now,
// each with the type the lowering gave it: a call through a local lambda is `Int` in the frame (its
// call's record) where the rules read the closure's class and answer nothing. The same binary rule,
// asked with the operands' types as the frame has them (`semTypeOfBinary`); where the rules answered,
// nothing changes, and where neither names a type, nothing is guessed.
fun IlExtractor.typeBinaryFromOperands(
    slot: Int, op: Str, left: Int, lhs: *AstXmlNode, right: Int, rhs: *AstXmlNode
): Unit {
    if (this.fn.facts == null || slot < 0 || slot >= this.out.vars.size()) {
        return
    }
    if (!xmlIsEmpty(ilVarType(this.out, slot)) || isCompoundAssignOp(op)) {
        return
    }
    val lhsType: AstXmlNode = this.operandValueType(left, lhs)
    val rhsType: AstXmlNode = this.operandValueType(right, rhs)
    if (xmlIsEmpty(lhsType) && xmlIsEmpty(rhsType)) {
        return
    }
    val fromOperands: AstXmlNode = semTypeOfBinary(
        op, lhsType, rhsType, this.fn.facts, this.bodyContext()
    )
    if (!xmlIsEmpty(fromOperands)) {
        this.setSlotType(slot, fromOperands)
    }
}

// The symbol a `native("...")` declaration names, without its quotes.
fun IlExtractor.ilNativeSymbolOf(decl: *AstXmlNode): Str {
    val text: Str = xmlAttr(decl, AstNodeAttributeKind.NativeSymbol)
    if (text.size() >= 2 && text[0] == '\"' && text[text.size() - 1] == '\"') {
        return text.substr(1, text.size() - 2)
    }
    return text
}

// The native the list literal is declared as (`rtl.kt`'s `listOf<T>(values: *List<T>)`).
// It is not a call - the declaration exists so the checker has a signature to read - so a
// backend spells it as the literal and never as this symbol.
fun ilIsListLiteralSymbol(symbol: *Str): Bool {
    return symbol == "simse_listOf"
}

// Whether a call's target is the prelude's list literal.
fun IlExtractor.ilIsListOf(target: *AstXmlNode): Bool {
    return xmlAttr(target, AstNodeAttributeKind.IsNative) == "true"
            && xmlAttr(target, AstNodeAttributeKind.HasNativeSymbol) == "true"
            && ilIsListLiteralSymbol(this.ilNativeSymbolOf(target))
}

// Whether a call *node* resolves to the prelude's list literal: `ilIsListOf` answers for a resolved
// declaration; this one resolves the call the way `call` does before asking the same. A caller needs
// it where it holds the position and the rules cannot type the call - the bare `listOf()`.
fun IlExtractor.ilCallIsListLiteral(e: *AstXmlNode): Bool {
    if (this.fn.facts == null) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    val member: Bool = xmlKind(callee) == AstNodeCategory.ExprMember
    var receiverNode: AstXmlNode = xmlEmptyNode()
    if (member) {
        receiverNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    }
    val targetAt: Int = this.callTarget(callee, receiverNode, xmlChildren(e, AstNodeKind.Arg), member)
    if (targetAt < 0) {
        return false
    }
    val fact: *SemFnFact = *this.fn.facts.functions[targetAt]
    return this.ilIsListOf(fact.decl)
}

// The `List<T>` a `listOf<T>(...)` names: its written type argument, or - unwritten, as the language
// infers - the first element's type, as an argument's is read (`argumentType`). A lone argument that
// is a list is the list itself (`packStart`), and its element is the literal's.
fun IlExtractor.ilListOfType(callee: AstXmlNode, args: List<AstXmlNode>, from: Int): AstXmlNode {
    if (xmlKind(callee) == AstNodeCategory.ExprGenericName
        && xmlCount(callee, AstNodeKind.TypeArg) == 1
    ) {
        return semGenericType("List", xmlChildren(callee, AstNodeKind.TypeArg))
    }
    var first: Int = from
    if (first < 0) {
        first = args.size() - 1 // passed as it stood (`packStart`): its one argument, if any
    }
    if (first < args.size()) {
        var element: AstXmlNode = this.argumentType(args[first])
        if (args.size() - first == 1) {
            val inner: AstXmlNode = semListTypeOf(element)
            if (xmlCount(inner, AstNodeKind.TypeArg) > 0) {
                element = xmlChildPtr(inner, AstNodeKind.TypeArg)
            }
        }
        if (!xmlIsEmpty(element)) {
            var typeArgs: List<AstXmlNode> = List<AstXmlNode>()
            typeArgs.append(semReRole(element, AstNodeKind.TypeArg))
            return semGenericType("List", typeArgs)
        }
    }
    return xmlEmptyNode()
}

// The declaration a call resolves to, as its index into the facts (-1 when nothing matched), by the
// checker's rule: an exact parameter count first, then a last parameter a call may pack into; a
// member call also resolves by its receiver's type. An ambiguous name or unavailable facts resolve to
// nothing; the caller reads the declaration and the package the C++ name spells from.
fun IlExtractor.callTarget(callee: *AstXmlNode, receiver: *AstXmlNode, argNodes: List<AstXmlNode>, member: Bool): Int {
    val argCount: Int = argNodes.size()
    if (this.fn.facts == null) {
        return -1
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    // The candidates are *indices* into the facts, not the facts themselves: a `SemFnFact`
    // carries its declaration node and attribute list, so a copy per candidate would be work.
    // The name index narrows the walk to this name's declarations; receiver form and arity stay per candidate below.
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    var candidates: List<Int> = List<Int>()
    for (index in named) {
        val fact: *SemFnFact = *this.fn.facts.functions[index]
        if (xmlIsEmpty(fact.decl)) {
            continue
        }
        val factMember: Bool = !xmlIsEmpty(fact.receiver)
                || (member && fact.isExtension)
        if (factMember != member) {
            continue
        }
        candidates.append(index)
    }
    // The receiver narrows the candidates when the name leaves more than one - and, with one left,
    // when the receiver is a bare type parameter: a protocol's dispatch (`value.countItems()` on a
    // `T` with `T: Countable`) is no concrete declaration's call. A declaration made on a type
    // parameter of its own is still reached; the unification below accepts it.
    var narrow: Bool = candidates.size() > 1
    if (candidates.size() == 1 && member && !xmlIsEmpty(receiver)) {
        val single: AstXmlNode =
            semResolveTypeAlias(semPointee(this.exprType(receiver)), *this.fn.facts.types)
        val bare: Bool = xmlKind(single) == AstNodeCategory.TypeNamed
                && xmlIsTypeParam(xmlAttr(single, AstNodeAttributeKind.Name), this.fn.typeParams)
        narrow = bare
    }
    if (narrow && member && !xmlIsEmpty(receiver)) {
        val receiverType: AstXmlNode = this.exprType(receiver)
        // Both sides through their `typealias` chains: the receiver's, so a generic alias carries its
        // arguments into the target (`Row<Int>`, `Row<T> = List<T>`, is `List<Int>`), and the
        // declaration's own, so an extension on the alias still matches once the receiver is resolved.
        val recv: AstXmlNode = semResolveTypeAlias(semPointee(receiverType), *this.fn.facts.types)
        var matching: List<Int> = List<Int>()
        for (index in candidates) {
            val fact: *SemFnFact = *this.fn.facts.functions[index]
            val pattern: AstXmlNode = semResolveTypeAlias(this.receiverPattern(fact), *this.fn.facts.types)
            if (!xmlIsEmpty(recv) && !xmlIsEmpty(pattern)) {
                var matches: Bool = semUnifyType(pattern, recv, fact.templateParams)
                if (!matches) {
                    // A method declared on a base resolves on a derived receiver (specs/declarations.md, "Inheritance").
                    val patternName: Str = semClassTypeName(*this.fn.facts.types, pattern)
                    val recvName: Str = semClassTypeName(*this.fn.facts.types, recv)
                    matches = patternName != "" && recvName != ""
                            && semDerivesFromName(*this.fn.facts.types, recvName, patternName)
                }
                if (!matches) {
                    continue // another type's method of the same name
                }
            }
            matching.append(index)
        }
        candidates = matching
    }
    var exact: Int = -1
    var pack: Int = -1
    var exactCount: Int = 0
    var packCount: Int = 0
    var k: Int = 0
    while (k < candidates.size()) {
        val at: Int = candidates[k]
        k++
        val fact: *SemFnFact = *this.fn.facts.functions[at]
        // A `this:`-parameter extension reached by a *plain* call takes its receiver as the call's
        // first argument (`append(xs, 3)`, the spelling the emitted C++ names), so its effective
        // arity is one more than its own parameter count - and that argument must unify with the
        // receiver it names (`count(xs)` is `Array`'s, and `xs` is a `List`).
        val offset: Int = this.plainExtOffset(fact, member)
        var accepts: Bool = true
        if (offset > 0) {
            val argType: AstXmlNode = this.exprType(argNodes[0])
            val pattern: AstXmlNode = semResolveTypeAlias(this.receiverPattern(fact), *this.fn.facts.types)
            var recvOk: Bool = !xmlIsEmpty(argType) && !xmlIsEmpty(pattern)
            if (recvOk) {
                val recv: AstXmlNode = semResolveTypeAlias(semPointee(argType), *this.fn.facts.types)
                recvOk = !xmlIsEmpty(recv) && semUnifyType(pattern, recv, fact.templateParams)
            }
            accepts = recvOk
        }
        val paramCount: Int = fact.paramCount + offset
        if (!accepts) {
            continue
        }
        if (paramCount == argCount) {
            exact = at
            exactCount++
            continue
        }
        if (fact.packTarget && argCount >= paramCount - 1) {
            pack = at
            packCount++
        }
    }
    if (exactCount > 0) {
        if (exactCount == 1) {
            return exact
        }
        // Several same-arity declarations of the name: the arguments' own types pick the overload -
        // the `xmlAtEnd` pair (minui's `*XmlCursor`, xml's `*XmlParser`) is the shape. An argument
        // the rules cannot name, or no candidate whose parameters all unify, leaves it unresolved:
        // the wrong-overload spelling C++ cannot compile is worse than the failure here.
        var matched: Int = -1
        var matchedCount: Int = 0
        var plainMatched: Int = -1
        var plainMatchedCount: Int = 0
        var k2: Int = 0
        while (k2 < candidates.size()) {
            val fact: *SemFnFact = *this.fn.facts.functions[candidates[k2]]
            k2++
            val offset: Int = this.plainExtOffset(fact, member)
            if (fact.paramCount + offset != argCount) {
                continue
            }
            var unify: Bool = true
            if (offset > 0) {
                // The first argument is the receiver: it picks the type whose member this is
                // (`append(xs, 3)` over a `List`, not `Str`), both sides through their `typealias` chains.
                val argType: AstXmlNode = this.exprType(argNodes[0])
                val pattern: AstXmlNode = semResolveTypeAlias(this.receiverPattern(fact), *this.fn.facts.types)
                unify = !xmlIsEmpty(argType) && !xmlIsEmpty(pattern)
                if (unify) {
                    val recv: AstXmlNode = semResolveTypeAlias(semPointee(argType), *this.fn.facts.types)
                    unify = !xmlIsEmpty(recv) && semUnifyType(pattern, recv, fact.templateParams)
                }
            }
            var t: Int = offset
            while (t < argCount && unify) {
                val argType: AstXmlNode = this.exprType(argNodes[t])
                if (xmlIsEmpty(argType)) {
                    unify = false
                    break
                }
                val params: List<AstXmlNode> = xmlChildren(fact.decl, AstNodeKind.Param)
                if (t >= params.size()) {
                    unify = false
                    break
                }
                val paramType: *AstXmlNode = xmlChildPtr(params[t], AstNodeKind.Type)
                if (xmlIsEmpty(paramType)) {
                    unify = false
                    break
                }
                // A pointer parameter takes a value argument of its pointee (the borrow
                // conversion the call applies later): `xmlSkipMisc(*p)` with a `*XmlParser`
                // parameter reads the argument as the value, so the comparison strips the parameter's handle before unifying.
                unify = semUnifyType(*paramType, argType, fact.templateParams)
                if (!unify) {
                    val paramPointee: AstXmlNode = semPointee(paramType)
                    if (!xmlIsEmpty(paramPointee)) {
                        unify = semUnifyType(paramPointee, argType, fact.templateParams)
                    }
                }
                t++
            }
            if (unify) {
                matched = candidates[k2 - 1]
                matchedCount++
                if (!fact.isNative) {
                    plainMatched = matched
                    plainMatchedCount++
                }
            }
        }
        if (matchedCount == 1) {
            return matched
        }
        // Two declarations of one signature: a `@SmGen("kt")` declaration whose implementation is
        // generated Simse source stands beside the generated function, packages apart
        // (`stress/smgen-kt`). The call binds to the generated declaration (`KtGen.kt`), so the one
        // non-native candidate answers.
        if (plainMatchedCount == 1) {
            return plainMatched
        }
        return -1
    }
    if (packCount == 1) {
        return pack
    }
    return -1
}

// Whether a declaration's receiver pattern takes this receiver type - the emitter's
// `unifyType`, which the two spelling targets mirror: the rules' unification, and a
// method declared on a base resolving on a derived receiver (specs/declarations.md).
fun IlExtractor.receiverTakes(
    pattern: AstXmlNode, recv: AstXmlNode, typeParams: *List<Str>
): Bool {
    if (semUnifyType(pattern, recv, typeParams)) {
        return true
    }
    if (xmlKind(pattern) == AstNodeCategory.TypeNamed && xmlKind(recv) == AstNodeCategory.TypeNamed) {
        return semDerivesFromName(
            *this.fn.facts.types,
            xmlAttr(recv, AstNodeAttributeKind.Name),
            xmlAttr(pattern, AstNodeAttributeKind.Name)
        )
    }
    return false
}

// A generic function callee written with type arguments (`width<Str>(...)`, and the explicit
// instantiation the compiler adds): the body's name tables carry its declaration's package, or a
// native's symbol, as a name used as a value does (`IlBody.namePackages`/`nameSymbols`). A
// construction names no function and records nothing.
fun IlExtractor.noteExplicitCallee(name: Str, target: AstXmlNode, packageName: Str): Unit {
    if (this.out.namePackages.has(name) || this.out.nameSymbols.has(name)) {
        return
    }
    if (!xmlIsEmpty(target)) {
        if (xmlAttr(target, AstNodeAttributeKind.IsNative) == "true") {
            val symbol: Str = this.nativeDeclSymbol(target, name)
            if (symbol != "") {
                this.out.nameSymbols.insert(name, symbol)
            }
            return
        }
        this.out.namePackages.insert(name, packageName)
        return
    }
    // An explicit generic call whose overloads the facts did not settle
    // (`pick<Int>(lambda)`: both candidates fit a lambda): the name tables of the facts
    // still name the first plain function's package or a native's symbol, as the spelling
    // used to look them up. A type name constructs and records nothing.
    if (this.fn.facts == null || this.fn.facts.types.has(name)) {
        return
    }
    val pkg: *Str = this.fn.facts.functionPackages.getPtr(name)
    if (pkg != null) {
        this.out.namePackages.insert(name, *pkg)
        return
    }
    val symbol: *Str = this.fn.facts.nativeSymbols.getPtr(name)
    if (symbol != null) {
        this.out.nameSymbols.insert(name, *symbol)
    }
}

// The package a generated task helper's name carries: `<f>Task` and `<f>_smResult` are
// added to the functions after the facts are collected (`CgTask.addTaskHelpers`); a
// source call to one resolves by the suspend function it is made for.
fun IlExtractor.taskHelperPackage(name: Str): Str {
    if (this.fn.facts == null) {
        return ""
    }
    var stem: Str = ""
    if (name.size() > 4 && name.substr(name.size() - 4, 4) == "Task") {
        stem = name.substr(0, name.size() - 4)
    } else if (name.size() > 9 && name.substr(name.size() - 9, 9) == "_smResult") {
        stem = name.substr(0, name.size() - 9)
    } else {
        return ""
    }
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr(stem)
    if (named == null) {
        return ""
    }
    for (idx in named) {
        val fact: *SemFnFact = *this.fn.facts.functions[idx]
        if (xmlAttr(fact.decl, AstNodeAttributeKind.IsSuspend) == "true") {
            return fact.packageName
        }
    }
    return ""
}

// The member-surface name a call on an `Opt`/`Res` spells: the union class's member
// is declared under a `simse_`-prefixed name (`src/rtl/optres.kt`) and the emitter's
// `ilResOptMemberName` renames the authored surface to it. Asked here too, so the
// record's declaration is the surface function the call reaches.
fun IlExtractor.optResMemberName(name: Str, receiverType: AstXmlNode): Str {
    if (name != "value" && name != "error" && name != "hasValue" && name != "isOk") {
        return name
    }
    if (this.fn.facts == null) {
        return name
    }
    val recvType: AstXmlNode = semResolveTypeAlias(semPointee(receiverType), *this.fn.facts.types)
    if (xmlIsEmpty(recvType) || xmlKind(recvType) != AstNodeCategory.TypeGeneric) {
        return name
    }
    val owner: Str = xmlAttr(recvType, AstNodeAttributeKind.Name)
    val decl: *AstXmlNode = this.fn.facts.types.getPtr(owner)
    if (decl == null || xmlAttr(*decl, AstNodeAttributeKind.IsUnionClass) != "true") {
        return name
    }
    if (owner == "Opt" && name == "value") {
        return "simse_optValue"
    }
    if (owner == "Opt" && (name == "hasValue" || name == "isOk")) {
        return "simse_optHasValue"
    }
    if (owner == "Res" && name == "value") {
        return "simse_resValue"
    }
    if (owner == "Res" && (name == "hasValue" || name == "isOk")) {
        return "simse_resHasValue"
    }
    if (owner == "Res" && name == "error") {
        return "simse_resError"
    }
    return name
}

// The declared receiver function a member call *spells*: the emitter's rule
// (`CgResolve.findExtensionFn`), asked once, here - the first function of the name that is not
// native, declares a receiver, takes the call's arity and whose receiver unifies with the receiver
// slot's type. -1 when none does: a native's member, a machine's generated step, a protocol's
// dispatch. A second question from `callTarget`, on purpose: that declines an ambiguity; this only
// names the C++ the spelling reaches, and C++ finishes the choice among same-named overloads.
fun IlExtractor.spellingTarget(name: Str, slotType: AstXmlNode, argCount: Int): Int {
    if (this.fn.facts == null) {
        return -1
    }
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    val recv: AstXmlNode = semResolveTypeAlias(semPointee(slotType), *this.fn.facts.types)
    if (xmlIsEmpty(recv)) {
        return -1
    }
    for (index in named) {
        val fact: *SemFnFact = *this.fn.facts.functions[index]
        if (fact.isNative) {
            continue
        }
        if (fact.paramCount != argCount) {
            continue
        }
        // The receiver, whichever way the extension is written (`semFnReceiverPattern`):
        // the dot form's own, or a `this:` parameter's - the prelude's every generic
        // method on a builtin. Read from `fact.receiver` alone, a `this:`-form body's call
        // reached no declaration here, and the printer fell to the C++ member spelling.
        val pattern: AstXmlNode = semResolveTypeAlias(
            semFnReceiverPattern(fact), *this.fn.facts.types
        )
        if (xmlIsEmpty(pattern)) {
            continue // a plain function of the name is no member
        }
        if (this.receiverTakes(pattern, recv, fact.templateParams)) {
            return index
        }
    }
    return -1
}

// The C++ symbol a native declaration reaches: the declaration's own attribute, else the
// generator's answer from the facts (`SemFacts.nativeSymbols`), which is where a `@SmGen` declaration's symbol lives.
fun IlExtractor.nativeDeclSymbol(decl: *AstXmlNode, name: Str): Str {
    if (xmlIsEmpty(decl) || xmlAttr(decl, AstNodeAttributeKind.IsNative) != "true") {
        return ""
    }
    val direct: Str = this.ilNativeSymbolOf(decl)
    if (direct != "") {
        return direct
    }
    if (this.fn.facts != null) {
        val known: *Str = this.fn.facts.nativeSymbols.getPtr(name)
        if (known != null) {
            return *known
        }
    }
    return ""
}

// The symbol a call on a *type name* reaches (`Resources.get(k)`), from the native
// extensions the facts carry: the first overload of the name whose receiver's outer type is
// `baseName`. It rides the call's record, which is where the reach reads it (`ilReachOfBody`, ReachIl.kt).
fun IlExtractor.staticNativeSymbol(baseName: Str, calleeName: Str): Str {
    if (this.fn.facts == null) {
        return ""
    }
    val overloads: *List<SemExtFact> = this.fn.facts.nativeExtensions.getPtr(calleeName)
    if (overloads == null) {
        return ""
    }
    var i: Int = 0
    while (i < overloads.size()) {
        val ext: SemExtFact = (*overloads)[i]
        if (!xmlIsEmpty(ext.receiver) && semOuterTypeName(ext.receiver) == baseName) {
            return ext.symbol
        }
        i++
    }
    return ""
}

// The native extension a member call *spells*: the emitter's rule (`CgResolve.findNativeExt`), asked
// once, here - the first of the name, in the native table's order, that takes the call's arity and
// whose receiver unifies with the receiver slot's type. -1 when none does.
fun IlExtractor.nativeSpellingTarget(name: Str, slotType: AstXmlNode, argCount: Int): Int {
    if (this.fn.facts == null) {
        return -1
    }
    val overloads: *List<SemExtFact> = this.fn.facts.nativeExtensions.getPtr(name)
    if (overloads == null) {
        return -1
    }
    val recv: AstXmlNode = semResolveTypeAlias(semPointee(slotType), *this.fn.facts.types)
    if (xmlIsEmpty(recv)) {
        return -1
    }
    var i: Int = 0
    while (i < overloads.size()) {
        val ext: SemExtFact = ( * overloads)[i]
        if (!xmlIsEmpty(ext.receiver) && ext.argCount == argCount) {
            val pattern: AstXmlNode = semResolveTypeAlias(ext.receiver, *this.fn.facts.types)
            if (this.receiverTakes(pattern, recv, *ext.typeParams)) {
                return i
            }
        }
        i++
    }
    return -1
}

// Whether a type is `Span<Char>` through its `typealias` chains (`StrView`): the operator
// a string operand's view reaches.
fun IlExtractor.charSpanType(typeNode: AstXmlNode): Bool {
    val resolved: AstXmlNode = semResolveTypeAlias(typeNode, *this.fn.facts.types)
    if (xmlIsEmpty(resolved) || xmlKind(resolved) != AstNodeCategory.TypeGeneric) {
        return false
    }
    if (xmlAttr(resolved, AstNodeAttributeKind.Name) != "Span") {
        return false
    }
    val args: List<AstXmlNode> = xmlChildren(resolved, AstNodeKind.TypeArg)
    if (args.size() != 1) {
        return false
    }
    val element: AstXmlNode = semResolveTypeAlias(args[0], *this.fn.facts.types)
    return xmlKind(element) == AstNodeCategory.TypeNamed
            && xmlAttr(element, AstNodeAttributeKind.Name) == "Char"
}

// The declared operator a binary syntax spells, as its record - the emitter's rule
// (`CgResolve.operatorBinaryFn`), asked once, here: the operator declaration whose receiver takes the
// left operand; for a string operand, the one declared on `Span<Char>` (a `Str` reads as a view of
// itself). -1 is the built-in spelling, and so is a comparison against `null`. `left`/`right` are the
// operands as the instruction carries them (a slot, or a literal's pool index) beside the syntax.
fun IlExtractor.operatorRecord(
    op: Str, dst: Int, left: Int, lhs: *AstXmlNode, right: Int, rhs: *AstXmlNode
): Int {
    val name: Str = semBinaryOperatorName(op)
    if (name == "" || xmlKind(lhs) == AstNodeCategory.ExprNullLit
        || xmlKind(rhs) == AstNodeCategory.ExprNullLit
        || this.fn.facts == null
    ) {
        return -1
    }
    val named: *List<Int> = this.fn.facts.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    // The left operand as the spelling sees it: a slot by its type, a literal by the rules.
    var literal: Str = ""
    if (left < 0 && -1 - left < this.out.pool.size()) {
        literal = this.out.pool[-1 - left]
    }
    var leftType: AstXmlNode = xmlEmptyNode()
    if (left >= 0 && left < this.out.vars.size()) {
        leftType = ilVarType(this.out, left)
    }
    if (xmlIsEmpty(leftType)) {
        leftType = this.exprType(lhs)
    }
    val recv: AstXmlNode = semResolveTypeAlias(semPointee(leftType), *this.fn.facts.types)
    if (!xmlIsEmpty(recv)) {
        // The match has to be the operator's own declaration (`operatorFn`).
        val direct: Int = this.spellingTarget(name, leftType, 1)
        if (direct >= 0) {
            val found: *SemFnFact = *this.fn.facts.functions[direct]
            if (xmlAttr(found.decl, AstNodeAttributeKind.IsOperator) == "true") {
                var argTypes: List<Int> = List<Int>()
                argTypes.append(this.operandType(left, lhs))
                argTypes.append(this.operandType(right, rhs))
                return this.operatorMethod(name, direct, dst, argTypes)
            }
        }
    }
    // The view fallback: a string literal is a view already, a `Str` is read as one.
    val stringy: Bool = (literal.size() > 0 && literal[0] == '\"')
            || (xmlKind(recv) == AstNodeCategory.TypeNamed
            && xmlAttr(recv, AstNodeAttributeKind.Name) == "Str")
    if (!stringy) {
        return -1
    }
    for (index in named) {
        val fact: *SemFnFact = *this.fn.facts.functions[index]
        if (fact.isNative || xmlIsEmpty(semFnReceiverPattern(fact)) || fact.paramCount != 1) {
            continue
        }
        if (xmlAttr(fact.decl, AstNodeAttributeKind.IsOperator) != "true") {
            continue
        }
        if (this.charSpanType(fact.receiver)) {
            var viewArgs: List<Int> = List<Int>()
            viewArgs.append(this.operandType(left, lhs))
            viewArgs.append(this.operandType(right, rhs))
            return this.operatorMethod(name, index, dst, viewArgs)
        }
    }
    return -1
}

// The declared index operator an index syntax spells, as its record (`get` for a read, `set` for a
// write) - the emitter's rule (`operatorFn`): the first function of the name whose receiver takes the
// base at the call's arity, which must be the operator's own declaration; -1 for the built-in
// indexing. The record is a `Method` of the operator function (the shape a member call's has, so dump,
// verifier and emitter read one kind), riding a `BinaryOp` as its last operand; `argTypes` are the
// operands' types, the base first.
fun IlExtractor.indexOperatorRecord(
    name: Str, base: Int, baseExpr: *AstXmlNode, argCount: Int, argTypes: List<Int>
): Int {
    if (this.fn.facts == null) {
        return -1
    }
    var baseType: AstXmlNode = xmlEmptyNode()
    if (base >= 0 && base < this.out.vars.size()) {
        baseType = ilVarType(this.out, base)
    }
    if (xmlIsEmpty(baseType)) {
        baseType = this.exprType(baseExpr)
    }
    if (xmlIsEmpty(baseType)) {
        return -1
    }
    val at: Int = this.spellingTarget(name, baseType, argCount)
    if (at < 0) {
        return -1
    }
    val found: *SemFnFact = *this.fn.facts.functions[at]
    if (xmlAttr(found.decl, AstNodeAttributeKind.IsOperator) != "true") {
        return -1
    }
    return this.operatorMethod(name, at, -1, argTypes)
}

fun IlExtractor.operatorMethod(
    name: Str, at: Int, dst: Int, argTypes: List<Int>
): Int {
    val fact: *SemFnFact = *this.fn.facts.functions[at]
    val target: AstXmlNode = fact.decl
    var recvIsValue: Bool = false
    if (semReceiverParams(target) == 0) {
        recvIsValue = true
    } else {
        val recvType: AstXmlNode = semExtensionReceiver(target)
        recvIsValue = !ilIsReceiverRef(recvType)
    }
    var returnType: Int = -1
    if (dst >= 0 && dst < this.out.vars.size()) {
        returnType = this.out.vars[dst].typeIndex
    }
    val writes: Str = ilWritesOf(name, argTypes, this.out, target)
    return this.methodIndex(
        name, IlMethodKind.Method, -1, returnType, returnType, argTypes, recvIsValue, "", "", writes,
        ilCallGrows(name, target), "", IlCallSurface.Declared, at, -1, false,
        ilCallUnplaced(*name, AstNodeCategory.ExprMember, IlCallSurface.Declared)
    )
}

// The `plusAssign` native extension a local `x += v` resolves to, as a `Method` record
// carrying the symbol the emitter spells (the native extension's receiver and symbol come
// from the facts). -1 when the receiver's type has none.
fun IlExtractor.plusAssignRecord(
    recvSlot: Int, valueSlot: Int, valueExpr: *AstXmlNode
): Int {
    if (this.fn.facts == null || recvSlot < 0 || recvSlot >= this.out.vars.size()) {
        return -1
    }
    val recvType: AstXmlNode = ilVarType(this.out, recvSlot)
    val at: Int = this.nativeSpellingTarget("plusAssign", recvType, 1)
    if (at < 0) {
        return -1
    }
    val overloads: *List<SemExtFact> = this.fn.facts.nativeExtensions.getPtr("plusAssign")
    if (overloads == null || at >= overloads.size()) {
        return -1
    }
    val ext: SemExtFact = (*overloads)[at]
    var argTypes: List<Int> = List<Int>()
    argTypes.append(this.out.vars[recvSlot].typeIndex)
    argTypes.append(this.operandType(valueSlot, valueExpr))
    return this.methodIndex(
        "plusAssign", IlMethodKind.Method, -1, -1, -1, argTypes, false, "", ext.symbol,
        "", false, "", IlCallSurface.Declared, -1, at, ilIsHandleType(ext.receiver), false
    )
}

// Whether `e` builds a value of a declared data class - `Box<Int>(3)` by its generic name, `Res(7)`
// by a bare one - which is what makes `&e` a box to build in place. A container's construction
// (`List<Int>(n)`) is not one, and neither is a `union class` construction (whose only spelling is the
// generated `initByValue` arms): both box a *value* like any other, the shape the promotion can turn
// into a stack pointer (`PromoteRefs.kt`).
fun IlExtractor.isBoxedConstruction(e: *AstXmlNode): Bool {
    if (xmlKind(e) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    val kind: AstNodeCategory = xmlKind(callee)
    if (kind != AstNodeCategory.ExprGenericName && kind != AstNodeCategory.ExprName) {
        return false
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (name == "") {
        return false
    }
    val decl: AstXmlNode = this.dataClassDecl(name)
    if (xmlIsEmpty(decl)) {
        return false
    }
    return xmlAttr(decl, AstNodeAttributeKind.IsUnionClass) != "true"
}

// `Ctor(args)` as the construction it is: a generic name already is one, and a bare name
// is re-spelled as one, because `call` takes its construction branch on the callee's kind.
fun IlExtractor.asConstruction(e: *AstXmlNode): AstXmlNode {
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    if (xmlKind(callee) == AstNodeCategory.ExprGenericName) {
        return * e
    }
    var generic: AstXmlNode =
        AstXmlNode(AstNodeKind.Callee, AstNodeCategory.ExprGenericName, List<AstNodeAttribute>(), Array<AstXmlNode>())
    generic.attributes.append(
        AstNodeAttribute(AstNodeAttributeKind.Name, xmlAttr(callee, AstNodeAttributeKind.Name))
    )
    var callees: List<AstXmlNode> = List<AstXmlNode>()
    callees.append(generic)
    return exprReplaceRole(e, AstNodeKind.Callee, callees)
}

// The declaration of a data class the facts know, by name (empty otherwise): a
// construction's arguments convert against its *fields*, as a call's do against parameters.
fun IlExtractor.dataClassDecl(name: *Str): AstXmlNode {
    if (this.fn.facts == null || name == "") {
        return xmlEmptyNode()
    }
    val decl: *AstXmlNode = this.fn.facts.types.getPtr(name)
    if (decl == null) {
        return xmlEmptyNode()
    }
    if (xmlKind(decl) != AstNodeCategory.DataClass) {
        return xmlEmptyNode()
    }
    return * decl
}

// A fact's receiver *pattern*: its recorded receiver, or - for a `native fun` extension,
// whose receiver is an explicit `this` first parameter - that parameter's type.
fun IlExtractor.receiverPattern(fact: *SemFnFact): AstXmlNode {
    if (!xmlIsEmpty(fact.receiver)) {
        return fact.receiver
    }
    return semExtensionReceiver(fact.decl)
}

// How many leading arguments of a plain call feed a `this:`-parameter extension's receiver: one when
// the fact is such an extension and the call is plain (the receiver travels as the first argument,
// `append(xs, 3)`), zero otherwise. The fact's own `receiver` is empty for exactly these, so the
// extension mark is the test; a member call needs no offset.
fun IlExtractor.plainExtOffset(fact: *SemFnFact, member: Bool): Int {
    if (member || !fact.isExtension) {
        return 0
    }
    return semReceiverParams(fact.decl)
}

// The type of an *argument*, which the pack and a generic callee's bindings ask for: the frame's for
// a name (by the scope it is read in, `varIndex`, never the frame's flat index), the rules' for the
// rest, a call through a local lambda's by its callee (`callResultTypeOf`) - the type the statement
// path's type pass gave the local. A binary, a member read or an index over such operands is the
// rules' own arm over their answers (`semTypeOfBinary`, `semMemberType`, `semIndexElementType`), as a
// lowered binary's destination is typed (`typeBinaryFromOperands`). Asked before anything is lowered;
// what this cannot name is lowered first where the pack asks (`packArguments`).
fun IlExtractor.argumentType(e: AstXmlNode): AstXmlNode {
    if (xmlKind(e) == AstNodeCategory.ExprName) {
        val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
        val found: Int = this.varIndex(name)
        if (found >= 0) {
            return ilVarType(this.out, found)
        }
    }
    val byRules: AstXmlNode = this.exprType(e)
    if (!xmlIsEmpty(byRules) || this.fn.facts == null) {
        return byRules
    }
    if (xmlKind(e) == AstNodeCategory.ExprCall) {
        val callee: AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
        val calleeType: AstXmlNode = this.argumentType(*callee)
        if (!xmlIsEmpty(calleeType)) {
            return this.callResultTypeOf(calleeType)
        }
    }
    if (xmlKind(e) == AstNodeCategory.ExprBinary) {
        val lhs: AstXmlNode = xmlChildPtr(e, AstNodeKind.Lhs)
        val rhs: AstXmlNode = xmlChildPtr(e, AstNodeKind.Rhs)
        val lhsType: AstXmlNode = this.argumentType(*lhs)
        val rhsType: AstXmlNode = this.argumentType(*rhs)
        if (xmlIsEmpty(lhsType) && xmlIsEmpty(rhsType)) {
            return byRules
        }
        val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
        val fromOperands: AstXmlNode = semTypeOfBinary(
            op, lhsType, rhsType, this.fn.facts, this.bodyContext()
        )
        if (!xmlIsEmpty(fromOperands)) {
            return fromOperands
        }
    }
    if (xmlKind(e) == AstNodeCategory.ExprMember) {
        // The rules' own arm over a receiver typed as above (`semMemberType`).
        val receiver: AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
        val baseType: AstXmlNode = this.argumentType(*receiver)
        if (!xmlIsEmpty(baseType)) {
            val member: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            val byBase: AstXmlNode = semMemberType(*this.fn.facts, *this.fn.selfDecl, *baseType, *member)
            if (!xmlIsEmpty(byBase)) {
                return byBase
            }
        }
    }
    if (xmlKind(e) == AstNodeCategory.ExprIndex) {
        // The rules' own arm: a declared `operator get` first, then the container's element.
        val receiver: AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
        val baseType: AstXmlNode = semResolveTypeAlias(
            semPointee(this.argumentType(*receiver)), *this.fn.facts.types
        )
        if (!xmlIsEmpty(baseType)) {
            val index: AstXmlNode = xmlChildPtr(e, AstNodeKind.Index)
            val operatorType: AstXmlNode = semOperatorGetReturn(
                *this.fn.facts, baseType, this.argumentType(*index)
            )
            if (!xmlIsEmpty(operatorType)) {
                return operatorType
            }
            val byBase: AstXmlNode = semIndexElementType(*this.fn.facts.types, *baseType)
            if (!xmlIsEmpty(byBase)) {
                return byBase
            }
        }
    }
    return byRules
}

// Where the *pack* starts in an argument list, or -1 when the arguments are passed as they are. A
// single argument that *is* a list is still the list itself - for a stringification builtin
// (`fmtStr`, `fmtStrWith`) only while it is a list of `Str`s: `"$xs"` with a `List<Int>` is one item
// with no text of its own (`ilStringItem`). An argument the rules cannot name is read as every
// argument is (`argumentType`), and its slot answers (`packArguments`).
fun IlExtractor.packStart(target: *AstXmlNode, args: *List<AstXmlNode>): Int {
    if (xmlIsEmpty(target)) {
        return -1
    }
    val params: List<AstXmlNode> = xmlChildren(target, AstNodeKind.Param)
    if (params.size() == 0) {
        return -1
    }
    val wanted: *AstXmlNode = xmlChildPtr(params[params.size()-1], AstNodeKind.Type)
    if (!semIsPackTarget(wanted)) {
        return -1
    }
    if (args.size() == params.size() - semReceiverParams(target) && args.size() > 0) {
        val last: AstXmlNode = this.argumentType(args[args.size() - 1])
        if (xmlIsEmpty(last) && xmlTypeParamNames(*target).size() > 0) {
            return -1
        }
        if (this.loneIsList(*target, last)) {
            return -1
        }
    }
    return params.size() - 1 - semReceiverParams(target)
}

// Whether a lone argument of type `last` is the list itself and not one item: a list, and for
// a stringification builtin (`fmtStr(fmt, xs)`) one of `Str`s - `"$xs"` with a `List<Int>` is
// one item with no text of its own. A type the rules cannot name is no list the frame has seen.
fun IlExtractor.loneIsList(target: *AstXmlNode, last: AstXmlNode): Bool {
    if (xmlIsEmpty(last)) {
        return false
    }
    val list: AstXmlNode = semListTypeOf(last)
    if (xmlIsEmpty(list)) {
        return false
    }
    val element: AstXmlNode = xmlChildPtr(list, AstNodeKind.TypeArg)
    val item: Bool = tcIsStringifyBuiltin(xmlAttr(target, AstNodeAttributeKind.Name))
            && !xmlIsEmpty(element) && ilTypeText(element) != "Str"
    return !item
}

// The trailing arguments as one list, built by one `Pack` instruction: the list's type is the
// parameter's, the elements are the arguments as values; a `*List<T>` parameter gets the address of
// the fresh list, which outlives the call because it is a slot of this body. `bindings`/`typeParams`
// are the call's own: a generic callee's pack slot must be typed `List<Int>`, not the declaration's
// `List<T>` - the plain arguments' parameters take the same substitution in `call`.
fun IlExtractor.packArguments(
    target: AstXmlNode, args: List<AstXmlNode>, from: Int,
    bindings: *Dictionary<Str, AstXmlNode>, typeParams: *List<Str>
): Int {
    val params: List<AstXmlNode> = xmlChildren(target, AstNodeKind.Param)
    var wanted: AstXmlNode = xmlEmptyNode()
    if (params.size() > 0) {
        wanted = xmlChildPtr(params[params.size() - 1], AstNodeKind.Type)
    }
    if (!xmlIsEmpty(wanted) && bindings.size() > 0) {
        val mapped: AstXmlNode = semSubstitute(wanted, *bindings, *typeParams)
        if (!xmlIsEmpty(mapped)) {
            wanted = mapped
        }
    }
    val list: AstXmlNode = semListTypeOf(wanted)
    var element: AstXmlNode = xmlEmptyNode()
    if (xmlCount(list, AstNodeKind.TypeArg) > 0) {
        element = xmlChildPtr(list, AstNodeKind.TypeArg)
    }
    // A lone argument the rules cannot name - a call through a local lambda - is lowered
    // here, at its turn, and its slot answers what `packStart` could not: the list itself
    // (`loneIsList`), passed as the parameter spells it, with no pack; or one item, like any
    // other, a name the frame types. Lowered once: the item loop reads that slot.
    if (args.size() - from == 1 && xmlIsEmpty(this.argumentType(args[from]))) {
        val item: AstXmlNode = args[from]
        val itemSlot: Int = this.operandOf(*item)
        if (this.loneIsList(*target, ilVarType(this.out, itemSlot))) {
            return this.packArgument(wanted, itemSlot)
        }
        val itemText: Str = this.out.vars[itemSlot].name
        args[from] = linName(AstNodeKind.Arg, *itemText, xmlLine(*item), xmlColumn(*item))
    }
    val slot: Int = this.freshSlot(this.slotTypeText(list), list)
    var operands: List<Int> = List<Int>()
    operands.append(slot)
    var i: Int = from
    while (i < args.size()) {
        operands.append(this.convertArgument(target, element, this.ilStringItem(*target, args[i]), false))
        i++
    }
    this.emit(IlOpKind.Pack, operands)
    return this.packArgument(wanted, slot)
}

// What a call passes for its pack parameter: the list's own slot, or - for a `*List<T>` parameter - the borrow of it.
fun IlExtractor.packArgument(wanted: AstXmlNode, slot: Int): Int {
    if (xmlIsEmpty(wanted) || xmlKind(wanted) == AstNodeCategory.TypeGeneric) {
        return slot // by value
    }
    val handle: AstXmlNode = wanted
    val bound: Int = this.freshSlot(ilTypeText(handle), handle)
    this.emit(IlOpKind.Deref, ilOps2(bound, slot)) // `*List<T>`: the borrow of a fresh slot
    return bound
}

// An item of the stringification builtins (`fmtStr`, `fmtStrWith`) whose type no concatenation
// appends is its `toString` (`ilTextItem`): the member call goes through the call's own extraction,
// so a type that has none is the compiler's member report at the item - where the item stood raw in
// a `List<Str>` for cl.exe to refuse.
fun IlExtractor.ilStringItem(callee: *AstXmlNode, item: AstXmlNode): AstXmlNode {
    if (!tcIsStringifyBuiltin(xmlAttr(callee, AstNodeAttributeKind.Name))) {
        return item
    }
    return this.ilTextItem(item)
}

// The text of a concatenated operand: what stands as it is a `Str`, a borrowed one, and the types
// the fusion appends (`ilConcatAppends`); anything else is its `toString`. An enum is its value,
// `e.toInt()` alone, an `Int` item like any other whose digits the fusion writes (not
// `e.toInt().toString()`: a call written here is in no syntax, `C3861` on a program that spells no
// `toString` of its own). A literal is bound to a slot first (`boxSource`); the call carries the
// item's position, so the report lands there.
fun IlExtractor.ilTextItem(item: AstXmlNode): AstXmlNode {
    var type: AstXmlNode = this.argumentType(item)
    var receiver: AstXmlNode = item
    if (xmlIsEmpty(type)) {
        // An item the rules cannot name off the syntax - a call through a local lambda (`f(1)`), or
        // a binary over one - is lowered into a slot first, once (`convertArgument`): the slot
        // carries the type the lowering gives it, and the item is that slot, never lowered again.
        val slot: Int = this.operandOf(*item)
        type = ilVarType(this.out, slot)
        val slotName: Str = this.out.vars[slot].name
        receiver = linName(AstNodeKind.Arg, *slotName, xmlLine(item), xmlColumn(item))
    }
    if (xmlIsEmpty(type)) {
        return receiver
    }
    val pointee: AstXmlNode = semPointee(*type)
    val text: Str = ilTypeText(pointee)
    if (ilConcatAppends(text)) {
        return receiver
    }
    val isEnum: Bool = ilItemIsEnum(pointee, this)
    if (!isEnum && ilLiteralTypeName(*receiver) != "") {
        val typeNode: AstXmlNode = this.valueType(*receiver)
        val bound: Int = this.freshSlot(this.slotTypeText(typeNode), typeNode)
        this.into(bound, *receiver)
        val boundName: Str = this.out.vars[bound].name
        receiver = linName(
            AstNodeKind.Receiver, *boundName, xmlLine(*receiver), xmlColumn(*receiver)
        )
    }
    var member: Str = "toString"
    if (isEnum) {
        member = "toInt"
    }
    return ilItemCallOn(receiver, member, item)
}

// Whether `a + b` is the text concatenation - the one whose destination is a `Str` and whose
// operands stand as text: no operator of the left operand's own type takes the right one
// (`operatorRecord`'s direct match - `Tag.plus(other: Tag): Str` is its user's, and takes what
// it takes), which leaves the built-in: a `Str` or a text on either side.
fun IlExtractor.ilIsTextPlus(slot: Int, lhs: *AstXmlNode): Bool {
    if (ilVarTypeName(this.out, slot) != "Str" || this.fn.facts == null) {
        return false
    }
    val leftType: AstXmlNode = this.argumentType(*lhs)
    if (!xmlIsEmpty(leftType)) {
        val direct: Int = this.spellingTarget("plus", leftType, 1)
        if (direct >= 0 && direct < this.fn.facts.functions.size()) {
            val found: *SemFnFact = *this.fn.facts.functions[direct]
            if (xmlAttr(found.decl, AstNodeAttributeKind.IsOperator) == "true") {
                return false
            }
        }
    }
    return true
}

// The right operand of `+` over a `Str` (`a + b`): its text (`ilTextItem`), except a view - the
// runtime's `plus` takes a `StrView` as it is, where a text made of it first would only copy.
fun IlExtractor.ilPlusText(item: AstXmlNode): AstXmlNode {
    val type: AstXmlNode = this.argumentType(item)
    if (!xmlIsEmpty(type) && ilTypeText(semPointee(*type)) == "StrView") {
        return item
    }
    return this.ilTextItem(item)
}

// Whether a type node names an enum, as the call extraction asks it (`receiverIsValue`).
fun ilItemIsEnum(pointee: AstXmlNode, ex: *IlExtractor): Bool {
    if (xmlKind(pointee) != AstNodeCategory.TypeNamed || ex.fn.facts == null) {
        return false
    }
    return ex.fn.facts.enumNames.has(xmlAttr(*pointee, AstNodeAttributeKind.Name))
}

// The call `<receiver>.<name>()` written for an item, standing where the item does.
fun ilItemCallOn(receiver: AstXmlNode, name: Str, item: AstXmlNode): AstXmlNode {
    var self: AstXmlNode = receiver
    self.name = AstNodeKind.Receiver
    var member: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprMember, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    member.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    ilAtItem(*member, item)
    xmlAddChild(member, self)
    var call: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprCall, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    ilAtItem(*call, item)
    member.name = AstNodeKind.Callee
    xmlAddChild(call, member)
    return call
}

// A node the compiler writes for an item stands where the item does: its line and column,
// for the report that may come of it.
fun ilAtItem(node: *AstXmlNode, item: AstXmlNode) {
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Line, xmlAttr(*item, AstNodeAttributeKind.Line)))
    node.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Column, xmlAttr(*item, AstNodeAttributeKind.Column)))
}

// A value read out of a handle, as a slot of the pointee's type - what a by-value parameter
// needs when the argument is a borrow or a counted reference (the language's `copy`).
fun IlExtractor.readThrough(pointeeType: *AstXmlNode, from: Int): Int {
    val typeNode: AstXmlNode = pointeeType
    val slot: Int = this.freshSlot(ilTypeText(typeNode), typeNode)
    this.emit(IlOpKind.CopyValue, ilOps2(slot, from))
    return slot
}

// The value a `Box` boxes, as a slot: `Box` reads a slot, and a literal is no storage - `"ab"` passed
// where a `&Str` is wanted boxes a *copy*, so the literal is written into a slot of its own type
// first; the frame's register is what keeps the copy alive for the call.
fun ilLiteralTypeName(e: *AstXmlNode): Str {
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

fun IlExtractor.boxSource(arg: *AstXmlNode): Int {
    if (ilLiteralTypeName(arg) != "") {
        val typeNode: AstXmlNode = this.valueType(arg)
        val copy: Int = this.freshSlot(this.slotTypeText(typeNode), typeNode)
        this.into(copy, arg)
        return copy
    }
    return this.operandOf(arg)
}

// The argument a call passes for one parameter, converted as the two types require
// (`specs/functions.md`): `*T` from `T` takes the place's address (`&x`); `*T` from `&T` the handle's
// pointee (`x.get()`); `T` from `*T`/`&T` a copy of the pointee; `&T` from `T` a boxed copy (`&x`
// means that); `&T` from `*T` nothing, the checker reports it. Nothing is converted when the two are
// the same type; a `*T` binding is a different question, so the writer writes it.
fun IlExtractor.convertArgument(
    callee: *AstXmlNode, param: *AstXmlNode, arg: *AstXmlNode, outPos: Bool
): Int {
    this.lastArgWasPlace = false
    // The argument is the *place* the callee fills (`&x` bound to a `*P` parameter at an `Out`
    // position - `IlMethod.writes`, impl_specs/linear-form-plan.md step 3b): the operand's place
    // rides to the call, and the spelling takes its address - a frame name's slot, or, where the
    // frame holds no slot for the read, an *untyped* read folding at the use into `self->x`, so the
    // address the call takes is the field's own (a typed read would put the address on the copy, and
    // box). The rule is the machine contract's (`tryAdvance(current: *TItem)`) opened to every callee
    // the mask marks. A temporary's address is still the call's to take, so only a name or a member
    // read qualifies; anything else falls through to the conversion below.
    if (outPos && xmlKind(arg) == AstNodeCategory.ExprRef) {
        val operand: *AstXmlNode = xmlChildPtr(arg, AstNodeKind.Operand)
        val kind: AstNodeCategory = xmlKind(operand)
        if (kind == AstNodeCategory.ExprName && !this.isStaticName(xmlAttr(operand, AstNodeAttributeKind.Name))) {
            val slotName: Str = xmlAttr(operand, AstNodeAttributeKind.Name)
            var bound: Int = -1
            if (this.hasVar(slotName)) {
                bound = this.nameOf(operand)
            } else if (!xmlIsEmpty(this.fn.selfDecl)) {
                bound = this.freshSlotText("?")
                this.into(bound, operand)
            }
            if (bound >= 0) {
                this.lastArgWasPlace = true
                return bound
            }
        } else if (kind == AstNodeCategory.ExprMember) {
            val bound: Int = this.freshSlotText("?")
            this.into(bound, operand)
            this.lastArgWasPlace = true
            return bound
        }
    }
    if (xmlIsEmpty(param)) {
        // A machine step resolves no declaration - its parameter is the contract's, not
        // a node here - so the place rule above runs first, and only what it does not
        // take falls through to a conversion against no parameter.
        return this.operandOf(arg)
    }
    // A function *name* passed where a callable type expects one (`markScan(*table, " ", matchSpaces)`
    // with `scan: ScanFunc`): the name has no slot and the rules cannot type the reference itself -
    // the parameter's callable type is the position's answer, and the slot is declared with it.
    if (xmlKind(arg) == AstNodeCategory.ExprName && !xmlIsEmpty(this.ilCallableOf(param))) {
        val fnName: Str = xmlAttr(arg, AstNodeAttributeKind.Name)
        if (this.varIndex(fnName) < 0 && !this.fn.captures.has(fnName)) {
            val fnSlot: Int = this.operandOf(arg)
            if (fnSlot >= 0 && xmlIsEmpty(ilVarType(this.out, fnSlot))) {
                this.setSlotType(fnSlot, param)
            }
            return fnSlot
        }
    }
    // A null argument against a nullable parameter: the placeholder takes the parameter's
    // type (`Ui(null, ...)` is seven `RawPtr` slots, not seven `?`s). The spelling is the
    // destination's either way - the slot folds at its use (`ilFolded`).
    if (xmlKind(arg) == AstNodeCategory.ExprNullLit && ilIsHandleType(param)) {
        val nullSlot: Int = this.freshSlot(ilTypeText(param), param)
        this.emit(IlOpKind.SetVar_Null, ilOps1(nullSlot))
        return nullSlot
    }
    // A lambda takes its contract from the parameter's callable type: an omitted parameter
    // type and the result type come from there, and the closure is built directly.
    if (xmlKind(arg) == AstNodeCategory.ExprLambda) {
        if (!xmlIsEmpty(this.ilCallableOf(param))) {
            return this.lambdaOf(arg, -1, param, *callee)
        }
    }
    val wantPointer: Bool = xmlKind(param) == AstNodeCategory.TypePointer
    val wantShared: Bool = !wantPointer && ilIsHandleType(param)
    // The argument's type, as every question about an argument reads it (`argumentType`): the
    // frame's for a name, the rules' for the rest, a call through a local lambda's by its
    // callee - never a materialised value.
    val actual: AstXmlNode = this.argumentType(arg)
    if (xmlIsEmpty(actual)) {
        return this.operandOf(arg)
    }
    val given: AstXmlNode = semPointee(actual)
    if (xmlIsEmpty(given)) {
        return this.operandOf(arg)
    }
    val havePointer: Bool = xmlKind(actual) == AstNodeCategory.TypePointer
    val haveShared: Bool = !havePointer && ilIsHandleType(actual)
    val haveValue: Bool = !havePointer && !haveShared
    val wanted: AstXmlNode = semPointee(param)
    if (xmlIsEmpty(wanted)) {
        return this.operandOf(arg)
    }
    // The check (impl_specs/linear-form-plan.md, step 1): the same question the conversion is about
    // to answer, asked as a report - an argument whose type does not reach its parameter has reached
    // C++ as the call's mistake. The predicate is the conversion's own (`semArgumentReaches`), so a
    // shape converted above is exactly a shape allowed here. The stringification builtins are exempt
    // (their parts reach the runtime typed, `strAddInt` for an `Int` part); a lone list argument is
    // the list itself only when it is a list of `Str`s (`packStart`). A closure's class is asked last
    // (`closureReachesCallable`): it converts to the callable, and the rules cannot see that.
    if (semCheckTypes() && !tcIsStringifyBuiltin(xmlAttr(callee, AstNodeAttributeKind.Name))
        && !semArgumentReaches(callee, param, actual, this.fn.facts.types, this.fn.typeParams)
        && !this.closureReachesCallable(*actual, param)
    ) {
        val givenText: Str = semaTypeText(actual)
        val givenArticle: Str = tcArticleText(actual)
        val wantedText: Str = semaTypeText(param)
        val wantedArticle: Str = tcArticleText(param)
        tcReport(
            this.out.file, xmlLine(arg), xmlColumn(arg),
            `the argument is @givenArticle @givenText and the parameter wants @wantedArticle @wantedText`
        )
    }
    // Whether the argument is a *derived* type standing where its base is expected
    // (specs/declarations.md, "Inheritance"): the value form copies the prefix, the pointer
    // form is the same address, and an exact match is not a conversion.
    var derived: Bool = false
    if (!semUnifyType(wanted, given, xmlTypeParamNames(callee))) {
        val givenName: Str = semClassTypeName(*this.fn.facts.types, given)
        val wantedName: Str = semClassTypeName(*this.fn.facts.types, wanted)
        derived = givenName != "" && wantedName != ""
                && semDerivesFromName(*this.fn.facts.types, givenName, wantedName)
    }
    if (!derived && ((wantPointer && havePointer) || (wantShared && haveShared))) {
        return this.operandOf(arg) // the same shape already
    }
    // A parameter that is one of the callee's own bare type parameters
    // (`List<T>.append(value: T)`): the *receiver* binds it, so the two types cannot be compared
    // here - a bare parameter is a value, so a handle argument is read through to its own type.
    if (!derived && semIsBareTypeParam(callee, param)) {
        if (haveValue) {
            return this.operandOf(arg)
        }
        return this.readThrough(given, this.operandOf(arg))
    }
    // The pointee comparison follows the callee's own type parameters: `spanOf(xs)` with
    // `items: *List<T>` must see `List<T>` and `List<Int>` as the same shape, which a textual
    // comparison cannot (the non-generic `spanOfStr` matched by accident). Without this the
    // address is never taken and the argument is passed by value.
    if (!derived && !semUnifyType(wanted, given, xmlTypeParamNames(callee))) {
        return this.operandOf(arg) // not the same type
    }
    if (wantPointer) {
        if (derived && havePointer) {
            // `*Derived` where a `*Base` is wanted: the same address, cast. The `Deref`
            // spelling reads a pointer's pointee, so the slot takes the pointer as it is
            // (`cgSubtypeText` spells the `reinterpret_cast`).
            val ptrHandle: AstXmlNode = param
            val ptrSlot: Int = this.freshSlot(ilTypeText(ptrHandle), ptrHandle)
            this.emit(IlOpKind.SetVar, ilOps2(ptrSlot, this.operandOf(arg)))
            return ptrSlot
        }
        // The address. A plain value name is one `Addr` operation - the address said
        // (`impl_specs/linear-form-plan.md`, step 3b); a member/index chain *is* its own address
        // (`&a.f`, never the address of a copy), and a static name its `GetStaticAddr`, both through
        // `into`'s arms. An *index read* is no chain - the getter's value is what gets addressed, a
        // temporary the callee's writes die in - so the check speaks, naming the span's place form.
        // An `Out` position keeps its mouth shut: the callee filling the temporary is the write
        // landing where the call sends it.
        if (!outPos && xmlKind(arg) == AstNodeCategory.ExprIndex && this.isOperatorIndex(arg)) {
            this.tcReportIndexTemp(arg, arg, `the call takes a temporary's address`)
        }
        val handle: AstXmlNode = param
        val bound: Int = this.freshSlot(ilTypeText(handle), handle)
        if (xmlKind(arg) == AstNodeCategory.ExprName
            && !this.isStaticName(xmlAttr(arg, AstNodeAttributeKind.Name))
        ) {
            this.emit(IlOpKind.Addr, ilOps2(bound, this.nameOf(arg)))
        } else {
            this.into(bound, ilDerefNode(arg))
        }
        return bound
    }
    if (wantShared) {
        if (!haveValue && !derived) {
            return this.operandOf(arg) // `&T` from a pointer: the checker reports it
        }
        var source: Int = this.boxSource(arg)
        if (!haveValue) {
            // A `*Derived`/`&Derived` source is read into a value first: the box holds a
            // copy of the prefix, never the source's storage.
            source = this.readThrough(given, source)
        }
        val box: AstXmlNode = param
        val held: Int = this.freshSlot(ilTypeText(box), box)
        // `&x` boxes a copy; a derived `x` boxes the *prefix* - the box's type is its own,
        // so a `&Base` handle is a snapshot slice (`cgSubtypeText`).
        this.emit(IlOpKind.Box, ilOps2(held, source))
        return held
    }
    if (haveValue && !derived) {
        return this.operandOf(arg)
    }
    // The value form: a derived value is copied into the parameter's own type - the base's
    // fields, off the derived value (`cgSubtypeText`).
    return this.readThrough(wanted, this.operandOf(arg))
}
