// IlReach.kt
//
// The reach: what the program reaches of the prelude - the names whose bodies, sections and
// generators are emitted, the types the prelude rule reads a receiver by, the literals the
// string table pools, and (with the for-walk on) the template calls the second reach is
// decided from. It was a walk over the *syntax* of every body (`collectProgramNames`/
// `collectNames`, CgEmitType.kt, 2026-12-29 and before); it is read off the held units now
// (`linear/ReachIl.kt`): the same conservative analysis - a body reaches what its ops call,
// name and construct, and what those reach transitively through the prelude's declarations -
// off the form the emitter emits, not off the tree the passes no longer read.
//
// The circle, and how it is broken: the reach decides which prelude bodies are lowered
// (`reachesPreludeBody`), and a prelude body's reach is known only once it is lowered. So the
// program's own bodies are lowered first (every one of them is emitted), their reach is folded
// in, and a prelude body is lowered on the round of the fixpoint that first reaches it - never
// one the program does not reach, which keeps a prelude body the lowerer would refuse out of a
// program that never calls it, and the compile time proportional to what the program uses.
// What each unit reached is taken into an `IlReachFacts` at that moment
// (`Emitter.ilReachFacts`): the emission's passes rewrite a held form in place, and
// `ilScanTasks` gives a task's plain unit up, so the reach asked again of the forms
// (`reachAfterWalk`, CgReach.kt) reads the facts, not the units.
//
// Extension methods on `Emitter` (Codegen.kt).

package codegen

import compiler

import sema
import common
import linear
import profiling

