// JsonGen.kt - the `json` module's source generator: it *builds the Simse source in code*, reading
// the program's own type structure (output merged in memory by the driver's reparse pass, nothing
// on disk). The API is an *extension*: a plain-name call resolves by name and arity alone, so
// `toJson` overloads cannot be typed at a call site, while a member call resolves by the receiver's
// type. Output: the transitive closure of the program's data classes, each type emitted once; a
// `toJson` the program declares itself is left alone. Package `rtl`, one `import` per package a
// serialized class lives in; the quoting helper is `_res.md`'s `json:helpers` section.

package json
import compiler

import common

// Self-registration (impl_specs/generators.md). `false`/`false`: nothing is emitted for the
// declaration, not even a prototype - the generated extensions carry their own receiver.
val jsonGenRegistered: Bool = registerSourceGen("json", jsonGen, false, false)

fun jsonGen(ctx: *SourceGenContext): SourceGenTransform {
    if (ctx.phase == SourceGenPhase.Declare) {
        // The symbol a call reaches: the declaration's own name (`toJson`), which every generated
        // extension carries, so a call site needs nothing of this declaration.
        return SourceGenTransform(SourceTransformation.ChangedOutput, "")
    }
    if (ctx.phase != SourceGenPhase.Reparse) {
        // Nothing is *assembled*: the output is Simse the driver compiles with the program.
        return SourceGenTransform(SourceTransformation.None, "")
    }
    // One block for the whole program, however many `json` declarations there are.
    if (ctx.state.definitions.has("json:source")) {
        return SourceGenTransform(SourceTransformation.AlreadyExisting, "")
    }
    ctx.state.definitions.insert("json:source", ctx.name)
    val source: Str = jsonBuildSource(ctx)
    if (ctx.error.size() > 0) {
        return SourceGenTransform(SourceTransformation.None, "")
    }
    if (source == "") {
        return SourceGenTransform(SourceTransformation.None, "")
    }
    ctx.source = source
    return SourceGenTransform(SourceTransformation.ReparseRequired, "json:source")
}

// The program's type structure, as the generator reads it: data classes by name, the package each
// lives in, declaration order (deterministic output), and the receiver types a program's own
// `toJson` already covers.
data class JsonTypes(
    var classes: Dictionary<Str, AstXmlNode>,
    var packages: Dictionary<Str, Str>,
    var order: List<Str>,
    var declared: Dictionary<Str, Bool>
)

// Whether a module asks for JSON: it spells `import json`.
fun jsonWants(module: *AstXmlNode): Bool {
    val imports: List<AstXmlNode> = xmlChildren(module, AstNodeKind.Import)
    for (*imp in imports) {
        if (xmlAttr(imp, AstNodeAttributeKind.Path) == "json") {
            return true
        }
    }
    return false
}

// The package the `json` module's own declarations live in - the trigger `toJson` and the
// generator's own sources. A data class declared there is the module's, not a program's to
// serialize, so it is skipped.
fun jsonModulePackage(ctx: *SourceGenContext): Str {
    var m: Int = ctx.state.preludeCount
    while (m < ctx.state.modules.size()) {
        val module: *AstXmlNode = *ctx.state.modules[m]
        val decls: List<AstXmlNode> = xmlDecls(module)
        for (*decl in decls) {
            if (decl.name == AstNodeKind.Function
                && xmlAttr(decl, AstNodeAttributeKind.Generator) == "json"
            ) {
                return xmlAttr(module, AstNodeAttributeKind.Package)
            }
        }
        m++
    }
    return ""
}

