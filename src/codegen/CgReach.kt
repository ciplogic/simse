// CgReach.kt — The emitter's reach over the walked form (impl_specs/for-walk.md), with the
// walk on only: a fixpoint over the held units, collected before the body pass and again
// after the for-walk's plan; the planned definitions are replayed (`replayPlanned`) so the
// emitted file stands as without the walk. `reachAfterWalk` says what the second collection keeps.

package codegen
import compiler

import sema
import common
import linear


// The reach as the first `collectReach` left it, names and types. What joins it afterwards is
// kept by name through the second collection (`cgReachJoined`).
var cgReachAfterNames: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
var cgReachAfterTypes: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// The template's names no form makes any more: left out of the second collection.
var cgReachGone: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// The names a `for` template's machine is wrapped in (`iterValues`, `iter`), as the first
// collection met them.
var cgReachWrapNames: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// The machine classes the planned forms still build, by the class the destination of a wrap
// call is typed as.
var cgReachMachines: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// The wraps the second collection knows machine by machine: every call of the name stood
// in a planned declaration, and nothing else calls it. A wrap's prelude body is reached
// then by the machines still built (`reachesPreludeBody`), not by its name's family.
var cgReachPrecise: Dictionary<Str, Bool> = Dictionary<Str, Bool>()

// Whether the reach is being collected again (`collectReach` reads it): a template's call
// of a gone name is not reached, no literal is pooled (the string table was written from
// the first collection), and the counters stand.
var cgReachRecounting: Bool = false

// Set by the reach at an index of a plain name (`IlBody.spanIndexed`,
// src/linear/SpanHoistIl.kt): a prelude body's reach then reads the `Span` type as named for
// a *machine* on it (`spanMachineReached`, CgEmitType.kt) and nothing else. Not put in
// `referencedTypes` - the binding had the type in the syntax, and by that name every `Span`
// operator came along.
var cgSpanIndexed: Bool = false


// A count read from a table that may not have the name.
fun cgReachCount(table: *Dictionary<Str, Int>, name: *Str): Int {
    val at: *Int = table.getPtr(*name)
    if (at == null) {
        return 0
    }
    return *at
}

// A copy of `from`, keys only.
fun cgReachKeys(from: *Dictionary<Str, Bool>): Dictionary<Str, Bool> {
    var out: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    val keys: List<Str> = from.keys()
    for (*key in keys) {
        out.insert(*key, true)
    }
    return out
}

// Every key of `from` that `after` has not.
fun cgReachJoined(from: *Dictionary<Str, Bool>, after: *Dictionary<Str, Bool>): Dictionary<Str, Bool> {
    var out: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    val keys: List<Str> = from.keys()
    for (*key in keys) {
        if (!after.has(*key)) {
            out.insert(*key, true)
        }
    }
    return out
}

// Into `out`, every key of `from`.
fun cgReachUnion(out: *Dictionary<Str, Bool>, from: *Dictionary<Str, Bool>): Unit {
    val keys: List<Str> = from.keys()
    for (*key in keys) {
        out.insert(*key, true)
    }
}


// Right after the first reach (`collectReach`): what it computed, before the scans that join
// it. Only with the walk on, the one case a second collection can follow.
fun Emitter.reachAfterNames(): Unit {
    if (!ilForWalk()) {
        return
    }
    cgReachAfterNames = cgReachKeys(*this.referencedNames)
    cgReachAfterTypes = cgReachKeys(*this.referencedTypes)
}


