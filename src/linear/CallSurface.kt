// CallSurface.kt
//
// What a call is when no declaration answers it (impl_specs/linear-form-plan.md, step 8):
// the one rule, asked once at extraction and carried on the record (`IlMethod.surface`).
// The emitter reads the record and asks nothing of its own: a static initializer used to be
// spelled from syntax, and asked the rule a second time with the emitter's tables.

package linear

import compiler

import sema

// The rule. `receiverIsMachine` and `receiverIsEnum` say what the receiver's type is once
// its pointer is read through. `baseName` is the receiver when that is a type name, which
// `baseIsEnum` and `baseIsUnion` then describe. The arm builders' names are the checker's
// table (`semArmBuilder`), which `expandResOptCtor` rewrites the authored spelling onto;
// this decides the spellings that rewrite never visits.
fun ilCallSurface(
    calleeName: *Str, baseName: *Str, receiverIsMachine: Bool, receiverIsEnum: Bool,
    baseIsEnum: Bool, baseIsUnion: Bool
): IlCallSurface {
    // `x.iterValues()` on a machine *is* `x` - the wrap a `for` puts around what it
    // iterates; `..T` is not spellable, so the identity is the backend's
    // (impl_specs/for.md).
    if (receiverIsMachine && calleeName == "iterValues") {
        return IlCallSurface.MachineIdentity
    }
    // The machine's generated surface (`impl_specs/yield.md`): `advance` is the step,
    // `tryAdvance` the one-method contract, both written beside the machine's class - no
    // declaration answers them. By name, and by nothing else: a member call on a machine
    // that resolved to nothing used to be spelled as this surface whatever its name was, for
    // C++ to refuse (`toList` on a machine that yields by value).
    if (receiverIsMachine && (calleeName == "advance" || calleeName == "tryAdvance")) {
        return IlCallSurface.MachineStep
    }
    // Enum conversions: `x.toInt()` and `Enum.fromInt(v)`.
    if (ilEnumToInt(calleeName, receiverIsEnum)) {
        return IlCallSurface.EnumToInt
    }
    if (baseIsEnum && calleeName == "fromInt") {
        return IlCallSurface.EnumFromInt
    }
    // A static constructor spelling (`Opt<Int>.some(x)`, `Res<Str>.err(m)`) the checker's
    // `return (...)` block hid from `expandResOptCtor`: the prelude's arm builders,
    // exactly as the rewritten call would build it.
    if (baseIsUnion && !semArmBuilder(baseName, calleeName).isEmpty()) {
        return IlCallSurface.ArmBuilder
    }
    return IlCallSurface.Declared
}

// `x.toInt()` on an enum: a cast, with no declaration behind it.
fun ilEnumToInt(calleeName: *Str, receiverIsEnum: Bool): Bool {
    return receiverIsEnum && calleeName == "toInt"
}

// Whether a member call reads its receiver as a *value*. A declared member function takes
// `self` by pointer, so a receiver that is a place - a field, an element, a file-level
// static - is lowered to its address (`receiverOf`). The enum conversion has no `self`: it
// casts the value, and the address of an enum field cast to `Int` is not C++. Asked here,
// before the receiver is produced, from the receiver's own type; `callSurface` answers for
// the record once the slot exists.
fun IlExtractor.receiverIsValue(calleeName: Str, lhs: *AstXmlNode): Bool {
    if (this.fn.facts == null) {
        return false
    }
    val receiverType: AstXmlNode = semPointee(this.exprType(lhs))
    val receiverIsEnum: Bool = xmlKind(receiverType) == AstNodeCategory.TypeNamed
        && this.fn.facts.enumNames.has(xmlAttr(receiverType, AstNodeAttributeKind.Name))
    return ilEnumToInt(calleeName, receiverIsEnum)
}

// The surface of the call being extracted, from the facts the emitter would have spelled it
// by: the receiver slot's type (what `Emitter.inferType` reads first - the `IlSlotType`
// stamp), else the rules' answer for the expression. A machine behind a lowered body's
// `this` is *not* the identity's receiver: the emitter reads that receiver as the machine's
// class, and so does this.
fun IlExtractor.callSurface(
    lhs: *AstXmlNode, recvSlot: Int, calleeName: Str, staticCall: Bool
): IlCallSurface {
    if (this.fn.facts == null) {
        return IlCallSurface.Declared
    }
    var receiverType: AstXmlNode = xmlEmptyNode()
    if (recvSlot >= 0) {
        receiverType = ilVarType(this.out, recvSlot)
    }
    if (xmlIsEmpty(receiverType)) {
        receiverType = this.exprType(lhs)
    }
    val pointeeType: AstXmlNode = semPointee(receiverType)
    val receiverIsMachine: Bool = xmlKind(pointeeType) == AstNodeCategory.TypeYield
    val receiverIsEnum: Bool = xmlKind(pointeeType) == AstNodeCategory.TypeNamed
        && this.fn.facts.enumNames.has(xmlAttr(pointeeType, AstNodeAttributeKind.Name))
    var baseName: Str = ""
    if (xmlKind(lhs) == AstNodeCategory.ExprName || xmlKind(lhs) == AstNodeCategory.ExprGenericName) {
        baseName = xmlAttr(lhs, AstNodeAttributeKind.Name)
    }
    val baseIsEnum: Bool = staticCall && xmlKind(lhs) == AstNodeCategory.ExprName
        && this.fn.facts.enumNames.has(baseName)
    val owner: *AstXmlNode = this.fn.facts.types.getPtr(baseName)
    val baseIsUnion: Bool = staticCall && xmlKind(lhs) == AstNodeCategory.ExprGenericName
        && owner != null && xmlAttr(*owner, AstNodeAttributeKind.IsUnionClass) == "true"
    return ilCallSurface(
        calleeName, baseName, receiverIsMachine, receiverIsEnum, baseIsEnum, baseIsUnion
    )
}
