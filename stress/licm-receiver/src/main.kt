package licm_receiver

// The loop-invariant motion and a receiver its own loop changes (`src/linear/LicmIl.kt`):
// the condition reads `value`, and the loop changes it three ways - by a call on the
// receiver (the method record's write mask freezes it), through a handle (a pointer's
// storage is never a proved base), and by a field write. Each read stays in its loop, and
// each answer is the same with the pass off. The first two grow with their counter and end
// on the break: 101. The third shrinks: 5.

data class Counter(var value: Int) {
    fun bump(): Unit {
        this.value = this.value + 1
    }
}

fun viaMethod(): Int {
    val c: Counter = Counter(10)
    var i: Int = 0
    while (i < c.value) {
        c.bump()
        i = i + 1
        if (i > 100) {
            break
        }
    }
    return i
}

fun viaHandle(): Int {
    val box: Counter = Counter(10)
    val h: &Counter = &box
    var i: Int = 0
    while (i < h.value) {
        h.bump()
        i = i + 1
        if (i > 100) {
            break
        }
    }
    return i
}

fun viaField(): Int {
    val c: Counter = Counter(10)
    var i: Int = 0
    while (i < c.value) {
        c.value = c.value - 1
        i = i + 1
    }
    return i
}

fun main(): Unit {
    println(viaMethod().toString())
    println(viaHandle().toString())
    println(viaField().toString())
}
