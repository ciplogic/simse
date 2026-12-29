// ReachIl.kt
//
// What a lowered unit reaches, read off its ops and its tables: the analysis the emitter's
// reach made over the syntax of every body before the bodies were held units
// (`codegen/IlReach.kt` folds a unit's facts into the reach). Pure reads of the form, so they
// answer for the unit as the scan lowered it - before any pass has touched it. What the ops
// do not spell the lowerer recorded as it went (`IlBody.sourceLiterals`, `forWraps`,
// `forSteps`, `spanIndexed`): the lowerer is the one place that sees both the parser's node
// and the form.

package linear

import compiler

import common

// One unit's reach: the body's and every lambda's it constructs.
data class IlReachFacts(
    // Every name the unit reaches: each call's callee (`IlMethod.name`), the C++ symbol a
    // native call spells (`IlMethod.symbol`), a declared operator's function, and a function
    // or a native read as a value (`IlBody.namePackages`/`nameSymbols`).
    var names: Dictionary<Str, Bool>,

    // How many ops spell a call of the name: `Call`, `CallVoid` and the span conversion.
    var calls: Dictionary<Str, Int>,

    // The `for` template's calls, by name - the machine's wrap and the step - as the lowerer
    // met the parser's stamps (`IlBody.forWraps`/`forSteps`).
    var wraps: Dictionary<Str, Int>,
    var steps: Dictionary<Str, Int>,

    // A function read as a value (a comparator handed to a sort), by name and how often: the
    // reach the syntax walk gave a bare name in an argument position.
    var values: Dictionary<Str, Int>,

    // The head of every type the unit names - a slot's, a callee's signature's, a
    // construction's, a closure's - with no alias followed (`Emitter.reachTypeName` follows
    // one by name, as the walk over the syntax did).
    var typeNames: Dictionary<Str, Bool>,

    // The types the unit constructs (`CallCtor`), by head name: one that declares an
    // `initByValue` extension reaches the setter.
    var ctors: Dictionary<Str, Bool>,

    // The source's string literals under the unit, quoted as written.
    var literals: List<Str>,

    // Whether a body indexes a plain name: the span binding's shape (`IlBody.spanIndexed`).
    var spanIndexed: Bool
) {
    // The uses of `name` that are no `for` template's own: the ops' count less the wraps and
    // the steps the lowerer stamped (at most as many as there are calls), and a value read of
    // the name beside. The walk's "every other call", which tells the reach asked again of the
    // forms (`reachAfterWalk`) whether a name a walked loop stopped making is still called.
    fun otherCalls(name: *Str): Int {
        val spelled: Int = ilReachCount(*this.calls, name)
        val stamped: Int = ilReachCount(*this.wraps, name) + ilReachCount(*this.steps, name)
        var other: Int = spelled - stamped
        if (other < 0) {
            other = 0
        }
        return other + ilReachCount(*this.values, name)
    }
}

fun ilEmptyReach(): IlReachFacts {
    return IlReachFacts(
        Dictionary<Str, Bool>(), Dictionary<Str, Int>(), Dictionary<Str, Int>(),
        Dictionary<Str, Int>(), Dictionary<Str, Int>(), Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(), List<Str>(), false
    )
}

// A count read from a table that may not have the name.
fun ilReachCount(table: *Dictionary<Str, Int>, name: *Str): Int {
    val at: *Int = table.getPtr(*name)
    if (at == null) {
        return 0
    }
    return *at
}

// The heads of every type `node` names, nesting included - `List<Array<Int>>` names both -
// with no alias followed. Asked only of a node known to be a type (a declaration's, in one of
// the roles a type occupies; a `types` entry's), so the roles are not tested here. A machine's
// `..T` names its class, which the machine's own function writes: not a type the program
// reaches, though its arguments (`..List<Int>`) are.
fun ilReachTypeNames(node: *AstXmlNode, out: *Dictionary<Str, Bool>): Unit {
    if (xmlIsEmpty(node)) {
        return
    }
    if (xmlKind(node) != AstNodeCategory.TypeYield) {
        val name: Str = xmlAttr(node, AstNodeAttributeKind.Name)
        if (name != "") {
            out.insert(name, true)
        }
    }
    for (*child in node.Children) {
        ilReachTypeNames(child, out)
    }
}

// The identifiers a type's *text* names (`Span<Char>`: `Span`, `Char`), for a `types` entry
// the extractor registered with no node behind it - a callee's argument type, a machine's
// class. A number is not a name.
fun ilReachTextNames(text: Str, out: *Dictionary<Str, Bool>): Unit {
    val size: Int = text.size()
    var i: Int = 0
    while (i < size) {
        val first: Char = text[i]
        if (ilReachNameChar(first) && !(first >= '0' && first <= '9')) {
            val start: Int = i
            while (i < size && ilReachNameChar(text[i])) {
                i++
            }
            out.insert(text.substr(start, i - start), true)
        } else {
            i++
        }
    }
}

fun ilReachNameChar(c: Char): Bool {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_'
        || (c >= '0' && c <= '9')
}

// The unit's reach: its body's and every lambda's, and the types its closures declare.
fun ilReachOfUnit(unit: *IlUnit): IlReachFacts {
    val out: IlReachFacts = ilEmptyReach()
    ilReachOfBody(*unit.body, *out)
    for (*lambda in unit.lambdas) {
        ilReachOfBody(lambda, *out)
    }
    for (*closure in unit.closures) {
        for (*captured in closure.captureTypes) {
            ilReachTypeNames(captured, *out.typeNames)
        }
        for (*param in closure.paramTypes) {
            ilReachTypeNames(param, *out.typeNames)
        }
        ilReachTypeNames(closure.returnType, *out.typeNames)
    }
    return out
}

