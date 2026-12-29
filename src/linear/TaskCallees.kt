// TaskCallees.kt: the task lowering's callees, placed (impl_specs/for-walk.md, plan step 9). The
// lowering makes two names no declaration answers - `<f>Task`, the child task's factory, and
// `<f>_smResult` (LinearFormTask.kt) - and calls the protocol's three by names no mark places
// (`rtl/tasks.kt`); none is in the borrow fixpoint's tables, and the for-walk refused every loop a
// suspension stood in. The factory is placed as its callee is, by the three tables a call's record
// reads in their order - the factory runs `f`'s body with the arguments as the borrow rewrite left
// them, so what it writes is what `f` writes. The result reader takes the handle by value and
// writes nothing; a protocol call writes a task and the run loop's own state, nothing of the
// program's. The walk's proof reads the table (`ForWalkIl.kt`); the calls' records are left as they
// are - what they write is the proof's question alone.

package linear
import compiler

import parser
import common


// What a synthesized callee writes through, by its name: the argument positions' mask a
// method record carries (`IlMethod.writes`). An entry the table has not is a callee not placed.
var tskCalleeWrites: Dictionary<Str, Str> = Dictionary<Str, Str>()

// The task protocol's three, which the lowering calls by the prelude's own names and no
// mark places (`rtl/tasks.kt`): each writes a task - the one it is handed through its
// handle, position 0, or the current one - and the run loop's own state; nothing of the program's.
fun tskPlaceProtocol(): Unit {
    tskCalleeWrites.insert("tasksFinish", "")
    tskCalleeWrites.insert("tasksSuspendAt", "0")
    tskCalleeWrites.insert("tasksReleaseHandle", "0")
}

// Places the two callees of a suspension of `calleeName`: the read of the child's answer,
// which takes the handle by value and writes nothing.
fun tskPlaceSuspension(calleeName: Str): Unit {
    tskCalleeWrites.insert(calleeName + "_smResult", "")
}

// Places the factory of a suspension of `calleeName`, which is handed `argCount` arguments - the
// callee's own, in their order. What it writes is what the callee writes, by the three tables a
// call's record reads in their order (`ilWritesOf`). A callee no table places leaves the factory
// unplaced - unless the callee's own body says what it writes (`bpBodyWritesOf`, BorrowParams.kt):
// one level deep, every call the body makes placed by the same three tables, positions mapped
// through the fixpoint's classification. That is the body the factory runs, so the events' union is
// the factory's effect; where a call of the body is unplaced, the derivation refuses and the proof's refusal stands.
fun tskPlaceFactory(calleeName: *Str, argCount: Int): Unit {
    val name: Str = *calleeName + "Task"
    val proved: *Str = bpWritesNames.getPtr(calleeName)
    if (proved != null) {
        tskCalleeWrites.insert(name, *proved)
        return
    }
    if (bpCallTrusted(calleeName, *bpTrustedNames)) {
        tskCalleeWrites.insert(name, "")
        return
    }
    if (bpMutatesNames.has(calleeName)) {
        if (argCount > 0) {
            tskCalleeWrites.insert(name, "0")
        } else {
            tskCalleeWrites.insert(name, "")
        }
        return
    }
    val fromBody: Opt<Str> = bpBodyWritesOf(calleeName)
    if (fromBody.hasValue()) {
        tskCalleeWrites.insert(name, fromBody.value())
    }
}

