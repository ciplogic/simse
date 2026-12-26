// TypeInferExpr.kt
//
// `SemInfer`'s inference: scopes and lookups, the statement walk, and the expression and
// call return types. Extension methods on `SemInfer` (TypeInfer.kt has the class).

package sema
import compiler
import parser

import common

fun SemInfer.pushScope(): Unit {
    this.scopes.append(Dictionary<Str, AstXmlNode>())
}

fun SemInfer.popScope(): Unit {
    this.scopes.removeAt(this.scopes.size() - 1)
}

// One expression, typed against the caller's (flat) frame `names`; the scope is pushed
// and popped so the call leaves nothing behind, and `names` is borrowed, not copied.
fun SemInfer.typeOf(e: *AstXmlNode, names: *Dictionary<Str, AstXmlNode>): AstXmlNode {
    this.pushScope()
    this.baseScope = names
    val result: AstXmlNode = this.infer(e)
    this.popScope()
    return result
}

// Records a binding in the scope being built *and* in the flat record.
fun SemInfer.mark(name: *Str, typeNode: *AstXmlNode): Unit {
    if (this.scopes.size() == 0) {
        return
    }
    this.scopes[this.scopes.size() - 1].insert(name, typeNode)
    this.types.insert(name, typeNode)
}

fun SemInfer.lookup(name: *Str): AstXmlNode {
    var i: Int = this.scopes.size() - 1
    while (i >= 0) {
        val declared: *AstXmlNode = this.scopes[i].getPtr(name)
        if (declared != null) {
            return * declared
        }
        i--
    }
    val base: *AstXmlNode = this.baseScope.getPtr(name)
    if (base != null) {
        return * base
    }
    return xmlEmptyNode()
}

// A declaration is annotated only when the *value* of its initializer has a C++ type:
// a lambda needs its expected callable type and `null` has none. Everything else,
// including `&x`/`*x`/`copy(x)`, is typed below.
fun SemInfer.declarable(init: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(init)
    if (kind == AstNodeCategory.ExprLambda || kind == AstNodeCategory.ExprNullLit) {
        return false
    }
    return true
}

// Whether a type *name* can be spelled in a body, by the facts and the type parameters in
// scope there: asked by the inference and by the lowerer, which types a declaration as it
// makes it (`LinearFormLower.kt`).
fun semSpellableName(name: *Str, types: *Dictionary<Str, AstXmlNode>, typeParams: *List<Str>): Bool {
    if (name == "Unit") {
        return false // `void` has no values
    }
    if (xmlIsTypeParam(name, typeParams)) {
        return true
    }
    if (types.has(name)) {
        return true
    }
    return semIsRtlTypeName(name)
}

fun SemInfer.spellableName(name: *Str): Bool {
    return semSpellableName(name, *this.facts.types, this.body.typeParams)
}

// Whether the emitter can spell this type in this body: an out-of-scope type parameter
// or an undeclared name would not compile, so both mean "leave it to `auto`".
fun semSpellable(
    typeNode: *AstXmlNode, types: *Dictionary<Str, AstXmlNode>, typeParams: *List<Str>
): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    when (kind) {
        AstNodeCategory.TypeIntLit -> {
            return true
        }

        AstNodeCategory.TypeNamed -> {
            return semSpellableName(xmlAttr(typeNode, AstNodeAttributeKind.Name), types, typeParams)
        }

        AstNodeCategory.TypeGeneric -> {
            if (!semSpellableName(xmlAttr(typeNode, AstNodeAttributeKind.Name), types, typeParams)) {
                return false
            }
            for (*arg in typeNode.Children) {
                if (arg.name == AstNodeKind.TypeArg) {
                    if (!semSpellable(*arg, types, typeParams)) {
                        return false
                    }
                }
            }
            return true
        }

        AstNodeCategory.TypeReference, AstNodeCategory.TypePointer -> {
            // `*Unit` is `RawPtr` (`specs/memory-model.md`'s desugar): `Emitter.type` spells
            // the C++ alias of types.hpp, so the frame can declare one - a pointer to void is
            // a value. Bare `Unit` is `void` and stays unspellable.
            if (xmlKind(typeNode) == AstNodeCategory.TypePointer && xmlIsRawPtrType(typeNode)) {
                return true
            }
            return semSpellable(xmlChildPtr(typeNode, AstNodeKind.Inner), types, typeParams)
        }

        AstNodeCategory.TypeFunction -> {
            if (!semSpellable(xmlChildPtr(typeNode, AstNodeKind.ReturnType), types, typeParams)) {
                return false
            }
            for (*param in typeNode.Children) {
                if (param.name == AstNodeKind.ParamType) {
                    if (!semSpellable(*param, types, typeParams)) {
                        return false
                    }
                }
            }
            return true
        }

        AstNodeCategory.TypeYield -> {
            // A machine (`..T`) is spellable only once `semMachineType` named its class;
            // an anonymous one has no C++ spelling, so its declaration stays an `auto`.
            if (xmlAttr(typeNode, AstNodeAttributeKind.Name) == "") {
                return false
            }
            for (*arg in typeNode.Children) {
                if (arg.name == AstNodeKind.TypeArg) {
                    if (!semSpellable(*arg, types, typeParams)) {
                        return false
                    }
                }
            }
            return true
        }
    }
    return false
}

