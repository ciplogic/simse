// Task.kt
//
// The `suspend` lowering (impl_specs/async.md, "The machine is push"): a suspending body becomes a
// *task* - a state machine of fields the loop drives, in place of the stack a synchronous call would
// use. It mirrors `Yield.kt` (the field collection, the `branch` dispatcher, the resume labels, the
// label/goto form) and differs at the two points where the surface differs:
//
//   * a *suspension* (`val x = f(args)` / `x = f(args)` / `f(args)` / `return f(args)`, with `f`
//     suspend): create the child task, suspend on it, and read its `result` at the resume label;
//   * `return v`: store the result and complete the task.
//
// There is no fast path: every suspension is a heap task the loop runs, and the caller always steps
// aside (a `ValueTask`-style shortcut is a future optimization). The protocol uses the RTL's free
// functions (`tasksBranch`, `tasksSuspendAt`, `tasksFinish`, `tasksReleaseHandle`) plus a per-callee
// pair the emitter generates (`<f>_smNew`, `<f>_smResult`), so nothing here names a task type.

package linear
import compiler

import common
import sema

// One field of the task class. `name` is the *source* name the body used (a parameter, a local, or
// the lowering's own handle name); `member` is the C++ member it is emitted as, derived from the
// field's id (`_sm_f<id>`). Naming own fields by id is what removes the reserved-name list: a
// source name can never collide with the runtime's own `Task` members.
data class TskField(
    var name: Str,

    var member: Str,
    var typeNode: AstXmlNode
)

data class TskTask(
    var fields: List<TskField>,

    var body: List<AstXmlNode>,
// The frame the expression pass proved for the body (`semInferTypes`), filled by the emitter
// before the body is written - a machine's methods carry theirs the same way.
    var inferred: Dictionary<Str, AstXmlNode>,
    var error: Str,
// The statement `error` points at, when it is one (a `return` that hands out a view of the
// task's own storage); empty for a report that belongs to the declaration.
    var errorAt: AstXmlNode
) {
    // The member a field is emitted as (see `TskField`: by id, never the source name), by the
    // field's source name (the factory fills parameters, the accessor and `main` read `result`).
    fun memberOf(name: Str): Str {
        for (*field in this.fields) {
            if (field.name == name) {
                return field.member
            }
        }
        return ""
    }
}

// The C++ member of the task's `id`-th own field.
fun tskFieldMember(id: Int): Str {
    return "_sm_f" + id.toString()
}

fun tskHandleField(at: Int): Str {
    return "_sm_task" + at.toString()
}

fun tskLabel(branch: Int): Str {
    return "LT" + branch.toString()
}

fun tskEndLabel(): Str {
    return "LTend"
}

// A declaration the lowering passes through for one of its own temporaries (`_sm_expr<n>`): the
// one statement kind that has to sit in the body's outermost scope (`method`).
fun tskIsSlotDecl(stmt: *AstXmlNode): Bool {
    if (xmlKind(stmt) != AstNodeCategory.StmtVarDecl) {
        return false
    }
    return linIsSlotName(xmlAttr(stmt, AstNodeAttributeKind.Name))
}

// A `return;` - the completion a task arms with `tasksFinish()`.
fun tskVoidReturn(): AstXmlNode {
    return yldStmt(AstNodeCategory.StmtReturn)
}

// The statements inside a body or an arm: a block's (or an `if`-arm's) children are the
// *container's* `Stmt` children, one level below the node itself (`Parser.container`, `linBlock`).
// Reading the container instead would hand the walker a node with no category at all, which is
// what the IL turns into an `Unsupported`.
fun tskContainerStmts(node: *AstXmlNode, role: AstNodeKind): List<AstXmlNode> {
    return xmlChildren(xmlChildPtr(node, role), AstNodeKind.Stmt)
}

fun tskCallNamed(name: Str, args: *List<AstXmlNode>): AstXmlNode {
    return yldCall(linName(AstNodeKind.Callee, name, 0, 0), args)
}

// The `branch` the loop re-entered this task at: a *field* of the runtime's `Task`, read exactly
// as a machine's `advance()` reads its own. A call would be hoisted into a temporary by the
// expression lowering, which is what made a resume inside a loop miscompile.
fun tskBranchCall(): AstXmlNode {
    return yldThisMember("branch")
}

// The `T` a suspend call's callee answers, or an empty node for `Unit`; "" when the name is not
// an async callee at all. The table is the coloring pass's, keyed by name.
fun tskCalleeReturn(asyncNames: *Dictionary<Str, AstXmlNode>, name: Str): AstXmlNode {
    if (!asyncNames.has(name)) {
        return xmlEmptyNode()
    }
    return *asyncNames.getPtr(name)
}

fun tskIsAsyncName(asyncNames: *Dictionary<Str, AstXmlNode>, name: Str): Bool {
    return asyncNames.has(name)
}

// Whether a call to `callee` packs its trailing arguments into a pack parameter as one fresh
// list (`packStart`'s rule, `src/linear/LinearFormExpr.kt`): the callee has a pack parameter,
// and the call passes more than its parameters or - exactly the pack parameter's one argument -
// something that is not a list already. `lastIsList` is the caller's reading of that argument.
// Where a call's packed arguments start: the callee's pack target, its last parameter, when
// the call passes more arguments than the callee has parameters, or as many and the last is
// not the list itself. -1 when the call passes no pack.
fun tskPackStart(facts: *SemFacts, callee: *AstXmlNode, argCount: Int, lastIsList: Bool): Int {
    if (facts == null || argCount == 0) {
        return -1
    }
    val named: *List<Int> = facts.functionsByName.getPtr(xmlAttr(callee, AstNodeAttributeKind.Name))
    if (named == null) {
        return -1
    }
    for (fi in named) {
        val fact: *SemFnFact = *facts.functions[fi]
        if (xmlIsEmpty(fact.decl) || !fact.packTarget) {
            continue
        }
        if (argCount > fact.paramCount) {
            return fact.paramCount - 1
        }
        if (argCount == fact.paramCount && !lastIsList) {
            return fact.paramCount - 1
        }
    }
    return -1
}

// The type of the list a pack makes for the parameter at `at`, as a field's type is spelled:
// what the callee takes - the pointee of a pointer parameter, the parameter's own type
// otherwise. Empty when no declaration of the callee's name has that parameter.
fun tskPackListType(facts: *SemFacts, callee: *AstXmlNode, at: Int): AstXmlNode {
    if (facts == null) {
        return xmlEmptyNode()
    }
    val named: *List<Int> = facts.functionsByName.getPtr(xmlAttr(callee, AstNodeAttributeKind.Name))
    if (named == null) {
        return xmlEmptyNode()
    }
    for (fi in named) {
        val fact: *SemFnFact = *facts.functions[fi]
        if (xmlIsEmpty(fact.decl) || !fact.packTarget) {
            continue
        }
        val params: List<AstXmlNode> = xmlChildren(fact.decl, AstNodeKind.Param)
        if (at >= params.size()) {
            continue
        }
        val paramType: AstXmlNode = semResolveTypeAlias(xmlChildPtr(params[at], AstNodeKind.Type), *facts.types)
        if (xmlKind(paramType) == AstNodeCategory.TypePointer) {
            val inner: *AstXmlNode = xmlChildPtr(paramType, AstNodeKind.Inner)
            if (!xmlIsEmpty(inner)) {
                return semReRole(*inner, AstNodeKind.Type)
            }
        }
        return semReRole(paramType, AstNodeKind.Type)
    }
    return xmlEmptyNode()
}

