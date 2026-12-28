// IlSlot.kt
//
// The frame and slot walk: seeding types, folding, declared/closure classification and the
// declaration groups. The values themselves are spelled by the printer (IlPrint.kt). `Emitter` extension functions;
// IlCodeGen.kt holds the IL model (IlFrame/IlText/...).

package codegen

import compiler

import sema
import common
import io
import linear
import profiling

// An operand becomes a leaf `AstXmlNode` - a slot is a name, a constant its literal, a
// place the path it came from, folded out of the instruction that built it.
fun Emitter.ilIntAt(map: *Dictionary<Int, Int>, key: Int, fallback: Int): Int {
    val found: *Int = map.getPtr(key)
    if (found != null) {
        return * found
    }
    return fallback
}

fun Emitter.ilBump(map: *Dictionary<Int, Int>, key: Int): Unit {
    map.insert(key, this.ilIntAt(map, key, 0) + 1)
}

// The operand at `index`, or -1 when out of range. Not `ilOperandAt`: a bare call binds
// by simple name across the whole compilation (`src/linear/LinearForm.kt`).
fun Emitter.ilOpOperand(operands: *List<Int>, index: Int): Int {
    if (index >= 0 && index < operands.size()) {
        return operands[index]
    }
    return -1
}

fun Emitter.ilPosAttrs(): List<AstNodeAttribute> {
    var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    if (this.ilAtLine > 0) {
        attrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, this.ilAtLine.toString()))
        attrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, this.ilAtCol.toString()))
    }
    return attrs
}

// The destination slot of an instruction, or -1 when it writes memory or jumps instead
// (`ilWritesDestination`).
fun Emitter.ilDst(op: *IlOp): Int {
    if (!ilWritesDestination(op.kind) || op.operands.size() == 0) {
        return -1
    }
    return op.operands[0]
}

// The frame's types, from the body's own tables. Declared types win over the pass's; a
// machine's type survives only here, its declaration never written (impl_specs/for.md).
fun Emitter.ilSeedFrameTypes(il: *IlBody): Unit {
    val proven: List<Str> = il.inferredTypes.keys()
    for (typeName in proven) {
        val typeNode: *AstXmlNode = il.inferredTypes.getPtr(typeName)
        this.localTypes.insert(typeName, *typeNode)
        this.nameKinds.insert(typeName, this.kindOf(typeNode))
    }
    for ((slot, i) in il.vars) {
        val slotType: AstXmlNode = ilVarType(il, i)
        if (!xmlIsEmpty(slotType)) {
            this.localTypes.insert(slot.name, slotType)
            this.nameKinds.insert(slot.name, this.kindOf(slotType))
        }
    }
}

fun Emitter.ilAnalyze(il: *IlBody, frame: *IlFrame): Unit {
    for ((*op, i) in il.ops) {
        if (op.kind != IlOpKind.Declare) {
            // An instruction that writes memory or jumps has no destination, but its
            // operands are still reads.
            val dst: Int = this.ilDst(op)
            if (dst >= 0 && dst < il.vars.size()) {
                // The *first* write initialises a slot: a loop target is written again
                // every iteration, and the declaration wants the initializer.
                if (!frame.defOp.has(dst)) {
                    frame.defOp.insert(dst, i)
                }
                this.ilBump(*frame.defineCount, dst)
            }
            var j: Int = 0
            while (j < op.operands.size()) {
                var read: Bool = true
                if (j == 0 && dst >= 0) {
                    read = false
                }
                val kind: IlOperandKind = ilOperandKind(op, j)
                if (kind != IlOperandKind.Var && kind != IlOperandKind.Value) {
                    // A label, a pool entry, a type, a callee.
                    read = false
                }
                if (read) {
                    val operand: Int = op.operands[j]
                    if (operand >= 0 && operand < il.vars.size()) {
                        this.ilBump(*frame.useCount, operand)
                    }
                }
                j++
            }
        }
    }
    this.ilDecideTypedFolds(il, frame)
}

// The op kinds whose result is a value with no effect of its own: a read, a copy, an
// address, an arithmetic operation. A call is not one - its result stays declared - and
// neither is a `Cast`, which spells as no value.
fun ilFoldPureKind(kind: IlOpKind): Bool {
    when (kind) {
        IlOpKind.GetField, IlOpKind.GetIndex, IlOpKind.GetStatic, IlOpKind.GetStaticAddr,
        IlOpKind.SetVar, IlOpKind.CopyValue, IlOpKind.BinaryOp, IlOpKind.UnaryOp,
        IlOpKind.Addr, IlOpKind.FieldAddr, IlOpKind.IndexAddr, IlOpKind.Deref, IlOpKind.Box -> {
            return true
        }
    }
    return false
}

fun ilListHasInt(list: *List<Int>, wanted: Int): Bool {
    for (item in list) {
        if (item == wanted) {
            return true
        }
    }
    return false
}

// Over the whole program: the typed single-use temporaries, and how many of them are
// inlined at their use (the measurement of impl_specs/linear-form-plan.md, step 5).
var ilTypedSingleUse: Int = 0
var ilTypedFolded: Int = 0

// Why a compiler-made slot does not fold, one count per reason, printed with the measurement
// (`--diagnostics il`): the reading the next fold rule is ranked by. Asked once per slot
// defined by a writing op, so a slot counts under the first rule that refuses it.
var ilFoldRefusals: Dictionary<Str, Int> = Dictionary<Str, Int>()