// The reach. With `cgReachRecounting` set (the second reach, after the for-walk planned the
// program's bodies) nothing is lowered and no literal is pooled: the facts the first reach
// took are folded again, a gone template's name left out where no body calls it as its own.
// The sets are the caller's then - `reachAfterWalk` has emptied them and seeded the names
// the planned forms still call - so only the first reach starts from empty ones.
fun Emitter.collectReach(facts: *SemFacts): Unit {
    val recounting: Bool = cgReachRecounting
    cgSpanIndexed = false
    if (!recounting) {
        this.referencedNames = Dictionary<Str, Bool>()
        this.referencedTypes = Dictionary<Str, Bool>()
        this.forTemplateCalls = Dictionary<Str, Int>()
        this.forOtherCalls = Dictionary<Str, Int>()
        cgReachWrapNames = Dictionary<Str, Bool>()
        this.ilReachFacts = List<IlReachFacts>()
        this.ilReachStatics = List<IlReachFacts>()
        this.ilReachAttempted = Dictionary<Int, Bool>()
    }
    this.collectInitByValueTypes()
    // The protocol implementations the dispatch sets will reach must count as reached
    // *before* the reached-name fixpoint runs (`CgProtocol.kt`): a prelude body the glue
    // reaches calls its own callees, and the fixpoint is what pulls those in - after it,
    // `StrView.toString` would be emitted while the `size`/`substr` it calls are not.
    this.collectProtocolReach()
    // The program's declarations: signatures, fields, bases, the statics' types. A body is
    // not read here - its reach is its unit's - and neither is a static's initializer, which
    // the scan lowers as a body.
    for (*input in this.inputs) {
        if (!input.prelude) {
            this.collectDeclReach(input.module)
        }
    }
    if (!recounting) {
        // The program's bodies, each lowered once: for the reach, for the constant-global
        // table, and kept for the body's own emission.
        this.ilConstScanBegin()
        ilConstGlobalsReset()
        for (*input in this.inputs) {
            ilConstScanDecls(*input.module)
        }
        var i: Int = 0
        while (i < this.functions.size()) {
            val fn: *CgFn = *this.functions[i]
            if (!fn.prelude) {
                this.ilReachLower(i, fn, facts)
            }
            i++
        }
    } else {
        var i: Int = 0
        while (i < this.functions.size() && i < this.ilReachFacts.size()) {
            val fn: *CgFn = *this.functions[i]
            if (!fn.prelude) {
                this.ilReachFold(*this.ilReachFacts[i])
            }
            i++
        }
    }
    // The resource table's installer is a generated call (the initialization pass), not the
    // program's own, so the reach is recorded here (the rule `simse_list_append`'s `main`
    // argument list follows); the storage it fills is gated with it (`staticReached`).
    if (this.resourceStored.size() > 0) {
        this.referencedNames.insert("resourcesInstall", true)
    }
    // The profiler's clock is the same shape: a `--profile` build's emitted timers call
    // `simse_nowMicros`/`simse_nowNanos` (and the report reads `simse_nowMillis`), spelled
    // by generated text no body calls. All three are seeded under the flag, so the clocks a
    // program never asks for cost it nothing (src/rtl/_res.md, `timeops`).
    if (profEnabled()) {
        this.referencedNames.insert("simse_nowMillis", true)
        this.referencedNames.insert("simse_nowMicros", true)
        this.referencedNames.insert("simse_nowNanos", true)
    }
    // The static initializers, lowered as the init body lowers them (`ilConstScanStatics`):
    // after the seeds, which decide a prelude static's.
    if (!recounting) {
        this.ilConstScanStatics(facts)
        for (*held in this.ilHeldStatics) {
            val record: IlReachFacts = ilReachOfUnit(*held.unit)
            this.ilReachStatics.append(record)
            this.ilReachFold(*record)
        }
    } else {
        for (*record in this.ilReachStatics) {
            this.ilReachFold(record)
        }
    }
    // The closure over the prelude's declarations, to a fixed point: what the program reached
    // may reach more of the prelude, whose bodies reach more in their turn.
    var changed: Bool = true
    var reachedSections: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    // The prelude bodies folded already: one is folded on the round that first reaches it.
    var folded: Dictionary<Int, Bool> = Dictionary<Int, Bool>()
    while (changed) {
        changed = false
        val namesBefore: Int = this.referencedNames.size()
        val typesBefore: Int = this.referencedTypes.size()
        val sectionsBefore: Int = reachedSections.size()
        // The ported `Opt`/`Res` members and builders are declared under collision-safe
        // names (src/rtl/optres.kt). A call inside a `return (...)` block is mapped only at
        // emission, too late for the prelude-body rule, so a named union pulls its whole
        // small set: `Opt` its two members and two builders, `Res` its three and two.
        if (this.referencedTypes.has("Opt")) {
            this.referencedNames.insert("simse_optValue", true)
            this.referencedNames.insert("simse_optHasValue", true)
            this.referencedNames.insert("simse_optSome", true)
            this.referencedNames.insert("simse_optNone", true)
        }
        if (this.referencedTypes.has("Res")) {
            this.referencedNames.insert("simse_resValue", true)
            this.referencedNames.insert("simse_resHasValue", true)
            this.referencedNames.insert("simse_resError", true)
            this.referencedNames.insert("simse_resOk", true)
            this.referencedNames.insert("simse_resErr", true)
        }
        // An `operator fun get`/`set` (specs/functions.md) is reached through the *index*
        // syntax, and a declared `plus`/`equals`/`compareTo` through a binary: the record
        // riding the op is the call (`ilReachOfBody`), so a body that spells one reaches it
        // as any call - where the walk over the syntax had to reach every operator of a
        // type the program named, an index site being invisible to it.
        // A shared resource section (`strops`, `dictops`, ...) is emitted whole once any of
        // its symbols is reached, so every declaration its text holds is emitted with it -
        // and every signature's types come along (`Opt<Int> simse_str_toInt(...)`). The
        // section is the first `@SmGen("res", ...)` argument; a `cpp` declaration's
        // arguments name a symbol, not a section, so it is left out here.
        for (*fn in this.functions) {
            if (!fn.prelude || fn.hasBody) {
                continue
            }
            if (xmlAttr(fn.decl, AstNodeAttributeKind.Generator) != "res") {
                continue
            }
            val genArgs: Str = xmlAttr(fn.decl, AstNodeAttributeKind.GeneratorArgs)
            val section: Str = cgGeneratorArg(genArgs, 0)
            val symbol: Str = cgGeneratorArg(genArgs, 1)
            if (section == "") {
                continue
            }
            // A declaration with an explicit symbol is reached by that symbol, as the
            // declaration's own reach below is: a section is spelled whole, and the name
            // alone would spell it into every program that calls an unrelated declaration
            // of the name - `reserve` is also `Str.reserve`'s (`listops`), so a program
            // that formats a string spelled this section without calling either of its
            // functions (`src/rtl/_res.md`, `!liststorage`).
            if (symbol != "") {
                if (this.referencedNames.has(symbol)) {
                    reachedSections.insert(section, true)
                }
            } else if (this.referencedNames.has(fn.name)) {
                reachedSections.insert(section, true)
            }
        }
        var bodyAt: Int = 0
        for (*fn in this.functions) {
            val at: Int = bodyAt
            bodyAt++
            if (!fn.prelude) {
                continue
            }
            if (fn.hasBody) {
                // A prelude body the program reaches is lowered on the round that first
                // reaches it, and what it reaches - its calls, its types, its literals - is
                // folded in with it.
                if (!this.reachesPreludeBody(fn)) {
                    continue
                }
                if (folded.has(at)) {
                    continue
                }
                this.ilReachLower(at, fn, facts)
                folded.insert(at, true)
                continue
            }
            // A native extension is reached by its *symbol* (`simse_str_toInt`), which a
            // call site records, not always by its language name; either one - or a
            // sibling in the same emitted section - marks the declaration's own types as
            // reached, so the `Opt` its signature returns is emitted with it.
            //
            // A declaration with an *explicit* symbol (`@SmGen("cpp", "resourcesGet")`) is
            // reached by that symbol and not by its language name: many declarations share a
            // language name (`get`, `has`, `count`), so the name alone would drag one in
            // when an unrelated declaration of the same name is reached - `Span.get`, the
            // operator, would carry the resources API into every program that indexes a
            // span.
            var reachedName: Bool = false
            if (xmlAttr(fn.decl, AstNodeAttributeKind.HasNativeSymbol) == "true") {
                reachedName = this.referencedNames.has(
                    sourceGenUnquote(xmlAttr(fn.decl, AstNodeAttributeKind.NativeSymbol))
                )
            } else {
                reachedName = this.referencedNames.has(fn.name)
            }
            var bySection: Bool = false
            if (!reachedName) {
                if (xmlAttr(fn.decl, AstNodeAttributeKind.Generator) == "res") {
                    val section: Str = cgGeneratorArg(
                        xmlAttr(fn.decl, AstNodeAttributeKind.GeneratorArgs), 0
                    )
                    if (section != "" && reachedSections.has(section)) {
                        reachedName = true
                        bySection = true
                    }
                }
            }
            if (!reachedName) {
                continue
            }
            // A section is spelled whole once any of its declarations is reached, and its
            // text names types beyond the reached declaration's own signature (`strops`'s
            // `toFloat` returns `Opt`, and a `Str` a program never parses spells with it):
            // the reached declaration marks its section, and the fixpoint reaches the
            // section's siblings - whose signatures' types the spelling needs - next round.
            if (!bySection && xmlAttr(fn.decl, AstNodeAttributeKind.Generator) == "res") {
                val section: Str = cgGeneratorArg(
                    xmlAttr(fn.decl, AstNodeAttributeKind.GeneratorArgs), 0
                )
                if (section != "") {
                    reachedSections.insert(section, true)
                }
            }
            this.collectTypeNames(fn.receiver)
            this.collectTypeNames(xmlChildPtr(fn.decl, AstNodeKind.ReturnType))
            val params: List<AstXmlNode> = xmlChildren(fn.decl, AstNodeKind.Param)
            for (*param in params) {
                this.collectTypeNames(xmlChildPtr(param, AstNodeKind.Type))
            }
        }
        if (this.referencedNames.size() != namesBefore
            || this.referencedTypes.size() != typesBefore
            || reachedSections.size() != sectionsBefore
        ) {
            changed = true
        }
    }
    // The constant-global table, whole: every body the reach lowers has been scanned.
    if (!recounting) {
        ilConstGlobalsBuild()
        if (diagOn("reach")) {
            this.ilReachDump()
        }
    }
}

