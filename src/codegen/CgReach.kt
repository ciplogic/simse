// CgReach.kt
//
// The emitter's reach over the walked form (impl_specs/for-walk.md; the linear-form plan's
// step 9). Extension methods on `Emitter` (Codegen.kt); the state is one compilation's, and
// under `--for-walk` only: with the walk off nothing here runs.
//
// The reach is a fixpoint over the program's *syntax* (`collectProgramNames`,
// CgEmitType.kt), and it runs before the body pass - where the for-walk is. A `for` the walk
// rewrites builds no machine, but the syntax still spells the template the parser made: the
// machine's wrap (`<source>.iterValues()`, `.iter()` for the pointer form) and the step
// (`tryAdvance`). So the name stayed reached, a name reaches its whole family
// (`reachesPreludeBody`), and the prelude bodies of that name stayed in the file, with the
// machine classes their signatures name.
//
// The program's ordinary definitions are therefore written before anything depends on the
// reach - before the types are decided - and what they write is kept, not performed
// (`planProgramBodies`): `emitFunctions` performs it where the definition pass stands
// (`replayPlanned`), so the file is the one it was. The forms are then known, and the reach
// is collected again (`reachAfterWalk`):
//
// - a template's name that nothing makes any more is left out: every wrap and step of it
//   stood in a planned declaration, no planned form's IL still calls it, and no other syntax
//   does. A prelude body reached only through it goes with it, and its machine's class;
// - a wrap that stays is known machine by machine when every call of it stood in a planned
//   declaration and nothing else calls it: the planned forms still build its machines, each
//   the type of the wrap call's destination, and a wrap's prelude body is reached by the
//   machine it builds (`reachesPreludeBody`) - not by its name's family, which kept `Range`'s
//   machine for a refused loop over a span;
// - what the planned forms' IL calls is a seed of the collection, as the program's syntax
//   is - each a name a declaration answers *and the first collection had*: the walk spells a
//   callee of its own (`atPtr`) that no syntax names, and that was reached before only
//   through a machine's body, which the second collection no longer reads. A name the forms
//   call that the first collection never had is not the program's - the emitter spells it
//   inline where it stands (`size`, `simse_lenOf`) - and seeded, it would emit a body nothing
//   calls;
// - what had joined the reach after the first collection is kept. The concat trio's scan
//   and the coloring run once (the scan pools literals, the coloring appends the task
//   runtime's functions to the emission list), and what the planned emission reached is the
//   program's own.
//
// Planned too are the bodies the flattening made (`impl_specs/for-walk.md`, "A generator's and
// a task's bodies in the plan"): a task's `run()`, factory and accessor, and a generator's
// factory with its machine run dry for the walk and the calls. The state object's field a
// walked loop's machine went into is left dead, and recorded (`ilForWalkDeadFields`), so the
// prototype pass leaves it out of the class it writes.
//
// What stays is said in `impl_specs/for-walk.md`: a step is kept whole while one loop the
// walk refused makes it, and the loops of what is not planned - file-level initializers,
// destructors - keep theirs.

package codegen
import compiler

import sema
import common
import linear


// The reach as the first `collectProgramNames` left it, names and types. What joins it
// afterwards is kept by name through the second collection (`cgReachJoined`).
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

// Whether the reach is being collected again (`collectNames` reads it): a template's call
// of a gone name is not reached, no literal is pooled (the string table was written from
// the first collection), and the counters stand.
var cgReachRecounting: Bool = false

// Set while the first collection returns to a prelude body it has already counted
// (`collectProgramNames`): its rounds are for the names, and a template's call is counted
// per declaration - the plan's unit (`reachAfterWalk`) - so a body's stands from its first.
var cgReachHoldCount: Bool = false

// Set at a machine declaration whose initializer is a call, and read at the next call node
// the reach walk meets: the declaration's only child that can be one, so it is the wrap.
// `collectNames` decides by it whether a call is the template's own.
var cgForWrapNext: Bool = false

// Set by the reach walk under `--span-hoist` at an index of a plain name - a loop of the
// kind the binding on the form may take (src/linear/SpanHoistIl.kt): the two rules of a
// prelude body's reach then read the `Span` type as named for a *machine* on it
// (`spanMachineReached`, CgEmitType.kt) and for nothing else. The type is not put in
// `referencedTypes`: the tree's binding had it in the syntax, and by that name every
// operator of the `Span` came along, and the sections their names carry.
var cgSpanIndexed: Bool = false


