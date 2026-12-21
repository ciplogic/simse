// Codegen.kt
//
// The C++ emitter: the AstXmlNode AST (impl_specs/ast-xmlnode.md) goes in, one
// amalgamated translation unit comes out. An empty type node means "no/unknown
// type".

package codegen

import compiler

import sema
import common
import linear
import optimizations
import profiling
import resources

// One parsed input. `prelude` inputs are collected but emitted only when they carry a
// body (the RTL's declarations are natives, whose C++ is the header's).
data class CgInput(
    var fileName: Str,

    var module: AstXmlNode,
    var prelude: Bool
)

// A function/method to emit, with its receiver type (empty for plain functions).
// `package` picks the emitted-symbol prefix: `ns<index>_`, or none for `rtl`.
data class CgFn(
    var decl: AstXmlNode,

    var receiver: AstXmlNode,
    var file: Str,
    var templateParams: List<Str>,
    var prelude: Bool,
    var packageName: Str,
    var isMethod: Bool,

    // Read *once* at collection, not walked from the node on every lookup walk (every
    // call site tests these three on each candidate): a declaration does not change
    // while emission reads it.
    var name: Str,
    var isNative: Bool,
    var hasBody: Bool,

    // The `data` modifier: the writer's claim that the function is pure (no side effects,
    // the result a function of its arguments). `pureCallees` collects those names.
    var isPure: Bool,

    // The non-receiver parameter count, read once like the flags above: two same-name extensions
    // of one receiver (the `initByValue` pair) are told apart by arity.
    var paramCount: Int,

    // A machine class is named after its creating function, so two yielding overloads of one
    // name would claim one class. When that happens the parameter types are appended
    // (`semMachineParamSuffix`), and `emitFunction` and `semMachineType` both read this field
    // so the class the slot spells is the struct the factory defines. Empty when unique.
    var machineSuffix: Str
)

// A body's name in its file, for the report of a lowering that does not settle
// (`linUnsettled`, src/linear/Linear.kt): a line on its own finds nothing in a program of
// many files. The caller spells the name, since one declaration lowers as more than one
// body - a fresh-handle twin, a destructor.
fun cgLowerWhere(fn: *CgFn, name: *Str): Str {
    val fileText: Str = fn.file
    return `@name in @fileText`
}

// A `native fun` declaration to emit once at the top (and call by symbol).
data class CgNativeDecl(
    var decl: AstXmlNode,

    var file: Str,
    var symbol: Str,
    var prelude: Bool
)

// An explicit-`this` native extension; the receiver pattern selects the overload.
data class CgNativeExt(
    var symbol: Str,

    var receiver: AstXmlNode,
    var returnType: AstXmlNode,
    var typeParams: List<Str>,
    // The number of non-receiver arguments, so two overloads of one name resolve by arity.
    var argCount: Int
)

// A file-level static (`Var`, specs/statics.md): storage plus an optional
// initializer, emitted under its package's prefix like any other declaration.
data class CgStatic(
    var decl: AstXmlNode,

    var packageName: Str,
    var file: Str,
    // A prelude static (`var` in `src/rtl/*.kt`): collected like a program's - the rules
    // type it the same - but its storage and initializer are emitted only when reached
    // (`Emitter.staticReached`), the rule a prelude body follows.
    var prelude: Bool
)


// How a name's storage is reached, for `.` vs `->`, `*x` vs `x.get()`, `copy`.
enum class NameKind { Value, Shared, Pointer }

// Reads the parts only; each is appended through the borrow the pointer `for` hands
// out (`appendStrPtr`), so no element is copied. A one-byte separator keeps its own
// path; everything else is `common.joinStrs`.
fun cgJoin(parts: *List<Str>, separator: *Str): Str {
    if (separator.size() == 1) {
        return cgJoinChar(parts, separator[0])
    }
    return joinStrs(parts, separator)
}

// A receiver argument followed by the call's own arguments, comma-separated, and the
// receiver alone when there are none. The receiver is a prefix rather than an element,
// so it cannot just be prepended to the list `cgJoin` takes.
fun cgReceiverArgs(receiver: Str, args: *List<Str>): Str {
    if (args.size() == 0) {
        return receiver
    }
    val cgJoinText: Str = cgJoin(args, ", ")
    return `@receiver, @cgJoinText`
}