// `--diagnostics reach`: what the first reach decided, sorted - the names the prelude rule
// and the generators read, the types the emitted-type set is seeded from.
fun Emitter.ilReachDump(): Unit {
    val names: List<Str> = this.referencedNames.keys()
    names.sort(compareLessThan)
    for (*name in names) {
        val nameText: Str = *name
        diagTrace("reach", `name: @nameText`)
    }
    val types: List<Str> = this.referencedTypes.keys()
    types.sort(compareLessThan)
    for (*typeName in types) {
        val typeText: Str = *typeName
        diagTrace("reach", `type: @typeText`)
    }
}

// The same names once more where the generators read them: what the emission itself reached
// (the concat trio, an index operator's late spelling) has joined by then.
fun Emitter.ilReachFinalDump(): Unit {
    val names: List<Str> = this.referencedNames.keys()
    names.sort(compareLessThan)
    for (*name in names) {
        val nameText: Str = *name
        diagTrace("reach", `final: @nameText`)
    }
}

// The body of the function at `at`, lowered for the reach if the reach has not tried it
// (once: a body its lowerer refuses is not tried again), and what it reaches folded in. In
// the second reach nothing is lowered - the first lowered every body it reaches - and the
// facts it took are folded.
fun Emitter.ilReachLower(at: Int, fn: *CgFn, facts: *SemFacts): Unit {
    if (!this.ilReachAttempted.has(at)) {
        this.ilReachAttempted.insert(at, true)
        if (this.ilConstScanFunction(at, fn, facts)) {
            while (this.ilReachFacts.size() <= at) {
                this.ilReachFacts.append(ilEmptyReach())
            }
            val unit: *IlUnit = this.ilHeldUnitOf(at)
            if (unit != null) {
                this.ilReachFacts[at] = ilReachOfUnit(*unit)
            }
        }
    }
    if (at < this.ilReachFacts.size()) {
        this.ilReachFold(*this.ilReachFacts[at])
    }
}

