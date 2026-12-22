// UseDefs.kt
//
// The use-def facts of the linear form, per statement: the names it reads and the names it
// writes, and - once per body, not once per statement - the names a lambda captures. One
// subtree walk per statement fills the reads and the captures, where the captures used to be
// a walk of their own; the set lives on the body because a caller only asks *whether* a name
// is captured, and a per-statement list would be paid for at every statement whether or not
// it is empty.

package optimizations
import compiler

import common
import linear

// ---- counting names ---------------------------------------------------------

// The number recorded for `name`, `missing` when there is none.
fun linUseDefAt(counts: *Dictionary<Str, Int>, name: Str, missing: Int): Int {
    val found: *Int = counts.getPtr(name)
    if (found == null) {
        return missing
    }
    return * found
}

// Every name counted once per occurrence.
fun linUseDefCount(names: List<Str>, counts: *Dictionary<Str, Int>): Unit {
    for (name in names) {
        counts.insert(name, linUseDefAt(counts, name, 0) + 1)
    }
}

// Every name `names` marks, as a presence (the count is incidental), for the body-level set.
fun linUseDefMarkEach(names: List<Str>, marks: *Dictionary<Str, Int>): Unit {
    for (name in names) {
        marks.insert(name, 1)
    }
}

// ---- the names a lambda captures --------------------------------------------

// Every name under `node`, a lambda body included.
fun linUseDefNames(node: *AstXmlNode, names: *List<Str>): Unit {
    if (xmlKind(node) == AstNodeCategory.ExprName) {
        names.append(xmlAttr(node, AstNodeAttributeKind.Name))
    }
    for (*child in node.Children) {
        linUseDefNames(child, names)
    }
}

// The same, marked rather than listed: a lambda's captures are a set, not an ordered run.
fun linUseDefMarkNames(node: *AstXmlNode, marks: *Dictionary<Str, Int>): Unit {
    if (xmlKind(node) == AstNodeCategory.ExprName) {
        marks.insert(xmlAttr(node, AstNodeAttributeKind.Name), 1)
    }
    for (*child in node.Children) {
        linUseDefMarkNames(child, marks)
    }
}

// ---- the names whose storage escapes naming ---------------------------------

// The name a method call is made on, when plain: the emitter hands the receiver as `T* self`
// (`agents.md`), so `text.appendStr(x)` writes `text`.
fun linUseDefReceiver(callee: *AstXmlNode, unsafe: *Dictionary<Str, Bool>): Unit {
    if (xmlIsEmpty(callee) || xmlKind(callee) != AstNodeCategory.ExprMember) {
        return
    }
    val recv: *AstXmlNode = xmlChildPtr(callee, AstNodeKind.Receiver)
    if (!xmlIsEmpty(recv) && xmlKind(recv) == AstNodeCategory.ExprName) {
        unsafe.insert(xmlAttr(recv, AstNodeAttributeKind.Name), true)
    }
}

// The names this body must not treat as a value whichever they hold: one handed to a call (a
// `*T` parameter keeps its address), one under a `&`/`*` (the storage, reachable without naming
// it), and a method call's receiver (`T* self`). `PassFoldConst` reads it, which counts its
// writes as it goes and so does not read a body through `linUseDefsOf`.
fun linUseDefMarkEscapes(node: *AstXmlNode, unsafe: *Dictionary<Str, Bool>): Unit {
    if (node.name == AstNodeKind.Arg && xmlKind(node) == AstNodeCategory.ExprName) {
        unsafe.insert(xmlAttr(node, AstNodeAttributeKind.Name), true)
    }
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.ExprRef || kind == AstNodeCategory.ExprDeref) {
        var place: List<Str> = List<Str>()
        linUseDefNames(node, *place)
        for (placeName in place) {
            unsafe.insert(placeName, true)
        }
    }
    if (kind == AstNodeCategory.ExprCall) {
        linUseDefReceiver(xmlChildPtr(node, AstNodeKind.Callee), unsafe)
    }
    for (*child in node.Children) {
        linUseDefMarkEscapes(child, unsafe)
    }
}

// ---- the facts, per statement -----------------------------------------------

// One statement: the names it reads and the names it writes.
data class LinUseDef(
    var uses: List<Str>,
    var defs: List<Str>
)

// A body's statements with their facts. `captures` is the body's own: which names a lambda
// reads or binds.
data class LinUseDefs(
    var facts: List<LinUseDef>,
    var captures: Dictionary<Str, Int>,
    // Whether the facts describe the body as it stands: a pass that changed nothing leaves them
    // true for the next, any rewrite flips them false (`linUseDefsInvalidate`).
    var valid: Bool
) {
    fun usesAt(i: Int): List<Str> {
        if (i < 0 || i >= this.facts.size()) {
            return List<Str>()
        }
        val fact: *LinUseDef = *this.facts[i]
        return fact.uses
    }

    fun defsAt(i: Int): List<Str> {
        if (i < 0 || i >= this.facts.size()) {
            return List<Str>()
        }
        val fact: *LinUseDef = *this.facts[i]
        return fact.defs
    }
}