fun cgJoinChar(parts: *List<Str>, separator: Char): Str {
    var out: Str = ""
    if (parts.size() == 0) {
        return out
    }
    out.reserve(cgJoinLength(parts, 1))
    var first: Bool = true
    for (*part in parts) {
        if (!first) {
            out.append(separator)
        }
        out.appendStrPtr(part)
        first = false
    }
    return out
}

fun cgJoinLength(parts: *List<Str>, separatorLen: Int): Int {
    val count: Int = parts.size()
    var len: Int = 0
    if (count > 1) {
        len = separatorLen * (count - 1)
    }
    for (*part in parts) {
        len += part.size()
    }
    return len
}

fun cgIndent(level: Int): Str {
    var out: Str = ""
    out.reserve(level * 4)
    var i: Int = 0
    while (i < level) {
        out.appendStr("    ")
        i++
    }
    return out
}

// The RTL type-name list lives with the semantics that share it: `semIsRtlTypeName`
// (sema/TypeInfer.kt).

// One argument of a `@SmGen` attribute, from the comma-joined `GeneratorArgs`; an index
// outside the list is the empty string.
fun cgGeneratorArg(args: *Str, index: Int): Str {
    if (args.size() == 0 || index < 0) {
        return ""
    }
    val parts: List<Str> = args.split(",")
    if (index >= parts.size()) {
        return ""
    }
    return parts[index]
}

// Binary operator precedence for wrapping. The levels are the shared table
// (`common.opPrecedenceRank`), and `11`/`12` are the unary and postfix positions (at or
// above one needs no parentheses); the parser's `binaryBindingPower` reads the same table.
fun cgPrecedence(e: *AstXmlNode): Int {
    if (xmlKind(e) == AstNodeCategory.ExprBinary) {
        val rank: Int = opPrecedenceRank(xmlAttr(e, AstNodeAttributeKind.Op))
        if (rank < 0) {
            return 1
        }
        return rank
    }
    val kind: AstNodeCategory = xmlKind(e)
    when (kind) {
        AstNodeCategory.ExprUnary, AstNodeCategory.ExprDeref, AstNodeCategory.ExprCopy -> {
            return 11
        }

        AstNodeCategory.ExprRef, AstNodeCategory.ExprCall, AstNodeCategory.ExprIndex,
        AstNodeCategory.ExprMember -> {
            return 12
        }
    }
    return 13
}

// Whether a top-level `main` takes the argv form: a single `List<Str>` parameter.
fun cgIsMainArgs(decl: *AstXmlNode): Bool {
    val params: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Param)
    if (params.size() != 1) {
        return false
    }
    val paramType: *AstXmlNode = xmlChildPtr(params[0], AstNodeKind.Type)
    if (xmlIsEmpty(paramType)) {
        return false
    }
    if (xmlKind(paramType) != AstNodeCategory.TypeGeneric || xmlAttr(
            paramType,
            AstNodeAttributeKind.Name
        ) != "List"
    ) {
        return false
    }
    val args: List<AstXmlNode> = xmlChildren(paramType, AstNodeKind.TypeArg)
    if (args.size() != 1) {
        return false
    }
    return xmlKind(args[0]) == AstNodeCategory.TypeNamed && xmlAttr(args[0], AstNodeAttributeKind.Name) == "Str"
}

