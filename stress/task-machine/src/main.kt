package taskmachine

// A machine in a task, and a machine in a machine.
//
// A task keeps what a suspension needs as fields of its struct, and a machine keeps what a
// yield needs: both by value. When the field's type is a machine - a generator's class - the
// struct names a class another function writes, and the prototype pass wrote every function's
// struct where the function stood. A task declared before the generator it holds, or a
// generator declared before the one it loops over, named a class C++ had not seen yet:
// `C3646` (and `C2065` in the `advance` body written under the struct). No report of the
// compiler's, and no way out in the source when the machine is a module's.
//
// A struct now goes after the structs its fields name by value (`Emitter.structWaits`,
// impl_specs/async.md): it waits for the function that makes the machine, and is written
// once that one has been. A program whose structs already stand in that order is emitted
// exactly as it stood.
//
// A linq call on a machine the task holds was the next hole, and is two parts below: the
// receiver is the field's address, and the call's `_SmIter` argument took the pointer for the
// machine's class (`attachMachineCallArgs` reads through it now, as the call's argument
// always did).

suspend fun one(): Int {
    return 1
}

// Only in a lowering's slot: the `for`'s iterable is the loop's own slot, and a task makes
// it a field - a machine whose class is a module's, written with the module's functions.
suspend fun slot(text: *Str): Int {
    var count: Int = 0
    for (part in text.splitIter('\n')) {
        count++
    }
    val n: Int = one()
    return count + n
}

// Declared in a local; read before any suspension.
suspend fun before(text: *Str): Int {
    var m = text.splitIter('\n')
    var count: Int = 0
    for (part in m) {
        count++
    }
    return count
}

// Declared in a local; read after a suspension.
suspend fun declared(text: *Str): Int {
    var m = text.splitIter('\n')
    val n: Int = one()
    var count: Int = 0
    for (part in m) {
        count++
    }
    return count + n
}

// Declared before the task that holds it: the order the pass already printed.
fun early(xs: List<Int>): ..Int {
    for (x in xs) {
        yield x * 10
    }
}

suspend fun ordered(): Int {
    var total: Int = 0
    for (v in early(listOf(4, 5))) {
        total = total + v
    }
    val n: Int = one()
    return total + n
}

// A task that waits for a machine that waits for one itself: `chain` for `outer`, `outer`
// for `inner`.
suspend fun chain(): Int {
    val m = outer(listOf(1, 2, 3))
    val n: Int = one()
    var total: Int = 0
    for (v in m) {
        total = total + v
    }
    return total + n
}

fun outer(xs: List<Int>): ..Int {
    for (v in inner(xs)) {
        yield v + 100
    }
}

fun inner(xs: List<Int>): ..Int {
    var i: Int = 0
    while (i < xs.size()) {
        yield xs[i]
        i++
    }
}

// A generator declared before the generator it loops over.
fun overMachine(xs: List<Int>): ..Int {
    for (v in inner(xs)) {
        yield v + 100
    }
}

// A machine that yields through a pointer, which is what the linq methods are declared for
// (`Yieldable<*T>`): a linq call on a machine the task holds in a field. The receiver reaches
// the call as the field's address - a pointer to the machine - and the call used to take that
// pointer for the machine's class (`_SmIter = M*`, `C2664`).
fun ptrGen(xs: List<Int>): ..*Int {
    for (x in xs) {
        yield *x
    }
}

suspend fun held(): Int {
    val ys: List<Int> = listOf(1, 2, 3)
    val m = ptrGen(ys)
    val n: Int = one()
    return m.toList().size() + n
}

// The same through a lowering's slot: the receiver is the machine a module's function made.
suspend fun slotLinq(text: *Str): Int {
    val parts: List<StrView> = text.splitIter('\n').toList()
    val n: Int = one()
    return parts.size() + n
}

fun main(): Int {
    val a: Str = "alpha\nbeta"
    val b: Str = "a\nb\nc"
    println("slot: " + slot(*a).toString())
    println("before: " + before(*a).toString())
    println("declared: " + declared(*b).toString())
    println("ordered: " + ordered().toString())
    println("chain: " + chain().toString())
    println("held: " + held().toString())
    println("slotLinq: " + slotLinq(*a).toString())
    val xs: List<Int> = listOf(1, 2, 3)
    var out: Str = "genlater:"
    for (v in overMachine(xs)) {
        out = out + " " + v.toString()
    }
    println(out)
    return 0
}
