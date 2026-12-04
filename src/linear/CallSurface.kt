// CallSurface.kt
//
// What a call is when no declaration answers it (impl_specs/linear-form-plan.md, step 8):
// the one rule, asked once at extraction and carried on the record (`IlMethod.surface`) -
// and, for a call spelled from syntax (a file-level static's initializer, which has no
// IL), asked by the emitter with its own tables.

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
    // Enum conversions: `x.toInt()` and `Enum.fromInt(v)`.
    if (receiverIsEnum && calleeName == "toInt") {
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