// One statement's reads and captures in a single subtree walk. A lambda is where the two part
// ways: it runs when it is called, so its body is not a read here - every name it touches is a
// capture, and the walk stops at the lambda because the captures already are all of them.
fun linUseDefWalk(node: *AstXmlNode, uses: *List<Str>, captures: *Dictionary<Str, Int>): Unit {
    val kind: AstNodeCategory = xmlKind(node)
    if (kind == AstNodeCategory.ExprLambda) {
        linUseDefMarkNames(node, captures)
        return
    }
    if (kind == AstNodeCategory.ExprName) {
        uses.append(xmlAttr(node, AstNodeAttributeKind.Name))
    }
    for (*child in node.Children) {
        linUseDefWalk(child, uses, captures)
    }
}

// The names a statement reads. The plain target of an assignment is written, not read; an
// element or a field the target names is read.
fun linUseDefReads(stmt: *AstXmlNode, uses: *List<Str>, captures: *Dictionary<Str, Int>): Unit {
    if (xmlKind(stmt) == AstNodeCategory.StmtAssign
        && xmlAttr(stmt, AstNodeAttributeKind.Op) == "="
        && xmlKind(xmlChildPtr(stmt, AstNodeKind.Target)) == AstNodeCategory.ExprName
    ) {
        for (*child in stmt.Children) {
            if (child.name != AstNodeKind.Target) {
                linUseDefWalk(child, uses, captures)
            }
        }
        return
    }
    for (*child in stmt.Children) {
        linUseDefWalk(child, uses, captures)
    }
}

// The names a statement writes: a declaration that initializes (a bare one is the storage, not
// a write) and an assignment's plain target.
fun linUseDefWrites(stmt: *AstXmlNode, names: *List<Str>): Unit {
    val kind: AstNodeCategory = xmlKind(stmt)
    if (kind == AstNodeCategory.StmtVarDecl) {
        if (!xmlIsEmpty(xmlChildPtr(stmt, AstNodeKind.Init))) {
            names.append(xmlAttr(stmt, AstNodeAttributeKind.Name))
        }
        return
    }
    if (kind != AstNodeCategory.StmtAssign) {
        return
    }
    val target: *AstXmlNode = xmlChildPtr(stmt, AstNodeKind.Target)
    if (xmlKind(target) == AstNodeCategory.ExprName) {
        names.append(xmlAttr(target, AstNodeAttributeKind.Name))
    }
}

// One body's cache box, keyed by the body's signature. The two use-def passes each need the
// same facts, and a pass that found no rewrite leaves the body byte-identical - so the next
// pass reads the box instead of walking every statement again. The box is a counted reference:
// a pass that holds it can never outlive the data. `linOptimizeBody` invalidates at entry (a
// call may see a changed body) and after every pass that reports a change; a pass that rewrites
// the body inside itself invalidates at the rewrite.
// The box a cache entry holds: a plain value whose `box` field is the counted reference. A
// dictionary entry holding a bare `&LinUseDefs` does not compile (the generic insert reads the
// handle through), so the reference travels as an ordinary field, the shape `Array`'s block
// takes.
data class LinUseDefCache(
    var box: &LinUseDefs
)

var linUseDefCaches: Dictionary<Str, LinUseDefCache> = Dictionary<Str, LinUseDefCache>()

// The box for `signature`, created empty on first sight: one box per body, so two bodies can
// never read each other's facts.
fun linUseDefsFor(signature: *Str): &LinUseDefs {
    val found: *LinUseDefCache = linUseDefCaches.getPtr(signature)
    if (found != null) {
        return found.box
    }
    var fresh: &LinUseDefs = linEmptyUseDefs()
    linUseDefCaches.insert(signature, LinUseDefCache(fresh))
    return fresh
}

// The empty facts a cache box starts as.
fun linEmptyUseDefs(): &LinUseDefs {
    return &LinUseDefs(List<LinUseDef>(), Dictionary<Str, Int>(), false)
}

fun linUseDefsInvalidate(cache: &LinUseDefs): Unit {
    cache.valid = false
}

// One body read once, kept in `cache` while it stays valid: every statement's names - reads and
// captures in one walk.
fun linUseDefsOf(stmts: *List<AstXmlNode>, cache: &LinUseDefs): &LinUseDefs {
    if (cache.valid) {
        return cache
    }
    var facts: List<LinUseDef> = List<LinUseDef>()
    var captures: Dictionary<Str, Int> = Dictionary<Str, Int>()
    for (*stmt in stmts) {
        var uses: List<Str> = List<Str>()
        var defs: List<Str> = List<Str>()
        linUseDefReads(stmt, *uses, *captures)
        linUseDefWrites(stmt, *defs)
        facts.append(LinUseDef(uses, defs))
    }
    cache.facts = facts
    cache.captures = captures
    cache.valid = true
    return cache
}

// The names the body declares at its own level. A declaration is the storage, not a use of the
// name or a definition of it, so it neither keeps a name alive nor stands as one: the passes
// that drop storage want the names nothing else names.
fun linUseDefDeclared(stmts: *List<AstXmlNode>, declared: *Dictionary<Str, Bool>): Unit {
    for (*stmt in stmts) {
        if (xmlKind(stmt) == AstNodeCategory.StmtVarDecl) {
            declared.insert(xmlAttr(stmt, AstNodeAttributeKind.Name), true)
        }
    }
}
