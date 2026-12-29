// BorrowParams.kt - auto-borrow (impl_specs/escape-analysis.md, the shape `cpFoldConstParams`
// has): a heavy-type parameter becomes `*T` when its body only reads it; declarations are
// rewritten before sema and the rule refuses by default - "unsure means it escapes". Borrowness
// says a callee cannot write *through* a parameter; it says nothing about its result.

package parser
import compiler

import common

// ---- the sets the rule reads ------------------------------------------------

// A declaration that carries a borrowness mark: `data` (pure, implies it) or `borrow` (weaker,
// read-only receiver and parameters). An author's word, needed for a body-less declaration whose
// C++ is elsewhere; a body is *proved* instead (`bpInferWrites`).
fun bpMarked(decl: *AstXmlNode): Bool {
    if (xmlAttr(decl, AstNodeAttributeKind.IsPure) == "true") {
        return true
    }
    return xmlAttr(decl, AstNodeAttributeKind.IsBorrow) == "true"
}

// The third author's mark: a trailing `"mutates"` argument on `@SmGen` says this callee's writes
// reach **only its receiver**. It cannot break a caller's borrow contract when the receiver is a
// local the body built, so it does not block a body's proof; `data`/`borrow` cannot say this.
fun bpMutatesMark(decl: *AstXmlNode): Bool {
    val generator: Str = xmlAttr(decl, AstNodeAttributeKind.Generator)
    if (generator != "res" && generator != "cpp") {
        return false
    }
    val args: Str = xmlAttr(decl, AstNodeAttributeKind.GeneratorArgs)
    if (args.size() == 0) {
        return false
    }
    val parts: List<Str> = args.split(",")
    for (part in parts) {
        if (part.trim() == "mutates") {
            return true
        }
    }
    return false
}

// The written *parameter positions* of a positional mark: `mutates:0,2` in the `@SmGen`
// arguments names the 0-based written parameters - the receiver is not among them; "" when
// absent. Exists because `memCopy` writes through its first parameter.
fun bpMutatesPositions(decl: *AstXmlNode): Str {
    val generator: Str = xmlAttr(decl, AstNodeAttributeKind.Generator)
    if (generator != "res" && generator != "cpp") {
        return ""
    }
    val args: Str = xmlAttr(decl, AstNodeAttributeKind.GeneratorArgs)
    if (args.size() == 0) {
        return ""
    }
    val parts: List<Str> = args.split(",")
    for (part in parts) {
        val trimmed: Str = part.trim()
        if (trimmed.startsWith("mutates:")) {
            return trimmed.substr(8, trimmed.size() - 8)
        }
    }
    return ""
}

// The fourth author's mark: a trailing `"grows"` argument says this callee may *move the
// buffer* of what it writes (`append`, `reserve`, `resize`, ...). `mutates` cannot say whether
// a write leaves the buffer in place, and that is the span binding's whole soundness question
// (`impl_specs/for-walk.md`, "The span binding").
fun bpGrowsMark(decl: *AstXmlNode): Bool {
    val generator: Str = xmlAttr(decl, AstNodeAttributeKind.Generator)
    if (generator != "res" && generator != "cpp") {
        return false
    }
    val args: Str = xmlAttr(decl, AstNodeAttributeKind.GeneratorArgs)
    if (args.size() == 0) {
        return false
    }
    val parts: List<Str> = args.split(",")
    for (part in parts) {
        if (part.trim() == "grows") {
            return true
        }
    }
    return false
}

// The `at`-th `Arg` child of a call, as a pointer (no node copies on the walk's hot path); null when the call has no argument there.
fun bpArgAt(call: *AstXmlNode, at: Int): *AstXmlNode {
    if (at < 0) {
        return null
    }
    var i: Int = 0
    for (*child in call.Children) {
        if (child.name == AstNodeKind.Arg) {
            if (i == at) {
                return child
            }
            i++
        }
    }
    return null
}

// Merge `positions` (comma text) into the author-signature entry for `name`: the marks are
// signatures too, seeded into the table beside the fixpoint's own proofs, so a call site
// consults one table whatever its callee's declaration looks like.
fun bpSigAdd(sigs: *Dictionary<Str, Str>, name: Str, positions: Str): Unit {
    var merged: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
    val old: *Str = sigs.getPtr(name)
    if (old != null) {
        for (part in old.split(",")) {
            val parsed: Opt<Int> = part.trim().toInt()
            if (parsed.hasValue()) {
                merged.insert(parsed.value(), true)
            }
        }
    }
    for (part in positions.split(",")) {
        val parsed: Opt<Int> = part.trim().toInt()
        if (parsed.hasValue() && parsed.value() >= 0) {
            merged.insert(parsed.value(), true)
        }
    }
    var text: Str = ""
    for (at in merged.keys()) {
        if (text != "") {
            text = text + ","
        }
        text = text + at.toString()
    }
    sigs.insert(name, text)
}

// The declaration walk the fixpoint needs, plus the sets the rule reads: the borrowable types
// (a `data class`), the seed-trusted marks, the receiver-only `mutates` callees, and the
// file-level `var`s (a write to one is not borrow-clean). `size`/`count` are `data`
// declarations like any other (src/rtl/rtl.kt), so no name is seeded by hand.
fun bpCollectDecls(
    module: *AstXmlNode, types: *Dictionary<Str, Bool>, reads: *Dictionary<Str, Bool>,
    statics: *Dictionary<Str, Bool>, mutates: *Dictionary<Str, Bool>,
    authorSigs: *Dictionary<Str, Str>, grows: *Dictionary<Str, Bool>
): Unit {
    for (*decl in xmlDecls(module)) {
        val name: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
        if (decl.name == AstNodeKind.Var && xmlAttr(decl, AstNodeAttributeKind.IsVar) == "true") {
            statics.insert(name, true)
        }
        if (decl.name == AstNodeKind.DataClass) {
            types.insert(name, true)
            for (*method in xmlChildren(decl, AstNodeKind.Function)) {
                val methodName: Str = xmlAttr(method, AstNodeAttributeKind.Name)
                if (bpMarked(method)) {
                    reads.insert(methodName, true)
                    bpResultTrusted.insert(methodName, true)
                }
                if (bpIsSurfaceName(methodName)) {
                    bpSurfaceShadowed.insert(methodName, true)
                }
            }
        }
        if (decl.name == AstNodeKind.Function && bpMarked(decl)) {
            reads.insert(name, true)
            bpResultTrusted.insert(name, true)
        }
        if (decl.name == AstNodeKind.Function && bpIsSurfaceName(name)) {
            bpSurfaceShadowed.insert(name, true)
        }
        if (decl.name == AstNodeKind.Function && bpMutatesMark(decl)) {
            mutates.insert(name, true)
        }
        if (decl.name == AstNodeKind.Function && bpGrowsMark(decl)) {
            grows.insert(name, true)
        }
        if (decl.name == AstNodeKind.Function) {
            // The author's marks, normalized into the table's indexing: a receiver-only
            // `mutates` writes position 0, a positional `mutates:0,2` its positions -
            // shifted past the receiver on a member (`bpParamIndexes`).
            if (bpMutatesMark(decl)) {
                bpSigAdd(authorSigs, name, "0")
            }
            val positions: Str = bpMutatesPositions(decl)
            if (positions.size() > 0) {
                if (xmlIsEmpty(xmlChildPtr(decl, AstNodeKind.Receiver))) {
                    bpSigAdd(authorSigs, name, positions)
                } else {
                    var shifted: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
                    for (part in positions.split(",")) {
                        val parsed: Opt<Int> = part.trim().toInt()
                        if (parsed.hasValue() && parsed.value() >= 0) {
                            shifted.insert(parsed.value() + 1, true)
                        }
                    }
                    var text: Str = ""
                    for (at in shifted.keys()) {
                        if (text != "") {
                            text = text + ","
                        }
                        text = text + at.toString()
                    }
                    bpSigAdd(authorSigs, name, text)
                }
            }
        }
    }
}

// The language's built-in type names (specs/built-in-types.md, specs/core-types.md): a call to
// one is a construction or a conversion, which copies what it is given - no body for the
// fixpoint to prove and no write through anything it is handed.
fun bpBuiltinType(name: *Str): Bool {
    if ( * name == "Str" || * name == "List" || *name == "Dictionary" || *name == "Opt"
    || *name == "Res" || *name == "Array" || *name == "Span"
    || *name == "Int" || *name == "Int8" || *name == "Int16" || *name == "Int32"
    || *name == "Int64" || *name == "Float32" || *name == "Float64"
    || *name == "Char" || *name == "Bool"
    ) {
        return true
    }
    return false
}

// ---- the Opt/Res member surface ----------------------------------------------

// The `Opt`/`Res` member calls are declared under collision-safe names (src/rtl/optres.kt) and
// the checker renames a call onto the twin only at checking time - after this pass. The surface
// name is trusted when *every* twin is borrow-clean and no declaration shadows it. The seeded
// builtins (`print`/`println`; `linear/EscapeIl.kt`'s `epBuiltinBorrow` is the retention twin).
fun bpBorrowBuiltins(): List<Str> {
    var out: List<Str> = List<Str>()
    out.append("print")
    out.append("println")
    return out
}

fun bpIsSurfaceName(name: *Str): Bool {
    when (name) {
        "hasValue", "isOk", "value", "error" -> {
            return true
        }
    }
    return false
}

// The twins a surface name can resolve to, every one of which must be borrow-clean for the surface call to be trusted.
fun bpSurfaceTwins(name: *Str, out: *List<Str>): Unit {
    when (name) {
        "hasValue", "isOk" -> {
            out.append("simse_optHasValue")
            out.append("simse_resHasValue")
        }

        "value" -> {
            out.append("simse_optValue")
            out.append("simse_resValue")
        }

        "error" -> {
            out.append("simse_resError")
        }
    }
}

// Filled by `bpCollectDecls`: the surface names this program declares for itself, which the alias above must not override.
var bpSurfaceShadowed: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// Whether a call named `callee` is borrow-trusted: proved under its own name, or a surface call whose twins all proved and that no declaration shadows.
fun bpCallTrusted(callee: *Str, reads: *Dictionary<Str, Bool>): Bool {
    if (reads.has(callee)) {
        return true
    }
    if (!bpIsSurfaceName(callee) || bpSurfaceShadowed.has(callee)) {
        return false
    }
    var twins: List<Str> = List<Str>()
    bpSurfaceTwins(callee, *twins)
    var i: Int = 0
    while (i < twins.size()) {
        if (!reads.has(twins[i])) {
            return false
        }
        i = i + 1
    }
    return twins.size() > 0
}

