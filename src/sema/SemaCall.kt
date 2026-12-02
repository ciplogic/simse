// SemaCall.kt
//
// `Analyzer`'s call checks: views, handles, arity and the extension-call form. Extension
// methods on `Analyzer` (Sema.kt).

package sema
import compiler

import parser
import common
import errors

// `<base>Task` is the factory the task lowering declares for a suspending function `base`
// (`Emitter.asyncFactory`): a name no declaration carries, because the emitter builds it.
fun Analyzer.isTaskFactoryName(name: *Str): Bool {
    if (!name.endsWith("Task")) {
        return false
    }
    val base: Str = name.substr(0, name.size() - 4)
    return this.declaresFunctionAnywhere(base)
}

// The overload parameter counts, deduplicated and joined: what the arity diagnostic's hint
// offers as "declared with 1, 3 parameter(s)". A generic call skips the overloads its type
// argument count rules out, matching the arity check above it.
fun semaParamCountsText(overloads: *List<AstXmlNode>, generic: Bool, typeArgCount: Int): Str {
    var counts: List<Str> = List<Str>()
    for (*overload in overloads) {
        if (generic && xmlCount(overload, AstNodeKind.TypeParam) != typeArgCount) {
            continue
        }
        val countText: Str = xmlCount(overload, AstNodeKind.Param).toString()
        if (!counts.contains(countText)) {
            counts.append(countText)
        }
    }
    return joinStrs(*counts, ", ")
}

// Whether a parameter type is a *view*: `Span<T>`, `StrView`, or a program
// `typealias` reaching one (followed one hop at a time, as `Emitter.resolveAlias`).
fun Analyzer.isViewType(typeNode: *AstXmlNode): Bool {
    if (semaIsSpanType(typeNode)) {
        return true
    }
    var name: Str = ""
    if (xmlKind(typeNode) == AstNodeCategory.TypeNamed) {
        name = xmlAttr(typeNode, AstNodeAttributeKind.Name)
    }
    var guard: Int = 0
    while (name != "" && guard < 64) {
        guard++
        if (name == "StrView") {
            return true
        }
        val decl: *AstXmlNode = this.types.getPtr(name)
        if (decl == null) {
            return false
        }
        if (xmlKind(decl) != AstNodeCategory.TypeAlias) {
            return false
        }
        val target: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.TargetType)
        if (xmlIsEmpty(target)) {
            return false
        }
        if (semaIsSpanType(target)) {
            return true
        }
        if (xmlKind(target) != AstNodeCategory.TypeNamed) {
            return false
        }
        name = xmlAttr(target, AstNodeAttributeKind.Name)
    }
    return false
}

// `exprType` looked through the wrappers whose value is their operand's (`copy(x)`,
// `*x`, `&x`): peeling to the operand is what the view check wants.
fun Analyzer.viewArgBase(arg: *AstXmlNode): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(arg)
    if (kind == AstNodeCategory.ExprDeref || kind == AstNodeCategory.ExprRef
        || kind == AstNodeCategory.ExprCopy || kind == AstNodeCategory.ExprUnary
    ) {
        val operand: *AstXmlNode = xmlChildPtr(arg, AstNodeKind.Operand)
        if (xmlIsEmpty(operand)) {
            return xmlEmptyNode()
        }
        return this.viewArgBase(operand)
    }
    return this.exprType(arg)
}

// Whether some overload of `callee` with `argCount` parameters would take `arg` for
// parameter `index`: a non-view parameter takes the argument, and a view parameter
// takes it when the argument is (or may be) a view. `checkCallArity` sees only the
// first arity match, but two overloads may differ in parameter shape.
fun Analyzer.viewArgHasOverload(callee: *Str, argCount: Int, index: Int, arg: *AstXmlNode): Bool {
    val overloads: *List<AstXmlNode> = this.functions.getPtr(callee)
    if (overloads == null) {
        return false
    }
    for (*overload in overloads) {
        if (xmlCount(overload, AstNodeKind.Param) != argCount) {
            continue
        }
        val params: List<AstXmlNode> = xmlChildren(overload, AstNodeKind.Param)
        if (index >= params.size()) {
            continue
        }
        val param: *AstXmlNode = xmlChildPtr(params[index], AstNodeKind.Type)
        if (xmlIsEmpty(param) || !this.isViewType(param)) {
            return true
        }
        if (xmlKind(arg) == AstNodeCategory.ExprStrLit) {
            return true
        }
        val actual: AstXmlNode = this.viewArgBase(arg)
        if (xmlIsEmpty(actual) || !semaIsOwnedViewSource(actual)) {
            return true
        }
    }
    return false
}

// A view parameter takes a view: `Span<T>` owns nothing, so the C++ has no conversion
// from a `Str` or `List<T>` and the emitter prints the call as written. A string
// literal is already a view (`__sm_stringTable[k]`).
fun Analyzer.checkViewArgument(callee: *Str, function: *AstXmlNode, index: Int, arg: *AstXmlNode): Unit {
    val params: List<AstXmlNode> = xmlChildren(function, AstNodeKind.Param)
    if (index >= params.size()) {
        return
    }
    val param: *AstXmlNode = xmlChildPtr(params[index], AstNodeKind.Type)
    if (xmlIsEmpty(param) || !this.isViewType(param)) {
        return
    }
    if (xmlKind(arg) == AstNodeCategory.ExprStrLit) {
        return
    }
    val actual: AstXmlNode = this.viewArgBase(arg)
    if (xmlIsEmpty(actual) || !semaIsOwnedViewSource(actual)) {
        return
    }
    if (this.viewArgHasOverload(callee, params.size(), index, arg)) {
        return
    }
    val paramText: Str = semaTypeText(param)
    val actualText: Str = semaTypeText(actual)
    this.diag(
        xmlLine(arg), xmlColumn(arg),
        `types are not compatible: '@callee' takes '@paramText' and the argument is '@actualText'`
    )
}

