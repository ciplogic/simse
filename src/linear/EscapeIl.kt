// EscapeIl.kt
//
// The escape (retention) table the stack promotion reads (`PromoteRefs.kt`): for every
// function and method, which parameters - the receiver at index 0 - the callee may
// *retain*. A parameter the callee never retains is safe to hand a raw pointer to, so the
// promotion may keep a `&T` local on the stack across the call; one the callee hands out
// (`return p`, a store into a handle, a capture, a call to a parameter that escapes) keeps
// the box.
//
// Was `src/parser/EscapeParams.kt`, a pre-sema scan of every declaration's syntax. The
// fixpoint is the same - a name-keyed growth from below, votes applied together, so a
// recursive cycle is never assumed clean and the outcome does not depend on declaration
// order - and what changed is the per-body scan: the syntax walk became a walk over the
// ops of the units `IlConstScan` already lowered and holds. The shapes on the ops:
//
//   Return of a rooted slot                          -> Escapes (the value is handed out)
//   an address derivation over the parameter         -> a rooted pointer value: a call
//     (`Addr`/`FieldAddr`/`IndexAddr`/`Box`/`Deref` of a handle)     argument whose callee
//                                                                    Escapes retains it, and
//                                                                    a store/return hands it out
//   a store of a handle-typed (or address-derived)   -> Escapes (a second owner)
//   parameter into a variable, field, index, static,
//     container, construction, or the machine's
//     `current` field
//   a call argument rooted at the parameter          -> an event: the callee's own row
//                                                         decides, a round re-reads
//   a built-in conversion call (`Str(x)`)            -> a read, never an escape
//   a capture (the unit's closures, by source name)  -> Escapes
//
// Three states per (name, parameter index):
//   Clean    - every declaration proved it never retains the value;
//   Escapes  - some occurrence hands it out;
//   Unknown  - everything else: a call the table has no proof for, a body-less declaration
//              with no mark, a cycle. The consumer keeps its structural rules for Unknown.
//
// The parameter's *declared* types decide the handle test - the frame's receiver is
// pointer-formed where the declaration is a value - and the tree indexing is kept: the
// receiver at 0 (a method's, a dot form's, or a `this:` parameter's, which the tree counted
// as its first parameter), the declaration's parameters after it. Machine and task units
// carry the instance's own `self` first (their slot 0 is not a declared parameter), so
// their tree index is the slot index less one.

package linear

import compiler

import common
import sema

enum class EpKind {
    Unknown,
    Clean,
    Escapes
}

// The consumer's table: name -> per-index kind. `epKindAt` is the consumer's view.
var epTable: Dictionary<Str, List<EpKind>> = Dictionary<Str, List<EpKind>>()

// The fixpoint's own state, before `epTable` is built from the two.
var epEscapes: Dictionary<Str, List<Bool>> = Dictionary<Str, List<Bool>>()
var epClean: Dictionary<Str, List<Bool>> = Dictionary<Str, List<Bool>>()

// What the analysis knows about `name`'s parameter `index` (index 0 is a method's receiver).
fun epKindAt(name: *Str, index: Int): EpKind {
    val row: *List<EpKind> = epTable.getPtr(*name)
    if (row == null || index < 0 || index >= row.size()) {
        return EpKind.Unknown
    }
    return ( * row)[index]
}

// The builtins the emitter spells with no declaration: `print`/`println` take the value by
// `const T&` and write it where it stands (`IlPrintCall.kt`), so the argument is a borrow.
// This is the mapping the analysis applies where a declared function would carry a `borrow`
// mark. `--no-escape` turns it off with the rest of the optimization.
fun epBuiltinBorrow(name: *Str): Bool {
    if (epNoEscape()) {
        return false
    }
    return * name == "print" || * name == "println"
}

// `--showEscape`: one line per name the analysis weighed, `<name> <kind>,<kind>...`.
var epShowFlag: Bool = false
var epReport: List<Str> = List<Str>()

// `--no-escape`: the table is not built, and neither it nor the `print` mapping feeds the
// promotion - the emitted C++ is what the structural rules alone allow. The escape hatch,
// and how the A/B of the optimization is measured (`tools/_bench_ab.mjs`).
var epNoEscapeFlag: Bool = false

fun epShow(): Bool {
    return epShowFlag
}