// One body: its type table (each entry's node, else its text), the names it reads as values,
// and its ops - a call by its record, a declared operator by the record that rides the op, a
// construction by its type - then what the lowerer stamped as it went.
fun ilReachOfBody(body: *IlBody, out: *IlReachFacts): Unit {
    var i: Int = 0
    while (i < body.types.size()) {
        val node: *AstXmlNode = *body.typeNodes[i]
        if (xmlIsEmpty(node)) {
            ilReachTextNames(body.types[i], *out.typeNames)
        } else {
            ilReachTypeNames(node, *out.typeNames)
        }
        i++
    }
    // What the lowerer proved for a name and no slot spells (a machine's `..T`, a type a
    // declaration could not write).
    for (*entry in body.inferredTypes.keys()) {
        val proved: *AstXmlNode = body.inferredTypes.getPtr(*entry)
        if (proved != null) {
            ilReachTypeNames(proved, *out.typeNames)
        }
    }
    for (*name in body.namePackages.keys()) {
        out.names.insert(*name, true)
        ilCountBump(*out.values, *name)
    }
    for (*name in body.nameSymbols.keys()) {
        out.names.insert(*name, true)
        ilCountBump(*out.values, *name)
        val symbol: *Str = body.nameSymbols.getPtr(*name)
        if (symbol != null) {
            out.names.insert(*symbol, true)
        }
    }
    var k: Int = 0
    while (k < body.ops.size()) {
        val op: *IlOp = *body.ops[k]
        val kind: IlOpKind = op.kind
        if (kind == IlOpKind.Call || kind == IlOpKind.CallVoid || kind == IlOpKind.SpanOf) {
            val method: *IlMethod = ilMethodOf(body, op)
            if (method != null) {
                out.names.insert(method.name, true)
                ilCountBump(*out.calls, method.name)
                if (method.symbol != "") {
                    out.names.insert(method.symbol, true)
                }
            }
        } else if (kind == IlOpKind.BinaryOp) {
            ilReachOperator(body, *op.operands, 4, out)
        } else if (kind == IlOpKind.GetIndex || kind == IlOpKind.IndexAddr) {
            ilReachOperator(body, *op.operands, 3, out)
        } else if (kind == IlOpKind.SetIndex) {
            ilReachOperator(body, *op.operands, 3, out)
            ilReachOperator(body, *op.operands, 4, out)
        } else if (kind == IlOpKind.CallCtor) {
            ilReachConstruction(body, *op.operands, out)
        }
        k++
    }
    for (*name in body.forWraps.keys()) {
        val stamped: *Int = body.forWraps.getPtr(*name)
        if (stamped != null) {
            ilReachAdd(*out.wraps, *name, *stamped)
        }
    }
    for (*name in body.forSteps.keys()) {
        val stamped: *Int = body.forSteps.getPtr(*name)
        if (stamped != null) {
            ilReachAdd(*out.steps, *name, *stamped)
        }
    }
    for (*literal in body.sourceLiterals) {
        out.literals.append(*literal)
    }
    if (body.spanIndexed) {
        out.spanIndexed = true
    }
}

// The declared operator an op spells: the record riding `operands[index]` - `get`/`set` on an
// index, `plus`/`equals`/`compareTo` on a binary - or -1 for the built-in spelling.
fun ilReachOperator(body: *IlBody, operands: *List<Int>, index: Int, out: *IlReachFacts): Unit {
    val at: Int = ilOperandAt(operands, index)
    if (at < 0 || at >= body.methods.size()) {
        return
    }
    out.names.insert(body.methods[at].name, true)
}

// A construction: the head of the type it builds (`ctors`, for the `initByValue` convention)
// and every type its type operand names.
fun ilReachConstruction(body: *IlBody, operands: *List<Int>, out: *IlReachFacts): Unit {
    val at: Int = ilOperandAt(operands, 1)
    if (at < 0 || at >= body.types.size()) {
        return
    }
    val node: *AstXmlNode = *body.typeNodes[at]
    if (xmlIsEmpty(node)) {
        ilReachTextNames(body.types[at], *out.typeNames)
    } else {
        ilReachTypeNames(node, *out.typeNames)
    }
    // The head: the constructed type, whichever argument spelling the entry has.
    val head: Str = ilReachHead(body.types[at])
    if (head != "") {
        out.ctors.insert(head, true)
    }
}

// The first name a type's text spells: `Box<Int>` is `Box`, `*List<Str>` is `List`.
fun ilReachHead(text: Str): Str {
    val size: Int = text.size()
    var i: Int = 0
    while (i < size) {
        if (ilReachNameChar(text[i]) && !(text[i] >= '0' && text[i] <= '9')) {
            val start: Int = i
            while (i < size && ilReachNameChar(text[i])) {
                i++
            }
            return text.substr(start, i - start)
        }
        i++
    }
    return ""
}

// `count` more of `name` in `table`.
fun ilReachAdd(table: *Dictionary<Str, Int>, name: Str, count: Int): Unit {
    if (count <= 0) {
        return
    }
    val seen: *Int = table.getPtr(name)
    var total: Int = count
    if (seen != null) {
        total = *seen + count
    }
    table.insert(name, total)
}
