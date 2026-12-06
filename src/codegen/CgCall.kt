// CgCall.kt
//
// The call forms and the inner expression spelling: `exprInner` and `call`. Extension
// methods on `Emitter` (Codegen.kt).

package codegen

import compiler

import sema
import common
import linear
import optimizations
import profiling
import resources


fun Emitter.exprInner(e: *AstXmlNode, expected: *AstXmlNode): Str {
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprIntLit, AstNodeCategory.ExprFloatLit, AstNodeCategory.ExprCharLit -> {
            return xmlAttr(e, AstNodeAttributeKind.Text)
        }

        AstNodeCategory.ExprStrLit -> {
            // A table entry is a `const Str` glvalue: a comparison or a `const Str&`
            // parameter binds it without building anything; an owned position copies it.
            return this.literals.spelling(xmlAttr(e, AstNodeAttributeKind.Text))
        }

        AstNodeCategory.ExprBoolLit -> {
            return xmlAttr(e, AstNodeAttributeKind.Value)
        }

        AstNodeCategory.ExprNullLit -> {
            return this.nullTo(expected)
        }

        AstNodeCategory.ExprName -> {
            val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            if (name == "this") {
                // A value receiver is a raw pointer (`T* self`) in the emitted code, so
                // reading it reads through the pointer; a handle receiver is its handle.
                // Inside a closure class the receiver is C++'s `this`.
                if (this.inClosureMethod) {
                    if (this.selfKind == NameKind.Value) {
                        return "(*this)"
                    }
                    return "this"
                }
                if (this.selfKind == NameKind.Value) {
                    return "(*self)"
                }
                return "self"
            }
            if (this.localTypes.has(name)) {
                return name
            }
            // Not a local: a static carries its package's prefix, a top-level function used
            // as a value carries its function's, and a known prelude native resolves to its
            // symbol.
            val entry: *CgStatic = this.staticsByName.getPtr(name)
            if (entry != null) {
                return this.qualify(entry.packageName, name)
            }
            val pkg: Str = this.functionPackage(name)
            if (pkg != "") {
                return this.qualify(pkg, name)
            }
            val nativeOpt: Opt<Str> = this.nativeSymbols.get(name)
            if (nativeOpt.hasValue()) {
                return nativeOpt.value()
            }
            return name
        }

        AstNodeCategory.ExprGenericName -> {
            val xmlAttrText: Str = xmlAttr(e, AstNodeAttributeKind.Name)
            this.fail(
                e,
                `unsupported: generic-qualified expression '@xmlAttrText<...>'`
            )
            return "/*unsupported*/"
        }

        AstNodeCategory.ExprMember -> {
            val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
            if (xmlKind(lhs) == AstNodeCategory.ExprName && this.enumNames.has(
                    copy(
                        xmlAttr(
                            lhs,
                            AstNodeAttributeKind.Name
                        )
                    )
                )
            ) {
                val enumName: Str = xmlAttr(lhs, AstNodeAttributeKind.Name)
                val qualifyText: Str = this.qualify(this.typePackage(enumName), enumName)
                val xmlAttrText2: Str = xmlAttr(e, AstNodeAttributeKind.Name)
                return `@qualifyText::@xmlAttrText2`
            }
            return this.memberAccess(lhs, xmlAttr(e, AstNodeAttributeKind.Name))
        }

        AstNodeCategory.ExprCall -> {
            return this.call(e, expected)
        }

        AstNodeCategory.ExprIndex -> {
            val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Receiver)
            val indexNode: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Index)
            // A span index reads through its pointer directly (`span.ptr[i]`): the operator
            // get is a generic template whose declaration can trail the use in the
            // amalgamation, and a `get(...)` result types as the template T - which the
            // member resolution downstream of the read cannot see through (the span hoist).
            val spanType: AstXmlNode = this.inferType(lhs)
            if (xmlKind(spanType) == AstNodeCategory.TypeGeneric
                && xmlAttr(spanType, AstNodeAttributeKind.Name) == "Span"
            ) {
                val ptrText: Str = this.expr(lhs, 12, xmlEmptyNode()) + ".ptr"
                val idxText: Str = this.expr(indexNode, 0, xmlEmptyNode())
                return `(@ptrText[@idxText])`
            }
            // The index syntax on a type that declares `operator get` (specs/functions.md)
            // is that call: `x[i]` is `get(x, i)`, with the receiver the method convention
            // takes. The built-in shapes below apply when the type declares none.
            val getAt: Int = this.indexOperator(e, "get", lhs, 1)
            if (getAt >= 0) {
                return this.operatorIndexGetText(getAt, lhs, indexNode)
            }
            val baseExpr: Str = this.expr(lhs, 12, xmlEmptyNode())
            val baseType: AstXmlNode = this.inferType(lhs)
            var deref: Bool = false
            if (!xmlIsEmpty(baseType)) {
                if (this.isHandleType(baseType) && xmlKind(baseType) != AstNodeCategory.TypePointer) {
                    deref = true
                } else if (xmlKind(baseType) == AstNodeCategory.TypePointer) {
                    deref = this.isIndexableContainer(xmlChildPtr(baseType, AstNodeKind.Inner))
                }
            }
            if (deref) {
                val exprText: Str = this.expr(xmlChildPtr(e, AstNodeKind.Index), 0, xmlEmptyNode())
                return `(*@baseExpr)[@exprText]`
            }
            val exprText2: Str = this.expr(xmlChildPtr(e, AstNodeKind.Index), 0, xmlEmptyNode())
            return `@baseExpr[@exprText2]`
        }

        AstNodeCategory.ExprUnary -> {
            return xmlAttr(e, AstNodeAttributeKind.Op) + this.expr(
                xmlChildPtr(e, AstNodeKind.Operand),
                7,
                xmlEmptyNode()
            )
        }

        AstNodeCategory.ExprBinary -> {
            val lhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Lhs)
            val rhs: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Rhs)
            val op: Str = xmlAttr(e, AstNodeAttributeKind.Op)
            if (xmlKind(lhs) == AstNodeCategory.ExprNullLit || xmlKind(rhs) == AstNodeCategory.ExprNullLit) {
                var other: AstXmlNode = lhs
                if (xmlKind(lhs) == AstNodeCategory.ExprNullLit) {
                    other = rhs
                }
                val otherType: AstXmlNode = this.pointee(this.inferType(other))
                val optDecl: *AstXmlNode = this.types.getPtr("Opt")
                if (!xmlIsEmpty(otherType) && xmlKind(otherType) == AstNodeCategory.TypeGeneric
                    && xmlAttr(otherType, AstNodeAttributeKind.Name) == "Opt"
                ) {
                    if (optDecl != null
                        && xmlAttr(*optDecl, AstNodeAttributeKind.IsUnionClass) == "true"
                    ) {
                        // `Opt` is a `union class` now (src/rtl/optres.kt): the emptiness test
                        // is the tag test, spelled through the generated `isOfType`.
                        val optExpr: Str = this.expr(other, 12, xmlEmptyNode())
                        val hasValue: Str = `isOfType(simse_addressOf(@(optExpr)), SmOptTypes::Value)`
                        if (op == "==") {
                            return `(!@hasValue)`
                        }
                        if (op == "!=") {
                            return `(@hasValue)`
                        }
                        this.fail(e, `unsupported: Opt-vs-null comparison '@op'`)
                        return "/*unsupported*/"
                    }
                    // The built-in `Opt` (before the port): the C++ member has the test.
                    val hasValue: Str = this.expr(other, 12, xmlEmptyNode()) + ".hasValue()"
                    if (op == "==") {
                        return `(!@hasValue)`
                    }
                    if (op == "!=") {
                        return `(@hasValue)`
                    }
                    this.fail(e, `unsupported: Opt-vs-null comparison '@op'`)
                    return "/*unsupported*/"
                }
            }
            // A binary syntax a type declares an operator for (`a < b` is `compareTo`,
            // `a == b` `equals`, `a + b` `plus`; specs/functions.md): the declaration's
            // call replaces the built-in C++ spelling. `null` keeps its own tests.
            val binaryName: Str = semBinaryOperatorName(op)
            if (binaryName != "" && xmlKind(lhs) != AstNodeCategory.ExprNullLit
                && xmlKind(rhs) != AstNodeCategory.ExprNullLit
            ) {
                val binaryAt: Int = this.binaryOperator(e, binaryName, lhs)
                if (binaryAt >= 0) {
                    return this.operatorBinaryText(binaryAt, op, lhs, rhs)
                }
            }
            val p: Int = cgPrecedence(e)
            var lhsExpected: AstXmlNode = xmlEmptyNode()
            if (xmlKind(lhs) == AstNodeCategory.ExprNullLit) {
                lhsExpected = this.inferType(rhs)
            }
            var rhsExpected: AstXmlNode = xmlEmptyNode()
            if (xmlKind(rhs) == AstNodeCategory.ExprNullLit) {
                rhsExpected = this.inferType(lhs)
            }
            val exprText3: Str = this.expr(lhs, p, lhsExpected)
            val exprText4: Str = this.expr(rhs, p + 1, rhsExpected)
            return `@exprText3 @op @exprText4`
        }

        AstNodeCategory.ExprLambda -> {
            // A lambda is a closure class, built by the instruction list; reaching here
            // means the lowering did not turn it into one (impl_specs/linear-il.md).
            this.fail(e, "unsupported: a lambda outside a closure construction")
            return "/*unsupported*/"
        }

        AstNodeCategory.ExprRef -> {
            val operandNode: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Operand)
            if (xmlKind(operandNode) == AstNodeCategory.ExprCall) {
                val callee: *AstXmlNode = xmlChildPtr(operandNode, AstNodeKind.Callee)
                if (xmlKind(callee) == AstNodeCategory.ExprGenericName && xmlAttr(
                        callee,
                        AstNodeAttributeKind.Name
                    ) == "List"
                    && xmlCount(operandNode, AstNodeKind.Arg) == 0
                ) {
                    val typeArgsStringText: Str = this.typeArgsString("List", xmlChildren(callee, AstNodeKind.TypeArg))
                    return `makeList<@typeArgsStringText>()`
                }
            }
            // `&Derived` where a `&Base` is wanted: the box holds a *copy of the prefix*.
            // A box's type is its own, so the derived object cannot be shared under it; the
            // handle is a snapshot (`cgSubtypeText` docs the table).
            if (!xmlIsEmpty(expected) && this.typeBases.size() > 0
                && xmlKind(expected) == AstNodeCategory.TypeReference
            ) {
                val expectedPointee: AstXmlNode = xmlChild(expected, AstNodeKind.Inner)
                val expectedName: Str = semClassTypeName(*this.types, expectedPointee)
                val operandType: AstXmlNode = this.inferType(operandNode)
                val haveName: Str = semClassTypeName(*this.types, operandType)
                if (expectedName != "" && haveName != ""
                    && semDerivesFromName(*this.types, haveName, expectedName)
                ) {
                    val slice: Str = this.cgSliceText(operandNode, expectedPointee, expectedName)
                    if (slice != "") {
                        val boxedType: Str = this.type(expectedPointee)
                        return `makeRef<@boxedType>(@slice)`
                    }
                }
            }
            val operand: Str = this.expr(operandNode, 0, xmlEmptyNode())
            return `makeRef<std::remove_cvref_t<decltype((@operand))>>(@operand)`
        }

        AstNodeCategory.ExprDeref -> {
            val operandNode: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Operand)
            val operand: Str = this.expr(operandNode, 7, xmlEmptyNode())
            val operandType: AstXmlNode = this.inferType(operandNode)
            var nameKind: NameKind = NameKind.Value
            if (!xmlIsEmpty(operandType)) {
                nameKind = this.kindOf(operandType)
            } else {
                nameKind = this.operandKind(operandNode)
            }
            if (nameKind == NameKind.Shared) {
                return `(@operand).get()`
            }
            if (nameKind == NameKind.Value) {
                // `*value` is the address of the value, no copy (specs/memory-model.md): a
                // plain name is an lvalue (`&name`), anything else may be a temporary
                // (`simse_addressOf`).
                if (this.selfKind == NameKind.Value && xmlKind(operandNode) == AstNodeCategory.ExprName
                    && xmlAttr(operandNode, AstNodeAttributeKind.Name) == "this"
                ) {
                    // The receiver's address is the receiver: `*this` is `self`.
                    return this.selfPointer()
                }
                if (xmlKind(operandNode) == AstNodeCategory.ExprName) {
                    return "&" + operand
                }
                return `simse_addressOf(@operand)`
            }
            return "*" + operand
        }

        AstNodeCategory.ExprCopy -> {
            val operandNode: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Operand)
            val operand: Str = this.expr(operandNode, 0, xmlEmptyNode())
            val operandType: AstXmlNode = this.inferType(operandNode)
            var nameKind: NameKind = NameKind.Value
            if (!xmlIsEmpty(operandType)) {
                nameKind = this.kindOf(operandType)
            } else {
                nameKind = this.operandKind(operandNode)
            }
            if (nameKind == NameKind.Shared || nameKind == NameKind.Pointer) {
                return `*(@operand)`
            }
            return `(@operand)`
        }
    }
    return "/*unsupported*/"
}

