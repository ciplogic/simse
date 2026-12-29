// LinearForm.kt
//
// The linear IL, per body: control flow is labels and jumps, so a pass or a backend reads
// one instruction at a time without knowing about scopes (impl_specs/linear-il.md). The
// tables hold what instructions refer to by index: `types`, `vars` (the frame), `pool`,
// `methods`, `labels`, `ops`, `lines` (each op's line). A type is an `AstXmlNode` subtree.

package linear

import compiler

import common
import sema

// `Expression` is the lowerer's own storage (`_sm_expr<n>`, `simse_sw_<n>`); `Temp` is the
// extractor's, for a position the lowering holds in no slot. A `Temp` the type rules
// can name hoists with the frame; one they cannot stays untyped and its single use folds it.
enum class IlVarKind {
    Argument,
    Local,
    Expression,
    Temp
}

// The shape of a call: the backend resolves the symbol from the name and the operand types.
enum class IlMethodKind {
    Function,
    Method,
    Constructor
}

// What a call is when no declaration answers it. The emitter used to tell each one from
// the callee's name while spelling the call; the extractor decides once, and the record
// carries the answer (`IlMethod.surface`). `Declared` is a call a declaration answers.
enum class IlCallSurface {
    Declared,
    MachineIdentity,
    MachineStep,
    EnumToInt,
    EnumFromInt,
    ArmBuilder
}

// `Var` is a slot - a destination, or a place read; `Value` is a slot or a constant. `Out`
// is a call argument the *callee* writes (`IlMethod.writes`): the machine step's out slot,
// a mutator's receiver. The opcodes say nothing about types; the frame does.
enum class IlOperandKind {
    Var,
    Value,
    Text,
    Type,
    Method,
    Label,
    Out,
    None,

    // A binary operation's declared operator: the method record of the operator function the
// syntax spells, or -1 when the operation is the built-in one. On `BinaryOp` only, and
// read by no analysis - it is not a slot.
    Operator
}

// The instruction set: one opcode per IL instruction. The order matches
// `makeIlSignatures()`'s, so an opcode's signature is the table row at `kind.toInt()`.
enum class IlOpKind {
    Label,
    Goto,
    IfTrue,
    IfFalse,
    Declare,
    DeclareInit,
    SetVar,
    SetVar_Null,
    BinaryOp,
    UnaryOp,
    Cast,
    Box,
    Deref,
    CopyValue,
    Store,
    GetField,
    SetField,
    GetIndex,
    SetIndex,
    FieldAddr,
    IndexAddr,
    GetStatic,
    GetStaticAddr,
    SetStatic,
    Call,
    CallVoid,
    CallIndirect,
    CallIndirectVoid,
    CallCtor,
    Pack,

    // The fused concatenation (MergeConcat.kt): the parts of a `+` chain over `Str`, or of
    // an `fmtStr`/`fmtStrWith`, whose lengths are summed once and whose bytes are appended once
    // (`ilConcatStatements`, src/codegen/IlCodeGen.kt). The lowerer never builds one;
    // the fusion does.
    Concat,
    Return,
    ReturnVoid,
    Lambda,
    Unsupported,

    // The address of a slot, as one operation: the conversion's answer to a `*T` parameter
// (`impl_specs/linear-form-plan.md`, step 3b) - what a `Deref` over a value spelled, now
// said instead of spelled. The emitter writes `&slot` or `simse_addressOf(...)` by the
    // operand's kind, the text the `Deref`-over-a-value spelled.
    Addr,

    // A span over a container's storage - `spanOf(c)`, `spanOfArray(c)`, `spanOfStr(c)` - as
// one operation (`impl_specs/linear-form-plan.md`, step 9). Laid out as a `Call` with one
// argument - the destination, the conversion's record, the address the span borrows - and
// spelled as that call; what the opcode adds is the borrow itself, which a pass reads
// without asking the callee's name.
    SpanOf
}

data class IlVar(var name: Str, var typeIndex: Int, var kind: IlVarKind)

