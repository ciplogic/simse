package licm_sentinel

// The loop-invariant motion over a loop whose body resets a sentinel
// (`src/linear/LicmIl.kt`): `index` is -1 at the top of each outer trip and is written
// below only on a search hit, and the counts are read back through it. Both conditions read
// a `size()` their loop does not change - `names`, never written, and `types`, which only
// the outer body grows after the inner loop is done - so each moves to its own preheader
// (the golden shows both above their labels), and the sentinel is the trip's own. A
// destination the loop writes again is refused: this is the shape that rule was written for.

fun main(): Unit {
    var types: List<Str> = List<Str>()
    var counts: List<Int> = List<Int>()
    var names: List<Str> = List<Str>()
    names.append("a")
    names.append("b")
    names.append("a")
    names.append("c")
    names.append("b")
    var i: Int = 0
    while (i < names.size()) {
        val name: Str = names[i]
        var index: Int = -1
        var t: Int = 0
        while (t < types.size()) {
            if (types[t] == name) {
                index = t
            }
            t = t + 1
        }
        if (index < 0) {
            types.append(name)
            counts.append(0)
            index = types.size() - 1
        }
        counts[index] = counts[index] + 1
        i = i + 1
    }
    var j: Int = 0
    while (j < types.size()) {
        println(types[j] + "=" + counts[j].toString())
        j = j + 1
    }
}