fun Emitter.call(e: *AstXmlNode, expected: *AstXmlNode): Str {
    val callee: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Callee)
    val calleeKind: AstNodeCategory = xmlKind(callee)
    val argNodes: List<AstXmlNode> = xmlChildren(e, AstNodeKind.Arg)

    when (calleeKind) {
        AstNodeCategory.ExprGenericName -> {
            var args: List<Str> = List<Str>()
            for (*argNode in argNodes) {
                args.append(this.expr(argNode, 0, xmlEmptyNode()))
            }
            val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            var calleeName: Str = this.qualify(this.functionPackage(name), name)
            val nativeOpt: Opt<Str> = this.nativeSymbols.get(name)
            val hasPlainFunction: Bool = this.plainFunctionNames.has(name)
            if (!hasPlainFunction && nativeOpt.hasValue()) {
                calleeName = nativeOpt.value()
            }
            if (this.dataClassNames.has(name)) {
                if (this.unionConstructionUnsupported(name, e)) {
                    return "/*unsupported*/"
                }
                // A construction is the aggregate's brace form, with the type arguments
                // spelled (`ns1_Box<Int>{1}`); CTAD covers the bare-name arm below.
                val qualifyText2: Str = this.qualify(this.typePackage(name), name)
                val typeArgsStringText2: Str = this.typeArgsString(name, xmlChildren(callee, AstNodeKind.TypeArg))
                val cgJoinText: Str = cgJoin(args, ", ")
                return `@qualifyText2<@typeArgsStringText2>{@cgJoinText}`
            }
            if (!hasPlainFunction && nativeOpt.hasValue()
                && ilIsListLiteralSymbol(nativeOpt.value())
            ) {
                val literalText2: Str = this.listLiteralText(expected, callee, argNodes)
                if (literalText2 != "") {
                    return literalText2
                }
            }
            val typeArgsStringText3: Str = this.typeArgsString(name, xmlChildren(callee, AstNodeKind.TypeArg))
            val cgJoinText2: Str = cgJoin(args, ", ")
            return `@calleeName<@typeArgsStringText3>(@cgJoinText2)`
        }

        AstNodeCategory.ExprName -> {
            val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            // The IL resolution's own package, when the lowering carried one: a name
            // several packages declare is two C++ functions, and first-collected is
            // not always the call's (`xmlSkipMisc` over a cursor and over a parser).
            var callPackage: Str = ""
            var pi: Int = 0
            while (pi < e.attributes.size()) {
                if (e.attributes[pi].name == AstNodeAttributeKind.Package) {
                    callPackage = e.attributes[pi].value
                }
                pi++
            }
            if (name == "println" || name == "print") {
                var arg: Str = ""
                if (argNodes.size() > 0) {
                    // The printer takes the value by `const T&`, so a handle is read
                    // through - `print(x)` on a `&Str`/`*Str` prints the pointee. The
                    // promotion pass relies on the same reading (`PromoteRefs.kt`).
                    var expected: AstXmlNode = xmlEmptyNode()
                    val have: AstXmlNode = this.inferType(argNodes[0])
                    val haveKind: AstNodeCategory = xmlKind(have)
                    if (haveKind == AstNodeCategory.TypeReference
                        || haveKind == AstNodeCategory.TypePointer
                    ) {
                        expected = xmlChild(have, AstNodeKind.Inner)
                    }
                    arg = this.expr(argNodes[0], 0, expected)
                }
                // C stdio, not `std::cout` (the `print` resource): one `fwrite` per value.
                if (name == "println") {
                    return `simse_println((@arg), stdout)`
                }
                return `simse_print((@arg), stdout)`
            }
            // A call through a callable *value* (a parameter, a local of function type):
            // the value's own signature is the conversion truth, never a same-named
            // declaration's - a callable parameter named `step` must not resolve
            // `Range.step` and take its argument's address as that declaration's
            // receiver. The name is a local here, so no package can own it either. A
            // local typed through a `typealias` (`val step: Step` with
            // `typealias Step = (Int) -> Int`) answers the alias's target - the kind
            // test sees through it.
            val valueSig: AstXmlNode = semResolveTypeAlias(this.inferType(callee), *this.types)
            if (xmlKind(valueSig) == AstNodeCategory.TypeFunction) {
                var valueArgs: List<Str> = List<Str>()
                val sigParams: List<AstXmlNode> = xmlChildren(valueSig, AstNodeKind.ParamType)
                for ((*arg, i) in argNodes) {
                    var expected: AstXmlNode = xmlEmptyNode()
                    if (i < sigParams.size()) {
                        expected = sigParams[i]
                    }
                    valueArgs.append(this.expr(arg, 0, expected))
                }
                val valueArgsText: Str = cgJoin(valueArgs, ", ")
                return `@name(@valueArgsText)`
            }
            val target: AstXmlNode = this.findFunction(name, argNodes.size())
            var args: List<Str> = List<Str>()
            val targetParams: List<AstXmlNode> = xmlChildren(target, AstNodeKind.Param)
            val targetReceiver: *AstXmlNode = xmlChildPtr(target, AstNodeKind.Receiver)
            for ((*arg, i) in argNodes) {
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
                    args.append(this.receiverArg(targetReceiver, argNodes[0]))
                } else {
                    var argText: Str = this.expr(arg, 0, expectedArg)
                    // A string literal is a `Str`: where the parameter is one of the callee's
                    // bare type parameters, C++ deduces `StrView` from the pool entry and
                    // instantiates the call at the wrong type. Materialise the value so
                    // deduction sees `Str` (`stress/generic-callable`).
                    if (xmlKind(arg) == AstNodeCategory.ExprStrLit
                        && semIsBareTypeParam(target, expectedArg)
                    ) {
                        argText = `Str(@argText)`
                    }
                    // A string literal where the parameter was *borrowed* (`Str*`, the
                    // auto-borrow rewrite): the pool entry is a `Span<Char>`, and the owned
                    // `Str` the pointer needs is materialized here, its address taken - the
                    // temporary lives to the end of the call, which is the whole of the
                    // borrow's promise.
                    if (xmlKind(arg) == AstNodeCategory.ExprStrLit
                        && !xmlIsEmpty(expectedArg)
                        && xmlKind(expectedArg) == AstNodeCategory.TypePointer
                    ) {
                        argText = `simse_addressOf(Str(@argText))`
                    }
                    args.append(argText)
                }
            }
            val nativeOpt: Opt<Str> = this.nativeSymbols.get(name)
            val hasPlainFunction: Bool = this.plainFunctionNames.has(name)
            var resolvedPackage: Str = this.functionPackage(name)
            if (callPackage != "") {
                resolvedPackage = callPackage
            }
            var calleeName: Str = this.qualify(resolvedPackage, name)
            if (!hasPlainFunction && nativeOpt.hasValue()) {
                calleeName = nativeOpt.value()
            }
            if (this.dataClassNames.has(name)) {
                if (this.unionConstructionUnsupported(name, e)) {
                    return "/*unsupported*/"
                }
                // A construction without type arguments: the brace form, with C++20
                // aggregate CTAD deducing them.
                val qualifyText3: Str = this.qualify(this.typePackage(name), name)
                val cgJoinText3: Str = cgJoin(args, ", ")
                return `@qualifyText3{@cgJoinText3}`
            }
            val cgJoinText4: Str = cgJoin(args, ", ")
            if (!hasPlainFunction && nativeOpt.hasValue()
                && ilIsListLiteralSymbol(nativeOpt.value())
            ) {
                val literalText: Str = this.listLiteralText(expected, callee, argNodes)
                if (literalText != "") {
                    return literalText
                }
            }
            return `@calleeName(@cgJoinText4)`
        }

        AstNodeCategory.ExprMember -> {
            var args: List<Str> = List<Str>()
            for (*argNode in argNodes) {
                args.append(this.expr(argNode, 0, xmlEmptyNode()))
            }
            var calleeText: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            val receiverExpr: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
            // A member of the ported `Opt`/`Res` is declared under a collision-safe name
            // (src/rtl/optres.kt); the checker renames the calls its statement walk checks,
            // and this maps the rest - a call inside the desugared `return (...)` block,
            // which the walk does not visit - so every emitted call reaches the declared
            // function and no bare `value` ever lands in C++.
            calleeText = this.resOptMemberName(receiverExpr, calleeText)

            // `getAs` is not a call: the extractor turns `h.getAs<T>()` into the IL's `Cast`
            // (`IlExtractor.call`), whose target is the destination's type - the IL names a
            // callee and never spells a signature, so the type argument cannot reach here.

            // What the call is when no declaration answers it: the record's answer for a
            // call built from the IL (`IlCallRecord`), and for one spelled from syntax - a
            // static initializer, which has no IL - the same rule (`ilCallSurface`), asked
            // here with the emitter's tables.
            val surface: IlCallSurface = this.callSurface(e, receiverExpr, calleeText)
            // `x.iterValues()` on a machine *is* `x` - the wrap a `for` puts around what it
            // iterates; `..T` is not spellable, so the identity is the backend's
            // (impl_specs/for.md).
            if (surface == IlCallSurface.MachineIdentity) {
                return this.expr(receiverExpr, 0, xmlEmptyNode())
            }
            // Enum conversions: `x.toInt()` and `Enum.fromInt(v)`. The receiver is the enum's
            // *value*: the extraction reads one as that (`receiverIsValue`), where a declared
            // member function's arrives as its address.
            if (surface == IlCallSurface.EnumToInt) {
                val exprText5: Str = this.expr(receiverExpr, 12, xmlEmptyNode())
                // Through a pointer to the enum (`p.toInt()`, `p: *Color`): the receiver is
                // the pointer, and the value is what it points at - a pointer does not cast
                // to `Int` (C2440).
                if (xmlKind(this.inferType(receiverExpr)) == AstNodeCategory.TypePointer) {
                    return `static_cast<Int>(*(@exprText5))`
                }
                return `static_cast<Int>(@exprText5)`
            }
            if (surface == IlCallSurface.EnumFromInt) {
                val enumName: Str = xmlAttr(receiverExpr, AstNodeAttributeKind.Name)
                val qualifyText7: Str = this.qualify(this.typePackage(enumName), `simse_@(enumName)_fromInt`)
                val cgJoinText9: Str = cgJoin(args, ", ")
                return `@qualifyText7(@cgJoinText9)`
            }

            // The `Resources` API (`src/rtl/resources.kt`, specs/resources.md): a call
            // on a *type name*, like `Enum.fromInt` above; the declaration's symbol is what
            // the call reaches.
            if (xmlKind(receiverExpr) == AstNodeCategory.ExprName) {
                val staticSymbol: Str = this.staticCallSymbol(
                    xmlAttr(receiverExpr, AstNodeAttributeKind.Name), calleeText
                )
                if (staticSymbol != "") {
                    val cgJoinText5: Str = cgJoin(args, ", ")
                    return `@staticSymbol(@cgJoinText5)`
                }
            }
            if (xmlKind(receiverExpr) == AstNodeCategory.ExprGenericName) {
                val genericName: Str = xmlAttr(receiverExpr, AstNodeAttributeKind.Name)
                // A static constructor spelling (`Opt<Int>.some(x)`, `Res<Str>.err(m)`) the
                // checker's `return (...)` block hid from `expandResOptCtor`: build through
                // the prelude's arm builders, exactly as the rewritten call would
                // (src/rtl/optres.kt).
                if (surface == IlCallSurface.ArmBuilder) {
                    val factory: Str = semArmBuilder(genericName, calleeText)
                    this.referencedNames.insert(factory, true)
                    val factoryArgs: Str = this.typeArgsString(
                        genericName, xmlChildren(receiverExpr, AstNodeKind.TypeArg)
                    )
                    val cgJoinFactory: Str = cgJoin(args, ", ")
                    return `@factory<@factoryArgs>(@cgJoinFactory)`
                }
                val qualifyText4: Str = this.qualify(this.typePackage(genericName), genericName)
                val typeArgsStringText4: Str =
                    this.typeArgsString(genericName, xmlChildren(receiverExpr, AstNodeKind.TypeArg))
                val cgJoinText6: Str = cgJoin(args, ", ")
                return `@qualifyText4<@typeArgsStringText4>::@calleeText(@cgJoinText6)`
            }

            // The declared receiver function this call spells, decided once: the record's
            // for a call built from the IL (`IlMethod.declAt`), the lookup for one spelled
            // from syntax. A machine's step and a native's member name none.
            val declared: Int = this.memberDeclaration(e, receiverExpr, calleeText, args.size())

            val receiverType: AstXmlNode = this.inferType(receiverExpr)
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
                // (a `Ref<T>` box would allocate on every call).
                // The machine's generated surface (`impl_specs/yield.md`): `advance` -
                // the step, an *extension* on the machine's class spelled `advance(&m)` -
                // and `tryAdvance`, the one-method contract, spelled
                // `tryAdvance(&m, &slot)` - the receiver's address, then the caller's out
                // slot's. No declaration is collected for either (the wrapper is
                // generated beside the machine's C++ class), which is what keys this arm:
                // a machine receiver whose callee resolves to nothing is the generated
                // surface; a declared machine-receiver extension (`select`, `where`)
                // resolves below and spells its own way. An `Out` argument arrives as the
                // place itself (`IlMethod.places`, wrapped in the reference node), so the
                // `&` spells the raw address the wrapper writes through - a `Ref<T>` box
                // would allocate on every call.
                if (xmlKind(receiver) == AstNodeCategory.TypeYield && declared < 0) {
                    // The generated surface, by the stamp (`ilCallSurface`: `advance` is the
                    // step, `tryAdvance` the one-method contract) - and nothing else is. A
                    // member call on a machine that resolves to nothing and is none of those
                    // used to be spelled as the surface whatever its name, for C++ to refuse.
                    if (surface != IlCallSurface.MachineStep) {
                        var machineText: Str = ""
                        val elementDiag: *AstXmlNode = xmlChildPtr(*receiver, AstNodeKind.Inner)
                        if (!xmlIsEmpty(elementDiag)) {
                            val elementTextDiag: Str = this.type(elementDiag)
                            machineText = " that yields `" + elementTextDiag + "`"
                        }
                        this.fail(
                            e,
                            `unsupported: no member '@calleeText' on a machine@machineText (a machine's own members are 'advance' and 'tryAdvance'; the linq methods take one that yields through a pointer, '..*T')`
                        )
                        return ""
                    }
                    var recvText: Str = ""
                    if (xmlKind(receiverExpr) == AstNodeCategory.ExprDeref) {
                        val operand: *AstXmlNode = xmlChildPtr(receiverExpr, AstNodeKind.Operand)
                        if (xmlKind(operand) == AstNodeCategory.ExprName
                            && xmlAttr(operand, AstNodeAttributeKind.Name) == "this"
                            && this.selfKind == NameKind.Value
                        ) {
                            recvText = this.selfPointer()
                        } else if (xmlKind(this.inferType(operand)) == AstNodeCategory.TypePointer) {
                            val ptrText: Str = this.expr(operand, 12, xmlEmptyNode())
                            recvText = ptrText
                        }
                    }
                    if (recvText == "" && xmlKind(receiverExpr) == AstNodeCategory.ExprName
                        && xmlAttr(receiverExpr, AstNodeAttributeKind.Name) == "this"
                        && this.selfKind == NameKind.Value
                    ) {
                        recvText = this.selfPointer()
                    }
                    if (recvText == "") {
                        val machineText: Str = this.expr(receiverExpr, 12, xmlEmptyNode())
                        recvText = "&" + machineText
                    }
                    if (args.size() == 0) {
                        // The step: `advance(&m)`.
                        return `advance(@recvText)`
                    }
                    // The one-method contract: `tryAdvance(&m, &slot)` - the out slot's
                    // address, whether the place is a frame name, a machine field read
                    // that folded to `self->x`, or the wrapper's own spelling of `&x`.
                    var slotArgs: List<Str> = List<Str>()
                    for (*argNode in argNodes) {
                        if (xmlKind(argNode) == AstNodeCategory.ExprRef) {
                            val slotOperand: *AstXmlNode = xmlChildPtr(argNode, AstNodeKind.Operand)
                            val slotText: Str = this.expr(slotOperand, 0, xmlEmptyNode())
                            slotArgs.append("&" + slotText)
                        } else {
                            val slotText2: Str = this.expr(argNode, 0, xmlEmptyNode())
                            slotArgs.append("&" + slotText2)
                        }
                    }
                    val argsText: Str = cgJoin(slotArgs, ", ")
                    return `tryAdvance(@recvText, @argsText)`
                }
                val fnIndex: Int = declared
                if (fnIndex >= 0) {
                    val fn: *CgFn = *this.functions[fnIndex]
                    val fixedArgs: List<Str> = this.cgLiteralBorrowFix(
                        fn, argNodes, this.cgMethodStrArgs(fn, argNodes, args)
                    )
                    val all: Str = cgReceiverArgs(this.receiverArg(fn.receiver, receiverExpr), fixedArgs)
                    val qualifyText5: Str = this.qualify(fn.packageName, fn.name)
                    // A machine-receiver callee's explicit template arguments, attached by
                    // `ilCallNode`: C++ cannot deduce them through a machine.
                    val explicitArgs: List<AstXmlNode> = xmlChildren(callee, AstNodeKind.TypeArg)
                    if (explicitArgs.size() > 0) {
                        val explicitText: Str = this.typeArgsString(fn.name, explicitArgs)
                        return `@qualifyText5<@explicitText>(@all)`
                    }
                    return `@qualifyText5(@all)`
                }
                val extIndex: Int = this.nativeExtension(e, receiverExpr, calleeText, args.size())
                if (extIndex >= 0) {
                    val extensions: *List<CgNativeExt> = this.nativeExtensions.getPtr(calleeText)
                    val ext: *CgNativeExt = *extensions[extIndex]
                    // Record the reach: a native extension call is a symbol use, so the
                    // section that defines it must be emitted - a setter the lowering
                    // synthesizes has no call in the AST for `collectNames` to see.
                    this.referencedNames.insert(ext.symbol, true)
                    val all: Str = cgReceiverArgs(this.nativeReceiverArg(ext.receiver, receiverExpr), args)
                    val extSymbolText: Str = ext.symbol
                    return `@extSymbolText(@all)`
                }
                // A member call on a constrained type parameter is a protocol call: the
                // receiver's type is only known at instantiation, so the call names the
                // protocol's dispatch overload set (`CgProtocol.kt`) and C++ picks the
                // implementation. A parameter no protocol covers is the diagnostic below
                // instead of a C++ error about a missing member.
                val protocolText: Str = this.protocolCall(receiverExpr, calleeText, args)
                if (protocolText != "") {
                    return protocolText
                }
                val bareParam: Str = this.bareTypeParamReceiver(receiverExpr)
                if (bareParam != "") {
                    if (this.activeConstraints.has(bareParam)) {
                        this.fail(
                            e,
                            `unsupported: no protocol of '@bareParam' declares '@calleeText'; add it to a protocol in the 'when' clause`
                        )
                    } else {
                        this.fail(
                            e,
                            `unsupported: '@calleeText' on type parameter '@bareParam' needs a protocol: 'fun f<@bareParam>(...) when @bareParam: P'`
                        )
                    }
                    return "/*unsupported*/"
                }
                val memberAccessText: Str = this.memberAccess(receiverExpr, calleeText)
                val cgJoinText7: Str = cgJoin(args, ", ")
                return `@memberAccessText(@cgJoinText7)`
            }

            if (this.receiverFnNames.has(calleeText)) {
                val byName: Int = this.findReceiverFnByName(calleeText)
                var receiver: Str = ""
                if (byName >= 0) {
                    val caller: *CgFn = *this.functions[byName]
                    receiver = this.receiverArg(caller.receiver, receiverExpr)
                } else {
                    receiver = this.expr(receiverExpr, 12, xmlEmptyNode())
                }
                val all: Str = cgReceiverArgs(receiver, args)
                val qualifyText6: Str = this.qualify(this.functionPackage(calleeText), calleeText)
                return `@qualifyText6(@all)`
            }
            val extensions: *List<CgNativeExt> = this.nativeExtensions.getPtr(calleeText)
            if (extensions != null) {
                if (extensions.size() > 0) {
                    this.referencedNames.insert(extensions[0].symbol, true)
                    val all: Str = cgReceiverArgs(this.expr(receiverExpr, 12, xmlEmptyNode()), args)
                    val symbolText: Str = extensions[0].symbol
                    return `@symbolText(@all)`
                }
            }
            val memberAccessText2: Str = this.memberAccess(receiverExpr, calleeText)
            val cgJoinText8: Str = cgJoin(args, ", ")
            return `@memberAccessText2(@cgJoinText8)`
        }
    }
    this.fail(e, "unsupported: call target")
    return "/*unsupported*/"
}