fun ilNoteFoldRefusal(why: Str): Unit {
    val prev: *Int = ilFoldRefusals.getPtr(why)
    if (prev != null) {
        ilFoldRefusals.insert(why, *prev + 1)
    } else {
        ilFoldRefusals.insert(why, 1)
    }
}

// How deep a run of inlined temporaries may nest in one expression. The printer spells an
// inlined slot's value by recursion (`ilSlotVal`, `ilOpVal`), one level per link, and
// a link asked deeper than this is spelled as nothing - so a link that would stand there is
// kept a named slot (`ilDecideTypedFolds`): the links that read it start again from its
// name, and a member chain of any length is spelled.
val ilFoldDepth: Int = 24

// Whether the typed temporary `slot`, defined once by the op `def`, is inlined at its
// single read (impl_specs/linear-form-plan.md, step 5). An untyped temporary has no
// storage and must fold; a typed one has a slot, so inlining it *moves an evaluation*
// from the definition to the use, and that is sound only under all of these:
//
// - the definition is a value with no effect of its own (`ilFoldPureKind`);
// - the temporary is a scalar or a handle (`ilIsScalarOrHandle`). A record's copy stays a
//   named object. Inlined, `_sm_base14 = (_sm_span5.ptr[c]); _sm_w_2 = _sm_base14.to` -
//   two loads of the element - made MSVC schedule bench `graph`'s BFS loop 15% slower on
//   this machine's fast cores, and no different on its slow ones; putting the three record
//   copies of that loop back alone restored the row, and the scalar and handle temporaries
//   of the same loop measured free. One benchmark, so the narrower rule is the one kept
//   (impl_specs/linear-form-plan.md, step 5);
// - between the definition and the read there is nothing but other such definitions, and
//   a `Declare`: no label (the same run of straight-line code), no call, no store, no
//   jump - so nothing runs that could change what the definition reads;
// - none of those definitions writes a slot the definition reads (it read the earlier
//   value, and would read the later one at the use);
// - the read is a read. An argument the callee fills is the slot's storage, not its value,
//   when the call spells it `&slot` (`IlMethod.places`), and so is the address of it: an
//   `Addr`, or a `Deref` over a value - the two spell `&slot` - and a value used as the
//   place a store writes through. A handle a callee takes to write *through* is the slot's
//   value (`ilOpWritesThrough`): the callee is handed the pointer.
//
// Two answers are looser than that. An address - of a slot, of a static, of a field through
// a pointer no call can write (`ilInvariantAddress`) - is the same value after anything that
// runs, where a load is not: between its definition and its read anything may stand, but a
// write of a pointer it reads (`ilAddressReads`).
//
// The two typed exceptions that always folded are the first case: a null the position
// typed, and a static name.
fun Emitter.ilTypedTempFolds(il: *IlBody, frame: *IlFrame, slot: Int, def: Int, addressed: *Dictionary<Int, Bool>, addresses: *Dictionary<Int, Bool>): Bool {
    val kind: IlVarKind = il.vars[slot].kind
    if (kind != IlVarKind.Temp && kind != IlVarKind.Expression) {
        return false
    }
    if (this.ilIntAt(frame.defineCount, slot, 0) != 1) {
        ilNoteFoldRefusal("not defined exactly once")
        return false
    }
    if (this.ilIntAt(frame.useCount, slot, 0) > 1) {
        ilNoteFoldRefusal("read more than once")
        return false
    }
    if (this.ilIntAt(frame.useCount, slot, 0) == 0) {
        ilNoteFoldRefusal("never read")
        return false
    }
    if (def < 0 || def >= il.ops.size()) {
        ilNoteFoldRefusal("no definition op")
        return false
    }
    val defOp: *IlOp = *il.ops[def]
    if (this.ilConstructsClosure(defOp, il)) {
        ilNoteFoldRefusal("constructs a closure")
        return false
    }
    if (defOp.kind == IlOpKind.SetVar_Null || defOp.kind == IlOpKind.GetStatic) {
        return true
    }
    // A call defines a value here in two cases. A conversion between the built-in scalar
    // types (`Int64(x)`, `Char(n)`) is a value like any pure one. Any other call folds only
    // into the very op that follows it, and only where C++ sequences the call first
    // (`ilCallBearingFolds`): in a larger expression C++ leaves the order of two operands to
    // the compiler, where the form's is explicit.
    val conversion: Bool = ilScalarConversionOp(il, defOp)
    val call: Bool = defOp.kind == IlOpKind.Call && !conversion
    if (!ilFoldPureKind(defOp.kind) && !conversion && !call) {
        ilNoteFoldRefusal("defined by a " + ilOpKindText(defOp.kind))
        return false
    }
    if (!ilIsScalarOrHandle(*ilVarType(il, slot))) {
        ilNoteFoldRefusal("a record stays a named object")
        return false // a record's copy stays a named object
    }
    var reads: List<Int> = List<Int>()
    ilVerifyReads(il, defOp, *reads)
    val handle: Bool = ilIsHandleType(ilVarType(il, slot))
    // A handle is read where a callee takes it to write through it as much as where an op
    // takes its value.
    val through: Bool = handle
    val address: Bool = this.ilInvariantAddress(il, frame, *addressed, *addresses, defOp)
    var addressReads: List<Int> = List<Int>()
    if (address) {
        this.ilAddressReads(il, frame, *addresses, def, *addressReads)
    }
    var use: Int = -1
    var i: Int = def + 1
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (call && i != def + 1) {
            ilNoteFoldRefusal("a call's result read later than the next op")
            return false // a call's result folds into the next op or stays a named slot
        }
        if (ilOpReadsSlot(il, op, slot) || (through && ilOpWritesThrough(il, op, slot))) {
            use = i
            break
        }
        if (op.kind == IlOpKind.Declare || op.kind == IlOpKind.DeclareInit) {
            i++
            continue
        }
        if (address) {
            if (ilOpWritesAny(il, op, *addressReads)) {
                ilNoteFoldRefusal("an address, and something between writes a pointer it reads")
                return false
            }
            i++
            continue
        }
        if (!ilWritesDestination(op.kind)
            || !(ilFoldPureKind(op.kind) || ilScalarConversionOp(il, op))
        ) {
            ilNoteFoldRefusal("between: a " + ilOpKindText(op.kind) + ", from a " + ilOpKindText(defOp.kind))
            return false
        }
        val other: Int = ilOperandAt(op.operands, 0)
        if (other >= 0 && other < il.vars.size() && ilListHasInt(*reads, other)) {
            ilNoteFoldRefusal("between: a definition writes a slot the definition reads")
            return false
        }
        i++
    }
    if (use < 0) {
        ilNoteFoldRefusal("the read is before the definition")
        return false // the one read is not after the definition
    }
    val useOp: *IlOp = *il.ops[use]
    if (!ilOpReadsSlot(il, useOp, slot)) {
        return true // read only as what a callee writes through: the value, handed on
    }
    // The slot is what the op addresses or writes through only where it is the operand
    // such an op takes that from: `Addr`'s and `Deref`'s source, and operand 0 of a
    // `Store`, a `SetField` or a `SetIndex`. In any other position it is the op's value.
    val atZero: Bool = useOp.operands.size() > 0 && useOp.operands[0] == slot
    if (useOp.kind == IlOpKind.Addr) {
        ilNoteFoldRefusal("its address is taken")
        return false // `&slot`: the address of the temporary, not its value
    }
    if (!handle) {
        if (useOp.kind == IlOpKind.Deref) {
            ilNoteFoldRefusal("its address is taken (a Deref over the value)")
            return false // `&slot` again: the conversion's spelling of it over a value
        }
        if (atZero && (useOp.kind == IlOpKind.Store || useOp.kind == IlOpKind.SetField
                || useOp.kind == IlOpKind.SetIndex)
        ) {
            ilNoteFoldRefusal("the place a store writes through")
            return false // a value used as the place a store writes through
        }
    }
    return true
}