fun SemInfer.spellable(typeNode: *AstXmlNode): Bool {
    return semSpellable(typeNode, *this.facts.types, this.body.typeParams)
}

fun SemInfer.isTypeName(name: *Str): Bool {
    return this.facts.types.has(name) || semIsRtlTypeName(name)
}

// Whether the type `typeName` declares an `initByValue` extension (the construction
// convention): the receiver is the fact's own, or the explicit `this` parameter's type.
fun SemInfer.isInitByValueType(typeName: *Str): Bool {
    val named: *List<Int> = this.facts.functionsByName.getPtr("initByValue")
    if (named == null) {
        return false
    }
    for (i in named) {
        val fn: *SemFnFact = *this.facts.functions[i]
        var pattern: AstXmlNode = fn.receiver
        if (xmlIsEmpty(pattern)) {
            pattern = semExtensionReceiver(fn.decl)
        }
        if (xmlAttr(pattern, AstNodeAttributeKind.Name) == typeName) {
            return true
        }
    }
    return false
}

// Whether `typeNode` names a `union class` declaration (a generic instantiation included):
// a construction of one routes through the generated `initByValue` arms even in the
// explicit-type form (`var x: U = U(1)`), which is otherwise left as a plain constructor
// call.
fun SemInfer.isUnionClassType(typeNode: *AstXmlNode): Bool {
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return false
    }
    val decl: *AstXmlNode = this.facts.types.getPtr(xmlAttr(typeNode, AstNodeAttributeKind.Name))
    if (decl == null) {
        return false
    }
    return xmlAttr(decl, AstNodeAttributeKind.IsUnionClass) == "true"
}