// The literal fix for a *borrowed* parameter (`Str*`, the auto-borrow rewrite's spelling):
// a string literal spells as the pool's `Span<Char>` entry, which binds to a `Str` value or
// a `const Str&` through the conversion constructor but not to the pointer - so the owned
// `Str` is materialized at the call and its address taken. The temporary lives to the end of
// the call, which is the whole of the borrow's promise.
fun Emitter.cgLiteralBorrowFix(
    fn: *CgFn, argNodes: *List<AstXmlNode>, args: *List<Str>
): List<Str> {
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    val offset: Int = semReceiverParams(fn.decl)
    var fixed: List<Str> = List<Str>()
    var i: Int = 0
    while (i < args.size()) {
        var text: Str = args[i]
        if (i < argNodes.size() && xmlKind(argNodes[i]) == AstNodeCategory.ExprStrLit
            && i + offset < params.size()
        ) {
            val paramType: *AstXmlNode = xmlChildPtr(params[i + offset], AstNodeKind.Type)
            if (!xmlIsEmpty(paramType) && xmlKind(paramType) == AstNodeCategory.TypePointer) {
                text = `simse_addressOf(Str(@text))`
            }
        }
        fixed.append(text)
        i++
    }
    return fixed
}

// A method call's arguments with the literal fix a plain call already gets: where a generic
// method's parameter is one of the method's own type parameters (the class's included) and
// the argument is a string literal, the value is materialized (`Str("...")`). Without it,
// C++ deduces the type parameter as `StrView` from the literal and conflicts with the
// receiver's deduction - `Opt2<Str>("text")` cannot pick `initByValue(Opt2<T>*, T)`.
fun Emitter.cgMethodStrArgs(
    fn: *CgFn, argNodes: *List<AstXmlNode>, args: *List<Str>
): List<Str> {
    if (fn.templateParams.size() == 0) {
        var same: List<Str> = List<Str>()
        for (*existing in args) {
            same.append(existing)
        }
        return same
    }
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    val offset: Int = semReceiverParams(fn.decl)
    var fixed: List<Str> = List<Str>()
    var i: Int = 0
    while (i < args.size()) {
        var text: Str = args[i]
        if (i < argNodes.size() && xmlKind(argNodes[i]) == AstNodeCategory.ExprStrLit
            && i + offset < params.size()
        ) {
            val paramType: *AstXmlNode = xmlChildPtr(params[i + offset], AstNodeKind.Type)
            if (xmlKind(paramType) == AstNodeCategory.TypeNamed
                && xmlIsTypeParam(xmlAttr(paramType, AstNodeAttributeKind.Name), fn.templateParams)
            ) {
                text = `Str(@text)`
            }
        }
        fixed.append(text)
        i++
    }
    return fixed
}

