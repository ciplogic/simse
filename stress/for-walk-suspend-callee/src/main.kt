package fixtures

// A suspending callee whose body only calls a mutator is in none of the borrow tables
// (`impl_specs/linear-form-next-session.md`, "Found on the way, not fixed", item 3): the write
// fixpoint proves a name only when every declaration of it attributes, so a body the fixpoint
// cannot prove as a *borrow* proof left the synthesized `<f>Task` unplaced, and the for-walk
// refused every loop a call to it stood in - sound, and less than the proof could say. The
// factory runs the callee's body with the arguments as the borrow rewrite left them, so what
// the body's calls write is what it writes: `bpBodyWritesOf` (src/parser/BorrowParams.kt)
// derives that one level deep, by the proof's own three tables (`ilWritesOf`), and refuses
// where any call of the body is unplaced - which is the proof's refusal, unchanged.
// `--verify-il` in `compiler-args`; the walk itself is on by default. Every expectation is by
// hand.
//
// This program's own `sort` is recursive and shares its name with the prelude's
// mutates-marked list sort (`simse_list_sort`): the fixpoint never places a recursive name,
// so `sort` is in no table - but the mark says what a call spelling it writes, its receiver,
// which is the proof's own answer for the name too (`ilWritesOf`). That makes `shrink` the
// shape the item names: no table carries it, and every call in its body is placed. Its
// factory is placed by the derivation as writing position 0 - what `sort` writes through
// `xs` - so `shrinkOther`'s loop (the callee handed *another* list) is walked, and
// `shrinkWalked`'s (the callee handed the walked list) is refused for exactly that,
// `call: shrinkTask writes a position holding it`. Before the derivation both loops were
// `call: unplaced shrinkTask`.

fun sort(xs: *List<Int>, lo: Int, hi: Int): Unit {
    if (lo >= hi) {
        return
    }
    sort(xs, lo + 1, hi)
}

var touched: Int = 0

// No table carries `shrink`; its body's one call is placed and writes its receiver.
suspend fun shrink(xs: *List<Int>): Unit {
    sort(xs, 0, 1)
}

// A file-level `var` write is `hasWrite`, and the derivation refuses it: a static could be
// the walked storage, so `pollutesTask` stays unplaced and its loop keeps its machine
// (`call: unplaced pollutesTask`).
suspend fun pollutes(): Unit {
    touched = touched + 1
}

// One level deep is where the derivation stops: `deep` calls `pollutes`, whose factory the
// derivation itself refused, so `deepTask` stays unplaced with it (`call: unplaced deepTask`).
suspend fun deep(): Int {
    pollutes()
    return touched
}

// Walked: the factory writes `other`, which holds none of the walked storage.
suspend fun shrinkOther(xs: *List<Int>, other: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        shrink(other)
        sum = sum + x
    }
    return sum
}

// Refused, precisely: the factory writes position 0, and the argument holds the walked list.
suspend fun shrinkWalked(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        shrink(xs)
        sum = sum + x
    }
    return sum
}

// Refused: the callee the derivation refused, one level up.
suspend fun deepTotal(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        sum = sum + deep()
    }
    return sum
}

// Refused: a callee that writes a file-level `var` stays unplaced.
suspend fun polluteTotal(xs: *List<Int>): Int {
    var sum: Int = 0
    for ((x, i) in xs) {
        pollutes()
        sum = sum + x
    }
    return sum
}

fun main(): Int {
    println(shrinkOther(listOf(10, 20, 30), listOf(1, 2)))
    println(shrinkWalked(listOf(1, 2, 3)))
    println(deepTotal(listOf(5)))
    println(polluteTotal(listOf(7)))
    println(touched)
    return 0
}
