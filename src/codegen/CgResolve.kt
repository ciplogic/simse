// CgResolve.kt
//
// Symbol and type resolution the emitter still shares with the node-driven passes: role
// renaming, machine receivers, an extension function by receiver type, self and receiver
// lookups by name, char spans, alias and callable resolution. The lookups the IL's spelling
// makes are in `IlPrint.kt`. Extension methods on `Emitter` (Codegen.kt).

package codegen
import compiler

import sema
import common
import linear
import profiling
import resources

// Re-roots `child` under `role` (a shallow copy whose element name changes).
fun Emitter.renameRole(child: *AstXmlNode, role: AstNodeKind): AstXmlNode {
    var renamed: AstXmlNode = child
    renamed.name = role
    return renamed
}

// The extension function a member call names, for a receiver whose type is already known
// (the printer - `IlPrintCall.kt` - attaches the explicit template arguments a
// machine-receiver call needs).
fun Emitter.findExtensionFnByType(name: *Str, recv: AstXmlNode, argCount: Int): Int {
    if (xmlIsEmpty(recv)) {
        return -1
    }
    val named: *List<Int> = this.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    for (i in named) {
        val fn: *CgFn = *this.functions[i]
        if (fn.isNative || xmlIsEmpty(fn.receiver)) {
            continue
        }
        if (fn.paramCount != argCount) {
            continue
        }
        if (this.unifyType(this.resolveAlias(fn.receiver), recv, fn.templateParams)) {
            return i
        }
    }
    return -1
}

// The type-parameter name a machine pattern yields (`..*T`'s `T`, through the pointer a
// `..*T` writes), or "" when the node is not a machine pattern over a parameter.
fun machinePatternElement(typeNode: *AstXmlNode): Str {
    if (xmlIsEmpty(typeNode) || xmlKind(typeNode) != AstNodeCategory.TypeYield) {
        return ""
    }
    var inner: *AstXmlNode = xmlChildPtr(typeNode, AstNodeKind.Inner)
    while (!xmlIsEmpty(inner)
        && (xmlKind(inner) == AstNodeCategory.TypePointer || xmlKind(inner) == AstNodeCategory.TypeReference)
    ) {
        inner = xmlChildPtr(inner, AstNodeKind.Inner)
    }
    if (xmlIsEmpty(inner) || xmlKind(inner) != AstNodeCategory.TypeNamed) {
        return ""
    }
    return xmlAttr(inner, AstNodeAttributeKind.Name)
}

// The function whose yielding body created a machine class (`where_yieldable` -> `where`),
// the inverse of `machineName(...) + "_yieldable"`. Null when nothing matches.
fun Emitter.findMachineCreator(recvType: AstXmlNode): *CgFn {
    val name: Str = xmlAttr(recvType, AstNodeAttributeKind.Name)
    if (name == "") {
        return null
    }
    var i: Int = 0
    while (i < this.functions.size()) {
        val fn: *CgFn = *this.functions[i]
        i++
        if (fn.isNative || xmlIsEmpty(fn.receiver)) {
            continue
        }
        val bare: Str = this.machineName(fn.decl) + "_yieldable" + fn.machineSuffix
        val qualified: Str = this.qualify(fn.packageName, this.machineName(fn.decl)) + "_yieldable" + fn.machineSuffix
        if (name == bare || name == qualified) {
            return fn
        }
    }
    return null
}