// Every *program* module (the prelude carries no type a program serializes), in module then
// declaration order. A `toJson` the program writes itself is recorded so the generator leaves it
// alone. **Only a program that imports `json` is serialized** - a module without the import has
// nothing to serialize, so the generator emits nothing and stays out of its way.
fun jsonCollect(ctx: *SourceGenContext): JsonTypes {
    var classes: Dictionary<Str, AstXmlNode> = Dictionary<Str, AstXmlNode>()
    var packages: Dictionary<Str, Str> = Dictionary<Str, Str>()
    var order: List<Str> = List<Str>()
    var declared: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var wanted: Bool = false
    var m: Int = ctx.state.preludeCount
    while (m < ctx.state.modules.size()) {
        if (jsonWants(*ctx.state.modules[m])) {
            wanted = true
        }
        m++
    }
    if (!wanted) {
        return JsonTypes(classes, packages, order, declared)
    }
    m = ctx.state.preludeCount
    val modulePackage: Str = jsonModulePackage(ctx)
    while (m < ctx.state.modules.size()) {
        val module: *AstXmlNode = *ctx.state.modules[m]
        val pkg: Str = xmlAttr(module, AstNodeAttributeKind.Package)
        if (pkg == modulePackage) {
            // The generator's own module, not a program's data.
            m++
            continue
        }
        val decls: List<AstXmlNode> = xmlDecls(module)
        for (*decl in decls) {
            if (decl.name == AstNodeKind.DataClass) {
                val name: Str = xmlAttr(decl, AstNodeAttributeKind.Name)
                if (classes.has(name)) {
                    // Two classes sharing a name cannot both be named by one `import`.
                    ctx.error = `json: two data classes are named '@name'; a serializer needs one`
                    return JsonTypes(classes, packages, order, declared)
                }
                classes.insert(name, decl)
                packages.insert(name, pkg)
                order.append(name)
            }
            if (decl.name == AstNodeKind.Function
                && xmlAttr(decl, AstNodeAttributeKind.Name) == "toJson"
                && xmlAttr(decl, AstNodeAttributeKind.HasReceiver) == "true"
            ) {
                val receiver: *AstXmlNode = xmlChildPtr(decl, AstNodeKind.Receiver)
                if (!xmlIsEmpty(receiver) && xmlKind(receiver) == AstNodeCategory.TypeNamed) {
                    declared.insert(xmlAttr(receiver, AstNodeAttributeKind.Name), true)
                }
            }
        }
        m++
    }
    return JsonTypes(classes, packages, order, declared)
}

// The scalars a serializer can be a leaf of. A numeric type is its own `toString`; a `Bool` is
// the JSON literal; a `Str`/`Char` is quoted with the escapes JSON needs.
fun jsonIsScalar(name: *Str): Bool {
    return name == "Int" || name == "Int8" || name == "Int16" || name == "Int32"
            || name == "Int64" || name == "Float32" || name == "Float64"
            || name == "Bool" || name == "Str" || name == "Char"
}

fun jsonScalarBody(name: *Str): Str {
    var out: Str = `fun @name.toJson(): Str {` + "\n"
    if (name == "Bool") {
        out.appendStr("    if (this) {\n        return \"true\"\n    }\n    return \"false\"\n")
    } else if (name == "Str") {
        out.appendStr("    return jsonQuoted(this)\n")
    } else if (name == "Char") {
        out.appendStr("    return jsonQuoted(this.toString())\n")
    } else {
        out.appendStr("    return this.toString()\n")
    }
    out.appendStr("}\n")
    return out
}

// One object: `{` then `"field":` + the field's own serializer per field, `,` between.
fun jsonClassBody(name: *Str, fields: *List<AstXmlNode>): Str {
    var out: Str = `fun @name.toJson(): Str {` + "\n" + `    var out: Str = "{"` + "\n"
    var i: Int = 0
    while (i < fields.size()) {
        val fieldName: Str = xmlAttr(*fields[i], AstNodeAttributeKind.Name)
        if (i > 0) {
            out.appendStr("    out.append(',')\n")
        }
        out.appendStr("    out.append('\"')\n")
        out.appendStr("    out.appendStr(\"")
        out.appendStr(fieldName)
        out.appendStr("\")\n")
        out.appendStr("    out.append('\"')\n    out.append(':')\n")
        out.appendStr("    out.appendStr(this.")
        out.appendStr(fieldName)
        out.appendStr(".toJson())\n")
        i++
    }
    out.appendStr("    out.append('}')\n    return out\n}\n")
    return out
}

