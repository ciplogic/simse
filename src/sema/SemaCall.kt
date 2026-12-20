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
    // A literal is the oracle's rule (a wide integer is an `Int64`, ...): asked here
    // because `exprType` does not take the numeric and boolean kinds.
    if (kind == AstNodeCategory.ExprIntLit || kind == AstNodeCategory.ExprFloatLit
        || kind == AstNodeCategory.ExprBoolLit || kind == AstNodeCategory.ExprStrLit
    ) {
        return this.oracleType(arg)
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
//
// Which expression kinds the checker asks about is its own question; no rule for a kind
// lives here. Each is typed by the one oracle, `SemInfer.infer` (`oracleType`,
// impl_specs/linear-form-plan.md, step 7), against the checker's own scopes.
fun Analyzer.exprType(expr: *AstXmlNode): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(expr)
    if (kind == AstNodeCategory.ExprName
        || kind == AstNodeCategory.ExprStrLit
        || kind == AstNodeCategory.ExprCharLit
        || kind == AstNodeCategory.ExprDeref
        || kind == AstNodeCategory.ExprRef
        || kind == AstNodeCategory.ExprMember
        || kind == AstNodeCategory.ExprCall
    ) {
        return this.oracleType(expr)
    }
    return xmlEmptyNode()
}

// One expression's type from the single oracle (`semTypeOfExpr`): the checker's scopes,
// outermost first so an inner binding wins, are its frame - `this` included, as the
// binding the checker declared for it. The frame is flattened once per scope change, not
// per question (`oracleNames`). The facts are the file's (`buildOracleFacts`).
fun Analyzer.oracleType(expr: *AstXmlNode): AstXmlNode {
    if (this.oracleNamesStale) {
        this.oracleNames = Dictionary<Str, AstXmlNode>()
        var i: Int = 0
        while (i < this.scopes.size()) {
            val scope: *Dictionary<Str, ValueBinding> = *this.scopes[i]
            val keys: List<Str> = scope.keys()
            for (key in keys) {
                val bound: Opt<ValueBinding> = scope.get(key)
                if (bound.hasValue()) {
                    this.oracleNames.insert(key, bound.value().type)
                }
            }
            i++
        }
        this.oracleNamesStale = false
    }
    // `this`: the binding's type where the checker gave it one.
    var selfType: AstXmlNode = xmlEmptyNode()
    val thisBinding: Opt<ValueBinding> = this.lookupValue("this")
    if (thisBinding.hasValue()) {
        selfType = thisBinding.value().type
    }
    // The type parameters in scope (the class's, the function's).
    var typeParams: List<Str> = List<Str>()
    for (*typeScope in this.typeScopes) {
        for (visible in *typeScope) {
            typeParams.append(visible)
        }
    }
    val ctx: SemBody = SemBody(
        xmlEmptyNode(), typeParams, selfType, xmlEmptyNode(),
        List<Str>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>()
    )
    return semTypeOfExpr(expr, *this.oracleFacts, *ctx, *this.oracleNames)
}

// The element a machine hands out: the `Inner` of its `..T`, as a value type.
fun Analyzer.semaYieldElement(machine: AstXmlNode): AstXmlNode {
    val inner: AstXmlNode = xmlChild(machine, AstNodeKind.Inner)
    if (xmlIsEmpty(inner)) {
        return xmlEmptyNode()
    }
    return semReRole(inner, AstNodeKind.Type)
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

// A `..element` node for the checker's own bindings. The C++ class is named by
// `semMachineType` at the call site; the checker only needs the element type.
fun semMachineOfElement(element: AstXmlNode): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypeYield, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    xmlAddChild(node, semReRole(element, AstNodeKind.Inner))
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
// the template's stamp on the declaration is the marker, and something is iterable when
// that wrap resolves. Reporting here names the user's line rather than the generated
// statement.
fun Analyzer.checkForIterable(stmt: *AstXmlNode): Unit {
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlIsEmpty(init) || !semaIsForMachine(stmt)) {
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
    if (!semaIsForMachine(machineDecl)) {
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
    // wrap and the loop are untouched, so only the iterated expression changes. A counted
    // reference is read through first (`semaSpanArgument`).
    var conversionName: AstXmlNode = AstXmlNode(
        AstNodeKind.Callee, AstNodeCategory.ExprName, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    conversionName.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Name, conversion))
    var call: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprCall, List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    xmlAddChild(call, conversionName)
    var argument: AstXmlNode = semaSpanArgument(
        *receiver, receiverType, xmlLine(receiver), xmlColumn(receiver)
    )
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

// ---- helpers of the `for` rewrites and the span hoist ---------------------------------------
//
// The `for` template's element binding, read by the `for` promotion and by the lowering's
// last pass; the insert the span hoist makes before its loop; a renamed node's `Name`; a
// named expression with a position. The for-walk itself is made on the linear form
// (src/linear/ForWalkIl.kt, impl_specs/for-walk.md).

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

// The `for` template's element binding: `val x = _sm_item<n>`, the slot its machine's step
// fills (ParserStmt.parseFor). The binding's name when `stmt` is the one for `machineName`
// and still reads the slot by name, empty when it is not - the one definition of the shape
// the `for` promotion reads. The template stamps the binding (`ForTemplate`, `ForMachine`).
fun semaForElementBinding(stmt: *AstXmlNode, machineName: Str): Str {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return ""
    }
    if (xmlAttr(stmt, AstNodeAttributeKind.ForTemplate) != "binding") {
        return ""
    }
    if (xmlAttr(stmt, AstNodeAttributeKind.ForMachine) != machineName) {
        return ""
    }
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlKind(init) != AstNodeCategory.ExprName) {
        return ""
    }
    return xmlAttr(stmt, AstNodeAttributeKind.Name)
}