// The planning stage: the program's ordinary definitions, written before any type is
// decided. Each one's writes are kept (`Sections` in its capture mode) and performed by
// `emitFunctions` at the function's place. Then the reach is asked of the forms
// (`reachAfterWalk`).
fun Emitter.planProgramBodies(facts: *SemFacts): Unit {
    if (!ilForWalk()) {
        return
    }
    // The wraps and steps of the declarations that are planned, by name.
    val plannedTemplates: Dictionary<Str, Int> = Dictionary<Str, Int>()
    this.ilCallsSeen = Dictionary<Str, Int>()
    ilForWalkPlanBegin()
    cgReachMachines = Dictionary<Str, Bool>()
    cgReachPrecise = Dictionary<Str, Bool>()
    this.planBodies = List<Str>()
    this.planNamed = List<List<CapturedWrite>>()
    var i: Int = 0
    while (i < this.functions.size()) {
        this.planBodies.append(Str())
        this.planNamed.append(List<CapturedWrite>())
        i++
    }
    // The context the phases after this one begin with is what it was: a definition sets
    // its own (`emitFunction`), and the last one's must not stand in for theirs.
    val savedFile: Str = this.curFile
    val savedPrelude: Bool = this.curPrelude
    val savedAt: Int = this.structAt
    val savedTypeParams: Dictionary<Str, Bool> = this.activeTypeParams
    val savedConstraints: Dictionary<Str, List<Str>> = this.activeConstraints
    val savedMachineIter: Bool = this.machineIter
    val savedMachineDecl: AstXmlNode = this.machineDecl
    var planned: Int = 0
    i = 0
    while (i < this.functions.size()) {
        val fn: *CgFn = *this.functions[i]
        if (this.planTakesDefinitionPath(fn)) {
            // The wraps and steps of the declaration's unit, as the reach took them off the
            // body it lowered: these must be the plan's.
            if (i < this.ilReachFacts.size()) {
                ilReachTemplates(*this.ilReachFacts[i], *plannedTemplates)
            }
            // As `emitFunctions` frames each function.
            this.curFile = fn.file
            this.curPrelude = fn.prelude
            this.structAt = i
            this.countingIlCalls = true
            this.sections.beginCapture()
            this.emitFunction(fn, false, facts)
            this.countingIlCalls = false
            if (this.failed) {
                return
            }
            this.planBodies[i] = this.sections.endCapture()
            this.planNamed[i] = this.sections.takeCaptured()
            planned++
        }
        i++
    }
    this.curFile = savedFile
    this.curPrelude = savedPrelude
    this.structAt = savedAt
    this.activeTypeParams = savedTypeParams
    this.activeConstraints = savedConstraints
    this.machineIter = savedMachineIter
    this.machineDecl = savedMachineDecl
    // Every body the plan takes has been walked: what a walk needs of the state class it
    // finds recorded now, or is refused (`ilForRefusal`).
    ilForWalkPlanEnd()
    if (diagOn("codegen")) {
        val plannedText: Str = planned.toString()
        val totalText: Str = this.functions.size().toString()
        diagTrace("codegen", `for-walk: @plannedText of @totalText function(s) planned`)
    }
    this.reachAfterWalk(*plannedTemplates, facts)
}

// Whether `emitFunction` reaches the ordinary definition path for `fn` (every early branch
// there is a refusal here: natives, union-generated members, `unInit`, bodyless). The
// flattened are planned - a suspending function as its body-pass forms (`run()`, factory,
// accessor), a yielding one as its factory with the machine run dry (`Emitter.emitYieldable`);
// a prelude body only where reached (`reachesPreludeBody`, asked again at replay); a prelude
// generator not at all - no form builds its machine, and its callees would be reached from a
// body not in the file.
fun Emitter.planTakesDefinitionPath(fn: *CgFn): Bool {
    if (fn.isNative || !fn.hasBody) {
        return false
    }
    if (fn.prelude && !this.reachesPreludeBody(fn)) {
        return false
    }
    val decl: *AstXmlNode = *fn.decl
    if (xmlAttr(decl, AstNodeAttributeKind.IsUnionGenerated) == "true") {
        return false
    }
    if (!xmlIsEmpty(fn.receiver) && fn.name == "unInit") {
        return false
    }
    val returnNode: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.ReturnType)
    val yielding: Bool = !xmlIsEmpty(returnNode) && xmlKind(returnNode) == AstNodeCategory.TypeYield
    // Planned dry, a prelude generator's machine counts its calls for the plan (`size`,
    // `simse_lenOf` in `task-chain`) though the walk leaves no form building it: the wrap is
    // gone, the machine is never written, and its callees' bodies would be.
    return !yielding || !fn.prelude
}

// Whether the for-walk left the field `field` of the class `className` dead: a loop of the
// class's body was rewritten, and the machine it kept in that field is built no more. Read
// where the class is written, on the prototype pass - a task's struct, a machine's class -
// which stands after the plan. False with the walk off, the record being empty then.
fun Emitter.cgWalkedFieldDead(className: *Str, field: Str): Bool {
    return ilForWalkDeadFields.has(*className + "|" + field)
}

// Whether the for-walk keeps a counter in the field `field` of the class `className`: a
// value-form loop of the class's body holds a yield, and its counter is kept there across
// it, in the field its machine went into - dead as a machine's. Read where the class is
// written, on the prototype pass, which writes the field an `Int` there.
fun Emitter.cgWalkedCounterField(className: *Str, field: Str): Bool {
    return ilForWalkCounterFields.has(*className + "|" + field)
}