fun Analyzer.checkCallArity(call: *AstXmlNode): Unit {
    val callee: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
    if (xmlIsEmpty(callee)) {
        return
    }
    val kind: AstNodeCategory = xmlKind(callee)
    val generic: Bool = kind == AstNodeCategory.ExprGenericName
    if (kind != AstNodeCategory.ExprName && !generic) {
        return
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (this.lookupValue(name).hasValue()) {
        return // shadowed by a local/param
    }
    val argCount: Int = xmlCount(call, AstNodeKind.Arg)

    // A construction is not a call: the argument count must match the field count.
    val decl: *AstXmlNode = this.types.getPtr(name)
    if (decl != null) {
        if (xmlKind(decl) == AstNodeCategory.DataClass) {
            if (xmlAttr(decl, AstNodeAttributeKind.IsUnionClass) == "true") {
                this.checkUnionConstruction(call, name, decl, argCount)
                return
            }
            val fieldCount: Int = semAllFields(*this.types, decl).size()
            if (fieldCount != argCount) {
                this.diag(
                    xmlLine(call), xmlColumn(call), `data class '@name' expects @fieldCount field(s) but got @argCount`
                )
            }
            return
        }
    }

    // A builtin type's construction (`List<T>(0)`, `Array<T>(count)`) is not a function
    // call: no declaration collects it, and the emitter lowers it itself. `print`/`println`
    // are the emitter's own spellings (`semaIsBuiltinCall`), `<base>Task` the task
    // lowering's factory (`isTaskFactoryName`).
    if (semaIsBuiltinType(name) || semaIsBuiltinCall(name) || this.isTaskFactoryName(name)) {
        return
    }
    val overloads: *List<AstXmlNode> = this.functions.getPtr(name)
    if (overloads == null) {
        // No local (checked above), no construction, no function of the name: without this
        // the emitter spells the call into the C++ and the "not declared" surfaces there.
        this.diagUnknownFunction(name, xmlLine(call), xmlColumn(call))
        return
    }
    var typeArgCount: Int = 0
    if (generic) {
        typeArgCount = xmlCount(callee, AstNodeKind.TypeArg)
    }
    for (*overload in overloads) {
        if (generic && xmlCount(overload, AstNodeKind.TypeParam) != typeArgCount) {
            continue
        }
        val paramCount: Int = xmlCount(overload, AstNodeKind.Param)
        if (paramCount == argCount) {
            val args: List<AstXmlNode> = xmlChildren(call, AstNodeKind.Arg)
            var a: Int = 0
            while (a < argCount) {
                this.checkHandleArgument(name, overload, a, args[a])
                this.checkViewArgument(name, overload, a, args[a])
                a++
            }
            return
        }
        // Trailing arguments may pack into a final list parameter, so counts both above
        // and below the parameter count are legal (`specs/functions.md`).
        if (paramCount > 0) {
            val params: List<AstXmlNode> = xmlChildren(overload, AstNodeKind.Param)
            val lastType: *AstXmlNode = xmlChildPtr(params[paramCount-1], AstNodeKind.Type)
            if (semIsPackTarget(lastType) && argCount >= paramCount - 1) {
                return
            }
        }
    }
    val counts: Str = semaParamCountsText(overloads, generic, typeArgCount)
    if (counts != "") {
        this.diag(
            xmlLine(call), xmlColumn(call),
            diagHint(`no overload of '@name' takes @argCount argument(s)`, `'@name' is declared with @counts parameter(s)`)
        )
        return
    }
    this.diag(
        xmlLine(call), xmlColumn(call),
        `no overload of '@name' takes @argCount argument(s)`
    )
}

// Whether a call with `argCount` arguments is a trailing pack of `overload`'s: its last
// parameter is list-valued and takes the arguments from its own position on - one
// argument short of the parameters is an empty pack.
fun semaPacksCall(overload: *AstXmlNode, argCount: Int): Bool {
    val params: List<AstXmlNode> = xmlChildren(overload, AstNodeKind.Param)
    if (params.size() == 0 || argCount < params.size() - 1) {
        return false
    }
    return semIsPackTarget(xmlChildPtr(params[params.size() - 1], AstNodeKind.Type))
}

// The declared return type of a plain call `f(args)`: the arity-matching overload's,
// with the type parameters bound - explicitly from the callee's type arguments when it
// names some (`optOf<Int>(...)`), otherwise shallowly from the arguments' own types
// (`listOf(xs)` binds `T` to the element - and so does a trailing pack, `listOf(a, b)`,
// from its elements). A type parameter nothing bound answers empty, exactly what the
// checker saw before calls resolved.
fun Analyzer.semaPlainCallReturn(call: *AstXmlNode): AstXmlNode {
    val callee: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
    val generic: Bool = xmlKind(callee) == AstNodeCategory.ExprGenericName
    if (xmlKind(callee) != AstNodeCategory.ExprName && !generic) {
        return xmlEmptyNode()
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (this.lookupValue(name).hasValue()) {
        return xmlEmptyNode() // shadowed by a local/param: not a function call
    }
    val overloads: *List<AstXmlNode> = this.functions.getPtr(name)
    if (overloads == null) {
        return xmlEmptyNode()
    }
    val argCount: Int = xmlCount(call, AstNodeKind.Arg)
    var typeArgCount: Int = 0
    if (generic) {
        typeArgCount = xmlCount(callee, AstNodeKind.TypeArg)
    }
    val args: List<AstXmlNode> = xmlChildren(call, AstNodeKind.Arg)
    // Every arity match, before any one is chosen: a name several packages declare with
    // the same parameter count (`xmlIntAttr` over `*AstXmlNode` and over `*XmlNode`) is
    // resolved by the arguments' own types - the same rule the IL's call resolution
    // applies (`LinearFormExpr.callTarget`) - so the type the checker reports is the type
    // of the declaration the emitted call names. No unique unifier answers empty, exactly
    // what an unresolved call answered before.
    var matched: List<AstXmlNode> = List<AstXmlNode>()
    for (*overload in overloads) {
        if (generic && xmlCount(overload, AstNodeKind.TypeParam) != typeArgCount) {
            continue
        }
        if (xmlCount(overload, AstNodeKind.Param) == argCount) {
            matched.append(overload)
        }
    }
    // A trailing pack (`listOf("a", "b")`) is a candidate only when no exact-arity
    // overload exists - the resolution rule `callTarget` applies - and its candidates
    // answer in declaration order, with no disambiguation: their argument and parameter
    // counts differ, so a per-position unifier has nothing to compare.
    var packed: Bool = false
    if (matched.size() == 0 && !generic) {
        for (*overload in overloads) {
            if (semaPacksCall(overload, argCount)) {
                matched.append(overload)
                packed = true
            }
        }
    }
    if (matched.size() > 1 && !packed) {
        var unified: List<AstXmlNode> = List<AstXmlNode>()
        for (*overload in matched) {
            if (this.semaOverloadUnifies(overload, args, argCount)) {
                unified.append(overload)
            }
        }
        // Only a *unique* proven unifier overrides the first match: *none* means the
        // arguments' own types are unknown here, and the first match stays - the answer
        // the C++ compiler re-checks when it deduces what the call feeds. *Several*
        // unifiers are typeable exactly when every one answers the same type (the rule
        // `functionReturn` applies): two declarations of one signature - a
        // `@SmGen("kt")` bodyless declaration beside the generated implementation -
        // name the same shape, while `xmlSkipMisc`'s cursor-`Res`/parser-`Unit` pair
        // does not.
        if (unified.size() == 1) {
            matched = unified
        } else if (unified.size() > 1) {
            var agreed: AstXmlNode = xmlEmptyNode()
            var all: Bool = true
            for (*overload in unified) {
                val answer: AstXmlNode = this.semaOverloadReturnType(overload, generic, callee, argCount, args)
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
    }
    if (matched.size() > 0) {
        // The first match decides, the resolution's own rule.
        return this.semaOverloadReturnType(matched[0], generic, callee, argCount, args)
    }
    return xmlEmptyNode()
}

// One overload's answer for `semaPlainCallReturn`: its declared return with the type
// parameters bound - explicitly from the callee's type arguments, otherwise shallowly
// from the arguments' own types. Empty when a parameter stays unbound.
fun Analyzer.semaOverloadReturnType(
    overload: *AstXmlNode, generic: Bool, callee: *AstXmlNode, argCount: Int, args: List<AstXmlNode>
): AstXmlNode {
    val typeParams: List<Str> = xmlTypeParamNames(overload)
    var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    if (generic) {
        val typeArgs: List<AstXmlNode> = xmlChildren(callee, AstNodeKind.TypeArg)
        var t: Int = 0
        while (t < typeParams.size() && t < typeArgs.size()) {
            bindings.insert(typeParams[t], typeArgs[t])
            t++
        }
    } else if (typeParams.size() > 0) {
        // Infer from the arguments: a parameter whose type names a type parameter
        // binds it to the argument's type, when the argument's type is known.
        val declParams: List<AstXmlNode> = xmlChildren(overload, AstNodeKind.Param)
        // A trailing pack's arguments from the last parameter's position on are the
        // elements of the list that parameter takes; their common type binds the list's
        // element parameter - the rule the type pass applies (`semBindCallArgs`). The
        // loop below then pairs only the leading arguments with their parameters.
        if (semaPacksCall(overload, argCount) && argCount > declParams.size()) {
            var element: AstXmlNode = xmlEmptyNode()
            var agree: Bool = true
            var e: Int = declParams.size() - 1
            while (e < argCount) {
                val one: AstXmlNode = this.unionArgType(args[e])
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
                val listType: AstXmlNode = semPointee(xmlChild(declParams[declParams.size() - 1], AstNodeKind.Type))
                semBindTypes(xmlChild(listType, AstNodeKind.TypeArg), element, typeParams, bindings)
            }
        }
        var a: Int = 0
        while (a < argCount && a < declParams.size()) {
            val paramType: *AstXmlNode = xmlChildPtr(declParams[a], AstNodeKind.Type)
            val argType: AstXmlNode = this.unionArgType(args[a])
            if (!xmlIsEmpty(argType)) {
                semBindTypes(paramType, argType, typeParams, bindings)
            }
            a++
        }
    }
    val ret: AstXmlNode = semSubstitute(xmlChildPtr(overload, AstNodeKind.ReturnType), bindings, typeParams)
    if (xmlIsEmpty(ret)) {
        return xmlEmptyNode() // Unit: absence, like every unresolved type here
    }
    if (!semTypeParamsAllBound(ret, typeParams, bindings)) {
        return xmlEmptyNode()
    }
    return ret
}

// Whether every argument's type unifies with `overload`'s parameter at its position (a
// pointer parameter accepts an argument of its pointee - the borrow conversion the call
// applies): the test that picks one declaration among several of the same arity, the rule
// the IL's call resolution already applies. An argument whose type the rules cannot name
// disqualifies the overload rather than proving it, so an unknown never picks a winner.
fun Analyzer.semaOverloadUnifies(overload: *AstXmlNode, args: List<AstXmlNode>, argCount: Int): Bool {
    val params: List<AstXmlNode> = xmlChildren(overload, AstNodeKind.Param)
    val typeParams: List<Str> = xmlTypeParamNames(overload)
    var a: Int = 0
    while (a < argCount && a < params.size()) {
        val paramType: *AstXmlNode = xmlChildPtr(params[a], AstNodeKind.Type)
        if (xmlIsEmpty(paramType)) {
            return false
        }
        val argType: AstXmlNode = this.unionArgType(args[a])
        if (xmlIsEmpty(argType)) {
            return false
        }
        if (!semUnifyType(*paramType, argType, *typeParams)) {
            val paramPointee: AstXmlNode = semPointeeOf(paramType)
            if (xmlIsEmpty(paramPointee) || !semUnifyType(paramPointee, argType, *typeParams)) {
                return false
            }
        }
        a++
    }
    return true
}

// Whether every type parameter `ret` mentions is bound: a `List<T>` with a `T` nothing
// bound is not a type the caller can name.
fun semTypeParamsAllBound(ret: *AstXmlNode, typeParams: *List<Str>, bindings: *Dictionary<Str, AstXmlNode>): Bool {
    if (xmlIsEmpty(ret)) {
        return true
    }
    val kind: AstNodeCategory = xmlKind(ret)
    if (kind == AstNodeCategory.TypeNamed || kind == AstNodeCategory.TypeGeneric) {
        val name: Str = xmlAttr(ret, AstNodeAttributeKind.Name)
        if (xmlIsTypeParam(name, typeParams) && !bindings.has(name)) {
            return false
        }
    }
    for (*child in ret.Children) {
        if (!semTypeParamsAllBound(child, typeParams, bindings)) {
            return false
        }
    }
    return true
}

// A `union class` construction (`specs/declarations.md`): at most one value, chosen by its
// type, because only one arm can be live. Zero arguments construct `None`; one argument
// must match a field's type - the call is then routed through that field's generated
// `initByValue` arm (`var x = U(v)`). When several fields share the argument's type the
// earlier one is the arm (`Res2<Str>`'s convention), so no diagnostic: the later field is
// set by name (`set<Field>`).
fun Analyzer.checkUnionConstruction(
    call: *AstXmlNode, name: *Str, decl: *AstXmlNode, argCount: Int
): Unit {
    if (argCount == 0) {
        return
    }
    if (argCount > 1) {
        this.diag(
            xmlLine(call), xmlColumn(call),
            `union class '@name' takes at most one value`
        )
        return
    }
    val argType: AstXmlNode = this.unionArgType(xmlChildPtr(call, AstNodeKind.Arg))
    if (xmlIsEmpty(argType)) {
        this.diag(
            xmlLine(call), xmlColumn(call),
            `union class '@name': the argument's type is unknown`
        )
        return
    }
    // A generic class's fields mention its type parameters; the construction's explicit
    // arguments bind them, so `Res2<Int>(5)` matches `Value: T` as `Int`.
    val params: List<Str> = xmlTypeParamNames(decl)
    var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    val callee: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
    val typeArgs: List<AstXmlNode> = xmlChildren(callee, AstNodeKind.TypeArg)
    if (params.size() == typeArgs.size()) {
        var t: Int = 0
        while (t < params.size()) {
            bindings.insert(params[t], typeArgs[t])
            t++
        }
    }
    val fields: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Field)
    var count: Int = 0
    for (*field in fields) {
        var fieldType: AstXmlNode =
            this.unionResolveAlias(xmlChildPtr(field, AstNodeKind.Type))
        if (bindings.size() > 0) {
            fieldType = semSubstitute(fieldType, *bindings, *params)
        }
        if (semaSameType(fieldType, argType)) {
            count++
        }
    }
    if (count > 0) {
        // One match, or several of one type: either way the earlier matching field is the
        // arm the construction builds (the convention a generic `Res2<Str>` already had).
        return
    }
    val argText: Str = semaTypeText(argType)
    this.diag(
        xmlLine(call), xmlColumn(call),
        `union class '@name' has no field of type '@argText'`
    )
}

// The type of a construction argument, literals and enum members included: `exprType`
// resolves a binding or a field, but neither a literal nor `Enum.Member` has a declaration
// to read.
fun Analyzer.unionArgType(arg: *AstXmlNode): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(arg)
    if (kind == AstNodeCategory.ExprIntLit) {
        if (semIsInt64Literal(xmlAttr(arg, AstNodeAttributeKind.Text))) {
            return semNamedType("Int64")
        }
        return semNamedType("Int")
    }
    if (kind == AstNodeCategory.ExprFloatLit) {
        return semNamedType("Float64")
    }
    if (kind == AstNodeCategory.ExprBoolLit) {
        return semNamedType("Bool")
    }
    if (kind == AstNodeCategory.ExprStrLit) {
        return semNamedType("Str")
    }
    if (kind == AstNodeCategory.ExprCall) {
        // A scalar conversion names its result: `Int64(x)` is an Int64 whatever `x`
        // was - the spelling a bound value arrives at a union construction by.
        val callee: *AstXmlNode = xmlChildPtr(arg, AstNodeKind.Callee)
        if (xmlKind(callee) == AstNodeCategory.ExprName) {
            val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            if (name == "Int" || name == "Int32" || name == "Int8" || name == "Int16"
                || name == "Int64" || name == "Float32" || name == "Float64"
                || name == "Char" || name == "Bool") {
                if (name == "Int32") {
                    return semNamedType("Int")
                }
                return semNamedType(name)
            }
        }
    }
    if (kind == AstNodeCategory.ExprMember) {
        val recv: *AstXmlNode = xmlChildPtr(arg, AstNodeKind.Receiver)
        if (xmlKind(recv) == AstNodeCategory.ExprName) {
            val recvName: Str = xmlAttr(recv, AstNodeAttributeKind.Name)
            val decl: *AstXmlNode = this.types.getPtr(recvName)
            if (decl != null && xmlKind(decl) == AstNodeCategory.Enum) {
                return semNamedType(recvName)
            }
        }
    }
    return this.exprType(arg)
}

// A type node through its `typealias`es, one hop at a time (the shape `isViewType` follows):
// `typealias MyInt = Int` and `Int` are one field type, while two enums never are.
fun Analyzer.unionResolveAlias(typeNode: *AstXmlNode): AstXmlNode {
    var current: AstXmlNode = typeNode
    var guard: Int = 0
    while (!xmlIsEmpty(current) && guard < 16) {
        guard++
        if (xmlKind(current) != AstNodeCategory.TypeNamed) {
            return current
        }
        val decl: *AstXmlNode = this.types.getPtr(xmlAttr(current, AstNodeAttributeKind.Name))
        if (decl == null || xmlKind(decl) != AstNodeCategory.TypeAlias) {
            return current
        }
        val target: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.TargetType)
        if (xmlIsEmpty(target)) {
            return current
        }
        current = target
    }
    return current
}

// Whether two type nodes denote the same written type: kind, name (and integer literal, for
// `SmallVector<4, T>`) per node, children recursively. Roles and positions differ between a
// declaration's own type and an inferred one, so neither is compared.
fun semaSameType(a: *AstXmlNode, b: *AstXmlNode): Bool {
    if (xmlKind(a) != xmlKind(b)
        || xmlAttr(a, AstNodeAttributeKind.Name) != xmlAttr(b, AstNodeAttributeKind.Name)
        || xmlAttr(a, AstNodeAttributeKind.Text) != xmlAttr(b, AstNodeAttributeKind.Text)
    ) {
        return false
    }
    if (a.Children.count() != b.Children.count()) {
        return false
    }
    var i: Int = 0
    while (i < a.Children.count()) {
        if (!semaSameType(a.Children[i], b.Children[i])) {
            return false
        }
        i++
    }
    return true
}

// The receiver's type when the checker tracks it (a local/parameter, a literal, a field
// read, a member call, or the machine a wrap builds); empty when unknown.
fun Analyzer.exprType(expr: *AstXmlNode): AstXmlNode {
    if (xmlKind(expr) == AstNodeCategory.ExprName) {
        val binding: Opt<ValueBinding> = this.lookupValue(xmlAttr(expr, AstNodeAttributeKind.Name))
        if (binding.hasValue()) {
            return binding.value().type
        }
        return xmlEmptyNode()
    }
    // A literal's type is its spelling; an unannotated `val s = "x"` is a `Str`, and the
    // `for` rewrite needs it to see the string through `spanOfStr`.
    if (xmlKind(expr) == AstNodeCategory.ExprStrLit) {
        return semNamedType("Str")
    }
    if (xmlKind(expr) == AstNodeCategory.ExprCharLit) {
        return semNamedType("Char")
    }
    // `*x` is the address of a value and the read-through of a pointer (`specs/memory-model.md`),
    // so the operand's type decides which: through a handle it is the pointee, otherwise a
    // pointer to the value. The checker needs it to type a `*p` argument (`checkProtocolCall`).
    if (xmlKind(expr) == AstNodeCategory.ExprDeref) {
        val operand: *AstXmlNode = xmlChildPtr(expr, AstNodeKind.Operand)
        val inner: AstXmlNode = this.exprType(operand)
        if (xmlIsEmpty(inner)) {
            return xmlEmptyNode()
        }
        if (semaIsHandleType(inner)) {
            return semPointeeOf(inner)
        }
        return semPointerOf(inner)
    }
    if (xmlKind(expr) == AstNodeCategory.ExprRef) {
        val operand: *AstXmlNode = xmlChildPtr(expr, AstNodeKind.Operand)
        val inner: AstXmlNode = this.exprType(operand)
        if (xmlIsEmpty(inner)) {
            return xmlEmptyNode()
        }
        return semReferenceOf(inner)
    }
    if (xmlKind(expr) == AstNodeCategory.ExprMember) {
        // A field read (`this.functions`, `box.items`) or a machine's element
        // (`_sm_for1.current`): the base carries the type both are read through.
        val base: AstXmlNode = this.exprType(xmlChildPtr(expr, AstNodeKind.Receiver))
        if (xmlIsEmpty(base)) {
            return xmlEmptyNode()
        }
        val member: Str = xmlAttr(expr, AstNodeAttributeKind.Name)
        if (xmlKind(base) == AstNodeCategory.TypeYield && member == "current") {
            return this.semaYieldElement(base)
        }
        return this.semaFieldType(base, member)
    }
    if (xmlKind(expr) == AstNodeCategory.ExprCall) {
        val callee: *AstXmlNode = xmlChildPtr(expr, AstNodeKind.Callee)
        if (xmlKind(callee) == AstNodeCategory.ExprGenericName) {
            var built: AstXmlNode = AstXmlNode(
                AstNodeKind.Type,
                AstNodeCategory.TypeGeneric,
                List<AstNodeAttribute>(),
                Array<AstXmlNode>()
            )
            built.attributes.append(
                AstNodeAttribute(
                    AstNodeAttributeKind.Name,
                    xmlAttr(callee, AstNodeAttributeKind.Name)
                )
            )
            val args: List<AstXmlNode> = xmlChildren(callee, AstNodeKind.TypeArg)
            xmlAddChildren(built, args)
            return built
        }
        if (xmlKind(callee) == AstNodeCategory.ExprMember) {
            // A member call (`xs.toArray()`, `c.iter()`): the declared extension's return
            // type, or the machine a wrap builds. Naming the wrap's machine is what lets a
            // loop variable (`_sm_forN.current`) and every field read through it carry the
            // element type - the chain the `for` rewrite follows.
            return this.semaMemberCall(expr)
        }
        if (xmlKind(callee) == AstNodeCategory.ExprName) {
            // A construction (`Rack(...)`) builds a value of the name it calls.
            val builtName: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
            if (this.types.has(builtName)) {
                return semNamedType(builtName)
            }
            // A plain call answers the arity-matching overload's declared return type,
            // type parameters bound - what a union construction's arm match and a `for`
            // over a call's result both need (`Xml.descendants(name)` used to be a type
            // the checker could not see through).
            return this.semaPlainCallReturn(expr)
        }
        return xmlEmptyNode()
    }
    return xmlEmptyNode()
}

// The declared type of the field `member` on a base of type `base`, when both are known.
// The field may be inherited: the walk follows the base chain, so a derived value reads a
// base's field like its own.
fun Analyzer.semaFieldType(base: AstXmlNode, member: Str): AstXmlNode {
    val outer: AstXmlNode = this.semaReceiverOuter(base)
    val kind: AstNodeCategory = xmlKind(outer)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return xmlEmptyNode()
    }
    val decl: *AstXmlNode = this.types.getPtr(xmlAttr(outer, AstNodeAttributeKind.Name))
    if (decl == null || decl.name != AstNodeKind.DataClass) {
        return xmlEmptyNode()
    }
    return xmlChild(semFindField(*this.types, *decl, member), AstNodeKind.Type)
}

