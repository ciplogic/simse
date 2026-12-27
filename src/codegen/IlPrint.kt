// IlPrint.kt
//
// The value printer: what a body's instructions spell, read off the form alone. A value
// being spelled is an `IlVal` - a slot by name, a constant, or a member, an index, a
// dereference, a borrow, an operation or a call over operands - and its text and its type
// are both read from the form: a slot's type is the frame's, a literal's is its text's, an
// operation's is its rule's (`ilValType`), a call's is its record's. No syntax node is built
// on the way and the type oracle is not asked at emission. The fold decisions are the form's
// own (`ilDecideTypedFolds`) and are asked while a value is printed (`ilSlotVal`).
//
// The printer decides as the node printers it replaced decided: a lookup they made by name
// it makes by name (`IlPrintCall.kt`), which is what kept the emission still when it landed.
// What the records carry beyond a name - the declaration a call resolved to, the native it
// spells - is a later decision, made on its own measure.
//
// Extension methods on `Emitter` (Codegen.kt).

package codegen

import compiler

import sema
import common
import linear
import profiling

// ---- a value -------------------------------------------------------------------------------

// What is being spelled, in place of the syntax node the spelling rebuilt for it.
enum class IlValKind {
    Empty,
    // A frame slot spelled by its name (`a`).
    Operand,
    // A constant of the pool (`text`; `b` its kind, an `IlLit`).
    Literal,
    Null,
    // A name that is no slot (`text`): a callee, a file-level static, the receiver spelled
    // `this`.
    Name,
    // A type name with its arguments (`text`, `typed` the type node): a construction's callee,
    // the type a static call is reached through.
    Generic,
    // `base.field` (`kids[0]` the base, `text` the field): a `GetField`, a store's target.
    Member,
    // `base[index]` (`kids[0]`, `kids[1]`; `record` the operator's): a `GetIndex`, the place
    // an `IndexAddr` takes, a store's target. `a` is the destination slot whose type the
    // extraction typed it with, -1 a store's.
    Index,
    // `*x` (`kids[0]`): a `Deref`, and an `Addr` - the address of a value is spelled as
    // the dereference of it.
    Deref,
    // `copy(x)` (`kids[0]`).
    Copy,
    // The address of a place, `&x` (`kids[0]`): a `FieldAddr`, an `IndexAddr`, a
    // `GetStaticAddr`, an argument an operator takes by pointer.
    Borrow,
    // `&x` as a box (`kids[0]`): a `Box`, and an argument the callee fills, handed as the
    // place itself.
    Ref,
    // `lhs op rhs` (`kids[0]`, `kids[1]`; `text` the operator, `record` the operator's). `a`
    // is the destination slot, -1 the compound fold's.
    Binary,
    // `op x` (`kids[0]`, `text`).
    Unary,
    // A call (`a` the op, `b` its method record; a construction carries none, `b` -1).
    // `kids[0]` is the callee - a `Name`, or
    // a `Member` over the receiver or over the type a static call is reached through -
    // and `kids[1..]` the arguments, the closure's instance first for a call through one.
    // `typeArgs` are the template arguments a call on a machine receiver spells.
    Call,
    // A construction (`a` the `CallCtor` op): `kids[0]` the callee - a `Generic`, or a `Name`
    // for a type without arguments - and `kids[1..]` the arguments.
    Ctor
}

// What a constant's text spells (a `Literal`'s `b`).
enum class IlLit {
    Int,
    Float,
    Char,
    Str,
    Bool
}

data class IlVal(
    var kind: IlValKind,
    var a: Int,
    var b: Int,
    var text: Str,
    var record: Int,
    // The position a report inside the value is placed at: the definition's for a slot
    // inlined at its read, the statement's for what a statement spells, zero for none.
    var line: Int,
    var col: Int,
    // The type the value is declared to have where that is not its own: an inlined slot's
    // (the expression stands for the slot), the pointee of the place an address was taken of.
    var typed: AstXmlNode,
    var typeArgs: List<AstXmlNode>,
    var kids: Array<IlVal>
)

// The value that is none: an operand out of range, an operation with no expression form.
fun ilValNone(): IlVal {
    return IlVal(
        IlValKind.Empty, -1, 0, "", -2, 0, 0, xmlEmptyNode(), List<AstXmlNode>(), Array<IlVal>()
    )
}

// A leaf value, built where the spelling stands.
fun Emitter.ilValLeaf(kind: IlValKind, text: Str, lit: Int): IlVal {
    return IlVal(
        kind, -1, lit, text, -2, this.ilAtLine, this.ilAtCol, xmlEmptyNode(), List<AstXmlNode>(),
        Array<IlVal>()
    )
}

// A value over one other, built where the spelling stands.
fun Emitter.ilValOver(kind: IlValKind, inner: IlVal, text: Str, record: Int): IlVal {
    var kids: List<IlVal> = List<IlVal>()
    kids.append(inner)
    return IlVal(
        kind, -1, 0, text, record, this.ilAtLine, this.ilAtCol, xmlEmptyNode(), List<AstXmlNode>(),
        kids.toArray()
    )
}

// A value over two others (a binary operation, an index).
fun Emitter.ilValPair(kind: IlValKind, lhs: IlVal, rhs: IlVal, text: Str, record: Int): IlVal {
    var kids: List<IlVal> = List<IlVal>()
    kids.append(lhs)
    kids.append(rhs)
    return IlVal(
        kind, -1, 0, text, record, this.ilAtLine, this.ilAtCol, xmlEmptyNode(), List<AstXmlNode>(),
        kids.toArray()
    )
}

// Whether a value is a plain name: a slot by name, a callee, a static.
fun ilValIsName(v: IlVal): Bool {
    return v.kind == IlValKind.Name || v.kind == IlValKind.Operand
}

// That name.
fun ilValName(v: IlVal): Str {
    return v.text
}

// Whether a value is a string literal.
fun ilValIsStrLit(v: IlVal): Bool {
    return v.kind == IlValKind.Literal && v.b == IlLit.Str.toInt()
}

// The precedence a value is wrapped by: a binary operation by its operator,
// a unary one, a dereference and a copy at the unary position, a call, an index, a member and
// a box at the postfix one, everything else above them.
fun ilValPrecedence(v: IlVal): Int {
    when (v.kind) {
        IlValKind.Binary -> {
            val rank: Int = opPrecedenceRank(v.text)
            if (rank < 0) {
                return 1
            }
            return rank
        }
        IlValKind.Unary, IlValKind.Deref, IlValKind.Copy, IlValKind.Borrow -> {
            return 11
        }
        IlValKind.Ref, IlValKind.Call, IlValKind.Index, IlValKind.Member, IlValKind.Ctor -> {
            return 12
        }
    }
    return 13
}

// A report inside a value: positioned where the value was built, or - with no position - at
// the declaration being emitted (`fail`).
fun Emitter.ilFailAt(v: IlVal, message: Str): Unit {
    if (v.line <= 0) {
        this.fail(xmlEmptyNode(), message)
        return
    }
    var attrs: List<AstNodeAttribute> = List<AstNodeAttribute>()
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Line, v.line.toString()))
    attrs.append(AstNodeAttribute(AstNodeAttributeKind.Column, v.col.toString()))
    var at: AstXmlNode = AstXmlNode(AstNodeKind.Expr, AstNodeCategory.None, attrs, Array<AstXmlNode>())
    this.fail(at, message)
}

// ---- the type of a value -------------------------------------------------------------------

// The class the type rules read a lowering-built class's members through, where a machine's
// method spells one: the self-declaration, when it is the receiver's own class.
fun Emitter.ilSelfDecl(): AstXmlNode {
    if (!xmlIsEmpty(this.machineDecl) && !xmlIsEmpty(this.selfType)
        && xmlAttr(this.machineDecl, AstNodeAttributeKind.Name) == xmlAttr(this.selfType, AstNodeAttributeKind.Name)
    ) {
        return this.machineDecl
    }
    return xmlEmptyNode()
}

// The type of a name that is no slot, as the rules gave it: the receiver's for `this`, a
// local's (the frame seeds `localTypes` by name), a file-level static's, an enum's.
fun Emitter.ilNameType(name: Str): AstXmlNode {
    if (name == "this") {
        return semReRole(this.selfType, AstNodeKind.Type)
    }
    val local: *AstXmlNode = this.localTypes.getPtr(name)
    if (local != null) {
        return *local
    }
    val entry: *CgStatic = this.staticsByName.getPtr(name)
    if (entry != null) {
        return xmlChild(entry.decl, AstNodeKind.Type)
    }
    if (this.enumNames.has(name)) {
        return semNamedType(name)
    }
    return xmlEmptyNode()
}

