// CgExpr.kt
//
// Spelling expressions: the read-through conversion, the type table's lookups,
// extension/overload resolution, member access, and `inferType`. Extension methods on
// `Emitter` (Codegen.kt).

package codegen
import compiler

import sema
import common
import linear
import optimizations
import profiling
import resources


fun Emitter.expr(e: *AstXmlNode, minPrec: Int, expected: *AstXmlNode): Str {
    // The dst-driven half of the conversion table (`impl_specs/linear-il.md`): a `*T`/`&T`
    // spelled where a `T` is expected is read through, so a use need not spell the `*`.
    if (this.cgNeedsReadThrough(e, expected)) {
        val exprText: Str = this.expr(e, 0, xmlEmptyNode())
        return `*(@exprText)`
    }
    // A derived value where its base is expected converts here, the same way: the
    // destination's type is what says the conversion exists (`specs/declarations.md`,
    // "Inheritance").
    val subtypeText: Str = this.cgSubtypeText(e, expected)
    if (subtypeText != "") {
        return subtypeText
    }
    val p: Int = cgPrecedence(e)
    var s: Str = ""
    if (p < minPrec) {
        s = s + "("
    }
    s = s + this.exprInner(e, expected)
    if (p < minPrec) {
        s = s + ")"
    }
    return s
}

// Whether `e` has to be read through to be spelled as `expected` - the same type modulo
// the handle. It must not convert with no type expected, nor a value *into* a handle
// (that `*T` binding is the writer's to spell, `specs/memory-model.md`).
fun Emitter.cgNeedsReadThrough(e: *AstXmlNode, expected: *AstXmlNode): Bool {
    if (xmlIsEmpty(expected) || ilIsHandleType(expected)) {
        return false
    }
    // `copy(v)` is the conversion already spelled, by the extractor or by the writer.
    if (xmlKind(e) == AstNodeCategory.ExprCopy) {
        return false
    }
    val have: AstXmlNode = this.inferType(e)
    if (xmlIsEmpty(have) || !ilIsHandleType(have)) {
        return false
    }
    val pointee: AstXmlNode = semPointeeOf(have)
    if (xmlIsEmpty(pointee)) {
        return false
    }
    return ilTypeText(pointee) == ilTypeText(expected)
}