data class Emitter(
    var inputs: List<CgInput>,

// The resources the program carries, each key and value already spelled as the C++ literal
// holding its bytes (`resources.resStoredLiterals`, which owns the escape rules); a
// compile-only (`!`) section is absent. A list of `Str` rather than the entries, to stay
// ahead of the resources package's own types in file order (`CgStringTable.kt`).
    var resourceStored: List<Str>,

    var sections: *Sections,
    var failed: Bool,
    var error: Str,
    var curFile: Str,
    var curPrelude: Bool,

// The names the program calls, for the prelude rule in `emitFunctions`.
    var referencedNames: Dictionary<Str, Bool>,

// The types that declare an `initByValue` extension: a construction of one reaches that
// convention, which the AST walk records (the setter call is the lowering's, not the AST's).
    var initByValueTypes: Dictionary<Str, Bool>,

// The program's string literals; the walk below pools them (CgStringTable.kt).
    var literals: StringTable,

// The types the program names, for the prelude rule's per-container part: an `iter` per
// container, and a program that iterates one should not carry the others' machines.
    var referencedTypes: Dictionary<Str, Bool>,
    var types: Dictionary<Str, AstXmlNode>,
    var enumNames: Dictionary<Str, Bool>,
    var dataClassNames: Dictionary<Str, Bool>,
    var functions: List<CgFn>,

// Indices into `functions` per collected name, in list order: every resolution walk
// (`findFunction`, `memberCallReturn`, `findExtensionFn`, ...) scans for one name, so
// the walk starts at that name's declarations instead of the whole list.
    var functionsByName: Dictionary<Str, List<Int>>,

// The plain-function resolution tables, filled as declarations are collected
// (`addFunction`): `plainFunctionNames` holds every non-native function's name and
// `functionPackages` the package of the first non-native, non-method one. Lookups that
// used to walk every collected function per call site read these instead.
    var plainFunctionNames: Dictionary<Str, Bool>,
    var functionPackages: Dictionary<Str, Str>,
    var receiverFnNames: Dictionary<Str, Bool>,

// The names of functions whose receiver is a machine *pattern* (`fun ..*T.select<T, U>`):
// their calls spell explicit template arguments, so the call site tests this before any
// binding walk (`attachMachineCallArgs`).
    var machineReceiverFnNames: Dictionary<Str, Bool>,
    var nativeDecls: List<CgNativeDecl>,

// The two tables a generator's answer is registered in (impl_specs/generators.md; the
// pass lives in `src/compiler`).
    var nativeSymbols: Dictionary<Str, Str>,
    var nativeExtensions: Dictionary<Str, List<CgNativeExt>>,
    var activeTypeParams: Dictionary<Str, Bool>,
    var nameKinds: Dictionary<Str, NameKind>,
    var localTypes: Dictionary<Str, AstXmlNode>,
    // The locals the reach walk has seen declared (`collectNames`): `localTypes` is
    // seeded per body at emission, after the walk has run, so a comparison's operand
    // type is answered from here (`CgEmitType.kt`'s binary rule). Over-approximation is
    // the safe direction - the walk decides whether a prelude operator may be needed.
    var reachLocalTypes: Dictionary<Str, AstXmlNode>,
    var selfKind: NameKind,
    var selfType: AstXmlNode,
    var curReturnType: AstXmlNode,
    // The out-parameter ABI (`CgCore.kt`'s sret set, `CgEmitFn.kt`'s signature): a
    // function whose every declaration returns a heavy value by value is emitted as
    // `void f(T* _sm_out, ...)`, its `return e;` as `*_sm_out = e; return;`, and a call
    // with a destination as `f(&dst, ...)` - the value is written where it is going to
    // live, never copied across the boundary. The set is keyed by the *qualified* C++ name
    // (`qualify(package, name)`), the name a call's method table carries. Empty string
    // while a non-sret body is emitted.
    var sretFns: Dictionary<Str, Bool>,
    // The same names' return-type text, for the scratch a dropped-value statement call
    // declares (the method table carries no return type for a dst-less call).
    var sretRets: Dictionary<Str, Str>,
    var curSretOut: Str,
    // The fresh-handle functions with a value twin (`CgCore.collectFreshHandles`): keyed
    // `pkg|name`, the pair the promotion pass reads - the twin's own sret registration is
    // keyed the way every sret name is. A call the promotion rewrites resolves the twin
    // through it; every other call keeps the authored `Ref<T>` ABI.
    var freshHandles: Dictionary<Str, Bool>,
    // "_sm_out" while a fresh-handle twin's body is being emitted (its returns store the
    // construction into the caller's storage and answer plain), "" otherwise.
    var curTwinOut: Str,
    var nsPrefixes: Dictionary<Str, Str>,
    var typePackages: Dictionary<Str, Str>,
    var statics: List<CgStatic>,
    var staticsByName: Dictionary<Str, CgStatic>,

// The closure classes this unit constructs and the C++ type each prints as (a generic
// owner's class is a template, so the text carries its arguments); versus the ones
// already written out: a closure is emitted once, into the `closures` section.
    var closureTypes: Dictionary<Str, Str>,
    var emittedClosures: Dictionary<Str, Bool>,
    var emittedYieldables: Dictionary<Str, Bool>,

// The decl of the machine being emitted (the last one registered): the extractor needs it
// as the class `this` is an instance of.
    var machineDecl: AstXmlNode,

// Why an instruction could not be expressed: set where the attempt gives up, read by the
// caller that turns it into a reason line.
    var ilWhy: Str,

// Inside a closure class's method (or a machine's): the receiver is C++'s `this`,
// because a member function has no `self` parameter.
    var inClosureMethod: Bool,

// The measured bodies' names, in the index order the profiler's constant table uses, and
// the memo that hands each name its index (`--profile`; empty when the flag is off).
    var profNames: List<Str>,
    var profNameIndex: Dictionary<Str, Int>,

// The callees whose repeated call the reuse pass may merge (`linear/ReusePure.kt`): the
// names of functions declared `data` (pure), filled as the declarations are collected. The
// length accessors are declarations too (`size`/`count`, src/rtl/rtl.kt), so nothing is
// listed here by hand. Keyed by *name*: a `data` mark is a promise, and a call is folded
// only between two calls naming the same callee and the same argument.
    var pureCallees: Dictionary<Str, Bool>,

// The coloring pass's result (impl_specs/async.md): the names that can suspend, each to the type
// a call to it answers (an empty node for `Unit`). A call whose callee is here is a suspension,
// and the `suspend` lowering turns the body holding it into a task. Keyed by the *plain* name a
// call spells: a member call colors apart (`asyncMemberColored`), the cut that keeps a program's
// `suspend fun at` off the prelude's `Span<T>.at`.
    var asyncFns: Dictionary<Str, AstXmlNode>,

// The member spelling's colors (sema/Async.kt): a method or an extension whose body reaches a
// suspension, by its bare name. No task lowers for one - a `suspend` extension is refused by the
// parser and a method by `emitTask` - so this table is the ownership test's and the refusal's
// alone.
    var asyncMemberColored: Dictionary<Str, Bool>,

// Inside a function whose receiver is a machine *pattern* (`fun ..*T.select<T, U>(...)`):
// the machine's C++ class is a template parameter (`_SmIter`), because the class is the
// caller's and no declaration can name it (`type`'s TypeYield case, `impl_specs/yield.md`).
    var machineIter: Bool,

// The declaration of the function whose body is being emitted: `fail` falls back to it
// when the node it is given carries no position (an IL-reconstructed call site, say).
    var curDecl: AstXmlNode,

// The `protocol` declarations, by protocol name (collected in `collect`), and each one's
// package, which prefixes its dispatch overload set (`CgProtocol.kt`).
    var protocols: Dictionary<Str, AstXmlNode>,
    var protocolPackages: Dictionary<Str, Str>,

// The `when T: P` constraints of the function whose body is being emitted: each of its type
// parameters to the protocols it must satisfy. A member call on such a parameter whose name
// one of the protocols declares is written against that protocol's dispatch set.
    var activeConstraints: Dictionary<Str, List<Str>>,

// The dispatch signatures already written this pass, so two implementations that emit one
// shape write it once (a C++ redefinition otherwise).
    var emittedProtocols: Dictionary<Str, Bool>,

// `data class Derived(...) : Base`: every derived class's base by name (collected in
// `collect`). The relation is read through `sema.Inherit.kt`, which flattens it into the
// field list and decides the value/pointer conversions a subtype needs.
    var typeBases: Dictionary<Str, Str>,

// The position of the op being emitted: the reconstructors stamp it on every node they
// build, so a failure inside the spelling names the statement, not the declaration being
// emitted (`impl_specs/linear-form-plan.md`, step 2). Zero between bodies.
    var ilAtLine: Int,
    var ilAtCol: Int,

// The refusal the IL already positioned (`ilUnsupportedFailure`): `ilEmitOpsChecked`
// saves and restores `failed`/`error` around the emit, so a refusal that fired inside it
// travels here, and `emitBodyAt` - which would otherwise re-fail at the declaration -
// reads it. Empty when none.
    var ilRefusalError: Str,

// The prototype pass's struct order (`emitFunctions`, `structWaits`): a struct names by
// value the machine classes its fields hold, and C++ wants each defined first. A struct
// whose machine a *later* function writes waits for it. The waiting functions' indices, in
// function order; the machine classes the pass writes, by name; the function being written;
// whether its struct asked to wait; and whether the pass is writing its remainder, when
// nothing more comes and what is left is written as it stands.
    var waitingStructs: List<Int>,
    var machineClasses: Dictionary<Str, Bool>,
    var structAt: Int,
    var structWaiting: Bool,
    var structsFinal: Bool,

// The suspending functions whose factory the program spells itself (`tasksSpawn(sizeOfTask(s))`:
// `collectProgramNames` has the name before any rewrite does), by name. Such a factory has a
// twin that takes the borrowed containers by value, for a spawned child - which is parentless,
// so what it reads has to be its own (`emitTaskTwin`). An awaited call never spells the
// factory, and is emitted as it always was.
    var taskTwins: Dictionary<Str, Bool>,

// The planning stage's captures (`planProgramBodies`, CgReach.kt): one entry per collected
// function, in `functions` order. A function that takes the ordinary definition path has its
// definition here - `planBodies` what it wrote to the current section, `planNamed` its
// writes to named sections, in the order it made them - and every other entry is empty.
// The bodies pass performs them at the function's place and emits the others as before.
    var planBodies: List<Str>,
    var planNamed: List<List<CapturedWrite>>,

// The for-walk's reach counters (`collectNames`, CgEmitType.kt; read by `CgReach.kt`), by
// callee name and filled with the walk on only: the calls that are a `for` template's own
// - the machine's wrap and the step - and every other call the reach walk sees (a bare name
// in an argument position counts there too). Both start empty with `collectProgramNames`
// and fill over its module walks and its prelude-body closure.
    var forTemplateCalls: Dictionary<Str, Int>,
    var forOtherCalls: Dictionary<Str, Int>,

// The calls the planned forms' IL still makes (`ilCountUnitCallsTo`, ForWalkIl.kt), by
// callee name, filled only while `countingIlCalls` is on.
    var ilCallsSeen: Dictionary<Str, Int>,
    var countingIlCalls: Bool
) {
}