// A construction: `Name(args)` where `Name` is a type, `Opt<T>.none()` / `Res<T>.ok(x)`, or any
// `Name<T>(args)`. Its arguments are *copied* into the fields (a data class has no constructor
// body) and the built-in conversions copy too, so none of them is a call on a parameter - which
// is what makes a body that builds a value borrowable.
fun bpIsConstruct(callee: *AstXmlNode, types: *Dictionary<Str, Bool>): Bool {
    val ck: AstNodeCategory = xmlKind(callee)
    if (ck == AstNodeCategory.ExprGenericName) {
        return true
    }
    if (ck == AstNodeCategory.ExprName) {
        val name: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
        return types.has(name) || bpBuiltinType(*name)
    }
    if (ck != AstNodeCategory.ExprMember) {
        return false
    }
    val member: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
    if (member != "none" && member != "some" && member != "ok" && member != "err") {
        return false
    }
    val recv: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    val rk: AstNodeCategory = xmlKind(recv)
    if (rk != AstNodeCategory.ExprName && rk != AstNodeCategory.ExprGenericName) {
        return false
    }
    return bpBuiltinType(*xmlAttr(recv, AstNodeAttributeKind.Name))
}

// One body reduced to what the write-signature fixpoint reads: writes through anything
// unattributable, calls with no name at all, the parameter positions its writes reach, and one
// precomputed event per call - re-evaluated against the current table each round, no re-walk.
data class BpPure(
    var name: Str,
    var hasWrite: Bool,
    var opaqueCall: Bool,
    var events: List<BpCallEvent>,
    var writes: Dictionary<Int, Bool>,
    var fresh: Dictionary<Str, Bool>,
    var alias: Dictionary<Str, Int>,
    // By value: the collecting walk iterated `xmlDecls`' fresh list, so a pointer would dangle.
    // `params` is kept because the provenance fixpoint re-walks the body each round.
    var decl: AstXmlNode,
    var params: Dictionary<Str, Int>
)

// One call the fixpoint weighs: the callee's name, and every slot it could write (the receiver
// first on a member call), each already classified - `bpSlotFresh` (body-built), `bpSlotOther`
// (unattributable), or the 0-based position of the parameter the place reaches.
data class BpCallEvent(
    var callee: Str,
    var slots: List<Int>
)

val bpSlotFresh: Int = -2
val bpSlotOther: Int = -1

// The facts the write fixpoint last weighed, by name. `bpBodyWritesOf` reads them to derive what
// a callee writes from what its body calls - the task lowering's factory placement asks for that
// (`tskPlaceFactory`, linear/TaskCallees.kt) after the tables themselves say nothing.
var bpFacts: List<BpPure> = List<BpPure>()
var bpFactsByName: Dictionary<Str, List<Int>> = Dictionary<Str, List<Int>>()

// The declaration's parameters by position: the receiver (an extension's `Receiver` child, or a
// class method's implicit `this`) is index 0; a free function starts at 0. The signature table
// and every event share this indexing.
fun bpParamIndexes(fn: *AstXmlNode, method: Bool): Dictionary<Str, Int> {
    var out: Dictionary<Str, Int> = Dictionary<Str, Int>()
    var next: Int = 0
    val recv: *AstXmlNode = xmlChildPtr(fn, AstNodeKind.Receiver)
    if (!xmlIsEmpty(recv) || method) {
        out.insert("this", 0)
        next = 1
    }
    for (*param in xmlChildren(fn, AstNodeKind.Param)) {
        out.insert(xmlAttr(param, AstNodeAttributeKind.Name), next)
        next++
    }
    return out
}

// Whether the declaration has a receiver at position 0 (`bpParamIndexes` gave `this` the slot):
// a place aliased to *it* is caller-passed `T* self`, so a write there never threatens a borrowed
// parameter. A declared local's storage: its initializer's class, or - for a `for` template's out
// slot - its machine's (a loop-variable write is one into a by-value parameter,
// `stress/borrow-for-pointer`).
fun bpClassifyDecl(
    decl: *AstXmlNode, init: *AstXmlNode, fresh: *Dictionary<Str, Bool>,
    alias: *Dictionary<Str, Int>, params: *Dictionary<Str, Int>, types: *Dictionary<Str, Bool>
): Int {
    if (xmlAttr(decl, AstNodeAttributeKind.ForTemplate) == "slot") {
        val machine: Str = xmlAttr(decl, AstNodeAttributeKind.ForMachine)
        val machineAt: *Int = alias.getPtr(machine)
        if (machineAt != null) {
            return *machineAt
        }
        if (fresh.has(machine)) {
            return bpSlotFresh
        }
        return bpSlotOther
    }
    return bpClassifyPlace(init, fresh, alias, params, types)
}

fun bpHasReceiver(fn: *AstXmlNode, method: Bool): Bool {
    if (!xmlIsEmpty(xmlChildPtr(fn, AstNodeKind.Receiver))) {
        return true
    }
    return method
}

// The storage a place expression derives from: `bpSlotFresh` when the body built it, `bpSlotOther`
// when unattributable (a static, an untrusted call's result, an alias of several parameters), or
// the parameter position the place reaches. A trusted call's result classifies from its arguments
// (`leak(p)` hands back `p`'s storage); a construction is fresh; a declaration, `bpClassifyDecl`.
fun bpClassifyPlace(
    node: *AstXmlNode, fresh: *Dictionary<Str, Bool>, alias: *Dictionary<Str, Int>,
    params: *Dictionary<Str, Int>, types: *Dictionary<Str, Bool>
): Int {
    if (xmlIsEmpty(node)) {
        // No initializer: the local cannot alias anything - storage the body owns.
        return bpSlotFresh
    }
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.ExprName) {
        val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
        if (params.has(name)) {
            val at: *Int = params.getPtr(name)
            return *at
        }
        if (alias.has(name)) {
            val at: *Int = alias.getPtr(name)
            return *at
        }
        if (fresh.has(name)) {
            return bpSlotFresh
        }
        return bpSlotOther
    }
    if (kind == AstNodeCategory.ExprRef || kind == AstNodeCategory.ExprDeref) {
        return bpClassifyPlace(
            xmlChildPtr(node, AstNodeKind.Operand), fresh, alias, params, types
        )
    }
    if (kind == AstNodeCategory.ExprMember || kind == AstNodeCategory.ExprIndex) {
        return bpClassifyPlace(
            xmlChildPtr(node, AstNodeKind.Receiver), fresh, alias, params, types
        )
    }
    if (kind == AstNodeCategory.ExprCall) {
        val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
        if (bpIsConstruct(callee, types)) {
            return bpSlotFresh
        }
        val calleeKind: AstNodeCategory = xmlKind(callee)
        if (calleeKind != AstNodeCategory.ExprName && calleeKind != AstNodeCategory.ExprMember) {
            return bpSlotOther
        }
        val calleeName: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
        // Only an author mark (`data`/`borrow`) or the provenance fixpoint (`bpInferResults`)
        // promises the result derives from what it was handed: a proved-clean callee can still
        // hand back a view of a static (`getSourceGens`), so a callee neither covers refuses.
        val provenance: *Str = bpResultNames.getPtr(calleeName)
        if (!bpResultTrusted.has(calleeName) && provenance == null) {
            return bpSlotOther
        }
        if (provenance != null && !bpResultTrusted.has(calleeName)) {
            if (*provenance == "fresh") {
                return bpSlotFresh
            }
            // The entry names the positions the result can reach; classify the call's slot
            // at each (receiver at 0 on a member call - the indexing `slotsSafe` checks) and
            // join; a missing or unattributable slot refuses.
            var reach: Int = bpSlotFresh
            var positions: List<Str> = (*provenance).split(",")
            for (posText in positions) {
                val parsed: Opt<Int> = posText.trim().toInt()
                if (!parsed.hasValue() || parsed.value() < 0) {
                    return bpSlotOther
                }
                val at: Int = parsed.value()
                var slot: *AstXmlNode = null
                if (calleeKind == AstNodeCategory.ExprMember) {
                    if (at == 0) {
                        slot = xmlChildPtr(callee, AstNodeKind.Receiver)
                    } else {
                        slot = bpArgAt(node, at - 1)
                    }
                } else {
                    slot = bpArgAt(node, at)
                }
                if (slot == null) {
                    return bpSlotOther
                }
                val cls: Int = bpClassifyPlace(slot, fresh, alias, params, types)
                if (cls == bpSlotOther) {
                    return bpSlotOther
                }
                if (cls >= 0) {
                    if (reach >= 0 && reach != cls) {
                        return bpSlotOther
                    }
                    reach = cls
                }
            }
            return reach
        }
        // A trusted callee's result derives from what it was handed, so its places are the
        // places the result can reach; the receiver is one of them on a member call
        // (`this.posAttrs(...)`).
        var reach: Int = bpSlotFresh
        var combine: Int = bpSlotFresh
        if (calleeKind == AstNodeCategory.ExprMember) {
            combine = bpClassifyPlace(
                xmlChildPtr(callee, AstNodeKind.Receiver), fresh, alias, params, types
            )
            if (combine == bpSlotOther) {
                return bpSlotOther
            }
            if (combine >= 0) {
                reach = combine
            }
        }
        for (*arg in xmlChildren(node, AstNodeKind.Arg)) {
            combine = bpClassifyPlace(arg, fresh, alias, params, types)
            if (combine == bpSlotOther) {
                return bpSlotOther
            }
            if (combine >= 0) {
                if (reach >= 0 && reach != combine) {
                    // Two different parameters: the place could reach either.
                    return bpSlotOther
                }
                reach = combine
            }
        }
        return reach
    }
    // A literal, an operator, a lambda - a value the body built.
    return bpSlotFresh
}

// One call's slots, classified: the receiver first for a member call, then the arguments.
fun bpCallSlots(
    node: *AstXmlNode, callee: *AstXmlNode, fresh: *Dictionary<Str, Bool>,
    alias: *Dictionary<Str, Int>, params: *Dictionary<Str, Int>,
    types: *Dictionary<Str, Bool>
): List<Int> {
    var out: List<Int> = List<Int>()
    if (xmlKind(callee) == AstNodeCategory.ExprMember) {
        out.append(
            bpClassifyPlace(
                xmlChildPtr(callee, AstNodeKind.Receiver), fresh, alias, params, types
            )
        )
    }
    for (*arg in xmlChildren(node, AstNodeKind.Arg)) {
        out.append(bpClassifyPlace(arg, fresh, alias, params, types))
    }
    return out
}

