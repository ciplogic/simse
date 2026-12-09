package staticsmember

// A file-level constant is folded at its reads only while the *whole program* says the name may
// be - and a class's member function is part of the program. The analysis that decides
// (`src/optimizations/FoldGlobals.kt`) used to walk a module's top-level functions alone, so
// three things a member does were invisible: a write, a parameter or local that shadows the
// name, and a name handed to a member function through a pointer parameter. Every read of such
// a name became its initial literal. On the compiler before the fix this answers `late: 0`,
// `param: 6`, `local: 3` and `score: 0`, and emits `ns1_late = 1;`, `return 6;` and `return 3;`
// for the first three.
//
// The reads reach `show` through functions of their own: a name passed straight to a function
// with a pointer parameter is (rightly) never folded, and that would have hidden the hole.
//
// The analysis is by name over the whole program, so `budget` is not folded anywhere once a
// member binds it; `ratio` is bound nowhere, and its read in a member folds - the golden pins
// that the fold still reaches a member (`return 4;`).

// Written from a member function only.
var late: Int = 0

// Shadowed by a member's parameter and by a member's local.
val budget: Int = 3

// Written through a member function's pointer parameter.
var score: Int = 0

// A constant nothing else names.
val ratio: Int = 3

data class Box(var value: Int) {
    fun bump(): Unit {
        late = late + 1
    }

    fun twice(budget: Int): Int {
        return budget + budget
    }

    fun local(): Int {
        val budget: Int = 50
        return budget
    }

    fun setAt(out: *Int): Unit {
        *out = 5
    }

    fun readsRatio(): Int {
        return ratio + 1
    }
}

fun show(label: Str, value: Int): Unit {
    println(label + value.toString())
}

fun lateValue(): Int {
    return late
}

fun scoreValue(): Int {
    return score
}

fun main(): Int {
    val b: Box = Box(0)
    b.bump()
    b.bump()
    show("late: ", lateValue())
    show("param: ", b.twice(7))
    show("local: ", b.local())
    b.setAt(score)
    show("score: ", scoreValue())
    show("ratio: ", b.readsRatio())
    return 0
}
