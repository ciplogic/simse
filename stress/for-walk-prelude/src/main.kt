package fixtures

// A prelude body's loop is planned (impl_specs/for-walk.md, "The prelude bodies"; `--for-walk`
// in `compiler-args`; `expected.cpp.out` is its emission). The resource table is read by
// `resourcesGet` and `resourcesHas`, each a loop over the entries. They are prelude bodies,
// and the plan left those out - their wraps counting outside it, once for every round of the
// reach's closure - so every program that read a resource kept
// `Span_iterValues_yieldable` with its `advance`, `tryAdvance` and factory, every loop in it
// walked. A reached prelude body is planned now, and counted once: nothing builds the machine
// here, and it is not in the file. The program's own loop below is walked too. The answers
// are by hand, and the machine form's.

fun main(): Int {
    println(Resources.count())
    println(Resources.get("Greeting:Hello"))
    println(Resources.has("Names:First"))
    println(Resources.get("Names:Missing"))
    for ((key, i) in listOf("Greeting:Hello", "Names:First")) {
        println(i.toString() + ": " + Resources.get(key))
    }
    return 0
}
