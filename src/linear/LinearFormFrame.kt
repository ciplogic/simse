// LinearFormFrame.kt
//
// `IlExtractor`'s frame and tables: slots, types, methods, labels, the type context, and
// `buildFrame`/`run`. Extension methods on `IlExtractor` (LinearForm.kt).

package linear

import compiler

import common
import sema

fun IlExtractor.addVar(name: *Str, typeText: *Str, kind: IlVarKind, typeNode: *AstXmlNode): Int {
    this.out.vars.append(IlVar(name, this.typeIndex(typeText, typeNode), kind))
    this.sourceNames.append("")
    this.varAt.insert(name, this.out.vars.size() - 1)
    // An argument is in scope from the body's first statement; a local is bound by the
    // statement that declares it (`lowerDecl`), after its initializer is read.
    if (kind == IlVarKind.Argument) {
        this.bindName(name, this.out.vars.size() - 1)
    }
    // The frame the type questions read is kept in place: it is only ever appended to.
    this.frameAdd(name, typeNode)
    return this.out.vars.size() - 1
}

// Give a slot a type after the fact: a list literal's destination knows the type it is
// building even when the position would only have inferred it.
fun IlExtractor.setSlotType(slot: Int, typeNode: AstXmlNode): Unit {
    if (slot < 0 || slot >= this.out.vars.size() || xmlIsEmpty(typeNode)) {
        return
    }
    this.out.vars[slot].typeIndex = this.typeIndex(ilTypeText(typeNode), typeNode)
    this.frameAdd(this.out.vars[slot].name, typeNode)
}

// The type table: text for the dump, the node for a backend. The first node for a text wins.
fun IlExtractor.typeIndex(text: *Str, node: *AstXmlNode): Int {
    val found: *Int = this.typeAt.getPtr(text)
    if (found != null) {
        val index: Int = *found
        if (!xmlIsEmpty(node) && index < this.out.typeNodes.size()) {
            val existing: *AstXmlNode = *this.out.typeNodes[index]
            if (xmlIsEmpty(existing)) {
                this.out.typeNodes[index] = node
            }
        }
        return index
    }
    this.out.types.append(text)
    this.out.typeNodes.append(node)
    this.typeAt.insert(text, this.out.types.size() - 1)
    return this.out.types.size() - 1
}

fun IlExtractor.typeIndexText(text: *Str): Int {
    return this.typeIndex(text, xmlEmptyNode())
}

fun IlExtractor.poolIndex(text: *Str): Int {
    val found: *Int = this.poolAt.getPtr(text)
    if (found != null) {
        return * found
    }
    this.out.pool.append(text)
    this.poolAt.insert(text, this.out.pool.size() - 1)
    return this.out.pool.size() - 1
}

fun IlExtractor.labelIndex(name: *Str): Int {
    val found: *Int = this.labelAt.getPtr(name)
    if (found != null) {
        return * found
    }
    this.out.labels.append(name)
    this.labelAt.insert(name, this.out.labels.size() - 1)
    return this.out.labels.size() - 1
}