fun epSetShow(value: Bool): Unit {
    epShowFlag = value
}

fun epNoEscape(): Bool {
    return epNoEscapeFlag
}

fun epSetNoEscape(value: Bool): Unit {
    epNoEscapeFlag = value
}

fun epNote(line: Str): Unit {
    epReport.append(line)
}

fun epReportLines(): List<Str> {
    return epReport
}

// The kind under construction, from the two flag sets (Escapes wins: a name that was clean in
// an early round and turned escaping later is escaping).
fun epKindNow(name: *Str, index: Int): EpKind {
    val esc: *List<Bool> = epEscapes.getPtr(*name)
    if (esc != null && index >= 0 && index < esc.size() && ( * esc) [index]) {
        return EpKind.Escapes
    }
    val cln: *List<Bool> = epClean.getPtr(*name)
    if (cln != null && index >= 0 && index < cln.size() && ( * cln) [index]) {
        return EpKind.Clean
    }
    return EpKind.Unknown
}

// One name's row, materialised on first touch.
fun epRow(rows: *Dictionary<Str, List<Bool>>, name: *Str): *List<Bool> {
    var row: *List<Bool> = rows.getPtr(*name)
    if (row == null) {
        rows.insert(*name, List<Bool>())
        row = rows.getPtr(*name)
    }
    return row
}

// Record one vote for (name, index); the row grows with false as indices appear.
fun epMarkOr(rows: *Dictionary<Str, List<Bool>>, name: *Str, index: Int): Unit {
    val row: *List<Bool> = epRow(rows, name)
    while (row.size() <= index) {
        row.append(false)
    }
    row[index] = true
}

fun epFlag(rows: *Dictionary<Str, List<Bool>>, name: *Str, index: Int): Bool {
    val row: *List<Bool> = rows.getPtr(*name)
    if (row == null || index < 0 || index >= row.size()) {
        return false
    }
    return row[index]
}

// Set the flag; answers whether it changed (the fixpoint's stop test).
fun epSetFlag(rows: *Dictionary<Str, List<Bool>>, name: *Str, index: Int): Bool {
    val row: *List<Bool> = epRow(rows, name)
    while (row.size() <= index) {
        row.append(false)
    }
    if (row[index]) {
        return false
    }
    row[index] = true
    return true
}

// Whether a declared type is a handle (`&T`, `*T`, the `PList` alias) - what a value copy of is
// a second owner. A bare type parameter may be instantiated with one, so it counts.
fun epHandleType(typeNode: *AstXmlNode, typeParams: List<Str>): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind == AstNodeCategory.TypeReference || kind == AstNodeCategory.TypePointer) {
        return true
    }
    if (kind == AstNodeCategory.TypeGeneric
        && xmlAttr(typeNode, AstNodeAttributeKind.Name) == "PList"
    ) {
        return true
    }
    if (kind == AstNodeCategory.TypeNamed) {
        val name: Str = xmlAttr(typeNode, AstNodeAttributeKind.Name)
        for (*tp in typeParams) {
            if ( * tp == name) {
            return true
        }
        }
    }
    return false
}

// Whether a frame slot holds a handle/pointer: the type node when the extractor kept one,
// else the printed type text as the fallback.
fun epSlotHandle(body: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= body.vars.size()) {
        return false
    }
    val typeNode: AstXmlNode = ilVarType(*body, slot)
    if (!xmlIsEmpty(typeNode)) {
        return ilIsHandleType(typeNode)
    }
    val typeIndex: Int = body.vars[slot].typeIndex
    if (typeIndex >= 0 && typeIndex < body.types.size()) {
        val text: Str = body.types[typeIndex]
        if (text.startsWith("*") || text.startsWith("&") || text.startsWith("PList")) {
            return true
        }
    }
    return false
}

// Whether the op is a *conversion* between the built-in scalars (`Str(x)`, `Int64(n)`): its
// argument is copied, never retained. The record names the type the conversion builds and
// carries no declaration.
fun epIsConversionCall(method: *IlMethod): Bool {
    if (method.declAt >= 0 || method.symbol != "") {
        return false
    }
    if (method.surface != IlCallSurface.Declared) {
        return false
    }
    return semaBuiltinTypeNames().contains(method.name)
}

