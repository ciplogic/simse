package taskspawncopy

// A container handed to a spawned task is a copy the child owns.
//
// The factory the compiler declares for a `suspend fun` (`tellTask` for `tell`) takes the
// function's parameters as the borrow rule left them: a container the body only reads is a
// pointer, and an awaited call passes the address of a field of the caller - sound, because a
// child that is awaited holds its caller while it runs. A spawned child is parentless
// (`tasksSpawn`, `tasksEnqueue`): nothing keeps the spawner alive for it, so `tellTask(s, xs)`
// with a `Str` and a `List` by value did not compile (`C2664`), and must not be repaired by
// passing an address.
//
// A factory the program spells itself has a twin now, taking the borrowed containers by value
// and copying each into a field the task owns (`Emitter.emitTaskTwin`, impl_specs/async.md);
// C++ picks it for a call by value, and the original for a call by address.

suspend fun tell(text: Str, xs: List<Int>): Unit {
    var total: Int = 0
    for (x in xs) {
        total = total + x
    }
    println("child: " + text + " " + total.toString())
}

// The spawner is a plain function, and it returns before the queue's workers run the child:
// its locals are a dead frame by then, so a child reading the spawner's storage would read
// garbage. The copy is what it reads.
fun spawnOne(): Unit {
    val s: Str = "alpha"
    val xs: List<Int> = listOf(1, 2, 3)
    tasksEnqueue(tellTask(s, xs))
}

fun main(): Int {
    tasksCompute(16, 4)
    spawnOne()
    tasksDrain()
    println("drained")
    return 0
}