// A `union class` construction in an expression position (`return U(2)`, `x = U(2)`, a
// static initializer): the supported forms are the `var`/`val` declaration and the
// parenthesized `return (...)` of the construction convention, both routed through the
// generated `initByValue` arm. The aggregate spelling would put the argument in the tag, so
// this is a hard error rather than a wrong shape.
fun Emitter.unionConstructionUnsupported(name: *Str, e: *AstXmlNode): Bool {
    val decl: *AstXmlNode = this.types.getPtr(name)
    if (decl == null || xmlAttr(decl, AstNodeAttributeKind.IsUnionClass) != "true") {
        return false
    }
    this.fail(e, "unsupported: construct a union class in a 'var'/'val' declaration ('var x = U(...)') or as 'return (value)'")
    return true
}

// Whether a call node was built from the IL: `ilCallNode` stamps the record's index
// (`IlCallRecord`) and the body's records are installed for the spelling. A call spelled
// from syntax - a file-level static's initializer, which has no IL - carries no stamp.
fun ilCallIsRecorded(call: *AstXmlNode): Bool {
    if (ilCallMethods == null) {
        return false
    }
    return xmlAttr(call, AstNodeAttributeKind.IlCallRecord).toInt().hasValue()
}

// The surface the call's record names (`IlMethod.surface`): what the extraction decided
// this call is when no declaration answers it.
fun Emitter.ilCallSurface(call: *AstXmlNode): IlCallSurface {
    val stamped: Opt<Int> = xmlAttr(call, AstNodeAttributeKind.IlCallRecord).toInt()
    if (ilCallMethods == null || !stamped.hasValue()
        || stamped.value() < 0 || stamped.value() >= ilCallMethods.size()
    ) {
        return IlCallSurface.Declared
    }
    val method: IlMethod = (*ilCallMethods)[stamped.value()]
    return method.surface
}