// A method's identity is its name, kind, static base and argument types, so the same name
// over two receivers is two entries. The write mask, grows mark, out-place positions,
// surface and resolved declaration ride the key: two calls answering the same shape under
// different facts must not share a record.
fun IlExtractor.methodIndex(
    name: *Str, kind: IlMethodKind, staticBase: Int, returnType: Int, valueType: Int,
    argTypes: *List<Int>, recvIsValue: Bool, packageName: Str, symbol: Str, writes: Str,
    grows: Bool, places: Str, surface: IlCallSurface, declAt: Int, nativeAt: Int,
    nativeRecvHandle: Bool, unplaced: Bool
): Int {
    var key: Str = name + "|" + ilMethodKindText(kind) + "|" + ilIntText(staticBase) + "|" + packageName
    key = key + "|" + symbol
    for (argType in argTypes) {
        key = key + "|" + ilIntText(argType)
    }
    key = key + "|" + writes
    if (grows) {
        key = key + "|g"
    }
    if (!places.isEmpty()) {
        key = key + "|p:" + places
    }
    if (surface != IlCallSurface.Declared) {
        key = key + "|s:" + ilIntText(surface.toInt())
    }
    if (declAt >= 0) {
        key = key + "|d:" + ilIntText(declAt)
    }
    if (nativeAt >= 0) {
        key = key + "|n:" + ilIntText(nativeAt)
    }
    if (nativeRecvHandle) {
        key = key + "|rh"
    }
    if (unplaced) {
        key = key + "|u"
    }
    if (valueType >= 0 && valueType != returnType) {
        key = key + "|v:" + ilIntText(valueType)
    }
    val found: *Int = this.methodAt.getPtr(key)
    if (found != null) {
        return * found
    }
    this.out.methods.append(
        IlMethod(
            name, kind, argTypes.size(), staticBase, returnType, valueType, argTypes, packageName,
            recvIsValue, symbol, writes, grows, places, surface, declAt, nativeAt, nativeRecvHandle,
            unplaced
        )
    )
    this.methodAt.insert(key, this.out.methods.size() - 1)
    return this.out.methods.size() - 1
}

fun IlExtractor.hasVar(name: *Str): Bool {
    return this.varIndex(name) >= 0
}

// The slot a scope binds `name` to, innermost first - and nothing else: no compiler-made
// name from the flat frame, no free name noted. -1 when no scope of the body binds it.
// What asks whether a name is a local's *before* deciding it is a capture's.
fun IlExtractor.scopeSlot(name: *Str): Int {
    var depth: Int = this.scopes.size() - 1
    while (depth >= 0) {
        val scope: *Dictionary<Str, Int> = *this.scopes[depth]
        val found: *Int = scope.getPtr(name)
        if (found != null) {
            return * found
        }
        depth--
    }
    return -1
}

// The slot a name means, where the extraction stands: the innermost scope that binds it
// (`LinearFormLower.kt`). A compiler-made name (`_sm_`) answers from the flat frame: a
// slot's own spelling reaches a synthesized node through it. Any other name no scope binds
// is one the body met free - a file-level val, a function - and is remembered as that
// (`frameNameFor`).
fun IlExtractor.varIndex(name: *Str): Int {
    val scoped: Int = this.scopeSlot(name)
    if (scoped >= 0) {
        return scoped
    }
    val wanted: Str = name
    if (wanted.startsWith("_sm_")) {
        val flat: *Int = this.varAt.getPtr(name)
        if (flat != null) {
            return * flat
        }
    }
    // The receiver's own frame name is never one the body met free: a `self` no scope
    // binds is a local of another block's, gone, or a file-level name, and the receiver's
    // slot keeps its name for either. A body with no receiver has no such slot, and its
    // `self` is a name like any other.
    if (wanted != "this" && (wanted != "self" || this.selfSlot < 0)) {
        this.noteFreeName(wanted)
    }
    return -1
}

// The lowerer's expression slot: a value the body does not hold in one operation, bound as
// the lowering's `_sm_expr<n>` was (`IlVarKind.Expression`: declared at the top with the
// frame, and a declaration the local merge shares). Typed, since an untyped one is the
// extractor's temporary, which folds at its use (`freshSlot` with no type).
// A name the frame already holds is never taken, though the source may write one of the
// family (`var _sm_base7: Int`): the flat frame answers for a name (`varIndex`), so a
// temporary of a local's name *was* that local, and a call the temporary named went to it.
fun IlExtractor.freshExprSlot(typeNode: *AstXmlNode): Int {
    while (this.varAt.has("_sm_expr" + ilIntText(this.nextExpr))) {
        this.nextExpr++
    }
    val slot: Int = this.addVar(
        "_sm_expr" + ilIntText(this.nextExpr), ilTypeText(typeNode),
        IlVarKind.Expression, typeNode
    )
    this.nextExpr++
    this.hoisted.append(slot)
    this.hoistedLines.append(this.line)
    return slot
}