// The write/callee facts of one body, written in place through the pointer (a *field* of a pointer passed as an argument would be copied - `agents.md`, the `*this.sections` trap).
fun bpPureWalk(
    node: *AstXmlNode, out: *BpPure, statics: *Dictionary<Str, Bool>,
    types: *Dictionary<Str, Bool>, reads: *Dictionary<Str, Bool>,
    callables: *Dictionary<Str, Bool>, params: *Dictionary<Str, Int>
): Unit {
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.StmtVarDecl) {
        // A declared local is classified by its initializer: fresh, or an alias of the one
        // parameter it reaches. A static shadowed by the name stays out of both.
        val declared: Str = xmlAttr(node, AstNodeAttributeKind.Name)
        if (!statics.has(declared)) {
            val cls: Int = bpClassifyDecl(
                node, xmlChildPtr(node, AstNodeKind.Init), out.fresh, out.alias, params, types
            )
            if (cls == bpSlotFresh) {
                out.fresh.insert(declared, true)
            } else if (cls >= 0) {
                out.alias.insert(declared, cls)
            }
        }
    }
    if (kind == AstNodeCategory.StmtAssign) {
        val target: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Target)
        if (xmlKind(target) != AstNodeCategory.ExprName) {
            // A write through a field, an index or a pointer: attributed to the place the
            // chain roots at, when that place is one the fixpoint can name.
            val cls: Int = bpClassifyPlace(target, out.fresh, out.alias, params, types)
            if (cls == bpSlotOther) {
                out.hasWrite = true
            } else if (cls >= 0) {
                out.writes.insert(cls, true)
            }
        } else if (statics.has(xmlAttr(target, AstNodeAttributeKind.Name))) {
            // A file-level `var` (see the header): a caller may hold a pointer into it.
            out.hasWrite = true
        } else {
            val targetName: Str = xmlAttr(target, AstNodeAttributeKind.Name)
            val cls: Int = bpClassifyPlace(
                xmlChildPtr(node, AstNodeKind.Value), out.fresh, out.alias, params, types
            )
            if (cls >= 0) {
                // The rebinding keeps the alias it derives from (`bpClassifyPlace`), and
                // an unattributable derivation is a local writes-through cannot trust.
                out.alias.insert(targetName, cls)
            } else if (cls == bpSlotOther) {
                out.alias.insert(targetName, bpSlotOther)
            }
        }
    }
    if (kind == AstNodeCategory.ExprCall) {
        val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
        val ck: AstNodeCategory = xmlKind(callee)
        if (bpIsConstruct(callee, types)) {
            // A construction copies what it is given; see `bpIsConstruct`.
        } else if (bpMachineStep(callee)) {
            // The `for` machine's own step; see `bpMachineStep`.
        } else if (ck == AstNodeCategory.ExprName && callables.has(xmlAttr(callee, AstNodeAttributeKind.Name))) {
            // A call to a callable-by-value parameter: the callee cannot name a place to
            // write through (`bpCallableParams`), so it imposes no obligation - `repeat`'s
            // `body(i)` and `forEach`'s `f(x)` are the shapes their own proofs were refused on.
        } else if (ck == AstNodeCategory.ExprName || ck == AstNodeCategory.ExprMember) {
            // Every other named call is one event: the callee plus every slot it could write;
            // the marks and the fixpoint's table decide per round (`bpInferWrites`).
            out.events.append(
                BpCallEvent(
                    xmlAttr(callee, AstNodeAttributeKind.Name),
                    bpCallSlots(node, callee, out.fresh, out.alias, params, types)
                )
            )
        } else {
            out.opaqueCall = true
        }
    }
    for (*child in node.Children) {
        bpPureWalk(child, out, statics, types, reads, callables, params)
    }
}

// One declaration whose body the fixpoint may prove: has a body, not native, not already trusted
// by an author's mark. Every declaration of a name must attribute before the *name* carries a
// signature (`bpInferWrites`) - a conjunction over all overloads.
fun bpPurConsider(
    fn: *AstXmlNode, method: Bool, statics: *Dictionary<Str, Bool>,
    types: *Dictionary<Str, Bool>, reads: *Dictionary<Str, Bool>, out: *List<BpPure>
): Unit {
    if (xmlAttr(fn, AstNodeAttributeKind.HasBody) != "true"
        || xmlAttr(fn, AstNodeAttributeKind.IsNative) == "true"
        || bpMarked(fn)
    ) {
        return
    }
    val name: Str = xmlAttr(fn, AstNodeAttributeKind.Name)
    // `main`'s ABI is built-in (the argv form the emitter spells): its parameter is never
    // a rewrite candidate, so its body proves nothing.
    if (name == "main") {
        return
    }
    val body: *AstXmlNode = xmlChildPtr(fn, AstNodeKind.Body)
    if (xmlIsEmpty(body)) {
        return
    }
    var params: Dictionary<Str, Int> = bpParamIndexes(fn, method)
    var fact: BpPure = BpPure(
        name, false, false, List<BpCallEvent>(), Dictionary<Int, Bool>(),
        Dictionary<Str, Bool>(), Dictionary<Str, Int>(), fn, params
    )
    var callables: Dictionary<Str, Bool> = bpCallableParams(fn)
    for (*stmt in body.Children) {
        bpPureWalk(stmt, fact, statics, types, reads, *callables, *params)
    }
    out.append(fact)
}

fun bpPurCollect(
    module: *AstXmlNode, statics: *Dictionary<Str, Bool>,
    types: *Dictionary<Str, Bool>, reads: *Dictionary<Str, Bool>, out: *List<BpPure>
): Unit {
    for (*decl in xmlDecls(module)) {
        if (decl.name == AstNodeKind.Function) {
            bpPurConsider(decl, false, statics, types, reads, out)
        } else if (decl.name == AstNodeKind.DataClass) {
            for (*method in xmlChildren(decl, AstNodeKind.Function)) {
                bpPurConsider(method, true, statics, types, reads, out)
            }
        }
    }
}

// The *write-signature* fixpoint (impl_specs/escape-analysis.md): a name is borrow-clean when
// every readable declaration of it attributes every write to no parameter and calls only weighable
// names, and every unreadable declaration (a native) is author-marked (`blocked`); a name whose
// writes reach parameter positions carries their union signature instead. Tables grow from
// *below* - a recursive cycle is never assumed clean - so this is the least fixpoint.
fun bpInferWrites(
    facts: *List<BpPure>, blocked: *Dictionary<Str, Bool>, reads: *Dictionary<Str, Bool>,
    writesOf: *Dictionary<Str, Str>, authorSigs: *Dictionary<Str, Str>
): Unit {
    var changed: Bool = true
    while (changed) {
        changed = false
        // One round's raw state, per name: attributable so far, and the positions reached. A
        // declaration that writes through the unattributable is not attributable this round - the
        // retry the loop exists for. Recomputed whole, so two overloads cannot share half a proof.
        var ok: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
        var seen: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
        var roundWrites: Dictionary<Str, Dictionary<Int, Bool>> = Dictionary<Str, Dictionary<Int, Bool>>()
        for (*fact in facts) {
            seen.insert(fact.name, true)
            if (!ok.has(fact.name)) {
                ok.insert(fact.name, true)
            }
            if (fact.hasWrite || fact.opaqueCall) {
                ok.insert(fact.name, false)
                continue
            }
            var positions: *Dictionary<Int, Bool> = roundWrites.getPtr(fact.name)
            if (positions == null) {
                roundWrites.insert(fact.name, Dictionary<Int, Bool>())
                positions = roundWrites.getPtr(fact.name)
            }
            for (at in fact.writes.keys()) {
                positions.insert(at, true)
            }
            for (*event in fact.events) {
                if (bpCallTrusted(event.callee, reads)) {
                    continue
                }
                val sig: *Str = writesOf.getPtr(event.callee)
                if (sig == null) {
                    ok.insert(fact.name, false)
                    continue
                }
                var indexes: List<Str> = sig.split(",")
                for (posText in indexes) {
                    val parsed: Opt<Int> = posText.trim().toInt()
                    if (!parsed.hasValue()) {
                        ok.insert(fact.name, false)
                        continue
                    }
                    val at: Int = parsed.value()
                    if (at < 0 || at >= event.slots.size()) {
                        ok.insert(fact.name, false)
                        continue
                    }
                    val slot: Int = event.slots[at]
                    if (slot == bpSlotOther) {
                        ok.insert(fact.name, false)
                    } else if (slot >= 0) {
                        positions.insert(slot, true)
                    }
                }
            }
        }
        // The author's marks weigh beside the facts: a marked name with no declaration
        // this pass can read (the body-less `mutates` natives) carries the mark alone.
        for (*name in authorSigs.keys()) {
            if (!seen.has(name)) {
                seen.insert(name, true)
                ok.insert(name, true)
            }
        }
        // The commit, revisionary on purpose: a clean-committed name moves to the signature
        // table when a later round attributes positions to it; the tables only ever gain
        // write-knowledge, so the loop ends.
        for (*name in seen.keys()) {
            val okAt: *Bool = ok.getPtr(name)
            if (okAt == null || !*okAt || blocked.has(name)) {
                continue
            }
            var positions: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
            val own: *Dictionary<Int, Bool> = roundWrites.getPtr(name)
            if (own != null) {
                for (at in own.keys()) {
                    positions.insert(at, true)
                }
            }
            val marks: *Str = authorSigs.getPtr(name)
            if (marks != null) {
                var indexes: List<Str> = marks.split(",")
                for (posText in indexes) {
                    val parsed: Opt<Int> = posText.trim().toInt()
                    if (parsed.hasValue() && parsed.value() >= 0) {
                        positions.insert(parsed.value(), true)
                    }
                }
            }
            if (positions.size() == 0) {
                if (!reads.has(name) && !writesOf.has(name)) {
                    reads.insert(name, true)
                    changed = true
                }
                continue
            }
            var text: Str = ""
            for (at in positions.keys()) {
                if (text != "") {
                    text = text + ","
                }
                text = text + at.toString()
            }
            if (reads.has(name)) {
                reads.remove(name)
                changed = true
            }
            val current: *Str = writesOf.getPtr(name)
            if (current == null || *current != text) {
                writesOf.insert(name, text)
                changed = true
            }
        }
    }
    if (bpShow() || diagOn("borrow")) {
        for (*fact in facts) {
            if (reads.has(fact.name) || writesOf.has(fact.name)) {
                continue
            }
            var why: Str = ""
            for (*event in fact.events) {
                if (bpCallTrusted(event.callee, reads)) {
                    continue
                }
                val sig: *Str = writesOf.getPtr(event.callee)
                if (sig == null) {
                    why = why + " " + event.callee
                    continue
                }
                // A signature the event cannot satisfy (a slot out of range, or a place
                // the classifier cannot attribute): name the callee with its signature.
                var sigOk: Bool = true
                for (posText in sig.split(",")) {
                    val parsed: Opt<Int> = posText.trim().toInt()
                    if (!parsed.hasValue() || parsed.value() < 0 || parsed.value() >= event.slots.size()) {
                        sigOk = false
                        break
                    }
                    if (event.slots[parsed.value()] == bpSlotOther) {
                        sigOk = false
                        break
                    }
                }
                if (!sigOk) {
                    val sigText: Str = *sig
                    why = why + " " + event.callee + "[" + sigText + "]"
                }
            }
            if (fact.hasWrite) {
                why = why + " <write>"
            }
            if (fact.opaqueCall) {
                why = why + " <opaque>"
            }
            val dirtyName: Str = fact.name
            bpNote(`borrow-dirty @dirtyName:@why`)
        }
        for (*name in writesOf.keys()) {
            val sigText: Str = *writesOf.getPtr(name)
            bpNote(`borrow~ @name @sigText`)
        }
    }
}