// The conversion a subtype needs, as C++ text: "" when `e` is not a derived value standing
// where its base is expected. Three forms, and all of them come from the one layout rule
// (specs/declarations.md, "Inheritance"):
//
//   - a *value* `Base` is a copy of the prefix - `Base{ x.f1, x.f2 }`, the base's fields in
//     layout order, read off the derived value (through a `*`/`&` first when the source is
//     one). This is the "temporary" a call or binding materializes.
//   - a `*Base` is the *same address*, reinterpreted: the derived layout starts with the
//     base's, so the view needs no copy. A `*Derived` is that address; a value is its
//     address (`simse_addressOf`).
//   - a `&Base` is a box of a *copy* of the prefix: a box's type is its own, so a derived
//     object cannot be shared under it - the handle is a snapshot (`makeRef<Base>(...)`).
//
// The lookup only runs for a program that declares a base at all (`typeBases`), so a
// program without inheritance pays one size test per converted position.
fun Emitter.cgSubtypeText(e: *AstXmlNode, expected: *AstXmlNode): Str {
    if (this.typeBases.size() == 0 || xmlIsEmpty(expected)) {
        return ""
    }
    val expectedKind: AstNodeCategory = xmlKind(expected)
    var wantPointer: Bool = false
    var wantShared: Bool = false
    var expectedPointee: AstXmlNode = expected
    if (expectedKind == AstNodeCategory.TypePointer) {
        wantPointer = true
        expectedPointee = xmlChild(expected, AstNodeKind.Inner)
    } else if (expectedKind == AstNodeCategory.TypeReference) {
        wantShared = true
        expectedPointee = xmlChild(expected, AstNodeKind.Inner)
    } else if (expectedKind != AstNodeCategory.TypeNamed && expectedKind != AstNodeCategory.TypeGeneric) {
        return ""
    }
    val expectedName: Str = semClassTypeName(*this.types, expectedPointee)
    if (expectedName == "") {
        return ""
    }
    val have: AstXmlNode = this.inferType(e)
    if (xmlIsEmpty(have)) {
        return ""
    }
    // `&x` in a value position: the box holds a copy of `x`, so the prefix is read off the
    // operand itself (no box is built). A `&Base` or `*Base` expectation is not this form:
    // the former is the `ExprRef` branch's (it owns the `makeRef` spelling), the latter has
    // no derived-object address to take.
    var valueSource: *AstXmlNode = e
    var valueType: AstXmlNode = have
    if (xmlKind(e) == AstNodeCategory.ExprRef) {
        if (wantShared || wantPointer) {
            return ""
        }
        val operand: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Operand)
        valueSource = operand
        valueType = this.inferType(operand)
    }
    val haveName: Str = semClassTypeName(*this.types, valueType)
    if (haveName == "" || !semDerivesFromName(*this.types, haveName, expectedName)) {
        return ""
    }
    if (wantPointer) {
        // The address, reinterpreted. A `*e` node prints one (`&x` for a value, `(h).get()`
        // for a handle) - except when its operand is already a raw pointer, where it prints
        // a load and the address is the pointer itself. A pointer source *is* the address,
        // a handle's is the pointer inside it (the table's `&T` -> `*T` row), and a plain
        // value has its taken.
        val inner: Str = this.expr(e, 0, xmlEmptyNode())
        val wantType: Str = this.type(expected)
        if (xmlKind(e) == AstNodeCategory.ExprDeref) {
            val operand: *AstXmlNode = xmlChildPtr(e, AstNodeKind.Operand)
            if (xmlKind(this.inferType(operand)) == AstNodeCategory.TypePointer) {
                return `reinterpret_cast<@wantType>(simse_addressOf(@inner))`
            }
            return `reinterpret_cast<@wantType>(@inner)`
        }
        val haveKind: AstNodeCategory = xmlKind(have)
        if (haveKind == AstNodeCategory.TypePointer) {
            return `reinterpret_cast<@wantType>(@inner)`
        }
        if (haveKind == AstNodeCategory.TypeReference
            || (haveKind == AstNodeCategory.TypeGeneric && xmlAttr(have, AstNodeAttributeKind.Name) == "PList")
        ) {
            return `reinterpret_cast<@wantType>((@inner).get())`
        }
        return `reinterpret_cast<@wantType>(simse_addressOf(@inner))`
    }
    // The value form: one read per field the base declares, off the value source.
    val slice: Str = this.cgSliceText(valueSource, expectedPointee, expectedName)
    if (slice == "") {
        return ""
    }
    if (wantShared) {
        val sliceType: Str = this.type(expectedPointee)
        return `makeRef<@sliceType>(@slice)`
    }
    return slice
}

// The copy of a base's prefix, as the C++ aggregate `Base{ f1, f2, ... }`: one member read
// off `source` per field the base declares, in layout order - the same order the flattened
// struct holds them in. The member goes through the source's own type: `->` for a pointer
// or a handle (both have one), `.` for a value. A `copy` node is the exception: its text is
// a value while its inferred type is still the handle's, so its members are spelled off the
// text. "" when the base is not a declaration here.
fun Emitter.cgSliceText(source: *AstXmlNode, expectedPointee: *AstXmlNode, expectedName: *Str): Str {
    val expectedDecl: *AstXmlNode = this.types.getPtr(*expectedName)
    if (expectedDecl == null) {
        return ""
    }
    val copied: Bool = xmlKind(source) == AstNodeCategory.ExprCopy
    var copiedText: Str = ""
    if (copied) {
        copiedText = this.expr(source, 0, xmlEmptyNode())
    }
    var parts: List<Str> = List<Str>()
    for (*field in semAllFields(*this.types, *expectedDecl)) {
        val fieldName: Str = xmlAttr(field, AstNodeAttributeKind.Name)
        if (copied) {
            parts.append(`(@copiedText).@fieldName`)
        } else {
            val member: AstXmlNode = this.ilMemberNode(source, fieldName)
            parts.append(this.expr(member, 0, xmlEmptyNode()))
        }
    }
    val fieldsText: Str = cgJoin(parts, ", ")
    val sliceType: Str = this.type(expectedPointee)
    return `@sliceType{@fieldsText}`
}

fun Emitter.operandKind(e: *AstXmlNode): NameKind {
    if (xmlKind(e) == AstNodeCategory.ExprName) {
        val name: Str = xmlAttr(e, AstNodeAttributeKind.Name)
        if (name == "this") {
            return this.selfKind
        }
        val kind: *NameKind = this.nameKinds.getPtr(name)
        if (kind != null) {
            return *kind
        }
    }
    return NameKind.Value
}

fun Emitter.namedType(name: *Str): AstXmlNode {
    return this.namedTypeExpr(name)
}