// The element a machine hands out: the `Inner` of its `..T`, as a value type.
fun Analyzer.semaYieldElement(machine: AstXmlNode): AstXmlNode {
    val inner: AstXmlNode = xmlChild(machine, AstNodeKind.Inner)
    if (xmlIsEmpty(inner)) {
        return xmlEmptyNode()
    }
    return semReRole(inner, AstNodeKind.Type)
}

// The element a container's span iterates, or empty when the container has no span view:
// `List<T>`/`Array<T>`/`Span<T>` hold `T`, `Str` holds `Char` (`spanConversion`). A `StrView`
// is `Span<Char>` through its alias, so it lands on the `Span` arm.
fun Analyzer.semaSpanElement(containerType: AstXmlNode): AstXmlNode {
    val outer: AstXmlNode = this.semaReceiverOuter(containerType)
    val kind: AstNodeCategory = xmlKind(outer)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return xmlEmptyNode()
    }
    val name: Str = xmlAttr(outer, AstNodeAttributeKind.Name)
    if (name == "Str") {
        return semNamedType("Char")
    }
    if (name != "Span" && this.spanConversion(containerType) == "") {
        return xmlEmptyNode()
    }
    val args: List<AstXmlNode> = xmlChildren(outer, AstNodeKind.TypeArg)
    if (args.size() == 1) {
        return semReRole(args[0], AstNodeKind.Type)
    }
    return xmlEmptyNode()
}

// The receiver a function declares, whichever spelling: the `fun T.f()` receiver child, or
// the first parameter named `this` (`fun f(this: T)`). Empty when the function has none.
fun semaReceiverPattern(fn: *AstXmlNode): AstXmlNode {
    val receiver: *AstXmlNode = xmlChildPtr(fn, AstNodeKind.Receiver)
    if (!xmlIsEmpty(receiver)) {
        return *receiver
    }
    return semExtensionReceiver(fn)
}

// The result type of a member call (`recv.name(...)`), when the receiver's type and the
// declaration are known: the declared function's return type with the receiver's type
// parameters substituted. A wrap (`iterValues`/`iter`) answers with the machine it builds:
// the container's element through its span, a machine itself (identity), or the declared wrap.
// Empty when the checker cannot name it; the rewrite stays silent then.
fun Analyzer.semaMemberCall(call: *AstXmlNode): AstXmlNode {
    val callee: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprMember) {
        return xmlEmptyNode()
    }
    val receiverType: AstXmlNode = this.iteratedType(xmlChildPtr(callee, AstNodeKind.Receiver))
    if (xmlIsEmpty(receiverType)) {
        return xmlEmptyNode()
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (name == "iterValues" || name == "iter") {
        if (xmlKind(receiverType) == AstNodeCategory.TypeYield) {
            return receiverType
        }
        val element: AstXmlNode = this.semaSpanElement(receiverType)
        if (!xmlIsEmpty(element)) {
            // `iter` hands out the element's *place*, so the machine yields `..*T`.
            if (name == "iter") {
                return semMachineOfElement(semPointerOf(element))
            }
            return semMachineOfElement(element)
        }
    }
    val overloads: *List<AstXmlNode> = this.functions.getPtr(name)
    if (overloads == null) {
        return xmlEmptyNode()
    }
    for (*candidate in overloads) {
        val pattern: AstXmlNode = semaReceiverPattern(candidate)
        if (xmlIsEmpty(pattern)) {
            continue
        }
        val params: List<Str> = xmlTypeParamNames(candidate)
        if (!this.semaReceiverNameMatches(pattern, receiverType, params)) {
            continue
        }
        var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        if (!semBindTypes(pattern, receiverType, params, bindings)) {
            continue
        }
        val ret: AstXmlNode = semSubstitute(xmlChildPtr(candidate, AstNodeKind.ReturnType), bindings, params)
        if (!xmlIsEmpty(ret)) {
            return ret
        }
    }
    return xmlEmptyNode()
}

// A `..element` node for the checker's own bindings. The C++ class is named by
// `semMachineType` at the call site; the checker only needs the element type.
fun semMachineOfElement(element: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypeYield, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    xmlAddChild(node, semReRole(element, AstNodeKind.Inner))
    return node
}

// A `&pointee` node for the checker's own bindings (`&x` boxes a copy).
fun semReferenceOf(pointee: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypeReference, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    xmlAddChild(node, semReRole(pointee, AstNodeKind.Inner))
    return node
}

// A `*pointee` node for the checker's own bindings (`iter` hands out places).
fun semPointerOf(pointee: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypePointer, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    xmlAddChild(node, semReRole(pointee, AstNodeKind.Inner))
    return node
}

// `for` is lowered into the declaration of the machine it iterates (`_sm_for<n>`,
// impl_specs/for.md), whose initializer is an invisible `iterValues()`/`iter()` wrap:
// the template names are the marker, and something is iterable when that wrap
// resolves. Reporting here names the user's line rather than the generated statement.
fun Analyzer.checkForIterable(stmt: *AstXmlNode): Unit {
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlIsEmpty(init) || !semaIsForTemplateName(xmlAttr(stmt, AstNodeAttributeKind.Name))) {
        return
    }
    if (xmlKind(init) != AstNodeCategory.ExprCall) {
        return
    }
    val callee: *AstXmlNode = xmlChildPtr(init, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprMember) {
        return
    }
    val wrap: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    val receiverType: AstXmlNode = this.iteratedType(receiver)
    if (xmlIsEmpty(receiverType)) {
        return
    }
    if (xmlKind(receiverType) == AstNodeCategory.TypeYield) {
        // A machine is the identity for `iterValues`: it hands out values, not places, so
        // it has no pointer form.
        if (wrap == "iterValues") {
            return
        }
        this.diag(
            xmlLine(stmt), xmlColumn(stmt),
            "a `for (*x in m)` needs an `iter`, and a machine yields values "
                    + "rather than places: iterate it with `for (x in m)`"
        )
        return
    }
    if (this.hasWrap(wrap, receiverType)) {
        return
    }
    // A container's `for` is rewritten to iterate its span (`spanForAt`), so it is iterable
    // even though the prelude declares no `iter` of its own for it.
    if (this.spanConversion(receiverType) != "") {
        return
    }
    this.diag(
        xmlLine(stmt), xmlColumn(stmt),
        fmtStr(
            "a `for` iterates a machine (`..T`) or a type with a `|`, and | has neither; iterate a container with `while` and an index",
            wrap, semaTypeText(receiverType)
        )
    )
}

// Whether a wrap (`iterValues`, `iter`) takes this receiver, by receiver *name* only:
// `List<T>` takes any `List<...>`, a type parameter takes anything. An undecidable
// name stays silent; the emitted call is resolved with full unification in `codegen`.
fun Analyzer.hasWrap(wrap: *Str, receiverType: *AstXmlNode): Bool {
    val overloads: *List<AstXmlNode> = this.functions.getPtr(wrap)
    if (overloads == null) {
        return false
    }
    for (*candidate in overloads) {
        val receiverPattern: *AstXmlNode = xmlChildPtr(candidate, AstNodeKind.Receiver)
        if (xmlIsEmpty(receiverPattern)) {
            continue
        }
        if (this.semaReceiverNameMatches(receiverPattern, receiverType, xmlTypeParamNames(candidate))) {
            return true
        }
    }
    return false
}

// The receiver's outer type, ignoring handles and type arguments - and following a
// `typealias`, so a view (`StrView` is `Span<Char>`) matches the span's own extensions.
fun Analyzer.semaReceiverOuter(actual: AstXmlNode): AstXmlNode {
    var current: AstXmlNode = actual
    var guard: Int = 0
    while (guard < 32) {
        guard++
        val kind: AstNodeCategory = xmlKind(current)
        if (kind == AstNodeCategory.TypeReference || kind == AstNodeCategory.TypePointer) {
            val inner: AstXmlNode = xmlChild(current, AstNodeKind.Inner)
            if (xmlIsEmpty(inner)) {
                return current
            }
            current = inner
            continue
        }
        if (kind == AstNodeCategory.TypeNamed) {
            val name: Str = xmlAttr(current, AstNodeAttributeKind.Name)
            val decl: *AstXmlNode = this.types.getPtr(name)
            if (decl != null && decl.name == AstNodeKind.TypeAlias) {
                val target: AstXmlNode = xmlChild(decl, AstNodeKind.TargetType)
                if (!xmlIsEmpty(target)) {
                    current = target
                    continue
                }
            }
        }
        return current
    }
    return current
}

// The span a container's `for` iterates through, or "" when the receiver is not a container
// the prelude can view: `List` through `spanOf`, `Array` through `spanOfArray` (a name of its
// own - the extractor refuses two same-arity overloads of a plain call), `Str` through
// `spanOfStr`. A `Span`/`StrView` is already a span, and a machine or a user type is somebody
// else's `iter`.
fun Analyzer.spanConversion(receiverType: *AstXmlNode): Str {
    val outer: AstXmlNode = this.semaReceiverOuter(*receiverType)
    val kind: AstNodeCategory = xmlKind(outer)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return ""
    }
    val name: Str = xmlAttr(outer, AstNodeAttributeKind.Name)
    if (name == "List") {
        return "spanOf"
    }
    if (name == "Array") {
        return "spanOfArray"
    }
    // A `Str` iterates its bytes: `spanOfStr` borrows the string into a view, so a `for`
    // over a `Str` is the same span machine a `StrView` uses.
    if (name == "Str") {
        return "spanOfStr"
    }
    return ""
}

// A `for` over a `List`/`Array`/`Str` iterates its *span*: the wrap's receiver becomes
// `spanOf(c)` (or `spanOfArray(c)`/`spanOfStr(c)`), so the span's `iterValues`/`iter` is the one
// iterator machine a program carries, and the machine's C++ class is named after the span
// (`semMachineType`), not the container. The lowering hoists the view into a function-scope
// slot, so it outlives the loop (`stress/collections`'s for-temporary part). A `Span`/`StrView`
// receiver is already a span; a machine or a user type is left as written.
fun Analyzer.spanForAt(stmts: *List<AstXmlNode>, index: Int): Unit {
    val machineDecl: *AstXmlNode = *stmts[index]
    if (xmlKind(machineDecl) != AstNodeCategory.StmtVarDecl) {
        return
    }
    val machineName: Str = xmlAttr(machineDecl, AstNodeAttributeKind.Name)
    if (!semaIsForTemplateName(*machineName)) {
        return
    }
    val init: *AstXmlNode = xmlChildPtr(machineDecl, AstNodeKind.Init)
    if (xmlKind(init) != AstNodeCategory.ExprCall) {
        return
    }
    val callee: *AstXmlNode = xmlChildPtr(init, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprMember) {
        return
    }
    val wrap: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (wrap != "iterValues" && wrap != "iter") {
        return
    }
    val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    val receiverType: AstXmlNode = this.iteratedType(receiver)
    if (xmlIsEmpty(receiverType) || xmlKind(receiverType) == AstNodeCategory.TypeYield) {
        return
    }
    val conversion: Str = this.spanConversion(receiverType)
    if (conversion == "") {
        return
    }
    // The receiver *becomes* `conversion(receiver)`, in place: the machine declaration, the
    // wrap and the loop are untouched, so only the iterated expression changes.
    val original: AstXmlNode = *receiver
    var conversionName: AstXmlNode = AstXmlNode(
        AstNodeKind.Callee, AstNodeCategory.ExprName, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    conversionName.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, conversion))
    var call: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprCall, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    xmlAddChild(call, conversionName)
    var argument: AstXmlNode = original
    argument.name = AstNodeKind.Arg
    xmlAddChild(call, argument)
    receiver.kind = AstNodeCategory.ExprCall
    receiver.attributes = call.attributes
    receiver.Children = call.Children
    if (diagOn("sema")) {
        val fileDiag: Str = this.file
        diagTrace("sema", `spanFor @machineName -> @conversion file=@fileDiag`)
    }
}

