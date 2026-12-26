// TypeInferCall.kt
//
// `SemInfer`'s call and return types: explicit instantiation, the callee's type parameters,
// member/extension returns and alias resolution. Extension methods on `SemInfer`
// (TypeInfer.kt).

package sema

import compiler

import common

// The return type of a call: the callee's type parameters bound from the receiver, an
// explicit instantiation (`identity<Int>(7)`) or the types of the arguments - the last is
// what makes `twice(f, 5)` an `Int`. A result that still mentions an unbound parameter has
// no type to spell; the checker reports that at the call (`checkCallDeduction`).
// Whether every argument's type unifies with the fact's parameter at its position (a
// pointer parameter accepts an argument of its pointee - the borrow conversion the call
// applies): the test that picks one declaration among several of the same arity, the rule
// the IL's call resolution applies. An argument whose type the rules cannot name
// disqualifies the fact rather than proving it, so an unknown never picks a winner.
fun semFnArgUnifies(fn: *SemFnFact, argTypes: List<AstXmlNode>): Bool {
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    val base: Int = semReceiverParams(fn.decl)
    var t: Int = 0
    while (t < argTypes.size()) {
        if (t + base >= params.size()) {
            return false
        }
        val paramType: *AstXmlNode = xmlChildPtr(params[t + base], AstNodeKind.Type)
        if (xmlIsEmpty(paramType)) {
            return false
        }
        val argType: AstXmlNode = argTypes[t]
        if (xmlIsEmpty(argType)) {
            return false
        }
        if (!semUnifyType(*paramType, argType, *fn.templateParams)) {
            val pointee: AstXmlNode = semPointee(paramType)
            if (xmlIsEmpty(pointee) || !semUnifyType(pointee, argType, *fn.templateParams)) {
                return false
            }
        }
        t++
    }
    return true
}

fun SemInfer.functionReturn(
    name: *Str, typeArgs: *List<AstXmlNode>, receiver: *AstXmlNode, argNodes: *List<AstXmlNode>
): AstXmlNode {
    val named: *List<Int> = this.facts.functionsByName.getPtr(name)
    if (named == null) {
        return xmlEmptyNode()
    }
    // Every exact-arity fact first, before one is chosen: a name several packages declare
    // with the same parameter count (`xmlIntAttr` over `*AstXmlNode` and over `*XmlNode`)
    // is typed by the arguments' own types - the same rule the IL's call resolution
    // applies (`LinearFormExpr.callTarget`), so the type this pass reports is the type of
    // the declaration the emitted call names. No unique unifier answers empty, exactly
    // what an unresolved call answered before. A trailing-pack fact is a candidate only
    // when no exact-arity fact exists (the resolution rule `callTarget` applies); its
    // answer is the substitution's own - the packed element type is bound from the
    // elements' types (`semBindCallArgs`), so `listOf(a, b)` is `List<T>` with `T` the
    // elements' type; a return that still names an unbound parameter (an empty pack, or
    // elements this pass cannot name) refuses itself, while a concrete one
    // (`fmtStrWith('@', t, a, b)`'s `Str`) is typed, which every interpolation's
    // destination slot depends on.
    var exact: List<Int> = List<Int>()
    var packed: List<Int> = List<Int>()
    // A `native fun` extension's `this` parameter is the first *argument* of a plain call
    // (`count(xs)`, `contains(xs, 3)` - the spelling the emitted C++ names), so such a fact
    // matches one argument more than its own parameter count. It is a member still, so it
    // only answers when no plain function of the name does - the same preference the emitted
    // call's resolution applies.
    var extExact: List<Int> = List<Int>()
    val argCount: Int = argNodes.size()
    for (i in named) {
        val fn: *SemFnFact = *this.facts.functions[i]
        if (xmlIsEmpty(xmlChildPtr(fn.decl, AstNodeKind.ReturnType))) {
            continue
        }
        val hasReceiver: Bool = !xmlIsEmpty(fn.receiver)
        if (hasReceiver != !xmlIsEmpty(receiver)) {
            continue
        }
        if (!hasReceiver && fn.isExtension) {
            if (fn.paramCount + 1 == argCount) {
                extExact.append(i)
            }
            continue
        }
        if (fn.paramCount == argCount) {
            exact.append(i)
        } else if (fn.paramCount > 0 && fn.packTarget && argCount >= fn.paramCount - 1) {
            packed.append(i)
        }
    }
    if (exact.size() > 1) {
        var argTypes: List<AstXmlNode> = List<AstXmlNode>()
        for (argNode in argNodes) {
            argTypes.append(this.infer(argNode))
        }
        var unified: List<Int> = List<Int>()
        for (j in exact) {
            if (semFnArgUnifies(*this.facts.functions[j], argTypes)) {
                unified.append(j)
            }
        }
        // Only a *unique* proven unifier overrides the first match: *none* means the
        // arguments' own types are unknown here - a generic's `auto` result, an inference
        // this pass could not name - and the first match stays, whose type the C++
        // compiler re-checks when it deduces the `auto` it feeds. *Several* unifiers are
        // typeable exactly when every one answers the same type: two declarations of one
        // signature (a `@SmGen("kt")` bodyless declaration beside the generated
        // implementation, packages apart) name the same shape, while `xmlSkipMisc`'s
        // cursor-`Res`/parser-`Unit` pair does not, and a pair whose answers this pass
        // cannot spell proves nothing.
        if (unified.size() == 1) {
            exact = unified
        } else if (unified.size() > 1) {
            var agreed: AstXmlNode = xmlEmptyNode()
            var all: Bool = true
            for (j in unified) {
                val answer: AstXmlNode = this.functionReturnOf(j, typeArgs, receiver, argNodes)
                if (xmlIsEmpty(answer)) {
                    all = false
                    break
                }
                if (xmlIsEmpty(agreed)) {
                    agreed = answer
                } else if (semaTypeText(agreed) != semaTypeText(answer)) {
                    all = false
                    break
                }
            }
            if (all && !xmlIsEmpty(agreed)) {
                return agreed
            }
            return xmlEmptyNode()
        }
    } else if (exact.size() == 0 && packed.size() > 0) {
        // No exact-arity fact: the packed ones answer in declaration order, no
        // disambiguation (their argument/parameter counts differ, so a per-position
        // unifier has nothing to compare).
        exact = packed
    }
    for (i in exact) {
        val answer: AstXmlNode = this.functionReturnOf(i, typeArgs, receiver, argNodes)
        if (!xmlIsEmpty(answer)) {
            return answer
        }
    }
    // The plain calls to `this:`-parameter extensions: the first argument is the receiver
    // the binding reads, the rest are the arguments.
    if (exact.size() == 0 && extExact.size() > 0 && argNodes.size() > 0) {
        val extReceiver: AstXmlNode = this.infer(argNodes[0])
        if (!xmlIsEmpty(extReceiver)) {
            var rest: List<AstXmlNode> = List<AstXmlNode>()
            var r: Int = 1
            while (r < argNodes.size()) {
                rest.append(argNodes[r])
                r++
            }
            for (i in extExact) {
                val answer: AstXmlNode = this.functionReturnOf(i, typeArgs, extReceiver, rest)
                if (!xmlIsEmpty(answer)) {
                    return answer
                }
            }
        }
    }
    return xmlEmptyNode()
}