// Whether the op is a call that only converts between the built-in scalar types: its result
// is one (`Int64`), the callee is that type's own name, and it takes the one value. Named
// like a scalar is not enough - `UInt64(12345)` with `import unsafe` builds that module's
// class (`ns3_UInt64{12345}`), a copy that stays a named object.
fun ilScalarConversionOp(il: *IlBody, op: *IlOp): Bool {
    if (op.kind != IlOpKind.Call || op.operands.size() != 3) {
        return false
    }
    val dst: Int = ilOperandAt(op.operands, 0)
    val methodAt: Int = ilOperandAt(op.operands, 1)
    if (dst < 0 || dst >= il.vars.size() || methodAt < 0 || methodAt >= il.methods.size()) {
        return false
    }
    val typeIndex: Int = il.vars[dst].typeIndex
    if (typeIndex < 0 || typeIndex >= il.types.size()) {
        return false
    }
    val name: *Str = *il.types[typeIndex]
    if (!tcIsScalarName(name)) {
        return false
    }
    return il.methods[methodAt].name == name
}

// Whether an operand of `op` is a slot's storage handed to a callee to fill: a position the
// call spells `&slot` (`IlMethod.places`, src/linear/LinearForm.kt). The receiver of a
// `Method` record is position 0, as in `ilOperandIsOut`.
fun ilOperandIsPlace(il: *IlBody, op: *IlOp, index: Int): Bool {
    val method: *IlMethod = ilMethodOf(il, op)
    if (method == null) {
        return false
    }
    val base: Int = ilReuseArgBase(op.kind)
    if (index < base) {
        return false
    }
    var placeOffset: Int = 0
    if (method.kind == IlMethodKind.Method) {
        placeOffset = 1
    }
    return ilWritesHas(method.places, index - base + placeOffset)
}

// Whether `op` takes the slot's value to write through it: an argument the callee fills
// (`Out`) that is not the slot's own storage. Asked of a handle only (`ilTypedTempFolds`).
fun ilOpWritesThrough(il: *IlBody, op: *IlOp, slot: Int): Bool {
    var j: Int = 0
    while (j < op.operands.size()) {
        if (op.operands[j] == slot && ilOperandIsOut(il, op, j) && !ilOperandIsPlace(il, op, j)) {
            return true
        }
        j++
    }
    return false
}