// The same rule from syntax, with the emitter's tables: the receiver's type as its own
// inference names it, and the receiver itself when it is a type name.
fun Emitter.callSurfaceFromSyntax(receiverExpr: *AstXmlNode, calleeText: Str): IlCallSurface {
    val pointeeType: AstXmlNode = this.pointee(this.inferType(receiverExpr))
    val receiverIsMachine: Bool = !xmlIsEmpty(pointeeType)
        && xmlKind(pointeeType) == AstNodeCategory.TypeYield
    val receiverIsEnum: Bool = !xmlIsEmpty(pointeeType) && xmlKind(pointeeType) == AstNodeCategory.TypeNamed
        && this.enumNames.has(xmlAttr(pointeeType, AstNodeAttributeKind.Name))
    var baseName: Str = ""
    if (xmlKind(receiverExpr) == AstNodeCategory.ExprName
        || xmlKind(receiverExpr) == AstNodeCategory.ExprGenericName
    ) {
        baseName = xmlAttr(receiverExpr, AstNodeAttributeKind.Name)
    }
    val baseIsEnum: Bool = xmlKind(receiverExpr) == AstNodeCategory.ExprName
        && this.enumNames.has(baseName)
    val ownerDecl: *AstXmlNode = this.types.getPtr(baseName)
    val baseIsUnion: Bool = xmlKind(receiverExpr) == AstNodeCategory.ExprGenericName
        && ownerDecl != null && xmlAttr(*ownerDecl, AstNodeAttributeKind.IsUnionClass) == "true"
    return ilCallSurface(
        calleeText, baseName, receiverIsMachine, receiverIsEnum, baseIsEnum, baseIsUnion
    )
}

