// Async.kt - the async coloring's marker and its debug switch. The coloring reads the form (the
// calls each body's lowering resolved, seeded from the `suspend` declarations) and lives where
// the held units live (`CgTask.kt`); coloring stops at the first function that reaches no
// suspension, so pure helper code never becomes a state machine.

package sema
import compiler

// A declaration's marker: the `suspend` modifier, carried as `IsSuspend` (impl_specs/async.md). A modifier on the declaration, not a type - the signature keeps its plain return type.
fun asyncDeclared(decl: *AstXmlNode): Bool {
    return xmlAttr(decl, AstNodeAttributeKind.IsSuspend) == "true"
}

// `--showAsync`: the coloring's dump, asked of the emitter once it has colored.
var asyncShowFlag: Bool = false

fun asyncShow(): Bool {
    return asyncShowFlag
}

fun asyncSetShow(value: Bool): Unit {
    asyncShowFlag = value
}