// ---- the result-provenance fixpoint -------------------------------------------
//
// `bpResultTrusted` is the author's word; the fixpoint here proves the same fact for names the
// write fixpoint proved borrow-clean: a clean body whose every return classifies to body-built
// storage or one parameter position earns a provenance entry. Entries only widen or drop (a drop
// cannot un-drop), so the empty-table iteration is stable. *Only proved-clean names earn entries*
// - pinned by `stress/borrow-provenance`.

// The proved table: name -> `fresh` or the comma positions (receiver at 0) the result's storage can reach. Absent means refused - unattributable, the pre-fixpoint behavior.
var bpResultNames: Dictionary<Str, Str> = Dictionary<Str, Str>()

// What a callee's *body* writes, derived one level deep from what the body calls - the question
// the task lowering's factory placement asks (`tskPlaceFactory`, linear/TaskCallees.kt). The read
// is the proof's own (`ilWritesOf`, linear/LinearFormSig.kt): a proved signature mapped through
// the call's recorded slots; the receiver for a `mutates`. Refuses (`none`) unless every
// declaration has a weighed fact, nothing unattributable, every call placed.
fun bpBodyWritesOf(name: *Str): Opt<Str> {
    val at: *List<Int> = bpFactsByName.getPtr(name)
    if (at == null) {
        return Opt<Str>.none()
    }
    var positions: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
    var fi: Int = 0
    while (fi < at.size()) {
        val factAt: Int = (*at)[fi]
        val fact: *BpPure = *bpFacts[factAt]
        if (fact.hasWrite || fact.opaqueCall) {
            return Opt<Str>.none()
        }
        for (p in fact.writes.keys()) {
            positions.insert(p, true)
        }
        for (*event in fact.events) {
            val proved: *Str = bpWritesNames.getPtr(event.callee)
            if (proved != null) {
                var indexes: List<Str> = proved.split(",")
                for (posText in indexes) {
                    val parsed: Opt<Int> = posText.trim().toInt()
                    if (!parsed.hasValue()) {
                        return Opt<Str>.none()
                    }
                    val p: Int = parsed.value()
                    if (p < 0 || p >= event.slots.size()) {
                        return Opt<Str>.none()
                    }
                    val slot: Int = event.slots[p]
                    if (slot == bpSlotOther) {
                        return Opt<Str>.none()
                    }
                    if (slot >= 0) {
                        positions.insert(slot, true)
                    }
                }
                continue
            }
            if (bpCallTrusted(event.callee, *bpTrustedNames)) {
                continue
            }
            if (bpMutatesNames.has(event.callee)) {
                // The receiver, `ilWritesOf`'s answer for a marked mutator - slot 0 of the
                // event; a marked callee with no slots writes nothing.
                if (event.slots.size() > 0) {
                    val slot: Int = event.slots[0]
                    if (slot == bpSlotOther) {
                        return Opt<Str>.none()
                    }
                    if (slot >= 0) {
                        positions.insert(slot, true)
                    }
                }
                continue
            }
            return Opt<Str>.none()
        }
        fi++
    }
    var text: Str = ""
    for (p in positions.keys()) {
        if (text != "") {
            text = text + ","
        }
        text = text + p.toString()
    }
    return Opt<Str>.some(text)
}

// The join of two return classifications: anything with `bpSlotOther` refuses; a
// position joins `fresh` to itself; two different positions refuse (the place could
// reach either).
fun bpProvJoin(left: Int, right: Int): Int {
    if (left == bpSlotOther || right == bpSlotOther) {
        return bpSlotOther
    }
    if (left == bpSlotFresh) {
        return right
    }
    if (right == bpSlotFresh) {
        return left
    }
    if (left == right) {
        return left
    }
    return bpSlotOther
}

// One declaration's returns classified: `bpPureWalk`'s local bookkeeping plus one classification
// per `StmtReturn`. A lambda's returns are the lambda's - the walk does not enter it - and its
// effects on the enclosing body's locals are by value (captures copy).
fun bpProvWalk(
    node: *AstXmlNode, fresh: *Dictionary<Str, Bool>, alias: *Dictionary<Str, Int>,
    params: *Dictionary<Str, Int>, statics: *Dictionary<Str, Bool>,
    types: *Dictionary<Str, Bool>, out: *List<Int>
): Unit {
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.ExprLambda) {
        return
    }
    if (kind == AstNodeCategory.StmtVarDecl) {
        val declared: Str = xmlAttr(node, AstNodeAttributeKind.Name)
        if (!statics.has(declared)) {
            val cls: Int = bpClassifyDecl(
                node, xmlChildPtr(node, AstNodeKind.Init), fresh, alias, params, types
            )
            if (cls == bpSlotFresh) {
                fresh.insert(declared, true)
            } else if (cls >= 0) {
                alias.insert(declared, cls)
            }
        }
    }
    if (kind == AstNodeCategory.StmtAssign) {
        val target: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Target)
        if (xmlKind(target) == AstNodeCategory.ExprName && !statics.has(xmlAttr(target, AstNodeAttributeKind.Name))) {
            val targetName: Str = xmlAttr(target, AstNodeAttributeKind.Name)
            val cls: Int = bpClassifyPlace(
                xmlChildPtr(node, AstNodeKind.Value), fresh, alias, params, types
            )
            if (cls >= 0 || cls == bpSlotOther) {
                alias.insert(targetName, cls)
            }
        }
    }
    if (kind == AstNodeCategory.StmtReturn) {
        out.append(
            bpClassifyPlace(
                xmlChildPtr(node, AstNodeKind.Value), fresh, alias, params, types
            )
        )
        return
    }
    for (*child in node.Children) {
        bpProvWalk(child, fresh, alias, params, statics, types, out)
    }
}

// One round's entry text for a classification: "fresh", the sole position, or "" for a refusal (no entry).
fun bpProvText(cls: Int): Str {
    if (cls == bpSlotFresh) {
        return "fresh"
    }
    if (cls >= 0) {
        return cls.toString()
    }
    return ""
}

// The provenance table over proved-clean names: rounds of `bpProvWalk` per declaration, the join
// per name, until a round changes nothing. Only names in `reads` are walked; a name with no
// value-returning declaration stays absent.
fun bpInferResults(facts: *List<BpPure>, reads: *Dictionary<Str, Bool>): Unit {
    var rounds: Int = 0
    var changed: Bool = true
    while (changed && rounds < 32) {
        changed = false
        rounds++
        var next: Dictionary<Str, Str> = Dictionary<Str, Str>()
        for (*fact in facts) {
            if (!reads.has(fact.name)) {
                continue
            }
            // A value copy the fact owns, so the borrows below stay alive for the whole
            // walk - a pointer into the collecting walk's list would dangle (`BpPure.decl`).
            var declNode: AstXmlNode = fact.decl
            var params: Dictionary<Str, Int> = fact.params
            var fresh: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
            var alias: Dictionary<Str, Int> = Dictionary<Str, Int>()
            var rets: List<Int> = List<Int>()
            val body: *AstXmlNode = xmlChildPtr(*declNode, AstNodeKind.Body)
            if (!xmlIsEmpty(body)) {
                for (*stmt in body.Children) {
                    bpProvWalk(
                        stmt, *fresh, *alias, *params, *bpStaticNames, *bpKnownTypes,
                        *rets
                    )
                }
            }
            if (rets.size() == 0) {
                continue
            }
            var acc: Int = bpSlotFresh
            for (at in rets) {
                acc = bpProvJoin(acc, at)
            }
            val text: Str = bpProvText(acc)
            if (text == "") {
                // A refusing declaration drags the name: the join is over every
                // declaration the name has.
                next.insert(fact.name, "")
                continue
            }
            val old: *Str = next.getPtr(fact.name)
            if (old != null && *old == "") {
                continue
            }
            if (old == null) {
                next.insert(fact.name, text)
            } else {
                // Two declaring positions join as classifications: fold through the
                // text round-trip, keeping `fresh` under a position.
                var left: Int = bpSlotFresh
                if (*old != "fresh") {
                    val parsed: Opt<Int> = (*old).trim().toInt()
                    left = parsed.value()
                }
                var right: Int = bpSlotFresh
                if (text != "fresh") {
                    val parsedRight: Opt<Int> = text.trim().toInt()
                    right = parsedRight.value()
                }
                val joined: Int = bpProvJoin(left, right)
                val joinedText: Str = bpProvText(joined)
                if (joinedText == "") {
                    next.insert(fact.name, "")
                } else {
                    next.insert(fact.name, joinedText)
                }
            }
        }
        // A refused name leaves no entry ("" was the join's marker inside the round).
        var refused: List<Str> = List<Str>()
        for (*name in next.keys()) {
            if ((*next.getPtr(name)).size() == 0) {
                refused.append(*name)
            }
        }
        for (name in refused) {
            next.remove(name)
        }
        // The commit: entries that appeared, widened or dropped all count as a change.
        var differs: Bool = next.size() != bpResultNames.size()
        if (!differs) {
            for (*name in next.keys()) {
                val was: *Str = bpResultNames.getPtr(name)
                if (was == null || *was != *next.getPtr(name)) {
                    differs = true
                    break
                }
            }
        }
        if (differs) {
            bpResultNames = next
            changed = true
        }
    }
    if (bpShow() || diagOn("borrow")) {
        for (*name in bpResultNames.keys()) {
            val provText: Str = *bpResultNames.getPtr(name)
            bpNote(`borrowprov @name @provText`)
        }
    }
}

