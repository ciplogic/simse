// Driver.kt
//
// The compiler's driver and CLI (the published bootstrap is one amalgamation of these
// sources): loads the RTL prelude, scans the module roots, analyzes the whole compilation
// and amalgamates it into one C++ translation unit. Modules and packages: specs/modules.md.
//
// Usage: <program> <input.kt>... [-o <output.cpp>] [--prelude <dir>] [--root <dir>]...
//     [--module <dir>]...

package compiler

import lex
import parser
import sema
import codegen
import common
import errors
import io
import profiling
import resources

// The compiler's own version: printed by `--version` and by the help, and the string a
// release bump edits. `tools/iterate.js`'s fast loop is measured on exactly this edit.
val simseVersion: Str = "0.1.0"

// Where the compiler's *own* resources are read from: the prelude's directory, or the
// directory a single-file `--prelude` is in, so the `_res.md` beside it is still found.
fun driverResourceRoots(prelude: *Str): List<Str> {
    var roots: List<Str> = List<Str>()
    if (pathIsDirectory(prelude)) {
        roots.append(prelude)
        return roots
    }
    val slash: Int = prelude.lastIndexOf("/")
    val backslash: Int = prelude.lastIndexOf("\\")
    var cut: Int = slash
    if (backslash > cut) {
        cut = backslash
    }
    if (cut > 0) {
        roots.append(prelude.substr(0, cut))
    }
    return roots
}

fun driverNewModule(): AstXmlNode {
    return AstXmlNode(AstNodeKind.Module, AstNodeCategory.None, List<AstNodeAttribute>(), Array<AstXmlNode>())
}

fun driverAppendNamed(target: *AstXmlNode, source: *AstXmlNode, role: AstNodeKind): Unit {
    var picked: List<AstXmlNode> = List<AstXmlNode>()
    for (child in source.Children) {
        if (child.name == role) {
            picked.append(child)
        }
    }
    xmlAddChildren(target, picked)
}

fun driverAppendDecls(target: *AstXmlNode, source: *AstXmlNode): Unit {
    val decls: List<AstXmlNode> = xmlDecls(source)
    xmlAddChildren(target, decls)
}

// The scanner error is prefixed with the file name; the raw token list goes to `parseModule`,
// which drops the trivia the grammar never sees.
// The compile's stages for the `time` topic (Diagnostics.kt), banked as each next one
// starts. The wall time of a whole build cannot settle a small change - it moves by a few
// per cent between two layouts of the same source - but which stage grew can be read from
// two compilers on one input.
enum class DriverStage {
    Read,
    Generate,
    Rewrite,
    Analyze,
    Emit
}

// Marked when the process's globals initialize, so argument reading lands in `Read`.
var driverStageNow: DriverStage = DriverStage.Read
var driverStageMarkedAt: Int64 = nowMicros()
var driverStageMicros: List<Int64> = driverEmptyStageMicros()

fun driverEmptyStageMicros(): List<Int64> {
    val zero: Int64 = 0
    var totals: List<Int64> = List<Int64>()
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    totals.append(zero)
    return totals
}

// The stage under way is banked, and `stage` begins. Nothing is read unless the topic is on.
fun driverStageNext(stage: DriverStage): Unit {
    if (!diagOn("time")) {
        return
    }
    val at: Int = driverStageNow.toInt()
    driverStageMicros[at] = driverStageMicros[at] + (nowMicros() - driverStageMarkedAt)
    driverStageNow = stage
    driverStageMarkedAt = nowMicros()
}

// The last stage, banked where the report is written.
fun driverStageBank(): Unit {
    if (!diagOn("time")) {
        return
    }
    val at: Int = driverStageNow.toInt()
    driverStageMicros[at] = driverStageMicros[at] + (nowMicros() - driverStageMarkedAt)
}

// The body pass's own total (`CgStep.Bodies`), for the rest a body's stages do not cover.
fun driverBodiesMicros(): Int64 {
    return cgStepMicros[6]
}