// The type of a value. The declared type travels with the value where it has one (`typed`);
// a literal's is its text's; a name's is `ilNameType`'s; an operation's is its rule's - the
// pointee of a dereference, the element of an index, a member's type, the wider operand of an
// arithmetic, a call's record.
fun Emitter.ilValType(il: *IlBody, frame: *IlFrame, v: IlVal): AstXmlNode {
    if (v.kind == IlValKind.Empty) {
        return xmlEmptyNode()
    }
    if (!xmlIsEmpty(v.typed)) {
        return v.typed
    }
    when (v.kind) {
        IlValKind.Operand -> {
            return this.ilNameType(il.vars[v.a].name)
        }
        IlValKind.Literal -> {
            when (v.b) {
                IlLit.Int.toInt() -> {
                    if (semIsInt64Literal(v.text)) {
                        return semNamedType("Int64")
                    }
                    return semNamedType("Int")
                }
                IlLit.Float.toInt() -> {
                    return semNamedType("Float64")
                }
                IlLit.Char.toInt() -> {
                    return semNamedType("Char")
                }
                IlLit.Str.toInt() -> {
                    return semNamedType("Str")
                }
            }
            return semNamedType("Bool")
        }
        IlValKind.Name -> {
            return this.ilNameType(v.text)
        }
        IlValKind.Generic -> {
            if (!this.types.has(v.text) && !semIsRtlTypeName(v.text)) {
                return xmlEmptyNode()
            }
            return semGenericType(v.text, xmlChildren(v.typed, AstNodeKind.TypeArg))
        }
        IlValKind.Member -> {
            val base: IlVal = v.kids[0]
            // An enum member expression has the enum's type.
            if (ilValIsName(base) && this.enumNames.has(ilValName(base))) {
                return semNamedType(ilValName(base))
            }
            if (cgSemFacts == null) {
                return xmlEmptyNode()
            }
            var selfDecl: AstXmlNode = this.ilSelfDecl()
            return semMemberType(
                cgSemFacts, *selfDecl, this.ilValType(il, frame, base), v.text
            )
        }
        IlValKind.Index -> {
            // Asked at the extraction, the destination was typed by the index's own meaning
            // - a declared `operator get`'s return, else the element - so its type is the
            // answer.
            if (v.record >= -1 && v.a >= 0) {
                return ilVarType(il, v.a)
            }
            if (cgSemFacts == null) {
                return xmlEmptyNode()
            }
            // Not asked - a store's target, an operation from before the record existed:
            // the oracle's order over the receiver's type, a declared `get` first.
            val lhsType: AstXmlNode = this.ilValType(il, frame, v.kids[0])
            val operatorType: AstXmlNode = semOperatorGetReturn(
                cgSemFacts, this.resolveAlias(semPointee(lhsType)), this.ilValType(il, frame, v.kids[1])
            )
            if (!xmlIsEmpty(operatorType)) {
                return operatorType
            }
            return semIndexElementType(*cgSemFacts.types, this.resolveAlias(lhsType))
        }
        IlValKind.Deref, IlValKind.Borrow -> {
            return semDerefType(this.ilValType(il, frame, v.kids[0]))
        }
        IlValKind.Copy -> {
            val value: AstXmlNode = semPointee(this.ilValType(il, frame, v.kids[0]))
            if (xmlIsEmpty(value)) {
                return xmlEmptyNode()
            }
            return semReRole(value, AstNodeKind.Type)
        }
        IlValKind.Ref -> {
            return semHandleType(
                AstNodeCategory.TypeReference, this.ilValType(il, frame, v.kids[0])
            )
        }
        IlValKind.Unary -> {
            return this.ilValType(il, frame, v.kids[0])
        }
        IlValKind.Binary -> {
            return this.ilBinaryType(il, frame, v)
        }
        IlValKind.Call -> {
            return ilTypeNode(il, il.methods[v.b].valueType)
        }
        IlValKind.Ctor -> {
            val callee: IlVal = v.kids[0]
            if (callee.kind == IlValKind.Generic) {
                return semGenericType(callee.text, xmlChildren(callee.typed, AstNodeKind.TypeArg))
            }
            return semNamedType(callee.text)
        }
    }
    return xmlEmptyNode()
}

// The type of an arithmetic: a comparison is a `Bool`; a declared operator's answer is the
// one the extraction typed the destination with; otherwise the wider numeric operand, where
// the right one is wider, and the left operand's value.
fun Emitter.ilBinaryType(il: *IlBody, frame: *IlFrame, v: IlVal): AstXmlNode {
    if (v.text == "==" || v.text == "!=" || v.text == "<" || v.text == ">"
        || v.text == "<=" || v.text == ">=" || v.text == "&&" || v.text == "||"
    ) {
        return semNamedType("Bool")
    }
    val lhsType: AstXmlNode = this.ilValType(il, frame, v.kids[0])
    val rhsType: AstXmlNode = this.ilValType(il, frame, v.kids[1])
    if (semBinaryOperatorName(v.text) != "" && v.record >= 0 && v.a >= 0) {
        val declared: AstXmlNode = ilVarType(il, v.a)
        if (!xmlIsEmpty(declared)) {
            return declared
        }
    }
    val wider: AstXmlNode = semWiderNumeric(lhsType, rhsType)
    if (!xmlIsEmpty(wider)) {
        return wider
    }
    return semPointee(lhsType)
}

// ---- the value of an operand, of an operation -----------------------------------------------

// A constant of the pool, by what its text spells.
fun Emitter.ilLiteralVal(text: Str): IlVal {
    var lit: Int = IlLit.Int.toInt()
    if (text.isEmpty() || text[0] == '\"') {
        lit = IlLit.Str.toInt()
    } else if (text[0] == '\'') {
        lit = IlLit.Char.toInt()
    } else if (text == "true" || text == "false") {
        lit = IlLit.Bool.toInt()
    } else {
        var dot: Bool = false
        var i: Int = 0
        while (i < text.size()) {
            if (text[i] == '.') {
                dot = true
            }
            i++
        }
        if (dot) {
            lit = IlLit.Float.toInt()
        }
    }
    return this.ilValLeaf(IlValKind.Literal, text, lit)
}

// The value an operand is: a constant, a slot by name, or - a slot inlined at this read -
// the value its definition computes, built at the definition's own position (the reader's
// restored after, as its statement goes on).
fun Emitter.ilOperandVal(il: *IlBody, frame: *IlFrame, operand: Int, depth: Int): IlVal {
    if (operand < 0) {
        val index: Int = -1 - operand
        if (index >= il.pool.size()) {
            return ilValNone()
        }
        return this.ilLiteralVal(il.pool[index])
    }
    return this.ilSlotVal(il, frame, operand, depth)
}

// The value a slot is spelled as: the receiver is the language's `this`, which the emitter
// spells `(*self)` / `this->`; a slot inlined at this read is the value of the operation that
// wrote it, standing for the slot and so of the slot's declared type.
fun Emitter.ilSlotVal(il: *IlBody, frame: *IlFrame, slot: Int, depth: Int): IlVal {
    if (slot < 0 || slot >= il.vars.size() || depth > ilFoldDepth) {
        return ilValNone()
    }
    val name: Str = il.vars[slot].name
    if (name == "self") {
        val selfType: AstXmlNode = ilVarType(il, slot)
        // A machine receiver (`this` in `fun ..*T.f()`): `(*self)` reads the machine, and a
        // step's `&` then addresses it rather than the slot holding the pointer to it.
        if (xmlIsEmpty(selfType) || this.isHandleType(selfType) || this.machineIter) {
            return this.ilValLeaf(IlValKind.Name, "this", 0)
        }
    }
    val slotType: AstXmlNode = ilVarType(il, slot)
    if (this.ilFolded(il, frame, slot)) {
        // The value stands for the op that wrote the slot, and carries *that* op's position: a
        // report the spelling makes inside it names the expression the op was read from
        // (`println(m.toList())`: the call, not the `println`), never the op that reads it.
        val defAt: Int = this.ilIntAt(frame.defOp, slot, -1)
        val readerLine: Int = this.ilAtLine
        val readerCol: Int = this.ilAtCol
        if (defAt >= 0 && defAt < il.lines.size() && il.lines[defAt] > 0) {
            this.ilAtLine = il.lines[defAt]
            if (defAt < il.cols.size()) {
                this.ilAtCol = il.cols[defAt]
            }
        }
        val built: IlVal = this.ilOpVal(il, frame, defAt, depth + 1)
        this.ilAtLine = readerLine
        this.ilAtCol = readerCol
        built.typed = slotType
        return built
    }
    var named: IlVal = this.ilValLeaf(IlValKind.Operand, name, 0)
    named.a = slot
    named.typed = slotType
    return named
}