fun IlExtractor.freshSlot(typeText: *Str, typeNode: *AstXmlNode): Int {
    // As `freshExprSlot`: the next name of the family the frame does not hold.
    while (this.varAt.has("_sm_base" + ilIntText(this.nextBase))) {
        this.nextBase++
    }
    val slot: Int = this.addVar(
        "_sm_base" + ilIntText(this.nextBase), typeText,
        IlVarKind.Temp, typeNode
    )
    this.nextBase++
    if (!xmlIsEmpty(typeNode)) {
        this.hoisted.append(slot)
        this.hoistedLines.append(this.line)
    } else {
        // A slot the type rules could not name is declared here, in front of its first write.
        this.emit(IlOpKind.Declare, ilOps1(slot))
    }
    return slot
}

fun IlExtractor.freshSlotText(typeText: Str): Int {
    return this.freshSlot(typeText, xmlEmptyNode())
}

// The context `semTypeOfExpr` reads, and the frame as it wants to see it. Both are
// constant for a body except when a slot is added, so they are built once and reused.
fun IlExtractor.frameChanged(): Unit {
    this.frameNamesStale = true
}

// One new (or newly typed) binding. An unbuilt frame stays unbuilt; a built one takes the
// single entry (`addVar`/`setSlotType` only ever add). A body lowered from the syntax keeps
// no flat frame: its frame is the scopes' answer, rebuilt from them when next asked.
fun IlExtractor.frameAdd(name: *Str, typeNode: *AstXmlNode): Unit {
    if (xmlIsEmpty(typeNode)) {
        return
    }
    this.frameNamesStale = true
}

// The receiver a body's function declares, whichever way its extension is written: the dot
// form's (`fun Str.trim()`, `IlFunction.receiver`), or a `this:` parameter's - the prelude's
// every generic method on a builtin - that first parameter's declared type, verbatim as the
// dot form's is (the frame pointers a value receiver where it makes the `self` slot). Empty
// for a plain function.
fun ilFunctionReceiver(fn: *IlFunction): AstXmlNode {
    if (!xmlIsEmpty(fn.receiver)) {
        return fn.receiver
    }
    return semExtensionReceiver(fn.decl)
}

// The borrowed context every question about this body is asked with; written once, on the
// first question.
fun IlExtractor.bodyContext(): *SemBody {
    if (this.typeContextReady) {
        return this.typeContext
    }
    this.typeContext.decl = this.fn.decl
    // The receiver both forms declare (`ilFunctionReceiver`). From the dot form alone, the
    // oracle typed `this` as nothing in a `this:`-form body, and a `for` over `this` left
    // its loop variable untyped (`spanOf(this)` a `Span<?>`).
    this.typeContext.selfType = ilFunctionReceiver(*this.fn)
    this.typeContext.selfDecl = this.fn.selfDecl
    this.typeContext.typeParams = this.fn.typeParams
    this.typeContext.paramNames = this.fn.paramNames
    this.typeContext.paramTypes = this.fn.paramTypes
    this.typeContext.captures = this.fn.captureTypes
    if (xmlIsEmpty(this.typeContext.selfType) && !this.fn.closureSymbol.isEmpty()) {
        // A machine method or a lambda body: `this` is the class instance the lowering built.
        this.typeContext.selfType = ilNamedTypeNode(this.fn.closureSymbol)
    }
    this.typeContextReady = true
    return this.typeContext
}

