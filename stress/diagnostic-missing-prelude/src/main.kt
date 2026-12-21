package diagnosticmissingprelude

// The driver refuses a prelude that is not there, before any source is read: without one
// every prelude type is unknown and every `for` loop fails as an internal IL error of a
// body that never had its machine. The case names a prelude under itself that does not
// exist (the harness runs the compiler from the repository root, where the default
// `src/rtl` does exist - only a named path can be missing under it).
fun f(items: List<Int>, out: List<Int>): Unit {
    for (item in items) {
        out.append(item)
    }
}

fun main(): Int {
    return 0
}