// The value an operation computes, as a value: both the right-hand side of the statement
// that writes it and what an inlined slot stands for wherever it is read.
fun Emitter.ilOpVal(il: *IlBody, frame: *IlFrame, opIndex: Int, depth: Int): IlVal {
    if (opIndex < 0 || opIndex >= il.ops.size() || depth > ilFoldDepth) {
        return ilValNone()
    }
    val op: *IlOp = *il.ops[opIndex]
    val kind: IlOpKind = op.kind
    when (kind) {
        IlOpKind.SetVar -> {
            return this.ilOperandVal(il, frame, this.ilOpOperand(op.operands, 1), depth)
        }
        IlOpKind.SetVar_Null -> {
            return IlVal(
                IlValKind.Null, -1, 0, "", -2, 0, 0, xmlEmptyNode(), List<AstXmlNode>(),
                Array<IlVal>()
            )
        }
        IlOpKind.BinaryOp -> {
            val opTextAt: Int = this.ilOpOperand(op.operands, 1)
            if (opTextAt < 0 || opTextAt >= il.pool.size()) {
                return ilValNone()
            }
            val lhs: IlVal = this.ilOperandVal(il, frame, this.ilOpOperand(op.operands, 2), depth)
            val rhs: IlVal = this.ilOperandVal(il, frame, this.ilOpOperand(op.operands, 3), depth)
            // Not asked (an operation from before the operand existed): the lookup decides.
            var recordAt: Int = -2
            if (op.operands.size() > 4) {
                recordAt = this.ilOpOperand(op.operands, 4)
            }
            return this.ilBinaryVal(lhs, il.pool[opTextAt], rhs, recordAt, this.ilDst(op))
        }
        IlOpKind.UnaryOp -> {
            val opTextAt: Int = this.ilOpOperand(op.operands, 1)
            val operand: IlVal = this.ilOperandVal(il, frame, this.ilOpOperand(op.operands, 2), depth)
            if (opTextAt < 0 || opTextAt >= il.pool.size() || operand.kind == IlValKind.Empty) {
                return ilValNone()
            }
            // No position of its own: a report inside it is the operand's.
            return IlVal(
                IlValKind.Unary, -1, 0, il.pool[opTextAt], -2, 0, 0, xmlEmptyNode(),
                List<AstXmlNode>(), ilValKidsOne(operand)
            )
        }
        IlOpKind.GetField, IlOpKind.FieldAddr -> {
            val textIndex: Int = this.ilOpOperand(op.operands, 2)
            if (textIndex < 0 || textIndex >= il.pool.size()) {
                return ilValNone()
            }
            val base: IlVal = this.ilSlotVal(il, frame, this.ilOpOperand(op.operands, 1), depth)
            if (base.kind == IlValKind.Empty) {
                return ilValNone()
            }
            var member: IlVal = this.ilValOver(IlValKind.Member, base, il.pool[textIndex], -2)
            if (kind == IlOpKind.GetField) {
                return member
            }
            // The place an address is taken of is typed as the address's pointee.
            val dstSlot: Int = this.ilDst(op)
            if (dstSlot >= 0) {
                member.typed = semPointee(ilVarType(il, dstSlot))
            }
            return this.ilBorrowVal(member, depth)
        }
        IlOpKind.IndexAddr, IlOpKind.GetIndex -> {
            val base: IlVal = this.ilSlotVal(il, frame, this.ilOpOperand(op.operands, 1), depth)
            val index: IlVal = this.ilOperandVal(il, frame, this.ilOpOperand(op.operands, 2), depth)
            if (base.kind == IlValKind.Empty || index.kind == IlValKind.Empty) {
                return ilValNone()
            }
            // The operation's operator record: asked once at the extraction, read by the
            // spelling. Not asked: the lookup decides.
            var recordAt: Int = -2
            if (op.operands.size() > 3) {
                recordAt = this.ilOpOperand(op.operands, 3)
            }
            val dstSlot: Int = this.ilDst(op)
            var indexed: IlVal = this.ilValPair(IlValKind.Index, base, index, "", recordAt)
            indexed.line = 0
            indexed.col = 0
            indexed.a = dstSlot
            if (kind == IlOpKind.GetIndex) {
                return indexed
            }
            if (dstSlot >= 0) {
                indexed.typed = semPointee(ilVarType(il, dstSlot))
            }
            return this.ilBorrowVal(indexed, depth)
        }
        IlOpKind.Deref, IlOpKind.CopyValue, IlOpKind.Box, IlOpKind.Addr -> {
            val operand: IlVal = this.ilSlotVal(il, frame, this.ilOpOperand(op.operands, 1), depth)
            if (operand.kind == IlValKind.Empty) {
                return ilValNone()
            }
            var category: IlValKind = IlValKind.Deref
            if (kind == IlOpKind.CopyValue) {
                category = IlValKind.Copy
            } else if (kind == IlOpKind.Box) {
                category = IlValKind.Ref
            }
            // An `Addr` is the address the conversion takes: said, where a `Deref` over a value
            // spelled it. The same value, and the operand is a value - the spelling is `&x`.
            return this.ilValOver(category, operand, "", -2)
        }
        IlOpKind.GetStatic -> {
            return this.ilStaticVal(il, op)
        }
        IlOpKind.GetStaticAddr -> {
            // The address of a file-level static: `&name`, never of a copy of it.
            val place: IlVal = this.ilStaticVal(il, op)
            return this.ilBorrowVal(place, depth)
        }
        IlOpKind.Call, IlOpKind.CallVoid, IlOpKind.SpanOf -> {
            return this.ilCallVal(il, frame, opIndex)
        }
        IlOpKind.CallCtor -> {
            val typeIndex: Int = this.ilOpOperand(op.operands, 1)
            val baseType: AstXmlNode = ilTypeNode(il, typeIndex)
            if (xmlIsEmpty(baseType)) {
                return ilValNone()
            }
            // The callee the parser produces for a construction, `Name<T>`: generic whenever
            // the type is.
            var callee: IlVal = this.ilValLeaf(IlValKind.Name, xmlAttr(baseType, AstNodeAttributeKind.Name), 0)
            if (xmlKind(baseType) == AstNodeCategory.TypeGeneric) {
                callee = this.ilValLeaf(IlValKind.Generic, xmlAttr(baseType, AstNodeAttributeKind.Name), 0)
                callee.typed = baseType
            }
            var kids: List<IlVal> = List<IlVal>()
            kids.append(callee)
            var i: Int = 2
            while (i < op.operands.size()) {
                val arg: IlVal = this.ilOperandVal(il, frame, op.operands[i], 0)
                if (arg.kind == IlValKind.Empty) {
                    return ilValNone()
                }
                kids.append(arg)
                i++
            }
            // No position of its own: a report inside it is an argument's. No record either
            // (`b` is -1): a construction is spelled from its callee alone.
            var ctor: IlVal = IlVal(
                IlValKind.Ctor, opIndex, -1, "", -2, 0, 0, xmlEmptyNode(), List<AstXmlNode>(),
                kids.toArray()
            )
            return ctor
        }
    }
    // `Cast`, `CallIndirect`, a lambda body, and anything the extractor marked: not
    // expressible as a value.
    return ilValNone()
}

fun ilValKidsOne(inner: IlVal): Array<IlVal> {
    var kids: List<IlVal> = List<IlVal>()
    kids.append(inner)
    return kids.toArray()
}

// A binary operation as a value. `recordAt` is the operator's method record,
// -1 the built-in spelling, below -1 where the question was not asked (the compound fold).
fun Emitter.ilBinaryVal(
    lhs: IlVal, op: Str, rhs: IlVal, recordAt: Int, dst: Int
): IlVal {
    if (lhs.kind == IlValKind.Empty || rhs.kind == IlValKind.Empty) {
        return ilValNone()
    }
    var binary: IlVal = this.ilValPair(IlValKind.Binary, lhs, rhs, op, recordAt)
    binary.a = dst
    return binary
}

// The *address* of a place, as the emitter spells a borrow: `&name` for a plain name,
// `simse_addressOf(...)` otherwise (`impl_specs/linear-il.md`).
fun Emitter.ilBorrowVal(place: IlVal, depth: Int): IlVal {
    if (place.kind == IlValKind.Empty || depth > ilFoldDepth) {
        return ilValNone()
    }
    return this.ilValOver(IlValKind.Borrow, place, "", -2)
}

// A non-local name in a value position: an enum member (`Color.Red`) or a file-level `var`.
fun Emitter.ilStaticVal(il: *IlBody, op: *IlOp): IlVal {
    val textIndex: Int = this.ilOpOperand(op.operands, 1)
    if (textIndex < 0 || textIndex >= il.pool.size()) {
        return ilValNone()
    }
    val text: Str = il.pool[textIndex]
    val dot: Int = this.ilLastDot(text)
    if (dot <= 0) {
        return this.ilValLeaf(IlValKind.Name, text, 0)
    }
    val base: IlVal = this.ilValLeaf(IlValKind.Name, text.substr(0, dot), 0)
    return this.ilValOver(IlValKind.Member, base, text.substr(dot + 1, text.size() - dot - 1), -2)
}

// ---- the text of a value -------------------------------------------------------------------