// The callee's type arguments for a call whose *result* does not name them: a `Unit`-terminal
// like `forEach` (`fun ..*T.forEach<T>(action: (*T) -> Unit)`) has no machine type to copy
// them from, so the element parameter is read from the receiver machine's own creating
// function (`where_yieldable<Int, ...>` yields `Int`) and bound by name. Answers `out` in
// `fn.templateParams` order; false - do not attach - when a parameter is not the element.
fun Emitter.machineCallArgsFromReceiver(fn: *CgFn, recvType: AstXmlNode, out: *List<AstXmlNode>): Bool {
    val calleeElement: Str = machinePatternElement(fn.receiver)
    if (calleeElement == "") {
        return false
    }
    val creator: *CgFn = this.findMachineCreator(recvType)
    if (creator == null) {
        return false
    }
    val creatorReturn: *AstXmlNode = xmlChildPtr(creator.decl, AstNodeKind.ReturnType)
    val creatorElement: Str = machinePatternElement(creatorReturn)
    if (creatorElement == "") {
        return false
    }
    var elementAt: Int = -1
    var e: Int = 0
    while (e < creator.templateParams.size()) {
        if (creator.templateParams[e] == creatorElement) {
            elementAt = e
        }
        e++
    }
    val recvArgs: List<AstXmlNode> = xmlChildren(recvType, AstNodeKind.TypeArg)
    if (elementAt < 0 || elementAt >= recvArgs.size()) {
        return false
    }
    val element: AstXmlNode = recvArgs[elementAt]
    for (templateParam in fn.templateParams) {
        if (templateParam != calleeElement) {
            return false
        }
        out.append(element)
    }
    return true
}

// The emitted receiver as the raw pointer it already is: `self`, or C++'s `this` inside a
// closure class. That pointer is the receiver's address, so a borrow of `this` spells no
// dereference.
fun Emitter.selfPointer(): Str {
    if (this.inClosureMethod) {
        return "this"
    }
    return "self"
}

// Index into `functions` of the first Simse-declared receiver function with this name, or -1.
fun Emitter.findReceiverFnByName(name: *Str): Int {
    val named: *List<Int> = this.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    for (i in named) {
        val fn: *CgFn = *this.functions[i]
        if (fn.isNative || xmlIsEmpty(fn.receiver)) {
            continue
        }
        return i
    }
    return -1
}

// Whether a type node is a `Span<Char>` after aliases (`StrView`): the target a string
// operand's view conversion produces. A `Span<Int>` is not a string view, so a `Str`
// operand does not convert to it.
fun Emitter.isCharSpanType(typeNode: *AstXmlNode): Bool {
    val resolved: AstXmlNode = this.resolveAlias(typeNode)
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
    val element: AstXmlNode = this.resolveAlias(args[0])
    return xmlKind(element) == AstNodeCategory.TypeNamed
        && xmlAttr(element, AstNodeAttributeKind.Name) == "Char"
}

// What a null literal is spelled as where `expected` is known: `Opt<T>()` for an optional,
// `nullptr` otherwise.
fun Emitter.nullTo(expected: *AstXmlNode): Str {
    if (!xmlIsEmpty(expected) && xmlKind(expected) == AstNodeCategory.TypeGeneric && xmlAttr(
            expected,
            AstNodeAttributeKind.Name
        ) == "Opt"
    ) {
        val typeArgsStringText: Str = this.typeArgsString("Opt", xmlChildren(expected, AstNodeKind.TypeArg))
        return `Opt<@typeArgsStringText>()`
    }
    return "nullptr"
}

// A receiver's type is resolved through a `typealias` before matching (`StrView` is
// `Span<Char>`, src/rtl/StrView.kt), and so is the declared receiver, so the match works
// from either side. A generic alias carries its arguments into the target (`Row<Int>` is
// `List<Int>`) - the shared walk `semResolveTypeAlias` makes. A non-alias type is returned
// as it came in.
fun Emitter.resolveAlias(typeNode: *AstXmlNode): AstXmlNode {
    return semResolveTypeAlias(typeNode, this.types)
}

// A non-native function with the given name and parameter count; a method is not one.
fun Emitter.findFunction(name: *Str, argCount: Int): AstXmlNode {
    val named: *List<Int> = this.functionsByName.getPtr(name)
    if (named == null) {
        return xmlEmptyNode()
    }
    for (i in named) {
        val fn: *CgFn = *this.functions[i]
        if (fn.isNative || fn.isMethod) {
            continue
        }
        if (xmlCount(fn.decl, AstNodeKind.Param) == argCount) {
            return fn.decl
        }
    }
    return xmlEmptyNode()
}