// ---- the for-walk (impl_specs/for-walk.md) -------------------------------------------------
//
// `--for-walk`: a `for` whose machine is the span's own lowers as the flat counter walk the
// auto-vectorizers flatten - the span bound once where the machine was declared, a counter
// from 0, the element read through `span.ptr[i]` *before* the counter steps (so `continue`
// lands after the step, `for.md`'s own lesson), `span.len` the condition. The contract: the
// walk inlines only the span's own machine, never a bypass of somebody's iteration - a
// generator's `..T`, a user type's `iterValues`, a Range, a linq chain, a Dictionary, a
// yielding body, an unstable root, or the flag off all keep the machine, byte for byte.

var semaForWalkFlag: Bool = false

fun semaForWalk(): Bool {
    return semaForWalkFlag
}

fun semaSetForWalk(value: Bool): Unit {
    semaForWalkFlag = value
}

// The id the parser's template embedded in a `_sm_` name (`_sm_for12` is 12), or -1: the
// walk's slots are named after it (`_sm_walk12`, `_sm_i12`), so two walks never collide.
fun semaForTemplateId(name: *Str): Int {
    if (!name.startsWith("_sm_for")) {
        return -1
    }
    var id: Int = 0
    var digits: Bool = false
    var i: Int = 7
    while (i < name.size()) {
        val ch: Int = Int(name[i])
        if (ch < 48 || ch > 57) {
            return -1
        }
        id = id * 10 + (ch - 48)
        digits = true
        i++
    }
    if (!digits) {
        return -1
    }
    return id
}

// A node's line for a trace: the number, or `?` when the node carries none - a missing
// position shows as one instead of reading as a line.
fun semaTraceLine(node: *AstXmlNode): Str {
    val line: Int = xmlLine(*node)
    if (line <= 0) {
        return "?"
    }
    return line.toString()
}

// One refused promotion or hoist, traced (`--diagnostics sema`): the pass, the candidate
// name, the reason the proof did not close, and the line the candidate stands on (`at` is
// the declaration or the loop it was refused for). Silent unless the topic is on.
fun Analyzer.semaPromoRefuse(pass: Str, candidate: Str, reason: Str, at: *AstXmlNode): Unit {
    if (diagOn("sema")) {
        val fileDiag: Str = this.file
        val lineDiag: Str = semaTraceLine(at)
        diagTrace("sema", `@pass refuse @candidate: @reason file=@fileDiag line=@lineDiag`)
    }
}

// One refused walk, traced: the reason names the gate, the file, the line and the template
// name of the `for` (`at` is the machine declaration the desugar wrote in its place).
// `--diagnostics sema` prints it; the machine keeps the loop either way.
fun Analyzer.semaWalkRefuse(reason: Str, machineName: Str, at: *AstXmlNode): Int {
    val fileDiag: Str = this.file
    val lineDiag: Str = semaTraceLine(at)
    diagTrace(
        "sema",
        `forWalk refuse @reason file=@fileDiag line=@lineDiag template=@machineName`
    )
    return 0
}

// One `for` (the machine declaration's statement slot): every gate runs before the first
// mutation, so a refused walk leaves the machine exactly as the desugar wrote it. The
// container is the statement list's node: the walk takes over the template's own slots in
// place - the machine declaration becomes the span's, the out slot (`_sm_item<n>`, right
// after it) becomes the value form's counter and is dropped by the indexed form, whose
// `_sm_index<n>` is the counter - and `shift` is the offset between a statement's place in
// `stmts` and its slot in the container (the statements earlier walks in this list
// inserted). Answers the change in the statement count: 0, or -1 when a slot is dropped.
fun Analyzer.forWalkAt(container: *AstXmlNode, stmts: *List<AstXmlNode>, index: Int, shift: Int): Int {
    val machineDecl: *AstXmlNode = *stmts[index]
    if (xmlKind(machineDecl) != AstNodeCategory.StmtVarDecl) {
        return 0
    }
    val machineName: Str = xmlAttr(machineDecl, AstNodeAttributeKind.Name)
    val id: Int = semaForTemplateId(*machineName)
    if (id < 0) {
        return 0
    }
    val init: *AstXmlNode = xmlChildPtr(machineDecl, AstNodeKind.Init)
    if (xmlKind(init) != AstNodeCategory.ExprCall) {
        return this.semaWalkRefuse("init-not-a-call", machineName, machineDecl)
    }
    val callee: *AstXmlNode = xmlChildPtr(init, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprMember) {
        return this.semaWalkRefuse("callee-not-a-member", machineName, machineDecl)
    }
    val wrap: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    // Both wraps walk - the flag's contract is "a span every time". The measured tradeoff
    // (impl_specs/for-walk.md, the flag-on table) stands behind it: the counter walk wins
    // on the flat scalar scans and loses on the struct pointer walks - where MSVC's
    // optimizer pattern-matches the machine's `while (advance()) { p = m.current }` into
    // one base register with paired loads/stores, and none of the direct spellings
    // (counter over atPtr, running pointer, a current slot) reproduce that form. The
    // machine keeps a container `for` only where the walk cannot prove correct - a yielding
    // body, a root the loop rebinds.
    val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)

    // The wrap's receiver type decides the arm: a `Range` (`for i in a until b`) is spelled
    // through the yieldable machinery but is semantically the counter - the walk is its own
    // machine body, and the bounds are copied values, so no stability proof exists to run.
    // A span (a `StrView` reaches it through the alias) walks with the stability proof its
    // borrowed buffer needs.
    val receiverType: AstXmlNode = this.iteratedType(receiver)
    if (xmlIsEmpty(receiverType)) {
        return this.semaWalkRefuse("receiver-type-unknown", machineName, machineDecl)
    }
    val outer: AstXmlNode = this.semaReceiverOuter(receiverType)
    val outerName: Str = xmlAttr(outer, AstNodeAttributeKind.Name)
    val isRange: Bool = xmlKind(outer) == AstNodeCategory.TypeNamed && outerName == "Range"
    if (!isRange
        && (xmlKind(outer) != AstNodeCategory.TypeGeneric || outerName != "Span")
    ) {
        return this.semaWalkRefuse("receiver-neither-range-nor-span", machineName, machineDecl)
    }

    // The root the span's stability is proved on: `spanForAt`'s conversion call over a place
    // chain (a plain name, `this.items`, `box.parts` - `placeRootName` walks to the chain's
    // root), or a span value named outright. "" when no root can be named - a receiver whose
    // storage is a call's result: the walk's slot copies the span the way the machine's did,
    // and nothing in the body can name - so rebind or move - storage no name reaches. The
    // proof runs only where a name exists to check.
    var root: Str = ""
    if (!isRange) {
        if (xmlKind(receiver) == AstNodeCategory.ExprCall) {
            root = this.placeRootName(xmlChildPtr(receiver, AstNodeKind.Arg))
        } else {
            root = this.placeRootName(receiver)
        }
    }

    // The element the walk hands out, from the machine the wrap builds - `E`.
    val machine: AstXmlNode = this.semaMemberCall(init)
    if (xmlKind(machine) != AstNodeCategory.TypeYield) {
        return this.semaWalkRefuse("machine-type-unknown", machineName, machineDecl)
    }
    val element: AstXmlNode = this.semaYieldElement(machine)
    if (xmlIsEmpty(element)) {
        return this.semaWalkRefuse("element-type-unknown", machineName, machineDecl)
    }

    val loopIndex: Int = this.forLoopIndex(stmts, index)
    if (loopIndex < 0) {
        return this.semaWalkRefuse("loop-not-found", machineName, machineDecl)
    }
    val loop: *AstXmlNode = *stmts[loopIndex]
    val cond: *AstXmlNode = xmlChildPtr(loop, AstNodeKind.Cond)
    if (xmlKind(cond) != AstNodeCategory.ExprCall
        || !bpMachineStep(xmlChildPtr(cond, AstNodeKind.Callee))
    ) {
        return this.semaWalkRefuse("condition-not-advance", machineName, machineDecl)
    }
    val bodyNode: *AstXmlNode = xmlChildPtr(loop, AstNodeKind.Body)
    if (xmlIsEmpty(bodyNode) || semaBodyYields(bodyNode)) {
        return this.semaWalkRefuse("body-empty-or-yields", machineName, machineDecl)
    }
    val body: List<AstXmlNode> = xmlChildren(bodyNode, AstNodeKind.Stmt)
    if (body.size() == 0) {
        return this.semaWalkRefuse("body-prefix-shape", machineName, machineDecl)
    }

    // The body prefix, by shape: the element binding reads the slot the step filled
    // (`val x = _sm_item<n>`); in the indexed form the counter bump sits before it and the
    // index binding after.
    val counterName: Str = "_sm_index" + id.toString()
    var elementAt: Int = 0
    if (semaForElementBinding(body[0], machineName) == "") {
        if (body.size() < 3 || xmlKind(body[0]) != AstNodeCategory.StmtAssign
            || semaForElementBinding(body[1], machineName) == ""
        ) {
            return this.semaWalkRefuse("counter-slot-missing", machineName, machineDecl)
        }
        elementAt = 1
    }
    val indexed: Bool = elementAt == 1
    if (indexed) {
        // The indexed form's counter declaration is the template's `_sm_index<n>`, two
        // statements past the machine (the out slot sits between); the walk's counter takes
        // it over.
        if (index + 2 >= stmts.size()) {
            return this.semaWalkRefuse("counter-slot-mismatch", machineName, machineDecl)
        }
        val counterDecl: *AstXmlNode = *stmts[index + 2]
        if (xmlKind(counterDecl) != AstNodeCategory.StmtVarDecl
            || xmlAttr(counterDecl, AstNodeAttributeKind.Name) != counterName
        ) {
            return this.semaWalkRefuse("counter-slot-mismatch", machineName, machineDecl)
        }
    }

    // Storage stability for the root - the span hoist's proof (`bpSpanStableNode`): no
    // rebind of the root, no escape, no mutating call on it. Element writes through the walk
    // variable are stable - they write *through* the buffer, they do not move it. A range
    // needs no proof: its slot is a copied value, its bounds travel with it. A span over an
    // unnamed source (a call's result) has no name to check - and nothing in the body can
    // reach that storage to move it.
    if (!isRange && root != "") {
        if (!bpSpanStableNode(cond, root)) {
            return this.semaWalkRefuse("span-unstable", machineName, machineDecl)
        }
        var at: Int = 0
        while (at < body.size()) {
            if (!bpSpanStableNode(body[at], root)) {
                val stmtDiag: Str = xmlKindText(xmlKind(body[at]))
                val fileDiag2: Str = this.file
                val lineDiag2: Str = semaTraceLine(loop)
                diagTrace(
                    "sema",
                    `forWalk unstable stmt@at @stmtDiag file=@fileDiag2 line=@lineDiag2 template=@machineName root=@root`
                )
                return this.semaWalkRefuse("span-unstable-body", machineName, machineDecl)
            }
            at++
        }
    }

    // ---- the gates hold; the rewrite ----
    //
    // Every edit goes through the *tree's* nodes - pointers into the container's own
    // children arrays, the `xmlChildPtr` pattern every working pass uses. The `stmts` list
    // is a copy (`xmlChildren` appends element copies): an attribute write or an array
    // rebuild on one of its elements lands nowhere, which is exactly what the
    // `--diagnostics sema` trace catches as `stmtsName != containerName`. The inserts
    // rebuild arrays, so they run *last*, after the node edits they would detach.
    if (diagOn("sema")) {
        val fileDiag: Str = this.file
        val kidsDiag: Str = machineDecl.Children.count().toString()
        val initDiag: Str = xmlKindText(xmlKind(init))
        // The copy-vs-tree probe reads the container at the statement's *shifted* slot: the
        // list's `index` is short by every statement an earlier walk or hoist inserted.
        val containerDiag: Str = semaWalkContainerChildName(container, index + shift)
        diagTrace(
            "sema",
            `forWalk before file=@fileDiag stmtsName=@machineName containerName=@containerDiag kids=@kidsDiag init=@initDiag wrap=@wrap`
        )
    }
    val realDecl: *AstXmlNode = semaWalkStmtAt(container, index + shift)
    if (xmlIsEmpty(realDecl)) {
        return 0
    }
    val realLoop: *AstXmlNode = semaWalkStmtAt(container, loopIndex + shift)
    if (xmlIsEmpty(realLoop)) {
        return 0
    }
    val realBody: *AstXmlNode = xmlChildPtr(realLoop, AstNodeKind.Body)
    if (xmlIsEmpty(realBody)) {
        return 0
    }
    val realElement: *AstXmlNode = semaWalkStmtAt(realBody, elementAt)
    if (xmlIsEmpty(realElement)) {
        return 0
    }
    var realBump: *AstXmlNode = *xmlMissingNode
    var realIndexDecl: *AstXmlNode = *xmlMissingNode
    if (indexed) {
        realBump = semaWalkStmtAt(realBody, 0)
        realIndexDecl = semaWalkStmtAt(realBody, 2)
    }

    val line: Int = xmlLine(machineDecl)
    val column: Int = xmlColumn(machineDecl)
    val walkName: Str = "_sm_walk" + id.toString()
    val stepName: Str = "_sm_i" + id.toString()

    // The machine declaration becomes the walk's span slot, in place: the wrap is dropped,
    // its receiver - the span expression - becomes the initializer, and the declared type is
    // the receiver's own span type node - the call-site-bound `Span<List<Int>>`, not a
    // rebuilt `Span<element>` (a generic body leaves the machine's inner element a raw `T`,
    // which no C++ spelling takes).
    semaWalkRename(realDecl, walkName)
    var spanType: AstXmlNode = receiverType
    spanType.name = AstNodeKind.Type
    semaWalkSetChild(realDecl, AstNodeKind.Type, spanType)
    var spanInit: AstXmlNode = *receiver
    spanInit.name = AstNodeKind.Init
    semaWalkSetChild(realDecl, AstNodeKind.Init, spanInit)

    // The indexed form's `_sm_index<id>` slot becomes the walk's counter - at 0 over a span,
    // at the range's first bound over a range. The template's `-1`-and-pre-increment
    // disappears: the walk's counter *is* the index. The value form's counter is inserted
    // after the slot, below.
    if (indexed) {
        val realCounter: *AstXmlNode = semaWalkStmtAt(container, index + 2 + shift)
        if (xmlIsEmpty(realCounter)) {
            return 0
        }
        semaWalkRename(realCounter, stepName)
        semaWalkSetChild(realCounter, AstNodeKind.Init, semaWalkCounterInit(isRange, walkName, line, column))
    }

    // The condition: the counter against the span's length, or the range's last bound
    // (inclusive - `until` folds to it in `Int.until`). Both are the machine's own loop
    // condition, read before its loop.
    var condMember: Str = "len"
    var condOp: Str = "<"
    if (isRange) {
        condMember = "to"
        condOp = "<="
    }
    semaWalkSetChild(
        realLoop, AstNodeKind.Cond,
        semaWalkBinaryExpr(
            condOp,
            semaWalkNameExpr(stepName, line, column),
            semaWalkMemberExpr(walkName, condMember, line, column),
            line, column
        )
    )

    // The element binds at the counter - read-then-step. A span indexes the slot: the writer
    // spells a span index through its pointer directly (`span.ptr[i]`), where an index whose
    // receiver is the extracted `ptr` temp spells `(*p)[i]` - the borrowed-container read,
    // wrong for a container element (`Str[i]` is the `Char`). The `*v` wrap binds through
    // `atPtr` - the machine's own spelling (`current = atPtr(...)`): the call answers the
    // element's *place* for every element type, and a write through it reaches the
    // container. A range's element *is* the counter - the machine's `yield i`, verbatim.
    var indexRead: AstXmlNode = semaWalkIndexExpr(
        semaWalkNameExpr(walkName, line, column),
        semaWalkNameExpr(stepName, line, column),
        line, column
    )
    if (wrap == "iter") {
        indexRead = semaWalkCall1(walkName, "atPtr", stepName, line, column)
    }
    if (isRange) {
        indexRead = semaWalkNameExpr(stepName, line, column)
    }
    semaWalkSetChild(realElement, AstNodeKind.Init, indexRead)
    if (isRange) {
        var elementType: AstXmlNode = element
        elementType.name = AstNodeKind.Type
        semaWalkSetChild(realElement, AstNodeKind.Type, elementType)
    } else {
        val outerArgs: List<AstXmlNode> = xmlChildren(outer, AstNodeKind.TypeArg)
        if (outerArgs.size() == 1) {
            var elementType: AstXmlNode = outerArgs[0]
            if (wrap == "iter") {
                // The `*v` form binds the element's place: the declared type is the pointer.
                elementType = semPointerOf(elementType)
            }
            elementType.name = AstNodeKind.Type
            semaWalkSetChild(realElement, AstNodeKind.Type, elementType)
        }
    }

    if (indexed) {
        // The bump retargets to the walk's counter, in place; the index binding reads it.
        semaWalkRenameNames(realBump, counterName, stepName)
        var indexInit: AstXmlNode = semaWalkNameExpr(stepName, line, column)
        if (isRange) {
            // Over a span the counter starts at 0 and *is* the iteration's index. Over a
            // range it starts at the range's own first bound and is the element, so the
            // index - which counts iterations from 0 whatever the range (`specs/functions.md`)
            // - is the counter's distance from that bound. Bound to the counter itself, an
            // indexed `7..9` hands out index 7 (`stress/for-walk`, `ranges`).
            indexInit = semaWalkBinaryExpr(
                "-",
                semaWalkNameExpr(stepName, line, column),
                semaWalkMemberExpr(walkName, "from", line, column),
                line, column
            )
        }
        semaWalkSetChild(realIndexDecl, AstNodeKind.Init, indexInit)
        // The template's order is bump, element, index - a `-1` counter pre-incremented
        // before a `current` the machine had already filled. The walk reads through the
        // counter, so it must read *first*: element, index binding, then the step - or
        // element 0 is skipped and the last iteration reads past the span (`for.md`'s
        // own read-then-step lesson, in the order it was learned).
        semaWalkReorderIndexedBody(realBody)
    } else {
        // The step precedes the user body: `continue` jumps to the condition, so the
        // counter has already moved.
        semaStmtInsertAfter(
            realBody, 0,
            semaWalkAssignStmt(
                semaWalkNameExpr(stepName, line, column),
                semaWalkBinaryExpr(
                    "+",
                    semaWalkNameExpr(stepName, line, column),
                    semaWalkIntLit(1, line, column),
                    line, column
                ),
                line, column
            )
        )
    }

    // The out slot, last - a container rebuild, after the node edits it would detach. The
    // value form's counter takes its place: the one statement the walk needs that the
    // template used not to provide, and now does. The indexed form has `_sm_index<n>` for
    // its counter and drops the slot - nothing reads it once the condition and the binding
    // are the walk's.
    if (indexed) {
        semaWalkReplaceStmtAt(container, index + 1 + shift, xmlEmptyNode())
    } else {
        semaWalkReplaceStmtAt(
            container, index + 1 + shift,
            semaWalkCounterDecl(stepName, isRange, walkName, line, column)
        )
    }

    if (diagOn("sema")) {
        val fileDiag: Str = this.file
        val afterNameDiag: Str = xmlAttr(realDecl, AstNodeAttributeKind.Name)
        val afterKidsDiag: Str = realDecl.Children.count().toString()
        val afterInitDiag: Str = xmlKindText(xmlKind(xmlChildPtr(realDecl, AstNodeKind.Init)))
        val afterContainerDiag: Str = semaWalkContainerChildName(container, index + shift)
        diagTrace(
            "sema",
            `forWalk after file=@fileDiag realName=@afterNameDiag containerName=@afterContainerDiag kids=@afterKidsDiag init=@afterInitDiag`
        )
    }
    if (indexed) {
        return -1
    }
    return 0
}