// What a call on a member is when no declaration answers it: the record's answer for a
// call built from the IL, and for one spelled from syntax the rule asked here
// (`impl_specs/linear-form-plan.md`, step 8). The name is read after `resOptMemberName`,
// as the resolution below reads it.
fun Emitter.callSurface(
    call: *AstXmlNode, receiverExpr: *AstXmlNode, calleeText: Str
): IlCallSurface {
    if (ilCallIsRecorded(call)) {
        return this.ilCallSurface(call)
    }
    return this.callSurfaceFromSyntax(receiverExpr, calleeText)
}

// The record a rebuilt call node was built from (`IlCallRecord`): null for a node spelled
// from syntax, which has none - and for a rebuilt binary operation that carries the stamp
// of "the built-in spelling" (-1), which is not a record.
fun Emitter.ilCallRecord(call: *AstXmlNode): *IlMethod {
    if (!ilCallIsRecorded(call)) {
        return null
    }
    val stamped: Opt<Int> = xmlAttr(call, AstNodeAttributeKind.IlCallRecord).toInt()
    if (stamped.value() < 0 || stamped.value() >= ilCallMethods.size()) {
        return null
    }
    return *(*ilCallMethods)[stamped.value()]
}

// The declared operator a binary syntax spells, as its index into `functions`
// (`operatorBinaryFn`'s rule: the operator declaration whose receiver takes the left
// operand, else the one a string operand's view reaches). An operation the extraction
// asked about carries its answer on the rebuilt node (`BinaryOp`'s record operand, the
// `IlCallRecord` stamp: the operator's record, or -1 for the built-in spelling). The
// lookup remains for a node spelled from syntax and for the compound fold.
fun Emitter.binaryOperator(e: *AstXmlNode, binaryName: Str, lhs: *AstXmlNode): Int {
    if (ilCallMethods != null) {
        val stamped: Opt<Int> = xmlAttr(e, AstNodeAttributeKind.IlCallRecord).toInt()
        if (stamped.hasValue()) {
            // -1 is the built-in spelling: the extraction asked, and nothing is declared.
            if (stamped.value() < 0) {
                return -1
            }
            return (*ilCallMethods)[stamped.value()].declAt
        }
    }
    return this.operatorBinaryFn(binaryName, lhs, 1)
}