// Whether `op` writes one of the slots: defines it, or hands it to a callee to fill - its
// storage, a position the call spells `&slot`, or a record the callee writes in place. A
// handle handed to be written through is not a write of the slot.
fun ilOpWritesAny(il: *IlBody, op: *IlOp, slots: *List<Int>): Bool {
    if (op.operands.size() > 0 && op.operands[0] >= 0 && ilWritesDestination(op.kind)
        && ilListHasInt(*slots, op.operands[0])
    ) {
        return true
    }
    var j: Int = 0
    while (j < op.operands.size()) {
        val operand: Int = op.operands[j]
        if (operand >= 0 && operand < il.vars.size() && ilListHasInt(*slots, operand)
            && ilOperandIsOut(il, op, j)
            && (ilOperandIsPlace(il, op, j) || !ilIsHandleType(ilVarType(il, operand)))
        ) {
            return true
        }
        j++
    }
    return false
}

// Whether the address `defOp` defines cannot change between its definition and a later
// read: a slot's address (`Addr`) and a static's (`GetStaticAddr`) never do; a field's
// (`FieldAddr`) does not while its base is a named pointer no call can write
// (`ilAddressedSlots`), or an address folded in turn (`addresses`, read in definition
// order). Not one whose base is any other folded expression - an element's address moves
// with its container, a loaded pointer changes with what it was loaded from.
fun Emitter.ilInvariantAddress(il: *IlBody, frame: *IlFrame, addressed: *Dictionary<Int, Bool>, addresses: *Dictionary<Int, Bool>, defOp: *IlOp): Bool {
    if (defOp.kind == IlOpKind.Addr || defOp.kind == IlOpKind.GetStaticAddr) {
        return true
    }
    if (defOp.kind != IlOpKind.FieldAddr) {
        return false
    }
    val base: Int = ilOperandAt(defOp.operands, 1)
    if (base < 0 || base >= il.vars.size()) {
        return false
    }
    if (addresses.has(base)) {
        return true
    }
    if (this.ilFolded(il, frame, base)) {
        return false
    }
    return !addressed.has(base)
}

// The slots the address defined at `def` reads, through the addresses folded into it: a
// slot's address and a static's read none, a field's reads its base.
fun Emitter.ilAddressReads(il: *IlBody, frame: *IlFrame, addresses: *Dictionary<Int, Bool>, def: Int, out: *List<Int>) {
    var at: Int = def
    var hops: Int = 0
    while (hops <= ilFoldDepth && at >= 0 && at < il.ops.size()) {
        val op: *IlOp = *il.ops[at]
        if (op.kind != IlOpKind.FieldAddr) {
            return
        }
        val base: Int = ilOperandAt(op.operands, 1)
        if (base < 0 || base >= il.vars.size()) {
            return
        }
        out.append(base)
        if (!addresses.has(base)) {
            return
        }
        at = this.ilIntAt(frame.defOp, base, -1)
        hops++
    }
}

// The first op after `def` that reads `slot` - its value, or, for a handle, what a callee
// writes through (`ilOpWritesThrough`) - or -1.
fun ilFirstRead(il: *IlBody, slot: Int, def: Int, through: Bool): Int {
    var use: Int = def + 1
    while (use < il.ops.size() && !ilOpReadsSlot(il, *il.ops[use], slot)
        && !(through && ilOpWritesThrough(il, *il.ops[use], slot))
    ) {
        use++
    }
    if (use >= il.ops.size()) {
        return -1
    }
    return use
}

// The slots whose storage something in the body takes rather than their value: the source of
// an `Addr` or of a `Box`, the source of a `Deref` over a value (the two spell `&slot`), what
// a `SpanOf` views, the place a `Store`, a `SetField` or a `SetIndex` writes through, or an
// argument a callee fills (`Out`). A slot not among them is written by this body's own ops
// alone - no call can change it - so where it is read against a call does not matter.
fun ilAddressedSlots(il: *IlBody): Dictionary<Int, Bool> {
    var addressed: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        var source: Int = -1
        if (op.operands.size() > 1 && (op.kind == IlOpKind.Addr || op.kind == IlOpKind.Box)) {
            source = op.operands[1]
        }
        if (op.operands.size() > 1 && op.kind == IlOpKind.Deref
            && op.operands[1] >= 0 && op.operands[1] < il.vars.size()
            && !ilIsHandleType(ilVarType(il, op.operands[1]))
        ) {
            source = op.operands[1]
        }
        if (op.operands.size() > 2 && op.kind == IlOpKind.SpanOf) {
            source = op.operands[2]
        }
        if (source >= 0 && source < il.vars.size()) {
            addressed.insert(source, true)
        }
        if (op.operands.size() > 0 && op.operands[0] >= 0 && il.vars.size() > op.operands[0]
            && (op.kind == IlOpKind.Store || op.kind == IlOpKind.SetField
                || op.kind == IlOpKind.SetIndex)
        ) {
            addressed.insert(op.operands[0], true)
        }
        var j: Int = 0
        while (j < op.operands.size()) {
            if (op.operands[j] >= 0 && op.operands[j] < il.vars.size() && ilOperandIsOut(il, op, j)) {
                addressed.insert(op.operands[j], true)
            }
            j++
        }
        i++
    }
    return addressed
}