// The `for` template's element binding in its *machine* form - `val x = _sm_item<n>`, the
// initializer naming the out slot itself - answers that slot's name, empty for any other
// statement. What reads it is the lowering's last pass, which folds the binding into its
// slot (`linMergeForElements`, impl_specs/linear-form-plan.md step 6). The template
// stamps the binding (`ForTemplate = "binding"`); a binding whose initializer was
// rewritten - the pointer wrap's, an index or a place - is no longer this shape.
fun semaForElementSlot(stmt: *AstXmlNode): Str {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return ""
    }
    if (xmlAttr(stmt, AstNodeAttributeKind.ForTemplate) != "binding") {
        return ""
    }
    val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
    if (xmlKind(init) != AstNodeCategory.ExprName) {
        return ""
    }
    return xmlAttr(init, AstNodeAttributeKind.Name)
}

// `fresh` into a statement container, before the `index`-th `Stmt` child (`index` < 0
// prepends): the span binding's insert, in front of its loop. The container's Children block
// is rebuilt whole; the `Stmt` count matches the statement list the caller walked, in order.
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

// The node's `Name` attribute, swapped.
fun semaRenameNode(node: *AstXmlNode, name: Str): Unit {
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

// Every plain name under `node` that reads `from` reads `to` instead.
fun semaRenameAll(node: *AstXmlNode, from: Str, to: Str): Unit {
    if (xmlKind(node) == AstNodeCategory.ExprName
        && xmlAttr(node, AstNodeAttributeKind.Name) == from
    ) {
        semaRenameNode(node, to)
    }
    for (*child in node.Children) {
        semaRenameAll(child, from, to)
    }
}

// A position as a node's attributes carry it, and a plain name expression with that
// position: a fresh node per site - the tree shares nothing between uses.
fun semaPosAttrs(line: Int, column: Int): List<AstNodeAttribute> {
    var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, line.toString()))
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, column.toString()))
    return attrs
}

fun semaNameExpr(text: Str, line: Int, column: Int): AstXmlNode {
    var attrs: List<AstNodeAttribute> = semaPosAttrs(line, column)
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, text))
    return AstXmlNode(AstNodeKind.Expr, AstNodeCategory.ExprName, attrs, Array<AstXmlNode>())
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