// Whether `init` is `T(args)` for a type `T` that declares an `initByValue` extension:
// the construction convention (`var x = T(a)`), as against a plain constructor call
// (`var x: T = T(a)`, the explicit-type form, which is left alone).
fun SemInfer.isInitByValueCtor(init: *AstXmlNode): Bool {
    if (xmlKind(init) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(init, AstNodeKind.Callee)
    val calleeKind: AstNodeCategory = xmlKind(callee)
    if (calleeKind != AstNodeCategory.ExprName && calleeKind != AstNodeCategory.ExprGenericName) {
        return false
    }
    return this.isInitByValueType(xmlAttr(callee, AstNodeAttributeKind.Name))
}

// Whether `stmt` is the `initByValue` call of a `_sm_ctor` temp (`t.initByValue(...)`).
fun SemInfer.isCtorCall(stmt: AstXmlNode, name: *Str): Bool {
    if (xmlKind(stmt) != AstNodeCategory.StmtExprStmt) {
        return false
    }
    val call: AstXmlNode = xmlChild(stmt, AstNodeKind.Expr)
    if (xmlKind(call) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: AstXmlNode = xmlChild(call, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprMember) {
        return false
    }
    if (xmlAttr(callee, AstNodeAttributeKind.Name) != "initByValue") {
        return false
    }
    val recv: AstXmlNode = xmlChild(callee, AstNodeKind.Receiver)
    return xmlKind(recv) == AstNodeCategory.ExprName
        && xmlAttr(recv, AstNodeAttributeKind.Name) == name
}

// Whether `stmt` is `return <name>`.
fun SemInfer.isCtorReturn(stmt: AstXmlNode, name: *Str): Bool {
    if (xmlKind(stmt) != AstNodeCategory.StmtReturn) {
        return false
    }
    val value: AstXmlNode = xmlChild(stmt, AstNodeKind.Value)
    return xmlKind(value) == AstNodeCategory.ExprName
        && xmlAttr(value, AstNodeAttributeKind.Name) == name
}

// A parenthesized `return (...)` desugars to a `_sm_ctor<n>` temp, its `initByValue` call
// and the return (src/parser/Parser.kt) - the lowering may have put argument temporaries
// between them. When the temp's type declares no `initByValue` the parenthesized form is an
// ordinary value, so the construction collapses to a plain `return e` (only a single
// expression has such a spelling). Marks the temp and the call for dropping and the return
// for rewriting; leaves them all alone when the construction stands.
fun SemInfer.markCtorFallback(list: *List<AstXmlNode>, i: Int, drop: *List<Bool>, rewrite: *List<AstXmlNode>): Unit {
    val decl: AstXmlNode = list[i]
    if (xmlKind(decl) != AstNodeCategory.StmtVarDecl) {
        return
    }
    val name: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
    if (!name.startsWith("_sm_ctor")) {
        return
    }
    if (this.isInitByValueType(xmlAttr(xmlChild(decl, AstNodeKind.Type), AstNodeAttributeKind.Name))) {
        return
    }
    var callIndex: Int = -1
    var retIndex: Int = -1
    var j: Int = i + 1
    while (j < list.size()) {
        if (callIndex < 0 && this.isCtorCall(list[j], name)) {
            callIndex = j
        }
        if (callIndex >= 0 && this.isCtorReturn(list[j], name)) {
            retIndex = j
            break
        }
        j++
    }
    if (callIndex < 0 || retIndex < 0) {
        return
    }
    val args: List<AstXmlNode> = xmlChildren(xmlChild(list[callIndex], AstNodeKind.Expr), AstNodeKind.Arg)
    if (args.size() != 1) {
        return
    }
    var node: AstXmlNode =
        AstXmlNode(AstNodeKind.Stmt, AstNodeCategory.StmtReturn, list[retIndex].attributes, Array<AstXmlNode>())
    var value: AstXmlNode = args[0]
    value.name = AstNodeKind.Value
    xmlAddChild(node, value)
    drop[i] = true
    drop[callIndex] = true
    rewrite[retIndex] = node
}

fun SemInfer.stmts(list: *List<AstXmlNode>): List<AstXmlNode> {
    var drop: List<Bool> = List<Bool>()
    var rewrite: List<AstXmlNode> = List<AstXmlNode>()
    var i: Int = 0
    while (i < list.size()) {
        drop.append(false)
        rewrite.append(xmlEmptyNode())
        i++
    }
    i = 0
    while (i < list.size()) {
        this.markCtorFallback(list, i, drop, rewrite)
        i++
    }
    var out: List<AstXmlNode> = List<AstXmlNode>()
    i = 0
    while (i < list.size()) {
        if (!drop[i]) {
            if (xmlIsEmpty(rewrite[i])) {
                if (xmlKind(list[i]) == AstNodeCategory.StmtVarDecl
                    && xmlAttr(list[i], AstNodeAttributeKind.Destructures) != ""
                ) {
                    val spread: List<AstXmlNode> = this.destructureStmt(list[i])
                    for (spreadStmt in spread) {
                        out.append(spreadStmt)
                    }
                } else {
                    out.append(this.stmt(list[i]))
                }
            } else {
                out.append(rewrite[i])
            }
        }
        i++
    }
    return out
}

// A type's own name with every `typealias` in the way walked (`StrView` is `Span<Char>`;
// a generic alias carries its arguments into the target, `Row<Int>` is `List<Int>`), the
// way `Analyzer.unionResolveAlias` walks them: the fan-out runs at lowering, where the
// checker's tables are the facts. A non-alias name - or a cycle, bounded - answers itself.
fun SemInfer.resolveTypeAliases(typeNode: AstXmlNode): AstXmlNode {
    return semResolveTypeAlias(typeNode, *this.facts.types)
}

// `val (a, b, _) = e` (specs/declarations.md, "Destructuring bind"): the parser's one temp
// declaration becomes the temp plus one ordinary declaration per binder, each initialized
// by a field read of the temp - the shape `for`'s desugar leaves, which the lowering
// already lowers (`DeclareInit` and the member read). The checker validated the shape
// (analyzeDestructuring); a shape it could not resolve passes through unchanged and keeps
// its diagnostic.
fun SemInfer.destructureStmt(stmtNode: AstXmlNode): List<AstXmlNode> {
    var out: List<AstXmlNode> = List<AstXmlNode>()
    val init: *AstXmlNode = xmlChildPtr(stmtNode, AstNodeKind.Init)
    var typeNode: AstXmlNode = xmlEmptyNode()
    if (!xmlIsEmpty(init)) {
        typeNode = this.infer(init)
    }
    if (xmlIsEmpty(typeNode)) {
        out.append(this.stmt(stmtNode))
        return out
    }
    // The value's class, aliases walked (`resolveTypeAliases`).
    val resolved: AstXmlNode = this.resolveTypeAliases(typeNode)
    if (xmlIsEmpty(resolved)) {
        out.append(this.stmt(stmtNode))
        return out
    }
    val decl: *AstXmlNode = this.facts.types.getPtr(xmlAttr(resolved, AstNodeAttributeKind.Name))
    if (decl == null || decl.name != AstNodeKind.DataClass) {
        out.append(this.stmt(stmtNode))
        return out
    }
    val fields: List<AstXmlNode> = semAllFields(*this.facts.types, *decl)
    var binders: List<Str> = xmlAttr(stmtNode, AstNodeAttributeKind.Destructures).split(",")
    if (fields.size() != binders.size()) {
        out.append(this.stmt(stmtNode))
        return out
    }

    // The temp first, typed and marked like any declaration its initializer can prove.
    out.append(this.stmt(stmtNode))
    val tempName: Str = xmlAttr(stmtNode, AstNodeAttributeKind.Name)
    val isVarText: Str = xmlAttr(stmtNode, AstNodeAttributeKind.IsVar)
    val lineText: Str = xmlLine(stmtNode).toString()
    val columnText: Str = xmlColumn(stmtNode).toString()
    var i: Int = 0
    while (i < fields.size()) {
        val binder: Str = binders[i]
        if (binder != "_") {
            var binderAttrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
            binderAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, lineText))
            binderAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, columnText))
            binderAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, binder))
            binderAttrs.append(AstNodeAttribute(AstNodeAttributeKind.IsVar, isVarText))
            var binderNode: AstXmlNode = AstXmlNode(
                AstNodeKind.Stmt, AstNodeCategory.StmtVarDecl, binderAttrs, Array<AstXmlNode>()
            )
            val fieldType: *AstXmlNode = xmlChildPtr(*fields[i], AstNodeKind.Type)
            if (!xmlIsEmpty(fieldType)) {
                xmlAddChild(binderNode, semReRole(*fieldType, AstNodeKind.Type))
            }
            // `temp.field`: an `ExprMember` whose `Receiver` role is the name, the shape
            // every member read has.
            var receiverAttrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
            receiverAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, lineText))
            receiverAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, columnText))
            receiverAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Name, tempName))
            var receiver: AstXmlNode = AstXmlNode(
                AstNodeKind.Expr, AstNodeCategory.ExprName, receiverAttrs, Array<AstXmlNode>()
            )
            var memberAttrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
            memberAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, lineText))
            memberAttrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, columnText))
            memberAttrs.append(
                AstNodeAttribute(AstNodeAttributeKind.Name, xmlAttr(*fields[i], AstNodeAttributeKind.Name))
            )
            var member: AstXmlNode = AstXmlNode(
                AstNodeKind.Expr, AstNodeCategory.ExprMember, memberAttrs, Array<AstXmlNode>()
            )
            receiver.name = AstNodeKind.Receiver
            xmlAddChild(member, receiver)
            member.name = AstNodeKind.Init
            xmlAddChild(binderNode, member)
            out.append(this.stmt(binderNode))
        }
        i++
    }
    return out
}