data class IlMethod(
    var name: Str,
    var kind: IlMethodKind,
    var argCount: Int,
    var staticBase: Int,
    var returnType: Int,

// The type of the value the call *answers*, by the rules for the call as written - where that
// is not the destination's own type (`returnType`, a declaration's). The spelling reads it
// where it reads the destination's: a call answering a handle into a value slot is read
// through (`s = *(f())`, `s: Str` and `f(): *Str`), and the typed fold asks whether the
// expression is of the slot's type. -1 where the rules name none.
    var valueType: Int,
    var argTypes: List<Int>,

// The package the resolved declaration lives in, for a plain function whose name
// several packages declare: the emitter spells this one's C++ name instead of the
// first-collected declaration's (`xmlSkipMisc` over a cursor and over a parser). ""
// keeps the name-based resolution.
    var packageName: Str,

// Whether a `Method`'s receiver is one the emitter passes as `T* self` - a value or a raw-pointer
// receiver. A counted reference (`&T`, `PList`) is the receiver the emitter passes as the handle
// itself, so `linear/PromoteRefs.kt` must not turn such a receiver into a raw pointer.
    var recvIsValue: Bool,

// The C++ symbol a *native* call spells, beside the name: the emitter's native table is keyed
// by name alone, and a name two natives share (`append` on `Str` and on `List`) must not spell
// the last one registered. "" for everything else - a member call resolves by its receiver, a
// closure by its class, a plain function by its (package-qualified) name.
    var symbol: Str,

// The argument positions the callee writes, comma-separated, the receiver at 0 - the IL's
// record of "the callee writes this" (impl_specs/linear-form-plan.md, step 3): the machine
// step's out slot, a mutator's receiver. From the borrow fixpoint's table
// (`bpWritesNames`), and for a name it does not carry from one rule: a handle-typed
// position is written unless the callee is proved to write nothing. "" writes nothing.
    var writes: Str,

// Whether the callee may *move* the buffer of what it writes - the declaration's own
// `grows` mark (`bpGrowsMark`), else the name-level closure (`bpGrowsNames`). A write
// that replaces storage is a different fact from one that fills it: the promotion's Box
// rule weighs a written slot as a construction of it only when the write cannot have
// moved the buffer out from under the box.
    var grows: Bool,

// The argument positions this call passes as the *place itself* (`&slot` at an `Out`
// position, `convertArgument`'s place rule - impl_specs/linear-form-plan.md, step 3b),
// comma-separated, the receiver at 0 for a `Method` record. Carried on the call's method
// record rather than on the slot so a slot written by an `Out` call (`tryAdvance(&m, &x)`)
// and later passed as a pointer argument (`f(x)`) is spelled `&x` only at the out call.
    var places: Str,

// What the call is when no declaration answers it (`IlCallSurface`): the wrap over a machine
// (`x.iterValues()`), an enum conversion, an `Opt`/`Res` arm builder. The rule is
// `ilCallSurface` (`CallSurface.kt`), asked once at extraction; the emitter reads this.
    var surface: IlCallSurface,

// For a `Method` record, the declared receiver function the call *spells* - the emitter's
// own lookup (`findExtensionFn`), asked once at extraction (`spellingTarget`): the first
// function of the name that takes the call's arity and whose receiver unifies with the
// receiver slot's type. An index into the program's function facts (`SemFacts.functions`),
// which the emitter fills from its own `functions` list, in order, so it is the same index
// there. -1 when none does (a native's member, a machine's generated step, a protocol's
// dispatch) and for every other record kind.
    var declAt: Int,

// For a `Method` record, the native extension the call spells - the emitter's own lookup
// (`findNativeExt`): the first of the name, in the native table's order, that takes the
// call's arity and whose receiver unifies with the receiver slot's type. An index into the
// facts' native extensions for the name (`SemFacts.nativeExtensions`), which the emitter
// fills from its own table, in order. -1 when none does and for every other record kind.
    var nativeAt: Int,

// For a `Method` record whose `nativeAt` names a native extension, whether the
// declaration's receiver pattern is a handle (`&T`/`*T`/PList): the host takes the receiver
// as it stands; a value receiver reads through one (`ilNativeReceiverArg`). False for every
// other record.
    var nativeRecvHandle: Bool,

// Whether the callee is a call the borrow fixpoint could not place: not a construction,
// not proved to write nothing under its own name, not `mutates`-marked, with no write
// signature of its own (`ilCallUnplaced`; `ilWritesOf` reads the same three tables). Such a
// callee may write what no mask names - a file-level variable, a value parameter it mutates
// through - so the for-walk refuses it whatever its operands (`ForWalkIl.kt`).
    var unplaced: Bool
)

// One instruction. An operand's meaning is its opcode's operand kind: an index into a table,
// or, for a negative operand in a `Value` position, a literal naming `pool[-1-n]`.
data class IlOp(var kind: IlOpKind, var operands: List<Int>)