// Whether the operand observes nothing a call can change: a literal, or a named slot
// (`ilFolded` refused it) of a scalar or a handle type that nothing in the body addresses - a
// variable read. Not a folded expression, which may read memory; not an addressed slot, which
// a call may write; not a record, which a call may copy on the way.
fun Emitter.ilInertOperand(il: *IlBody, frame: *IlFrame, addressed: *Dictionary<Int, Bool>, operand: Int): Bool {
    if (operand < 0) {
        return true
    }
    if (operand >= il.vars.size() || this.ilFolded(il, frame, operand) || addressed.has(operand)) {
        return false
    }
    return ilIsScalarOrHandle(*ilVarType(il, operand))
}

// Whether a slot whose expression carries a call (defined at `def`) keeps the form's order
// where it is read. C++17 sequences a `return`'s and a branch's one operand, a unary
// operator's operand, a store's right-hand side before its left (`x = f()`). Everywhere else
// - an operand of a binary operator, a call's argument beside its receiver or another
// argument - it leaves the order to the C++ compiler, and there the form's order stands only
// when everything else the op reads observes nothing (`ilInertOperand`): `i < c.size()` is
// the shape, and `i` a variable no call can write. The read is the first op after the
// definition that reads the slot, a value read (`ilTypedTempFolds` refused the rest).
fun Emitter.ilCallBearingFolds(il: *IlBody, frame: *IlFrame, addressed: *Dictionary<Int, Bool>, slot: Int, def: Int): Bool {
    val use: Int = ilFirstRead(il, slot, def, ilIsHandleType(ilVarType(il, slot)))
    if (use < 0) {
        return false
    }
    val op: *IlOp = *il.ops[use]
    when (op.kind) {
        IlOpKind.Return, IlOpKind.IfTrue, IlOpKind.IfFalse, IlOpKind.SetVar, IlOpKind.UnaryOp,
        IlOpKind.SetField, IlOpKind.Store, IlOpKind.SetIndex -> {
            return true
        }
    }
    if (op.kind != IlOpKind.BinaryOp && op.kind != IlOpKind.Call && op.kind != IlOpKind.CallVoid) {
        return false // a packed element, a concatenation's part: spelled again, not once
    }
    var j: Int = 0
    while (j < op.operands.size()) {
        val kind: IlOperandKind = ilOperandKind(op, j)
        if ((j > 0 || !ilWritesDestination(op.kind))
            && (kind == IlOperandKind.Var || kind == IlOperandKind.Value)
            && op.operands[j] != slot && !ilOperandIsOut(il, op, j)
            && !this.ilInertOperand(il, frame, addressed, op.operands[j])
        ) {
            return false
        }
        j++
    }
    return true
}

// After the counts, three questions. First, with the ops alone: is the temporary a pure
// definition nothing comes between (`ilTypedTempFolds`)? Every slot a writing op defines
// is asked once. Asked in definition order, so that an address folded here (`addresses`) is
// known to the field's address defined over it after.
fun Emitter.ilDecideTypedFolds(il: *IlBody, frame: *IlFrame): Unit {
    val addressed: Dictionary<Int, Bool> = ilAddressedSlots(il)
    var addresses: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
    var i: Int = 0
    while (i < il.ops.size()) {
        val op: IlOp = *il.ops[i]
        if (ilWritesDestination(op.kind)) {
            val slot: Int = ilOperandAt(op.operands, 0)
            if (slot >= 0 && slot < il.vars.size() && !frame.typedFold.has(slot)) {
                val folds: Bool = this.ilTypedTempFolds(il, frame, slot, i, *addressed, *addresses)
                frame.typedFold.insert(slot, folds)
                if (folds && this.ilInvariantAddress(il, frame, *addressed, *addresses, *il.ops[i])) {
                    addresses.insert(slot, true)
                }
            }
        }
        i++
    }
    // And a half, with the first answers in: a slot whose expression carries a call - its
    // definition is one, or it reads a slot that carries one - folds only where C++ keeps the
    // call's order against everything else the reading op takes (`ilCallBearingFolds`). Asked
    // here and not in the first pass because what a slot reads was decided there; a slot kept
    // named carries nothing, so what reads it carries a call only from elsewhere. Read in
    // definition order: a link reads only links defined before it.
    var callOf: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
    i = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (ilWritesDestination(op.kind)) {
            val slot: Int = ilOperandAt(op.operands, 0)
            if (slot >= 0 && slot < il.vars.size() && this.ilFolded(il, frame, slot)) {
                var reads: List<Int> = List<Int>()
                ilVerifyReads(il, op, *reads)
                var bearing: Bool = op.kind == IlOpKind.Call && !ilScalarConversionOp(il, op)
                for (read in reads) {
                    val carried: *Bool = callOf.getPtr(read)
                    if (carried != null && *carried) {
                        bearing = true
                    }
                }
                if (bearing && !this.ilCallBearingFolds(il, frame, *addressed, slot, i)) {
                    val readAt: Int = ilFirstRead(il, slot, i, ilIsHandleType(ilVarType(il, slot)))
                    if (readAt < 0) {
                        ilNoteFoldRefusal("a call in its expression, never read after it")
                    } else {
                        ilNoteFoldRefusal("a call in its expression, read by a "
                            + ilOpKindText((*il.ops[readAt]).kind) + " beside a value that observes")
                    }
                    frame.typedFold.insert(slot, false)
                    bearing = false
                }
                callOf.insert(slot, bearing)
            }
        }
        i++
    }
    // Second, how deep: a run of inlined temporaries is spelled as one nested expression,
    // rebuilt by recursion one level per link, to `ilFoldDepth`. A link's depth is one more
    // than the deepest link it reads inlined, so read in definition order - a link reads
    // only links defined before it - a link that would stand at the bound stays a named
    // slot, typed or not (`deepNamed`), and the links that read it start again from depth
    // one. It stands before the third question, which builds a link's expression over the
    // links it reads: that is asked of what will be spelled.
    var depthOf: Dictionary<Int, Int> = Dictionary<Int, Int>()
    i = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (ilWritesDestination(op.kind)) {
            val slot: Int = ilOperandAt(op.operands, 0)
            if (slot >= 0 && slot < il.vars.size() && this.ilFolded(il, frame, slot)) {
                var reads: List<Int> = List<Int>()
                ilVerifyReads(il, op, *reads)
                var deepest: Int = 0
                for (read in reads) {
                    val at: *Int = depthOf.getPtr(read)
                    if (at != null && *at > deepest) {
                        deepest = *at
                    }
                }
                if (deepest >= ilFoldDepth) {
                    ilNoteFoldRefusal("deeper than the fold's bound")
                    frame.deepNamed.insert(slot, true)
                } else {
                    depthOf.insert(slot, deepest + 1)
                }
            }
        }
        i++
    }
    // Third, with the expression built: does it have the slot's type (`ilFoldTypeAgrees`)?
    // Asked after the first pass, because a built expression embeds the other temporaries
    // the first pass decided.
    for (key in frame.typedFold.keys()) {
        val slot: Int = key
        if (xmlIsEmpty(ilVarType(il, slot))
            || (il.vars[slot].kind != IlVarKind.Temp && il.vars[slot].kind != IlVarKind.Expression)
            || this.ilIntAt(frame.defineCount, slot, 0) != 1
            || this.ilIntAt(frame.useCount, slot, 0) != 1
        ) {
            continue
        }
        ilTypedSingleUse++
        val decided: *Bool = frame.typedFold.getPtr(slot)
        if (decided == null || !(*decided)) {
            continue
        }
        if (this.ilFoldTypeAgrees(il, frame, slot, this.ilIntAt(frame.defOp, slot, -1))) {
            ilTypedFolded++
        } else {
            ilNoteFoldRefusal("the built expression is not of the slot's type")
            frame.typedFold.insert(slot, false)
        }
    }
}