// The `ordinal`-th `Stmt` child of a statement container, as a pointer into the container's
// own children array - the tree's node, not a copy. The `xmlChildPtr` shape, for statements:
// every mutation of the statement must go through one of these (`forWalkAt`'s comment).
fun semaWalkStmtAt(parent: *AstXmlNode, ordinal: Int): *AstXmlNode {
    var seen: Int = -1
    for (*child in parent.Children) {
        if (child.name == AstNodeKind.Stmt) {
            seen++
            if (seen == ordinal) {
                return child
            }
        }
    }
    return * xmlMissingNode
}

// The indexed walk's statement order, rebuilt: [bump, element, index] becomes
// [element, index, bump], the rest untouched. A container-children rebuild, the
// `semaStmtInsertAfter` mechanics.
fun semaWalkReorderIndexedBody(body: *AstXmlNode): Unit {
    var bump: AstXmlNode = xmlEmptyNode()
    var element: AstXmlNode = xmlEmptyNode()
    var indexDecl: AstXmlNode = xmlEmptyNode()
    var rest: List<AstXmlNode> = List<AstXmlNode>()
    var seen: Int = -1
    for (*child in body.Children) {
        if (child.name != AstNodeKind.Stmt) {
            var kept: AstXmlNode = child
            rest.append(kept)
            continue
        }
        seen++
        if (seen == 0) {
            bump = child
        } else if (seen == 1) {
            element = child
        } else if (seen == 2) {
            indexDecl = child
        } else {
            var kept: AstXmlNode = child
            rest.append(kept)
        }
    }
    if (xmlIsEmpty(bump) || xmlIsEmpty(element) || xmlIsEmpty(indexDecl)) {
        return
    }
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    kids.append(element)
    kids.append(indexDecl)
    kids.append(bump)
    for (*kept in rest) {
        kids.append(kept)
    }
    body.Children = kids.toArray()
}

// The `index`-th `Stmt` child of a statement container, by name - the copy-vs-tree probe:
// a rewrite through the statement list must show up here, or the list's nodes are not the
// tree's.
fun semaWalkContainerChildName(container: *AstXmlNode, index: Int): Str {
    var seen: Int = -1
    for (*child in container.Children) {
        if (child.name == AstNodeKind.Stmt) {
            seen++
            if (seen == index) {
                return xmlAttr(child, AstNodeAttributeKind.Name)
            }
        }
    }
    return "<none>"
}

// The `for` template's element binding: `val x = _sm_item<n>`, the slot its machine's step
// fills (ParserStmt.parseFor). The binding's name when `stmt` is one for `machineName`,
// empty when it is not - the one definition of the shape the walk and the `for` promotion
// both read.
fun semaForElementBinding(stmt: *AstXmlNode, machineName: Str): Str {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return ""
    }
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlKind(init) != AstNodeCategory.ExprName) {
        return ""
    }
    if (forItemMachine(xmlAttr(init, AstNodeAttributeKind.Name)) != machineName) {
        return ""
    }
    return xmlAttr(stmt, AstNodeAttributeKind.Name)
}

// The `for` template's element binding in its *machine* form - `val x = _sm_item<n>`, the
// initializer naming the out slot itself - answers that slot's name, empty for any other
// statement. The walk rewrites this same statement's initializer (an index, an element's
// place, a range's counter) and that binding is a copy, so it answers nothing there: what
// reads it is the lowering's last pass, which folds the binding into its slot
// (`linMergeForElements`, impl_specs/linear-form-plan.md step 6).
fun semaForElementSlot(stmt: *AstXmlNode): Str {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return ""
    }
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlKind(init) != AstNodeCategory.ExprName) {
        return ""
    }
    val initName: Str = xmlAttr(init, AstNodeAttributeKind.Name)
    if (forItemMachine(*initName) == "") {
        return ""
    }
    return initName
}

// `fresh` into a statement container right after the `index`-th Stmt child - the walk's
// counter declaration or its step, standing where the template's would have. The container's
// Children block is rebuilt whole (the parser's own template writes several statements); the
// `Stmt` count matches the statement list the caller walked, in order.
// The statement *before* the ordinal-th `Stmt` child lands (`index` < 0 prepends): the
// span binding's insert, in front of its loop.
fun semaStmtInsertBefore(container: *AstXmlNode, index: Int, fresh: AstXmlNode): Unit {
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    var seen: Int = -1
    var inserted: Bool = false
    if (index < 0) {
        kids.append(fresh)
        inserted = true
    }
    for (*child in container.Children) {
        if (!inserted && child.name == AstNodeKind.Stmt) {
            seen++
            if (seen == index) {
                kids.append(fresh)
                inserted = true
            }
        }
        kids.append(child)
    }
    if (!inserted) {
        kids.append(fresh)
    }
    container.Children = kids.toArray()
}

fun semaStmtInsertAfter(container: *AstXmlNode, index: Int, fresh: AstXmlNode): Unit {
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    var seen: Int = -1
    var inserted: Bool = false
    for (*child in container.Children) {
        kids.append(child)
        if (child.name == AstNodeKind.Stmt) {
            seen++
            if (seen == index) {
                kids.append(fresh)
                inserted = true
            }
        }
    }
    if (!inserted) {
        kids.append(fresh)
    }
    container.Children = kids.toArray()
}

// The `index`-th `Stmt` child of a statement container, swapped for `fresh` - or dropped
// when `fresh` is empty. A container-children rebuild, the `semaStmtInsertAfter` mechanics,
// and like every rebuild it runs *last*: the node edits a rebuild would detach are the
// statements' own, and the copies the rebuild keeps carry them.
fun semaWalkReplaceStmtAt(container: *AstXmlNode, index: Int, fresh: AstXmlNode): Unit {
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    var seen: Int = -1
    for (*child in container.Children) {
        if (child.name == AstNodeKind.Stmt) {
            seen++
            if (seen == index) {
                if (!xmlIsEmpty(fresh)) {
                    kids.append(fresh)
                }
                continue
            }
        }
        kids.append(child)
    }
    container.Children = kids.toArray()
}

// The node's `Name` attribute, swapped (the walk's slots rename the template's in place).
fun semaWalkRename(node: *AstXmlNode, name: Str): Unit {
    var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    for (*attr in node.attributes) {
        if (attr.name == AstNodeAttributeKind.Name) {
            attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
        } else {
            var kept: AstNodeAttribute = attr
            attrs.append(kept)
        }
    }
    node.attributes = attrs
}

// Every plain name under `node` that reads `from` reads `to` instead - the indexed form's
// bump statement, whose only names are the template counter's.
fun semaWalkRenameNames(node: *AstXmlNode, from: Str, to: Str): Unit {
    if (xmlKind(node) == AstNodeCategory.ExprName
        && xmlAttr(node, AstNodeAttributeKind.Name) == from
    ) {
        semaWalkRename(node, to)
    }
    for (*child in node.Children) {
        semaWalkRenameNames(child, from, to)
    }
}

// The node's child in `role`, replaced whole; appended (and role-named) when absent. A
// role-named child in the wrong seat is invisible to `xmlChildPtr` - the seat *and* the role
// are the rewrite's business (the v3 lesson, impl_specs/typed-il.md).
fun semaWalkSetChild(node: *AstXmlNode, role: AstNodeKind, child: AstXmlNode): Unit {
    var named: AstXmlNode = child
    named.name = role
    var at: Int = 0
    while (at < node.Children.count()) {
        if (node.Children[at].name == role) {
            node.Children[at] = named
            return
        }
        at++
    }
    xmlAddChild(node, named)
}