// One line: the stages, the emission's steps, a body's stages, and the rest of the body pass.
fun driverStageReport(): Str {
    val readText: Str = (driverStageMicros[0] / 1000).toString()
    val generateText: Str = (driverStageMicros[1] / 1000).toString()
    val rewriteText: Str = (driverStageMicros[2] / 1000).toString()
    val analyzeText: Str = (driverStageMicros[3] / 1000).toString()
    val emitText: Str = (driverStageMicros[4] / 1000).toString()
    val stepsText: Str = cgStepReport()
    val stageText: Str = diagStageReport()
    // What the body pass spends outside a body's stages: closures, signatures, twins.
    val restText: Str = ((driverBodiesMicros() - diagStageTotal()) / 1000).toString()
    val roundsText: Str = linLowerRoundsReport()
    // The finishing's loop, the largest of a body's stages (impl_specs/linear-form-plan.md,
    // step 13): what it runs, and what comes of it.
    val finishText: Str = linFinishReport()
    return `stages in ms: reading and parsing=@readText, generators=@generateText, rewrites before the analysis=@rewriteText, analysis=@analyzeText, emission=@emitText | @stepsText | @stageText; the rest of the body pass=@restText | @roundsText | @finishText`
}

fun driverParseFile(fileName: *Str): Res<AstXmlNode> {
    return driverParseSource(readFile(fileName), fileName)
}

// For source text that is not a file: `fileName` is what every diagnostic calls it. The text
// is registered with the diagnostic renderer (`src/errors/Diagnostics.kt`) under that name,
// so every positioned error this parse produces can be shown with its source line.
fun driverParseSource(text: *Str, fileName: *Str): Res<AstXmlNode> {
    diagRememberSource(fileName, text)
    var scanner: Scanner = Scanner(0, 1, 1, Str())
    scanner.setSource(text)
    var raw: List<Token> = List<Token>()
    while (true) {
        val result: Res<Token> = scanner.nextToken()
        if (!result.isOk()) {
            val errorText: Str = result.Error
            return Res<AstXmlNode>.err(`@fileName:@errorText`)
        }
        if (result.Value.kind == TokenKind.Eof) {
            break
        }
        raw.append(result.Value)
    }
    return parseModule(*raw, fileName)
}

// A path under a `generators/` directory of a *module*: the compiler-side sources a module ships
// (specs/simse-md.md), which a program that names the module must not compile into itself - they
// are written against the compiler's own packages (`compiler`, `common`), not a program's.
fun driverIsGeneratorSource(path: *Str): Bool {
    return path.find("/generators/") >= 0 || path.find("\\generators\\") >= 0
            || path.startsWith("generators/") || path.startsWith("generators\\")
}

// The compilation set: every `*.kt` under each module root, then the explicit inputs; prelude
// files are excluded and each canonical path kept once. Sorted by canonical path, so the order
// depends only on the file set, not on how the files were specified (a scanned root vs an
// explicit input). `moduleIsTree` is parallel to `moduleRoots`: a *tree* (`--root`) is scanned
// whole, a *module* (`--module`) without its `generators/`.
fun driverGatherFiles(
    moduleRoots: *List<Str>, moduleIsTree: *List<Bool>, inputs: *List<Str>, preludeCanon: *List<Str>
): List<Str> {
    var candidates: List<Str> = List<Str>()
    var r: Int = 0
    while (r < moduleRoots.size()) {
        val rootFiles: List<Str> = listFiles(moduleRoots[r], ".kt")
        for (rootFile in rootFiles) {
            if (moduleIsTree[r] || !driverIsGeneratorSource(rootFile)) {
                candidates.append(rootFile)
            }
        }
        r++
    }
    for (input in inputs) {
        candidates.append(input)
    }

    var chosen: List<Str> = List<Str>()
    var seen: List<Str> = List<Str>()
    for (display in candidates) {
        val canon: Str = pathCanonical(display)
        if (!preludeCanon.contains(canon) && !seen.contains(canon)) {
            seen.append(canon)
            chosen.append(display)
        }
    }
    // Canonical keys are unique after dedup, so this sort is total and the order deterministic.
    chosen.sort((left: * Str, right: *Str) -> pathCanonical(left) < pathCanonical(right))
    return chosen
}

// `specs/simse-md.md`: an entry is `key: value` and a repeated key means "one more of these";
// prose lines carry no entry. Read separately from `resources`, before anything else is scanned.

fun manifestValues(text: *Str, key: *Str): List<Str> {
    var out: List<Str> = List<Str>()
    val lines: List<Str> = text.split("\n")
    for (rawLine in lines) {
        val line: Str = rawLine.trim()
        val colon: Int = line.indexOf(":")
        if (colon > 0 && line.substr(0, colon).trim() == key) {
            out.append(line.substr(colon + 1, line.size() - colon - 1).trim())
        }
    }
    return out
}