// The growing names, closed over the bodies: a body whose events call a growing name moves a
// buffer itself, so its name grows too. Names the fixpoint never weighed do not join - the
// stability walk's unknown-call rule already refuses them (its only consumer).
fun bpInferGrows(facts: *List<BpPure>, grows: *Dictionary<Str, Bool>): Unit {
    var changed: Bool = true
    while (changed) {
        changed = false
        for (*fact in facts) {
            if (grows.has(fact.name)) {
                continue
            }
            var hit: Bool = false
            for (*event in fact.events) {
                if (grows.has(event.callee)) {
                    hit = true
                    break
                }
            }
            if (hit) {
                grows.insert(fact.name, true)
                changed = true
            }
        }
    }
}

// A declaration the fixpoint cannot read (no body, or native): unless an author's mark answers
// for the name, it blocks the proof - `data`/`borrow` say "writes nothing", `mutates` (and its
// positional spelling) seeds the signature table, no mark leaves the writes unknown.
fun bpBlockedOne(
    fn: *AstXmlNode, reads: *Dictionary<Str, Bool>, blocked: *Dictionary<Str, Bool>
): Unit {
    val name: Str = xmlAttr(fn, AstNodeAttributeKind.Name)
    if (reads.has(name)) {
        return
    }
    if (xmlAttr(fn, AstNodeAttributeKind.HasBody) == "true"
        && xmlAttr(fn, AstNodeAttributeKind.IsNative) != "true"
    ) {
        return
    }
    if (bpMutatesMark(fn) || bpMutatesPositions(fn).size() > 0) {
        return
    }
    blocked.insert(name, true)
}

fun bpBlockedNames(
    module: *AstXmlNode, reads: *Dictionary<Str, Bool>, blocked: *Dictionary<Str, Bool>
): Unit {
    for (*decl in xmlDecls(module)) {
        if (decl.name == AstNodeKind.Function) {
            bpBlockedOne(decl, reads, blocked)
        } else if (decl.name == AstNodeKind.DataClass) {
            for (*method in xmlChildren(decl, AstNodeKind.Function)) {
                bpBlockedOne(method, reads, blocked)
            }
        }
    }
}

// One candidate: a function with a body, not native, not `main` (the runtime calls it). Every
// declaration of a name is a candidate - an overloaded name is trusted only when all of its
// bodies attribute (`bpInferWrites`).
fun bpConsider(
    fn: *AstXmlNode, out: *List<AstXmlNode>, names: *Dictionary<Str, Bool>
): Unit {
    if (xmlAttr(fn, AstNodeAttributeKind.HasBody) != "true"
        || xmlAttr(fn, AstNodeAttributeKind.IsNative) == "true"
    ) {
        return
    }
    val name: Str = xmlAttr(fn, AstNodeAttributeKind.Name)
    if (name == "main") {
        return
    }
    out.append(fn)
    names.insert(name, true)
}

// The program's candidates, in module then declaration order: every top-level function, and every method of a data class.
fun bpCandidates(
    module: *AstXmlNode, out: *List<AstXmlNode>, names: *Dictionary<Str, Bool>
): Unit {
    for (*decl in xmlDecls(module)) {
        if (decl.name == AstNodeKind.Function) {
            bpConsider(decl, out, names)
        } else if (decl.name == AstNodeKind.DataClass) {
            for (*method in xmlChildren(decl, AstNodeKind.Function)) {
                bpConsider(method, out, names)
            }
        }
    }
}

// A candidate name used as a *value* - `apply(doubleIt)` puts its signature into a function type, so changing it breaks the use. The same walk `cpGather` does, without the call sites.
fun bpGatherValueUses(
    node: *AstXmlNode, names: *Dictionary<Str, Bool>, valueUsed: *Dictionary<Str, Bool>
): Unit {
    if (xmlKind(node) == AstNodeCategory.ExprName && node.name != AstNodeKind.Callee) {
        val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
        if (names.has(name)) {
            valueUsed.insert(name, true)
        }
    }
    for (*child in node.Children) {
        bpGatherValueUses(child, names, valueUsed)
    }
}

// ---- the body's facts -------------------------------------------------------

// Every fact the rewrite decision reads, written in place through the pointer. The marking
// helpers are methods because passing a *field* of a pointer as an argument materializes a copy
// (`agents.md`, the `*this.sections` trap). `reads` is the borrow-clean set; `writesOf` the
// signature table; `statics` the file-level `var` names.
data class BpFacts(
    var fieldWrite: Bool,
    var staticWrite: Bool,
    var impureCall: Bool,
    var statics: *Dictionary<Str, Bool>,
    var reads: *Dictionary<Str, Bool>,
    var types: *Dictionary<Str, Bool>,
    var writesOf: *Dictionary<Str, Str>,

    // The names a `&`/`*` anywhere in the body marks: a parameter under one is never
    // borrowed, and a loop element or place root under one is not place-stable.
    var taken: Dictionary<Str, Bool>,
    var written: Dictionary<Str, Bool>,
    var inLambda: Dictionary<Str, Bool>,

    // The callee names that made a call untrusted, for `--showBorrow`. The decision itself
    // reads only `impureCall`.
    var blocked: List<Str>,

    // The place a *binding promotion* borrows into ("" for the parameter rule): a
    // signature-carrying callee on a plain name other than this root is safe for the
    // promotion however the parameter rule treats it.
    var placeRoot: Str,

    // The parameter positions (`bpParamIndexes`), callable-by-value parameters
    // (`bpCallableParams`), the classifier's local sets (`bpClassifyPlace`), and whether
    // position 0 is a receiver - a place aliased to it is caller-passed `T* self`, so writing
    // it never threatens a borrowed parameter.
    var params: Dictionary<Str, Int>,
    var callables: Dictionary<Str, Bool>,
    var fresh: Dictionary<Str, Bool>,
    var alias: Dictionary<Str, Int>,
    var hasReceiver: Bool
) {
    // Every name under `node`: an over-approximation is what the rule wants, since it is asked only
    // about names it already cares about.
    fun markTaken(node: *AstXmlNode): Unit {
        if (xmlKind(node) == AstNodeCategory.ExprName) {
            this.taken.insert(xmlAttr(node, AstNodeAttributeKind.Name), true)
        }
        for (*child in node.Children) {
            this.markTaken(child)
        }
    }

    fun markLambda(node: *AstXmlNode): Unit {
        if (xmlKind(node) == AstNodeCategory.ExprName) {
            this.inLambda.insert(xmlAttr(node, AstNodeAttributeKind.Name), true)
        }
        for (*child in node.Children) {
            this.markLambda(child)
        }
    }

    // Whether the place is storage this body owns, or storage aliased to the receiver
    // (position 0 of a declaration that has one): a callee handed such a place cannot
    // write through anything this declaration's parameters lent (`bpClassifyPlace`).
    fun placeSafe(node: *AstXmlNode): Bool {
        val cls: Int = bpClassifyPlace(node, this.fresh, this.alias, this.params, this.types)
        if (cls == bpSlotFresh) {
            return true
        }
        return cls == 0 && this.hasReceiver
    }

    // Whether every written position of a signature-carrying callee takes a safe place, in
    // the event slot order (`bpCallSlots`). A position the call does not have refuses; so
    // does any written place this body does not own.
    fun slotsSafe(call: *AstXmlNode, callee: *AstXmlNode, sig: *Str): Bool {
        val memberCall: Bool = xmlKind(callee) == AstNodeCategory.ExprMember
        var first: Int = 0
        if (memberCall) {
            first = 1
        }
        var indexes: List<Str> = sig.split(",")
        for (posText in indexes) {
            val parsed: Opt<Int> = posText.trim().toInt()
            if (!parsed.hasValue()) {
                return false
            }
            val at: Int = parsed.value()
            if (at < 0) {
                return false
            }
            var slot: *AstXmlNode = null
            if (memberCall && at == 0) {
                slot = xmlChildPtr(callee, AstNodeKind.Receiver)
            } else {
                slot = bpArgAt(call, at - first)
            }
            if (slot == null) {
                return false
            }
            if (this.placeSafe(slot)) {
                continue
            }
            // Under a place promotion a plain named place other than the root is out of
            // reach: the callee writes that storage alone, not where the element lives.
            if (this.placeRoot != "" && xmlKind(slot) == AstNodeCategory.ExprName
                && xmlAttr(slot, AstNodeAttributeKind.Name) != this.placeRoot
            ) {
                continue
            }
            return false
        }
        return indexes.size() > 0
    }

    // One statement (or expression) walked, collecting every fact.
    fun walk(node: *AstXmlNode): Unit {
        val kind: AstNodeCategory = xmlKind(node)
        if (kind == AstNodeCategory.StmtVarDecl) {
            // A declared local is one the body built - even with no initializer, which
            // cannot alias anything. `written` parameters are never borrowed, since the
            // body rebinds them.
            val declared: Str = xmlAttr(node, AstNodeAttributeKind.Name)
            if (!this.statics.has(declared)) {
                this.written.insert(declared, true)
                val cls: Int = bpClassifyPlace(
                    xmlChildPtr(node, AstNodeKind.Init), this.fresh, this.alias,
                    this.params, this.types
                )
                if (cls == bpSlotFresh) {
                    this.fresh.insert(declared, true)
                } else if (cls >= 0) {
                    this.alias.insert(declared, cls)
                }
            }
        }
        if (kind == AstNodeCategory.StmtAssign) {
            val target: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Target)
            if (xmlKind(target) != AstNodeCategory.ExprName) {
                // A write through a field, an index or a pointer: the coarse bail the rule wants.
                this.fieldWrite = true
            } else {
                val targetName: Str = xmlAttr(target, AstNodeAttributeKind.Name)
                if (this.statics.has(targetName)) {
                    // A file-level `var` (see the header).
                    this.staticWrite = true
                } else {
                    this.written.insert(targetName, true)
                    val cls: Int = bpClassifyPlace(
                        xmlChildPtr(node, AstNodeKind.Value), this.fresh, this.alias,
                        this.params, this.types
                    )
                    if (cls >= 0 || cls == bpSlotOther) {
                        // The rebinding keeps the value's derivation, `bpSlotOther` included -
                        // a local writes-through can never trust.
                        this.alias.insert(targetName, cls)
                    }
                }
            }
        }
        if (kind == AstNodeCategory.ExprCall) {
            val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
            val ck: AstNodeCategory = xmlKind(callee)
            var safe: Bool = false
            if (bpIsConstruct(callee, this.types)) {
                // A construction copies what it is given; see `bpIsConstruct`.
                safe = true
            } else if (ck == AstNodeCategory.ExprName || ck == AstNodeCategory.ExprMember) {
                val calleeName: Str = xmlAttr(callee, AstNodeAttributeKind.Name)
                safe = this.reads.has(calleeName) || bpCallTrusted(calleeName, this.reads)
                if (!safe && ck == AstNodeCategory.ExprName && this.callables.has(calleeName)) {
                    // A call to a callable-by-value *parameter*: its signature cannot name
                    // a place (`bpCallableParams`), so the most it can touch is the copies
                    // its arguments are.
                    safe = true
                }
                if (!safe) {
                    // A signature-carrying callee (marks and proofs are one table,
                    // `bpInferWrites`): safe when every written position takes a place this
                    // body owns (`slotsSafe`).
                    val sig: *Str = this.writesOf.getPtr(calleeName)
                    if (sig != null && this.slotsSafe(node, callee, sig)) {
                        safe = true
                    }
                }
            }
            if (!safe && bpMachineStep(callee)) {
                // The `for` machine's own step; see `bpMachineStep`.
                safe = true
            }
            if (!safe) {
                this.impureCall = true
                if (ck == AstNodeCategory.ExprName || ck == AstNodeCategory.ExprMember) {
                    this.blocked.append(xmlAttr(callee, AstNodeAttributeKind.Name))
                } else {
                    this.blocked.append("(a value call)")
                }
            }
        }
        if (kind == AstNodeCategory.ExprRef || kind == AstNodeCategory.ExprDeref) {
            this.markTaken(node)
        }
        if (kind == AstNodeCategory.ExprLambda) {
            this.markLambda(node)
        }
        for (*child in node.Children) {
            this.walk(child)
        }
    }
}