data class IlBody(
    var file: Str, var line: Int, var symbol: Str, var signature: Str, var types: List<Str>,

// The type node behind each `types` entry, when the extractor had one.
    var typeNodes: List<AstXmlNode>,

// What the *type pass* proved for every name in this body, more than the frame's slots
// carry: a machine-typed (`..T`) slot stays typed from this without a statement tree
// (impl_specs/for.md).
    var inferredTypes: Dictionary<Str, AstXmlNode>,
    var vars: List<IlVar>,
    var pool: List<Str>,
    var methods: List<IlMethod>,
    var labels: List<Str>,
    var ops: List<IlOp>,
    var lines: List<Int>,
// The column beside each line, from the statement the extraction stood on: a report the
// IL carries points where the statement was written, not at the declaration
// (impl_specs/linear-form-plan.md, step 2).
    var cols: List<Int>,

// The names a body reads as values or spells as an explicit generic callee that are
// neither a slot nor a static: a top-level function (`namePackages`, its declaration's
// package) or a native (`nameSymbols`, its C++ symbol). Filled by the extractor
// (`noteValueName`, the explicit instantiation), read by the spelling (`ilNameText`, the
// generic callee) - the emitter no longer searches its tables for them.
    var namePackages: Dictionary<Str, Str>,
    var nameSymbols: Dictionary<Str, Str>,

// Where each recorded name stands: the line and column of the expression that read it as a
// value (the first use wins), so a report the form makes - a suspending function's name used
// as a value - points where the program wrote it, as the checker's walk used to.
    var nameUseLines: Dictionary<Str, Int>,
    var nameUseCols: Dictionary<Str, Int>,
// What the body's *syntax* says that no op spells, recorded as the body is lowered and read by
// the emitter's reach off the held unit (`codegen/IlReach.kt`) - the lowerer is the one place
// that sees both the parser's node and the form. The source's string literals, quoted as
// written: never one the lowering invented, which `StringTable.spelling` spells `Str("...")`
// and pooling would change the emitted C++. The `for` template's two calls by name - the
// machine's wrap and the step (`ForTemplate`, the parser's stamp). And whether the body
// indexes a plain name, through a deref or not: a loop of the kind the span binding may take
// (`SpanHoistIl.kt`), which reaches a prelude *machine* on `Span` and nothing else.
    var sourceLiterals: List<Str>,
    var forWraps: Dictionary<Str, Int>,
    var forSteps: Dictionary<Str, Int>,
    var spanIndexed: Bool
)

// What the extractor needs to know about the body's function. A lambda (or machine-method)
// body has no declaration; its captures are fields of its class, not frame slots. The last
// three fields feed a lambda's own type pass (its frame is not the enclosing function's).
data class IlFunction(
    var decl: AstXmlNode,

    var receiver: AstXmlNode,
    var symbol: Str,
    var statics: Dictionary<Str, Str>,
    // The class this body is a method of, when the *lowering* built it (a state machine).
    var selfDecl: AstXmlNode,
    var paramNames: List<Str>,
    var paramTypes: List<AstXmlNode>,
    var closureSymbol: Str,
    var captures: Dictionary<Str, Bool>,
    var captureTypes: Dictionary<Str, AstXmlNode>,
    var facts: *SemFacts,
    var typeParams: List<Str>,
    var inferredTypes: *Dictionary<Str, AstXmlNode>,

    // The handle-typed parameters a `plusAssign` declaration matches (keyed by name):
    // `p += x` on one lowers to the in-place call rather than the fold (`assignCompound`).
    // Filled where the natives table lives (`ilFunctionFor`), read where the types are.
    var plusAssignParams: Dictionary<Str, Bool>,

// The name the program wrote for a field of `self` this body's frame was made into, by the
// member it is emitted as: a task's fields are `_sm_f<id>` (LinearFormTask.kt). A machine
// lowered from the syntax carries the frame's names as its fields (`MachineIl.kt`), so the
// table
// is empty for one. Read by a pass that
// names what it finds in a flattened body as the program wrote it (the span binding,
// SpanHoistIl.kt).
    var stateNames: Dictionary<Str, Str>
)