// The walk's synthetic nodes. The `for` token's position on every one, a role name on every
// child (a role-less child is invisible to `xmlChildPtr`, and the extractor drops it
// silently); a fresh node per site - the tree shares nothing between uses.

fun semaWalkPos(line: Int, column: Int): List<AstNodeAttribute> {
    var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()))
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, column.toString()))
    return attrs
}

fun semaWalkNameExpr(text: Str, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, text))
    return AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprName, attrs, Array<AstXmlNode>())
}

fun semaWalkIntLit(value: Int, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Text, value.toString()))
    return AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprIntLit, attrs, Array<AstXmlNode>())
}

fun semaWalkMemberExpr(target: Str, field: Str, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, field))
    var member: AstXmlNode = AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprMember, attrs, Array<AstXmlNode>())
    semaWalkSetChild(member, AstNodeKind.Receiver, semaWalkNameExpr(target, line, column))
    return member
}

// `<target>.<method>(<arg>)` - the walk's `atPtr` read, every child role-named.
fun semaWalkCall1(target: Str, method: Str, arg: Str, line: Int, column: Int): AstXmlNode {
    var member: AstXmlNode = semaWalkMemberExpr(target, method, line, column)
    var call: AstXmlNode = AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprCall, semaWalkPos(line, column), Array<AstXmlNode>())
    semaWalkSetChild(call, AstNodeKind.Callee, member)
    semaWalkSetChild(call, AstNodeKind.Arg, semaWalkNameExpr(arg, line, column))
    return call
}

fun semaWalkIndexExpr(receiver: AstXmlNode, index: AstXmlNode, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprIndex, semaWalkPos(line, column), Array<AstXmlNode>())
    semaWalkSetChild(node, AstNodeKind.Receiver, receiver)
    semaWalkSetChild(node, AstNodeKind.Index, index)
    return node
}
fun semaWalkBinaryExpr(op: Str, lhs: AstXmlNode, rhs: AstXmlNode, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Op, op))
    var node: AstXmlNode = AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprBinary, attrs, Array<AstXmlNode>())
    semaWalkSetChild(node, AstNodeKind.Lhs, lhs)
    semaWalkSetChild(node, AstNodeKind.Rhs, rhs)
    return node
}

fun semaWalkAssignStmt(target: AstXmlNode, value: AstXmlNode, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Op, "="))
    var node: AstXmlNode = AstXmlNode(AstNodeKind.Stmt, AstNodeCategory.StmtAssign, attrs, Array<AstXmlNode>())
    semaWalkSetChild(node, AstNodeKind.Target, target)
    semaWalkSetChild(node, AstNodeKind.Value, value)
    return node
}

// `var <name>: Int = 0` - the walk's counter over a span, standing where the template's
// stood.
fun semaWalkIntDecl(name: Str, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.IsVar, "true"))
    var node: AstXmlNode = AstXmlNode(AstNodeKind.Stmt, AstNodeCategory.StmtVarDecl, attrs, Array<AstXmlNode>())
    var intAttrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    intAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Int"))
    xmlAddChild(node, AstXmlNode(AstNodeKind.Type, AstNodeCategory.TypeNamed, intAttrs, Array<AstXmlNode>()))
    semaWalkSetChild(node, AstNodeKind.Init, semaWalkIntLit(0, line, column))
    return node
}

// The walk counter's initializer: 0 over a span, the range's first bound over a range
// (`i = walk.from` - the machine's own `var i: Int = this.from`).
fun semaWalkCounterInit(isRange: Bool, walkName: Str, line: Int, column: Int): AstXmlNode {
    if (isRange) {
        return semaWalkMemberExpr(walkName, "from", line, column)
    }
    return semaWalkIntLit(0, line, column)
}

// The counter declaration for the value form's insert, per arm.
fun semaWalkCounterDecl(name: Str, isRange: Bool, walkName: Str, line: Int, column: Int): AstXmlNode {
    var node: AstXmlNode = semaWalkIntDecl(name, line, column)
    semaWalkSetChild(node, AstNodeKind.Init, semaWalkCounterInit(isRange, walkName, line, column))
    return node
}

fun Analyzer.semaReceiverNameMatches(pattern: *AstXmlNode, actual: *AstXmlNode, typeParams: *List<Str>): Bool {
    val current: AstXmlNode = this.semaReceiverOuter(*actual)
    val patternKind: AstNodeCategory = xmlKind(pattern)
    if (patternKind == AstNodeCategory.TypeNamed) {
        return xmlKind(current) == AstNodeCategory.TypeNamed
                && xmlAttr(current, AstNodeAttributeKind.Name) == xmlAttr(pattern, AstNodeAttributeKind.Name)
    }
    if (patternKind == AstNodeCategory.TypeGeneric) {
        val patternName: Str = xmlAttr(pattern, AstNodeAttributeKind.Name)
        if (xmlIsTypeParam(patternName, typeParams)) {
            return true
        }
        return xmlKind(current) == AstNodeCategory.TypeGeneric
                && xmlAttr(current, AstNodeAttributeKind.Name) == patternName
    }
    return false
}

// The type a `for` iterates, for the shapes the checker can name: a tracked binding (with
// `this`), a literal written in the header (`0 until n`, `for (ch in "abc")`), a field read
// (`this.functions`, `box.items`), an indexed element (`lists[0]`), a member call
// (`xs.toArray()`), a type construction, or a declared function's return type. Unknown
// stays silent.
fun Analyzer.iteratedType(expr: *AstXmlNode): AstXmlNode {
    if (xmlKind(expr) == AstNodeCategory.ExprName) {
        return this.exprType(expr)
    }
    // A handle read through explicitly (`(*p).split(",")` - the one spelling the `ExprName`
    // arm above does not cover): the pointee is what is iterated, and `exprType`'s own
    // deref/ref arms state that rule. Without this arm the `for` machinery's inference
    // (`spanForAt`, `checkForIterable`, `promoteForAt`) saw no type, silently skipped the
    // span rewrite *and* the not-iterable diagnostic, and the emitted machine stayed a
    // member `iterValues()` the C++ cannot compile - a transpile-clean miscompile
    // (`stress/for-deref-receiver` pins it).
    if (xmlKind(expr) == AstNodeCategory.ExprDeref || xmlKind(expr) == AstNodeCategory.ExprRef) {
        return this.exprType(expr)
    }
    if (xmlKind(expr) == AstNodeCategory.ExprIntLit) {
        // A literal receiver (`0 until n` is `0.until(n)`, the parser's sugar for the range
        // extension): its type is its spelling, the `unionArgType` convention.
        if (semIsInt64Literal(xmlAttr(expr, AstNodeAttributeKind.Text))) {
            return semNamedType("Int64")
        }
        return semNamedType("Int")
    }
    if (xmlKind(expr) == AstNodeCategory.ExprStrLit) {
        // A string literal receiver (`for (ch in "abc")`): its type is its spelling, the
        // `ExprIntLit` arm's rule. Without this arm the span rewrite silently skipped, and
        // the emitted machine stayed a member `iterValues()` on a literal whose out slot
        // no rule could type - `internal: the slot '_sm_item1' has neither a type nor an
        // initializer`, on a program nothing is wrong with (`stress/for-string-literal`).
        return semNamedType("Str")
    }
    if (xmlKind(expr) == AstNodeCategory.ExprMember) {
        // A field read: the field's declared type, reached through the base's.
        val base: AstXmlNode = this.iteratedType(xmlChildPtr(expr, AstNodeKind.Receiver))
        return this.semaFieldType(base, xmlAttr(expr, AstNodeAttributeKind.Name))
    }
    if (xmlKind(expr) == AstNodeCategory.ExprIndex) {
        // The element of the indexed container (`lists[0]` is what `lists` holds).
        val base: AstXmlNode = this.iteratedType(xmlChildPtr(expr, AstNodeKind.Receiver))
        val outer: AstXmlNode = this.semaReceiverOuter(base)
        if (xmlKind(outer) == AstNodeCategory.TypeGeneric) {
            val args: List<AstXmlNode> = xmlChildren(outer, AstNodeKind.TypeArg)
            if (args.size() == 1) {
                return args[0]
            }
        }
        return xmlEmptyNode()
    }
    if (xmlKind(expr) != AstNodeCategory.ExprCall) {
        return xmlEmptyNode()
    }
    val callee: *AstXmlNode = xmlChildPtr(expr, AstNodeKind.Callee)
    if (xmlKind(callee) == AstNodeCategory.ExprMember) {
        // A member call (`xs.toArray()`, `words.keys()`): the declared return type,
        // resolved through the receiver (`exprType`).
        return this.exprType(expr)
    }
    var name: Str = ""
    if (xmlKind(callee) == AstNodeCategory.ExprGenericName) {
        name = xmlAttr(callee, AstNodeAttributeKind.Name)
        // `List<Int>()` builds a value of the name it calls; `f<Int>(x)` calls f.
        if (this.types.has(name)) {
            return this.exprType(expr)
        }
    } else if (xmlKind(callee) == AstNodeCategory.ExprName) {
        name = xmlAttr(callee, AstNodeAttributeKind.Name)
    } else {
        return xmlEmptyNode()
    }
    val overloads: *List<AstXmlNode> = this.functions.getPtr(name)
    if (overloads == null) {
        return xmlEmptyNode()
    }
    var known: AstXmlNode = xmlEmptyNode()
    for (*overload in overloads) {
        val declared: *AstXmlNode = xmlChildPtr(overload, AstNodeKind.ReturnType)
        if (!xmlIsEmpty(declared)) {
            if (xmlKind(declared) == AstNodeCategory.TypeYield) {
                return declared
            }
            if (xmlIsEmpty(known)) {
                known = declared
            }
        }
        // A generic callee's declared return names its own type parameters (`spanOf(xs)`
        // is `Span<T>` until the call's arguments bind them): bind from the argument
        // types and substitute, the way call inference answers a call's type. Without it
        // the machine a `for` builds over the span carries the raw `T`, and the element -
        // with it the promotion's deep-element test - reads as the parameter.
        val params: List<Str> = xmlTypeParamNames(*overload)
        if (params.size() == 0 || xmlIsEmpty(declared)) {
            continue
        }
        var argTypes: List<AstXmlNode> = List<AstXmlNode>()
        for (*arg in xmlChildren(expr, AstNodeKind.Arg)) {
            argTypes.append(this.exprType(arg))
        }
        var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        semBindCallArgs(*overload, xmlEmptyNode(), *argTypes, *params, *bindings)
        if (bindings.size() > 0) {
            val substituted: AstXmlNode = semSubstitute(declared, *bindings, *params)
            if (!xmlIsEmpty(substituted)) {
                return substituted
            }
        }
    }
    return known
}

// Reports an arity mismatch only when a receiver-compatible extension exists but no
// overload takes the argument count; unknown receiver types stay silent.
fun Analyzer.checkExtensionCallArity(call: *AstXmlNode): Unit {
    val callee: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprMember) {
        return
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    val overloads: *List<AstXmlNode> = this.functions.getPtr(name)
    if (overloads == null) {
        return
    }
    val actual: AstXmlNode = this.exprType(xmlChildPtr(callee, AstNodeKind.Receiver))
    if (xmlIsEmpty(actual)) {
        return
    }
    val argCount: Int = xmlCount(call, AstNodeKind.Arg)
    var compatible: Bool = false
    var valueCounts: List<Str> = List<Str>()
    for (*fn in overloads) {
        var receiver: AstXmlNode = xmlEmptyNode()
        var valueParamCount: Int = 0
        var hasRecv: Bool = false
        val params: List<AstXmlNode> = xmlChildren(fn, AstNodeKind.Param)
        if (xmlAttr(fn, AstNodeAttributeKind.HasReceiver) == "true" && !xmlIsEmpty(
                xmlChildPtr(
                    fn,
                    AstNodeKind.Receiver
                )
            )
        ) {
            receiver = xmlChild(fn, AstNodeKind.Receiver)
            valueParamCount = params.size()
            hasRecv = true
        } else if (params.size() > 0) {
            val first: AstXmlNode = params[0]
            if (xmlAttr(first, AstNodeAttributeKind.Name) == "this" && !xmlIsEmpty(
                    xmlChildPtr(
                        first,
                        AstNodeKind.Type
                    )
                )
            ) {
                receiver = xmlChild(first, AstNodeKind.Type)
                valueParamCount = params.size() - 1
                hasRecv = true
            }
        }
        if (hasRecv) {
            val typeParams: List<Str> = xmlTypeParamNames(fn)
            if (semaUnifyReceiver(receiver, actual, typeParams)) {
                compatible = true
                val valueText: Str = valueParamCount.toString()
                if (!valueCounts.contains(valueText)) {
                    valueCounts.append(valueText)
                }
                if (valueParamCount == argCount) {
                    return
                }
            }
        }
    }
    if (compatible) {
        val counts: Str = joinStrs(*valueCounts, ", ")
        if (counts != "") {
            this.diag(
                xmlLine(call), xmlColumn(call),
                diagHint(
                    `no overload of '@name' takes @argCount argument(s)`,
                    `'@name' is declared with @counts value parameter(s) on this receiver`
                )
            )
            return
        }
        this.diag(
            xmlLine(call), xmlColumn(call),
            `no overload of '@name' takes @argCount argument(s)`
        )
    }
}



