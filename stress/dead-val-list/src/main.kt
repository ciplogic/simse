package dead_val_list

// A `val` nothing reads, initialised with `listOf`: the dead-store pass kept the literal's
// call alone (`listOf(1, 2);` - the call is what the statement was for), and the extraction
// then built the `Pack` with no destination typed by the call: the fresh slot took the
// callee's own un-substituted return type (`List<T>`, `src/rtl/rtl.kt`'s `listOf`), which
// no frame can spell - `internal: the body of 'ns1_main_task::run' is not expressible in
// the IL (... unsupported type 'T')`, the position the prelude's own, printed under the
// caller's file name. An unused `List<Int>()` compiled, and a `val` read once compiled.
//
// Three things were wrong, and the case holds each: the packed call's slot was typed from
// the declaration without the call's own bindings substituted (`packArguments` - a *live*
// generic packed call failed the same way), a literal whose value nothing takes was spelled
// as the native the declaration names instead of the `Pack` it is, and a dead literal is
// kept whole now, like a construction, so its destination's declared type is what types it
// when the elements name no element type (`listOf()`).

suspend fun one(): Int {
    return 1
}

data class Point(var x: Int, var y: Int)

// A generic callee with a packed last parameter, called with a *live* destination.
fun packTake<T>(values: *List<T>): Int {
    return values.size()
}

// A file-level val nothing reads.
val gone: List<Int> = listOf(6, 7)

// The report's shape: unused vals in a body that suspends (a task's `run` extracts them
// the same way), and one in the suspending main's own body.
fun partUnused(): Int {
    val xs: List<Int> = listOf(1, 2, 3)
    val ys: List<Int> = listOf(0)
    println(one().toString())                            // 1
    return 0
}

// Unused with the type inferred, an unused `var` reassigned another unused literal, and
// the empty literal, whose element type only its declaration names. The body suspends, so
// the empty literal's write reaches its field through the machine's own slot - the position
// the field's own type answers from.
fun partShapes(): Int {
    val inf = listOf(4, 5)
    var v: List<Int> = listOf(8)
    v = listOf(9)
    val e: List<Int> = listOf()
    val live: List<Int> = listOf()
    println(live.size().toString())                      // 0
    println("shapes")                                    // shapes
    return 0
}

// Unused inside a lambda: the lambda's body is a body of its own.
fun partLambda(): Int {
    val f = () -> {
        val dead: List<Int> = listOf(10, 11)
        12
    }
    println(f().toString())                              // 12
    return 0
}

// The controls. The constructions compiled before the fix (`Point(1, 2);` is not an
// instruction, so the statement stayed); the read-once val compiled; the live generic
// packed call is what `packArguments`' substitution is for; the empty literal read once
// takes the destination's type.
fun partControls(): Int {
    val p: Point = Point(1, 2)
    val d: Dictionary<Int, Int> = Dictionary<Int, Int>()
    val a: List<Int> = List<Int>()
    val live: List<Int> = listOf(13, 14)
    val n: Int = packTake(15, 16)
    val e2: List<Int> = listOf()
    println(live.size().toString())                      // 2
    println(n.toString())                                // 2
    println(e2.size().toString())                        // 0
    return 0
}

fun main(): Unit {
    val dead: List<Int> = listOf(17)
    val empty: List<Int> = listOf()
    partUnused()
    partShapes()
    partLambda()
    partControls()
}