fun manifestFile(dir: *Str): Str {
    return dir + "/simse.md"
}

// Duplicate roots are one module: the same directory named twice merges to its first occurrence,
// compared by canonical path, so a user who is over-zealous (a `--module` repeated, or the same
// directory under `--root` and `--module`) pays for it once. The two flags travel together: a
// merged-away duplicate takes its `isTree` flag with it.
fun driverDedupRoots(
    roots: List<Str>, isTree: List<Bool>, outRoots: *List<Str>, outTree: *List<Bool>
): Unit {
    var seen: List<Str> = List<Str>()
    var i: Int = 0
    while (i < roots.size()) {
        val canon: Str = pathCanonical(roots[i])
        if (!seen.contains(canon)) {
            seen.append(canon)
            outRoots.append(roots[i])
            outTree.append(isTree[i])
        }
        i++
    }
}

// Expands one root into the module roots to scan: the manifest's modules, or the root itself
// when it names none. `isTree` says a `--root` is scanned whole; a manifest's `module:` entries
// are *modules* (scanned without their `generators/`). `sourcegen: true` no longer blocks a
// compilation - the compiler carries the built-in generators - and a generator the compiler lacks
// is named at emission (`unknown source generator`); staging a compiler with a module's generators
// is still the deferred step (`specs/simse-md.md`).
fun driverExpandRoot(root: *Str, isTree: Bool, out: *List<Str>, outTree: *List<Bool>): Res<Str> {
    val file: Str = manifestFile(root)
    if (!pathExists(file)) {
        out.append(root)
        outTree.append(isTree)
        return Res<Str>.ok("")
    }
    val text: Str = readFile(file)
    val modules: List<Str> = manifestValues(text, "module")
    if (modules.size() == 0) {
        out.append(root)
        outTree.append(isTree)
        return Res<Str>.ok("")
    }
    for (modulesText in modules) {
        out.append(`@root/@modulesText`)
        outTree.append(false)
    }
    return Res<Str>.ok("")
}