fun newEmitter(inputs: *List<CgInput>, resourceStored: *List<Str>): Emitter {
    return Emitter(
        inputs,
        resourceStored,
        sourceGenSink(),
        false,
        "",
        "",
        false,
        Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(),
        StringTable(List<Str>(), Dictionary<Str, Int>()),
        Dictionary<Str, Bool>(),
        Dictionary<Str, AstXmlNode>(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(),
        List<CgFn>(),
        Dictionary<Str, List<Int>>(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, Str>(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(),
        List<CgNativeDecl>(),
        Dictionary<Str, Str>(),
        Dictionary<Str, List<CgNativeExt>>(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, NameKind>(),
        Dictionary<Str, AstXmlNode>(),
        Dictionary<Str, AstXmlNode>(),
        NameKind.Value,
        xmlEmptyNode(),
        xmlEmptyNode(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, Str>(),
        "",
        Dictionary<Str, Bool>(),
        "",
        Dictionary<Str, Str>(),
        Dictionary<Str, Str>(),
        List<CgStatic>(),
        Dictionary<Str, CgStatic>(),
        Dictionary<Str, Str>(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, Bool>(),
        xmlEmptyNode(),
        "",
        false,
        List<Str>(),
        Dictionary<Str, Int>(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, AstXmlNode>(),
        Dictionary<Str, Bool>(),
        false,
        xmlEmptyNode(),
        Dictionary<Str, AstXmlNode>(),
        Dictionary<Str, Str>(),
        Dictionary<Str, List<Str>>(),
        Dictionary<Str, Bool>(),
        Dictionary<Str, Str>(),
        0,
        0,
        "",
        List<Int>(),
        Dictionary<Str, Bool>(),
        0,
        false,
        false,
        Dictionary<Str, Bool>(),
        List<Str>(),
        List<List<CapturedWrite>>(),
        Dictionary<Str, Int>(),
        Dictionary<Str, Int>(),
        Dictionary<Str, Int>(),
        false
    )
}

// Amalgamates every input into one translation unit, byte-identical for identical inputs; on
// failure the error is formatted "<file>:<line>:<col>: <message>".
//
// `resourceStored` is what the program carries from its `_res.md` files
// (`resources.resStoredLiterals`, specs/resources.md), already spelled as the C++ literal that
// holds its bytes, in the order the files were read.
fun emitProgram(inputs: *List<CgInput>, resourceStored: *List<Str>): Res<Str> {
    var emitter: Emitter = newEmitter(inputs, resourceStored)
    return emitter.run()
}