// The `for` template's calls a unit's facts hold - its wraps and its steps, by name - into
// `counts`: the two the reach counted, found by the lowerer's stamps.
fun ilReachTemplates(record: *IlReachFacts, counts: *Dictionary<Str, Int>): Unit {
    for (*name in record.wraps.keys()) {
        ilReachAdd(counts, *name, ilReachCount(*record.wraps, name))
    }
    for (*name in record.steps.keys()) {
        ilReachAdd(counts, *name, ilReachCount(*record.steps, name))
    }
}

// Performs a planned definition's writes where the definition pass stands: the named ones
// in the order they were made, then its own text.
fun Emitter.replayPlanned(i: Int): Unit {
    for (*write in this.planNamed[i]) {
        this.sections.appendTo(*write.name, write.text)
    }
    this.sections.appendText(this.planBodies[i])
}

// The reach again, from the forms: a template's name is gone when nothing makes it any more
// (outside-the-plan, in-the-planned-forms and other calls all zero); a kept wrap is known per
// machine when every call stood in a planned declaration. Collected again with the forms'
// calls as seeds (names the first collection had); what joined after it is put back.
fun Emitter.reachAfterWalk(plannedTemplates: *Dictionary<Str, Int>, facts: *SemFacts): Unit {
    val keptNames: Dictionary<Str, Bool> = cgReachJoined(*this.referencedNames, *cgReachAfterNames)
    val keptTypes: Dictionary<Str, Bool> = cgReachJoined(*this.referencedTypes, *cgReachAfterTypes)
    cgReachGone = Dictionary<Str, Bool>()
    cgReachPrecise = Dictionary<Str, Bool>()
    for (*name in this.forTemplateCalls.keys()) {
        val nameText: Str = *name
        val outside: Int = cgReachCount(*this.forTemplateCalls, name)
            - cgReachCount(plannedTemplates, name)
        val inForms: Int = cgReachCount(*this.ilCallsSeen, name)
        val other: Int = cgReachCount(*this.forOtherCalls, name)
        if (outside + inForms + other <= 0) {
            cgReachGone.insert(nameText, true)
        } else {
            if (cgReachWrapNames.has(nameText) && outside + other <= 0) {
                cgReachPrecise.insert(nameText, true)
            }
        }
        if (diagOn("codegen")) {
            val outsideText: Str = outside.toString()
            val inFormsText: Str = inForms.toString()
            val otherText: Str = other.toString()
            var verdict: Str = "kept by name"
            if (cgReachGone.has(nameText)) {
                verdict = "gone"
            } else {
                if (cgReachPrecise.has(nameText)) {
                    verdict = "kept per machine"
                }
            }
            diagTrace(
                "codegen",
                `for-walk: '@nameText' - @outsideText outside the plan, @inFormsText in the planned forms, @otherText other - @verdict`
            )
        }
    }
    if (cgReachGone.size() == 0 && cgReachPrecise.size() == 0) {
        // Nothing is gone and no wrap is known per machine: the first collection stands.
        return
    }
    this.referencedNames = Dictionary<Str, Bool>()
    val called: List<Str> = this.ilCallsSeen.keys()
    var seeds: Int = 0
    for (*name in called) {
        // A name a declaration answers, and the first collection reached: a call through a
        // function value is recorded under the slot's own name, and a slot is nobody's callee
        // to reach; a name the forms call and the program never did is spelled inline.
        if (!cgReachGone.has(*name) && cgReachAfterNames.has(*name) && this.functionsByName.has(*name)) {
            this.referencedNames.insert(*name, true)
            seeds++
        }
    }
    this.referencedTypes = Dictionary<Str, Bool>()
    cgReachRecounting = true
    this.collectReach(facts)
    cgReachRecounting = false
    cgReachUnion(*this.referencedNames, *keptNames)
    cgReachUnion(*this.referencedTypes, *keptTypes)
    if (diagOn("codegen")) {
        val namesText: Str = this.referencedNames.size().toString()
        val typesText: Str = this.referencedTypes.size().toString()
        val goneText: Str = cgReachGone.size().toString()
        val preciseText: Str = cgReachPrecise.size().toString()
        val seedsText: Str = seeds.toString()
        diagTrace(
            "codegen",
            `for-walk: the reach again without @goneText name(s), @preciseText wrap(s) per machine, @seedsText seed(s): @namesText name(s), @typesText type(s)`
        )
        val machines: List<Str> = cgReachMachines.keys()
        for (*machine in machines) {
            val machineText: Str = *machine
            diagTrace("codegen", `for-walk: the planned forms still build '@machineText'`)
        }
    }
}