// The parameters that may be *called* without dirtying the body: a declared callable type whose
// every parameter is a value - no `*T`, no `&T`, either of which hands the callee a place it
// could write through. A bare type parameter stays out (sound refusal).
fun bpCallableParams(fn: *AstXmlNode): Dictionary<Str, Bool> {
    var out: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*param in xmlChildren(fn, AstNodeKind.Param)) {
        val paramType: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (xmlIsEmpty(paramType) || xmlKind(paramType) != AstNodeCategory.TypeFunction) {
            continue
        }
        var byValue: Bool = true
        for (*one in xmlChildren(paramType, AstNodeKind.ParamType)) {
            val oneKind: AstNodeCategory = xmlKind(one)
            if (oneKind == AstNodeCategory.TypePointer || oneKind == AstNodeCategory.TypeReference) {
                byValue = false
            }
        }
        if (byValue) {
            out.insert(xmlAttr(param, AstNodeAttributeKind.Name), true)
        }
    }
    return out
}

// The `for` lowering's machine step (impl_specs/for.md): the desugar steps `_sm_for<n>` with
// `tryAdvance`, stamping the callee (`ForTemplate = "step"`, ParserStmt.parseFor) - the compiler's
// own stamp, never a program's. The machine only comes from `iterValues`/`iter` in the same body,
// and the slot it fills is the template's own; trusting the step is what lets a `for` borrow.
fun bpMachineStep(callee: *AstXmlNode): Bool {
    if (xmlKind(callee) != AstNodeCategory.ExprMember) {
        return false
    }
    if (xmlAttr(callee, AstNodeAttributeKind.Name) != "tryAdvance") {
        return false
    }
    return xmlAttr(callee, AstNodeAttributeKind.ForTemplate) == "step"
}

// ---- the decision -----------------------------------------------------------

// A type worth borrowing: a value the C++ copies on every call. A scalar is not (it is passed in a
// register), a handle is not (it is already a pointer), and `Span`/`Array` are not (`Span` is a
// pointer and a length; `Array` is already a shared reference).
fun bpHeavy(typeNode: *AstXmlNode, types: *Dictionary<Str, Bool>): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    val name: Str = xmlAttr(typeNode, AstNodeAttributeKind.Name)
    if (kind == AstNodeCategory.TypeGeneric) {
        return name != "Span" && name != "Array"
    }
    if (kind != AstNodeCategory.TypeNamed) {
        return false
    }
    return name == "Str" || types.has(name)
}

// Why a candidate was refused, for `--showBorrow`: the first write the rule saw, or the callee names that made a call untrusted.
fun bpWhy(facts: *BpFacts): Str {
    if (facts.fieldWrite) {
        return "writes a field, an index or a pointer"
    }
    if (facts.staticWrite) {
        return "writes a file-level var"
    }
    return "calls " + joinStrs(facts.blocked, ", ")
}

// The names of a set, comma-separated in insertion order (a small set; determinism is the point).
fun bpNames(names: *Dictionary<Str, Bool>): Str {
    // Bound first: a `for` over a temporary would borrow a pointer into it (`agents.md`).
    val keys: List<Str> = names.keys()
    return joinStrs(keys, ", ")
}

// The data classes whose *copy* is deep: a `Str` field, or a field of another such class; a
// `List`/`Array`/`&T` field is a refcount, not a copy. Gates the `for` promotion: a deep element
// pays a copy (and for `Str`, an allocation) per iteration. Kept for sema's promotions
// (`bpDeepElement`, `bpLoopReadOnly`).
var bpDeepTypes: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
var bpTrustedNames: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
var bpStaticNames: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
var bpKnownTypes: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
var bpMutatesNames: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
// Names that can move a container's buffer (author `grows` marks, closed over by `bpInferGrows`):
// the span binding's gate for pointer roots - a span bound before a loop dangles the moment the
// loop reallocates its buffer, and through a raw pointer the alias is invisible, so the gate
// refuses a growing call on *any* receiver (`impl_specs/for-walk.md`, "The span binding").
var bpGrowsNames: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
// Names carrying an author's `data`/`borrow` mark: the only callees whose *result* the classifier
// may derive from their arguments. A proved-clean name says nothing about what its result aliases
// (a clean `getSourceGens` hands back a static's storage), so an unmarked result is
// unattributable (`bpClassifyPlace`).
var bpResultTrusted: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// The write-signature table the fixpoint proved (name -> the comma positions it writes,
// the receiver at 0), with the author's `mutates` marks seeded in. Kept for the rewrite
// walk, sema's promotions and the span walk, beside the trusted names.
var bpWritesNames: Dictionary<Str, Str> = Dictionary<Str, Str>()
fun bpDeepClasses(modules: *List<AstXmlNode>): Dictionary<Str, Bool> {
    // Declarations by name, so a base chain can be walked: inheritance is field appending, and
    // a field a base carries makes the derived class deep too (specs/declarations.md).
    var declsByName: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    for (*module in modules) {
        for (*decl in xmlDecls(module)) {
            if (decl.name == AstNodeKind.DataClass) {
                declsByName.insert(xmlAttr(decl, AstNodeAttributeKind.Name), *decl)
            }
        }
    }
    var deep: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var changed: Bool = true
    while (changed) {
        changed = false
        for (*module in modules) {
            for (*decl in xmlDecls(module)) {
                if (decl.name != AstNodeKind.DataClass) {
                    continue
                }
                val name: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
                if (deep.has(name)) {
                    continue
                }
                if (bpClassDeep(*decl, *declsByName, *deep)) {
                    deep.insert(name, true)
                    changed = true
                }
            }
        }
    }
    return deep
}

// Whether any field on the class's chain - its own or a base's - is `Str` or a deep class. A base is looked up by name; a link the tables do not hold ends the walk.
fun bpClassDeep(
    decl: *AstXmlNode, declsByName: *Dictionary<Str, AstXmlNode>, deep: *Dictionary<Str, Bool>
): Bool {
    var current: *AstXmlNode = decl
    var guard: Int = 0
    while (current != null && guard < 64) {
        guard++
        for (*field in xmlChildren(*current, AstNodeKind.Field)) {
            val fieldType: *AstXmlNode = xmlChildPtr(field, AstNodeKind.Type)
            if (xmlKind(fieldType) != AstNodeCategory.TypeNamed) {
                continue
            }
            val fieldName: Str = xmlAttr(fieldType, AstNodeAttributeKind.Name)
            if (fieldName == "Str" || deep.has(fieldName)) {
                return true
            }
        }
        val baseName: Str = xmlAttr(*current, AstNodeAttributeKind.Base)
        if (baseName == "") {
            break
        }
        val base: *AstXmlNode = declsByName.getPtr(baseName)
        if (base == null) {
            break
        }
        current = base
    }
    return false
}

// Whether a `for` variable of this element type is worth the pointer form: the copy is deep
// (`Str`, or a data class holding one), or a container of a deep element - ownership recurses
// through the containers, and types are acyclic so it ends. Scalars, handles and views are left
// as written - `impl_specs/for.md` measured the value form as fast or faster for them.
fun bpDeepElement(typeNode: *AstXmlNode): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind != AstNodeCategory.TypeNamed && kind != AstNodeCategory.TypeGeneric) {
        return false
    }
    val name: Str = xmlAttr(typeNode, AstNodeAttributeKind.Name)
    if (kind == AstNodeCategory.TypeNamed) {
        if (name == "Str") {
            return true
        }
        return bpDeepTypes.has(name)
    }
    if (name != "List" && name != "Dictionary" && name != "Opt" && name != "Res") {
        return false
    }
    val args: List<AstXmlNode> = xmlChildren(typeNode, AstNodeKind.TypeArg)
    for (*arg in args) {
        if (bpDeepElement(arg)) {
            return true
        }
    }
    return false
}