// One unit's facts into the reach: the names, the types (a prelude alias's target with
// them), the literals, the template counters, the index flag, the construction convention.
// The second reach leaves a gone template's name out where nothing else in the unit spells
// it - a body may call the same name as a template's wrap and as its own, and the own one
// still reaches.
fun Emitter.ilReachFold(record: *IlReachFacts): Unit {
    val recounting: Bool = cgReachRecounting
    for (*name in record.names.keys()) {
        if (recounting && cgReachGone.has(*name) && record.otherCalls(name) <= 0) {
            continue
        }
        this.referencedNames.insert(*name, true)
    }
    for (*name in record.typeNames.keys()) {
        this.reachTypeName(*name)
    }
    if (!recounting) {
        for (*literal in record.literals) {
            this.literals.add(*literal)
        }
        if (ilForWalk()) {
            for (*name in record.wraps.keys()) {
                ilReachAdd(*this.forTemplateCalls, *name, ilReachCount(*record.wraps, name))
                cgReachWrapNames.insert(*name, true)
            }
            for (*name in record.steps.keys()) {
                ilReachAdd(*this.forTemplateCalls, *name, ilReachCount(*record.steps, name))
            }
            for (*name in record.calls.keys()) {
                ilReachAdd(*this.forOtherCalls, *name, record.otherCalls(name))
            }
        }
    }
    if (record.spanIndexed) {
        cgSpanIndexed = true
    }
    for (*name in record.ctors.keys()) {
        if (this.initByValueTypes.has(*name)) {
            this.referencedNames.insert("initByValue", true)
        }
    }
}
