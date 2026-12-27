// CgExpr.kt
//
// The type predicates the emitter shares: the pointee of a handle, whether a type is a
// handle or an indexable container, pattern unification, and the oracle query
// (`cgOracleTypeIn`) for the expressions that are still nodes (reachability, static
// initializers). The expressions the IL spells are printed by `IlPrint.kt`. Extension
// methods on `Emitter` (Codegen.kt).

package codegen
import compiler

import sema
import common
import linear
import profiling
import resources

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
// every type question asked over an expression node - reachability, static initializers -
// goes to the single oracle `semTypeOfExpr` (`impl_specs/linear-form-plan.md`, step 7).
var cgSemFacts: *SemFacts = null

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
