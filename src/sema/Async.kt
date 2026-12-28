// Async.kt
//
// The async coloring's marker and its debug switch. The coloring itself - which functions
// can suspend, and why - reads the form: the calls each body's lowering resolved
// (`IlMethod.declAt`, a declaration's index), the seeds being the `suspend` declarations
// (`asyncDeclared`). It lives where the held units live (`CgTask.kt`, `collectAsync`), which
// is also where `--showAsync` dumps it (`impl_specs/async.md`).
//
// A function no suspension reaches keeps its plain signature and its direct call, which is
// the whole point - coloring stops at the first function that reaches no suspension, so pure
// helper code never becomes a state machine.

package sema
import compiler

// A declaration's marker: the `suspend` modifier, which the parser carries as `IsSuspend`
// (impl_specs/async.md). It is a modifier on the declaration, not a type - the signature keeps
// its plain return type, which is why nothing else in the checker has to know about it.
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