// The type of what a `for` iterates: a name, a handle read through explicitly, a literal,
// a field read (`this.functions`, `box.items`), an indexed element (`lists[0]`), a member
// call (`xs.toArray()`), a type construction, or a declared function's return type. Unknown
// stays silent.
//
// Like `exprType`, the kinds are the checker's question and the answer is the oracle's:
// the literal, index and plain-call kinds are the ones this question adds
// (`impl_specs/linear-form-plan.md`, step 7).
fun Analyzer.iteratedType(expr: *AstXmlNode): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(expr)
    if (kind == AstNodeCategory.ExprName
        || kind == AstNodeCategory.ExprDeref
        || kind == AstNodeCategory.ExprRef
        || kind == AstNodeCategory.ExprIntLit
        || kind == AstNodeCategory.ExprStrLit
        || kind == AstNodeCategory.ExprMember
        || kind == AstNodeCategory.ExprIndex
        || kind == AstNodeCategory.ExprCall
    ) {
        return this.oracleType(expr)
    }
    return xmlEmptyNode()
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
    // bindings): every insert moves the container slot of every later statement in this
    // list.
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
    if (!semaIsForMachine(machineDecl)) {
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

// `--span-hoist`: the binding is the linear form's (`ilSpanHoistUnit`,
// src/linear/SpanHoistIl.kt) and the pass above answers nothing - the two never both
// apply, so a root is rewritten once. Off, this pass is the binding. The switch lives
// here because linear reads it and sema does not import linear.
var semaSpanHoistIlFlag: Bool = false

fun semaSpanHoistIl(): Bool {
    return semaSpanHoistIlFlag
}

fun semaSetSpanHoistIl(value: Bool): Unit {
    semaSpanHoistIlFlag = value
}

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
// call-site-bound `Span<...>`); the Type child stays empty
// when that type cannot be named, and the caller keeps the declaration-free rewrite.
fun Analyzer.semaSpanBinding(
    root: Str, conversion: Str, rootType: AstXmlNode, line: Int, column: Int
): AstXmlNode {
    semaSpanHoistId++
    val name: Str = "_sm_span" + semaSpanHoistId.toString()
    val reference: Bool = xmlKind(rootType) == AstNodeCategory.TypeReference
    var init: AstXmlNode = semaSpanBuffer(root, conversion, line, column, "", reference)
    var spanType: AstXmlNode = this.exprType(*init)
    if (xmlIsEmpty(spanType)) {
        // The oracle binds a value-rooted conversion's `T` from its argument, so this is
        // the rare shape it cannot name; the span's own element answer names the type
        // directly (`Span<E>`, `E` the container's - a raw type parameter inside a generic
        // body is in scope where the binding lives).
        val element: AstXmlNode = semWrapElement(this.semaReceiverOuter(rootType))
        if (!xmlIsEmpty(element)) {
            var genericAttrs: List<AstNodeAttribute> = semaPosAttrs(line, column)
            genericAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, "Span"))
            spanType = AstXmlNode(
                AstNodeKind.Type, AstNodeCategory.TypeGeneric, genericAttrs, Array<AstXmlNode>()
            )
            var argNode: AstXmlNode = element
            argNode.name = AstNodeKind.TypeArg
            xmlAddChild(spanType, argNode)
        }
    }
    var attrs: List<AstNodeAttribute> = semaPosAttrs(line, column)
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
    if (semaSpanHoistIl()) {
        // The binding is the linear form's own (`--span-hoist`).
        return 0
    }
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
                val slot: Str = semaSpanBindingName(*binding)
                val reference: Bool = xmlKind(rootType) == AstNodeCategory.TypeReference
                var rewritten: Int = this.semaSpanRewrite(*cond, root, conversion, slot, reference, true)
                for (*stmt in body) {
                    rewritten += this.semaSpanRewrite(stmt, root, conversion, slot, reference, true)
                }
                if (rewritten == 0) {
                    // Every read of the root is a place and stayed on the container
                    // (semaSpanRewrite): nothing would read the span, so none is bound. The
                    // proof held - the trace below is the decision's, for the form's
                    // classifier to equal, and the form's rewrite does bind here: an index
                    // address on a span *is* the element's on the form.
                    if (diagOn("sema")) {
                        val fileDiag: Str = this.file
                        val lineDiag: Str = semaTraceLine(loop)
                        diagTrace("sema", `hoistSpan @root -> @conversion bound @slot file=@fileDiag line=@lineDiag`)
                    }
                    continue
                }
                // The insert goes through the tree's own container (the `stmts` list is a
                // copy, so only a container insert lands), before the loop, accounted in
                // the caller's `shift`.
                semaStmtInsertBefore(container, index + shift, binding)
                inserted++
                if (diagOn("sema")) {
                    val fileDiag: Str = this.file
                    val lineDiag: Str = semaTraceLine(loop)
                    diagTrace("sema", `hoistSpan @root -> @conversion bound @slot file=@fileDiag line=@lineDiag`)
                }
                continue
            }
        }
        // The declaration-free rewrite: every c[i] that is read becomes spanOf(c)[i] in
        // place, correct by construction (no injected declaration to place or reorder),
        // typed by the existing rules (the call is Span<T>, the index T) - the pointer-root
        // fallback and the refused-binding path both land here. An index that is a base
        // stays on the container here too, as under a binding.
        val reference: Bool = xmlKind(rootType) == AstNodeCategory.TypeReference
        this.semaSpanRewrite(*cond, root, conversion, "", reference, true)
        for (*stmt in body) {
            this.semaSpanRewrite(stmt, root, conversion, "", reference, true)
        }
        if (diagOn("sema")) {
            val fileDiag: Str = this.file
            val lineDiag: Str = semaTraceLine(loop)
            diagTrace("sema", `hoistSpan @root -> @conversion file=@fileDiag line=@lineDiag`)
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



// One container accesses rewritten in place: every c[i] under `node` that is *read* keeps
// its own index and only the receiver becomes the span name; the receiver of a `set` call
// follows too (c[i] = v on a Str is c.set(i, v), the parser operator rewrite).
//
// An index that is a *base* - the receiver of a member or of an index, the operand of a
// deref (the author's `*`, the place promotion's), a call's argument - stays on the
// container. On the span it would be `span[i]`, which the language defines as the getter's
// value (specs/functions.md), so the store through the element (`c[i].tag = v`) reached a
// copy of it and was lost, and a field reached through it was a copy's; and an argument a
// `*T` parameter takes the address of (`convertArgument`) was the copy's address, handed to
// a callee that may keep it. An argument read whole is a copy from the container as from
// the span, so nothing is lost by leaving it. Answers how many receivers were replaced:
// zero when every read is a base, and then the binding would be a dead one.
fun Analyzer.semaSpanRewrite(
    node: *AstXmlNode, root: Str, conversion: Str, slot: Str, reference: Bool, asRead: Bool
): Int {
    var rewritten: Int = 0
    var buffer: AstXmlNode = semaSpanBuffer(root, conversion, xmlLine(node), xmlColumn(node), slot, reference)
    if (asRead && xmlKind(node) == AstNodeCategory.ExprIndex) {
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
                rewritten++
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
                var second: AstXmlNode = semaSpanBuffer(
                    root, conversion, xmlLine(node), xmlColumn(node), slot, reference
                )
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
                rewritten++
            }
        }
    }
    for (*child in node.Children) {
        val base: Bool = child.name == AstNodeKind.Receiver
            || (child.name == AstNodeKind.Arg && xmlKind(node) == AstNodeCategory.ExprCall)
            || (child.name == AstNodeKind.Operand && xmlKind(node) == AstNodeCategory.ExprDeref)
        rewritten += this.semaSpanRewrite(child, root, conversion, slot, reference, !base)
    }
    return rewritten
}