fun SemInfer.stmt(stmtNode: AstXmlNode): AstXmlNode {
    val kind: AstNodeCategory = xmlKind(stmtNode)
    when (kind) {
        AstNodeCategory.StmtVarDecl -> {
            val declared: *AstXmlNode = xmlChildPtr(stmtNode, AstNodeKind.Type)
            val init: *AstXmlNode = xmlChildPtr(stmtNode, AstNodeKind.Init)
            var typeNode: AstXmlNode = declared
            if (xmlIsEmpty(typeNode) && !xmlIsEmpty(init)) {
                typeNode = this.infer(init)
            }
            val name: Str = xmlAttr(stmtNode, AstNodeAttributeKind.Name)
            if (xmlIsEmpty(typeNode) && xmlIsEmpty(init)) {
                // A `for` template's out slot (`var _sm_item<n>`, ParserStmt.parseFor): the
                // element of the machine declared right above it, which the template names
                // on the slot (`ForMachine`). Declared with no type and no initializer of
                // its own, so - like an inferred local - it is annotated here, and the
                // declaration spells its type from this pass on.
                if (xmlAttr(stmtNode, AstNodeAttributeKind.ForTemplate) == "slot") {
                    typeNode = semaMachineElement(
                        this.lookup(xmlAttr(stmtNode, AstNodeAttributeKind.ForMachine))
                    )
                    if (!xmlIsEmpty(typeNode)) {
                        this.mark(name, typeNode)
                        if (this.spellable(typeNode)) {
                            return semWithType(stmtNode, typeNode)
                        }
                    }
                }
            }
            if (!xmlIsEmpty(typeNode)) {
                this.mark(name, typeNode)
            }
            // `var x: U = U(a)` on a `union class` is a construction like the inferred form:
            // its aggregate spelling would put the argument in the tag, so the declaration is
            // marked and the backend routes it through the generated `initByValue` arm.
            if (!xmlIsEmpty(declared) && !xmlIsEmpty(init) && this.isUnionClassType(declared)
                && this.isInitByValueCtor(init)
            ) {
                val typedDecl: AstXmlNode = semWithType(stmtNode, semReRole(declared, AstNodeKind.Type))
                typedDecl.attributes.append(AstNodeAttribute(AstNodeAttributeKind.InitByValue, "true"))
                return typedDecl
            }
            if (!xmlIsEmpty(declared) || xmlIsEmpty(typeNode) || xmlIsEmpty(init)
                || !this.declarable(init) || !this.spellable(typeNode)
            ) {
                return stmtNode
            }
            val typed: AstXmlNode = semWithType(stmtNode, semReRole(typeNode, AstNodeKind.Type))
            // `var x = T(a)` with no declared type constructs through `initByValue`: mark it
            // so the lowering keeps the declaration for the backend to route.
            if (this.isInitByValueCtor(init)) {
                typed.attributes.append(AstNodeAttribute(AstNodeAttributeKind.InitByValue, "true"))
            }
            return typed
        }

        AstNodeCategory.StmtBlock -> {
            this.pushScope()
            val inner: List<AstXmlNode> = xmlChildren(xmlChildPtr(stmtNode, AstNodeKind.Body), AstNodeKind.Stmt)
            val rebuilt: List<AstXmlNode> = this.stmts(inner)
            this.popScope()
            var body: AstXmlNode =
                AstXmlNode(AstNodeKind.Body, AstNodeCategory.None, List<AstNodeAttribute>(), rebuilt.toArray())
            return semReplaceRole(stmtNode, AstNodeKind.Body, semOne(body))
        }
    }
    return stmtNode
}