// One fact's answer for `functionReturn`: its declared return with the receiver, the
// explicit type arguments and the arguments' own types bound, and the machine class a
// `..T` return names. Empty when a binding fails or a type parameter stays unbound - the
// caller's rule for what that emptiness means.
fun SemInfer.functionReturnOf(
    i: Int, typeArgs: *List<AstXmlNode>, receiver: *AstXmlNode, argNodes: *List<AstXmlNode>
): AstXmlNode {
    val fn: *SemFnFact = *this.facts.functions[i]
    val ret: *AstXmlNode = xmlChildPtr(fn.decl, AstNodeKind.ReturnType)
    if (xmlIsEmpty(ret)) {
        return xmlEmptyNode()
    }
    val hasReceiver: Bool = !xmlIsEmpty(fn.receiver)
    var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    if (hasReceiver) {
        if (!semBindTypes(fn.receiver, receiver, fn.templateParams, bindings)) {
            return xmlEmptyNode()
        }
    }
    if (typeArgs.size() > 0) {
        if (typeArgs.size() != fn.templateParams.size()) {
            return xmlEmptyNode()
        }
        var bound: Bool = true
        var a: Int = 0
        while (a < typeArgs.size()) {
            if (bound) {
                bound = semBindOne(bindings, fn.templateParams[a], typeArgs[a])
            }
            a++
        }
        if (!bound) {
            return xmlEmptyNode()
        }
    }
    if (fn.templateParams.size() > 0) {
        var argTypes: List<AstXmlNode> = List<AstXmlNode>()
        for (argNode in argNodes) {
            argTypes.append(this.infer(argNode))
        }
        // The receiver binds here too: an extension's plain call names it as the first
        // argument, and `semBindCallArgs` reads the `this` parameter's type for it.
        semBindCallArgs(fn.decl, receiver, *argTypes, *fn.templateParams, *bindings)
    }
    val result: AstXmlNode = semSubstitute(ret, bindings, fn.templateParams)
    if (!xmlIsEmpty(result)) {
        return semMachineType(result, fn, bindings, receiver)
    }
    return xmlEmptyNode()
}

// Binds a declaration's type parameters from the types of a call's arguments: one more
// source the emitter's C++ deduction cannot see (a lambda names its contract only against
// the parameter type, and a `Str` literal is a `StrView` in C++). `argTypes` follows the
// receiver when the call has one, like `params` does; `decl` is the *callee's*, so the
// parameter pair is `params[paramOffset + i]`.
// A parameter/argument pair as the *conversion* sees it: a pointer parameter receives the
// address of a value argument (`convertArgument`), so binding goes through the pointee. A
// pointer (or handle) argument binds as written.
fun semBindArgShape(pattern: AstXmlNode, actual: AstXmlNode): AstXmlNode {
    if (xmlKind(pattern) != AstNodeCategory.TypePointer || xmlIsEmpty(actual)) {
        return pattern
    }
    val actualKind: AstNodeCategory = xmlKind(actual)
    if (actualKind == AstNodeCategory.TypePointer || actualKind == AstNodeCategory.TypeReference) {
        return pattern
    }
    val inner: AstXmlNode = xmlChild(pattern, AstNodeKind.Inner)
    if (xmlIsEmpty(inner)) {
        return pattern
    }
    return inner
}