// The `for` promotion (impl_specs/for.md, "iter"): a `for (x in c)` over a *deep* element (a
// `Str`, or a data class holding one) becomes the pointer wrap `iter` when the body only reads
// `x`. The parser chose the wrap before types were known - a machine has no pointer form - so the
// choice is made here: the receiver type is resolved, `iter` must exist for it, the element
// must be worth it (`bpDeepElement`, from the borrow pass's analysis), and the body must prove
// read-only (`bpLoopReadOnly`, the parameter rule). The value form copies - and, for a `Str`,
// allocates - on every iteration; the pointer form hands out the element's place instead.
// `--no-borrow` turns it off with the rest of the rewrite.
fun Analyzer.promoteForLoops(container: *AstXmlNode, stmts: *List<AstXmlNode>): Unit {
    var i: Int = 0
    // The statements this list's passes have inserted into the container so far (the span
    // bindings, the for-walk's counters): every insert moves the container slot of every
    // later statement in this list.
    var shift: Int = 0
    while (i < stmts.size()) {
        val stmt: *AstXmlNode = *stmts[i]
        // The one statement list the analysis walk does not promote itself: a bare block's
        // body (parser-synthesized code - the `&&`/`||` desugar - lives there). An `if`'s
        // arms and a `while`'s body are promoted by `analyzeStmt` *while the scope that
        // declares their locals is still up* (`SemaAnalyze.kt`), so re-walking them here -
        // after that scope popped - could only re-ask the same questions with the roots'
        // types gone, and every refusal it printed was a phantom (`type unknown` for a
        // loop the in-scope pass had already refused for its real reason, `template` for
        // one it had bound and rewritten).
        if (xmlKind(*stmt) == AstNodeCategory.StmtBlock) {
            val blockBody: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Body)
            val nested: List<AstXmlNode> = xmlChildren(blockBody, AstNodeKind.Stmt)
            if (nested.size() > 0) {
                this.promoteForLoops(blockBody, *nested)
            }
        }
        // The span rewrite is the lowering, not the borrow optimization below: a `for` over
        // a container iterates the span's one iterator machine.
        this.spanForAt(stmts, i)
        if (!bpNoBorrow()) {
            this.promoteForAt(stmts, i)
            this.promotePlaceAt(stmts, i)
            shift = shift + this.hoistSpanAt(container, stmts, i, shift)
        }
        // The for-walk is its own flag, not the borrow rewrite: when the contract holds, the
        // span's own machine lowers as the flat counter walk (impl_specs/for-walk.md); when
        // it does not - or the flag is off - the machine stands, byte for byte.
        if (semaForWalk()) {
            shift = shift + this.forWalkAt(container, stmts, i, shift)
        }
        i++
    }
}

// One statement: the machine declaration a `for` desugars to (`var _sm_forN = c.iterValues()`). Its
// loop follows in the same list, and the promotion is the wrap's name.
fun Analyzer.promoteForAt(stmts: *List<AstXmlNode>, index: Int): Unit {
    val machineDecl: *AstXmlNode = *stmts[index]
    if (xmlKind(machineDecl) != AstNodeCategory.StmtVarDecl) {
        return
    }
    val machineName: Str = xmlAttr(machineDecl, AstNodeAttributeKind.Name)
    if (!semaIsForTemplateName(*machineName)) {
        return
    }
    val init: *AstXmlNode = xmlChildPtr(machineDecl, AstNodeKind.Init)
    if (xmlKind(init) != AstNodeCategory.ExprCall) {
        return
    }
    val callee: *AstXmlNode = xmlChildPtr(init, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprMember
        || xmlAttr(callee, AstNodeAttributeKind.Name) != "iterValues"
    ) {
        return
    }
    val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    val receiverType: AstXmlNode = this.iteratedType(receiver)
    if (xmlIsEmpty(receiverType) || xmlKind(receiverType) == AstNodeCategory.TypeYield) {
        return
    }
    var ptrWrap: Str = "iter"
    if (!this.hasWrap(ptrWrap, receiverType)) {
        this.semaPromoRefuse("promoteFor", machineName, "no pointer wrap for the receiver", machineDecl)
        return
    }
    if (!this.promoteElementDeep(receiverType)) {
        this.semaPromoRefuse("promoteFor", machineName, "element is not deep", machineDecl)
        return
    }
    val loopIndex: Int = this.forLoopIndex(stmts, index)
    if (loopIndex < 0) {
        this.semaPromoRefuse("promoteFor", machineName, "loop not found", machineDecl)
        return
    }
    val loop: *AstXmlNode = *stmts[loopIndex]
    val body: List<AstXmlNode> = xmlChildren(xmlChildPtr(loop, AstNodeKind.Body), AstNodeKind.Stmt)
    val elementName: Str = this.loopElementName(*body, machineName)
    if (elementName == "") {
        this.semaPromoRefuse("promoteFor", machineName, "element binding not found", machineDecl)
        return
    }
    if (!bpLoopReadOnly(*body, *elementName)) {
        this.semaPromoRefuse("promoteFor", machineName, `body writes @elementName`, machineDecl)
        return
    }
    var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    for (*attr in callee.attributes) {
        if (attr.name == AstNodeAttributeKind.Name) {
            attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, "iter"))
        } else {
            var kept: AstNodeAttribute = attr
            attrs.append(kept)
        }
    }
    callee.attributes = attrs
    if (diagOn("sema")) {
        val fileDiag: Str = this.file
        diagTrace("sema", `promoteFor @machineName -> iter (deep element, read-only body) file=@fileDiag`)
    }
}

// Only a `List`/`Array`/`Span` of a deep element is promoted: a user type's `iter`, a receiver
// whose element cannot be named, and a non-deep element are all left as written.
fun Analyzer.promoteElementDeep(receiverType: *AstXmlNode): Bool {
    if (xmlKind(receiverType) != AstNodeCategory.TypeGeneric) {
        return false
    }
    val base: Str = xmlAttr(receiverType, AstNodeAttributeKind.Name)
    if (base != "List" && base != "Array" && base != "Span") {
        return false
    }
    val args: List<AstXmlNode> = xmlChildren(receiverType, AstNodeKind.TypeArg)
    if (args.size() != 1) {
        return false
    }
    return bpDeepElement(*args[0])
}

// The `while` the parser wrote for this machine: it follows the machine's declaration (an index
// declaration may sit between) and its condition is the machine's `advance()`.
fun Analyzer.forLoopIndex(stmts: *List<AstXmlNode>, index: Int): Int {
    var j: Int = index + 1
    var guard: Int = 0
    while (j < stmts.size() && guard < 4) {
        val stmt: *AstXmlNode = *stmts[j]
        if (xmlKind(stmt) == AstNodeCategory.StmtWhile) {
            val cond: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Cond)
            if (xmlKind(cond) == AstNodeCategory.ExprCall && bpMachineStep(xmlChildPtr(cond, AstNodeKind.Callee))) {
                return j
            }
        }
        guard++
        j++
    }
    return -1
}

// The value binding the template wrote first in the loop body: `val x = _sm_item<n>`, the
// slot the machine's step fills.
fun Analyzer.loopElementName(body: *List<AstXmlNode>, machineName: Str): Str {
    for (*stmt in body) {
        val bound: Str = semaForElementBinding(stmt, machineName)
        if (bound != "") {
            return bound
        }
    }
    return ""
}

// The place promotion (impl_specs/for.md, "Auto-promotion", the binding form): a
// `val x = <place>` whose initializer is a member/index chain rooted at a plain name - the
// `val it = r.items[i]` a `while` loop writes, the shape the `for` promotion already
// borrows - becomes the element's *place* when the element is deep and the rest of the
// block only reads it. The value form deep-copies (and, when a `Str` is anywhere in the
// element, allocates) per binding; the place form is one address the block's reads go
// through. `--no-borrow` turns it off with the rest of the rewrite.
fun Analyzer.promotePlaceAt(stmts: *List<AstXmlNode>, index: Int): Unit {
    val decl: *AstXmlNode = *stmts[index]
    if (xmlKind(decl) != AstNodeCategory.StmtVarDecl) {
        return
    }
    if (xmlAttr(decl, AstNodeAttributeKind.IsVar) == "true") {
        return
    }
    val name: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
    if (name == "" || name.startsWith("_sm_")) {
        return
    }
    val init: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Init)
    if (xmlIsEmpty(init)) {
        return
    }
    val initKind: AstNodeCategory = xmlKind(init)
    if (initKind != AstNodeCategory.ExprIndex && initKind != AstNodeCategory.ExprMember) {
        this.semaPromoRefuse("promotePlace", name, "initializer is not a place", decl)
        return
    }
    val root: Str = this.placeRootName(init)
    if (root == "") {
        this.semaPromoRefuse("promotePlace", name, "place root not a plain name", decl)
        return
    }
    val elementType: AstXmlNode = this.iteratedType(init)
    if (xmlIsEmpty(elementType) || !bpDeepElement(elementType)) {
        this.semaPromoRefuse("promotePlace", name, "element is not deep", decl)
        return
    }
    if (index + 1 >= stmts.size()) {
        this.semaPromoRefuse("promotePlace", name, "nothing follows the binding", decl)
        return
    }
    var rest: List<AstXmlNode> = List<AstXmlNode>()
    var j: Int = index + 1
    while (j < stmts.size()) {
        rest.append(*stmts[j])
        j++
    }
    if (!bpPlaceReadOnly(*rest, *name, *root)) {
        this.semaPromoRefuse("promotePlace", name, "the block does not only read it", decl)
        return
    }
    // The declaration's initializer becomes `*(place)` - `*x` is the address of a value,
    // so the binding is the element's place - and the declared type wraps the element in
    // a pointer. The Init child is replaced whole (the node itself is shared with the
    // facts the proof read).
    var place: AstXmlNode = *init
    place.name = AstNodeKind.Operand
    var wrap: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprDeref, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    xmlAddChild(wrap, place)
    wrap.name = AstNodeKind.Init
    var replaced: Bool = false
    var at: Int = 0
    while (at < decl.Children.count()) {
        if (decl.Children[at].name == AstNodeKind.Init) {
            decl.Children[at] = wrap
            replaced = true
            break
        }
        at++
    }
    if (!replaced) {
        xmlAddChild(decl, wrap)
    }

    val typeChild: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Type)
    var pointee: AstXmlNode = elementType
    if (!xmlIsEmpty(typeChild)) {
        pointee = *typeChild
    }
    var pointer: AstXmlNode = semPointerOf(pointee)
    pointer.name = AstNodeKind.Type
    if (xmlIsEmpty(typeChild)) {
        xmlAddChild(decl, pointer)
    } else {
        var swapped: Bool = false
        var atType: Int = 0
        while (atType < decl.Children.count()) {
            if (decl.Children[atType].name == AstNodeKind.Type) {
                decl.Children[atType] = pointer
                swapped = true
                break
            }
            atType++
        }
        if (!swapped) {
            xmlAddChild(decl, pointer)
        }
    }
    if (diagOn("sema")) {
        val fileDiag: Str = this.file
        diagTrace("sema", `promotePlace @name -> *(place) file=@fileDiag`)
    }
}

// The span hoist (impl_specs/typed-il.md's buffer form; impl_specs/for-walk.md, "The
// span binding"): a loop whose body indexes a container - c[i] reads and writes - and
// keeps it storage-stable gets the container's span **bound once in the preheader** -
// `var _sm_span<n>: Span<T> = spanOf(c)` inserted before the `while` - and every `c[i]`
// in the condition and body indexes the slot: one pointer load where every access used
// to re-derive the buffer through the container's inline-or-heap branch (`raw()`,
// src/rtl/containers.hpp). The probes (`tools/_spanprobe/`) measured the old
// declaration-free bet - `spanOf(c)` planted per access, LICM expected to hoist it - and
// it loses: MSVC hoists neither the per-access `set(&temp)` shape nor even one
// per-iteration derivation, and binding once is ~1.6x on the blur kernel, reaching the
// flat-pointer row's speed with the loads still masked.
//
// A name root's binding is sound under the existing storage-stability proof (a value's
// buffer moves only through the rebind, the escape, or the mutating call it refuses). A
// *pointer* root - `dst[i] = v` over a `*Str` parameter, the scan-kernel store - can
// alias anything, so its binding additionally needs the loop to be **immobile**: no call
// to a growing name on any receiver (`bpGrowsNames`, the `grows` marks closed over the
// bodies), and no write through a deref (`*x = ...` rebinds a pointee and drops the
// buffer it had). A pointer root that cannot prove immobility keeps the declaration-free
// rewrite exactly as it was - no regression, just no binding.
//
// Element writes are stable, which is what a scan kernel dst[i] = v needs; a
// mutates-marked callee on another named receiver is trusted. A yielding body is the
// machine pass own territory, and `this` is the receiver, not a local container -
// neither hoists. --no-borrow turns it off with the rest.
var semaSpanHoistId: Int = 0

// Whether nothing under `node` can move a buffer: no growing callee (the `grows` marks
// and their transitive closure - whatever receiver it is on), and no assignment through
// a deref. The pointer-root binding's extra gate.
fun semaSpanImmobile(node: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.StmtAssign) {
        val target: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Target)
        if (xmlKind(target) == AstNodeCategory.ExprDeref) {
            return false
        }
    }
    if (kind == AstNodeCategory.ExprCall) {
        val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
        val ck: AstNodeCategory = xmlKind(callee)
        if (ck == AstNodeCategory.ExprName || ck == AstNodeCategory.ExprMember) {
            if (bpGrowsNames.has(xmlAttr(callee, AstNodeAttributeKind.Name))) {
                return false
            }
        }
    }
    for (*child in node.Children) {
        if (!semaSpanImmobile(child)) {
            return false
        }
    }
    return true
}

