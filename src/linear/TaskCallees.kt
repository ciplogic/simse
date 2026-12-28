// TaskCallees.kt
//
// The task lowering's callees, placed (impl_specs/for-walk.md; the linear-form plan's step
// 9). The lowering makes two names no declaration answers - `<f>Task`, the child task's
// factory, and `<f>_smResult`, the read of its answer (LinearFormTask.kt) - and calls the
// protocol's three by names no mark places (`rtl/tasks.kt`). Neither is in the borrow
// fixpoint's tables, a call's IL record says `unplaced`, and the for-walk's proof refused
// every loop a suspension stood in. They are placed here, where they are made.
//
// The factory is placed as its callee is: by the three tables a call's record reads, in
// their order (`ilCallUnplaced`, `ilWritesOf`) - the mask the fixpoint proved of `f`, nothing
// for a callee it proved to write nothing, the receiver for one marked `mutates`. The
// factory runs `f`'s body with the arguments as the borrow rewrite left them, so what it
// writes is what `f` writes. A callee no table places leaves it unplaced, as the tables
// leave its own call, and the proof refuses the loop as before. The result reader takes the
// handle by value and writes nothing; a protocol call writes a task - the one it is handed
// through its handle, position 0, or the current one - and the run loop's own state;
// nothing of the program's.
//
// The walk's proof reads the table (`ForWalkIl.kt`). The calls' records are left as they
// are: the emitter spelled these calls by them before the table existed, and what they
// write is the proof's question alone.

package linear
import compiler

import parser
import common


// What a synthesized callee writes through, by its name: the argument positions' mask a
// method record carries (`IlMethod.writes`). An entry the table has not is a callee not
// placed.
var tskCalleeWrites: Dictionary<Str, Str> = Dictionary<Str, Str>()

// The task protocol's three, which the lowering calls by the prelude's own names and no
// mark places (`rtl/tasks.kt`): each writes a task - the one it is handed through its
// handle, position 0, or the current one - and the run loop's own state; nothing of the
// program's.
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

// Places the factory of a suspension of `calleeName`, a plain function's name, which is
// handed `argCount` arguments - the callee's own, in their order. What it writes is what the
// callee writes, by the three tables a call's record reads (`ilCallUnplaced`,
// `LinearFormSig.kt`) and in their order: the mask the fixpoint proved, nothing for a callee
// proved to write nothing, the receiver for one marked `mutates` (`ilWritesOf`). A callee no
// table places leaves the factory unplaced, as they leave its own call: the proof refuses
// the loop as before - unless the callee's own body says what it writes (`bpBodyWritesOf`,
// BorrowParams.kt): one level deep, every call the body makes placed by the same three
// tables, and the positions they write mapped through the slots the fixpoint's own
// classification recorded. That is the body the factory runs, with the arguments as the
// borrow rewrite left them, so the events' union is the factory's effect; where a call of
// the body is unplaced, or the body writes through what it cannot attribute, the derivation
// refuses and the proof's refusal stands.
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