fun semBindCallArgs(
    decl: *AstXmlNode, receiver: AstXmlNode, argTypes: *List<AstXmlNode>,
    templateParams: *List<Str>, bindings: *Dictionary<Str, AstXmlNode>
): Unit {
    if (templateParams.size() == 0) {
        return
    }
    if (!xmlIsEmpty(receiver)) {
        // The written receiver (`fun List<T>.mapAll(...)`) or the explicit-`this` one
        // (`fun toString(this: Int)`), whichever the declaration uses.
        var pattern: AstXmlNode = xmlChild(decl, AstNodeKind.Receiver)
        if (xmlIsEmpty(pattern)) {
            pattern = semExtensionReceiver(decl)
        }
        if (!xmlIsEmpty(pattern)) {
            semBindBestEffort(pattern, receiver, templateParams, bindings)
        }
    }
    val params: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    val offset: Int = semReceiverParams(decl)
    // A packed call (`listOf("a", "b")`, `fmtStrWith(sep, text, a, b)`): arguments that
    // reach *past* the last parameter are the elements of the list that parameter takes,
    // so the loop below pairs only the leading ones with their parameters. (One argument
    // at the last parameter is that parameter's own - `spanOf(xs)` hands `spanOf` its
    // list, and is not a pack of one.) The elements bind the list's element parameter -
    // one list, one element type, so they have to agree. A call whose elements this pass
    // cannot name, or that mixes types, binds nothing here and answers as it did. Before
    // this the element type was never bound, so a list literal's own type was this pass's
    // to refuse: everything that consumed one in the same statement - a `for` over
    // `listOf(...)`, `listOf(...)[i]` - went untyped, and the `for` template's out slot
    // (which has to be declared) had nothing to declare.
    val last: Int = params.size() - 1
    val packedFrom: Int = last - offset
    if (packedFrom >= 0 && argTypes.size() > packedFrom
        && semIsPackTarget(xmlChildPtr(params[last], AstNodeKind.Type))
    ) {
        val lastType: *AstXmlNode = xmlChildPtr(params[last], AstNodeKind.Type)
        // One argument at the last parameter is that parameter's own when its type is the
        // parameter's - `spanOf(xs)` hands `spanOf` its list (a `List<Int>` into a `*List<T>`) -
        // and an argument of any other type there is the pack's one element: `listOf(1)` is
        // `List<Int>`. The literal of a single element went untyped before this rule, and
        // with it every question asked of it in the same statement - a callee's `*List<T>`
        // parameter reads its argument's type to take its address, and found none to take.
        var packed: Bool = argTypes.size() > packedFrom + 1
        if (!packed && !xmlIsEmpty(argTypes[packedFrom])) {
            val only: AstXmlNode = argTypes[packedFrom]
            var own: Bool = semUnifyType(*lastType, only, templateParams)
            if (!own) {
                val pointee: AstXmlNode = semPointee(*lastType)
                own = !xmlIsEmpty(pointee) && semUnifyType(pointee, only, templateParams)
            }
            packed = !own
        }
        if (packed) {
            var element: AstXmlNode = xmlEmptyNode()
            var agree: Bool = true
            var e: Int = packedFrom
            while (e < argTypes.size()) {
                val one: AstXmlNode = argTypes[e]
                if (xmlIsEmpty(one)
                    || (!xmlIsEmpty(element) && semaTypeText(element) != semaTypeText(one))
                ) {
                    agree = false
                    break
                }
                element = one
                e++
            }
            if (agree) {
                val listType: AstXmlNode = semPointee(xmlChild(params[last], AstNodeKind.Type))
                semBindBestEffort(xmlChild(listType, AstNodeKind.TypeArg), element, templateParams, bindings)
            }
        }
    }
    var i: Int = 0
    while (i < argTypes.size()) {
        val at: Int = offset + i
        if (at >= params.size()) {
            break
        }
        val paramType: *AstXmlNode = xmlChildPtr(params[at], AstNodeKind.Type)
        val argType: AstXmlNode = argTypes[i]
        i++
        if (xmlIsEmpty(paramType) || xmlIsEmpty(argType)) {
            continue
        }
        semBindBestEffort(semBindArgShape(*paramType, argType), argType, templateParams, bindings)
    }
}

// One pattern/actual pair into `bindings`, when their *shapes* match: a pair that does not
// is either an argument the call converts (an `Int` into a `Float64`) or one another
// overload takes, and binds nothing. Bindings are collected aside first, so a pair that
// fails halfway does not leave a half-bound parameter behind.
fun semBindBestEffort(
    pattern: AstXmlNode, actual: AstXmlNode, templateParams: *List<Str>,
    bindings: *Dictionary<Str, AstXmlNode>
): Unit {
    var found: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    if (!semBindTypes(pattern, actual, templateParams, found)) {
        return
    }
    val names: List<Str> = found.keys()
    var i: Int = 0
    while (i < names.size()) {
        val name: Str = names[i]
        i++
        val bound: *AstXmlNode = found.getPtr(name)
        if (bound != null) {
            semBindOne(bindings, name, *bound)
        }
    }
}

// The result of a member call (`recv.name(...)`): a declared extension/method, then a
// native extension, then the built-in accessors, the way the emitter lowers it.
// A receiver type through a `typealias` (`Emitter.resolveAlias`): `StrView` is
// `Span<Char>`, so an extension on `Span<T>` is reachable through a view. A generic alias
// carries its arguments into the target (`Row<Int>` is `List<Int>`), the shared walk
// `semResolveTypeAlias` makes.
fun SemInfer.resolveAlias(typeNode: *AstXmlNode): AstXmlNode {
    return semResolveTypeAlias(typeNode, *this.facts.types)
}

// `x[i]` for a receiver whose type declares `operator fun get` (specs/functions.md): the
// index syntax is the call, so the read's type is that `get`'s return type. Empty when no
// operator matches - a built-in index shape decides then.
fun SemInfer.operatorGetReturn(recvExpr: *AstXmlNode, indexNode: *AstXmlNode): AstXmlNode {
    val recv: AstXmlNode = this.resolveAlias(semPointee(this.infer(recvExpr)))
    if (xmlIsEmpty(recv)) {
        return xmlEmptyNode()
    }
    val named: *List<Int> = this.facts.functionsByName.getPtr("get")
    if (named == null) {
        return xmlEmptyNode()
    }
    for (i in named) {
        val fn: *SemFnFact = *this.facts.functions[i]
        if (fn.isNative || xmlIsEmpty(fn.receiver)) {
            continue
        }
        if (fn.paramCount != 1
            || xmlAttr(fn.decl, AstNodeAttributeKind.IsOperator) != "true"
        ) {
            continue
        }
        val ret: *AstXmlNode = xmlChildPtr(fn.decl, AstNodeKind.ReturnType)
        if (xmlIsEmpty(ret)) {
            continue
        }
        var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        if (!semBindTypes(this.resolveAlias(fn.receiver), recv, fn.templateParams, bindings)) {
            continue
        }
        if (fn.templateParams.size() > 0) {
            var argTypes: List<AstXmlNode> = List<AstXmlNode>()
            argTypes.append(this.infer(indexNode))
            semBindCallArgs(fn.decl, xmlEmptyNode(), *argTypes, *fn.templateParams, *bindings)
        }
        val result: AstXmlNode = semSubstitute(ret, bindings, fn.templateParams)
        if (!xmlIsEmpty(result)) {
            return semMachineType(result, fn, bindings, recv)
        }
    }
    return xmlEmptyNode()
}