fun SemInfer.handle(kind: AstNodeCategory, inner: *AstXmlNode): AstXmlNode {
    if (xmlIsEmpty(inner)) {
        return xmlEmptyNode()
    }
    return AstXmlNode(
        AstNodeKind.Type, kind, List<AstNodeAttribute>(),
        semOne(semReRole(inner, AstNodeKind.Inner)).toArray()
    )
}

// A data class member type with the class's type parameters bound to the
// receiver's arguments (`Box<Int>.value` with `value: T` is `Int`).
fun SemInfer.instantiate(decl: *AstXmlNode, base: *AstXmlNode, memberType: AstXmlNode): AstXmlNode {
    if (xmlIsEmpty(memberType)) {
        return xmlEmptyNode()
    }
    val classParams: List<Str> = xmlTypeParamNames(decl)
    if (classParams.size() == 0) {
        return memberType
    }
    if (xmlKind(base) != AstNodeCategory.TypeGeneric) {
        return memberType
    }
    val args: List<AstXmlNode> = xmlChildren(base, AstNodeKind.TypeArg)
    if (args.size() != classParams.size()) {
        return memberType
    }
    var bindings: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    var i: Int = 0
    while (i < classParams.size()) {
        bindings.insert(classParams[i], args[i])
        i++
    }
    return semSubstitute(memberType, bindings, classParams)
}