// The frame as a scope: every slot's name and type, the shape `semTypeOfExpr` takes. A slot
// without one cannot be declared, so its reader inlines the expression it stands for. A body
// lowered from the syntax answers by its scopes and by the names the program wrote - a local
// is in the frame from its declaration to the end of its block, and under the name the
// source uses it by - and, under each slot's own frame name, by the slots the compiler
// names: a synthesized expression names a slot by it (`ilInitByValueStmt`'s receiver is the
// fresh slot a boxed construction builds its value in, an item bound for its `toString`), and
// a local spelled over (`_sm_x_2`, `frameNameFor`) sits in no scope under that name. Those
// names begin with `_sm_`, which no source writes, so they shadow nothing a scope answers.
fun IlExtractor.frameTypes(): *Dictionary<Str, AstXmlNode> {
    if (this.frameNamesStale) {
        this.frameNames.clear()
        var s: Int = 0
        while (s < this.out.vars.size()) {
            if (this.out.vars[s].name.startsWith("_sm_")) {
                val own: AstXmlNode = ilVarType(this.out, s)
                if (!xmlIsEmpty(own)) {
                    this.frameNames.insert(this.out.vars[s].name, own)
                }
            }
            s++
        }
        var depth: Int = 0
        while (depth < this.scopes.size()) {
            val scope: *Dictionary<Str, Int> = *this.scopes[depth]
            val names: List<Str> = scope.keys()
            for (sourceName in names) {
                val at: *Int = scope.getPtr(sourceName)
                val typeNode: AstXmlNode = ilVarType(this.out, *at)
                if (!xmlIsEmpty(typeNode)) {
                    this.frameNames.insert(sourceName, typeNode)
                }
            }
            depth++
        }
        this.frameNamesStale = false
    }
    return * this.frameNames
}

// The type of an expression, from the rules the *type pass* applies to a whole body, asked
// about one node with this frame in scope. Empty when the rules cannot name it.
fun IlExtractor.exprType(e: *AstXmlNode): AstXmlNode {
    if (this.fn.facts == null) {
        return xmlEmptyNode()
    }
    return semTypeOfExpr(e, this.fn.facts, this.bodyContext(), this.frameTypes())
}

// The type of the value an instruction writes for this expression: the rules' answer,
// unchanged.
fun IlExtractor.valueType(e: *AstXmlNode): AstXmlNode {
    return this.exprType(e)
}

// A synthesized slot's type, spelled as the frame does, or `?` when there is none.
fun IlExtractor.slotTypeText(typeNode: *AstXmlNode): Str {
    if (xmlIsEmpty(typeNode)) {
        return "?"
    }
    return ilTypeText(typeNode)
}

fun IlExtractor.emit(kind: IlOpKind, operands: *List<Int>): Unit {
    this.out.ops.append(IlOp(kind, operands))
    this.out.lines.append(this.line)
    this.out.cols.append(this.col)
}

fun IlExtractor.unsupported(what: Str): Unit {
    this.emit(IlOpKind.Unsupported, ilOps2(this.freshSlotText("?"), this.poolIndex(what)))
}

fun IlExtractor.literalOperand(text: *Str): Int {
    return -1 - this.poolIndex(text)
}

fun IlExtractor.begin(file: *Str): Unit {
    this.out.file = file
    if (xmlIsEmpty(this.fn.decl)) {
        this.out.line = 0
    } else {
        this.out.line = xmlLine(this.fn.decl)
    }
    this.out.symbol = this.fn.symbol
    // The types the enclosing pass proved, so the frame carries slots a declaration could
    // not name (a `..T` machine). Both are keyed by name.
    val declaredTypes: List<Str> = this.fn.inferredTypes.keys()
    for (declaredType in declaredTypes) {
        this.out.inferredTypes.insert(
            declaredType, *this.fn.inferredTypes.getPtr(declaredType)
        )
    }
    this.buildFrame()
    this.out.signature = this.signatureText()
}

fun IlExtractor.run(body: *List<AstXmlNode>): IlBody {
    this.stmts(body)
    return this.settle()
}

// The frame made flat, once the statements are read: the extractor's own slots are the
// body's registers: a typed one is declared once at the top of the instruction list, so the
// frame is flat and no jump crosses a declaration. An untyped one keeps its declaration in
// front of the instruction that first writes it. (A machine's body reads its statements,
// wraps them, and settles - `LinearFormMachine.kt`.)
fun IlExtractor.settle(): IlBody {
    if (this.hoisted.size() > 0) {
        var ops: List<IlOp> = List<IlOp>()
        var lines: List<Int> = List<Int>()
        var cols: List<Int> = List<Int>()
        var i: Int = 0
        while (i < this.hoisted.size()) {
            ops.append(IlOp(IlOpKind.Declare, ilOps1(this.hoisted[i])))
            lines.append(this.hoistedLines[i])
            cols.append(0)
            i++
        }
        i = 0
        while (i < this.out.ops.size()) {
            ops.append(this.out.ops[i])
            i++
        }
        i = 0
        while (i < this.out.lines.size()) {
            lines.append(this.out.lines[i])
            i++
        }
        i = 0
        while (i < this.out.cols.size()) {
            cols.append(this.out.cols[i])
            i++
        }
        this.out.ops = ops
        this.out.lines = lines
        this.out.cols = cols
    }
    return this.out
}