// `*expression`: the address of what the expression denotes. On a counted reference it is
// the box's raw pointer (`specs/memory-model.md`, "Expression semantics").
fun semaDerefOf(operand: AstXmlNode, line: Int, column: Int): AstXmlNode {
    var inner: AstXmlNode = operand
    inner.name = AstNodeKind.Operand
    var attrs: List<AstNodeAttribute> = semaPosAttrs(line, column)
    var deref: AstXmlNode = AstXmlNode(
        AstNodeKind.Expr, AstNodeCategory.ExprDeref, attrs, Array<AstXmlNode>()
    )
    xmlAddChild(deref, inner)
    return deref
}

// The argument a span conversion takes for a container: the expression itself, or - when
// the container is a counted reference - `*expression`. The conversions take a raw pointer
// (`spanOf(items: *List<T>)`), and a `&T` argument is not read through for a `*T` parameter
// (`specs/memory-model.md`, "Automatic dereference"): the inference cannot name `T` from
// it, and a `for` over one or a loop indexing one did not compile - `cannot infer type
// parameter 'T' of 'spanOf'`.
fun semaSpanArgument(
    argument: AstXmlNode, receiverType: AstXmlNode, line: Int, column: Int
): AstXmlNode {
    if (xmlKind(receiverType) != AstNodeCategory.TypeReference) {
        return argument
    }
    return semaDerefOf(argument, line, column)
}

// The buffer expression every index in the loop reads through: `spanOf(root)` - the
// emitter spells the span index through its pointer itself (CgCall, IlEmit) - or, when a
// binding was inserted, the slot's name (a fresh node per site; the tree shares nothing
// between uses).
fun semaSpanBuffer(
    root: Str, conversion: Str, line: Int, column: Int, slot: Str, reference: Bool
): AstXmlNode {
    if (slot != "") {
        return semaNameExpr(slot, line, column)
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
    if (reference) {
        rootExpr = semaDerefOf(rootExpr, line, column)
    }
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