// The declared index operator an index syntax spells, as its index into `functions`
// (`operatorFn`'s rule). An operation the extraction asked about carries its answer on
// the rebuilt node (the index op's record operand, the `IlCallRecord` stamp: the
// operator's record, or -1 for the built-in indexing). The lookup remains for a node
// spelled from syntax.
fun Emitter.indexOperator(e: *AstXmlNode, name: Str, lhs: *AstXmlNode, argCount: Int): Int {
    if (ilCallMethods != null) {
        val stamped: Opt<Int> = xmlAttr(e, AstNodeAttributeKind.IlCallRecord).toInt()
        if (stamped.hasValue()) {
            if (stamped.value() < 0) {
                return -1
            }
            return (*ilCallMethods)[stamped.value()].declAt
        }
    }
    return this.operatorFn(name, lhs, argCount)
}

// The declared receiver function a member call spells, as its index into `functions`
// (`findExtensionFn`'s rule: the first of the name whose receiver unifies, at the call's
// arity). A call built from the IL carries the extraction's answer (`IlMethod.declAt`,
// asked once there); the lookup remains for a record that names none - a native's member,
// a machine's step, a protocol's dispatch, and the rare receiver the extraction cannot type
// (`counts[0].value()`, whose name only the emitter renames) - and for a call spelled from
// syntax, which has no record. -1 when nothing is declared.
fun Emitter.memberDeclaration(
    call: *AstXmlNode, receiverExpr: *AstXmlNode, calleeText: Str, argCount: Int
): Int {
    val record: *IlMethod = this.ilCallRecord(call)
    if (record != null) {
        if (record.declAt >= 0) {
            return record.declAt
        }
        // A native extension is not a declared one: the extraction asked that too.
        if (record.nativeAt >= 0) {
            return -1
        }
    }
    return this.findExtensionFn(calleeText, receiverExpr, argCount)
}