// The value as C++: read through where a handle is spelled where its pointee is due,
// converted where a derived value stands where its base is due, and wrapped by precedence.
fun Emitter.ilValText(il: *IlBody, frame: *IlFrame, v: IlVal, minPrec: Int, expected: *AstXmlNode): Str {
    // The dst-driven half of the conversion table (`impl_specs/linear-il.md`): a `*T`/`&T`
    // spelled where a `T` is expected is read through, so a use need not spell the `*`.
    if (this.ilReadsThrough(il, frame, v, expected)) {
        val exprText: Str = this.ilValText(il, frame, v, 0, xmlEmptyNode())
        return `*(@exprText)`
    }
    // A derived value where its base is expected converts here, the same way: the
    // destination's type is what says the conversion exists (`specs/declarations.md`,
    // "Inheritance").
    val subtypeText: Str = this.ilSubtypeText(il, frame, v, expected)
    if (subtypeText != "") {
        return subtypeText
    }
    val p: Int = ilValPrecedence(v)
    var s: Str = ""
    if (p < minPrec) {
        s = s + "("
    }
    s = s + this.ilValInner(il, frame, v, expected)
    if (p < minPrec) {
        s = s + ")"
    }
    return s
}

// Whether a value has to be read through to be spelled as `expected` - the same type modulo
// the handle. It must not convert with no type expected, nor a value
// *into* a handle (that `*T` binding is the writer's to spell, `specs/memory-model.md`).
fun Emitter.ilReadsThrough(il: *IlBody, frame: *IlFrame, v: IlVal, expected: *AstXmlNode): Bool {
    if (xmlIsEmpty(expected) || ilIsHandleType(expected)) {
        return false
    }
    // `copy(v)` is the conversion already spelled, by the extractor or by the writer.
    if (v.kind == IlValKind.Copy) {
        return false
    }
    val have: AstXmlNode = this.ilValType(il, frame, v)
    if (xmlIsEmpty(have) || !ilIsHandleType(have)) {
        return false
    }
    val pointee: AstXmlNode = semPointee(have)
    if (xmlIsEmpty(pointee)) {
        return false
    }
    return ilTypeText(pointee) == ilTypeText(expected)
}