// One call-argument mention whose vote depends on the current table: the declaration's
// parameter tree index the argument fills, the callee position `epKindNow` reads, and the
// callee's name. A round re-evaluates these instead of walking the ops again.
data class EpEventIl(
    var tree: Int,
    var at: Int,
    var callee: Str
)

// One held unit's scan: the parameter tree indices whose mentions escape by shape, and the
// call-argument events whose vote the table decides.
data class EpUnitScan(
    var escapes: Dictionary<Int, Bool>,
    var events: List<EpEventIl>
)

// The per-slot provenance of parameter roots over one unit: which declaration parameters a
// slot's value is derived from, and whether the derivation handed out an address (rather
// than a copy). A value read (`GetField`/`GetIndex`/arithmetic) drops the root - the copy is
// the caller's value, not its storage - while an address derivation (`Addr`, `FieldAddr`,
// `IndexAddr`, `Box`, a handle `Deref`) keeps it.
data class EpProv(
    var rootAt: List<List<Bool>>,
    var addrAt: List<Bool>,
    var handles: List<Bool>,
    var count: Int
) {
    fun addParam(slot: Int, tree: Int): Unit {
        if (slot < 0 || slot >= this.rootAt.size() || tree < 0 || tree >= this.count) {
            return
        }
        this.rootAt[slot][tree] = true
    }

    // Union `src`'s roots into `dst`; `addrOnly` copies only an address-derived provenance
    // (the persistent variables: a plain value copy does not retain the parameter).
    fun unionFrom(dst: Int, src: Int, addrOnly: Bool): Bool {
        if (dst < 0 || dst >= this.rootAt.size() || src < 0 || src >= this.rootAt.size()) {
            return false
        }
        if (addrOnly && !this.addrAt[src]) {
            return false
        }
        var changed: Bool = false
        var k: Int = 0
        while (k < this.count) {
            if (this.rootAt[src][k] && !this.rootAt[dst][k]) {
                this.rootAt[dst][k] = true
                changed = true
            }
            k++
        }
        if (this.addrAt[src] && !this.addrAt[dst]) {
            this.addrAt[dst] = true
            changed = true
        }
        return changed
    }

    fun markAddr(slot: Int): Bool {
        if (slot < 0 || slot >= this.rootAt.size() || this.addrAt[slot]) {
            return false
        }
        this.addrAt[slot] = true
        return true
    }

    fun hasRoot(slot: Int): Bool {
        if (slot < 0 || slot >= this.rootAt.size()) {
            return false
        }
        var k: Int = 0
        while (k < this.count) {
            if (this.rootAt[slot][k]) {
                return true
            }
            k++
        }
        return false
    }

    fun escapeAll(slot: Int, escapes: *Dictionary<Int, Bool>): Unit {
        if (slot < 0 || slot >= this.rootAt.size()) {
            return
        }
        var k: Int = 0
        while (k < this.count) {
            if (this.rootAt[slot][k]) {
                escapes.insert(k, true)
            }
            k++
        }
    }

    // A store hands the value out when the value is an address/pointer derivation, or the
    // parameter's declared type is a handle (a second owner), or the destination itself is a
    // handle (a handle copy). A value copy of a value parameter stores nothing retained.
    fun escapeStore(slot: Int, dstHandle: Bool, escapes: *Dictionary<Int, Bool>): Unit {
        if (slot < 0 || slot >= this.rootAt.size()) {
            return
        }
        var k: Int = 0
        while (k < this.count) {
            if (this.rootAt[slot][k]) {
                var take: Bool = this.addrAt[slot] || dstHandle
                if (k < this.handles.size() && this.handles[k]) {
                    take = true
                }
                if (take) {
                    escapes.insert(k, true)
                }
            }
            k++
        }
    }

    // Escape every root, whatever the derivation: the machine's `current` field (a yield)
    // and a call argument passed as the place itself (`&p`) hand the parameter out.
    fun escapeForce(slot: Int, escapes: *Dictionary<Int, Bool>): Unit {
        this.escapeAll(slot, escapes)
    }

    fun addEvents(slot: Int, argPos: Int, callee: Str, events: *List<EpEventIl>): Unit {
        if (slot < 0 || slot >= this.rootAt.size()) {
            return
        }
        var k: Int = 0
        while (k < this.count) {
            if (this.rootAt[slot][k]) {
                events.append(EpEventIl(k, argPos, callee))
            }
            k++
        }
    }
}