// The second question: the expression a slot's definition spells must *be* the slot.
// A slot is declared with a type, and everything downstream of it - the spellings that
// decide `.` or `->` and `.get()` or `*`, the conversions the definition applied, the C++
// overload set a call resolves against - read that type. Inlined, the expression is spelled
// where nothing knows it, so it is inlined only where it already has it:
//
// - a `SetVar` from a **literal** never folds. A literal has a type of its own - a pool
//   entry is a view, an integer literal is 32-bit - and a call would resolve against that
//   one: `f(t)` with `t: Int64` and `f(5)` are different overloads.
// - where the type the printer reads off the definition (`ilValType`) is one, it must be
//   the slot's: the temp declared `*Base` over a derived value keeps the `reinterpret_cast`
//   its definition applied. Where it is none, the slot's type travels with the value instead
//   (`IlVal.typed`).
fun Emitter.ilFoldTypeAgrees(il: *IlBody, frame: *IlFrame, slot: Int, def: Int): Bool {
    if (def < 0 || def >= il.ops.size()) {
        return false
    }
    val defOp: *IlOp = *il.ops[def]
    if (defOp.kind == IlOpKind.SetVar && ilOperandAt(defOp.operands, 1) < 0) {
        return false
    }
    if (defOp.kind == IlOpKind.SetVar_Null || defOp.kind == IlOpKind.GetStatic) {
        return true // the two that always folded
    }
    // The expression the definition spells, without the slot's own type: its natural type
    // is the printer's answer for the value (`ilValType`).
    val built: IlVal = this.ilOpVal(il, frame, def, 0)
    if (built.kind == IlValKind.Empty) {
        return false
    }
    val natural: AstXmlNode = this.ilValType(il, frame, built)
    val want: AstXmlNode = ilVarType(il, slot)
    if (xmlIsEmpty(natural) || xmlIsEmpty(want)) {
        return true // nothing to compare: the slot's type travels with the value
    }
    val naturalAt: *AstXmlNode = *natural
    val wantAt: *AstXmlNode = *want
    return ilTypeText(this.resolveAlias(naturalAt)) == ilTypeText(this.resolveAlias(wantAt))
}