fun IlExtractor.buildFrame(): Unit {
    if (!this.fn.closureSymbol.isEmpty()) {
        // A lambda (or a machine's method): the receiver is the class instance whose
        // fields the captures are. A lambda's `self` is a *value* - the free invoke takes
        // the closure by copy (`impl_specs/linear-il.md`); a machine's method (or a task's,
        // or a destructor's) is a C++ member function, so its `self` is a pointer and the
        // body's fields are reached through C++'s `this`.
        if (xmlIsEmpty(this.fn.selfDecl)) {
            this.selfSlot = this.addVar(
                "self", this.fn.closureSymbol, IlVarKind.Argument,
                ilNamedTypeNode(this.fn.closureSymbol)
            )
        } else {
            this.selfSlot = this.addVar(
                "self", "*" + this.fn.closureSymbol, IlVarKind.Argument,
                ilPointerNode(ilNamedTypeNode(this.fn.closureSymbol))
            )
        }
        this.sourceNames[this.selfSlot] = "self"
        var i: Int = 0
        while (i < this.fn.paramNames.size()) {
            var paramType: AstXmlNode = xmlEmptyNode()
            if (i < this.fn.paramTypes.size()) {
                paramType = this.fn.paramTypes[i]
            }
            var text: Str = "?"
            if (!xmlIsEmpty(paramType)) {
                text = ilTypeText(paramType)
            }
            val paramSlot: Int = this.addVar(this.fn.paramNames[i], text, IlVarKind.Argument, paramType)
            this.sourceNames[paramSlot] = this.fn.paramNames[i]
            i++
        }
        return
    }
    var hasSelf: Bool = false
    if (!xmlIsEmpty(this.fn.receiver)) {
        this.selfSlot = this.addVar(
            "self", ilReceiverTypeText(this.fn.receiver), IlVarKind.Argument,
            ilReceiverTypeNode(this.fn.receiver)
        )
        hasSelf = true
    }
    val params: List<AstXmlNode> = xmlChildren(this.fn.decl, AstNodeKind.Param)
    var i: Int = 0
    while (i < params.size()) {
        val param: *AstXmlNode = *params[i]
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        val typeNode: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (name == "this" && !hasSelf) {
            var selfText: Str = "?"
            if (!xmlIsEmpty(typeNode)) {
                selfText = ilReceiverTypeText(typeNode)
            }
            this.selfSlot = this.addVar("self", selfText, IlVarKind.Argument, ilReceiverTypeNode(typeNode))
            hasSelf = true
            i++
            continue
        }
        var text: Str = "?"
        if (!xmlIsEmpty(typeNode)) {
            text = ilTypeText(typeNode)
        }
        this.addVar(name, text, IlVarKind.Argument, typeNode)
        i++
    }
}

fun IlExtractor.signatureText(): Str {
    var params: List<Str> = List<Str>()
    for (*slot in this.out.vars) {
        if (slot.kind == IlVarKind.Argument) {
            val typesText: Str = this.out.types[slot.typeIndex]
            val slotNameText: Str = slot.name
            params.append(`@typesText @slotNameText`)
        }
    }
    // A lambda's result is what its body returns; a function's is its declared type.
    var retText: Str = "?"
    if (!xmlIsEmpty(this.fn.decl)) {
        val declared: *AstXmlNode = xmlChildPtr(this.fn.decl, AstNodeKind.ReturnType)
        if (!xmlIsEmpty(declared)) {
            retText = ilTypeText(declared)
        }
    }
    val joinStrsText: Str = joinStrs(params, ", ")
    return `(@joinStrsText) -> @retText`
}