// A lambda: a data class with one field per captured variable, and a free method
// (`<symbol>_invoke(self, params)`) that implements the call. `self` is the closure
// passed by value: the method copies the instance and the captures are its own.
data class IlClosure(
    var symbol: Str,

    var signature: Str,
    var captures: List<Str>,
    var captureTypes: List<AstXmlNode>,
    var params: List<IlVar>,
    var paramTypes: List<AstXmlNode>,
    // The lambda's result type: from the callable type it is used against, else from its
    // own `return`s. Empty is a lambda that answers nothing (`void`).
    var returnType: AstXmlNode,
    // The owner's type parameters, when the lambda lives in a generic function: the class
    // and the method are templates too.
    var templateParams: List<Str>,
    // The lambda expression's own line/column, so a failure can name the lambda.
    var line: Int,
    var column: Int,
    var bodyIndex: Int,
    // The contract violation the construct proved: the lambda is used against a callable
    // type its own annotations or body do not agree with. The emitter reports it at the
    // lambda (`closureFail`), which is the position the author can act on.
    var error: Str
)

// One function-like body and the lambdas it constructs.
data class IlUnit(
    var body: IlBody,

    var lambdas: List<IlBody>,
    var closures: List<IlClosure>
)

// One body the constant-global scan lowered (`IlConstScan.kt`), kept for its own emission
// (`emitSyntaxAt` takes it once): the body is not extracted twice. `ready` false where
// nothing is held - the body is lowered at its place as before.
data class IlHeldUnit(
    var unit: IlUnit,
    var ready: Bool
)

// One entry per opcode: its operands' kinds in order (`"Var,Text,Var,Var"`). A trailing
// `...` means the kind before it repeats; rows are in `IlOpKind` order.
data class IlSignature(
    var kind: IlOpKind,

    var operands: Str
)

var ilSignatureTable: List<IlSignature> = makeIlSignatures()

// Each signature's operand tokens, split once - the row is the opcode's, as the table's
// is. `ilOperandKind` split the spec on every question, and a pass asks it about every
// operand of every instruction: the fusion's use count and the structural check spent
// most of their time building those strings.
var ilOperandTokenTable: List<List<Str>> = makeIlOperandTokens()

// One body into instructions. The frame comes from `IlFunction`; the tables are filled in
// first-touch order, and every instruction carries the line of its statement.
data class IlExtractor(
    var fn: IlFunction,

    var unit: *IlUnit,
    var closureCounter: *Int,
    var out: IlBody,
    var varAt: Dictionary<Str, Int>,
    var typeAt: Dictionary<Str, Int>,
    var poolAt: Dictionary<Str, Int>,
    var methodAt: Dictionary<Str, Int>,
    var labelAt: Dictionary<Str, Int>,
    var nextBase: Int,
    var line: Int,
    var col: Int,
    // Synthesized slots that carry a type, declared at the top of the instruction list.
    var hoisted: List<Int>,
    var hoistedLines: List<Int>,
    // The caches the type questions read (`typeContext`/`frameNames`, each with a
    // stale flag). Borrowed storage of the caller's: a `SemBody` field would be incomplete here.
    var typeContext: *SemBody,
    var typeContextReady: Bool,
    var frameNames: Dictionary<Str, AstXmlNode>,
    var frameNamesStale: Bool,
    var lastArgWasPlace: Bool,

// The lowerer's (LinearFormLower.kt). `scopes` is a stack of a source name to its slot,
// innermost last; `declaredIn` the names each list declares at its own level (the rename's
// rule: a list nested in another gives way); `elements`, per list, a `for` template's out
// slot by the loop variable its binding merges into; `freeNames` the names met where no
// scope binds them; `reserved` what the body's C++ scope already declares. The counters
// number the lowerer's expression slots and its labels, per body.
    var scopes: List<Dictionary<Str, Int>>,
    var declaredIn: List<Dictionary<Str, Bool>>,
    var elements: List<Dictionary<Str, Str>>,
    var freeNames: Dictionary<Str, Bool>,
    var reserved: Dictionary<Str, Bool>,
    var nextExpr: Int,
    var nextLabel: Int,
    var breakTo: Str,
    var continueTo: Str,
// The receiver's slot, by index: its frame name is `self` in either form, and in a body
// lowered from the syntax a local the program calls `self` shadows that name wherever it
// is in scope - so the receiver is never looked up by it (`nameOf`'s `this`, a capture's
// field, a call through the closure's field). -1 in a body that has none.
    var selfSlot: Int,
// A machine's body (`LinearFormMachine.kt`): 0 for a body that is not one, else its kind
// (`IL_MACHINE_YIELD`). `self` is then the instance - the state object
// the method is called on - so the source's `this` is the receiver's own slot, and a
// suspension is counted and its resume label remembered for the field pass (`MachineIl.kt`).
    var machine: Int,
    var receiverSlot: Int,
    var machineSuspends: Int,
    var machineResumes: List<Int>,
// A task lowered from the syntax (`LinearFormTask.kt`): the async names and their answers,
// the value result field slot, and the value the source wrote for each slot (the span
// binding and the factory map a field member back to it).
    var asyncFns: Dictionary<Str, AstXmlNode>,
    var taskHasValue: Bool,
    var taskReturnType: AstXmlNode,
    var taskResultSlot: Int,
    var taskReturns: List<IlTaskReturn>,
    var sourceNames: List<Str>
) {

}