// Whether a value is inlined at its use. An untyped temp with exactly one definition and
// one use (`auto x;` is not a declaration, so it cannot be declared) always is. A typed
// one is when `ilTypedTempFolds` said so: the two that always were - a null the position
// typed (`RawPtr != RawPtr`, `Ui(null, ...)`) and a static name (`sort(names,
// compareLessThan)`, a function reference the call spells; an enum constant the
// construction spells; impl_specs/typed-il.md: the type is for the passes, the use
// already knows the C++) - and, since impl_specs/linear-form-plan.md step 5, any
// compiler-made temporary of a scalar or a handle type whose pure definition nothing comes
// between (`_sm_base1 = &xs; f(_sm_base1)` is `f(&xs)`). A record's copy stays declared.
fun Emitter.ilFolded(il: *IlBody, frame: *IlFrame, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val kind: IlVarKind = il.vars[slot].kind
    if (kind == IlVarKind.Expression) {
        // The lowering's own expression slot (`_sm_expr9 = Int64(x)`) folds only on the
        // answer taken for it (`ilTypedTempFolds` asks it of every kind but `Local`), never
        // as an untyped temporary must: its declaration is written either way.
        val decided: *Bool = frame.typedFold.getPtr(slot)
        return !frame.deepNamed.has(slot) && decided != null && *decided
    }
    if (kind != IlVarKind.Temp) {
        return false
    }
    if (frame.deepNamed.has(slot)) {
        return false // a link kept a named slot for the depth (`ilDecideTypedFolds`)
    }
    val slotType: AstXmlNode = ilVarType(il, slot)
    if (!xmlIsEmpty(slotType)) {
        // A typed slot's answer was taken once, with every op seen (`ilTypedTempFolds`).
        val decided: *Bool = frame.typedFold.getPtr(slot)
        if (decided == null) {
            return false
        }
        return *decided
    }
    if (this.ilIntAt(frame.defineCount, slot, 0) != 1) {
        return false
    }
    if (this.ilIntAt(frame.useCount, slot, 0) != 1) {
        return false
    }
    // A closure is an aggregate, not an expression: it keeps its slot.
    return !this.ilSlotHoldsClosure(il, frame, slot)
}

// Whether a slot is declared with the frame at the top of the body (a typed slot).
fun Emitter.ilDeclaredAtTop(il: *IlBody, slot: Int): Bool {
    if (slot < 0 || slot >= il.vars.size()) {
        return false
    }
    val slotType: AstXmlNode = ilVarType(il, slot)
    return !xmlIsEmpty(slotType)
}

// Whether an instruction builds a closure class instance: an *aggregate*, not an
// expression, so it cannot stand inside another expression and its slot never folds.
fun Emitter.ilConstructsClosure(op: *IlOp, il: *IlBody): Bool {
    if (op.kind != IlOpKind.CallCtor) {
        return false
    }
    val typeAt: Int = this.ilOpOperand(op.operands, 1)
    if (typeAt < 0 || typeAt >= il.types.size()) {
        return false
    }
    return this.closureTypes.has(il.types[typeAt])
}

fun Emitter.ilSlotHoldsClosure(il: *IlBody, frame: *IlFrame, slot: Int): Bool {
    val def: Int = this.ilIntAt(frame.defOp, slot, -1)
    if (def < 0 || def >= il.ops.size()) {
        return false
    }
    return this.ilConstructsClosure(il.ops[def], il)
}

// The C++ of a slot's declared type. A closure class is spelled by its own name (with a
// generic owner's arguments): it is emitted into the `closures` section, so no type
// dictionary knows it.
fun Emitter.ilDeclTypeText(il: *IlBody, slot: Int): Str {
    val slotType: AstXmlNode = ilVarType(il, slot)
    if (xmlIsEmpty(slotType)) {
        return ""
    }
    val closureText: Opt<Str> = this.ilClosureTypeOfNodeOpt(slotType)
    if (closureText.hasValue()) {
        return closureText.value()
    }
    return this.type(slotType)
}

// The closure class a type node names, when it names one of the unit's classes.
fun Emitter.ilClosureTypeOfNodeOpt(typeNode: AstXmlNode): Opt<Str> {
    if (xmlKind(typeNode) != AstNodeCategory.TypeNamed) {
        return ()
    }
    val name: Str = xmlAttr(typeNode, AstNodeAttributeKind.Name)
    val found: *Str = this.closureTypes.getPtr(name)
    if (found == null) {
        return ()
    }
    return ( * found)
}

// The closure class a local name holds, when it holds one: its call goes to the class's
// free `_invoke` rather than to C++'s `operator()`. A function-typed value (`Func<...>`) is
// not one, so a call through it is left as it stands.
fun Emitter.ilClosureNameOf(name: *Str): Str {
    val typeNode: *AstXmlNode = this.localTypes.getPtr(name)
    if (typeNode == null || xmlKind(*typeNode) != AstNodeCategory.TypeNamed) {
        return ""
    }
    val typeName: Str = xmlAttr(*typeNode, AstNodeAttributeKind.Name)
    if (!this.closureTypes.has(typeName)) {
        return ""
    }
    return typeName
}

// One declarator of a line that has already written its type: `* b`, or `b`.
fun ilDeclarator(ptr: *Str, name: *Str): Str {
    if (ptr == "") {
        return name
    }
    return ptr + " " + name
}

// One type's declaration lines, wrapped at `kIlDeclWidth` columns. A wrapped line is a
// *continuation* with no type of its own; the caller indents it one level. A trailing
// `*` binds only the name it stands before, so it is written once per name.
val kIlDeclWidth: Int = 100

fun ilDeclLines(typeText: Str, names: *List<Str>): List<Str> {
    var base: Str = typeText
    var ptr: Str = ""
    while (base.size() > 0 && base[base.size() - 1] == '*') {
        ptr = ptr + "*"
        base = base.substr(0, base.size() - 1)
    }
    var out: List<Str> = List<Str>()
    var line = Str()
    var open: Bool = false
    for (name in names) {
        val piece: Str = ilDeclarator(ptr, name)
        if (!open) {
            line.appendStrPtr(base)
            line.appendStrPtr(ptr)
            line.append(' ')
            line.appendStrPtr(name)
            open = true
        } else if (line.size() + 2 + piece.size() > kIlDeclWidth) {
            line.append(',')
            out.append(line)
            line = Str()
            line.appendStrPtr(piece)
        } else {
            line.appendStr(", ")
            line.appendStrPtr(piece)
        }
    }
    line.append(';')
    out.append(line)
    return out
}