fun main(args: List<Str>): Int {
    val driverStartedAt: Int64 = nowMicros()
    var inputs: List<Str> = List<Str>()
    var output: Str = ""
    var preludePath: Str = ""
    // The command line's roots, in order; `extraTrees` is parallel to them: a `--root` is a
    // *tree* (scanned whole, repeatable - this compiler's own build names `src` and
    // `modules`), a `--module` is a *module* (scanned without its `generators/`, the
    // compiler-side sources it ships).
    var extraRoots: List<Str> = List<Str>()
    var extraTrees: List<Bool> = List<Bool>()
    var preludeExplicit: Bool = false
    var showAsync: Bool = false

    var i: Int = 0
    while (i < args.size()) {
        val arg: Str = args[i]
        when (arg) {
            "-o" -> {
                if (i + 1 >= args.size()) {
                    eprintln("simse: -o requires a path")
                    return 2
                }
                i++
                output = args[i]
            }

            "--prelude" -> {
                if (i + 1 >= args.size()) {
                    eprintln("simse: --prelude requires a path")
                    return 2
                }
                i++
                preludePath = args[i]
                preludeExplicit = true
            }

            "--root" -> {
                if (i + 1 >= args.size()) {
                    eprintln("simse: --root requires a path")
                    return 2
                }
                i++
                extraRoots.append(args[i])
                extraTrees.append(true)
            }

            "--module-root", "--module" -> {
                if (i + 1 >= args.size()) {
                    eprintln("simse: --module requires a path")
                    return 2
                }
                i++
                extraRoots.append(args[i])
                extraTrees.append(false)
            }

            // `--tests`: build a test suite from the `@Test` functions (specs/testing.md)
            // - the generated suite's `main` replaces the program's own entry point.
            "--tests" -> {
                tgSetTests(true)
            }

            "--showLinearRepresentation" -> {
                ilSetShow(true)
            }

            // The `MergeConcat` pass off (src/linear/MergeConcat.kt): the A/B switch
            // that shows what the fused concatenation costs and what it buys.
            "--no-concat" -> {
                ilSetNoConcat(true)
            }

            // Auto-borrow off (src/parser/BorrowParams.kt, impl_specs/escape-analysis.md):
            // the analysis still runs, the declaration rewrite does not, so the emitted C++ is
            // exactly what the author wrote. The escape hatch if a borrow is ever wrong.
            "--no-borrow" -> {
                bpSetNoBorrow(true)
            }

            // The for-walk off (src/linear/ForWalkIl.kt, ForWalkRewrite.kt,
            // impl_specs/for-walk.md): a `for` whose machine is the span's own becomes the
            // flat counter walk the auto-vectorizers flatten - each loop found and proved off
            // its ops after the extraction, then rewritten - by default. This is the escape
            // hatch if a walk is ever wrong, as `--no-borrow` is for a borrow.
            "--no-for-walk" -> {
                ilSetForWalk(false)
            }

            // The assignability check off (src/sema/TypeCheck.kt, impl_specs/linear-form-plan.md
            // step 1b): the compiler compares an argument against its parameter, an initializer,
            // an assignment and a return against their declared types, and a member against its
            // class - a comparison that fails is an error at the expression's own line. The
            // escape hatch when a report is wrong (each one is a typing bug to chase, or an
            // exemption to widen, not a flag to live behind).
            "--no-check-types" -> {
                semSetCheckTypes(false)
            }

            // The escape-parameter optimization off (src/parser/EscapeParams.kt): no analysis, so
            // the promotion keeps only its structural rules and `print`/`println` are not mapped.
            "--no-escape" -> {
                epSetNoEscape(true)
            }

            // The IL's pass verifier (src/linear/VerifyIl.kt, impl_specs/linear-form-plan.md
            // step 4): after every op-level pass, a must-defined analysis over the control
            // flow compares the body's unwritten reads with the form's own as extracted -
            // and one a pass added fails the transpile, naming the pass. A broken body is
            // the compiler's bug, never the program's. The structural checks (the operands
            // against their roles, a call's arity against its record, jump labels) run
            // without the flag, at emission.
            "--verify-il" -> {
                ilSetVerify(true)
            }

            // The auto-borrow decision for every candidate, on stderr.
            "--showBorrow" -> {
                bpSetShow(true)
            }

            // The escape-parameter decision for every name the analysis weighed, on stderr
            // (`src/parser/EscapeParams.kt`).
            "--showEscape" -> {
                epSetShow(true)
            }

            // The `when`-over-strings lowering (src/parser/Parser.kt): off for the A/B,
            // and `--when-first-char` to add the first-byte guard to a longer literal.
            "--no-when-dispatch" -> {
                setWhenDispatch(false)
            }

            "--when-first-char" -> {
                setWhenFirstChar(true)
            }

            "--when-copy-subject" -> {
                setWhenCopySubject(true)
            }

            "--showAsync" -> {
                showAsync = true
            }

            "--profile" -> {
                profSetEnabled(true)
            }

            // --profile-file <path>: where the instrumented profiler's table is written
            // when the program leaves (default simse_profile.txt; '-' keeps it on stderr).
            "--profile-file" -> {
                if (i + 1 >= args.size()) {
                    eprintln("simse: --profile-file requires a path")
                    return 2
                }
                i++
                profSetFile(args[i])
            }

            // --profile-nanos: emit the nanosecond clock and the ns unit (the totals
            // are Int64 either way).
            "--profile-nanos" -> {
                profSetNanos(true)
            }

            // --diagnostics <topics>: per-stage trace on stderr, comma-separated
            // (`sema`, `lowering`, `il`, `codegen`, `all`). Off unless asked for.
            "--diagnostics" -> {
                if (i + 1 >= args.size()) {
                    eprintln("simse: --diagnostics requires a topic list")
                    return 2
                }
                i++
                diagSetTopics(args[i])
            }

            "-h", "--help" -> {
                println("simse " + simseVersion)
                println("usage: simse <input.kt>... [-o <output.cpp>] [--prelude <dir>] [--root <dir>]... [--module <dir>]... [--tests] [--no-concat] [--no-borrow] [--no-check-types] [--no-for-walk] [--verify-il] [--no-escape] [--no-when-dispatch] [--when-first-char] [--when-copy-subject] [--showLinearRepresentation] [--showBorrow] [--showEscape] [--showAsync] [--profile] [--profile-file <path>] [--profile-nanos] [--diagnostics <topics>] [--version]")
                return 0
            }

            // --version: one line, the same string the help prints first.
            "--version" -> {
                println("simse " + simseVersion)
                return 0
            }

            else -> {
                // Anything else is a source. An option the driver does not know is refused by
                // its name: taken for a source, it was a file to transpile, and the compile
                // failed inside it - `--no-such-option:1:1: error: expected 'package'
                // declaration` - a report about a file nobody wrote.
                if (arg.startsWith("-")) {
                    eprintln("simse: unknown option '" + arg + "' (try --help)")
                    return 2
                }
                inputs.append(arg)
            }
        }
        i++
    }

    if (inputs.size() == 0 && extraRoots.size() == 0) {
        extraRoots.append(".")
        extraTrees.append(true)
    }
    if (output == "") {
        output = "simse_out.cpp"
    }

    // The command line's roots, each expanded through its manifest (a root without one is
    // scanned whole - what this compiler's own build does with `--root src --root modules`).
    var roots: List<Str> = List<Str>()
    var rootTrees: List<Bool> = List<Bool>()
    var e: Int = 0
    while (e < extraRoots.size()) {
        roots.append(extraRoots[e])
        rootTrees.append(extraTrees[e])
        e++
    }
    var moduleRoots: List<Str> = List<Str>()
    var moduleTrees: List<Bool> = List<Bool>()
    var r: Int = 0
    while (r < roots.size()) {
        val expanded: Res<Str> = driverExpandRoot(roots[r], rootTrees[r], *moduleRoots, *moduleTrees)
        if (!expanded.isOk()) {
            eprintln("simse: " + expanded.Error)
            return 2
        }
        r++
    }
    var dedupedRoots: List<Str> = List<Str>()
    var dedupedTrees: List<Bool> = List<Bool>()
    driverDedupRoots(moduleRoots, moduleTrees, *dedupedRoots, *dedupedTrees)
    moduleRoots = dedupedRoots
    moduleTrees = dedupedTrees

    // Prelude set: a directory contributes every `*.kt` in it, a file itself. A prelude that
    // is not there is refused before any source is read: without one every prelude type is
    // unknown and every `for` loop fails as an internal error of a body that never had its
    // machine - a report about the compile, where the fault is the directory the compiler ran
    // from (the default `src/rtl` is relative to it).
    var resolvedPrelude: Str = "src/rtl"
    if (preludeExplicit) {
        resolvedPrelude = preludePath
    }
    driverStageNext(DriverStage.Read)
    var preludeFiles: List<Str> = List<Str>()
    if (resolvedPrelude != "") {
        if (pathIsDirectory(resolvedPrelude)) {
            preludeFiles = listFiles(resolvedPrelude, ".kt")
            if (preludeFiles.size() == 0) {
                eprintln(`simse: prelude not found: @resolvedPrelude (the directory holds no .kt source)`)
                return 2
            }
        } else if (pathExists(resolvedPrelude)) {
            preludeFiles.append(resolvedPrelude)
        } else if (preludeExplicit) {
            eprintln("simse: prelude not found: " + resolvedPrelude)
            return 2
        } else {
            eprintln(`simse: prelude not found: @resolvedPrelude (run from the project's root, or name it with --prelude <dir>)`)
            return 2
        }
    }

    var preludeModules: List<AstXmlNode> = List<AstXmlNode>()
    var preludeNames: List<Str> = List<Str>()
    var preludeCanon: List<Str> = List<Str>()
    var mergedPrelude: AstXmlNode = driverNewModule()
    for (preludeFile in preludeFiles) {
        val parsedPrelude: Res<AstXmlNode> = driverParseFile(preludeFile)
        if (!parsedPrelude.isOk()) {
            eprintln(diagRender(parsedPrelude.Error))
            return 1
        }
        preludeCanon.append(pathCanonical(preludeFile))
        preludeNames.append(preludeFile)
        preludeModules.append(parsedPrelude.Value)
        if (diagOn("parse")) {
            val declsDiag: Str = xmlDecls(parsedPrelude.Value).size().toString()
            diagTrace("parse", `prelude @preludeFile @declsDiag decl(s)`)
        }
        driverAppendNamed(mergedPrelude, parsedPrelude.Value, AstNodeKind.Import)
        driverAppendDecls(mergedPrelude, parsedPrelude.Value)
    }
    val hasPrelude: Bool = preludeFiles.size() > 0

    val files: List<Str> = driverGatherFiles(moduleRoots, moduleTrees, inputs, preludeCanon)

    // The resources (`_res.md`, specs/resources.md): every file the module roots hold, parsed
    // once so the generated sources, the sections and the program's pool read the same list.
    // `resourceStored` holds only the keys the program *carries* - the entries not marked
    // compile-only (`!`) - each as the C++ literal holding its bytes.
    val resources: List<ResourceItem> = resLoad(moduleRoots)
    val resourceStored: List<Str> = resStoredLiterals(resources)
    if (diagOn("gen")) {
        val resDiag: Str = resources.size().toString()
        diagTrace("gen", `resources @resDiag section group(s) from the module roots`)
    }

    // The compiler's *own* resources (`_res.md` beside the prelude, read here like its `.kt`
    // files): the second half of the generator lookup (`src/compiler/GenTypes.kt`), which
    // hands a program the RTL's C++ when it carries no section of its own.
    var compilerResources: List<ResourceItem> = List<ResourceItem>()
    if (resolvedPrelude != "") {
        compilerResources = resLoad(driverResourceRoots(resolvedPrelude))
    }

    var fileNames: List<Str> = List<Str>()
    var modules: List<AstXmlNode> = List<AstXmlNode>()
    for (fileName in files) {
        val parsed: Res<AstXmlNode> = driverParseFile(fileName)
        if (!parsed.isOk()) {
            eprintln(diagRender(parsed.Error))
            return 1
        }
        fileNames.append(fileName)
        modules.append(parsed.Value)
        if (diagOn("parse")) {
            val declsDiag: Str = xmlDecls(parsed.Value).size().toString()
            diagTrace("parse", `file @fileName @declsDiag decl(s)`)
        }
    }

    driverStageNext(DriverStage.Generate)

    // The generators' state (`src/compiler/SourceGen.kt`), filled here because the reparse
    // pass below and the emitter's much later pass both read it.
    sourceGenBegin(preludeNames, preludeModules, fileNames, modules, resources, compilerResources)

    // The generated Simse sources (impl_specs/generators.md): a `ReparseRequired` declaration -
    // the `kt` generator - hands the compiler text that is not a file, parsed here as an
    // ordinary module: checked with the program and emitted after it.
    val generated: Res<Str> = sourceGenReparseSource()
    if (!generated.isOk()) {
        eprintln(generated.Error)
        return 1
    }
    if (generated.Value != "") {
        val parsedGenerated: Res<AstXmlNode> = driverParseSource(generated.Value, "<generated>/kt.kt")
        if (!parsedGenerated.isOk()) {
            eprintln(diagRender(parsedGenerated.Error))
            return 1
        }
        fileNames.append("<generated>/kt.kt")
        modules.append(parsedGenerated.Value)
        if (diagOn("gen")) {
            val genDiag: Str = xmlDecls(parsedGenerated.Value).size().toString()
            diagTrace("gen", `generated kt.kt @genDiag decl(s)`)
        }
        // Added to the generators' state too: the second pass runs after this one, and a
        // generator walking the program should see everything it was compiled with.
        sourceGenAddModule("<generated>/kt.kt", parsedGenerated.Value)
    }

    // `--tests` (src/compiler/TestGen.kt, specs/testing.md): the `@Test` functions become a
    // generated suite whose `main` replaces the program's own - the program's `main` is
    // dropped from the tree and the suite is parsed here as one more module, so the
    // rewrites, the checker and the emitter all see it like any the program wrote.
    if (tgTests()) {
        val suite: Res<Str> = tgSuite(*modules, *fileNames)
        if (!suite.isOk()) {
            eprintln(suite.Error)
            return 1
        }
        val parsedSuite: Res<AstXmlNode> = driverParseSource(suite.Value, "<generated>/tests.kt")
        if (!parsedSuite.isOk()) {
            eprintln(diagRender(parsedSuite.Error))
            return 1
        }
        fileNames.append("<generated>/tests.kt")
        modules.append(parsedSuite.Value)
        sourceGenAddModule("<generated>/tests.kt", parsedSuite.Value)
    }

    driverStageNext(DriverStage.Rewrite)

    // `--showAsync`: the coloring the machine lowering will act on (src/sema/Async.kt). It
    // runs *before* sema so the dump is available while the lowering is still being built: a
    // program that calls a suspending function has no task to run yet, so it does not compile,
    // and the dump is how the inference is checked in the meantime.
    if (showAsync) {
        var asyncFunctions: List<AstXmlNode> = List<AstXmlNode>()
        var asyncMembers: List<Bool> = List<Bool>()
        for (*preludeModule in preludeModules) {
            asyncCollect(preludeModule, asyncFunctions, *asyncMembers)
        }
        for (*mod in modules) {
            asyncCollect(mod, asyncFunctions, *asyncMembers)
        }
        var asyncReasons: List<Str> = List<Str>()
        val asyncNodes: List<Str> = asyncColor(asyncFunctions, asyncReasons, *asyncMembers)
        asyncDump(asyncFunctions, asyncNodes, asyncReasons, *asyncMembers)
        return 0
    }

    // `x!!` is expanded before sema sees the tree (src/parser/Propagate.kt), so nothing past the
    // parser has an operator to know about. It runs once, here, because a lambda's failures
    // propagate into the result type its *parameter* names - which needs the callee's declaration,
    // and that declaration may be in the prelude.
    var propagateDecls: List<AstXmlNode> = List<AstXmlNode>()
    for (*preMod in preludeModules) {
        propCollectDecls(preMod, propagateDecls)
    }
    for (*progMod in modules) {
        propCollectDecls(progMod, propagateDecls)
    }
    var pmod: Int = 0
    while (pmod < preludeModules.size()) {
        var preludeTarget: AstXmlNode = preludeModules[pmod]
        val error: Str = propRewriteModule(preludeTarget, preludeNames[pmod], propagateDecls)
        if (error != "") {
            eprintln(diagRender(error))
            return 1
        }
        pmod++
    }
    var rmod: Int = 0
    while (rmod < modules.size()) {
        var programTarget: AstXmlNode = modules[rmod]
        val error: Str = propRewriteModule(programTarget, fileNames[rmod], propagateDecls)
        if (error != "") {
            eprintln(diagRender(error))
            return 1
        }
        rmod++
    }

    // Constant parameters (impl_specs/const-params.md): a whole-program specialization, run with
    // the `!!` expansion and before sema, so the checker, the lowering and the emitter all see
    // the rewritten program and nothing downstream knows the optimization exists. It is an
    // AST-to-AST rewrite, and the driver holds the modules as a `List`, so the pass returns the
    // rewritten ones (a module no fold reaches is the same node).
    modules = cpFoldConstParams(preludeModules, modules)

    // The math folds (impl_specs/fold-math.md): the same whole-program, before-sema
    // shape - the exact identities of the math module's calls (`sin(0.0)` is `0.0`) and
    // the float division-by-a-power-of-two peephole (`x / 2.0` is `x * 0.5`, bit-exact).
    // Declines on any doubt about which declaration a name resolved to.
    modules = fmFoldMath(preludeModules, modules)

    // Auto-borrow (impl_specs/escape-analysis.md): the same whole-program, before-sema shape. A
    // parameter a body only reads becomes a `*T`, so every call site stops deep-copying the
    // argument - the checker, the lowering, the emitter and the call sites all see the borrowed
    // declaration, and nothing downstream knows the optimization exists. The prelude is rewritten
    // too; a name hand-written C++ may call is kept by value, which is what the collected texts
    // are scanned for (the resource bodies the emitted C++ carries, and the runtime headers).
    var cppTexts: List<Str> = List<Str>()
    for (*resource in resources) {
        cppTexts.append(resource.value)
    }
    for (*resource in compilerResources) {
        cppTexts.append(resource.value)
    }
    // The headers are deliberately *not* scanned: in the amalgamation a header is included
    // before every emitted declaration, so a name it mentions can only be a C++ member of a
    // C++ type (`SmString::find`, `SmallVector::size`) and never a prelude function - while
    // counting those members refused borrows for names that merely shared a spelling
    // (`find`, blocked for years by SmString's own member). The resource bodies above are
    // the real contract: those are compiled against the declarations this program emits.
    val borrowed: BpRewrite = bpBorrowParams(preludeModules, modules, *cppTexts)
    preludeModules = borrowed.prelude
    modules = borrowed.modules
    // Escape parameters (src/parser/EscapeParams.kt, impl_specs/escape-analysis.md): the
    // per-parameter retention facts the stack promotion reads (linear/PromoteRefs.kt). It runs
    // on the rewritten modules, so a parameter the borrow pass made a `*T` is one entry here.
    epAnalyze(preludeModules, modules)
    // The prelude is emitted from the merged node, so it is rebuilt from the rewritten modules.
    mergedPrelude = driverNewModule()
    for (*pre in preludeModules) {
        driverAppendNamed(mergedPrelude, pre, AstNodeKind.Import)
        driverAppendDecls(mergedPrelude, pre)
    }
    if (bpShow() || diagOn("borrow")) {
        // Bound first: a `for` over a temporary borrows a pointer to it (`agents.md`).
        val borrowLines: List<Str> = bpReportLines()
        for (*borrowLine in borrowLines) {
            eprintln(*borrowLine)
        }
    }
    if (epShow() || diagOn("escape")) {
        val escapeLines: List<Str> = epReportLines()
        for (*escapeLine in escapeLines) {
            eprintln(*escapeLine)
        }
    }

    // Compilation-wide name/type resolution over the prelude and every module.
    var semaInputs: List<SemaInput> = List<SemaInput>()
    var s: Int = 0
    while (s < preludeModules.size()) {
        semaInputs.append(SemaInput(preludeNames[s], preludeModules[s], true))
        s++
    }
    var m: Int = 0
    while (m < modules.size()) {
        semaInputs.append(SemaInput(fileNames[m], modules[m], false))
        m++
    }
    if (diagOn("sema")) {
        val semaDiag: Str = semaInputs.size().toString()
        diagTrace("sema", `analyzing @semaDiag module(s)`)
    }
    driverStageNext(DriverStage.Analyze)
    val diagnostics: List<Str> = analyze(semaInputs)
    if (diagOn("sema")) {
        val diagsDiag: Str = diagnostics.size().toString()
        diagTrace("sema", `analyzed, @diagsDiag diagnostic(s)`)
    }
    if (diagnostics.size() > 0) {
        for (diagnostic in diagnostics) {
            eprintln(diagRender(diagnostic))
        }
        return 1
    }

    var cgInputs: List<CgInput> = List<CgInput>()
    if (hasPrelude) {
        cgInputs.append(CgInput(resolvedPrelude, mergedPrelude, true))
    }
    var g: Int = 0
    while (g < modules.size()) {
        cgInputs.append(CgInput(fileNames[g], modules[g], false))
        g++
    }

    driverStageNext(DriverStage.Emit)
    val emitted: Res<Str> = emitProgram(cgInputs, resourceStored)
    if (linUnsettled.size() > 0) {
        // Read before the emission's own report: a body the lowering left unfinished is the
        // first thing to fix, whatever the emitter then made of it.
        val unsettledText: Str = linUnsettled.size().toString()
        val whereText: Str = linUnsettledReport()
        eprintln(`internal: the lowering of @unsettledText body(ies) did not settle - a stage answers changed over a body that stays as it is (src/linear/Linear.kt): @whereText`)
        return 1
    }
    if (!emitted.isOk()) {
        eprintln(diagRender(emitted.Error))
        return 1
    }
    if (diagOn("il")) {
        // The typed fold's measurement (impl_specs/linear-form-plan.md, step 5).
        val singleText: Str = ilTypedSingleUse.toString()
        val foldedText: Str = ilTypedFolded.toString()
        diagTrace("il", `typed single-use temporaries: @singleText, inlined at their use: @foldedText`)
        // And why the rest do not, one line per reason.
        val whys: List<Str> = ilFoldRefusals.keys()
        for (why in whys) {
            val count: *Int = ilFoldRefusals.getPtr(why)
            if (count != null) {
                val countText: Str = count.toString()
                diagTrace("il", `not folded, @countText: @why`)
            }
        }
    }
    if (ilVerifyReported()) {
        val countText: Str = ilVerifyReports.toString()
        eprintln(`internal: the IL verifier found @countText problem(s) a pass created (--verify-il, src/linear/VerifyIl.kt)`)
        return 1
    }
    if (semCheckTypes()) {
        // The check's findings are errors: the transpile fails, nothing is written. They
        // render like the checker's own diagnostics - position, source line, caret.
        val reports: List<Str> = tcReportLines()
        if (reports.size() > 0) {
            for (report in reports) {
                eprintln(diagRender(report))
            }
            return 1
        }
    }
    if (!writeFile(output, emitted.Value)) {
        eprintln("simse: cannot write " + output)
        return 1
    }
    if (diagOn("driver")) {
        val bytesDiag: Str = emitted.Value.size().toString()
        val elapsedDiag: Str = ((nowMicros() - driverStartedAt) / 1000).toString()
        diagTrace("driver", `wrote @output (@bytesDiag bytes) in @elapsedDiag ms`)
    }
    if (diagOn("time")) {
        driverStageBank()
        diagTrace("time", driverStageReport())
    }
    return 0
}