// `var _sm_span<n>: <spanType> = <conversion>(root)` - the binding, built for insertion
// before the loop. The declared type is the conversion call's own inferred type (the
// call-site-bound `Span<...>`, the for-walk slot's rule); the Type child stays empty
// when that type cannot be named, and the caller keeps the declaration-free rewrite.
fun Analyzer.semaSpanBinding(
    root: Str, conversion: Str, rootType: AstXmlNode, line: Int, column: Int
): AstXmlNode {
    semaSpanHoistId++
    val name: Str = "_sm_span" + semaSpanHoistId.toString()
    var init: AstXmlNode = semaSpanBuffer(root, conversion, line, column, "")
    var spanType: AstXmlNode = this.exprType(*init)
    if (xmlIsEmpty(spanType)) {
        // A value-rooted conversion (`spanOf(vals)` over a `List<Int>` name) does not
        // unify its `T` through the inferred borrow for `exprType`'s plain-call return;
        // the span's own element answer names the type directly (`Span<E>`, `E` the
        // container's - a raw type parameter inside a generic body is in scope where the
        // binding lives).
        val element: AstXmlNode = this.semaSpanElement(rootType)
        if (!xmlIsEmpty(element)) {
            var genericAttrs: List<AstNodeAttribute> = semaWalkPos(line, column)
            genericAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Span"))
            spanType = AstXmlNode(
                AstNodeKind.Type, AstNodeCategory.TypeGeneric, genericAttrs, Array<AstXmlNode>()
            )
            var argNode: AstXmlNode = element
            argNode.name = AstNodeKind.TypeArg
            xmlAddChild(spanType, argNode)
        }
    }
    var attrs: List<AstNodeAttribute> = semaWalkPos(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, name))
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.IsVar, "true"))
    var decl: AstXmlNode = AstXmlNode(
        AstNodeKind.Stmt, AstNodeCategory.StmtVarDecl, attrs, Array<AstXmlNode>()
    )
    if (!xmlIsEmpty(spanType)) {
        var typeNode: AstXmlNode = spanType
        typeNode.name = AstNodeKind.Type
        xmlAddChild(decl, typeNode)
    }
    var initChild: AstXmlNode = init
    initChild.name = AstNodeKind.Init
    xmlAddChild(decl, initChild)
    return decl
}

// The slot name of a built binding (the rewrite's target): the `Name` attribute the
// builder recorded.
fun semaSpanBindingName(decl: *AstXmlNode): Str {
    return xmlAttr(decl, AstNodeAttributeKind.Name)
}

fun Analyzer.hoistSpanAt(
    container: *AstXmlNode, stmts: *List<AstXmlNode>, index: Int, shift: Int
): Int {
    var inserted: Int = 0
    val loop: *AstXmlNode = *stmts[index]
    if (xmlKind(loop) != AstNodeCategory.StmtWhile) {
        return 0
    }
    val cond: *AstXmlNode = xmlChildPtr(loop, AstNodeKind.Cond)
    val bodyNode: *AstXmlNode = xmlChildPtr(loop, AstNodeKind.Body)
    if (xmlIsEmpty(bodyNode)) {
        return 0
    }
    val body: List<AstXmlNode> = xmlChildren(bodyNode, AstNodeKind.Stmt)
    if (body.size() == 0) {
        return 0
    }
    if (semaBodyYields(bodyNode)) {
        return 0
    }
    var roots: List<Str> = List<Str>()
    semaSpanCollectIndexRoots(*cond, *roots)
    for (*stmt in body) {
        semaSpanCollectIndexRoots(stmt, *roots)
    }
    for (*root in roots) {
        if (root.startsWith("_sm_") || root == "this" || bpStaticNames.has(root)) {
            this.semaPromoRefuse("hoistSpan", root, "template, receiver or static", loop)
            continue
        }
        var rootExpr: AstXmlNode = AstXmlNode(
            AstNodeKind.Expr, AstNodeCategory.ExprName, List<AstNodeAttribute>(), Array<AstXmlNode>()
        )
        rootExpr.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, root))
        // The syntactic gates run before the type question: a root the loop's own body
        // re-creates (`var counts = ...` inside the body, re-bound every iteration) is
        // refused here for the reason that is true of it, not as `type unknown` - the name
        // is a body-local, and the pass that checks this loop runs after its scope popped.
        var stable: Bool = bpSpanStableNode(*cond, root)
        var at: Int = 0
        while (stable && at < body.size()) {
            stable = bpSpanStableNode(body[at], root)
            at++
        }
        if (!stable) {
            this.semaPromoRefuse("hoistSpan", root, "storage not stable in the loop", loop)
            continue
        }
        var placeCtx: Bool = semaSpanPlaceContext(*cond, root, false)
        var stmtAt: Int = 0
        while (!placeCtx && stmtAt < body.size()) {
            placeCtx = semaSpanPlaceContext(body[stmtAt], root, false)
            stmtAt++
        }
        if (placeCtx) {
            this.semaPromoRefuse("hoistSpan", root, "index read under a deref", loop)
            continue
        }
        val rootType: AstXmlNode = this.exprType(rootExpr)
        if (xmlIsEmpty(rootType)) {
            this.semaPromoRefuse("hoistSpan", root, "type unknown", loop)
            continue
        }
        val conversion: Str = this.spanConversion(rootType)
        if (conversion == "") {
            this.semaPromoRefuse("hoistSpan", root, "no span view", loop)
            continue
        }
        // The binding decision. A pointer (or handle) root can alias storage no proof in
        // this body sees, so its span may be bound once only when the whole loop is
        // immobile - no growing call anywhere, no write through a deref. A name root
        // needs nothing beyond the stability proof above: a value's buffer moves only
        // through the rebind, the escape, or the mutating call that proof refuses.
        val rootKind: AstNodeCategory = xmlKind(rootType)
        val pointerRoot: Bool = rootKind == AstNodeCategory.TypePointer
            || rootKind == AstNodeCategory.TypeReference
        var bind: Bool = true
        if (pointerRoot) {
            bind = semaSpanImmobile(*cond)
            var immobileAt: Int = 0
            while (bind && immobileAt < body.size()) {
                bind = semaSpanImmobile(body[immobileAt])
                immobileAt++
            }
            if (!bind) {
                this.semaPromoRefuse(
                    "hoistSpan", root, "pointer root: loop not immobile (grows call or deref write)", loop
                )
            }
        }
        if (bind) {
            val line: Int = xmlLine(*loop)
            val column: Int = xmlColumn(*loop)
            val binding: AstXmlNode = this.semaSpanBinding(root, conversion, rootType, line, column)
            if (xmlIsEmpty(xmlChildPtr(*binding, AstNodeKind.Type))) {
                // The span type could not be named for this site: keep the per-access
                // rewrite rather than a binding the checker cannot type.
                this.semaPromoRefuse("hoistSpan", root, "binding type unknown", loop)
                bind = false
            } else {
                // The insert goes through the tree's own container (`forWalkAt`'s rule:
                // the `stmts` list is a copy, so only a container insert lands), before
                // the loop, accounted in the caller's `shift`.
                semaStmtInsertBefore(container, index + shift, binding)
                val slot: Str = semaSpanBindingName(*binding)
                this.semaSpanRewrite(*cond, root, conversion, slot)
                for (*stmt in body) {
                    this.semaSpanRewrite(stmt, root, conversion, slot)
                }
                inserted++
                if (diagOn("sema")) {
                    val fileDiag: Str = this.file
                    diagTrace("sema", `hoistSpan @root -> @conversion bound @slot file=@fileDiag`)
                }
                continue
            }
        }
        // The declaration-free rewrite: every c[i] becomes spanOf(c).ptr[i] in place,
        // correct by construction (no injected declaration to place or reorder), typed by
        // the existing rules (the call is Span<T>, the member *T, the index T) - the
        // pointer-root fallback and the refused-binding path both land here.
        this.semaSpanRewrite(*cond, root, conversion, "")
        for (*stmt in body) {
            this.semaSpanRewrite(stmt, root, conversion, "")
        }
        if (diagOn("sema")) {
            val fileDiag: Str = this.file
            diagTrace("sema", `hoistSpan @root -> @conversion file=@fileDiag`)
        }
    }
    return inserted
}

fun semaBodyYields(node: *AstXmlNode): Bool {
    if (xmlKind(node) == AstNodeCategory.StmtYield) {
        return true
    }
    for (*child in node.Children) {
        if (semaBodyYields(child)) {
            return true
        }
    }
    return false
}

// The names indexed directly in `node` (c[i], any depth): the hoist candidates.
// Whether any `root[i]` read under `node` sits in a *place* context - under a `*` or an
// `&`: the hoist's rewrite turns the index into a member of a span view
// (`spanOf(c).ptr[i]`), and a chain rooted at a call is not a place the IL can address,
// so the deref would materialize a copy and address the copy (`tgSuite`'s module loop:
// the drop wrote the copy, not the tree). A root like this is refused - the hoist is an
// optimization, and a shape it cannot spell stays unhoisted.
fun semaSpanPlaceContext(node: AstXmlNode, root: Str, underPlace: Bool): Bool {
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.ExprIndex && underPlace) {
        val receiver: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Receiver)
        if (xmlKind(receiver) == AstNodeCategory.ExprName
            && xmlAttr(receiver, AstNodeAttributeKind.Name) == root
        ) {
            return true
        }
    }
    val childPlace: Bool = underPlace
        || kind == AstNodeCategory.ExprDeref
        || kind == AstNodeCategory.ExprRef
    for (*child in node.Children) {
        if (semaSpanPlaceContext(child, root, childPlace)) {
            return true
        }
    }
    return false
}

fun semaSpanCollectIndexRoots(node: AstXmlNode, roots: *List<Str>): Unit {
    if (xmlKind(node) == AstNodeCategory.ExprIndex) {
        val receiver: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Receiver)
        if (xmlKind(receiver) == AstNodeCategory.ExprName) {
            val name: Str = xmlAttr(receiver, AstNodeAttributeKind.Name)
            if (name != "" && !roots.contains(name)) {
                roots.append(name)
            }
        }
    }
    for (*child in node.Children) {
        semaSpanCollectIndexRoots(child, roots)
    }
}



// One container accesses rewritten in place: every c[i] under `node` keeps its own index
// and only the receiver becomes the span name; the receiver of a `set` call follows too
// (c[i] = v on a Str is c.set(i, v), the parser operator rewrite).
fun Analyzer.semaSpanRewrite(node: *AstXmlNode, root: Str, conversion: Str, slot: Str): Unit {
    var buffer: AstXmlNode = semaSpanBuffer(root, conversion, xmlLine(node), xmlColumn(node), slot)
    if (xmlKind(node) == AstNodeCategory.ExprIndex) {
        var at: Int = 0
        while (at < node.Children.count()) {
            val receiver: AstXmlNode = node.Children[at]
            if (receiver.name == AstNodeKind.Receiver
                && xmlKind(receiver) == AstNodeCategory.ExprName
                && xmlAttr(receiver, AstNodeAttributeKind.Name) == root
            ) {
                // The buffer takes the seat *and the role*: a node without `Receiver` is
                // invisible to `xmlChildPtr`, and the extractor would lower an index with
                // no receiver at all (the typing edge the v3 stash stalled on).
                buffer.name = AstNodeKind.Receiver
                node.Children[at] = buffer
                break
            }
            at++
        }
    }
    if (xmlKind(node) == AstNodeCategory.ExprCall) {
        val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
        if (xmlKind(callee) == AstNodeCategory.ExprMember
            && xmlAttr(callee, AstNodeAttributeKind.Name) == "set"
        ) {
            val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
            if (xmlKind(receiver) == AstNodeCategory.ExprName
                && xmlAttr(receiver, AstNodeAttributeKind.Name) == root
            ) {
                var second: AstXmlNode = semaSpanBuffer(root, conversion, xmlLine(node), xmlColumn(node), slot)
                second.name = AstNodeKind.Receiver
                var swapped: Bool = false
                var atC: Int = 0
                while (atC < callee.Children.count()) {
                    if (callee.Children[atC].name == AstNodeKind.Receiver) {
                        callee.Children[atC] = second
                        swapped = true
                        break
                    }
                    atC++
                }
                if (!swapped) {
                    xmlAddChild(callee, second)
                }
            }
        }
    }
    for (*child in node.Children) {
        this.semaSpanRewrite(child, root, conversion, slot)
    }
}

// The buffer expression every index in the loop reads through: `spanOf(root)` - the
// emitter spells the span index through its pointer itself (CgCall, IlEmit) - or, when a
// binding was inserted, the slot's name (a fresh node per site; the tree shares nothing
// between uses).
fun semaSpanBuffer(root: Str, conversion: Str, line: Int, column: Int, slot: Str): AstXmlNode {
    if (slot != "") {
        return semaWalkNameExpr(slot, line, column)
    }
    var callAttrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    callAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, conversion))
    callAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()))
    callAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, column.toString()))
    var callee: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprName, callAttrs, Array<AstXmlNode>()
    )
    callee.name = AstNodeKind.Callee
    var rootAttrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    rootAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, root))
    rootAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()))
    rootAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, column.toString()))
    var rootExpr: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprName, rootAttrs, Array<AstXmlNode>()
    )
    rootExpr.name = AstNodeKind.Arg
    var call: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprCall, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    call.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()))
    call.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Column, column.toString()))
    xmlAddChild(call, callee)
    xmlAddChild(call, rootExpr)
    return call
}

// The plain name a member/index place chain is rooted at, or "" when the expression is
// not a place: every link must be a field read or an index, and the root a name.
fun Analyzer.placeRootName(place: *AstXmlNode): Str {
    var walk: *AstXmlNode = place
    var guard: Int = 0
    while (guard < 32) {
        guard++
        val kind: AstNodeCategory = xmlKind(walk)
        if (kind == AstNodeCategory.ExprName) {
            return xmlAttr(walk, AstNodeAttributeKind.Name)
        }
        if (kind == AstNodeCategory.ExprMember || kind == AstNodeCategory.ExprIndex) {
            walk = xmlChildPtr(walk, AstNodeKind.Receiver)
            if (xmlIsEmpty(walk)) {
                return ""
            }
            continue
        }
        return ""
    }
    return ""
}