// The type a pointer parameter points at, as a field's type is spelled: `Str` for `Str*`. Empty
// when no declaration of the callee's name has a pointer at `at`.
fun tskPointerPointee(facts: *SemFacts, callee: *AstXmlNode, at: Int): AstXmlNode {
    if (facts == null) {
        return xmlEmptyNode()
    }
    val named: *List<Int> = facts.functionsByName.getPtr(xmlAttr(callee, AstNodeAttributeKind.Name))
    if (named == null) {
        return xmlEmptyNode()
    }
    for (fi in named) {
        val fact: *SemFnFact = *facts.functions[fi]
        if (xmlIsEmpty(fact.decl)) {
            continue
        }
        val params: List<AstXmlNode> = xmlChildren(fact.decl, AstNodeKind.Param)
        if (at >= params.size()) {
            continue
        }
        val paramType: AstXmlNode = semResolveTypeAlias(xmlChildPtr(params[at], AstNodeKind.Type), *facts.types)
        if (xmlKind(paramType) != AstNodeCategory.TypePointer) {
            continue
        }
        val inner: *AstXmlNode = xmlChildPtr(paramType, AstNodeKind.Inner)
        if (!xmlIsEmpty(inner)) {
            return semReRole(*inner, AstNodeKind.Type)
        }
    }
    return xmlEmptyNode()
}

// The type of the handle a task factory answers (`*Unit`, `CgTask.addTaskHelpers`) when `init`
// is a call to one: `<f>Task(...)` for a suspending `f`, the name the task lowering spells
// (`suspension`) and a program spells at `tasksSpawn(workTask(1))`. Empty for anything else.
// The factories are declared after the program's facts are collected (`collectFacts` runs
// before `collectAsync`), so the type pass cannot name what they answer, and the lowering's
// slot for one is left a declaration with no type.
fun tskFactoryHandleType(init: *AstXmlNode, asyncNames: *Dictionary<Str, AstXmlNode>): AstXmlNode {
    if (xmlKind(init) != AstNodeCategory.ExprCall) {
        return xmlEmptyNode()
    }
    val callee: *AstXmlNode = xmlChildPtr(init, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprName) {
        return xmlEmptyNode()
    }
    val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (!name.endsWith("Task") || !tskIsAsyncName(asyncNames, name.substr(0, name.size() - 4))) {
        return xmlEmptyNode()
    }
    return ilPointerNode(yldNamedType("Unit"))
}

// A *view*: `Span<T>`, or a `typealias` reaching one (`StrView`), through the program's types.
fun tskIsViewType(typeNode: *AstXmlNode, facts: *SemFacts): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    if (facts == null) {
        return semaIsSpanType(typeNode)
    }
    val resolved: AstXmlNode = semResolveTypeAlias(typeNode, *facts.types)
    return semaIsSpanType(resolved)
}

// Whether a type holds an indirection - a pointer, a counted reference, a view: what a value of
// it reaches is not storage of its own.
fun tskTypeHoldsIndirection(typeNode: *AstXmlNode, facts: *SemFacts): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind == AstNodeCategory.TypePointer || kind == AstNodeCategory.TypeReference) {
        return true
    }
    return tskIsViewType(typeNode, facts)
}

// The report for a `return` that hands out a view of the task's own storage: the rule, and the
// two ways out.
fun tskReturnedViewMessage(): Str {
    return "suspend: the returned view looks into the task's own storage, which is released before the caller reads the result; return the owner instead (a `List<T>`, a `Str`), or view the caller's storage through a pointer parameter (`spanOf(*xs)`)"
}

// The name a call's callee spells, or "" when it is not a plain name (a member/indirect call is
// not a suspension this lowering can express).
fun tskCallName(call: *AstXmlNode): Str {
    val callee: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
    if (xmlKind(callee) != AstNodeCategory.ExprName) {
        return ""
    }
    return xmlAttr(callee, AstNodeAttributeKind.Name)
}

// Whether an expression is a suspension: a call whose callee is an async name.
fun tskIsSuspension(node: *AstXmlNode, asyncNames: *Dictionary<Str, AstXmlNode>): Bool {
    if (xmlKind(node) != AstNodeCategory.ExprCall) {
        return false
    }
    val name: Str = tskCallName(node)
    if (name == "") {
        return false
    }
    return tskIsAsyncName(asyncNames, name)
}