// The tree index of one call-argument operand: a `Method`'s receiver is the first argument
// (tree index 0), a free call's arguments start at the same operand. The destination and the
// record sit before the arguments in both layouts; a `CallVoid` has no destination.
fun epCallTreeIndex(kind: IlOpKind, j: Int): Int {
    if (kind == IlOpKind.Call) {
        return j - 2
    }
    if (kind == IlOpKind.CallVoid) {
        return j - 1
    }
    if (kind == IlOpKind.SpanOf) {
        return j - 2
    }
    return -1
}

// The method record of a call-like op, or -1: `Call`/`SpanOf` carry the destination first,
// `CallVoid` starts with the record.
fun epCallRecord(op: *IlOp): Int {
    if (ilCallLike(op.kind) && op.operands.size() > 1) {
        return op.operands[1]
    }
    if (op.kind == IlOpKind.CallVoid && op.operands.size() > 0) {
        return op.operands[0]
    }
    return -1
}

// Whether a slot is a persistent variable (a source local or parameter) rather than a
// compiler temporary/expression slot.
fun epSlotPersistent(body: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= body.vars.size()) {
        return false
    }
    val kind: IlVarKind = body.vars[slot].kind
    return kind == IlVarKind.Local || kind == IlVarKind.Argument
}

// One held unit's ops, scanned for the parameter mentions. `slots` maps a frame slot to its
// tree index (the receiver at 0, the declaration's parameters after; a machine's or a task's
// instance `self` is absent from it), `handles` is the declared handle-ness per tree index,
// `sourceNames` the declared parameter's source name per tree index, and `machine` says the
// unit advances a machine (its `current` store is a yield).
fun epScanUnit(
    unit: *IlUnit, slots: Dictionary<Int, Int>, handles: List<Bool>,
    sourceNames: List<Str>, machine: Bool
): EpUnitScan {
    val body: *IlBody = *unit.body
    var scan: EpUnitScan = EpUnitScan(Dictionary<Int, Bool>(), List<EpEventIl>())
    val count: Int = handles.size()
    val nSlots: Int = body.vars.size()
    var rootAt: List<List<Bool>> = List<List<Bool>>()
    var s: Int = 0
    while (s < nSlots) {
        rootAt.append(List<Bool>(count, false))
        s++
    }
    var prov: EpProv = EpProv(rootAt, List<Bool>(nSlots, false), handles, count)
    var slotKeys: List<Int> = slots.keys()
    for (*slot in slotKeys) {
        val treePtr: *Int = slots.getPtr(*slot)
        if (treePtr != null) {
            prov.addParam(*slot, *treePtr)
        }
    }

    // The provenance fixpoint: a temporary's address derivation is followed back to the
    // declaration parameter it roots at. Monotonic (a slot keeps every root it may hold), so
    // a loop or a reused temporary never loses a root.
    var more: Bool = true
    var guard: Int = 0
    while (more && guard < 32) {
        guard++
        more = false
        var i: Int = 0
        while (i < body.ops.size()) {
            val op: *IlOp = *body.ops[i]
            var dst: Int = -1
            var src: Int = -1
            var addrOp: Bool = false
            if (op.kind == IlOpKind.SetVar) {
                if (op.operands.size() > 1) {
                    dst = op.operands[0]
                    src = op.operands[1]
                }
            } else if (op.kind == IlOpKind.Addr || op.kind == IlOpKind.Box) {
                if (op.operands.size() > 1) {
                    dst = op.operands[0]
                    src = op.operands[1]
                    addrOp = true
                }
            } else if (op.kind == IlOpKind.FieldAddr) {
                if (op.operands.size() > 1) {
                    dst = op.operands[0]
                    src = op.operands[1]
                    addrOp = true
                }
            } else if (op.kind == IlOpKind.IndexAddr) {
                if (op.operands.size() > 1) {
                    dst = op.operands[0]
                    src = op.operands[1]
                    addrOp = true
                }
            } else if (op.kind == IlOpKind.Deref) {
                if (op.operands.size() > 1 && epSlotHandle(*body, op.operands[0])) {
                    dst = op.operands[0]
                    src = op.operands[1]
                    addrOp = true
                }
            }
            if (dst >= 0 && src >= 0 && !slots.has(dst)) {
                // A parameter slot itself is a root; a temporary carries every root through,
                // while a persistent local keeps only an address-derived one (a value copy in
                // a local does not retain the parameter).
                var addrOnly: Bool = epSlotPersistent(*body, dst)
                val moved: Bool = prov.unionFrom(dst, src, addrOnly)
                if (moved) {
                    more = true
                }
                if (addrOp) {
                    if (prov.markAddr(dst)) {
                        more = true
                    }
                }
            }
            i++
        }
    }

    // The op walk: every shape that hands a rooted value out, and the call arguments whose
    // vote the callee's row decides.
    var i: Int = 0
    while (i < body.ops.size()) {
        val op: *IlOp = *body.ops[i]
        if (op.kind == IlOpKind.Return) {
            if (op.operands.size() > 0 && op.operands[0] >= 0) {
                prov.escapeAll(op.operands[0], *scan.escapes)
            }
        } else if (op.kind == IlOpKind.SetVar) {
            if (op.operands.size() > 1 && op.operands[1] >= 0) {
                val dst: Int = op.operands[0]
                val src: Int = op.operands[1]
                if (!slots.has(dst)) {
                    if (epSlotPersistent(*body, dst)) {
                        prov.escapeStore(src, epSlotHandle(*body, dst), *scan.escapes)
                    }
                }
            }
        } else if (op.kind == IlOpKind.Addr || op.kind == IlOpKind.Box) {
            if (op.operands.size() > 1 && op.operands[1] >= 0) {
                val dst: Int = op.operands[0]
                if (!slots.has(dst) && epSlotPersistent(*body, dst)) {
                    prov.escapeAll(op.operands[1], *scan.escapes)
                }
            }
        } else if (op.kind == IlOpKind.FieldAddr || op.kind == IlOpKind.IndexAddr) {
            if (op.operands.size() > 1 && op.operands[1] >= 0) {
                val dst: Int = op.operands[0]
                if (!slots.has(dst) && epSlotPersistent(*body, dst)) {
                    prov.escapeAll(op.operands[1], *scan.escapes)
                }
            }
        } else if (op.kind == IlOpKind.Deref) {
            if (op.operands.size() > 1 && op.operands[1] >= 0) {
                val dst: Int = op.operands[0]
                if (!slots.has(dst) && epSlotPersistent(*body, dst) && epSlotHandle(*body, dst)) {
                    prov.escapeAll(op.operands[1], *scan.escapes)
                }
            }
        } else if (op.kind == IlOpKind.Store) {
            if (op.operands.size() > 1 && op.operands[1] >= 0) {
                prov.escapeStore(op.operands[1], false, *scan.escapes)
            }
        } else if (op.kind == IlOpKind.SetField) {
            if (op.operands.size() > 2 && op.operands[2] >= 0) {
                val value: Int = op.operands[2]
                var isCurrent: Bool = false
                if (machine && op.operands.size() > 1) {
                    val field: Str = ilPoolText(*body, op.operands[1])
                    if (field == ilMachineCurrentField()) {
                        isCurrent = true
                    }
                }
                if (isCurrent) {
                    prov.escapeForce(value, *scan.escapes)
                } else {
                    prov.escapeStore(value, false, *scan.escapes)
                }
            }
        } else if (op.kind == IlOpKind.SetIndex) {
            if (op.operands.size() > 2 && op.operands[2] >= 0) {
                prov.escapeStore(op.operands[2], false, *scan.escapes)
            }
        } else if (op.kind == IlOpKind.SetStatic) {
            if (op.operands.size() > 1 && op.operands[1] >= 0) {
                prov.escapeStore(op.operands[1], false, *scan.escapes)
            }
        } else if (op.kind == IlOpKind.Pack) {
            var j: Int = 1
            while (j < op.operands.size()) {
                if (op.operands[j] >= 0) {
                    prov.escapeStore(op.operands[j], false, *scan.escapes)
                }
                j++
            }
        } else if (op.kind == IlOpKind.CallCtor) {
            var j: Int = 2
            while (j < op.operands.size()) {
                if (op.operands[j] >= 0) {
                    prov.escapeStore(op.operands[j], false, *scan.escapes)
                }
                j++
            }
        } else if (op.kind == IlOpKind.CallIndirect || op.kind == IlOpKind.CallIndirectVoid) {
            val base: Int = ilReuseArgBase(op.kind)
            var j: Int = base
            while (j < op.operands.size()) {
                if (op.operands[j] >= 0) {
                    prov.addEvents(op.operands[j], j - base, "(a value call)", *scan.events)
                }
                j++
            }
        } else if (op.kind == IlOpKind.Call || op.kind == IlOpKind.CallVoid
            || op.kind == IlOpKind.SpanOf
        ) {
            val record: Int = epCallRecord(op)
            if (record >= 0 && record < body.methods.size()) {
                val method: *IlMethod = *body.methods[record]
                if (!epBuiltinBorrow(method.name) && !epIsConversionCall(method)) {
                    val base: Int = ilReuseArgBase(op.kind)
                    var j: Int = base
                    while (j < op.operands.size()) {
                        val slot: Int = op.operands[j]
                        if (slot >= 0) {
                            val argPos: Int = epCallTreeIndex(op.kind, j)
                            if (argPos >= 0) {
                                if (method.surface == IlCallSurface.ArmBuilder
                                    || method.kind == IlMethodKind.Constructor
                                ) {
                                    prov.escapeStore(slot, false, *scan.escapes)
                                } else if (ilWritesHas(method.places, argPos)) {
                                    prov.escapeForce(slot, *scan.escapes)
                                } else {
                                    prov.addEvents(slot, argPos, method.name, *scan.events)
                                }
                            }
                        }
                        j++
                    }
                }
            }
        }
        i++
    }

    // A capture is the closure struct keeping the value: every captured parameter escapes.
    // The capture names are the variables' source names; a receiver is never captured (the
    // lambda-`this` shape is refused).
    var c: Int = 0
    while (c < unit.closures.size()) {
        val closure: *IlClosure = *unit.closures[c]
        for (*name in closure.captures) {
            var k: Int = 0
            while (k < sourceNames.size()) {
                if (sourceNames[k] == * name) {
                    scan.escapes.insert(k, true)
                }
                k++
            }
        }
        c++
    }
    return scan
}