// Whether `body` only reads `name`: no write through it, no `&`/`*`, no capture, and no call the
// fixpoint cannot trust - so the element's place is stable for the whole loop. The same rule the
// parameter borrow uses, so a `for` promotion and a parameter borrow agree.
fun bpLoopReadOnly(body: *List<AstXmlNode>, name: *Str): Bool {
    var facts: BpFacts = BpFacts(
        false, false, false, *bpStaticNames, *bpTrustedNames, *bpKnownTypes, *bpWritesNames,
        Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), List<Str>(),
        "", Dictionary<Str, Int>(), Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(), Dictionary<Str, Int>(), false
    )
    for (*stmt in body) {
        // The template's own binding (`val <name> = <machine>.current`) is the declaration the
        // promotion exists to retype, not a disqualifying write; any other write to the name is.
        val declName: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
        if (declName == name && xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
            continue
        }
        facts.walk(stmt)
    }
    if (facts.fieldWrite || facts.staticWrite || facts.impureCall) {
        return false
    }
    if (facts.written.has(*name) || facts.taken.has(*name) || facts.inLambda.has(*name)) {
        return false
    }
    return true
}

// Whether `body` only reads the place named `name`, borrowed out of `root` (a `val x = c[i]`
// promotion's two names): the `bpLoopReadOnly` rule plus the root - a root rebind frees the
// storage the borrowed place lives in, and a capture of either name could carry the pointer out.
fun bpPlaceReadOnly(body: *List<AstXmlNode>, name: *Str, root: *Str): Bool {
    var facts: BpFacts = BpFacts(
        false, false, false, *bpStaticNames, *bpTrustedNames, *bpKnownTypes, *bpWritesNames,
        Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), List<Str>(),
        *root, Dictionary<Str, Int>(), Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(), Dictionary<Str, Int>(), false
    )
    for (*stmt in body) {
        // The promoted declaration itself is the binding being retyped, not a write.
        val declName: Str = xmlAttr(stmt, AstNodeAttributeKind.Name)
        if (declName == name && xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
            continue
        }
        facts.walk(stmt)
    }
    if (facts.fieldWrite || facts.staticWrite || facts.impureCall) {
        return false
    }
    if (facts.written.has(*name) || facts.taken.has(*name) || facts.inLambda.has(*name)) {
        return false
    }
    if (facts.written.has(*root) || facts.taken.has(*root) || facts.inLambda.has(*root)) {
        return false
    }
    return true
}


// The names hand-written C++ may call: `<name>(` anywhere in a resource body or a prelude header.
// Coarse on purpose - a missed name would be rewritten under C++ compiled against the exact
// signature; a false positive only costs a parameter that stays by value.
fun bpCppCalled(texts: *List<Str>): Dictionary<Str, Bool> {
    var out: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*text in texts) {
        val len: Int = text.size()
        var i: Int = 0
        while (i < len) {
            val ch: Char = text[i]
            if (ch.isAlpha() || ch == '_') {
                val start: Int = i
                while (i < len) {
                    val part: Char = text[i]
                    if (!part.isAlphaOrDigit() && part != '_') {
                        break
                    }
                    i++
                }
                var after: Int = i
                while (after < len) {
                    val gap: Char = text[after]
                    if (gap != ' ' && gap != '\t') {
                        break
                    }
                    after++
                }
                if (after < len && text[after] == '(') {
                    out.insert(text.substr(start, i - start), true)
                }
            } else {
                i++
            }
        }
    }
    return out
}

// ---- the rewrite ------------------------------------------------------------

// The parameter's type as a `*T`, the borrow spelling the language already has.
fun bpPointerNode(inner: *AstXmlNode): AstXmlNode {
    var node: AstXmlNode = AstXmlNode(
        AstNodeKind.Type, AstNodeCategory.TypePointer,
        List<AstNodeAttribute>(), Array<AstXmlNode>()
    )
    var renamed: AstXmlNode = inner
    renamed.name = AstNodeKind.Inner
    xmlAddChild(node, renamed)
    return node
}

// The parameter with its `Type` child replaced by the pointer.
fun bpBorrowParam(param: *AstXmlNode): AstXmlNode {
    var out: AstXmlNode = AstXmlNode(param.name, param.kind, param.attributes, Array<AstXmlNode>())
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    for (*child in param.Children) {
        if (child.name == AstNodeKind.Type) {
            kids.append(bpPointerNode(*child))
        } else {
            var kept: AstXmlNode = child
            kids.append(kept)
        }
    }
    out.Children = kids.toArray()
    return out
}

// One declaration, with the parameters the body only reads borrowed. `this` is a receiver the
// emitter already passes as `T* self`, never borrowed here; a prelude name hand-written C++ may
// call keeps its exact signature (`bpCppCalled`) - a refusal there, not a rewrite.
fun bpBorrowDecl(
    decl: *AstXmlNode, method: Bool, types: *Dictionary<Str, Bool>, reads: *Dictionary<Str, Bool>,
    statics: *Dictionary<Str, Bool>, cppCalled: *Dictionary<Str, Bool>, prelude: Bool
): AstXmlNode {
    val params: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    if (params.size() == 0) {
        return decl
    }
    val body: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Body)
    if (xmlIsEmpty(body)) {
        return decl
    }
    var facts: BpFacts = BpFacts(
        false, false, false, statics, reads, types, *bpWritesNames,
        Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), Dictionary<Str, Bool>(), List<Str>(),
        "", bpParamIndexes(decl, method), bpCallableParams(decl),
        Dictionary<Str, Bool>(), Dictionary<Str, Int>(), bpHasReceiver(decl, method)
    )
    for (*stmt in body.Children) {
        facts.walk(stmt)
    }
    // A write through a field/index/deref or a file-level `var`, or a call the analysis cannot
    // trust, borrows nothing: each is the "unsure" that means escape.
    if (facts.fieldWrite || facts.staticWrite || facts.impureCall) {
        if (bpShow() || diagOn("borrow")) {
            val xmlAttrText: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
            val bpWhyText: Str = bpWhy(*facts)
            bpNote(`borrow- @xmlAttrText @bpWhyText`)
        }
        return decl
    }
    var borrowed: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*param in params) {
        val name: Str = xmlAttr(param, AstNodeAttributeKind.Name)
        if (name == "this") {
            continue
        }
        if (facts.written.has(name) || facts.taken.has(name) || facts.inLambda.has(name)) {
            continue
        }
        val declared: *AstXmlNode = xmlChildPtr(param, AstNodeKind.Type)
        if (bpHeavy(declared, types)) {
            borrowed.insert(name, true)
        }
    }
    if (borrowed.size() == 0) {
        // The body was clean but nothing survived the per-param checks: say which heavy
        // parameter was refused and why - the one answer the report otherwise leaves silent.
        if (bpShow() || diagOn("borrow")) {
            var refused: Str = ""
            for (*param in params) {
                val paramName: Str = xmlAttr(param, AstNodeAttributeKind.Name)
                if (paramName == "this") {
                    continue
                }
                if (!bpHeavy(xmlChildPtr(param, AstNodeKind.Type), types)) {
                    continue
                }
                var why: Str = ""
                if (facts.written.has(paramName)) {
                    why = "written"
                }
                if (facts.taken.has(paramName)) {
                    if (why != "") {
                        why = why + "+"
                    }
                    why = why + "taken"
                }
                if (facts.inLambda.has(paramName)) {
                    if (why != "") {
                        why = why + "+"
                    }
                    why = why + "captured"
                }
                if (why == "") {
                    why = "refused"
                }
                if (refused != "") {
                    refused = refused + " "
                }
                refused = refused + paramName + ":" + why
            }
            if (refused != "") {
                val declName: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
                bpNote(`borrow- @declName @refused`)
            }
        }
        return decl
    }
    val name: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
    if (prelude && cppCalled.has(name)) {
        if (bpShow() || diagOn("borrow")) {
            bpNote(`borrow- @name C++ calls it (prelude)`)
        }
        return decl
    }
    if (bpShow() || diagOn("borrow")) {
        val bpNamesText: Str = bpNames(*borrowed)
        bpNote(`borrow+ @name @bpNamesText`)
    }
    // `--no-borrow`: the analysis above still runs (so `--showBorrow` reads it), the rewrite does
    // not - the emitted C++ is what the author wrote.
    if (bpNoBorrow()) {
        return decl
    }
    bpRewrittenDecls = bpRewrittenDecls + 1
    var out: AstXmlNode = AstXmlNode(decl.name, decl.kind, decl.attributes, Array<AstXmlNode>())
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    for (*child in decl.Children) {
        if (child.name == AstNodeKind.Param && borrowed.has(xmlAttr(child, AstNodeAttributeKind.Name))) {
            kids.append(bpBorrowParam(*child))
        } else {
            var kept: AstXmlNode = child
            kids.append(kept)
        }
    }
    out.Children = kids.toArray()
    return out
}

// The declarations the pass rebuilt, for the `borrow` topic's summary (reset per program).
var bpRewrittenDecls: Int = 0

// One module rewritten: a data class rebuilt when a method borrows, a function when it borrows.
// Only a name the fixpoint weighed is touched; a declaration whose name has a twin the pass could
// not read (a bodyless prototype beside a generated body) must keep the signature the twin's
// callers resolve against.
fun bpRewriteModule(
    module: *AstXmlNode, types: *Dictionary<Str, Bool>, reads: *Dictionary<Str, Bool>,
    statics: *Dictionary<Str, Bool>, valueUsed: *Dictionary<Str, Bool>,
    cppCalled: *Dictionary<Str, Bool>, prelude: Bool
): AstXmlNode {
    var changed: Bool = false
    var kids: List<AstXmlNode> = List<AstXmlNode>()
    for (*child in module.Children) {
        if (child.name == AstNodeKind.Function) {
            val name: Str = xmlAttr(child, AstNodeAttributeKind.Name)
            if ((reads.has(name) || bpWritesNames.has(name)) && !valueUsed.has(name)) {
                kids.append(bpBorrowDecl(child, false, types, reads, statics, cppCalled, prelude))
                changed = true
                continue
            }
        }
        if (child.name == AstNodeKind.DataClass) {
            var methods: List<AstXmlNode> = List<AstXmlNode>()
            var rebuilt: Bool = false
            for (*method in child.Children) {
                if (method.name == AstNodeKind.Function) {
                    val name: Str = xmlAttr(method, AstNodeAttributeKind.Name)
                    if ((reads.has(name) || bpWritesNames.has(name)) && !valueUsed.has(name)) {
                        methods.append(bpBorrowDecl(method, true, types, reads, statics, cppCalled, prelude))
                        rebuilt = true
                        continue
                    }
                }
                var kept: AstXmlNode = method
                methods.append(kept)
            }
            if (rebuilt) {
                var cls: AstXmlNode = AstXmlNode(child.name, child.kind, child.attributes, Array<AstXmlNode>())
                cls.Children = methods.toArray()
                kids.append(cls)
                changed = true
                continue
            }
        }
        var kept: AstXmlNode = child
        kids.append(kept)
    }
    if (!changed) {
        return module
    }
    return AstXmlNode(module.name, module.kind, module.attributes, kids.toArray())
}