// `a < b`/`a == b`/`a + b` for a left operand whose type declares the operator
// (specs/functions.md): the expression's type is the operator's return type - Bool for the
// comparisons and `equals` by contract, whatever `plus` answers for `+`. Empty when no
// operator matches: the built-in rule decides then. The operands' types are the caller's
// to infer, once: `ExprBinary`'s rule.
fun SemInfer.operatorBinaryReturn(name: *Str, lhsType: AstXmlNode, rhsType: AstXmlNode): AstXmlNode {
    val recv: AstXmlNode = this.resolveAlias(semPointee(lhsType))
    if (xmlIsEmpty(recv)) {
        return xmlEmptyNode()
    }
    val named: *List<Int> = this.facts.functionsByName.getPtr(name)
    if (named == null) {
        return xmlEmptyNode()
    }
    for (i in named) {
        val fn: *SemFnFact = *this.facts.functions[i]
        if (fn.isNative || xmlIsEmpty(fn.receiver)) {
            continue
        }
        if (fn.paramCount != 1
            || xmlAttr(fn.decl, AstNodeAttributeKind.IsOperator) != "true"
        ) {
            continue
        }
        val ret: *AstXmlNode = xmlChildPtr(fn.decl, AstNodeKind.ReturnType)
        if (xmlIsEmpty(ret)) {
            continue
        }
        var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        if (!semBindTypes(this.resolveAlias(fn.receiver), recv, fn.templateParams, bindings)) {
            continue
        }
        if (fn.templateParams.size() > 0) {
            var argTypes: List<AstXmlNode> = List<AstXmlNode>()
            argTypes.append(rhsType)
            semBindCallArgs(fn.decl, xmlEmptyNode(), *argTypes, *fn.templateParams, *bindings)
        }
        val result: AstXmlNode = semSubstitute(ret, bindings, fn.templateParams)
        if (!xmlIsEmpty(result)) {
            return semMachineType(result, fn, bindings, recv)
        }
    }
    return xmlEmptyNode()
}

// The element of the view a container iterates: `Str` holds `Char`, and `Span<T>`,
// `List<T>` and `Array<T>` - the types a `for` borrows into a span (`spanConversion`) -
// hold `T`. Empty for any other type: it declares no wrap. `outer` is the receiver's type
// with its handles and aliases already resolved.
fun semWrapElement(outer: AstXmlNode): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(outer)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return xmlEmptyNode()
    }
    val name: Str = xmlAttr(outer, AstNodeAttributeKind.Name)
    if (name == "Str") {
        return semNamedType("Char")
    }
    if (name != "Span" && name != "List" && name != "Array") {
        return xmlEmptyNode()
    }
    val args: List<AstXmlNode> = xmlChildren(outer, AstNodeKind.TypeArg)
    if (args.size() == 1) {
        return semReRole(args[0], AstNodeKind.Type)
    }
    return xmlEmptyNode()
}

fun SemInfer.memberReturn(callee: *AstXmlNode, argNodes: *List<AstXmlNode>): AstXmlNode {
    val receiverType: AstXmlNode = this.infer(xmlChildPtr(callee, AstNodeKind.Receiver))
    val recv: AstXmlNode = this.resolveAlias(semPointee(receiverType))
    if (xmlIsEmpty(recv)) {
        return xmlEmptyNode()
    }
    val calleeText: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    // A name declared more than once on this receiver (`splitIter(StrView)` / `splitIter(Char)`)
    // is decided by the arguments: the first candidate whose parameters the arguments can
    // reach. A candidate the arguments cannot tell about (an untyped lambda, say) keeps the
    // old behavior - the first receiver match answers - so only real overloads move.
    var fallback: AstXmlNode = xmlEmptyNode()
    val named: *List<Int> = this.facts.functionsByName.getPtr(calleeText)
    if (named != null) {
        for (i in named) {
            val fn: *SemFnFact = *this.facts.functions[i]
            if (fn.isNative || xmlIsEmpty(fn.receiver)) {
                continue
            }
            val ret: *AstXmlNode = xmlChildPtr(fn.decl, AstNodeKind.ReturnType)
            if (xmlIsEmpty(ret)) {
                continue
            }
            var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
            if (!semBindTypes(this.resolveAlias(fn.receiver), recv, fn.templateParams, bindings)) {
                continue
            }
            if (fn.templateParams.size() > 0) {
                var argTypes: List<AstXmlNode> = List<AstXmlNode>()
                for (argNode in argNodes) {
                    argTypes.append(this.infer(argNode))
                }
                semBindCallArgs(fn.decl, xmlEmptyNode(), *argTypes, *fn.templateParams, *bindings)
            }
            val result: AstXmlNode = semSubstitute(ret, bindings, fn.templateParams)
            if (xmlIsEmpty(result)) {
                continue
            }
            val machine: AstXmlNode = semMachineType(result, fn, bindings, recv)
            if (this.callArgsReach(fn, argNodes)) {
                return machine
            }
            if (xmlIsEmpty(fallback)) {
                fallback = machine
            }
        }
    }
    if (!xmlIsEmpty(fallback)) {
        return fallback
    }
    val extensions: *List<SemExtFact> = this.facts.nativeExtensions.getPtr(calleeText)
    if (extensions != null) {
        var e: Int = 0
        while (e < extensions.size()) {
            val ext: *SemExtFact = *extensions[e]
            e++
            if (xmlIsEmpty(ext.receiver) || xmlIsEmpty(ext.returnType)) {
                continue
            }
            var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
            if (!semBindTypes(this.resolveAlias(ext.receiver), recv, ext.typeParams, bindings)) {
                continue
            }
            val result: AstXmlNode = semSubstitute(ext.returnType, bindings, ext.typeParams)
            if (!xmlIsEmpty(result)) {
                return result
            }
        }
    }
    if (xmlKind(recv) == AstNodeCategory.TypeYield) {
        // A machine's surface is the lowering's ABI: `advance()` steps it, `current` holds
        // what it yielded, and `tryAdvance(slot)` is the one-method form the `Yieldable`
        // protocol names - step, and the element lands in the caller's slot. Typing them
        // makes a `for`'s loop variable a typed binding.
        if (calleeText == "advance" || calleeText == "tryAdvance") {
            return semNamedType("Bool")
        }
        // A machine is already iterable: `x.iterValues()` is `x` (`impl_specs/for.md`); `..T`
        // is not spellable, so no function could take one.
        if (calleeText == "iterValues") {
            return receiverType
        }
    }
    // A container's wrap (`impl_specs/for.md`): `xs.iterValues()` on a type a `for` borrows
    // into a span is the machine over that view's element - the one iterator machine a
    // program carries. No declaration says so (the checker rewrites the receiver to the
    // view, `Analyzer.spanForAt`, and the type pass then meets `Span<T>.iterValues`), but
    // the checker asks the question *before* that rewrite, so the rule is the oracle's
    // (`semWrapElement`) and the checker reads it from here.
    if (calleeText == "iterValues" || calleeText == "iter") {
        val element: AstXmlNode = semWrapElement(recv)
        if (!xmlIsEmpty(element)) {
            if (calleeText == "iter") {
                // `iter` hands out the element's *place*, so the machine yields `..*T`.
                return semMachineOfElement(semPointerOf(element))
            }
            return semMachineOfElement(element)
        }
    }
    if (xmlKind(recv) == AstNodeCategory.TypeGeneric) {
        val typeArgs: List<AstXmlNode> = xmlChildren(recv, AstNodeKind.TypeArg)
        val recvName: Str = xmlAttr(recv, AstNodeAttributeKind.Name)
        // The static constructor forms (`Opt<int>.none()`, `Res<int>.ok(42)`,
        // specs/core-types.md) have no declaration, so their result type is stated here:
        // the type they are qualified by. Per *name* - `EnumType.fromInt(n)` is the enum
        // rule's (`specs/declarations.md`), deliberately not in this list.
        if ((recvName == "Opt" && (calleeText == "none" || calleeText == "some"))
            || (recvName == "Res" && (calleeText == "ok" || calleeText == "err"))
        ) {
            return semReRole(recv, AstNodeKind.Type)
        }
        if (calleeText == "value" && (recvName == "Opt" || recvName == "Res")
            && typeArgs.size() > 0
        ) {
            return semReRole(typeArgs[0], AstNodeKind.Type)
        }
        if (calleeText == "error" && recvName == "Res") {
            return semNamedType("Str")
        }
        if ((calleeText == "size" || calleeText == "count")
            && (recvName == "List" || recvName == "Array" || recvName == "Dictionary"
                    || recvName == "SmallVector" || recvName == "Span")
        ) {
            return semNamedType("Int")
        }
    }
    if (xmlKind(recv) == AstNodeCategory.TypeNamed && calleeText == "size"
        && xmlAttr(recv, AstNodeAttributeKind.Name) == "Str"
    ) {
        return semNamedType("Int")
    }
    if (calleeText == "isOk" || calleeText == "hasValue") {
        return semNamedType("Bool")
    }
    // An enum's conversions (`specs/declarations.md`): `E.toInt()` is the member's
    // integer value, `E.fromInt(n)` the unchecked cast back.
    if (xmlKind(recv) == AstNodeCategory.TypeNamed
        && this.facts.enumNames.has(xmlAttr(recv, AstNodeAttributeKind.Name))
    ) {
        if (calleeText == "toInt") {
            return semNamedType("Int")
        }
        if (calleeText == "fromInt") {
            return semReRole(recv, AstNodeKind.Type)
        }
    }
    return this.classMemberReturn(*recv, calleeText)
}