// The frame's storage grouped by type: the lines to print at each declaration's position,
// the first of a type printing all its names. Safe because a declaration *is* storage and
// a group per type keeps the across-type order; a declaration a jump can cross ends the
// run and gets a block (`ilEmitOps`'s `blockEnd`).
fun Emitter.ilDeclGroups(
    il: *IlBody, frame: *IlFrame, blockEnd: *Dictionary<Int, IlCrossing>
): Dictionary<Int, List<Str>> {
    var lines: Dictionary<Int, List<Str>> = Dictionary<Int, List<Str>>()
    var i: Int = 0
    while (i < il.ops.size()) {
        if (il.ops[i].kind != IlOpKind.Declare || blockEnd.has(i)) {
            i++
            continue
        }
        var types: List<Str> = List<Str>()
        var groups: List<List<Str>> = List<List<Str>>()
        // The declare positions that print: a folded declaration (a typed null placeholder
        // hoisted among the run, an inline untyped one) emits nothing where it stands, so
        // it joins no group and breaks none - the group's lines land on the declarations
        // that are storage.
        var printed: List<Int> = List<Int>()
        var at: Int = i
        while (at < il.ops.size() && il.ops[at].kind == IlOpKind.Declare && !blockEnd.has(at)) {
            val slot: Int = this.ilOpOperand(il.ops[at].operands, 0)
            if (slot < 0 || slot >= il.vars.size()) {
                break
            }
            if (this.ilFolded(il, frame, slot)) {
                at++
                continue
            }
            if (!this.ilDeclaredAtTop(il, slot)) {
                break
            }
            val typeText: Str = this.ilDeclTypeText(il, slot)
            if (typeText == "") {
                break
            }
            var index: Int = -1
            var t: Int = 0
            while (t < types.size()) {
                if (types[t] == typeText) {
                    index = t
                }
                t++
            }
            if (index < 0) {
                types.append(typeText)
                groups.append(List<Str>())
                index = types.size() - 1
            }
            groups[index].append(il.vars[slot].name)
            printed.append(at)
            at++
        }
        if (printed.size() < 2) {
            // One declaration: nothing to group.
            i++
            continue
        }
        var t: Int = 0
        while (t < types.size()) {
            lines.insert(printed[t], ilDeclLines(types[t], *groups[t]))
            t++
        }
        var p: Int = types.size()
        while (p < printed.size()) {
            lines.insert(printed[p], List<Str>())
            p++
        }
        i = at
    }
    return lines
}

fun Emitter.ilLastDot(text: *Str): Int {
    var dot: Int = -1
    var i: Int = 0
    while (i < text.size()) {
        if (text[i] == '.') {
            dot = i
        }
        i++
    }
    return dot
}

// The type node behind a slot's type index, when the extractor recorded one (`IlBody.typeNodes`).
fun Emitter.ilSlotTypeNode(il: *IlBody, slot: Int): AstXmlNode {
    if (slot < 0 || slot >= il.vars.size()) {
        return xmlEmptyNode()
    }
    val typeIndex: Int = il.vars[slot].typeIndex
    if (typeIndex < 0 || typeIndex >= il.typeNodes.size()) {
        return xmlEmptyNode()
    }
    return il.typeNodes[typeIndex]
}

// Where each of the body's labels sits, or -1 when it has no `Label` instruction. One
// array per body: `ilJumpCrossing` asks per *declaration*.
fun Emitter.ilLabelPositions(il: *IlBody): List<Int> {
    var positions: List<Int> = List<Int>()
    var i: Int = 0
    while (i < il.labels.size()) {
        positions.append(-1)
        i++
    }
    i = 0
    while (i < il.ops.size()) {
        val op: *IlOp = *il.ops[i]
        if (op.kind == IlOpKind.Label && op.operands.size() > 0) {
            val label: Int = op.operands[0]
            if (label >= 0 && label < positions.size()) {
                positions[label] = i
            }
        }
        i++
    }
    return positions
}

// The scope a crossed declaration needs: the earliest label a jump lands on and the
// last jump that crosses ([stmt.dcl]/3, MSVC C2362).
fun Emitter.ilJumpCrossing(il: *IlBody, labelPos: *List<Int>, position: Int): IlCrossing {
    var crossing: IlCrossing = IlCrossing(-1, -1)
    var i: Int = 0
    while (i < position) {
        val op: *IlOp = *il.ops[i]
        var labelAt: Int = -1
        if (op.kind == IlOpKind.Goto) {
            labelAt = 0
        } else if (op.kind == IlOpKind.IfTrue || op.kind == IlOpKind.IfFalse) {
            labelAt = 1
        }
        if (labelAt >= 0) {
            val target: Int = this.ilOpOperand(op.operands, labelAt)
            if (target >= 0 && target < labelPos.size()) {
                val at: Int = labelPos[target]
                if (at >= position) {
                    if (crossing.end < 0 || at < crossing.end) {
                        crossing.end = at
                    }
                    crossing.lastJump = i
                }
            }
        }
        i++
    }
    return crossing
}