// The fixpoint's facts, rebuilt from the modules: the classification inside `bpPureWalk`
// consults the provenance table (`bpClassifyPlace`), so each outer round of the two
// fixpoints below re-collects them against the table it just seeded.
fun bpCollectFacts(
    preludeModules: List<AstXmlNode>, modules: List<AstXmlNode>,
    statics: *Dictionary<Str, Bool>, types: *Dictionary<Str, Bool>,
    reads: *Dictionary<Str, Bool>
): List<BpPure> {
    var factList: List<BpPure> = List<BpPure>()
    for (*pre in preludeModules) {
        bpPurCollect(pre, *statics, *types, *reads, *factList)
    }
    for (*mod in modules) {
        bpPurCollect(mod, *statics, *types, *reads, *factList)
    }
    return factList
}

// A shallow copy of one of the pass's sets, per the outer round's fresh seed.
fun bpCopyReads(src: *Dictionary<Str, Bool>): Dictionary<Str, Bool> {
    var out: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (key in src.keys()) {
        out.insert(key, true)
    }
    return out
}

// What the pass produced: the prelude and the modules, both rewritten - the prelude's Simse bodies borrow like a module's (`bpCppCalled` guards the rest).
data class BpRewrite(
    var prelude: List<AstXmlNode>,
    var modules: List<AstXmlNode>
)

// The pass: the prelude and the program modules, with every parameter a body only reads borrowed.
// The walk order is fixed (module order, then declaration order) and the decision is a pure
// function of the module text and the declaration sets, so two runs agree byte for byte.
fun bpBorrowParams(
    preludeModules: List<AstXmlNode>, modules: List<AstXmlNode>, cppTexts: *List<Str>
): BpRewrite {
    var types: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var reads: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var statics: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var mutates: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var grows: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var authorSigs: Dictionary<Str, Str> = Dictionary<Str, Str>()
    bpResultTrusted = Dictionary<Str, Bool>()
    // The emitter-spelled builtins (`print`/`println`) take their argument by `const T&` and
    // write it where it stands (`IlPrintCall.kt`, `EscapeIl.epBuiltinBorrow` for retention) -
    // trusted by seed, so a body that only prints is not borrow-dirty.
    for (builtin in bpBorrowBuiltins()) {
        reads.insert(builtin, true)
    }
    for (*pre in preludeModules) {
        bpCollectDecls(pre, *types, *reads, *statics, *mutates, *authorSigs, *grows)
    }
    for (*mod in modules) {
        bpCollectDecls(mod, *types, *reads, *statics, *mutates, *authorSigs, *grows)
    }

    var candidates: List<AstXmlNode> = List<AstXmlNode>()
    var candidateNames: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*pre in preludeModules) {
        bpCandidates(pre, *candidates, *candidateNames)
    }
    for (*mod in modules) {
        bpCandidates(mod, *candidates, *candidateNames)
    }
    var valueUsed: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*pre in preludeModules) {
        bpGatherValueUses(pre, *candidateNames, *valueUsed)
    }
    for (*mod in modules) {
        bpGatherValueUses(mod, *candidateNames, *valueUsed)
    }

    // Grows `reads` and the signature table from the marks and the bodies (see
    // `bpInferWrites`). The blocked set is shape-only and never changes across the rounds.
    var blocked: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*pre in preludeModules) {
        bpBlockedNames(pre, *reads, *blocked)
    }
    for (*mod in modules) {
        bpBlockedNames(mod, *reads, *blocked)
    }
    // The two fixpoints alternate: the write fixpoint proves which names borrow-clean, the
    // provenance fixpoint proves which of *those* results derive from their arguments, and each
    // entry makes more bodies attribute. Both tables only grow, so the alternation settles; past
    // the cap, the reset falls back to the table-less sound floor.
    bpResultNames = Dictionary<Str, Str>()
    // `bpProvWalk` classifies against these two (shape-only: the file-level vars and the data
    // classes, unchanged by the rounds below).
    bpStaticNames = statics
    bpKnownTypes = types
    var seedReads: Dictionary<Str, Bool> = bpCopyReads(*reads)
    var writesOf: Dictionary<Str, Str> = Dictionary<Str, Str>()
    var factList: List<BpPure> = bpCollectFacts(preludeModules, modules, *statics, *types, *reads)
    bpInferWrites(*factList, *blocked, *reads, *writesOf, *authorSigs)
    var outer: Int = 0
    var moved: Bool = true
    while (moved && outer < 4) {
        outer++
        bpInferResults(*factList, *reads)
        var readsBefore: Dictionary<Str, Bool> = bpCopyReads(*reads)
        var writesBefore: Dictionary<Str, Str> = Dictionary<Str, Str>()
        for (key in writesOf.keys()) {
            writesBefore.insert(key, *writesOf.getPtr(key))
        }
        reads = bpCopyReads(*seedReads)
        writesOf = Dictionary<Str, Str>()
        factList = bpCollectFacts(preludeModules, modules, *statics, *types, *reads)
        bpInferWrites(*factList, *blocked, *reads, *writesOf, *authorSigs)
        moved = reads.size() != readsBefore.size() || writesOf.size() != writesBefore.size()
        if (!moved) {
            for (key in reads.keys()) {
                if (!readsBefore.has(key)) {
                    moved = true
                    break
                }
            }
        }
        if (!moved) {
            for (key in writesOf.keys()) {
                if (!writesBefore.has(key)) {
                    moved = true
                    break
                }
                if (*writesBefore.getPtr(key) != *writesOf.getPtr(key)) {
                    moved = true
                    break
                }
            }
        }
        if (moved && outer == 4) {
            bpResultNames = Dictionary<Str, Str>()
            reads = bpCopyReads(*seedReads)
            writesOf = Dictionary<Str, Str>()
            factList = bpCollectFacts(preludeModules, modules, *statics, *types, *reads)
            bpInferWrites(*factList, *blocked, *reads, *writesOf, *authorSigs)
            moved = false
        }
    }
    if (diagOn("borrow")) {
        val readsDiag: Str = reads.size().toString()
        val writesDiag: Str = writesOf.size().toString()
        val resultsDiag: Str = bpResultNames.size().toString()
        val staticsDiag: Str = statics.size().toString()
        val blockedDiag: Str = blocked.size().toString()
        diagTrace(
            "borrow",
            `fixpoint: @readsDiag trusted, @writesDiag signatures, @resultsDiag provenance, @staticsDiag statics, @blockedDiag blocked`
        )
    }

    // The analysis's results, kept for sema's `for` promotion (the caches above): the trusted
    // names and file-level vars weigh a loop body, and the deep classes gate the element type.
    var allModules: List<AstXmlNode> = List<AstXmlNode>()
    for (*pre in preludeModules) {
        allModules.append(pre)
    }
    for (*mod in modules) {
        allModules.append(mod)
    }
    bpDeepTypes = bpDeepClasses(*allModules)
    bpTrustedNames = reads
    bpMutatesNames = mutates
    // The growing closure runs after the outer rounds settle: it reads the final facts,
    // and nothing in the rounds consults it (the span gate runs in sema, after the pass).
    bpInferGrows(*factList, *grows)
    bpGrowsNames = grows
    bpWritesNames = writesOf
    // The final facts, kept where `bpBodyWritesOf` can read them: the events are what the last
    // round weighed, classified against the tables as they stood with it.
    bpFacts = factList
    bpFactsByName = Dictionary<Str, List<Int>>()
    for (factsAt in 0 until factList.size()) {
        val fact: *BpPure = *factList[factsAt]
        val factName: Str = fact.name
        var known: *List<Int> = bpFactsByName.getPtr(factName)
        if (known == null) {
            bpFactsByName.insert(factName, List<Int>())
            known = bpFactsByName.getPtr(factName)
        }
        known.append(factsAt)
    }

    // Both sides are rewritten: a Simse-bodied prelude declaration borrows exactly like a module
    // one, and only a name C++ may call keeps its authored signature (inside `bpBorrowDecl`).
    bpRewrittenDecls = 0
    var cppCalled: Dictionary<Str, Bool> = bpCppCalled(cppTexts)
    var outPrelude: List<AstXmlNode> = List<AstXmlNode>()
    for (*pre in preludeModules) {
        outPrelude.append(bpRewriteModule(pre, *types, *reads, *statics, *valueUsed, *cppCalled, true))
    }
    var out: List<AstXmlNode> = List<AstXmlNode>()
    for (*mod in modules) {
        out.append(bpRewriteModule(mod, *types, *reads, *statics, *valueUsed, *cppCalled, false))
    }
    if (diagOn("borrow")) {
        val rewrittenDiag: Str = bpRewrittenDecls.toString()
        diagTrace("borrow", `rewrote @rewrittenDiag declaration signature(s)`)
    }
    return BpRewrite(outPrelude, out)
}

// ---- the switches -----------------------------------------------------------

// `--no-borrow`: auto-borrow off. The analysis still runs (`--showBorrow` reads it); the rewrite is skipped - the escape hatch for the day a borrow is wrong.
var bpNoBorrowFlag: Bool = false

fun bpNoBorrow(): Bool {
    return bpNoBorrowFlag
}

fun bpSetNoBorrow(value: Bool): Unit {
    bpNoBorrowFlag = value
}

// `--showBorrow`: the decision for every candidate, collected here and printed by the driver (the pass keeps no stderr of its own): `borrow+ <name> <params>` / `borrow- <name> <why>`.
var bpShowFlag: Bool = false
var bpReport: List<Str> = List<Str>()

fun bpShow(): Bool {
    return bpShowFlag
}

fun bpSetShow(value: Bool): Unit {
    bpShowFlag = value
}

fun bpNote(line: *Str): Unit {
    bpReport.append(*line)
}

fun bpReportLines(): List<Str> {
    return bpReport
}