fun Emitter.pointee(typeNode: *AstXmlNode): AstXmlNode {
    var current: AstXmlNode = typeNode
    while (!xmlIsEmpty(current)) {
        val kind: AstNodeCategory = xmlKind(current)
        if ((kind == AstNodeCategory.TypeReference || kind == AstNodeCategory.TypePointer)) {
            val inner: AstXmlNode = xmlChild(current, AstNodeKind.Inner)
            if (xmlIsEmpty(inner)) {
                return current
            }
            current = inner
        } else {
            return current
        }
    }
    return current
}

fun Emitter.isHandleType(typeNode: *AstXmlNode): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    if (kind == AstNodeCategory.TypeReference || kind == AstNodeCategory.TypePointer) {
        return true
    }
    if (kind == AstNodeCategory.TypeGeneric && xmlAttr(typeNode, AstNodeAttributeKind.Name) == "PList") {
        return true
    }
    return false
}

fun Emitter.isIndexableContainer(typeNode: *AstXmlNode): Bool {
    if (xmlIsEmpty(typeNode)) {
        return false
    }
    val kind: AstNodeCategory = xmlKind(typeNode)
    when (kind) {
        AstNodeCategory.TypeNamed -> {
            return xmlAttr(typeNode, AstNodeAttributeKind.Name) == "Str"
        }

        AstNodeCategory.TypeGeneric -> {
            val name: Str = xmlAttr(typeNode, AstNodeAttributeKind.Name)
            return name == "List" || name == "Array" || name == "Dictionary" || name == "SmallVector" || name == "Span"
        }
    }
    return false
}

fun Emitter.unifyType(pattern: *AstXmlNode, actual: *AstXmlNode, typeParams: *List<Str>): Bool {
    var actualPtr: AstXmlNode = actual
    val pk: AstNodeCategory = xmlKind(pattern)
    if (pk != AstNodeCategory.TypeReference && pk != AstNodeCategory.TypePointer) {
        while (true) {
            val ak0: AstNodeCategory = xmlKind(actualPtr)
            if ((ak0 == AstNodeCategory.TypeReference || ak0 == AstNodeCategory.TypePointer)) {
                val inner: AstXmlNode = xmlChild(actualPtr, AstNodeKind.Inner)
                if (xmlIsEmpty(inner)) {
                    break
                }
                actualPtr = inner
            } else {
                break
            }
        }
    }
    val ak: AstNodeCategory = xmlKind(actualPtr)
    when (pk) {
        AstNodeCategory.TypeIntLit -> {
            return ak == AstNodeCategory.TypeIntLit && xmlAttr(
                actualPtr,
                AstNodeAttributeKind.Text
            ) == xmlAttr(pattern, AstNodeAttributeKind.Text)
        }

        AstNodeCategory.TypeNamed -> {
            if (xmlIsTypeParam(xmlAttr(pattern, AstNodeAttributeKind.Name), typeParams)) {
                return true
            }
            if (ak == AstNodeCategory.TypeNamed && xmlAttr(actualPtr, AstNodeAttributeKind.Name) == xmlAttr(
                pattern,
                AstNodeAttributeKind.Name
            )) {
                return true
            }
            // A derived class satisfies a base's pattern: a method declared on the base
            // resolves on a derived receiver, which is how `p3.movedBy(...)` reaches
            // `Point2D`'s method.
            return ak == AstNodeCategory.TypeNamed && semDerivesFromName(
                *this.types,
                xmlAttr(actualPtr, AstNodeAttributeKind.Name),
                xmlAttr(pattern, AstNodeAttributeKind.Name)
            )
        }

        AstNodeCategory.TypeGeneric -> {
            if (xmlIsTypeParam(xmlAttr(pattern, AstNodeAttributeKind.Name), typeParams)) {
                return true
            }
            if (ak != AstNodeCategory.TypeGeneric) {
                return false
            }
            val patternName: Str = xmlAttr(pattern, AstNodeAttributeKind.Name)
            val actualName: Str = xmlAttr(actualPtr, AstNodeAttributeKind.Name)
            if (actualName != patternName
                && !(patternName == "List" && actualName == "PList")
                && !(patternName == "PList" && actualName == "List")
            ) {
                return false
            }
            val patternArgs: List<AstXmlNode> = xmlChildren(pattern, AstNodeKind.TypeArg)
            val actualArgs: List<AstXmlNode> = xmlChildren(actualPtr, AstNodeKind.TypeArg)
            if (patternArgs.size() != actualArgs.size()) {
                return false
            }
            var i: Int = 0
            while (i < patternArgs.size()) {
                if (!this.unifyType(patternArgs[i], actualArgs[i], typeParams)) {
                    return false
                }
                i++
            }
            return true
        }

        AstNodeCategory.TypeReference -> {
            if (ak == AstNodeCategory.TypeReference && !xmlIsEmpty(xmlChildPtr(actualPtr, AstNodeKind.Inner))
                && !xmlIsEmpty(xmlChildPtr(pattern, AstNodeKind.Inner))
            ) {
                return this.unifyType(
                    xmlChildPtr(pattern, AstNodeKind.Inner),
                    xmlChildPtr(actualPtr, AstNodeKind.Inner),
                    typeParams
                )
            }
            return false
        }

        AstNodeCategory.TypePointer -> {
            if (ak == AstNodeCategory.TypePointer && !xmlIsEmpty(xmlChildPtr(actualPtr, AstNodeKind.Inner))
                && !xmlIsEmpty(xmlChildPtr(pattern, AstNodeKind.Inner))
            ) {
                return this.unifyType(
                    xmlChildPtr(pattern, AstNodeKind.Inner),
                    xmlChildPtr(actualPtr, AstNodeKind.Inner),
                    typeParams
                )
            }
            return false
        }
        // `..T` is a state machine and carries its element type like a pointer its
        // pointee, so a pattern `..T` matches `..Int` element-wise (impl_specs/yield.md).
        AstNodeCategory.TypeYield -> {
            if (ak == AstNodeCategory.TypeYield && !xmlIsEmpty(xmlChildPtr(actualPtr, AstNodeKind.Inner))
                && !xmlIsEmpty(xmlChildPtr(pattern, AstNodeKind.Inner))
            ) {
                return this.unifyType(
                    xmlChildPtr(pattern, AstNodeKind.Inner),
                    xmlChildPtr(actualPtr, AstNodeKind.Inner),
                    typeParams
                )
            }
            return false
        }
    }
    return false
}