// One type ensured: its serializer emitted once, then its field types (so the closure is
// transitive). The key is inserted *before* the recursion, which terminates a class that reaches itself.
fun jsonEnsure(
    name: *Str, ctx: *SourceGenContext, types: *JsonTypes,
    keys: *Dictionary<Str, Bool>, bodies: *List<Str>, flags: *Dictionary<Str, Bool>
): Unit {
    if (keys.has(name) || types.declared.has(name)) {
        return
    }
    keys.insert(name, true)
    if (jsonIsScalar(name)) {
        bodies.append(jsonScalarBody(name))
        if (name == "Str" || name == "Char") {
            flags.insert("quoted", true)
        }
        return
    }
    val decl: *AstXmlNode = types.classes.getPtr(name)
    if (decl == null) {
        ctx.error = `json: '@name' is not a data class or a supported scalar`
        return
    }
    if (xmlCount(decl, AstNodeKind.TypeParam) > 0) {
        ctx.error = `json: the generic data class '@name' is not supported yet`
        return
    }
    val fields: List<AstXmlNode> = xmlChildren(decl, AstNodeKind.Field)
    bodies.append(jsonClassBody(name, *fields))
    for (field in fields) {
        val fieldName: Str = xmlAttr(*field, AstNodeAttributeKind.Name)
        val typeNode: *AstXmlNode = xmlChildPtr(*field, AstNodeKind.Type)
        if (xmlIsEmpty(typeNode) || xmlKind(typeNode) != AstNodeCategory.TypeNamed) {
            // A `List<T>`, a `*T` field or a type alias: the closure needs a serializer for a
            // shape that has no name of its own yet.
            ctx.error = `json: field '@fieldName' of '@name' is not a data class or a scalar (a generated serializer for a generic or pointer field is not implemented yet)`
            return
        }
        jsonEnsure(xmlAttr(typeNode, AstNodeAttributeKind.Name), ctx, types, keys, bodies, flags)
        if (ctx.error.size() > 0) {
            return
        }
    }
}

// The whole generated block: the imports a program-defined class needs, the quoting helper when
// a `Str`/`Char` is serialized, then one serializer per type.
fun jsonBuildSource(ctx: *SourceGenContext): Str {
    val types: JsonTypes = jsonCollect(ctx)
    if (ctx.error.size() > 0) {
        return ""
    }
    var keys: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    var bodies: List<Str> = List<Str>()
    var flags: Dictionary<Str, Bool> = Dictionary<Str, Bool>()
    for (typeName in types.order) {
        jsonEnsure(typeName, ctx, *types, *keys, *bodies, *flags)
        if (ctx.error.size() > 0) {
            return ""
        }
    }
    if (bodies.size() == 0) {
        return ""
    }

    // `import` per package a *serialized* class lives in (a scalar is `rtl`'s own, already in scope);
    // deduped, in declaration order.
    var imports: List<Str> = List<Str>()
    for (name in types.order) {
        if (keys.has(name)) {
            val pkg: *Str = types.packages.getPtr(name)
            if (pkg != null && * pkg != "" && * pkg != "rtl" && * pkg !in imports) {
                imports.append(*pkg)
            }
        }
    }

    var out = Str()
    for (imp in imports) {
        out.appendStr("import ")
        out.appendStr(imp)
        out.append('\n')
    }
    if (imports.size() > 0) {
        out.append('\n')
    }
    if (flags.has("quoted")) {
        val helper: Str = sourceGenResText(ctx.state, "json:helpers")
        if (helper == "") {
            ctx.error = "json: the json:helpers resource is missing (a section of modules/json/_res.md)"
            return ""
        }
        out.appendStr(helper)
    }
    for (body in bodies) {
        out.appendStr(body)
    }
    return out
}
