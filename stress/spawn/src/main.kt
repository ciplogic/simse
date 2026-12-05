package fixtures

// `tasksSpawn` (impl_specs/async.md): the compiler declares a factory per suspend function
// (`workTask` for `work`), and `tasksSpawn` hands the child to the queues and steps aside, so the
// caller does not wait for it. With no compute queue made, every task runs on the caller's own
// queue, so the order is the FIFO order the rest of the runtime pins: the three spawned tasks run
// before `main` resumes to print `done`.

suspend fun work(n: Int): Int {
    println(n)
    return n
}

suspend fun main(): Int {
    tasksSpawn(workTask(1))
    tasksSpawn(workTask(2))
    // The third through a declared local. The factory call is a lowering slot's initializer,
    // and the task rewrite ran those at the top of every entry - before the statement that
    // sets `k` - so the child was built with `0` where the source says `3`.
    val k: Int = 3
    tasksSpawn(workTask(k))
    println("done")
    return 0
}