// The program-wide semantic facts (`Emitter.run` binds them right after `collect`), so
// every type question outside a stamped IL slot goes to the single oracle `semTypeOfExpr`
// (`impl_specs/linear-form-plan.md`, step 7).
var cgSemFacts: *SemFacts = null

// Hit counters for `Emitter.inferType` under `--diagnostics codegen`: separates O(1)
// `IlSlotType` frame reads (`stamped`) from oracle queries (`oracle`).
var cgInferHits: Dictionary<Str, Int> = Dictionary<Str, Int>()

fun cgInferCount(arm: Str): Unit {
    if (!diagOn("codegen")) {
        return
    }
    var key: Str = arm
    if (ilStampTypes == null) {
        key = "noIL:" + arm
    }
    val prev: *Int = cgInferHits.getPtr(key)
    if (prev != null) {
        cgInferHits.insert(key, *prev + 1)
    } else {
        cgInferHits.insert(key, 1)
    }
}

// Queries the single semantic oracle (`SemInfer.infer` via `semTypeOfExpr`) with `names`
// as the active local map.
fun Emitter.cgOracleTypeIn(e: *AstXmlNode, names: *Dictionary<Str, AstXmlNode>): AstXmlNode {
    if (cgSemFacts == null) {
        return xmlEmptyNode()
    }
    var selfDecl: AstXmlNode = xmlEmptyNode()
    if (!xmlIsEmpty(this.machineDecl) && !xmlIsEmpty(this.selfType)
        && xmlAttr(this.machineDecl, AstNodeAttributeKind.Name) == xmlAttr(this.selfType, AstNodeAttributeKind.Name)
    ) {
        selfDecl = this.machineDecl
    }
    var ctx: SemBody = SemBody(
        xmlEmptyNode(), this.activeTypeParams.keys(), this.selfType, selfDecl,
        List<Str>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>()
    )
    return semTypeOfExpr(e, cgSemFacts, *ctx, names)
}

// The emitter's type query (`impl_specs/linear-form-plan.md`, step 7): reads the IL frame
// stamp (`IlSlotType`) first, and delegates everything unstamped (reachability, static
// initializers, raw fold checks, reconstructed targets) to the single oracle `semTypeOfExpr`.
// No expression typing rules live in `src/codegen/`.
fun Emitter.inferType(e: *AstXmlNode): AstXmlNode {
    if (ilStampTypes != null) {
        val stamped: Opt<Int> = xmlAttr(e, AstNodeAttributeKind.IlSlotType).toInt()
        if (stamped.hasValue() && stamped.value() >= 0 && stamped.value() < ilStampTypes.size()) {
            cgInferCount("stamped")
            return (*ilStampTypes)[stamped.value()]
        }
    }
    cgInferCount("oracle")
    return this.cgOracleTypeIn(e, *this.localTypes)
}