data class TskMachinery(
    var decl: *AstXmlNode,
    var returnType: AstXmlNode,
    var hasValue: Bool,
    var asyncNames: *Dictionary<Str, AstXmlNode>,
    var fieldTypes: Dictionary<Str, AstXmlNode>,
    var fieldIds: Dictionary<Str, Int>,
    var fieldOrder: List<Str>,
    var nextField: Int,
    var suspensions: Int,
// The fields the rewrite gives a factory call's argument that has no storage of its own
// (`factoryArgument`), numbered like the suspensions.
    var arguments: Int,
    var facts: *SemFacts,
    // The body as the type pass sees it (`semTypeOfExpr`): the context a value's type is asked in.
    var body: *SemBody,
    // The returned view (`returnedViewsOwn`): whether the task answers a view at all; the
    // body's definitions, declared types and stores, read once before the rewrite moves
    // anything; and the names one `return` has read, cleared at each.
    var returnsView: Bool,
    var viewDefinitions: List<YldDefinition>,
    var viewTypes: Dictionary<Str, AstXmlNode>,
    var viewSeen: List<Str>,
    var viewStores: List<YldDefinition>,
    var viewHandedOver: List<Str>,
    var error: Str,
    var errorAt: AstXmlNode
) {

    fun fail(message: Str): Unit {
        if (this.error.isEmpty()) {
            this.error = message
        }
    }

    // The same, pointing at the statement the report is about.
    fun failAt(node: *AstXmlNode, message: Str): Unit {
        if (this.error.isEmpty()) {
            this.error = message
            this.errorAt = *node
        }
    }

    fun addField(name: Str, typeNode: AstXmlNode): Unit {
        if (this.fieldTypes.has(name)) {
            return
        }
        this.fieldTypes.insert(name, typeNode)
        this.fieldIds.insert(name, this.nextField)
        this.nextField++
        this.fieldOrder.append(name)
    }

    // The C++ member a field is emitted as: the id, never the source name (see `TskField`).
    fun member(name: Str): Str {
        if (!this.fieldIds.has(name)) {
            return ""
        }
        return tskFieldMember(*this.fieldIds.getPtr(name))
    }

    fun run(body: *List<AstXmlNode>): TskTask {
        // The protocol's calls this lowering makes are placed for the for-walk's proof
        // (`TaskCallees.kt`), as a suspension's two callees are where it is made.
        tskPlaceProtocol()
        val task: TskTask = TskTask(List<TskField>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(), "", xmlEmptyNode())
        // A literal a call takes by address is a declared local before the fields are
        // collected, so it is a field (`yldBindAddressedLiterals`): a view of it that a field
        // holds is read after the resume, when a local of the step that made it is gone.
        yldBindAddressedLiterals(body, this.facts)
        this.typeFactorySlots(body, 0)
        this.collectFields(body)
        if (!this.error.isEmpty()) {
            task.error = this.error
            task.errorAt = this.errorAt
            return task
        }
        // A task that answers a view has every `return` read back to the storage it views
        // (`returnedViewsOwn`), on the body as it stands before the rewrite.
        // The declared types of the body: what an argument's type is asked against
        // (`factoryArgument`), and the returned view's names (`returnedViewsOwn`).
        yldDeclaredTypes(body, this.viewTypes, 0)
        this.returnsView = this.hasValue && tskIsViewType(this.returnType, this.facts)
        if (this.returnsView) {
            yldDefinitions(body, this.viewDefinitions, 0)
            this.collectViewStores(body)
        }
        task.body = this.method(body)
        if (!this.error.isEmpty()) {
            task.error = this.error
            task.errorAt = this.errorAt
            return task
        }
        for (fieldName in this.fieldOrder) {
            if (!this.fieldTypes.has(fieldName)) {
                val fieldOrderText: Str = fieldName
                task.error = `internal: task field '@fieldOrderText' has no type`
                return task
            }
            val fieldType: *AstXmlNode = this.fieldTypes.getPtr(fieldName)
            task.fields.append(TskField(fieldName, this.member(fieldName), *fieldType))
        }
        return task
    }

    // ---- The returned view ----
    //
    // The caller copies a task's result out of the task and then releases the task
    // (`<f>_smResult(handle)`, then `tasksReleaseHandle`), so a view of the task's own storage
    // is dead on arrival whatever field the task kept it in (`impl_specs/async.md`, "Known
    // restrictions"). No slot rule can keep it, so a `return` that hands one out is reported,
    // at the `return` (`returnedViewsOwn`, called from `statements`).
    //
    // "A view" is the declared return type through its aliases (`tskIsViewType`), never a
    // callee's name; a task that does not answer one is not asked. "The task's own storage" is
    // the storage of every name the body declares - its locals, its lowering slots (locals of
    // `run()`) - and of a parameter it holds by value, which is the task's copy. The caller's
    // storage is reached through an indirection: a pointer parameter, directly or through a
    // copy of the pointer, or a view handed in. A static is the program's. A parameter is read
    // as the borrow rewrite left it: one the body only reads has been a pointer since before
    // the type pass.
    //
    // Every value is read by the type the type pass gives it (`typeOf`: the pass's own answer
    // for one expression). A value that *holds* an indirection - a view, a pointer, a counted
    // reference, read out of a name or out of a part of one - reaches storage of its own: where
    // it points is asked of the name's definitions (`copiesCallerStorage`), so a list of views
    // of the caller's text can hand one of them back. Anything else is stored where the place
    // it was read from is (`storageIsOwn`), and a callee *reading through* it - the receiver of
    // a member call, an argument at a pointer parameter - is lent that storage.
    //
    // A call is read by what it may view: its receiver, its arguments at pointer positions (by
    // the callee's declaration, `yldArgumentAddressed`), and by value the views and the
    // indirections it is handed, which it may hand back. A definition is an initializer or an
    // assignment. What else the body stores into a name is read once, before the rewrite
    // (`collectViewStores`): a method called on it with arguments stores what those arguments
    // are (`viewStores`), and a callee it is handed to by address any other way may store
    // anything (`viewHandedOver`). What the walk cannot read is reported, never passed.

    fun isParam(name: Str): Bool {
        for (*param in xmlChildren(this.decl, AstNodeKind.Param)) {
            if (xmlAttr(param, AstNodeAttributeKind.Name) == name) {
                return true
            }
        }
        return false
    }

    // The type a name was declared with: a parameter's own, else the one the type pass
    // spelled for the body's declaration of it; empty for a name the body does not declare.
    fun declaredTypeOf(name: Str): AstXmlNode {
        for (*param in xmlChildren(this.decl, AstNodeKind.Param)) {
            if (xmlAttr(param, AstNodeAttributeKind.Name) == name) {
                return xmlChild(param, AstNodeKind.Type)
            }
        }
        val declared: *AstXmlNode = this.viewTypes.getPtr(name)
        if (declared == null) {
            return xmlEmptyNode()
        }
        return *declared
    }

    // The type the type pass gives `expr` in this body, or empty when it names none.
    fun typeOf(expr: *AstXmlNode): AstXmlNode {
        if (this.body == null || this.facts == null || xmlIsEmpty(expr)) {
            return xmlEmptyNode()
        }
        return semTypeOfExpr(expr, this.facts, this.body, *this.viewTypes)
    }

    // Whether a name holds an indirection, by what it was declared with.
    fun holdsIndirection(name: Str): Bool {
        return tskTypeHoldsIndirection(this.declaredTypeOf(name), this.facts)
    }

    // Whether the value of `expr` holds an indirection: by the type the pass gives it, for a
    // name it could not type here by what the name was declared with, else no. So a value the
    // pass cannot type is read as storage of the place it came from - the side that reports.
    fun holdsIndirectionValue(expr: *AstXmlNode): Bool {
        val typed: AstXmlNode = this.typeOf(expr)
        if (!xmlIsEmpty(typed)) {
            return tskTypeHoldsIndirection(*typed, this.facts)
        }
        if (xmlKind(expr) == AstNodeCategory.ExprName) {
            val name: Str = xmlAttr(expr, AstNodeAttributeKind.Name)
            if (this.viewTypes.has(name)) {
                return this.holdsIndirection(name)
            }
        }
        return false
    }

    // Whether a type is a class the program declares: its methods reach its own storage, so
    // what they store into it does not come through their arguments.
    fun isUserClass(typeNode: *AstXmlNode): Bool {
        if (this.facts == null || xmlIsEmpty(typeNode)) {
            return false
        }
        val resolved: AstXmlNode = semResolveTypeAlias(typeNode, *this.facts.types)
        val kind: AstNodeCategory = xmlKind(resolved)
        if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
            return false
        }
        return this.facts.types.has(xmlAttr(resolved, AstNodeAttributeKind.Name))
    }

    // A callee's receiver that is a type, not storage: `Span<Int>.of(x)`, an enum's name.
    fun isTypeReceiver(receiver: *AstXmlNode): Bool {
        val kind: AstNodeCategory = xmlKind(receiver)
        if (kind == AstNodeCategory.ExprGenericName) {
            return true
        }
        if (kind != AstNodeCategory.ExprName || this.facts == null) {
            return false
        }
        val name: Str = xmlAttr(receiver, AstNodeAttributeKind.Name)
        return this.facts.types.has(name) || this.facts.enumNames.has(name)
    }

    // Whether the storage of `name` is the task's to lose: a name the body declares, or a
    // parameter it holds by value, that holds no indirection of its own. A pointer, a view or
    // a handle kept in a name reaches elsewhere; a static is the program's.
    fun isOwnStorage(name: Str): Bool {
        if (name == "" || this.holdsIndirection(name)) {
            return false
        }
        return this.viewTypes.has(name) || this.isParam(name)
    }

    // Whether `name` is a place of this task: declared in its body (of any type), or a
    // parameter it holds by value.
    fun isTaskPlace(name: Str): Bool {
        return this.viewTypes.has(name) || (this.isParam(name) && !this.holdsIndirection(name))
    }

    // Whether what a `return` hands out views the task's own storage.
    fun returnedViewsOwn(value: *AstXmlNode, depth: Int): Bool {
        if (depth > 64) {
            return true
        }
        val root: Str = yldRootName(value)
        if (root == "") {
            return this.constructionViewsOwn(value, depth)
        }
        if (xmlKind(value) == AstNodeCategory.ExprName) {
            return !this.copiesCallerStorage(root, depth)
        }
        return this.readOutOfPlaceViewsOwn(value, root, depth)
    }

    // Whether a value read out of a place rooted at `root` - a part of it (`parts[i]`,
    // `box.view`), or `*x` - is storage the task loses. A view or a pointer so read reaches
    // where it was pointed. `*x` reads through `x` when `x` is a pointer or a handle; anything
    // else is where the place is.
    fun readOutOfPlaceViewsOwn(expr: *AstXmlNode, root: Str, depth: Int): Bool {
        if (depth > 64) {
            return true
        }
        var value: *AstXmlNode = expr
        if (xmlKind(value) == AstNodeCategory.ExprDeref) {
            value = xmlChildPtr(value, AstNodeKind.Operand)
        }
        if (this.holdsIndirectionValue(value)) {
            return !this.copiesCallerStorage(root, depth)
        }
        return this.storageIsOwn(root, depth)
    }

    // Whether a value copied out of `name` may be handed out: the caller's own when `name` is
    // a parameter that holds an indirection; else what each of its definitions was made from,
    // what the body stored into it through a method, and nothing when a callee was handed it
    // by address. A name met before has had all of them read.
    fun copiesCallerStorage(name: Str, depth: Int): Bool {
        if (depth > 64) {
            return false
        }
        if (yldHasName(this.viewSeen, name)) {
            return true
        }
        yldAddName(this.viewSeen, name)
        if (this.isParam(name) && this.holdsIndirection(name)) {
            return true
        }
        for (*definition in this.viewDefinitions) {
            if (definition.target == name) {
                if (this.returnedViewsOwn(*definition.value, depth + 1)) {
                    return false
                }
            }
        }
        for (*store in this.viewStores) {
            if (store.target == name) {
                if (this.storedViewsOwn(*store.value, depth + 1)) {
                    return false
                }
            }
        }
        return !yldHasName(this.viewHandedOver, name)
    }

    // Whether a callee reading through `name` would be lent the task's own storage: a
    // parameter taken by value is the task's copy; what an indirection holds is asked where it
    // came from; anything else the body declares is the task's, and a static the program's. A
    // name neither declares is not a shape this walk reads.
    fun storageIsOwn(name: Str, depth: Int): Bool {
        if (depth > 64) {
            return true
        }
        if (this.isParam(name)) {
            return !this.holdsIndirection(name)
        }
        if (this.holdsIndirection(name)) {
            return !this.copiesCallerStorage(name, depth)
        }
        if (!this.viewTypes.has(name)) {
            return this.facts == null || !this.facts.statics.has(name)
        }
        return true
    }

    // Whether a callee reading through `expr` - the receiver of a member call, an argument at
    // a pointer parameter - would be lent the task's own storage. What is no place is a value
    // made here (`listOf(1, 2)`, a call's result): nothing here to vouch for it.
    fun readThroughViewsOwn(expr: *AstXmlNode, depth: Int): Bool {
        if (depth > 64) {
            return true
        }
        val root: Str = yldRootName(expr)
        if (root == "") {
            return true
        }
        return this.readOutOfPlaceViewsOwn(expr, root, depth)
    }

    // Whether a value a callee takes by value may come back as a view of the task's own
    // storage: only a view or an indirection can, and it is read like a returned one. A scalar
    // or a container is the callee's copy.
    fun byValueViewsOwn(value: *AstXmlNode, depth: Int): Bool {
        if (depth > 64) {
            return true
        }
        if (!this.holdsIndirectionValue(value)) {
            return false
        }
        return this.returnedViewsOwn(value, depth)
    }

    // A callee that is a type the program declares: a construction, whose arguments are
    // copied into its fields - by value, every one.
    fun isConstruction(callee: *AstXmlNode): Bool {
        if (this.facts == null || xmlKind(callee) != AstNodeCategory.ExprName) {
            return false
        }
        val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
        return this.facts.types.has(name) && !this.facts.functionsByName.has(name)
    }

    // Whether an argument lends the callee the task's own storage.
    fun argumentViewsOwn(arg: *AstXmlNode, callee: *AstXmlNode, at: Int, packs: Bool, depth: Int): Bool {
        if (!this.isConstruction(callee) && yldArgumentAddressed(this.facts, callee, at, packs)) {
            return this.readThroughViewsOwn(arg, depth)
        }
        return this.byValueViewsOwn(arg, depth)
    }

    // A construction: `&x` is the storage of `x`; a call is read by what it may view; anything
    // else by its parts.
    fun constructionViewsOwn(value: *AstXmlNode, depth: Int): Bool {
        val kind: AstNodeCategory = xmlKind(value)
        if (kind == AstNodeCategory.ExprRef) {
            val boxed: Str = yldRootName(xmlChildPtr(value, AstNodeKind.Operand))
            if (boxed == "") {
                return true
            }
            return this.storageIsOwn(boxed, depth)
        }
        if (kind == AstNodeCategory.ExprCall) {
            val callee: *AstXmlNode = xmlChildPtr(value, AstNodeKind.Callee)
            if (xmlKind(callee) == AstNodeCategory.ExprMember) {
                val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
                if (!this.isTypeReceiver(receiver)) {
                    if (this.readThroughViewsOwn(receiver, depth)) {
                        return true
                    }
                }
            }
            if (this.callArgsViewOwn(value, callee, depth)) {
                return true
            }
            return false
        }
        for (*child in value.Children) {
            if (yldLiteralType(child) == "" && xmlKind(child) != AstNodeCategory.ExprLambda) {
                if (this.returnedViewsOwn(child, depth + 1)) {
                    return true
                }
            }
        }
        return false
    }

    // Whether any argument of a call lends the callee the task's own storage.
    fun callArgsViewOwn(call: *AstXmlNode, callee: *AstXmlNode, depth: Int): Bool {
        val packs: Bool = this.callPacks(call)
        var at: Int = 0
        for (*arg in xmlChildren(call, AstNodeKind.Arg)) {
            if (this.argumentViewsOwn(arg, callee, at, packs, depth)) {
                return true
            }
            at++
        }
        return false
    }

    // Whether a call packs its trailing arguments into its callee's last parameter (the
    // frame's rule, `packStart`): it does, unless that parameter's one argument is a list
    // already (`spanOf(xs)`), which is the list itself and is taken as the parameter spells
    // it. What nothing declares, and a construction, are read as taken by address - the side
    // that reports; a literal is never a list.
    fun callPacks(call: *AstXmlNode): Bool {
        val args: List<AstXmlNode> = xmlChildren(call, AstNodeKind.Arg)
        if (args.size() == 0) {
            return true
        }
        val last: AstXmlNode = args[args.size() - 1]
        if (yldLiteralType(*last) != "") {
            return true
        }
        val root: Str = yldRootName(*last)
        if (root == "") {
            return false
        }
        val typeNode: AstXmlNode = this.declaredTypeOf(root)
        if (xmlIsEmpty(typeNode)) {
            return false
        }
        return xmlIsEmpty(semListTypeOf(typeNode))
    }

    // What a method call stored into its receiver: each of its arguments, as a call's argument
    // is read.
    fun storedViewsOwn(call: *AstXmlNode, depth: Int): Bool {
        return this.callArgsViewOwn(call, xmlChildPtr(call, AstNodeKind.Callee), depth)
    }

    // What the body may store into a place, read once before the rewrite: a method called on
    // the place with arguments, by those arguments (`viewStores`); and a callee the place is
    // handed to by address any other way, which may store anything (`viewHandedOver`). A
    // method of a class the program declares may store a view of its own object into itself,
    // whatever its arguments; a method of another type, called with no argument, stores
    // nothing a `return` could hand out. A lambda is not entered: its captures are copies.
    fun collectViewStores(stmts: *List<AstXmlNode>): Unit {
        for (*stmt in stmts) {
            this.storesIn(stmt, 0)
        }
    }

    fun storesIn(node: *AstXmlNode, depth: Int): Unit {
        if (depth > 256) {
            return
        }
        val kind: AstNodeCategory = xmlKind(node)
        if (kind == AstNodeCategory.ExprLambda) {
            return
        }
        if (kind == AstNodeCategory.ExprCall) {
            val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
            if (xmlKind(callee) == AstNodeCategory.ExprMember) {
                val receiver: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
                val receiverName: Str = yldRootName(receiver)
                if (xmlKind(receiver) == AstNodeCategory.ExprName && !this.isTypeReceiver(receiver)
                    && this.isOwnStorage(receiverName)
                ) {
                    if (this.isUserClass(this.declaredTypeOf(receiverName))) {
                        yldAddName(this.viewHandedOver, receiverName)
                    } else if (xmlCount(node, AstNodeKind.Arg) > 0) {
                        this.viewStores.append(YldDefinition(receiverName, *node))
                    }
                } else {
                    this.noteHandedOver(receiver)
                }
            }
            val packs: Bool = this.callPacks(node)
            val construction: Bool = this.isConstruction(callee)
            var at: Int = 0
            for (*arg in xmlChildren(node, AstNodeKind.Arg)) {
                if (!construction && yldArgumentAddressed(this.facts, callee, at, packs)) {
                    this.noteHandedOver(arg)
                }
                at++
            }
        }
        for (*child in node.Children) {
            this.storesIn(child, depth + 1)
        }
    }

    fun noteHandedOver(expr: *AstXmlNode): Unit {
        val name: Str = this.handedOverName(expr)
        if (name != "" && this.isTaskPlace(name)) {
            yldAddName(this.viewHandedOver, name)
        }
    }

    // The place a callee is handed by address: `*x`, the address of `x`'s own storage - to
    // store into, or to overwrite when `x` holds an indirection; a part of a place that is
    // stored in it (`fill(*parts[0])`). A pointer, a view or a handle handed over is read
    // through, into where it points. `&x` boxes a copy. Or "".
    fun handedOverName(expr: *AstXmlNode): Str {
        var value: *AstXmlNode = expr
        var byAddress: Bool = false
        if (xmlKind(value) == AstNodeCategory.ExprDeref) {
            value = xmlChildPtr(value, AstNodeKind.Operand)
            byAddress = xmlKind(value) == AstNodeCategory.ExprName
        }
        val root: Str = yldRootName(value)
        if (root == "") {
            return ""
        }
        if (byAddress) {
            return root
        }
        if (this.holdsIndirectionValue(value)) {
            return ""
        }
        return root
    }

    // The slots a task factory's handle is left in (`tskFactoryHandleType`), given the type
    // and split the way the finishing splits a typed slot: the bare declaration, and the call
    // as an assignment where it was written, in this list and in the blocks under it; the
    // answer is whether anything changed.
    //
    // An untyped slot keeps its initializer, since `auto` needs one at the declaration, and
    // `method` hoists every slot's declaration above the dispatcher - so the factory call ran
    // at the top of *every* entry, before the statements that give it its inputs.
    // `suspend fun main() { val k: Int = 3; tasksSpawn(workTask(k)) }` built the child with
    // `k` still unset, and printed `0` (`stress/spawn`).
    fun typeFactorySlots(stmts: *List<AstXmlNode>, depth: Int): Bool {
        if (depth > 128) {
            return false
        }
        var out: List<AstXmlNode> = List<AstXmlNode>()
        var changed: Bool = false
        var i: Int = 0
        while (i < stmts.size()) {
            val stmt: *AstXmlNode = *stmts[i]
            i++
            if (tskIsSlotDecl(stmt) && xmlIsEmpty(xmlChildPtr(stmt, AstNodeKind.Type))) {
                val handle: AstXmlNode = tskFactoryHandleType(xmlChildPtr(stmt, AstNodeKind.Init), this.asyncNames)
                if (!xmlIsEmpty(handle)) {
                    var kids: List<AstXmlNode> = List<AstXmlNode>()
                    var typed: AstXmlNode = handle
                    typed.name = AstNodeKind.Type
                    kids.append(typed)
                    out.append(exprLike(stmt, kids))
                    val line: Int = xmlLine(stmt)
                    val column: Int = xmlColumn(stmt)
                    var assign: AstXmlNode = linStmt(AstNodeCategory.StmtAssign, line, column)
                    assign.attributes.append(AstNodeAttribute(AstNodeAttributeKind.Op, "="))
                    xmlAddChild(
                        assign, linName(AstNodeKind.Target, xmlAttr(stmt, AstNodeAttributeKind.Name), line, column)
                    )
                    var value: AstXmlNode = xmlChild(stmt, AstNodeKind.Init)
                    value.name = AstNodeKind.Value
                    xmlAddChild(assign, value)
                    out.append(assign)
                    changed = true
                    continue
                }
            }
            var current: AstXmlNode = *stmt
            if (xmlKind(stmt) == AstNodeCategory.StmtBlock) {
                // A block's statements are read out, walked, and put back when one changed.
                var inner: List<AstXmlNode> = yldContainerStmts(stmt, AstNodeKind.Body)
                if (this.typeFactorySlots(inner, depth + 1)) {
                    val bodyNode: AstXmlNode = exprLike(xmlChildPtr(stmt, AstNodeKind.Body), inner)
                    current = exprReplaceRole(stmt, AstNodeKind.Body, linOne(bodyNode))
                    changed = true
                }
            }
            out.append(current)
        }
        if (!changed) {
            return false
        }
        stmts.clear()
        for (*stmt in out) {
            stmts.append(stmt)
        }
        return true
    }

    // The class's own fields: the parameters and every local (all of them, since a suspension can
    // happen anywhere), plus `result` when the callee answers a value. The child handles are added
    // as the suspensions are met.
    fun collectFields(body: List<AstXmlNode>): Unit {
        if (this.hasValue) {
            this.addField("result", this.returnType)
        }
        val receiver: *AstXmlNode = xmlChildPtr(this.decl, AstNodeKind.Receiver)
        if (!xmlIsEmpty(receiver)) {
            this.fail("suspend: an extension function's receiver is not supported yet")
            return
        }
        val params: List<AstXmlNode> = xmlChildren(this.decl, AstNodeKind.Param)
        for (*param in params) {
            val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
            if (name == "this") {
                this.fail("suspend: a `this` parameter is not supported yet")
                return
            }
            val typeNode: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
            if (xmlIsEmpty(typeNode)) {
                this.fail(`suspend: the parameter '@name' has no type`)
                return
            }
            this.addField(name, *typeNode)
        }
        this.collectLocals(body, 0)
        if (!this.error.isEmpty()) {
            return
        }
        this.collectHeldSlots(body)
    }

    // The lowering's slots a field holds the address of (`yldHeldSlots`), and those live across
    // a suspension (`yldLiveSlots`): fields too, each with the type the type pass gave its
    // declaration - what lets a `for` over a container or a range sit around a suspension. A
    // suspension's arguments are the child task's fields, so they are read as held outright.
    // A slot the pass could not type stays the local it was (the handle a factory answers is
    // one): there is no field to make of it.
    fun collectHeldSlots(body: List<AstXmlNode>): Unit {
        var retained: List<AstXmlNode> = List<AstXmlNode>()
        this.suspensionCalls(body, retained, 0)
        val live: List<Str> = yldLiveSlots(body, this.asyncNames)
        var held: List<Str> = yldHeldSlots(body, this.fieldOrder, retained)
        for (name in live) {
            yldAddName(held, name)
        }
        if (held.size() == 0) {
            return
        }
        var types: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
        yldDeclaredTypes(body, types, 0)
        for (name in held) {
            val declared: *AstXmlNode = types.getPtr(name)
            if (declared == null) {
                continue
            }
            this.addField(name, *declared)
        }
    }

    // Every call the rewrite turns into a suspension, in statement order.
    fun suspensionCalls(stmts: *List<AstXmlNode>, out: *List<AstXmlNode>, depth: Int): Unit {
        if (depth > 128) {
            return
        }
        for (*stmt in stmts) {
            val kind: AstNodeCategory = xmlKind(stmt)
            when (kind) {
                AstNodeCategory.StmtVarDecl -> {
                    this.noteSuspension(xmlChildPtr(stmt, AstNodeKind.Init), out)
                }

                AstNodeCategory.StmtAssign -> {
                    this.noteSuspension(xmlChildPtr(stmt, AstNodeKind.Value), out)
                }

                AstNodeCategory.StmtExprStmt -> {
                    this.noteSuspension(xmlChildPtr(stmt, AstNodeKind.Expr), out)
                }

                AstNodeCategory.StmtReturn -> {
                    this.noteSuspension(xmlChildPtr(stmt, AstNodeKind.Value), out)
                }

                else -> {
                }
            }
            this.suspensionCalls(tskContainerStmts(stmt, AstNodeKind.Body), out, depth + 1)
            this.suspensionCalls(tskContainerStmts(stmt, AstNodeKind.Then), out, depth + 1)
            this.suspensionCalls(tskContainerStmts(stmt, AstNodeKind.Else), out, depth + 1)
        }
    }

    fun noteSuspension(node: *AstXmlNode, out: *List<AstXmlNode>): Unit {
        if (tskIsSuspension(node, this.asyncNames)) {
            out.append(node)
        }
    }

    // A guard on the walk's own depth. The statement tree is a tree, so this can only fire if
    // something re-parented a node into its own descendants - which used to be a silent stack
    // overflow in the compiler. Failing the compile loudly is the assert `impl_specs/async.md`
    // asks for: unsafe input should be an error we can read, not a crash.
    fun collectLocals(body: List<AstXmlNode>, depth: Int): Unit {
        if (depth > 128) {
            this.fail("suspend: the body nests deeper than the lowering allows (a cycle in the AST?)")
            return
        }
        for (*stmt in body) {
            if (!this.error.isEmpty()) {
                return
            }
            if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
                val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
                // The lowering's own temporaries (`_sm_expr<n>`) stay *locals* while they are one
                // statement's temporary; those a field holds the address of are added as fields
                // after this walk (`collectHeldSlots`). What a suspension binds is a field of
                // its own, made when that statement is lowered.
                if (!linIsSlotName(name)) {
                    val typeNode: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Type)
                    if (xmlIsEmpty(typeNode)) {
                        if (semaIsForMachine(stmt)) {
                            this.fail("suspend: a `for` over a machine cannot cross a suspension; collect the values into a `List` first")
                            return
                        }
                        this.fail(`suspend: the local '@name' has no type to make a field of`)
                        return
                    }
                    this.addField(name, *typeNode)
                }
                // A slot the extractor made stays a local here; one a suspension *binds* becomes a
                // field when that statement is lowered.
            }
            this.collectLocals(tskContainerStmts(stmt, AstNodeKind.Body), depth + 1)
            this.collectLocals(tskContainerStmts(stmt, AstNodeKind.Then), depth + 1)
            this.collectLocals(tskContainerStmts(stmt, AstNodeKind.Else), depth + 1)
        }
    }

    // The `run()` body: the dispatcher, the body itself, and the end label's completion. Every
    // re-entry lands on the resume label the dispatcher jumps to.
    fun method(body: List<AstXmlNode>): List<AstXmlNode> {
        var rewritten: List<AstXmlNode> = List<AstXmlNode>()
        for (*stmt in body) {
            this.statements(stmt, *rewritten)
        }
        // The lowering's own temporaries (`_sm_expr<n>`) stay locals, and their declarations are what
        // the body carries. A jump to a resume label crosses the region they would sit in, so the
        // emitter - which scopes a declaration a jump crosses in a block of its own - would put them
        // inside a block the resume label, and every statement after it, escapes; the C++ then reads
        // a slot out of scope. Hoisting them above the dispatcher keeps them in the body's outermost
        // scope, which the whole lowered body - the dispatcher's targets included - can reach.
        var slots: List<AstXmlNode> = List<AstXmlNode>()
        var rest: List<AstXmlNode> = List<AstXmlNode>()
        for (*stmt in rewritten) {
            if (tskIsSlotDecl(stmt)) {
                slots.append(*stmt)
            } else {
                rest.append(*stmt)
            }
        }
        var out: List<AstXmlNode> = List<AstXmlNode>()
        for (*decl in slots) {
            out.append(*decl)
        }
        out.append(
            yldJumpWhen(yldBinary("==", tskBranchCall(), yldIntLiteral(-1)), tskEndLabel())
        )
        var branch: Int = 1
        while (branch <= this.suspensions) {
            out.append(
                yldJumpWhen(yldBinary("==", tskBranchCall(), yldIntLiteral(branch)), tskLabel(branch))
            )
            branch++
        }
        for (*stmt in rest) {
            out.append(*stmt)
        }
        out.append(linLabel(tskEndLabel(), 0, 0))
        out.append(yldExprStmt(tskCallNamed("tasksFinish", List<AstXmlNode>())))
        out.append(tskVoidReturn())
        return out
    }

    // The completion a `return` (or the end of a unit body) arms: `tasksFinish()` then out.
    fun completion(out: *List<AstXmlNode>): Unit {
        out.append(yldExprStmt(tskCallNamed("tasksFinish", List<AstXmlNode>())))
        out.append(tskVoidReturn())
    }

    // `h = <f>Task(args); tasksSuspendAt(h, k); return; LTk:; <target> = <f>_smResult(h);
    // tasksReleaseHandle(h); h = null;`
    //
    // The target is a *field* of the task: the value is written after the resume label, so
    // whatever holds it has to live across the suspension - a field does, a local would not (the
    // resume label sits outside the block the extractor wrapped the call in). `bindName` is the
    // target's own name when it is a plain local or slot, and `bindPlace` an already-rewritten
    // place otherwise (`this.result` for a `return`).
    fun suspension(
        call: *AstXmlNode, bindName: Str, bindPlace: AstXmlNode, hasBind: Bool, out: *List<AstXmlNode>
    ): Unit {
        val calleeName: Str = tskCallName(call)
        if (calleeName == "") {
            this.fail("suspend: a suspension's callee must be a plain function name")
            return
        }
        // The two names made below are placed for the for-walk's proof (`TaskCallees.kt`):
        // the reader of the child's answer here, the factory once its arguments stand.
        tskPlaceSuspension(calleeName)
        this.suspensions++
        val at: Int = this.suspensions
        val handleName: Str = tskHandleField(at)
        // The child handle is a `RawPtr` (`void*`): the task type is not a name this lowering
        // knows, and `*Unit` is exactly the opaque pointer the RTL protocol takes.
        this.addField(handleName, ilPointerNode(yldNamedType("Unit")))
        val handle: Str = this.member(handleName)
        val calleeReturn: AstXmlNode = tskCalleeReturn(this.asyncNames, calleeName)
        val hasResult: Bool = !xmlIsEmpty(calleeReturn)
        var target: AstXmlNode = bindPlace
        if (hasBind && bindName != "") {
            // The callee's answer is what the name holds, which is the type the field takes.
            this.addField(bindName, calleeReturn)
            target = yldThisMember(this.member(bindName))
        }
        // `h = <f>Task(args)`: the child task, its parameters filled, parked on the loop by the
        // `tasksSuspendAt` that follows. The arguments are converted here (`factoryArgument`):
        // no pass before this one converts them, the factory's declaration being the emitter's.
        val calleeNode: *AstXmlNode = xmlChildPtr(call, AstNodeKind.Callee)
        val argNodes: List<AstXmlNode> = xmlChildren(call, AstNodeKind.Arg)
        var lastIsList: Bool = false
        if (argNodes.size() > 0) {
            val last: AstXmlNode = argNodes[argNodes.size() - 1]
            val lastType: AstXmlNode = this.typeOf(*last)
            if (!xmlIsEmpty(lastType) && !xmlIsEmpty(semListTypeOf(lastType))) {
                lastIsList = true
            }
        }
        // A pack is one fresh list, and the callee reads it when *its* task runs: so the list
        // is made in a field of the caller's, before the factory call, and handed on like any
        // field's value (`factoryArgument`: the borrow for a pointer parameter, the callee's
        // copy for a value one). The step's own storage would be a dead frame by then.
        val packAt: Int = tskPackStart(this.facts, calleeNode, argNodes.size(), lastIsList)
        var packName: Str = ""
        if (packAt >= 0) {
            val listType: AstXmlNode = tskPackListType(this.facts, calleeNode, packAt)
            if (xmlIsEmpty(listType)) {
                this.failAt(call, "suspend: internal: a packed argument list whose parameter has no type")
                return
            }
            this.arguments++
            packName = "_sm_arg" + this.arguments.toString()
            this.addField(packName, listType)
            val packed: List<AstXmlNode> = List<AstXmlNode>()
            var packIndex: Int = 0
            for (*arg in argNodes) {
                if (packIndex >= packAt) {
                    packed.append(this.expr(arg))
                }
                packIndex++
            }
            out.append(yldAssign(yldThisMember(this.member(packName)), tskCallNamed("listOf", *packed)))
        }
        var args: List<AstXmlNode> = List<AstXmlNode>()
        // `position` is the argument's; `at` above is the suspension's number, and the two must
        // not share a name: the resume branch and its label are numbered by `at`.
        var position: Int = 0
        for (*arg in argNodes) {
            if (packAt < 0 || position < packAt) {
                args.append(this.factoryArgument(arg, calleeNode, position, out))
            } else {
                if (position == packAt) {
                    // The packed elements went into the list; the list is the argument - a
                    // field of this task, so it is not lowered again (a `this` member node is
                    // the rewrite's own final shape): the field's address for a pointer
                    // parameter, the field itself for a value one.
                    val listPlace: AstXmlNode = yldThisMember(this.member(packName))
                    if (yldArgumentAddressed(this.facts, calleeNode, position, false)) {
                        args.append(yldDeref(listPlace))
                    } else {
                        args.append(listPlace)
                    }
                }
            }
            if (!this.error.isEmpty()) {
                return
            }
            position++
        }
        // Placed by what the callee writes, with the arguments as they stand here
        // (`tskPlaceFactory`, TaskCallees.kt).
        tskPlaceFactory(*calleeName, args.size())
        val factoryCall: AstXmlNode = yldCall(linName(AstNodeKind.Callee, calleeName + "Task", 0, 0), args)
        out.append(yldAssign(yldThisMember(handle), factoryCall))
        out.append(
            yldExprStmt(
                tskCallNamed(
                    "tasksSuspendAt",
                    listOf<AstXmlNode>(yldThisMember(handle), yldIntLiteral(at))
                )
            )
        )
        out.append(tskVoidReturn())
        out.append(linLabel(tskLabel(at), 0, 0))
        if (hasResult && hasBind) {
            out.append(
                yldAssign(
                    target,
                    yldCall(
                        linName(AstNodeKind.Callee, calleeName + "_smResult", 0, 0),
                        listOf<AstXmlNode>(yldThisMember(handle))
                    )
                )
            )
        }
        out.append(
            yldExprStmt(
                tskCallNamed(
                    "tasksReleaseHandle",
                    listOf<AstXmlNode>(yldThisMember(handle))
                )
            )
        )
        out.append(
            yldAssign(yldThisMember(handle), yldExpr(AstNodeCategory.ExprNullLit))
        )
    }

    // ---- A factory call's arguments ----
    //
    // The factory takes the callee's parameters as the borrow rewrite left them
    // (`CgTask.addTaskHelpers` copies them): a container the callee only reads is a `*T`. Every
    // other call converts its arguments per the callee's declaration (`convertArgument`,
    // `packArguments`), but the factory has none the lowering can read - it is registered in the
    // emitter's table after the program's facts are collected - so its call reached C++ with its
    // arguments as written: a `Str` where the factory wanted a `Str*` (`C2664`).
    //
    // A pointer parameter is the borrow, and here the borrow outlives the call: the callee reads
    // through the address when *its* task runs, after this step has returned. So the address has
    // to be storage that lives as long as the caller. The child holds the caller, counted, while
    // it runs (`Task::suspendOn`), and the caller resumes only once the child has finished - so a
    // field of the caller's task is exactly that, and a static is the program's. A declared local
    // is a field; so is a lowering's slot the suspension names (`collectHeldSlots`); a literal is
    // bound to one before the fields are collected (`yldBindAddressedLiterals`). Anything else -
    // a slot that stayed a local, a value made in the argument - is copied into a field of its
    // own first: the one address that must not be passed is that of a local of the step, which
    // would build and read a dead frame.
    //
    // By value the argument is the callee's own copy, as for any call. An argument that already
    // is an address, or a handle, goes as written. A pack would need a fresh list in a field, and
    // is reported rather than built half-way (`suspension`).

    fun factoryArgument(arg: *AstXmlNode, callee: *AstXmlNode, at: Int, out: *List<AstXmlNode>): AstXmlNode {
        val lowered: AstXmlNode = this.expr(arg)
        if (!yldArgumentAddressed(this.facts, callee, at, false)) {
            // By value: the callee's copy.
            return lowered
        }
        val actual: AstXmlNode = this.typeOf(arg)
        val actualKind: AstNodeCategory = xmlKind(actual)
        if (actualKind == AstNodeCategory.TypePointer || actualKind == AstNodeCategory.TypeReference) {
            return lowered
        }
        if (xmlIsEmpty(actual) && xmlKind(arg) == AstNodeCategory.ExprDeref) {
            // `*x` as the source spelled it: an address, or a read through a pointer.
            return lowered
        }
        if (this.placeOutlivesStep(*lowered)) {
            // The address of the place itself - `&(this->x)`, never of a copy of it.
            return yldDeref(lowered)
        }
        // Storage of this step: a copy in a field of the task, then the field's address.
        val pointee: AstXmlNode = tskPointerPointee(this.facts, callee, at)
        if (xmlIsEmpty(pointee)) {
            this.failAt(
                arg,
                "suspend: internal: the argument is taken by address and no declaration of the callee says what it points at"
            )
            return lowered
        }
        this.arguments++
        val name: Str = "_sm_arg" + this.arguments.toString()
        this.addField(name, pointee)
        val place: AstXmlNode = yldThisMember(this.member(name))
        out.append(yldAssign(place, lowered))
        return yldDeref(place)
    }

    // Whether a lowered expression is a place whose storage outlives this step: one rooted at a
    // field of the task (through `this`), or at a static. `*p` reads through `p` into storage
    // this walk does not know, so it does not.
    fun placeOutlivesStep(node: *AstXmlNode): Bool {
        var place: *AstXmlNode = node
        var guard: Int = 0
        while (guard < 64) {
            guard++
            val kind: AstNodeCategory = xmlKind(place)
            when (kind) {
                AstNodeCategory.ExprName -> {
                    val name: Str = xmlAttr(place, AstNodeAttributeKind.Name)
                    if (name == "this") {
                        return true
                    }
                    return this.facts != null && this.facts.statics.has(name)
                }

                AstNodeCategory.ExprMember, AstNodeCategory.ExprIndex -> {
                    place = xmlChildPtr(place, AstNodeKind.Receiver)
                }

                else -> {
                    return false
                }
            }
        }
        return false
    }

    fun statements(stmt: *AstXmlNode, out: *List<AstXmlNode>): Unit {
        if (!this.error.isEmpty()) {
            return
        }
        val kind: AstNodeCategory = xmlKind(stmt)
        when (kind) {
            AstNodeCategory.StmtVarDecl -> {
                val name: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
                val init: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Init)
                if (!xmlIsEmpty(init) && tskIsSuspension(init, this.asyncNames)) {
                    this.suspension(init, name, xmlEmptyNode(), true, out)
                    return
                }
                // A user field: its declaration emits nothing, and its initializer (when there is
                // one) runs where it was written.
                if (this.fieldTypes.has(name)) {
                    if (!xmlIsEmpty(init)) {
                        out.append(yldAssign(yldThisMember(this.member(name)), this.expr(init)))
                    }
                    return
                }
                // A slot: the lowering's own temporary, which stays a local.
                if (linIsSlotName(name)) {
                    var children: List<AstXmlNode> = List<AstXmlNode>()
                    val declared: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Type)
                    if (!xmlIsEmpty(declared)) {
                        var declaredChild: AstXmlNode = declared
                        declaredChild.name = AstNodeKind.Type
                        children.append(declaredChild)
                    }
                    if (!xmlIsEmpty(init)) {
                        var initChild: AstXmlNode = this.expr(init)
                        initChild.name = AstNodeKind.Init
                        children.append(initChild)
                    }
                    out.append(yldWithChildren(stmt, children))
                    return
                }
                return
            }

            AstNodeCategory.StmtAssign -> {
                val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
                if (tskIsSuspension(value, this.asyncNames)) {
                    val targetNode: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Target)
                    if (xmlKind(targetNode) == AstNodeCategory.ExprName) {
                        this.suspension(
                            value, xmlAttr(targetNode, AstNodeAttributeKind.Name),
                            xmlEmptyNode(), true, out
                        )
                    } else {
                        this.suspension(value, "", this.expr(targetNode), true, out)
                    }
                    return
                }
                var children: List<AstXmlNode> = List<AstXmlNode>()
                var target: AstXmlNode = this.expr(xmlChildPtr(stmt, AstNodeKind.Target))
                target.name = AstNodeKind.Target
                children.append(target)
                var valueChild: AstXmlNode = this.expr(value)
                valueChild.name = AstNodeKind.Value
                children.append(valueChild)
                out.append(yldWithChildren(stmt, children))
                return
            }

            AstNodeCategory.StmtExprStmt -> {
                val inner: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Expr)
                if (tskIsSuspension(inner, this.asyncNames)) {
                    this.suspension(inner, "", xmlEmptyNode(), false, out)
                    return
                }
                var children: List<AstXmlNode> = List<AstXmlNode>()
                var exprChild: AstXmlNode = this.expr(inner)
                exprChild.name = AstNodeKind.Expr
                children.append(exprChild)
                out.append(yldWithChildren(stmt, children))
                return
            }

            AstNodeCategory.StmtReturn -> {
                val value: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Value)
                if (xmlIsEmpty(value)) {
                    this.completion(out)
                    return
                }
                if (tskIsSuspension(value, this.asyncNames)) {
                    if (!this.hasValue) {
                        this.fail("suspend: a `return` of a suspension in a function that answers nothing")
                        return
                    }
                    this.suspension(value, "", yldThisMember(this.member("result")), true, out)
                    this.completion(out)
                    return
                }
                if (this.hasValue) {
                    // A view of the task's own storage is dead on arrival (`returnedViewsOwn`).
                    if (this.returnsView) {
                        this.viewSeen.clear()
                        if (this.returnedViewsOwn(value, 0)) {
                            this.failAt(stmt, tskReturnedViewMessage())
                            return
                        }
                    }
                    out.append(yldAssign(yldThisMember(this.member("result")), this.expr(value)))
                } else {
                    // A value the signature does not carry is still evaluated, so nothing
                    // silently disappears.
                    out.append(yldExprStmt(this.expr(value)))
                }
                this.completion(out)
                return
            }

            AstNodeCategory.StmtIfTrue, AstNodeCategory.StmtIfFalse -> {
                val cond: AstXmlNode = this.expr(xmlChildPtr(stmt, AstNodeKind.Cond))
                out.append(
                    linCondJump(
                        kind, cond, xmlAttr(stmt, AstNodeAttributeKind.Name),
                        xmlLine(stmt), xmlColumn(stmt)
                    )
                )
                return
            }

            AstNodeCategory.StmtBlock -> {
                var inner: List<AstXmlNode> = List<AstXmlNode>()
                val children: List<AstXmlNode> = tskContainerStmts(stmt, AstNodeKind.Body)
                for (*child in children) {
                    this.statements(child, inner)
                }
                out.append(linBlock(inner, xmlLine(stmt), xmlColumn(stmt)))
                return
            }
        }
        out.append(stmt)
    }

    fun expr(node: *AstXmlNode): AstXmlNode {
        return this.exprAt(node, false)
    }

    fun exprAt(node: AstXmlNode, base: Bool): AstXmlNode {
        if (!this.error.isEmpty()) {
            return node
        }
        if (xmlKind(node) == AstNodeCategory.ExprName) {
            val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
            if (name == "this") {
                return yldThisMember("")
            }
            if (this.fieldTypes.has(name)) {
                return yldThisMember(this.member(name))
            }
            return node
        }
        var copyNode: AstXmlNode = node
        var rebuilt: AstXmlNode = AstXmlNode(
            copyNode.name, copyNode.kind, copyNode.attributes,
            Array<AstXmlNode>()
        )
        val bases: Bool = xmlKind(node) == AstNodeCategory.ExprMember || xmlKind(node) == AstNodeCategory.ExprIndex
        for (childNode in copyNode.Children) {
            var child: AstXmlNode = this.exprAt(childNode, bases)
            child.name = childNode.name
            xmlAddChild(rebuilt, child)
        }
        return rebuilt
    }
}

// The rewrite: one suspending body into the task that runs it.
fun linLowerAsync(
    decl: *AstXmlNode, returnType: AstXmlNode, hasValue: Bool, asyncNames: *Dictionary<Str, AstXmlNode>,
    linearBody: List<AstXmlNode>, facts: *SemFacts, body: *SemBody
): TskTask {
    var machinery: TskMachinery = TskMachinery(
        decl, returnType, hasValue, asyncNames,
        Dictionary<Str, AstXmlNode>(), Dictionary<Str, Int>(), List<Str>(), 0, 0, 0, facts, body,
        false, List<YldDefinition>(), Dictionary<Str, AstXmlNode>(), List<Str>(),
        List<YldDefinition>(), List<Str>(), "", xmlEmptyNode()
    )
    return machinery.run(*linearBody)
}