// A fresh extractor over `fn`: the tables empty, the type context borrowed from the caller
// (`context`), one scope open for the frame's arguments. `reserved` is what the body's C++
// scope declares and a local may not collide with.
fun ilNewExtractor(
    fn: *IlFunction, unit: *IlUnit, closureCounter: *Int, context: *SemBody,
    reserved: *List<Str>
): IlExtractor {
    var taken: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (word in reserved) {
        taken.insert(word, true)
    }
    var scopes: List<Dictionary<Str, Int>> = List<Dictionary<Str, Int>>()
    scopes.append(Dictionary<Str, Int>())
    var declared: List<Dictionary<Str, Bool>> = List<Dictionary<Str, Bool>>()
    declared.append(Dictionary<Str, Bool>())
    var elements: List<Dictionary<Str, Str>> = List<Dictionary<Str, Str>>()
    elements.append(Dictionary<Str, Str>())
    return IlExtractor(
        fn, *unit, *closureCounter, ilEmptyBody(),
        Dictionary<Str, Int>(), Dictionary<Str, Int>(),
        Dictionary<Str, Int>(), Dictionary<Str, Int>(),
        Dictionary<Str, Int>(), 1, 0, 0, List<Int>(), List<Int>(),
        *context, false, Dictionary<Str, AstXmlNode>(), true, false,
        scopes, declared, elements, Dictionary<Str, Bool>(), taken, 1, 1, "", "", -1,
        0, -1, 0, List<Int>(),
        Dictionary<Str, AstXmlNode>(), false, xmlEmptyNode(), -1, List<IlTaskReturn>(), List<Str>()
    )
}

// No types proved ahead of the extraction: what a body lowered from the syntax is given
// (`IlFunction.inferredTypes` is a pointer, and the lowerer fills the body's own record as
// it declares). A shared, never written dictionary.
val ilNoTypes: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()


// A lambda's parameter names, from the comma-separated `Params` attribute.
fun ilSplitParams(text: Str): List<Str> {
    var out: List<Str> = List<Str>()
    if (text.isEmpty()) {
        return out
    }
    var current: Str
    var i: Int = 0
    while (i < text.size()) {
        if (text[i] == ',') {
            out.append(current)
            current = Str()
            i++
            continue
        }
        current = current + text[i]
        i++
    }
    out.append(current)
    return out
}

// A lambda's body with a trailing expression rewritten to the `return` it stands for - the
// single-expression body, and the last statement of a multi-statement one (Kotlin's `{ ...;
// result }` tail; a bare name or an operation is not a statement the extractor could keep,
// and a call the extractor could keep would leave the closure without its result). A lambda
// the expected callable types as answering `Unit` keeps its single expression as a
// *statement*: a `return <void call>` is not a value the emitter can declare (`isUnitValue`
// sees the print/println shape, not an arbitrary void member call).
fun ilLambdaStatements(body: *List<AstXmlNode>, unitResult: Bool): List<AstXmlNode> {
    var out: List<AstXmlNode> = List<AstXmlNode>()
    var tail: Int = -1
    if (!unitResult && body.size() > 0) {
        val last: AstXmlNode = body[body.size() - 1]
        if (xmlKind(last) == AstNodeCategory.StmtExprStmt) {
            val expr: *AstXmlNode = xmlChildPtr(last, AstNodeKind.Expr)
            if (!xmlIsEmpty(expr)) {
                tail = body.size() - 1
            }
        }
    }
    if (tail < 0) {
        for (stmt in body) {
            out.append(stmt)
        }
        return out
    }
    val last: AstXmlNode = body[tail]
    val expr: *AstXmlNode = xmlChildPtr(last, AstNodeKind.Expr)
    var ret: AstXmlNode = linStmt(
        AstNodeCategory.StmtReturn, xmlLine(last),
        xmlColumn(last)
    )
    var value: AstXmlNode = expr
    value.name = AstNodeKind.Value
    xmlAddChild(ret, value)
    var i: Int = 0
    while (i < tail) {
        out.append(body[i])
        i++
    }
    out.append(ret)
    return out
}