// The native extension a member call spells, as its index into the name's overloads
// (`findNativeExt`'s rule: the first that takes the call's arity and whose receiver
// unifies). A call built from the IL carries the extraction's answer (`IlMethod.nativeAt`,
// asked once there); the lookup remains for a record that names none and for a call
// spelled from syntax. -1 when nothing is declared.
fun Emitter.nativeExtension(
    call: *AstXmlNode, receiverExpr: *AstXmlNode, calleeText: Str, argCount: Int
): Int {
    val record: *IlMethod = this.ilCallRecord(call)
    if (record != null && record.nativeAt >= 0) {
        return record.nativeAt
    }
    return this.findNativeExt(calleeText, receiverExpr, argCount)
}

// The list literal, spelled from syntax - a file-level static's initializer is the one
// path with no IL. `listOf(1, 2)` is not a call (its declaration exists so the checker has
// a signature to read): the extraction builds a `Pack`, spelled `List<T>{1, 2}` with the
// elements as the pool spells them, and that is this spelling too. "" when no list type
// is known, and the call is spelled as it always was.
fun Emitter.listLiteralText(
    expected: *AstXmlNode, callee: *AstXmlNode, argNodes: *List<AstXmlNode>
): Str {
    val literal: AstXmlNode = this.listLiteralType(expected, callee, argNodes)
    if (xmlIsEmpty(literal)) {
        return ""
    }
    var values: List<Str> = List<Str>()
    for (*argNode in argNodes) {
        values.append(this.expr(argNode, 0, xmlEmptyNode()))
    }
    val literalText: Str = this.type(literal)
    val joined: Str = cgJoin(values, ", ")
    return `@literalText{@joined}`
}

// The `List<T>` a list literal builds when no extraction typed it - the extraction's own
// rule (`ilListOfType`), asked with the emitter's inference: the type argument it wrote,
// else - which the language infers - the type of its first element; and, where the
// elements' types are nothing the rules can name, the type the position declares, a
// file-level static's own. Each through its aliases; empty when none is a list.
fun Emitter.listLiteralType(
    expected: *AstXmlNode, callee: *AstXmlNode, argNodes: *List<AstXmlNode>
): AstXmlNode {
    if (xmlKind(callee) == AstNodeCategory.ExprGenericName) {
        val written: List<AstXmlNode> = xmlChildren(callee, AstNodeKind.TypeArg)
        if (written.size() == 1) {
            return this.resolveAlias(semGenericType("List", written))
        }
    }
    if (argNodes.size() > 0) {
        val element: AstXmlNode = this.inferType(argNodes[0])
        if (!xmlIsEmpty(element)) {
            var typeArgs: List<AstXmlNode> = List<AstXmlNode>()
            typeArgs.append(semReRole(element, AstNodeKind.TypeArg))
            return this.resolveAlias(semGenericType("List", typeArgs))
        }
    }
    val resolved: AstXmlNode = this.resolveAlias(expected)
    if (xmlIsEmpty(resolved) || xmlKind(resolved) != AstNodeCategory.TypeGeneric) {
        return xmlEmptyNode()
    }
    if (xmlAttr(resolved, AstNodeAttributeKind.Name) != "List") {
        return xmlEmptyNode()
    }
    return resolved
}

// The declared name of a member call on a ported `Opt`/`Res`: `value()`, `hasValue()`,
// `isOk()` and `error()` are declared as `simse_*` functions (src/rtl/optres.kt) so that a
// generated local named `value` cannot shadow them in the emitted C++. The checker renames
// the calls it checks (`expandResOptMember`); this is the emission-side map for the ones it
// does not - a call inside the desugared `return (...)` block. A name that is not one of
// the four, on a receiver that is not the union, comes back as it was.
fun Emitter.resOptMemberName(receiverExpr: *AstXmlNode, name: *Str): Str {
    if (name != "value" && name != "error" && name != "hasValue" && name != "isOk") {
        return name
    }
    val recv: AstXmlNode = this.resolveAlias(this.pointee(this.inferType(receiverExpr)))
    if (xmlIsEmpty(recv) || xmlKind(recv) != AstNodeCategory.TypeGeneric) {
        return name
    }
    val owner: Str = xmlAttr(recv, AstNodeAttributeKind.Name)
    val decl: *AstXmlNode = this.types.getPtr(owner)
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
