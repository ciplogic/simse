// IlEscapeScan.kt
//
// The codegen side of the escape (retention) analysis (`linear/EscapeIl.kt`): gathers the
// declaration facts and the held units' scans (`Emitter.ilHeldUnits`, `ilHeldMachines`,
// `ilHeldTasks`) for every function, then hands them to the fixpoint. Runs after the reach
// lowered every body (`collectReach`, `CgTask.run`) and the task scan the suspending ones,
// where every emitted body has been lowered once and the held form is still the lowering's
// own (no optimizer pass has touched it).

package codegen

import compiler

import common
import linear
import parser

// One function's input from the declaration and the held unit. A body-less declaration
// (native, union-generated accessor) votes only by its mark; a prelude body the reach left
// unlowered has no held unit and votes Unknown.
fun Emitter.ilEscapeInput(i: Int): EpInput {
    val fn: *CgFn = *this.functions[i]
    val decl: *AstXmlNode = *fn.decl
    val name: Str = fn.name
    var typeParams: List<Str> = List<Str>()
    for (*tp in xmlChildren(decl, AstNodeKind.TypeParam)) {
        typeParams.append(xmlAttr(tp, AstNodeAttributeKind.Name))
    }
    val generated: Bool = xmlAttr(decl, AstNodeAttributeKind.IsUnionGenerated) == "true"
    val bodyNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Body)
    val voteByMark: Bool = xmlIsEmpty(bodyNode)
    val trusted: Bool = generated || bpMarked(decl)
    var names: List<Str> = List<Str>()
    var handles: List<Bool> = List<Bool>()
    if (generated) {
        // A `union class`'s generated accessor: the receiver is implicit (the tree writes no
        // receiver child), and the shape is the compiler's own - it never stores it.
        names.append("this")
        handles.append(false)
    } else {
        // An extension receiver is a `Receiver` child; a class method has none and its
        // receiver *is* its class (`this` in the body). Both are index 0, as the IL spells a
        // `Method` call. An explicit-`this` declaration carries it as a `Param` instead and
        // needs no prepend.
        val recv: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Receiver)
        if (!xmlIsEmpty(recv)) {
            names.append("this")
            handles.append(epHandleType(recv, typeParams))
        } else if (fn.isMethod) {
            names.append("this")
            handles.append(false)
        }
        for (*param in xmlChildren(decl, AstNodeKind.Param)) {
            names.append(xmlAttr(param, AstNodeAttributeKind.Name))
            handles.append(epHandleType(xmlChildPtr(param, AstNodeKind.Type), typeParams))
        }
    }

    // The held unit: a plain body/destructor is `ilHeldUnits[fi]`; a task or a machine keeps
    // its whole lowering in `ilHeldTasks`/`ilHeldMachines`, whose frame starts with the
    // instance's own `self` (slot 0), shifting every declared parameter's tree index by one.
    var held: *IlHeldUnit = null
    if (i >= 0 && i < this.ilHeldUnits.size()) {
        held = *this.ilHeldUnits[i]
    }
    val machineMade: *IlMachineMade = this.ilHeldMachines.getPtr(i)
    val taskMade: *CgTaskLowered = this.ilHeldTasks.getPtr(i)
    var scanned: Bool = false
    var machine: Bool = false
    var shift: Int = 0
    var unitPtr: *IlUnit = null
    if (held != null && held.ready) {
        unitPtr = * held . unit
                scanned = true
    } else if (machineMade != null) {
        unitPtr = * machineMade . unit
                machine = true
        shift = 1
        scanned = true
    } else if (taskMade != null) {
        unitPtr = * taskMade . made . unit
                shift = 1
        scanned = true
    }
    var scan: EpUnitScan = EpUnitScan(Dictionary<Int, Bool>(), List<EpEventIl>())
    if (scanned) {
        var slots: Dictionary<Int, Int> = Dictionary<Int, Int>()
        val body: *IlBody = *unitPtr.body
        var s: Int = 0
        while (s < body.vars.size()) {
            if (body.vars[s].kind == IlVarKind.Argument) {
                val tree: Int = s - shift
                if (tree >= 0 && tree < names.size()) {
                    slots.insert(s, tree)
                }
            }
            s++
        }
        scan = epScanUnit(unitPtr, slots, handles, names, machine)
    }
    return EpInput(name, names.size(), handles, trusted, voteByMark, scanned, scan)
}

// The whole-program escape analysis on the form, then its report (`--showEscape` /
// `--diagnostics escape`): called once per program, after every body is lowered.
fun Emitter.ilEscapeScan(): Unit {
    var inputs: List<EpInput> = List<EpInput>()
    var i: Int = 0
    while (i < this.functions.size()) {
        val fn: *CgFn = *this.functions[i]
        if (fn.name != "main") {
            inputs.append(this.ilEscapeInput(i))
        }
        i++
    }
    epBuildFromInputs(inputs)
    if (epShow() || diagOn("escape")) {
        val lines: List<Str> = epReportLines()
        for (*line in lines) {
            eprintln(*line)
        }
    }
}