// The type node of a frame slot, or empty when the extractor could not name it.
fun ilVarTypeNode(body: *IlBody, slot: Int): AstXmlNode {
    if (slot < 0 || slot >= body.vars.size()) {
        return xmlEmptyNode()
    }
    val typeIndex: Int = body.vars[slot].typeIndex
    if (typeIndex < 0 || typeIndex >= body.typeNodes.size()) {
        return xmlEmptyNode()
    }
    return body.typeNodes[typeIndex]
}

fun ilEmptyBody(): IlBody {
    return IlBody(
        "", 0, "", "", List<Str>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>(),
        List<IlVar>(), List<Str>(),
        List<IlMethod>(), List<Str>(), List<IlOp>(), List<Int>(), List<Int>(),
        Dictionary<Str, Str>(), Dictionary<Str, Str>(),
        Dictionary<Str, Int>(), Dictionary<Str, Int>(),
        List<Str>(), Dictionary<Str, Int>(), Dictionary<Str, Int>(), false
    )
}

fun ilEmptyUnit(): IlUnit {
    return IlUnit(ilEmptyBody(), List<IlBody>(), List<IlClosure>())
}

// The empty semantic context an extractor's cache starts as; `bodyContext` fills it in on
// first use, so only the "not built yet" flag is read before then.
fun ilEmptySemantics(): SemBody {
    return SemBody(
        xmlEmptyNode(), List<Str>(), xmlEmptyNode(), xmlEmptyNode(),
        List<Str>(), List<AstXmlNode>(), Dictionary<Str, AstXmlNode>()
    )
}


// The IL of one body the parser wrote: lowered from the syntax straight to ops, in one pass
// (LinearFormLower.kt) - the structured statements to labels, every value that is not one
// operation to a slot, a declaration typed as it is made, a name resolved through the body's
// scopes. `reserved` is what the emitter declares in the body's scope (its parameters,
// `self`).
fun ilLowerUnit(
    fn: *IlFunction, body: *List<AstXmlNode>, file: *Str, reserved: *List<Str>
): IlUnit {
    var unit: IlUnit = IlUnit(ilEmptyBody(), List<IlBody>(), List<IlClosure>())
    var counter: Int = 1
    var context: SemBody = ilEmptySemantics()
    var extractor: IlExtractor = ilNewExtractor(fn, *unit, *counter, *context, reserved)
    extractor.begin(file)
    val lowered: IlBody = extractor.loweredRun(body)
    unit.body = lowered
    return unit
}

// `--showLinearRepresentation`: the emitter forms the IL of every body and writes the dump
// to stderr (impl_specs/linear-il.md). Off unless the driver asks.
var ilShowFlag: Bool = false

fun ilShow(): Bool {
    return ilShowFlag
}

fun ilSetShow(value: Bool): Unit {
    ilShowFlag = value
}

// The type behind a `types` entry, when the extractor had the node.
fun ilTypeNode(body: *IlBody, index: Int): AstXmlNode {
    if (index < 0 || index >= body.typeNodes.size()) {
        return xmlEmptyNode()
    }
    return body.typeNodes[index]
}

// The declared type of a slot: the node a backend spells C++ from.
fun ilVarType(body: *IlBody, slot: Int): AstXmlNode {
    if (slot < 0 || slot >= body.vars.size()) {
        return xmlEmptyNode()
    }
    return ilTypeNode(body, body.vars[slot].typeIndex)
}

// One table of the dump: the label, then its entries separated by three spaces.
fun ilAppendTable(out: *Str, label: Str, entries: *List<Str>): Unit {
    if (entries.size() == 0) {
        return
    }
    out.appendStr(label)
    var first: Bool = true
    for (entry in entries) {
        if (!first) {
            out.appendStr("   ")
        }
        out.appendStr(entry)
        first = false
    }
    out.appendStr("\n")
}