// A `for` template's machine declaration (`ForTemplate = "machine"`, ParserStmt.parseFor).
// The attribute is asked only of a var declaration, the one kind that carries it as its own.
fun cgForMachineDecl(node: *AstXmlNode): Bool {
    return xmlKind(node) == AstNodeCategory.StmtVarDecl
        && xmlAttr(node, AstNodeAttributeKind.ForTemplate) == "machine"
}

// The template's step: the loop condition's call, whose callee says so (`ForTemplate =
// "step"`, on the callee because the borrow pass trusts it there).
fun cgForStepCall(node: *AstXmlNode): Bool {
    if (xmlKind(node) != AstNodeCategory.ExprCall) {
        return false
    }
    val callee: *AstXmlNode = xmlChildPtr(node, AstNodeKind.Callee)
    return xmlAttr(callee, AstNodeAttributeKind.ForTemplate) == "step"
}

// The name a machine declaration's wrap calls - its initializer is the call
// (`<source>.iterValues()`) - or "" when the initializer is not a call.
fun cgForWrapNameOf(decl: *AstXmlNode): Str {
    val init: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Init)
    if (xmlIsEmpty(init) || xmlKind(init) != AstNodeCategory.ExprCall) {
        return ""
    }
    return xmlAttr(xmlChildPtr(init, AstNodeKind.Callee), AstNodeAttributeKind.Name)
}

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


// Right after the first `collectProgramNames`: the reach it computed, before the scans that
// join it. Only under `--for-walk`, the one case a second collection can follow.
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
            this.cgCountForTemplates(*fn.decl, *plannedTemplates)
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
    this.reachAfterWalk(*plannedTemplates)
}

// Whether `emitFunction` with `prototypeOnly == false` reaches the ordinary definition
// path for `fn`: every early branch on the way there is a refusal here. Natives have their
// C++ elsewhere; a `union class`'s generated member is written inline with the struct;
// `unInit` is the type's destructor; and a bodyless declaration has nothing to define. The
// flattened are planned: a suspending function as what its body pass writes - `run()`, the
// factory, the accessor; its struct is the prototype pass's, from `lowerTask`'s fields,
// computed again there - and a yielding one as its factory, its machine run dry
// (`Emitter.emitYieldable`). A prelude body is planned as the bodies pass emits it: only
// where the program reaches it (`reachesPreludeBody`), which is asked again there - a body
// the second collection leaves unreached is not replayed. A prelude generator alone is not
// planned: its body is a machine, and a machine no form builds - what the walk makes of a
// wrap's own, every loop walked - would reach its callees from a body that is not in the
// file.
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

// The wraps and steps in `decl`, by name, into `counts`: the two the reach walk counts
// (`collectNames`), found the same two ways, with none of its other effects.
fun Emitter.cgCountForTemplates(decl: *AstXmlNode, counts: *Dictionary<Str, Int>): Unit {
    if (cgForMachineDecl(decl)) {
        val wrapName: Str = cgForWrapNameOf(decl)
        if (wrapName != "") {
            ilCountBump(counts, wrapName)
        }
    }
    if (cgForStepCall(decl)) {
        val stepName: Str = xmlAttr(xmlChildPtr(decl, AstNodeKind.Callee), AstNodeAttributeKind.Name)
        if (stepName != "") {
            ilCountBump(counts, stepName)
        }
    }
    for (child in decl.Children) {
        this.cgCountForTemplates(child, counts)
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

// The reach again, from the forms. A template's name is gone when nothing makes it any
// more: the wraps and steps that stood outside the planned declarations, those the planned
// forms' IL still call, and every other call all come to nothing. A wrap that is kept is
// known machine by machine when every call of it stood in a planned declaration and
// nothing else calls it. The reach is then collected from the syntax again without the
// gone calls - so a prelude body reached only through one of them goes with it, and a wrap
// kept per machine goes for a machine the forms do not build - with the planned forms' own
// calls for seeds, each a name a declaration answers and the first collection had, and what
// had joined the first collection is put back.
fun Emitter.reachAfterWalk(plannedTemplates: *Dictionary<Str, Int>): Unit {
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
    this.collectProtocolReach()
    this.collectProgramNames()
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