// Whether every argument can reach this declaration's parameter: the test that decides
// between two overloads on one receiver (`splitIter(StrView)` / `splitIter(Char)`). False
// when a type cannot be told (an untyped lambda), so the caller keeps its fallback.
fun SemInfer.callArgsReach(fn: *SemFnFact, argNodes: *List<AstXmlNode>): Bool {
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    var base: Int = 0
    if (params.size() > 0 && xmlAttr(params[0], AstNodeAttributeKind.Name) == "this") {
        base = 1
    }
    if (params.size() - base != argNodes.size()) {
        return false
    }
    var i: Int = 0
    while (i < argNodes.size()) {
        val pattern: *AstXmlNode = xmlChildPtr(params[base + i], AstNodeKind.Type)
        if (xmlIsEmpty(pattern)) {
            return false
        }
        val actual: AstXmlNode = this.infer(argNodes[i])
        if (xmlIsEmpty(actual) || !this.argReachesParam(pattern, actual, fn.templateParams)) {
            return false
        }
        i++
    }
    return true
}

fun SemInfer.argReachesParam(pattern: *AstXmlNode, actual: AstXmlNode, typeParams: *List<Str>): Bool {
    if (semUnifyType(pattern, actual, typeParams)) {
        return true
    }
    // A `Str` argument reaches a view parameter as a view of itself (`spanOfStr`): a string
    // literal is a `Str` to the pass, and the call site views it.
    return this.paramIsView(pattern) && semIsStrType(actual)
}

// A view parameter: `Span<T>`, `StrView`, or a `typealias` reaching one, followed the way
// `Analyzer.isViewType` follows them (a generic alias carries its arguments into the
// target, the shared `semResolveTypeAlias` walk).
fun SemInfer.paramIsView(pattern: *AstXmlNode): Bool {
    val resolved: AstXmlNode = semResolveTypeAlias(pattern, *this.facts.types)
    if (xmlIsEmpty(resolved)) {
        return false
    }
    return semaIsSpanType(resolved)
}

fun semIsStrType(typeNode: AstXmlNode): Bool {
    return xmlKind(typeNode) == AstNodeCategory.TypeNamed
            && xmlAttr(typeNode, AstNodeAttributeKind.Name) == "Str"
}

// A member of a data class no `SemFnFact` stands for: a *prelude* class's methods
// (`Emitter.collect` skips prelude declarations, so `Span<Char>.at`'s `T` is not in
// the facts). The receiver's own type arguments bind the class's type parameters. The walk
// follows the base chain, so a method a class inherits answers like its own; a base takes
// no type parameters, so nothing binds at those steps.
fun SemInfer.classMemberReturn(recv: *AstXmlNode, calleeName: *Str): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(recv)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return xmlEmptyNode()
    }
    val typeName: Str = xmlAttr(recv, AstNodeAttributeKind.Name)
    var classDecl: *AstXmlNode = this.facts.types.getPtr(typeName)
    if (classDecl == null) {
        return xmlEmptyNode()
    }
    if (classDecl.name != AstNodeKind.DataClass) {
        return xmlEmptyNode()
    }
    var classParams: List<Str> = xmlTypeParamNames(*classDecl)
    var typeArgs: List<AstXmlNode> = xmlChildren(recv, AstNodeKind.TypeArg)
    var guard: Int = 0
    while (classDecl != null && guard < 64) {
        guard++
        if (classParams.size() == typeArgs.size()) {
            var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
            var i: Int = 0
            while (i < classParams.size()) {
                bindings.insert(classParams[i], typeArgs[i])
                i++
            }
            val methods: List<AstXmlNode> = xmlChildren(*classDecl, AstNodeKind.Function)
            for (*method in methods) {
                if (xmlAttr(method, AstNodeAttributeKind.Name) != calleeName) {
                    continue
                }
                val ret: *AstXmlNode = xmlChildPtr(method, AstNodeKind.ReturnType)
                if (xmlIsEmpty(ret)) {
                    continue
                }
                val result: AstXmlNode = semSubstitute(ret, bindings, classParams)
                if (!xmlIsEmpty(result)) {
                    return result
                }
            }
            // A field holding a callable (`LinOptPass.run(...)`): a call through it answers
            // the callable's own return type, the same rule `callableReturn` applies to a
            // value. Methods win over a same-named field - the call shape a class declares.
            val fields: List<AstXmlNode> = xmlChildren(*classDecl, AstNodeKind.Field)
            for (*field in fields) {
                if (xmlAttr(field, AstNodeAttributeKind.Name) != calleeName) {
                    continue
                }
                val fieldTypeNode: *AstXmlNode = xmlChildPtr(field, AstNodeKind.Type)
                if (xmlIsEmpty(fieldTypeNode)) {
                    continue
                }
                val fieldType: AstXmlNode = semSubstitute(fieldTypeNode, bindings, classParams)
                if (xmlKind(fieldType) == AstNodeCategory.TypeFunction) {
                    return xmlChild(fieldType, AstNodeKind.ReturnType)
                }
            }
        }
        classDecl = semaBaseDecl(*this.facts.types, *classDecl)
        classParams = List<Str>()
        typeArgs = List<AstXmlNode>()
    }
    return xmlEmptyNode()
}