// One analyzed function's facts, gathered by the codegen side (where the held units live):
// the table's key, the declared parameter count and handles, whether the declaration votes
// only by its mark (body-less, native, union-generated), and the unit scan when a held unit
// existed for it.
data class EpInput(
    var name: Str,
    var declaredCount: Int,
    var handles: List<Bool>,
    var trusted: Bool,
    var voteByMark: Bool,
    var scanned: Bool,
    var scan: EpUnitScan
)

// The whole-program analysis from the held units, then the fixpoint grown from below until
// nothing moves - the same rounds the syntax scan ran, on events the ops produced.
fun epBuildFromInputs(inputs: List<EpInput>): Unit {
    epEscapes = Dictionary<Str, List<Bool>>()
    epClean = Dictionary<Str, List<Bool>>()
    epTable = Dictionary<Str, List<EpKind>>()
    epReport = List<Str>()
    if (epNoEscape()) {
        // The escape hatch: no table, so every `epKindAt` is Unknown and the promotion falls
        // back to its structural rules.
        return
    }

    // The row width per name: the largest declared parameter count any declaration of the
    // name has. A trailing Unknown entries stay in the row (they read as Unknown either way
    // through `epKindAt`; the width keeps the dump stable).
    var width: Dictionary<Str, Int> = Dictionary<Str, Int>()
    var fi: Int = 0
    while (fi < inputs.size()) {
        val input: EpInput = inputs[fi]
        if (input.declaredCount > 0) {
            val old: *Int = width.getPtr(input.name)
            if (old == null || * old < input . declaredCount) {
                width.insert(input.name, input.declaredCount)
            }
        }
        fi++
    }

    // The fixpoint: Unknown everywhere to start; a round's votes are applied together, so the
    // outcome does not depend on declaration order. A body-less declaration votes only by its
    // mark (`data`/`borrow`, a union class's generated accessors); a function the scan did not
    // lower (an unreached prelude body) has no row and answers Unknown, the conservative kind.
    var changed: Bool = true
    var guard: Int = 0
    while (changed && guard < 64) {
        guard++
        changed = false

        var roundEsc: Dictionary<Str, List<Bool>> = Dictionary<Str, List<Bool>>()
        var roundBad: Dictionary<Str, List<Bool>> = Dictionary<Str, List<Bool>>()
        var seen: Dictionary<Str, List<Bool>> = Dictionary<Str, List<Bool>>()

        var fi2: Int = 0
        while (fi2 < inputs.size()) {
            val input: EpInput = inputs[fi2]
            val name: Str = input.name
            if (input.declaredCount == 0) {
                fi2++
                continue
            }
            if (input.voteByMark) {
                // A body-less declaration votes only by its mark.
                var k: Int = 0
                while (k < input.declaredCount) {
                    epMarkOr(*seen, name, k)
                    if (!input.trusted) {
                        epMarkOr(*roundBad, name, k)
                    }
                    k++
                }
                fi2++
                continue
            }
            var k: Int = 0
            while (k < input.declaredCount) {
                epMarkOr(*seen, name, k)
                k++
            }
            if (!input.scanned) {
                // No held unit (the reach grew after the scan): Unknown, the conservative kind.
                var k2: Int = 0
                while (k2 < input.declaredCount) {
                    epMarkOr(*roundBad, name, k2)
                    k2++
                }
                fi2++
                continue
            }
            var eventEscapes: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
            var eventUnknown: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
            for (*event in input.scan.events) {
                val kind: EpKind = epKindNow(event.callee, event.at)
                if (kind == EpKind.Escapes) {
                    eventEscapes.insert(event.tree, true)
                } else if (kind == EpKind.Unknown) {
                    eventUnknown.insert(event.tree, true)
                }
            }
            k = 0
            while (k < input.declaredCount) {
                if (input.scan.escapes.has(k) || eventEscapes.has(k)) {
                    epMarkOr(*roundEsc, name, k)
                } else if (eventUnknown.has(k)) {
                    epMarkOr(*roundBad, name, k)
                }
                k++
            }
            fi2++
        }

        var names: List<Str> = seen.keys()
        for (*name in names) {
            val row: *List<Bool> = seen.getPtr(*name)
            var k: Int = 0
            while (k < row.size()) {
                if (epFlag(*roundEsc, name, k)) {
                    if (epSetFlag(*epEscapes, name, k)) {
                        changed = true
                    }
                }
                if (!epFlag(*roundBad, name, k) && !epFlag(*epEscapes, name, k)) {
                    if (epSetFlag(*epClean, name, k)) {
                        changed = true
                    }
                }
                k++
            }
        }
    }

    // The consumer's table: the two flag sets as one kind per (name, index).
    var nameSet: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (*name in epEscapes.keys()) {
        nameSet.insert(*name, true)
    }
    for (*name in epClean.keys()) {
        nameSet.insert(*name, true)
    }
    for (*name in width.keys()) {
        nameSet.insert(*name, true)
    }
    for (*name in nameSet.keys()) {
        val esc: *List<Bool> = epEscapes.getPtr(*name)
        val cln: *List<Bool> = epClean.getPtr(*name)
        val wide: *Int = width.getPtr(*name)
        var count: Int = 0
        if (wide != null) {
            count = * wide
        }
        if (esc != null && esc.size() > count) {
            count = esc.size()
        }
        if (cln != null && cln.size() > count) {
            count = cln.size()
        }
        var row: List<EpKind> = List<EpKind>()
        var k: Int = 0
        while (k < count) {
            var kind: EpKind = EpKind.Unknown
            if (esc != null && k < esc.size() && esc[k]) {
                kind = EpKind.Escapes
            } else if (cln != null && k < cln.size() && cln[k]) {
                kind = EpKind.Clean
            }
            row.append(kind)
            k++
        }
        epTable.insert(*name, row)
    }

    if (epShow() || diagOn("escape")) {
        for (*name in epTable.keys()) {
            val row: *List<EpKind> = epTable.getPtr(*name)
            var text: Str = "escape " + * name +" "
            var k: Int = 0
            while (k < row.size()) {
                if (k > 0) {
                    text = text + ","
                }
                val kind: EpKind = row[k]
                if (kind == EpKind.Escapes) {
                    text = text + "Escapes"
                } else if (kind == EpKind.Clean) {
                    text = text + "Clean"
                } else {
                    text = text + "Unknown"
                }
                k++
            }
            epNote(text)
        }
    }
}