// The conversion a subtype needs, as C++ text: "" when the value is not a
// derived value standing where its base is expected. Three forms, and all of them come from
// the one layout rule (specs/declarations.md, "Inheritance"):
//
//   - a *value* `Base` is a copy of the prefix - `Base{ x.f1, x.f2 }`, the base's fields in
//     layout order, read off the derived value (through a `*`/`&` first when the source is
//     one). This is the "temporary" a call or binding materializes.
//   - a `*Base` is the *same address*, reinterpreted: the derived layout starts with the
//     base's, so the view needs no copy. A `*Derived` is that address; a value is its
//     address (`simse_addressOf`).
//   - a `&Base` is a box of a *copy* of the prefix: a box's type is its own, so a derived
//     object cannot be shared under it - the handle is a snapshot (`makeRef<Base>(...)`).
fun Emitter.ilSubtypeText(il: *IlBody, frame: *IlFrame, v: IlVal, expected: *AstXmlNode): Str {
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
    val have: AstXmlNode = this.ilValType(il, frame, v)
    if (xmlIsEmpty(have)) {
        return ""
    }
    // `&x` in a value position: the box holds a copy of `x`, so the prefix is read off the
    // operand itself (no box is built). A `&Base` or `*Base` expectation is not this form:
    // the former is the `Ref` branch's (it owns the `makeRef` spelling), the latter has
    // no derived-object address to take.
    var valueSource: IlVal = v
    var valueType: AstXmlNode = have
    if (v.kind == IlValKind.Ref) {
        if (wantShared || wantPointer) {
            return ""
        }
        valueSource = v.kids[0]
        valueType = this.ilValType(il, frame, v.kids[0])
    }
    val haveName: Str = semClassTypeName(*this.types, valueType)
    if (haveName == "" || !semDerivesFromName(*this.types, haveName, expectedName)) {
        return ""
    }
    if (wantPointer) {
        // The address, reinterpreted. A `*e` value prints one (`&x` for a value, `(h).get()`
        // for a handle) - except when its operand is already a raw pointer, where it prints
        // a load and the address is the pointer itself. A pointer source *is* the address,
        // a handle's is the pointer inside it (the table's `&T` -> `*T` row), and a plain
        // value has its taken.
        val inner: Str = this.ilValText(il, frame, v, 0, xmlEmptyNode())
        val wantType: Str = this.type(expected)
        if (v.kind == IlValKind.Deref || v.kind == IlValKind.Borrow) {
            val operand: IlVal = v.kids[0]
            if (xmlKind(this.ilValType(il, frame, operand)) == AstNodeCategory.TypePointer) {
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
    val slice: Str = this.ilSliceText(il, frame, valueSource, expectedPointee, expectedName)
    if (slice == "") {
        return ""
    }
    if (wantShared) {
        val sliceType: Str = this.type(expectedPointee)
        return `makeRef<@sliceType>(@slice)`
    }
    return slice
}

// The copy of a base's prefix, as the C++ aggregate `Base{ f1, f2, ... }`: one
// member read off `source` per field the base declares, in layout order. The member goes
// through the source's own type: `->` for a pointer or a handle, `.` for a value. A `copy`
// value is the exception: its text is a value while its type is still the handle's, so its
// members are spelled off the text. "" when the base is not a declaration here.
fun Emitter.ilSliceText(
    il: *IlBody, frame: *IlFrame, source: IlVal, expectedPointee: *AstXmlNode, expectedName: *Str
): Str {
    val expectedDecl: *AstXmlNode = this.types.getPtr(*expectedName)
    if (expectedDecl == null) {
        return ""
    }
    val copied: Bool = source.kind == IlValKind.Copy
    var copiedText: Str = ""
    if (copied) {
        copiedText = this.ilValText(il, frame, source, 0, xmlEmptyNode())
    }
    var parts: List<Str> = List<Str>()
    for (*field in semAllFields(*this.types, *expectedDecl)) {
        val fieldName: Str = xmlAttr(field, AstNodeAttributeKind.Name)
        if (copied) {
            parts.append(`(@copiedText).@fieldName`)
        } else {
            val member: IlVal = this.ilValOver(IlValKind.Member, source, fieldName, -2)
            parts.append(this.ilValText(il, frame, member, 0, xmlEmptyNode()))
        }
    }
    val fieldsText: Str = cgJoin(parts, ", ")
    val sliceType: Str = this.type(expectedPointee)
    return `@sliceType{@fieldsText}`
}

// The value, by what it is.
fun Emitter.ilValInner(il: *IlBody, frame: *IlFrame, v: IlVal, expected: *AstXmlNode): Str {
    when (v.kind) {
        IlValKind.Literal -> {
            if (v.b == IlLit.Str.toInt()) {
                // A table entry is a `const Str` glvalue: a comparison or a `const Str&`
                // parameter binds it without building anything; an owned position copies it.
                return this.literals.spelling(v.text)
            }
            return v.text
        }
        IlValKind.Null -> {
            return this.nullTo(expected)
        }
        IlValKind.Operand, IlValKind.Name -> {
            return this.ilNameText(ilValName(v))
        }
        IlValKind.Generic -> {
            val nameText: Str = v.text
            this.ilFailAt(v, `unsupported: generic-qualified expression '@nameText<...>'`)
            return "/*unsupported*/"
        }
        IlValKind.Member -> {
            val lhs: IlVal = v.kids[0]
            if (ilValIsName(lhs) && this.enumNames.has(ilValName(lhs))) {
                val enumName: Str = ilValName(lhs)
                val qualifyText: Str = this.qualify(this.typePackage(enumName), enumName)
                val memberText: Str = v.text
                return `@qualifyText::@memberText`
            }
            return this.ilMemberAccess(il, frame, lhs, v.text)
        }
        IlValKind.Call, IlValKind.Ctor -> {
            return this.ilCallText(il, frame, v, expected)
        }
        IlValKind.Index -> {
            return this.ilIndexText(il, frame, v)
        }
        IlValKind.Unary -> {
            return v.text + this.ilValText(il, frame, v.kids[0], 7, xmlEmptyNode())
        }
        IlValKind.Binary -> {
            return this.ilBinaryText(il, frame, v)
        }
        IlValKind.Ref -> {
            return this.ilRefText(il, frame, v, expected)
        }
        IlValKind.Deref, IlValKind.Borrow -> {
            return this.ilDerefText(il, frame, v.kids[0])
        }
        IlValKind.Copy -> {
            return this.ilCopyText(il, frame, v.kids[0])
        }
    }
    return "/*unsupported*/"
}

// A name as C++.
fun Emitter.ilNameText(name: Str): Str {
    if (name == "this") {
        // A value receiver is a raw pointer (`T* self`) in the emitted code, so reading it
        // reads through the pointer; a handle receiver is its handle. Inside a closure class
        // the receiver is C++'s `this`.
        if (this.inClosureMethod) {
            if (this.selfKind == NameKind.Value) {
                return "(*this)"
            }
            return "this"
        }
        if (this.selfKind == NameKind.Value) {
            return "(*self)"
        }
        return "self"
    }
    if (this.localTypes.has(name)) {
        return name
    }
    // Not a local: a static carries its package's prefix, a top-level function used as a
    // value carries its function's, and a known prelude native resolves to its symbol.
    val entry: *CgStatic = this.staticsByName.getPtr(name)
    if (entry != null) {
        return this.qualify(entry.packageName, name)
    }
    val pkg: Str = this.functionPackage(name)
    if (pkg != "") {
        return this.qualify(pkg, name)
    }
    val nativeOpt: Opt<Str> = this.nativeSymbols.get(name)
    if (nativeOpt.hasValue()) {
        return nativeOpt.value()
    }
    return name
}

// How a name's storage is reached, for `*x` vs `x.get()`: the receiver's
// own kind for `this`, the frame's for a local.
fun Emitter.ilOperandKind(v: IlVal): NameKind {
    if (ilValIsName(v)) {
        val name: Str = ilValName(v)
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

// A member access as C++: `.` or `->` by the base's storage, and a `Res`'s
// `value`/`error` under the RTL's field names.
fun Emitter.ilMemberAccess(il: *IlBody, frame: *IlFrame, base: IlVal, name: Str): Str {
    var arrow: Bool = false
    val baseType: AstXmlNode = this.ilValType(il, frame, base)
    if (ilValIsName(base) && ilValName(base) == "this" && this.selfKind == NameKind.Value) {
        // A value receiver is a raw pointer (`T* self`), so its members are reached with `->`.
        arrow = true
    } else if (!xmlIsEmpty(baseType)) {
        arrow = this.isHandleType(baseType)
    } else if (ilValIsName(base)) {
        val baseName: Str = ilValName(base)
        if (baseName == "this") {
            arrow = this.selfKind != NameKind.Value
        } else {
            val kind: *NameKind = this.nameKinds.getPtr(baseName)
            if (kind != null && *kind == NameKind.Shared) {
                arrow = true
            }
        }
    }
    var field: Str = name
    val recv: AstXmlNode = this.pointee(baseType)
    if (!xmlIsEmpty(recv) && xmlKind(recv) == AstNodeCategory.TypeGeneric && xmlAttr(
            recv,
            AstNodeAttributeKind.Name
        ) == "Res"
    ) {
        if (name == "value") {
            field = "Value"
        } else if (name == "error") {
            field = "Error"
        }
    }
    var op: Str = "."
    if (arrow) {
        op = "->"
    }
    // A value receiver's own member access reads through its pointer (`self->field`); the
    // bare name `this` elsewhere reads as the object (`(*self)`).
    if (ilValIsName(base) && ilValName(base) == "this" && this.selfKind == NameKind.Value) {
        if (this.inClosureMethod) {
            return "this->" + field
        }
        return "self->" + field
    }
    return this.ilValText(il, frame, base, 12, xmlEmptyNode()) + op + field
}

// `*x` as C++ - a load through a pointer, a counted reference's pointee, or the address of a
// value.
fun Emitter.ilDerefText(il: *IlBody, frame: *IlFrame, operandVal: IlVal): Str {
    val operand: Str = this.ilValText(il, frame, operandVal, 7, xmlEmptyNode())
    val operandType: AstXmlNode = this.ilValType(il, frame, operandVal)
    var nameKind: NameKind = NameKind.Value
    if (!xmlIsEmpty(operandType)) {
        nameKind = this.kindOf(operandType)
    } else {
        nameKind = this.ilOperandKind(operandVal)
    }
    if (nameKind == NameKind.Shared) {
        return `(@operand).get()`
    }
    if (nameKind == NameKind.Value) {
        // `*value` is the address of the value, no copy (specs/memory-model.md): a plain name
        // is an lvalue (`&name`), anything else may be a temporary (`simse_addressOf`).
        if (this.selfKind == NameKind.Value && ilValIsName(operandVal) && ilValName(operandVal) == "this") {
            // The receiver's address is the receiver: `*this` is `self`.
            return this.selfPointer()
        }
        if (ilValIsName(operandVal)) {
            return "&" + operand
        }
        return `simse_addressOf(@operand)`
    }
    return "*" + operand
}

// `copy(x)` as C++.
fun Emitter.ilCopyText(il: *IlBody, frame: *IlFrame, operandVal: IlVal): Str {
    val operand: Str = this.ilValText(il, frame, operandVal, 0, xmlEmptyNode())
    val operandType: AstXmlNode = this.ilValType(il, frame, operandVal)
    var nameKind: NameKind = NameKind.Value
    if (!xmlIsEmpty(operandType)) {
        nameKind = this.kindOf(operandType)
    } else {
        nameKind = this.ilOperandKind(operandVal)
    }
    if (nameKind == NameKind.Shared || nameKind == NameKind.Pointer) {
        return `*(@operand)`
    }
    return `(@operand)`
}

// `&x` as a box.
fun Emitter.ilRefText(il: *IlBody, frame: *IlFrame, v: IlVal, expected: *AstXmlNode): Str {
    val operandVal: IlVal = v.kids[0]
    if ((operandVal.kind == IlValKind.Call || operandVal.kind == IlValKind.Ctor)
        && operandVal.kids[0].kind == IlValKind.Generic && operandVal.kids[0].text == "List"
        && operandVal.kids.count() == 1
    ) {
        val typeArgsStringText: Str = this.typeArgsString(
            "List", xmlChildren(operandVal.kids[0].typed, AstNodeKind.TypeArg)
        )
        return `makeList<@typeArgsStringText>()`
    }
    // `&Derived` where a `&Base` is wanted: the box holds a *copy of the prefix*. A box's
    // type is its own, so the derived object cannot be shared under it; the handle is a
    // snapshot (`ilSubtypeText` docs the table).
    if (!xmlIsEmpty(expected) && this.typeBases.size() > 0
        && xmlKind(expected) == AstNodeCategory.TypeReference
    ) {
        val expectedPointee: AstXmlNode = xmlChild(expected, AstNodeKind.Inner)
        val expectedName: Str = semClassTypeName(*this.types, expectedPointee)
        val operandType: AstXmlNode = this.ilValType(il, frame, operandVal)
        val haveName: Str = semClassTypeName(*this.types, operandType)
        if (expectedName != "" && haveName != "" && semDerivesFromName(*this.types, haveName, expectedName)) {
            val slice: Str = this.ilSliceText(il, frame, operandVal, expectedPointee, expectedName)
            if (slice != "") {
                val boxedType: Str = this.type(expectedPointee)
                return `makeRef<@boxedType>(@slice)`
            }
        }
    }
    val operand: Str = this.ilValText(il, frame, operandVal, 0, xmlEmptyNode())
    return `makeRef<std::remove_cvref_t<decltype((@operand))>>(@operand)`
}

// An index as C++.
fun Emitter.ilIndexText(il: *IlBody, frame: *IlFrame, v: IlVal): Str {
    val lhs: IlVal = v.kids[0]
    val index: IlVal = v.kids[1]
    // A span index reads through its pointer directly (`span.ptr[i]`): the operator get is a
    // generic template whose declaration can trail the use in the amalgamation, and a `get`
    // result types as the template T - which the member resolution downstream of the read
    // cannot see through (the span hoist). The receiver's type is read through a `typealias`
    // first (`StrView` is `Span<Char>`, src/rtl/StrView.kt), so a view named by its alias is
    // a span here too - as it is at the store (IlEmit.kt).
    val lhsType: AstXmlNode = this.ilValType(il, frame, lhs)
    val spanType: AstXmlNode = this.resolveAlias(*lhsType)
    if (xmlKind(spanType) == AstNodeCategory.TypeGeneric
        && xmlAttr(spanType, AstNodeAttributeKind.Name) == "Span"
    ) {
        val ptrText: Str = this.ilValText(il, frame, lhs, 12, xmlEmptyNode()) + ".ptr"
        val idxText: Str = this.ilValText(il, frame, index, 0, xmlEmptyNode())
        return `(@ptrText[@idxText])`
    }
    // The index syntax on a type that declares `operator get` (specs/functions.md) is that
    // call: `x[i]` is `get(x, i)`, with the receiver the method convention takes. The
    // built-in shapes below apply when the type declares none.
    val getAt: Int = this.ilIndexOperator(v, "get", il, frame, lhs, 1)
    if (getAt >= 0) {
        return this.ilOperatorIndexGetText(getAt, il, frame, lhs, index)
    }
    val baseExpr: Str = this.ilValText(il, frame, lhs, 12, xmlEmptyNode())
    val baseType: AstXmlNode = this.ilValType(il, frame, lhs)
    var deref: Bool = false
    if (!xmlIsEmpty(baseType)) {
        if (this.isHandleType(baseType) && xmlKind(baseType) != AstNodeCategory.TypePointer) {
            deref = true
        } else if (xmlKind(baseType) == AstNodeCategory.TypePointer) {
            deref = this.isIndexableContainer(xmlChildPtr(baseType, AstNodeKind.Inner))
        }
    }
    val exprText: Str = this.ilValText(il, frame, index, 0, xmlEmptyNode())
    if (deref) {
        return `(*@baseExpr)[@exprText]`
    }
    return `@baseExpr[@exprText]`
}

// The declared index operator an index spells, as its index into `functions`
// An operation the extraction asked about carries its answer (the index
// value's record: the operator's, or -1 for the built-in indexing); the lookup remains for one
// it did not and for a target a statement builds. -1 when nothing is declared.
fun Emitter.ilIndexOperator(
    v: IlVal, name: Str, il: *IlBody, frame: *IlFrame, lhs: IlVal, argCount: Int
): Int {
    if (v.record >= -1) {
        if (v.record < 0) {
            return -1
        }
        return il.methods[v.record].declAt
    }
    return this.ilOperatorFn(name, il, frame, lhs, argCount)
}

// A binary operation as C++.
fun Emitter.ilBinaryText(il: *IlBody, frame: *IlFrame, v: IlVal): Str {
    val lhs: IlVal = v.kids[0]
    val rhs: IlVal = v.kids[1]
    val op: Str = v.text
    if (lhs.kind == IlValKind.Null || rhs.kind == IlValKind.Null) {
        var other: IlVal = lhs
        if (lhs.kind == IlValKind.Null) {
            other = rhs
        }
        val otherType: AstXmlNode = this.pointee(this.ilValType(il, frame, other))
        val optDecl: *AstXmlNode = this.types.getPtr("Opt")
        if (!xmlIsEmpty(otherType) && xmlKind(otherType) == AstNodeCategory.TypeGeneric
            && xmlAttr(otherType, AstNodeAttributeKind.Name) == "Opt"
        ) {
            if (optDecl != null && xmlAttr(*optDecl, AstNodeAttributeKind.IsUnionClass) == "true") {
                // `Opt` is a `union class` now (src/rtl/optres.kt): the emptiness test is
                // the tag test, spelled through the generated `isOfType`.
                val optExpr: Str = this.ilValText(il, frame, other, 12, xmlEmptyNode())
                val hasValue: Str = `isOfType(simse_addressOf(@(optExpr)), SmOptTypes::Value)`
                if (op == "==") {
                    return `(!@hasValue)`
                }
                if (op == "!=") {
                    return `(@hasValue)`
                }
                this.ilFailAt(v, `unsupported: Opt-vs-null comparison '@op'`)
                return "/*unsupported*/"
            }
            // The built-in `Opt` (before the port): the C++ member has the test.
            val hasValue: Str = this.ilValText(il, frame, other, 12, xmlEmptyNode()) + ".hasValue()"
            if (op == "==") {
                return `(!@hasValue)`
            }
            if (op == "!=") {
                return `(@hasValue)`
            }
            this.ilFailAt(v, `unsupported: Opt-vs-null comparison '@op'`)
            return "/*unsupported*/"
        }
    }
    // A binary syntax a type declares an operator for (`a < b` is `compareTo`, `a == b`
    // `equals`, `a + b` `plus`; specs/functions.md): the declaration's call replaces the
    // built-in C++ spelling. `null` keeps its own tests.
    val binaryName: Str = semBinaryOperatorName(op)
    if (binaryName != "" && lhs.kind != IlValKind.Null && rhs.kind != IlValKind.Null) {
        val binaryAt: Int = this.ilBinaryOperator(v, binaryName, il, frame, lhs)
        if (binaryAt >= 0) {
            return this.ilOperatorBinaryText(binaryAt, op, il, frame, lhs, rhs)
        }
    }
    val p: Int = ilValPrecedence(v)
    var lhsExpected: AstXmlNode = xmlEmptyNode()
    if (lhs.kind == IlValKind.Null) {
        lhsExpected = this.ilValType(il, frame, rhs)
    }
    var rhsExpected: AstXmlNode = xmlEmptyNode()
    if (rhs.kind == IlValKind.Null) {
        rhsExpected = this.ilValType(il, frame, lhs)
    }
    val lhsText: Str = this.ilValText(il, frame, lhs, p, lhsExpected)
    val rhsText: Str = this.ilValText(il, frame, rhs, p + 1, rhsExpected)
    return `@lhsText @op @rhsText`
}

// The declared operator a binary value spells, as its index into `functions`
// An operation the extraction asked about carries its answer (the
// value's record: the operator's, or -1 for the built-in spelling); the lookup remains for the
// compound fold.
fun Emitter.ilBinaryOperator(v: IlVal, binaryName: Str, il: *IlBody, frame: *IlFrame, lhs: IlVal): Int {
    if (v.record >= -1) {
        if (v.record < 0) {
            return -1
        }
        return il.methods[v.record].declAt
    }
    return this.ilOperatorBinaryFn(binaryName, il, frame, lhs, 1)
}

// The operator a receiver's type declares for a syntax: -1 when the type
// declares none - the built-in meaning applies then.
fun Emitter.ilOperatorFn(name: *Str, il: *IlBody, frame: *IlFrame, lhs: IlVal, argCount: Int): Int {
    val at: Int = this.ilFindExtensionFn(name, il, frame, lhs, argCount)
    if (at < 0) {
        return -1
    }
    val fn: *CgFn = *this.functions[at]
    if (xmlAttr(fn.decl, AstNodeAttributeKind.IsOperator) != "true") {
        return -1
    }
    return at
}

// The binary-operator lookup for `a < b`/`a == b`/`a + b`: the ordinary
// receiver match, then the view fallback. A `Str` or literal operand of an operator declared
// on a `Span<Char>` (`StrView`, src/rtl/StrView.kt) reads as a view of itself (`spanOfStr`),
// so `str == view`, `view + "lit"` and `f() < "lit"` all reach the view declaration and no
// C++ overload has to exist for a mixed pair.
fun Emitter.ilOperatorBinaryFn(name: *Str, il: *IlBody, frame: *IlFrame, lhs: IlVal, argCount: Int): Int {
    val direct: Int = this.ilOperatorFn(name, il, frame, lhs, argCount)
    if (direct >= 0) {
        return direct
    }
    if (!this.ilIsViewableStringOperand(il, frame, lhs)) {
        return -1
    }
    val named: *List<Int> = this.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    for (i in named) {
        val fn: *CgFn = *this.functions[i]
        if (fn.isNative || xmlIsEmpty(fn.receiver)) {
            continue
        }
        if (fn.paramCount != argCount) {
            continue
        }
        if (xmlAttr(fn.decl, AstNodeAttributeKind.IsOperator) != "true") {
            continue
        }
        if (this.isCharSpanType(fn.receiver)) {
            return i
        }
    }
    return -1
}

// Whether an operand can be read as a `StrView` (`spanOfStr`): a string literal is already a
// pool entry at emission, and a `Str` is borrowed, through a pointer or a reference the same
// way. Anything else is not a string.
fun Emitter.ilIsViewableStringOperand(il: *IlBody, frame: *IlFrame, v: IlVal): Bool {
    if (ilValIsStrLit(v)) {
        return true
    }
    val type: AstXmlNode = this.resolveAlias(this.pointee(this.ilValType(il, frame, v)))
    if (xmlIsEmpty(type) || xmlKind(type) != AstNodeCategory.TypeNamed) {
        return false
    }
    return xmlAttr(type, AstNodeAttributeKind.Name) == "Str"
}

// One string operand read as a view: a literal as it stands (the string
// table's entry *is* a `StrView`), a `Str` borrowed by its address, a `*Str` as it is, a `&Str`
// unwrapped. The `spanOfStr` reach is recorded here: the conversion is synthesized, so no
// call node exists for `collectNames` to see (the rule the indexers follow).
fun Emitter.ilStringOperandView(il: *IlBody, frame: *IlFrame, v: IlVal): Str {
    val text: Str = this.ilValText(il, frame, v, 12, xmlEmptyNode())
    if (ilValIsStrLit(v)) {
        return text
    }
    this.referencedNames.insert("simse_spanOfStr", true)
    val type: AstXmlNode = this.ilValType(il, frame, v)
    if (xmlKind(type) == AstNodeCategory.TypePointer) {
        return `simse_spanOfStr(@text)`
    }
    if (xmlKind(type) == AstNodeCategory.TypeReference) {
        return `simse_spanOfStr(simse_addressOf((@text).get()))`
    }
    return `simse_spanOfStr(simse_addressOf(@text))`
}

// The synthesized call for one index operator, as the receiver
// argument the method convention takes (`T* self`) plus the index. The reach is recorded here
// because the form has no call for `collectNames` to see: a prelude `get`/`set` is emitted only
// when reached, and this is its only caller. The index goes through `ilMethodStrArgs`: a
// string literal into a bare type parameter must materialize the way a method call's does, or
// C++ cannot deduce the operator's `T`.
fun Emitter.ilOperatorIndexGetText(
    at: Int, il: *IlBody, frame: *IlFrame, recv: IlVal, index: IlVal
): Str {
    val fn: *CgFn = *this.functions[at]
    this.referencedNames.insert(fn.name, true)
    val recvText: Str = this.ilReceiverArg(fn.receiver, il, frame, recv)
    var rendered: List<Str> = List<Str>()
    rendered.append(this.ilValText(il, frame, index, 0, xmlEmptyNode()))
    var argVals: List<IlVal> = List<IlVal>()
    argVals.append(index)
    val fixed: List<Str> = this.ilMethodStrArgs(fn, *argVals, *rendered)
    val qualifyText: Str = this.qualify(fn.packageName, fn.name)
    val cgJoinText: Str = cgJoin(fixed, ", ")
    return `@qualifyText(@recvText, @cgJoinText)`
}

// The same for a store: the index and the value.
fun Emitter.ilOperatorIndexSetText(
    at: Int, il: *IlBody, frame: *IlFrame, recv: IlVal, index: IlVal, value: IlVal
): Str {
    val fn: *CgFn = *this.functions[at]
    this.referencedNames.insert(fn.name, true)
    val recvText: Str = this.ilReceiverArg(fn.receiver, il, frame, recv)
    var rendered: List<Str> = List<Str>()
    rendered.append(this.ilValText(il, frame, index, 0, xmlEmptyNode()))
    rendered.append(this.ilValText(il, frame, value, 0, xmlEmptyNode()))
    var argVals: List<IlVal> = List<IlVal>()
    argVals.append(index)
    argVals.append(value)
    val fixed: List<Str> = this.ilMethodStrArgs(fn, *argVals, *rendered)
    val qualifyText: Str = this.qualify(fn.packageName, fn.name)
    val cgJoinText: Str = cgJoin(fixed, ", ")
    return `@qualifyText(@recvText, @cgJoinText)`
}

// One synthesized binary-operator call (specs/functions.md): the
// receiver argument the method convention takes (`T* self`), the right operand, and the
// syntax's derivation from the operator's answer - `<` is `compareTo(...) < 0` (`<=`, `>`, `>=`
// with their own test), `==` is `equals(...)`, `!=` its negation, `+` is `plus(...)`. The reach
// is recorded here for the same reason the indexers' is. The right operand converts against
// the *emitted* parameter the way `convertArgument` converts a written one: the auto-borrow
// pass may have turned it into a `*T`, and the argument is then its address. An operand of a
// view operator that is a `Str` (or the literal) reads as a view of itself (`spanOfStr`).
fun Emitter.ilOperatorBinaryText(
    at: Int, op: *Str, il: *IlBody, frame: *IlFrame, lhs: IlVal, rhs: IlVal
): Str {
    val fn: *CgFn = *this.functions[at]
    this.referencedNames.insert(fn.name, true)
    var recvText: Str = ""
    if (this.isCharSpanType(fn.receiver) && this.ilIsViewableStringOperand(il, frame, lhs)) {
        val recvView: Str = this.ilStringOperandView(il, frame, lhs)
        recvText = `simse_addressOf(@recvView)`
    } else {
        recvText = this.ilReceiverArg(fn.receiver, il, frame, lhs)
    }
    var rhsText: Str = ""
    if (this.ilOperatorParamIsView(fn, il, frame, rhs)) {
        rhsText = this.ilStringOperandView(il, frame, rhs)
    } else if (this.ilOperatorParamIsPointer(fn, il, frame, rhs)) {
        val borrowed: IlVal = this.ilBorrowVal(rhs, 0)
        rhsText = this.ilValText(il, frame, borrowed, 0, xmlEmptyNode())
    } else {
        rhsText = this.ilValText(il, frame, rhs, 0, xmlEmptyNode())
    }
    var rendered: List<Str> = List<Str>()
    rendered.append(rhsText)
    var argVals: List<IlVal> = List<IlVal>()
    argVals.append(rhs)
    val fixed: List<Str> = this.ilMethodStrArgs(fn, *argVals, *rendered)
    val qualifyText: Str = this.qualify(fn.packageName, fn.name)
    val cgJoinText: Str = cgJoin(fixed, ", ")
    val call: Str = `@qualifyText(@recvText, @cgJoinText)`
    if (op == "==" || op == "+") {
        return call
    }
    if (op == "!=") {
        return `(!@call)`
    }
    if (op == "<") {
        return `(@call < 0)`
    }
    if (op == "<=") {
        return `(@call <= 0)`
    }
    if (op == ">") {
        return `(@call > 0)`
    }
    return `(@call >= 0)`
}

// Whether one operator's only parameter is a view while the argument is a `Str` (or a
// literal): the argument is then read through `spanOfStr` rather than passed as it is.
fun Emitter.ilOperatorParamIsView(fn: *CgFn, il: *IlBody, frame: *IlFrame, arg: IlVal): Bool {
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    if (params.size() == 0) {
        return false
    }
    val paramType: *AstXmlNode = xmlChildPtr(params[0], AstNodeKind.Type)
    if (!this.isCharSpanType(paramType)) {
        return false
    }
    return this.ilIsViewableStringOperand(il, frame, arg)
}

// Whether one operator's only parameter is a pointer while the argument is a value: the
// auto-borrow signature `convertArgument` would address at a written call site.
fun Emitter.ilOperatorParamIsPointer(fn: *CgFn, il: *IlBody, frame: *IlFrame, arg: IlVal): Bool {
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    if (params.size() == 0) {
        return false
    }
    val paramType: *AstXmlNode = xmlChildPtr(params[0], AstNodeKind.Type)
    if (xmlKind(paramType) != AstNodeCategory.TypePointer) {
        return false
    }
    val argType: AstXmlNode = this.ilValType(il, frame, arg)
    if (xmlIsEmpty(argType) || xmlKind(argType) == AstNodeCategory.TypePointer
        || this.isHandleType(argType)
    ) {
        return false
    }
    return semUnifyType(semPointee(paramType), semPointee(argType), xmlTypeParamNames(fn.decl))
}

// The receiver argument for a lowered Simse call: a value receiver is a raw
// pointer, so the argument is the receiver's address (`simse_addressOf`, src/rtl/types.hpp); a
// counted reference is unwrapped with `.get()`, and a bare `this` is already that pointer. A
// receiver of a *derived* type handed to a base's method is passed as its base pointer: the
// layout starts with the base's, so it is the same address, reinterpreted.
fun Emitter.ilReceiverArg(pattern: *AstXmlNode, il: *IlBody, frame: *IlFrame, recv: IlVal): Str {
    if (this.isHandleType(pattern)) {
        // The expected type spells the conversion: a `&Base` pattern takes a snapshot box
        // of a derived receiver (`ilSubtypeText`); the exact handle is emitted as it was.
        return this.ilValText(il, frame, recv, 12, pattern)
    }
    if (this.selfKind == NameKind.Value && ilValIsName(recv) && ilValName(recv) == "this") {
        return this.selfPointer()
    }
    var text: Str = ""
    val recvType: AstXmlNode = this.ilValType(il, frame, recv)
    if (!xmlIsEmpty(recvType)) {
        val kind: AstNodeCategory = xmlKind(recvType)
        if (kind == AstNodeCategory.TypeReference
            || (kind == AstNodeCategory.TypeGeneric && xmlAttr(recvType, AstNodeAttributeKind.Name) == "PList")
        ) {
            val exprText: Str = this.ilValText(il, frame, recv, 12, xmlEmptyNode())
            text = `(@exprText).get()`
        } else if (kind == AstNodeCategory.TypePointer) {
            text = this.ilValText(il, frame, recv, 12, xmlEmptyNode())
        }
    }
    if (text == "") {
        val exprText: Str = this.ilValText(il, frame, recv, 12, xmlEmptyNode())
        text = `simse_addressOf(@exprText)`
    }
    if (this.typeBases.size() == 0) {
        return text // no program here declares a base, so no receiver can be derived
    }
    val patternName: Str = semClassTypeName(*this.types, pattern)
    val recvName: Str = semClassTypeName(*this.types, recvType)
    if (patternName != "" && recvName != "" && semDerivesFromName(*this.types, recvName, patternName)) {
        val patternType: Str = this.type(pattern)
        val wantType: Str = `@patternType*`
        return `reinterpret_cast<@wantType>(@text)`
    }
    return text
}

// The receiver argument for a lowered native call: the host signature
// decides the form, so the expression passes as it is, dereferenced through a handle (the
// RTL's value receivers are `T&`).
fun Emitter.ilNativeReceiverArg(pattern: *AstXmlNode, il: *IlBody, frame: *IlFrame, recv: IlVal): Str {
    if (this.isHandleType(pattern)) {
        return this.ilValText(il, frame, recv, 12, xmlEmptyNode())
    }
    val recvType: AstXmlNode = this.ilValType(il, frame, recv)
    if (this.isHandleType(recvType)) {
        val exprText: Str = this.ilValText(il, frame, recv, 12, xmlEmptyNode())
        return `(*@exprText)`
    }
    return this.ilValText(il, frame, recv, 12, xmlEmptyNode())
}

// Index into `functions` of a Simse extension matching the receiver and arity, or -1.
fun Emitter.ilFindExtensionFn(name: *Str, il: *IlBody, frame: *IlFrame, recvExpr: IlVal, argCount: Int): Int {
    val recvType: AstXmlNode = this.ilValType(il, frame, recvExpr)
    val recv: AstXmlNode = this.resolveAlias(this.pointee(recvType))
    if (xmlIsEmpty(recv)) {
        return -1
    }
    val named: *List<Int> = this.functionsByName.getPtr(name)
    if (named == null) {
        return -1
    }
    for (i in named) {
        val fn: *CgFn = *this.functions[i]
        if (fn.isNative || xmlIsEmpty(fn.receiver)) {
            continue
        }
        if (fn.paramCount == argCount
            && this.unifyType(this.resolveAlias(fn.receiver), recv, fn.templateParams)
        ) {
            return i
        }
    }
    return -1
}

// Index into `nativeExtensions[name]` of a matching receiver, or -1.
fun Emitter.ilFindNativeExt(name: *Str, il: *IlBody, frame: *IlFrame, recvExpr: IlVal, argCount: Int): Int {
    val extensions: *List<CgNativeExt> = this.nativeExtensions.getPtr(name)
    if (extensions == null) {
        return -1
    }
    val recvType: AstXmlNode = this.ilValType(il, frame, recvExpr)
    val recv: AstXmlNode = this.resolveAlias(this.pointee(recvType))
    if (xmlIsEmpty(recv)) {
        return -1
    }
    for ((*ext, i) in extensions) {
        if (!xmlIsEmpty(ext.receiver) && ext.argCount == argCount
            && this.unifyType(this.resolveAlias(ext.receiver), recv, ext.typeParams)
        ) {
            return i
        }
    }
    return -1
}

// The literal fix for a *borrowed* parameter (`Str*`: the auto-borrow rewrite's spelling): a string literal spells as the pool's `Span<Char>` entry, which binds
// to a `Str` value or a `const Str&` through the conversion constructor but not to the pointer
// - so the owned `Str` is materialized at the call and its address taken. The temporary lives
// to the end of the call, which is the whole of the borrow's promise.
fun Emitter.ilLiteralBorrowFix(fn: *CgFn, argVals: *List<IlVal>, args: *List<Str>): List<Str> {
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    val offset: Int = semReceiverParams(fn.decl)
    var fixed: List<Str> = List<Str>()
    var i: Int = 0
    while (i < args.size()) {
        var text: Str = args[i]
        if (i < argVals.size() && ilValIsStrLit(argVals[i]) && i + offset < params.size()) {
            val paramType: *AstXmlNode = xmlChildPtr(params[i + offset], AstNodeKind.Type)
            if (!xmlIsEmpty(paramType) && xmlKind(paramType) == AstNodeCategory.TypePointer) {
                text = `simse_addressOf(Str(@text))`
            }
        }
        fixed.append(text)
        i++
    }
    return fixed
}

// A method call's arguments with the literal fix a plain call already gets:
// where a generic method's parameter is one of the method's own type parameters (the class's
// included) and the argument is a string literal, the value is materialized (`Str("...")`).
// Without it, C++ deduces the type parameter as `StrView` from the literal and conflicts with
// the receiver's deduction - `Opt2<Str>("text")` cannot pick `initByValue(Opt2<T>*, T)`.
fun Emitter.ilMethodStrArgs(fn: *CgFn, argVals: *List<IlVal>, args: *List<Str>): List<Str> {
    if (fn.templateParams.size() == 0) {
        var same: List<Str> = List<Str>()
        for (*existing in args) {
            same.append(existing)
        }
        return same
    }
    val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
    val offset: Int = semReceiverParams(fn.decl)
    var fixed: List<Str> = List<Str>()
    var i: Int = 0
    while (i < args.size()) {
        var text: Str = args[i]
        if (i < argVals.size() && ilValIsStrLit(argVals[i]) && i + offset < params.size()) {
            val paramType: *AstXmlNode = xmlChildPtr(params[i + offset], AstNodeKind.Type)
            if (xmlKind(paramType) == AstNodeCategory.TypeNamed
                && xmlIsTypeParam(xmlAttr(paramType, AstNodeAttributeKind.Name), fn.templateParams)
            ) {
                text = `Str(@text)`
            }
        }
        fixed.append(text)
        i++
    }
    return fixed
}

// A `union class` construction in an expression position (`return U(2)`, `x = U(2)`): the
// supported forms are the `var`/`val` declaration and the parenthesized `return (...)` of the
// construction convention, both routed through the generated `initByValue` arm. The aggregate
// spelling would put the argument in the tag, so this is a hard error rather than a wrong
// shape.
fun Emitter.unionConstructionUnsupported(name: *Str, v: IlVal): Bool {
    val decl: *AstXmlNode = this.types.getPtr(name)
    if (decl == null || xmlAttr(decl, AstNodeAttributeKind.IsUnionClass) != "true") {
        return false
    }
    this.ilFailAt(
        v,
        "unsupported: construct a union class in a 'var'/'val' declaration ('var x = U(...)') or as 'return (value)'"
    )
    return true
}

// The declared name of a member call on a ported `Opt`/`Res`: `value()`,
// `hasValue()`, `isOk()` and `error()` are declared as `simse_*` functions (src/rtl/optres.kt)
// so that a generated local named `value` cannot shadow them in the emitted C++. The checker
// renames the calls it checks (`expandResOptMember`); this is the emission-side map for the
// ones it does not - a call inside the desugared `return (...)` block. A name that is not one
// of the four, on a receiver that is not the union, comes back as it was.
fun Emitter.ilResOptMemberName(il: *IlBody, frame: *IlFrame, recv: IlVal, name: *Str): Str {
    if (name != "value" && name != "error" && name != "hasValue" && name != "isOk") {
        return name
    }
    val recvType: AstXmlNode = this.resolveAlias(this.pointee(this.ilValType(il, frame, recv)))
    if (xmlIsEmpty(recvType) || xmlKind(recvType) != AstNodeCategory.TypeGeneric) {
        return name
    }
    val owner: Str = xmlAttr(recvType, AstNodeAttributeKind.Name)
    val decl: *AstXmlNode = this.types.getPtr(owner)
    if (decl == null || xmlAttr(*decl, AstNodeAttributeKind.IsUnionClass) != "true") {
        return name
    }
    if (owner == "Opt" && name == "value") {
        return "simse_optValue"
    }
    if (owner == "Opt" && (name == "hasValue" || name == "isOk")) {
        return "simse_optHasValue"
    }
    if (owner == "Res" && name == "value") {
        return "simse_resValue"
    }
    if (owner == "Res" && (name == "hasValue" || name == "isOk")) {
        return "simse_resHasValue"
    }
    if (owner == "Res" && name == "error") {
        return "simse_resError"
    }
    return name
}

// The name of the current function's type parameter the receiver is, or "" when the receiver is not a bare constrained parameter.
fun Emitter.ilBareTypeParamReceiver(il: *IlBody, frame: *IlFrame, recv: IlVal): Str {
    val receiverType: AstXmlNode = this.ilValType(il, frame, recv)
    if (xmlIsEmpty(receiverType)) {
        return ""
    }
    val recv: AstXmlNode = this.pointee(receiverType)
    if (xmlKind(recv) != AstNodeCategory.TypeNamed) {
        return ""
    }
    val name: Str = xmlAttr(recv, AstNodeAttributeKind.Name)
    if (!this.activeTypeParams.has(name)) {
        return ""
    }
    return name
}

// A member call on a constrained type parameter, written against the
// protocol dispatch set: `Printable_proto_toString(value)` for `value.toString()`. Empty when
// the receiver is not such a parameter or no protocol of it declares the method.
fun Emitter.ilProtocolCall(
    il: *IlBody, frame: *IlFrame, recv: IlVal, name: *Str, args: *List<Str>
): Str {
    val param: Str = this.ilBareTypeParamReceiver(il, frame, recv)
    if (param == "") {
        return ""
    }
    val constraints: *List<Str> = this.activeConstraints.getPtr(param)
    if (constraints == null) {
        return ""
    }
    for (*protocolName in constraints) {
        val protocolDecl: AstXmlNode = this.protocolDecl(*protocolName)
        if (xmlIsEmpty(protocolDecl)) {
            continue
        }
        if (xmlAttr(protocolDecl, AstNodeAttributeKind.Name) != name) {
            continue
        }
        if (xmlCount(protocolDecl, AstNodeKind.Param) != args.size()) {
            continue
        }
        val dispatch: Str = this.protocolDispatchName(protocolDecl)
        val receiverArg: Str = this.ilReceiverArg(semaReceiverPattern(protocolDecl), il, frame, recv)
        var out: Str = dispatch + "(" + receiverArg
        for (*arg in args) {
            out = out + ", " + *arg
        }
        out = out + ")"
        return out
    }
    return ""
}