// A callable's own return type: calling a *value* of function type (`predicate(x)`) is
// an indirect call, resolved through a `typealias` as the emitter resolves it (a generic
// alias carries its arguments into the target, the shared `semResolveTypeAlias` walk).
fun SemInfer.callableReturn(typeNode: *AstXmlNode): AstXmlNode {
    val resolved: AstXmlNode = semResolveTypeAlias(semPointee(typeNode), *this.facts.types)
    if (xmlKind(resolved) == AstNodeCategory.TypeFunction) {
        return xmlChild(resolved, AstNodeKind.ReturnType)
    }
    return xmlEmptyNode()
}

// A bare call that names only extensions is the implicit-`this` spelling: without the
// rewrite the call lowers with no receiver at all - the C++ spelled from it has the wrong
// arity (`ns1_count()` against `ns1_count(Out* self)`; the shape that broke the compiler's
// own build when a module added a `collect`). The callee becomes the member form, `this`
// the receiver, but only when the extension's receiver unifies with the *enclosing
// function's own* `self` - a bare `xmlAtEnd()` inside an `XmlParser` method must not bind
// to an `XmlCursor` extension just because the arity fits. Answers the extension's return
// type, empty when nothing unified.
fun SemInfer.implicitThisReturn(callee: *AstXmlNode, argNodes: *List<AstXmlNode>): AstXmlNode {
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (name.isEmpty()) {
        return xmlEmptyNode()
    }
    var self: AstXmlNode = this.body.selfType
    if (xmlIsEmpty(self)) {
        return xmlEmptyNode()
    }
    val recv: AstXmlNode = this.resolveAlias(self)
    val named: *List<Int> = this.facts.functionsByName.getPtr(name)
    if (named == null) {
        return xmlEmptyNode()
    }
    for (i in named) {
        val fn: *SemFnFact = *this.facts.functions[i]
        if (xmlIsEmpty(fn.receiver)) {
            continue
        }
        val paramCount: Int = fn.paramCount
        if (paramCount != argNodes.size()) {
            continue
        }
        var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        if (!semBindTypes(fn.receiver, recv, fn.templateParams, bindings)) {
            continue
        }
        // The receiver unifies with `self`: the callee becomes the member form.
        var thisExpr: AstXmlNode = AstXmlNode(
            AstNodeKind.Expr, AstNodeCategory.ExprName,
            List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        thisExpr.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, "this"))
        var member: AstXmlNode = AstXmlNode(
            AstNodeKind.Expr, AstNodeCategory.ExprMember,
            List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        member.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
        var thisChild: AstXmlNode = thisExpr
        thisChild.name = AstNodeKind.Receiver
        xmlAddChild(member, thisChild)
        callee.kind = AstNodeCategory.ExprMember
        callee.attributes = member.attributes
        callee.Children = member.Children
        val ret: *AstXmlNode = xmlChildPtr(fn.decl, AstNodeKind.ReturnType)
        if (xmlIsEmpty(ret)) {
            return xmlEmptyNode()
        }
        return semSubstitute(ret, bindings, fn.templateParams)
    }
    return xmlEmptyNode()
}

fun SemInfer.callReturn(callee: *AstXmlNode, argNodes: *List<AstXmlNode>): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(callee)
    when (kind) {
        AstNodeCategory.ExprGenericName -> {
            val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            if (this.isTypeName(name)) {
                return semGenericType(name, xmlChildren(callee, AstNodeKind.TypeArg))
            }
            return this.functionReturn(name, xmlChildren(callee, AstNodeKind.TypeArg), xmlEmptyNode(), argNodes)
        }

        AstNodeCategory.ExprName -> {
            val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            if (this.isTypeName(name)) {
                return semNamedType(name)
            }
            val direct: AstXmlNode = this.functionReturn(name, List<AstXmlNode>(), xmlEmptyNode(), argNodes)
            if (!xmlIsEmpty(direct)) {
                return direct
            }
            val extension: AstXmlNode = this.implicitThisReturn(callee, argNodes)
            if (!xmlIsEmpty(extension)) {
                return extension
            }
            return this.callableReturn(this.lookup(name))
        }

        AstNodeCategory.ExprMember -> {
            return this.memberReturn(callee, argNodes)
        }
    }
    return xmlEmptyNode()
}

fun SemInfer.infer(e: *AstXmlNode): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprIntLit -> {
            // A decimal literal wider than `Int32` is an `Int64`: `0 - 9223372036854775807`
            // was `Int - Int` (the literal's own type), truncated at the temporary the
            // lowering hoists, and the wider-operand rule never saw a wider side to pick.
            if (semIsInt64Literal(xmlAttr(e, AstNodeAttributeKind.Text))) {
                return semNamedType("Int64")
            }
            return semNamedType("Int")
        }

        AstNodeCategory.ExprFloatLit -> {
            return semNamedType("Float64")
        }

        AstNodeCategory.ExprStrLit -> {
            return semNamedType("Str")
        }

        AstNodeCategory.ExprCharLit -> {
            return semNamedType("Char")
        }

        AstNodeCategory.ExprBoolLit -> {
            return semNamedType("Bool")
        }

        AstNodeCategory.ExprNullLit -> {
            return xmlEmptyNode()
        }

        AstNodeCategory.ExprName -> {
            val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            if (name == "this") {
                return semReRole(copy(this.body.selfType), AstNodeKind.Type)
            }
            val local: AstXmlNode = this.lookup(name)
            if (!xmlIsEmpty(local)) {
                return local
            }
            // File-level static storage (specs/statics.md).
            val staticType: *AstXmlNode = this.facts.statics.getPtr(name)
            if (staticType != null) {
                return semReRole(*staticType, AstNodeKind.Type)
            }
            // A bare enum type name used as the receiver of a static conversion.
            if (this.facts.enumNames.has(name)) {
                return semNamedType(name)
            }
            return xmlEmptyNode()
        }

        AstNodeCategory.ExprGenericName -> {
            val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            if (!this.isTypeName(name)) {
                return xmlEmptyNode()
            }
            return semGenericType(name, xmlChildren(e, AstNodeKind.TypeArg))
        }

        AstNodeCategory.ExprMember -> {
            val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
            // An enum member expression has the enum's type.
            if (xmlKind(lhs) == AstNodeCategory.ExprName
                && this.facts.enumNames.has(xmlAttr(lhs, AstNodeAttributeKind.Name))
            ) {
                return semNamedType(xmlAttr(lhs, AstNodeAttributeKind.Name))
            }
            val baseType: AstXmlNode = this.infer(lhs)
            val base: AstXmlNode = semPointee(baseType)
            if (xmlIsEmpty(base)) {
                return xmlEmptyNode()
            }
            val memberText: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            if (xmlKind(base) == AstNodeCategory.TypeYield) {
                // A machine's `current` field (`impl_specs/for.md`): what it last yielded.
                // For `iter` the element type *is* `*T`, a place rather than a copy.
                if (memberText == "current") {
                    return semReRole(xmlChild(base, AstNodeKind.Inner), AstNodeKind.Type)
                }
            }
            if (xmlKind(base) == AstNodeCategory.TypeGeneric && xmlAttr(
                    base,
                    AstNodeAttributeKind.Name
                ) == "Res"
            ) {
                val typeArgs: List<AstXmlNode> = xmlChildren(base, AstNodeKind.TypeArg)
                // The spec spells these `value`/`error`, the RTL's fields `Value`/`Error`;
                // an unremapped name is emitted as written, so both reach C++ (core-types.md).
                if ((memberText == "value" || memberText == "Value") && typeArgs.size() > 0) {
                    return semReRole(typeArgs[0], AstNodeKind.Type)
                }
                if (memberText == "error" || memberText == "Error") {
                    return semNamedType("Str")
                }
            }
            // A `typealias` receiver (`StrView.startsWith`'s `this.len`) reads the class the
            // alias names: the same walk the destructuring bind makes (`resolveTypeAliases`).
            val resolved: AstXmlNode = this.resolveTypeAliases(base)
            val baseKind: AstNodeCategory = xmlKind(resolved)
            if (baseKind == AstNodeCategory.TypeNamed || baseKind == AstNodeCategory.TypeGeneric) {
                val baseName: Str = xmlAttr(resolved, AstNodeAttributeKind.Name)
                var decl: *AstXmlNode = this.facts.types.getPtr(baseName)
                if (decl == null) {
                    if (!xmlIsEmpty(this.body.selfDecl)
                        && xmlAttr(this.body.selfDecl, AstNodeAttributeKind.Name) == baseName
                    ) {
                        // A class the lowering built (a state machine): its fields are reached
                        // through the body's own context, not a written declaration.
                        decl = *this.body.selfDecl
                    }
                }
                if (decl != null && decl.name == AstNodeKind.DataClass) {
                    val field: AstXmlNode = semFindField(*this.facts.types, *decl, memberText)
                    if (!xmlIsEmpty(field)) {
                        return this.instantiate(decl, resolved, xmlChild(field, AstNodeKind.Type))
                    }
                }
            }
            return xmlEmptyNode()
        }

        AstNodeCategory.ExprLambda -> {
            // A lambda's type is the callable it is used as: the parameter types it
            // annotates, plus its *result*, inferred from the body with the lambda's own
            // parameters in scope. A callable's return has nothing else to name it, and a
            // generic call that only its result can bind (`select`'s `U`) needs it.
            var fnType: AstXmlNode = AstXmlNode(
                AstNodeKind.Type, AstNodeCategory.TypeFunction, List<AstNodeAttribute>(), Array<AstXmlNode>()
            )
            val paramTypes: List<AstXmlNode> = xmlChildren(e, AstNodeKind.ParamType)
            xmlAddChildren(fnType, paramTypes)
            val paramNames: List<Str> = xmlLambdaParams(e)
            this.pushScope()
            var i: Int = 0
            while (i < paramNames.size() && i < paramTypes.size()) {
                this.scopes[this.scopes.size() - 1].insert(paramNames[i], paramTypes[i])
                i++
            }
            var result: AstXmlNode = xmlEmptyNode()
            for (*stmt in xmlChildren(xmlChildPtr(e, AstNodeKind.Body), AstNodeKind.Stmt)) {
                if (xmlKind(stmt) == AstNodeCategory.StmtExprStmt) {
                    val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Expr)
                    if (!xmlIsEmpty(value)) {
                        result = this.infer(value)
                    }
                } else if (xmlKind(stmt) == AstNodeCategory.StmtReturn) {
                    val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
                    if (!xmlIsEmpty(value)) {
                        result = this.infer(value)
                    }
                }
                if (!xmlIsEmpty(result)) {
                    break
                }
            }
            this.popScope()
            if (!xmlIsEmpty(result)) {
                xmlAddChild(fnType, semReRole(result, AstNodeKind.ReturnType))
            }
            return fnType
        }

        AstNodeCategory.ExprCall -> {
            return this.callReturn(xmlChildPtr(e, AstNodeKind.Callee), xmlChildren(e, AstNodeKind.Arg))
        }

        AstNodeCategory.ExprIndex -> {
            // An `operator fun get` on the receiver's type is the index syntax's meaning
            // (specs/functions.md): the result is that `get`'s return type. The built-in
            // container shapes below decide when nothing declares one.
            val operatorType: AstXmlNode = this.operatorGetReturn(
                xmlChildPtr(e, AstNodeKind.Receiver), xmlChildPtr(e, AstNodeKind.Index)
            )
            if (!xmlIsEmpty(operatorType)) {
                return operatorType
            }
            // The receiver through a `typealias`: `StrView` is `Span<Char>`, so a view's
            // index is the span's element (`Char`) where the bare alias would leave it `?`.
            val baseType: AstXmlNode =
                this.resolveAlias(this.infer(xmlChildPtr(e, AstNodeKind.Receiver)))
            val base: AstXmlNode = this.resolveAlias(semPointee(baseType))
            if (xmlIsEmpty(base)) {
                return xmlEmptyNode()
            }
            if (xmlKind(base) == AstNodeCategory.TypeNamed && xmlAttr(base, AstNodeAttributeKind.Name) == "Str") {
                return semNamedType("Char")
            }
            if (xmlKind(base) != AstNodeCategory.TypeGeneric) {
                val pointee: *AstXmlNode = xmlChildPtr(baseType, AstNodeKind.Inner)
                // A raw pointer indexed with no container underneath is C pointer
                // arithmetic: the element is the pointee, one handle layer off - `ps[i]`
                // over a `ps: *Cell` is a `Cell`, over a `**Cell` it is the `*Cell`. A
                // pointer to a container never reaches this arm: its element is the
                // container's (the generic arms above answered). The typed-IL step-2 rule
                // (impl_specs/typed-il.md): the element's type comes from the pointee, so
                // a place over it (`ps[i].v = ...`) is typed all the way down, and the
                // emitter spells the member access through the address (`->`, not `.`).
                if (xmlKind(baseType) == AstNodeCategory.TypePointer && !xmlIsEmpty(pointee)) {
                    return semReRole(*pointee, AstNodeKind.Type)
                }
                return xmlEmptyNode()
            }
            val typeArgs: List<AstXmlNode> = xmlChildren(base, AstNodeKind.TypeArg)
            if (typeArgs.size() == 0) {
                return xmlEmptyNode()
            }
            val baseName: Str = xmlAttr(base, AstNodeAttributeKind.Name)
            if (baseName == "SmallVector" && typeArgs.size() == 2) {
                return semReRole(typeArgs[1], AstNodeKind.Type) // <N, T>
            }
            if (baseName == "Dictionary" && typeArgs.size() == 2) {
                return semReRole(typeArgs[1], AstNodeKind.Type)
            }
            return semReRole(typeArgs[0], AstNodeKind.Type)
        }

        AstNodeCategory.ExprRef -> {
            // `&x` boxes a copy for the call (`std::make_shared<T>(x)`), so the C++
            // type is a counted reference to whatever `x` is.
            return this.handle(AstNodeCategory.TypeReference, this.infer(xmlChildPtr(e, AstNodeKind.Operand)))
        }

        AstNodeCategory.ExprDeref -> {
            // `*x` is the *address* of what `x` denotes: a value's own storage (`&x`), a
            // counted reference's pointee (`x.get()`), or a pointer (read through).
            val operand: AstXmlNode = this.infer(xmlChildPtr(e, AstNodeKind.Operand))
            if (xmlIsEmpty(operand)) {
                return xmlEmptyNode()
            }
            val operandKind: AstNodeCategory = xmlKind(operand)
            if (operandKind == AstNodeCategory.TypePointer) {
                return semReRole(xmlChild(operand, AstNodeKind.Inner), AstNodeKind.Type)
            }
            if (operandKind == AstNodeCategory.TypeReference) {
                return this.handle(AstNodeCategory.TypePointer, xmlChildPtr(operand, AstNodeKind.Inner))
            }
            return this.handle(AstNodeCategory.TypePointer, operand)
        }

        AstNodeCategory.ExprCopy -> {
            // `copy(x)` is the *value*: a plain read, or the pointee of a handle (`*(x)`).
            val operand: AstXmlNode = this.infer(xmlChildPtr(e, AstNodeKind.Operand))
            val value: AstXmlNode = semPointee(operand)
            if (xmlIsEmpty(value)) {
                return xmlEmptyNode()
            }
            return semReRole(value, AstNodeKind.Type)
        }

        AstNodeCategory.ExprUnary -> {
            return this.infer(xmlChildPtr(e, AstNodeKind.Operand))
        }

        AstNodeCategory.ExprBinary -> {
            val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
            if (op == "==" || op == "!=" || op == "<" || op == ">" || op == "<=" || op == ">="
                || op == "&&" || op == "||"
            ) {
                return semNamedType("Bool")
            }
            // A declared operator answers the expression's type (`a + b` is `a.plus(b)`,
            // specs/functions.md); the built-in rule below answers the operands. Each
            // operand's type is inferred once, here: asked for again by each rule below,
            // a left-nested chain cost three times its tail per `+` - the emitter's reach
            // walk, which asks at every node, took 72 s over nine pieces
            // (`stress/concat-pieces`).
            val lhsType: AstXmlNode = this.infer(xmlChildPtr(e, AstNodeKind.Lhs))
            val rhsType: AstXmlNode = this.infer(xmlChildPtr(e, AstNodeKind.Rhs))
            val operatorName: Str = semBinaryOperatorName(op)
            if (operatorName != "") {
                val operatorType: AstXmlNode = this.operatorBinaryReturn(
                    operatorName, lhsType, rhsType
                )
                if (!xmlIsEmpty(operatorType)) {
                    return operatorType
                }
            }
            // Two numeric scalars answer the *wider* one (`Int - Int64` is an `Int64`, the
            // way the C++ the emitter writes computes it): the left operand alone made
            // `0 - big` a 32-bit expression whose value wrapped on assignment. Anything
            // else answers the left operand as a *value* - a handle operand is read
            // through to its pointee, and returning the handle itself would make the
            // emitter declare every slot for `a + b` as one.
            val wider: AstXmlNode = semWiderNumeric(lhsType, rhsType)
            if (!xmlIsEmpty(wider)) {
                return wider
            }
            return semPointee(lhsType)
        }
    }
    // A lambda's type comes from the callable type it is used against (the emitter's
    // business, which may infer its parameters from there).
    return xmlEmptyNode()
}
