# `suspend`: colorless async, ref-counted tasks

The goal: a program suspends where it waits (file I/O, and later sockets), without the
function coloring C#-style `async`/`await` forces on a codebase. The user writes the *leaves*
— the functions that actually wait — and the compiler works out which of their callers can
suspend too, transitively, up to `main`. A function no suspension reaches keeps its signature,
its direct call and its plain C++: **coloring stops where the suspensions do**, which is the
whole point. `examples/async/src/main.kt` is the target program (`copyFile` → two file
leaves, `describe` deliberately synchronous), and `--showAsync` is how the inference is
inspected.

## The pieces

| piece | state |
| --- | --- |
| `x!!` — `Res` payload, or an early `return` of the failure | **done**, `src/parser/Propagate.kt` |
| the coloring pass + `--showAsync` | **done**, `src/sema/Async.kt` |
| the work pool: **named queues** (an `Int` id → that queue's workers) and a structural join | **done**, `src/rtl/tasks.kt`, the `tasks` section of `src/rtl/_res.md`, `stress/tasks` |
| the task header + the loop, proved by a hand-written two-task chain | **done**, the `tasks` section of `src/rtl/_res.md`, `stress/task-chain` |
| `suspend` on a declaration, in place of the `Async<T>` marker (below) | **done** - `src/lex/Scanner.kt`, `src/parser/Parser.kt` (the `IsSuspend` attribute), `src/sema/Async.kt`, `src/parser/Propagate.kt`, `stress/suspend` |
| a call to a suspending callee is a suspension (the coloring's fixed point) | **done**, `src/sema/Async.kt`, `--showAsync` |
| the push machine (a body that suspends → a state machine) | next |
| `asyncRunTransform` / `runAndForget` lowering over the pool | next |
| the file leaves, suspended rather than blocking | next |
| the corpus: file present, file absent | next |

## `suspend` is a modifier on a declaration, not a type

A body that suspends says so with the `suspend` modifier, and its *signature stays the plain
one* — the payload type, no wrapper:

```kt
@SmGen("res", "asyncfs", "simse_async_readFileText")
suspend fun readFileTextAsync(path: Str): Res<Str>
```

There is therefore **no `Async<T>` in the type system at all**: nothing to teach the checker,
nothing a parameter or field can name, no reserved name, and no wrapper for `!!` to look through.
The task instance is still a ref-counted heap frame — `&`-counted, so a task outliving the frame
that started it, and a parent kept alive by a child still running, both just work — but that frame
is the *lowering's*, and a program never names its type. The modifier is required only where the
body cannot show the suspension (a `@SmGen` leaf); an inferred caller may write it as
documentation.

*(Landed: the scanner reserves `suspend`; the parser carries it as the `IsSuspend` attribute
(`src/parser/Parser.kt`); the coloring keys on it (`src/sema/Async.kt`); `Propagate.kt`'s
one-wrapper hop is gone, so `!!` reads a plain `Res<T>`; and `examples/async/src/main.kt`
writes `suspend fun readFileTextAsync(path: Str): Res<Str>` - `stress/suspend` pins the syntax.)*

## No coloring to write

```
async(f) = declared suspend(f)  ∨  ∃ edge f → g with async(g)      -- least fixed point
```

and a call site suspends exactly when its resolved callee is `suspend` — declared or inferred —
and the value the call produces is the callee's own return value. There is **no `await`, and no
`suspend` at a call site** — the call *is* the suspension, which is the "invisible" half of the
feature; the modifier marks only the leaves, where the body is C++. `Async<Async<T>>` is not a
thing because there is no `Async` to nest.

The graph is **name-level**, the approximation the prelude reachability already uses
(`impl_specs/for.md`): a callee is the name a call spells (`f`, `f<T>`, or the member of `x.f`).
Consequences to keep in mind:

- a name two declarations share is one node, so a collision colors conservatively (an
  over-approximation: safe, just slower). Two cuts keep that over-approximation from being
  a refusal (2026-12-21, `stress/suspend-name-collision`): a member call colors the node
  `.f` and a plain call the node `f`, since a call binds across the two never - a program's
  `suspend fun at` no longer colors the prelude's `Span<T>.at`, which no task lowers and
  which the lowering used to refuse, failing the whole transpile from a program the
  prelude's bodies never enter (`src/rtl:23:5: suspend: an extension function is not
  supported yet`; every prelude extension name did it - `size`, `append`, `get`, `toList`,
  `contains`). And the calls a body makes through its own names - a callable parameter, a
  local the walk has passed - reach nothing: `forEach(f)` must not color from a user's
  `suspend fun f` because its own parameter is spelled `f`. A node's color then says which
  declarations *own* it: one that declares `suspend`, or whose own body reaches a colored
  node (`asyncOwnsDecl`), lowers as a task; one that merely shares a colored name stays the
  ordinary function it was, and the type the table carries is the owning declaration's. A
  call site still suspends by the name it spells. `--showAsync` prints the member spelling,
  and its legend says so;
- a call *through a function-typed local or a lambda parameter* has no name to reach, so the
  pass cannot see it. Closed world is what makes the rest knowable — every module is scanned
  and nothing links separately. What such a call could reach is closed at the source of the
  value: **a `suspend fun` has no value** ("Known restrictions", below) - one named where a
  value is expected is the compiler's report at that use, so no indirect call reaches a
  suspension.

`main` is colored like any other function, and becomes the root task the runtime drives.

## Status, calls, and `asyncRunTransform`

A task needs a **status** orthogonal to `branch`: `branch` says *where* in the body execution
stopped, the status says *why it is not running* - `Runnable`, `Running`, `Suspended`, `Done`.
It lives on the ref-counted task header, next to the count, because the runtime sees tasks
through the type-erased base rather than as the generated machine class. Three jobs:

- **the enqueue guard** - `Suspended -> Runnable` enqueues, and a second wake on an already
  `Runnable` or `Done` task is a no-op. Without it a duplicate completion runs the resumption
  body twice, from a branch whose awaited value is being written.
- **the late wake** - a finished task is still alive while its parent reads its result, so
  `Done` is what keeps a trailing completion from re-entering a machine that returned.
- **the sync-completion fast path** - the suspension is conditional on the child's status:
  `if (child.status != Done) { suspend }`, so a callee that never waited leaves the caller
  runnable, with no frame and no round trip.

A *call* to an async function creates the task and awaits it: a call is a spawn and a wait in
one, and it is where a suspension comes from. **Concurrency has exactly one constructor**,
`asyncRunTransform`: a list of items, a transformer, one task per item, joined structurally, one
result per item in input order.

```kt
fun asyncRunTransform<T, TResult>(
    items: *List<T>, transformer: (T, *TaskToken) -> Res<TResult>
): List<Res<TResult>>
```

`runAsync` (a fixed-arity tuple of thunks returning a `Pair`) was in the design and is **dropped**:
it is the same machinery, and two compiler-known constructs for one idea is one too many. What the
drop costs is honest and small - two tasks of *different* types can no longer be started together
directly, so a heterogeneous fan-out models its jobs as items and dispatches in the transformer,
while same-typed thunks are simply items whose transformer calls them. `Pair` drops off the
requirements with it.

The fan-out is **dynamic** (`items.size()`), so unlike a fixed-arity form it cannot be unrolled
into N children: the lowering needs a **list of child handles in the frame** and a
**pending-children count** the join drains. That is why `asyncRunTransform` is compiler-known -
like `listOf` and its `Pack` instruction (`impl_specs/linear-il.md`) - with the signature above,
which is the price of the one shape a server actually wants. It is also why the language needs no
`spawn` keyword and no `join`: **a task is never a first-class value**, a suspension has no type to
spell, and a task's handle is always the compiler's storage for it.

The token is a **borrow** (`*TaskToken`), not a copy: a copy would carry its own cancelled flag, so
cancellation would not be shared. `items` is borrowed too, which only the structural join makes
safe - a task may borrow what outlives it, and nothing else. Cancellation is **cooperative and
explicit**: `token.validate(): Res<Unit>` is the check, `token.validate()!!` is how a transformer
surfaces it (the message carried into *that item's* `Res<TResult>` by the ordinary `!!` remap
path), and `asyncRunTransform` cancels the token when an item fails so the rest notice at their next
check. A task that never checks runs to completion and keeps its result. Testing the token
automatically at every suspension was the alternative and is **not** taken: it would put a token
reference in every task header and a test at every resume, taxing every async function in the
program to serve one pattern.

Results are per item rather than `Res<List<TResult>>`, so a failure is information about *that*
item; a caller who wants "stop at the first failure" folds the list.

**`!!` inside a lambda works, so the transformer can be an inline lambda.** A lambda has no
declared return type, but it does not need one: the target is the `ReturnType` of the *parameter's
function type*, which is reachable syntactically from the callee's declaration.
`src/parser/Propagate.kt` resolves the callee by name, takes its `Param` at the lambda's argument
position, and reads the result out of the `TypeFunction` node; the pass runs over lambda arguments
first, so their `!!` belongs to *their* result and the enclosing function need not answer a `Res`
itself. `stress/propagate-lambda` covers both paths inside a lambda - the identity one and the
remap one - with a `main` that returns an `Int`.

The cost of that reach is that the lookup is **name-level**, one of the approximations this compiler
uses twice now (the coloring pass does the same): a name two declarations share resolves to the
first, which can cost the identity path but never correctness, because the remap form is always
right. Because a lambda's target is often a *prelude* declaration (`asyncRunTransform`), the pass
runs once in the driver, after every module including the prelude is parsed, rather than per module
as it did when the target was only ever the enclosing function's own return type. A lambda the pass
cannot place - no resolvable callee, or a parameter that is not a function type - is left alone
unless it holds a `!!`, which is reported rather than handed to the C++ compiler.

The API takes results rather than **write-back closures**, and that is not stylistic: Simse
lambdas capture **by value**, so `(item) -> { text = readFile(); }` assigns to the lambda's own copy
of `text` and the enclosing local never changes - silently, with no diagnostic. Reference captures
are a deferred feature, and even with them two tasks writing one location is cross-task shared
state, which is what the pool rule forbids.

The status and the pending-children count remain, but they are the *lowering's* business rather
than an ABI a program can see. Slice 1 keeps **structural joins only**: a join that awaits all of
its children has a deterministic result whatever order the pool answered in. A "first one wins"
race does not, so it is a separate, deliberate construct rather than something the queue gives
away.

Independence is **`runAndForget(...)`**: the accept loop hands a request to a task the loop owns
and never joins - the root's rule one level down - so N requests stay in flight while it keeps
accepting. It is the same start-one machinery a call uses, minus the join, and a task nobody
joined is freed when it completes because the loop holds the only reference to it.

## The machine is *push*, where `yield` is *pull*

`yield` is driven by its caller (`advance()`), a suspending function's task is driven by what it
waits on:

| | `..T` yieldable | a `suspend` task |
| --- | --- | --- |
| who drives it | the caller pulls, `advance() -> Bool` | the callee pushes: it resumes the caller |
| lifetime | a stack value, or `&`-boxed | a counted handle; it outlives the frame that started it |
| result | `current`, re-read per step | delivered once, into the caller |

The lowering is a statement rewrite still (`src/linear/Task.kt`, on what is left of
`linear/Yield.kt`) — the field collection, the `branch` dispatcher, the resume labels, the
label/goto form — and `src/codegen/CgTask.kt` emits it. The `yield` machine it was modelled
on is lowered to the form directly now, a kit writing the suspension and a pass making the
instance (`impl_specs/yield.md`); the task follows it (`impl_specs/linear-form-next-session.md`,
step 3). What differs is the code *at* the point, exactly as the surface differs:

- **a suspension** (`val x = f(args)`, `f` async): create the child task, hand it a counted
  reference to `this`, set the branch, `return` (this is the suspension); the resume label reads
  the child's result into `x`.
- **`return v`**: store `v` as the result, release the parent reference as described below,
  resume the parent.
- anything the body does between suspensions is ordinary linear code, unchanged.

**Sync completion.** A callee that finishes without suspending must return its result directly —
no allocation, no resume round trip. Without this an async call that never actually waits would
cost a frame and a trampoline bounce, which is the performance objection to coloring in the
first place.

**No cycle.** The parent holds a counted reference to the child (it must read the child's result
after the child finishes) and the child holds one to the parent (it must resume it) — so during
a suspension the two hold each other. The order of release is what keeps that from being a leak:
the child **drops its parent reference before resuming the parent**, and the parent **drops its
child reference after reading the result**. The only interval in which both counts are live is
the suspension, and it always ends in one of those two releases. The child's death is deferred to
the end of its **completion step** by the **worker's guard**: the thread that runs a task retains
it across `run()` and reads its status before releasing, because the parent - on another worker,
under a compute queue - may drop the last external reference to the child while the child's own
frame is still on the stack.

Where the parent's drop goes is exact, and it is what makes the free lock-free:

- **read the result out first, then drop the handle** (`result = child.result; child = null;`),
  never the other way round - and the result must be a *value*. A borrow of the child's own
  storage would dangle the moment the child dies; `Res<Str>` and friends are values, so the
  parent can let the child go immediately.
- the last release then happens **on the loop thread, at the resume label**, in ordinary
  single-threaded code, which is the whole reason no lock is needed to free a task.
- the child's death is deferred to the end of its **completion step** by the worker's guard
  above, because the parent drops its handle while that step's frame is still on the stack.
- an **awaited child's handle is not user-visible**: it is the compiler's storage for the
  suspension, dropped at the resume label every time. The slot is dead afterwards, so the
  local merge (`src/linear/MergeSlotsIl.kt`, on the form) can reuse it - the
  handle costs a frame slot during the wait and nothing after it. A **`spawn`ed task's handle
  is** user-visible: an ordinary counted value whose lifetime its own scope decides, dropped
  on `join` or when the name goes out of scope. Two constructions, two lifetimes, one rule.
- a callee that completed **synchronously** has no frame at all: nothing was created, nothing
  suspends, nothing is freed. That is the sync-completion fast path paying off.
- the root is the same rule one level up - the runtime holds `main`'s handle and drops it when
  the root completes.

## The runtime: a loop, and a small pool behind queues

The target is a small Express-like HTTP server, and it decides the shape: a **loop thread**
hosting **one task per request**, and a **small pool of worker threads (about four)** doing the
work that has to block or burn CPU - file reads and writes, gzip. The two sides meet at
**queues**, which is why queues belong to the ABI rather than to a runtime's internals:

| queue | direction | carries |
| --- | --- | --- |
| work | loop -> pool | a job: a value-only input (a path, a buffer, a level) |
| completion | pool -> loop | the job's result value, and which task was waiting for it |

### Named queues, and the id is the app's

Work is not one queue but a **table of them, each identified by an `Int` the program chooses**
(`tasksQueue(id, threads)`, `src/rtl/tasks.kt`). The runtime creates nothing on its own; these
are the conventional ids and the counts the examples use:

| id | queue | threads | who submits |
| --- | --- | --- | --- |
| 0 | accept | 1 | an accept thread — a *producer*, handing the loop a connection |
| 1 | file read | 2 | the loop, through a read leaf |
| 2 | file write | 2 | the loop, through a write leaf |
| 3 | socket read | 2 | the loop, through a socket-read leaf |
| 4 | socket write | 2 | the loop, through a socket-write leaf |
| 16+ | the app's own | — | the app |

**The thread count is the knob, and the reason to split queues at all is isolation.** A queue's
threads *are* that kind's concurrency — a blocking leaf holds its worker for the whole wait — so
more threads is more concurrency for that kind, while two queues of the same kind are not extra
capacity, they are a slow kind that cannot starve another. A submit to a queue nobody made still
runs: it creates the queue with one worker, so a missing `tasksQueue` is a pool of one rather
than a job that never runs. A program's own queues should start at 16 so a later default cannot
collide with them.

The accept queue differs in one way: it is a **producer**, not a consumer. An accept thread
blocks in `accept` and hands the loop a connection — a socket is an `Int64`, so it crosses a
queue like any other value — and the loop starts the request task. That keeps a blocking `accept`
off the loop while the loop stays the only place a task is touched.

**Completion is one shared side**, whichever queue ran the job: the loop is the only reader, so
there is one place to wait and one place a task is written. The item is *tagged* by the kind of
work it answers — a read's text, an accept's socket — because the loop has to deliver it to the
right sort of waiting task; today only file reads exist, so today it is a slot and a `Str`.

**Synchronization is the queue's, and nothing else's.** The code a *job* runs is **functional** - a
pure function of the values it was handed, in and out by value, no `&T` and no file-level
static - so there is no shared mutable state for a lock to protect and no race to lose, by
construction rather than by luck. A socket is an `Int64` and crosses like any other value; what
two jobs on one socket do concurrently (a read and a write) is the kernel's own serialization,
not something the pool arbitrates. The language's counts stay **non-atomic**: only values cross a
queue, never a counted handle, so no `&T` is ever reachable from two threads. A reference is
**transferred under the queue's lock** - the enqueue retains, the dequeue takes ownership, both
inside the same critical section - and otherwise a value has exactly one owner. That is the whole
of the requirement, and it is affordable exactly where it is paid: a mutex is tens of nanoseconds
uncontended, and the two acquisitions a job costs sit next to a file read or a socket send.

A **compute** queue carries tasks rather than jobs (`tasksCompute`), so a task may run on one of
its workers and be resumed by another; a task's state is owned by whichever thread is running it,
handed over under the same queue lock. That is why the task header's own count must be **atomic**
(`src/rtl/_res.md`): the worker that runs a task's completion and the parent it resumes are two
threads, and either may be the one that drops the last reference. The worker holds a reference
across `run()`, so a task cannot be freed under its own completion step; no per-task mutex is
needed, because the count is the only shared field and it is one atomic word.

A **spawned** task's own reference, the one its creation left in nobody's hands, is dropped by the
thread that runs its body to the end, in `finish()`, under that guard. It used to be dropped by
whichever runner saw `Done` after `run()`, and there can be two of those: the thread that ran the
task's *last suspension* can be delayed just past `run()`'s return while another resumes the task
and runs it to the end, and then both see `Done`, both drop, and the frame is freed under the
second one's guard. `stress/task-lifetime` shows it under AddressSanitizer in 97 runs of 1600,
sixteen at a time; in a plain build the second drop lands in a freed block, and about one run in
300 ended with the program's own output lost on the way out, exit 0. A runner now drops its guard
and nothing else, and **completion is once**, as the resume is: `finish` answers false for a body
already Done, and `completed` is not called for it.

Three structures, and only two of them are shared:

| structure | who touches it | protection |
| --- | --- | --- |
| ready queue (which task runs next) | the loop only | none - single-threaded, and the FIFO order determinism rests on |
| a compute queue's task list | that queue's workers | one mutex + condition variable |
| a task header's count | the worker running it and the parent it resumes | one atomic word |
| work queue | loop -> pool | one mutex + condition variable |
| completion queue | pool -> loop | one mutex + condition variable |

**Values cross the boundary; handles never do.** This is the rule the whole thing rests on. The
language's `&T` counts are *not* atomic (`specs/memory-model.md`, single-threaded counting), so a
counted handle must never be reachable from two threads at once. A `Str`/`List`/`Dictionary` is
uniquely owned by value semantics, so *moving* one across a queue is safe with no lock and no
atomic refcount; sharing an `&T` would not be. Every task frame, every machine's state and every
status transition therefore stays on the loop thread - the pool sees inputs and answers outputs
and knows nothing about tasks.

That is what "functional style" has to mean, made checkable: a function is **pool-schedulable**
when it takes and returns only value types (no `&T`, no `*T`), reads no file-level `var` static,
and calls only pool-schedulable functions and RTL jobs. Closed world makes that a static check.
Such a function can be handed to the pool as a job; anything else can only run on the loop.

The loop's idle point is a blocking pop on the completion queue: the one place the runtime
waits, and the only place a lock is ever taken. (`README.md` and `docs/state-of-the-field.md`
promise **no threads** today. That becomes "no threads for a program's own logic; a fixed pool
inside the RTL for work that is a pure function of its inputs", and `specs/memory-model.md`
needs that sentence before the pool lands - the counts stay single-threaded, and the reason they
may is the rule above.)

## The runtime

Single-threaded and deterministic, because the repository's strongest invariants are
byte-identical output and behaviour that does not vary between runs — so **the resume order is
pinned** (FIFO), and nothing depends on an unordered container.

- `main`'s task is the root; the runtime drives it to completion and answers its exit code.
- A job is submitted to the work queue and the submitting task suspends; the pool answers on the
  completion queue, and the loop marks the waiting task `Runnable`, enqueues it and runs it.
  Nothing spins: when the ready queue is empty the loop blocks on the completion queue, which is
  all that is left of the "close the world" step.
- The leaves are the RTL's: `suspend fun readFileTextAsync(path: Str): Res<Str>` and
  `suspend fun writeFileAsync(path: Str, text: Str): Res<Int>`, returning `Res` because a file may
  not exist. A missing file is then an ordinary value: `!!` propagates it, no exception and no
  callback. They are `@SmGen("res", ...)` declarations, so the runtime's C++ lives in a resource
  section like the rest of the platform's operations (`impl_specs/generators.md`).

The corpus case is the program in `examples/async/`, run twice: the file present (the copy
succeeds and the byte count is printed) and the file absent (the failure propagates out of
`copyFile` through `!!` and `main` reports it).

## The emitted shapes (`linear/Async.kt`, `codegen`) - what is left to write

The design above is settled; these are the concrete shapes step 4 has to produce, recorded so it can
be written without re-deriving anything. Each async function becomes a task class, reified per
instantiation and named like the machine is (`<fn>_task`, `<outer>_<fn>_task` for an extension).

**The class:** `branch` (0 = start, `k` = the k-th suspension, `-1` = done - the `yield` convention,
so the dispatcher is the same chain of conditional jumps the yield machine's kit writes
(`machineTest`, `src/linear/LinearFormMachine.kt`), with the
resume entry where `advance()` was); the parameters and every local that lives across a suspension;
`result` (the callee's own return type, what `return v` stores); the refcount, `status` and `parent`
in the shared header; one child-handle field per suspension; and a pending-children count in a body
that fans out.

**Where the class is written.** On the prototype pass, at its function's place - and a field
whose type is a machine names the class of *another* function, a generator's, which C++ wants
defined first. So a struct goes after the structs its fields name by value (`Emitter.structWaits`,
`src/codegen/CgEmitFn.kt`): one whose machine a *later* function writes waits, and is written
once that function has been. A machine follows the same rule for the machines it holds, so one
rule serves a task declared before the generator it holds and a generator declared before the
one it loops over ("A machine in a task", below). A program whose structs stand in that order
already is emitted exactly as it stood.

**A suspension** (`val x = f(args)`, `f` async):

```cpp
_sm_task1 = ns_f_task_new(args);      // counted handle, status Runnable, branch 0
if (_sm_task1->status != Done) {      // it really suspended
    _sm_task1->parent = this;         // the child holds the parent (counted)
    this->branch = k;
    return;                           // suspend
}
Lk:;                                  // resumed by the child
x = _sm_task1->result;                // read the value out *before* the drop
_sm_task1 = null;                     // Done, so this is the last reference: it frees
```

The `if` *is* the sync-completion fast path: a callee that ran to completion never suspends the
caller, so there is no status write, no branch and no round trip - and no frame, because nothing
suspended. That is why the check is worth having on every call.

**A `return v`:**

```cpp
this->result = v;
this->branch = -1;
this->status = Done;
auto p = this->parent;
this->parent = null;                  // release the parent *before* resuming it
if (p != null) p->resume();           // the child resumes the caller
return;
```

The order matters twice over: the parent must not be kept alive by a finished child, and the
completing child needs a **self-reference across `p->resume()`** because the parent drops its last
external reference to it inside that call.

**Where it hooks:** the yield's rewrite was called from the pipeline in `src/linear/Linear.kt`,
and this lowering went after it, keyed on the coloring table (`src/sema/Async.kt`), refusing a
body that also yields (the last of the restrictions below). The yield machine is lowered from
the ops now (`impl_specs/yield.md`); the task's rewrite (`lowerTask`, called by its emitter,
`emitTask` in `src/codegen/CgTask.kt`) still reads the statements the three statement stages
lower, and moves to the ops next (`impl_specs/linear-form-next-session.md`, step 3). The
emitter has `emitTask` beside `emitMachineLowered`, and the
suspension is spelled with instruction forms that already exist (`Call`, `GetField`, `Assign`,
`IfTrue`, `Return`) - the one thing the IL does not have today is a `Return` out of a `void` resume
entry, which is the shape the machine's own method already emits.

**Order of assembly, so each step is verifiable on its own:** the task header and the loop in the
`tasks` section first (a hand-written two-task chain proves the status discipline, the release order
and the loop's idle behaviour with no compiler change at all - **done**, `stress/task-chain`) - the
queues it runs on are already there as *named queues*; then `suspend` on a declaration and in the
coloring (**done**, `stress/suspend`); then the lowering and
`emitTask`, tested against a **synchronous fake leaf** so the whole ABI is exercised with no
threading; then `asyncRunTransform`/`runAndForget`; then the file leaves over the pool and the corpus
case; then the socket leaves and the server.

## Known restrictions to diagnose, not to miscompile

- **A `for` inside a suspending body** is not a restriction any more, and was a miscompile:
  the iterator was a field and kept the address of a span left in a local of `run()`, so
  `suspend fun total(n: Int): Int { for (i in 0 until n) { ... one() ... } }` answered 29890
  for 6 (512 under `--for-walk`, whose index loop leaves a slot *live* across the suspension
  instead). The task's rewrite makes the iterable, and anything else of
  the body that has to cross a suspension, a field (`yldHeldSlots` and `yldLiveSlots`);
  the yield machine reads the same two rules off the ops (`ilMachineHeld` and
  `ilMachineLive`, `impl_specs/yield.md`, "The instance: which slots are fields");
  `stress/yield-for` pins it beside the `yield` shapes. A plain temporary made before a
  suspension and read after it (`pairOf(g(7), one())`) was lost the same way, and is kept
  the same way. So was a view of a *literal* (`val v: StrView = spanOfStr("wxyz")`, a
  suspending call, then a read of `v`): the text's storage is made after the rewrite by
  the IL's frame, where no walk could name it. The task's rewrite binds such a literal to
  a declared local first (`yldBindAddressedLiterals`); on the yield path the literal is a
  slot the lowerer makes and the held rule keeps it (`impl_specs/yield.md`, "The instance:
  which slots are fields"); `stress/yield-for`'s `heldView` pins it, and answered `4:`
  followed by four nulls. Still refused: a body that both yields and suspends.
- **A task factory's argument through a local** is not a restriction any more, and was a
  miscompile: `suspend fun main() { val k: Int = 3; tasksSpawn(workTask(k)) }` built the child
  with `0`. The lowering leaves the factory's handle in a slot of its own, and that slot had
  no type - the factories are declared after the program's facts are collected
  (`collectFacts` runs before `collectAsync`), so the type pass cannot name what they answer -
  so it kept its initializer, and `TskMachinery.method` hoists every slot's declaration above
  the dispatcher: the call ran at the top of *every* entry, before the statement that sets
  `k`. The slot takes the factory's type now (`tskFactoryHandleType`: `*Unit`, the one type
  this lowering knows) and is split the way the finishing splits a typed slot - the bare
  declaration up, the call as an assignment where it was written. `stress/spawn` pins it, and
  answered `1 2 0 done`. A slot whose type nothing names still keeps its initializer, `auto`
  needing one at the declaration.
- **A container argument to a `suspend fun`** is not a restriction any more, and the repair
  was the task rewrite's to make. The call is spelled through the factory (`<f>Task`), which
  takes the function's parameters as the borrow rewrite left them - a container the body only
  reads is a pointer. Every other call converts its arguments per the callee's declaration
  (`convertArgument`, `packArguments`, `src/linear/LinearFormExpr.kt`), but the factory has no
  declaration the lowering can read: it is registered in the emitter's table after the
  program's facts are collected. So its call reached C++ with its arguments as written - a
  `Str` where the factory wanted a `Str*` (`C2664`; `suspend fun sizeOf(text: Str)` called as
  `sizeOf(s)`), three arguments for one parameter when the call packed (`C2660`), and never a
  copy. A scalar parameter happened to work, a scalar being passed as written.

  **The rule** (`TskMachinery.factoryArgument`, `src/linear/Task.kt`). The rewrite converts
  each argument where it builds the factory call. A pointer parameter is the borrow, and here
  the borrow outlives the call - the callee reads through the address when *its* task runs,
  after the caller's step has returned - so the address has to be storage that lives as long
  as the caller. The child holds the caller, counted, while it runs (`Task::suspendOn`), and
  the caller resumes only once the child has finished: a field of the caller's task is exactly
  that, and a static is the program's. A declared local is a field; so is a lowering's slot
  the suspension names (`collectHeldSlots`); a literal is bound to one first
  (`yldBindAddressedLiterals`); and anything else - a slot that stayed a local, a value made
  in the argument - is copied into a field of its own (`_sm_arg<n>`). In the emitted C++ every
  factory call takes `simse_addressOf(this->_sm_f<n>)`, the address of a member or an element
  of one, or `&<static>`; the one address it must not take, that of a local of the step, would
  have built and read a dead frame. By value the argument is the callee's own copy, as for any
  call: a callee that writes its parameter still gets one, and the caller's variable is what
  it was (`abc 5`; `6 3`). An argument that already is an address, or a handle, goes as
  written - `totalOf(*ys)` and `totalOf(p)` are as before (`stress/yield-for`).

  **A pack is built in a field (step 12).** `totalOf(1, 2, 3)`, to a callee taking
  `List<Int>`: one fresh list, which the callee reads when *its* task runs - so the task
  rewrite makes it in a field of the caller's task, before the factory call (`suspension`:
  `this->_sm_arg<n> = listOf(elements...)`, the elements lowered like any argument), and
  hands it on as any field's value: the field's address for a pointer parameter, the field
  itself for a value one. It was `C2660`, then the compiler's report. *Read in the emitted
  C++:* `this->_sm_f9 = _sm_base13; _sm_base15 = simse_addressOf(this->_sm_f9);`
  (`stress/task-pack`). Still refused by C++: the empty pack (`totalOf()`), which has no
  element to type the list by.

  **A spawned task owns what it is handed (step 12).** `tasksSpawn(sizeOfTask(s))` spells
  the factory call itself, and it is no suspension of the rewrite's: it was refused by C++
  (`C2664`), and that was the sound side - `tasksSpawn` hands the loop "a fresh, parentless
  task" (`src/rtl/tasks.kt`), so nothing keeps the spawner alive for it, and a container it
  reads has to be a copy. Now a factory the program spells itself has a twin
  (`Emitter.emitTaskTwin`, `src/codegen/CgTask.kt`): the same name, taking the borrowed
  containers by value - the parameters that are pointers to a container owning its storage
  (`Str`, `List`, `Array`, `Dictionary`), never a view, whose copy still looks into the
  original's. Each is copied into a field the task owns (`_sm_own<n>`), and the borrowed
  field is pointed at the copy. C++ picks the twin for a call by value and the original for
  a call by address, which is the programmer's own pointer. The twin is written only for a
  factory the program spells itself (`collectProgramNames` has the callee's name before any
  rewrite runs): an awaited call never spells it, and is emitted as it always was - the
  corpus's task cases byte for byte. *Pinned:* `stress/task-spawn-copy` - a plain function
  enqueues a child with a `Str` and a `List` on a compute queue and returns, so its locals
  are a dead frame by the time the child runs; the child answers from its copies
  (`child: alpha 6`). *Found on the way, and not this rule's:* a *plain* `main` that awaits
  a task which spawns a child, then calls `tasksDrain()`, never returns - on the compiler
  before this change too, and with a scalar (`impl_specs/linear-form-plan.md`, step 12); a
  suspending `main` runs the same program.

  **The literal's way in was another hole.** A read-only callee whose one call site passes a
  literal builds, because the constant-parameter fold removes the parameter
  (`impl_specs/const-params.md`). A callee that *writes* its parameter was refused its own
  assignment (`cannot assign to val 'text'`): the fold had made it a `val`. The fold declines
  a parameter the body writes now, and the literal is the callee's copy like any other.
- **A machine in a task** is not a restriction any more, and the repair was emission's. A task
  keeps a machine as a field by value - one declared in a local (`val m =
  text.splitIter('\n')`), one a `for` iterates, one a lowering's slot a call reads by address
  - and a machine's class is written where *its* function stands on the prototype pass. A task
  declared before the generator it holds named a class C++ had not seen (`C3646`, from the
  emitted file, with no report of the compiler's), with no way out in the source when the
  machine was a module's.

  **The rule** (`Emitter.structWaits`, "Where the class is written"): a struct goes after the
  structs its fields name by value. One whose machine a later function writes waits - the
  function joins a list - and is written once the function that makes the machine has been,
  lowered anew as a task is on each pass, and again while one written is what another waits
  for: `chain` waits for `outer`, `outer` for `inner`, and the emitted order is `inner`,
  `outer`, `chain_task`. A machine follows the same rule for the machines it holds, which was
  the field page's "a generator over a later generator". What waits at the pass's end names a
  machine the pass never writes; it is written there, in function order, for C++ to refuse by
  name as it would have. So nothing can come out wrong that compiles: either the struct
  follows its machines, or C++ says which it does not.

  **Pinned:** `stress/task-machine` - a module's machine in a `for`'s slot, one declared in a
  local and read before and after a suspension, one declared before its task (the order as it
  stood), the chain above, and a generator declared before the one it loops over
  (`chain: 307`, `genlater: 101 102 103`, from the source). On the previous compiler it is
  `C3646`. **The count came first:** 23 task fields of machine type in the corpus, all in
  `stress/yield-for`, each already after its machine, and none in the tree - so no golden moved
  and the tree's bytes are main's compiler's own. **The linq call on the field, closed by the
  next commit.** With the order right, `val m = ptrGen(ys)`, a suspension, `m.toList()` was
  refused one step later (`C2664`): the receiver slot is the field's *address*, typed `M*`;
  `ilCallNode` reads through it for the argument, and `attachMachineCallArgs` attached that
  same slot's type as the call's `_SmIter` argument - the pointer, where the template takes
  the class. It reads through as `ilCallNode` does now, and the call is
  `ns1_toList<Int, M>(simse_addressOf((*simse_addressOf(this->_sm_f2))))` - the class, on the
  argument as before (`stress/task-machine`'s `held` and `slotLinq`; in a plain function the
  same call always built). (`.toList()` on a `..Int` machine is
  a wrong program, whatever holds it - the linq methods are declared for `Yieldable<*T>` - and
  is the "resolves to nothing" report of step 12's next commit.)

  `stress/task-argument` pins it, in both configurations, and did not build before: a `Str`
  and a `List<Int>` read from a declared local, a call's result, a suspending caller's own
  field, a static, and after an await of the callee's own; the two writing callees; the
  literal to a writing callee; and the fold's shape in a plain function.
- **A suspension in a condition** is not a restriction any more: `while (i + one() <= n)`,
  `if (one() + i > 2)` build and answer what the source says (`stress/task-condition`: 21
  for `total(6)`, and the third element for `firstBig`). It was rejected, with a report that
  pointed into the prelude instead of the condition (`src/rtl:199:31: unsupported type 'T'`),
  and the page still said so on 2026-12-05; the case pins what the compiler does.
- **A `suspend fun` has no value.** `applyIndirect(leaf, 7)`, with `fun applyIndirect(f: () ->
  Int, n: Int)` and a `suspend fun leaf()`: `leaf` lowers to a task, and no function of its
  name is left to call, so the program transpiled and C++ refused the name (`C2065`:
  `'ns1_leaf': undeclared identifier`). The coloring is name-level and cannot see the
  indirect call; what it can see is the use that would feed it. `collectAsync` walks the
  program once the suspending names are known and refuses one where a value is expected - an
  argument, a store, a return - at that use (`asyncRefuseAsValue`;
  `stress/diagnostic-task-value`). A call's callee is not that, and a local that shadows the
  name is its own: the type pass gives it another type, and it stands.
- **A `suspend fun` that returns a view of its own storage** is refused, and was a miscompile:
  `return spanOf(listOf(n, n + 1))`, or a span of any of the task's locals, is not a wrong
  slot. The caller copies the result out of the task and then releases the task
  (`<f>_smResult(handle)`, then `simse_tasksReleaseHandle`), so the view is dead on arrival
  whatever the task kept its storage in - `suspend fun view(n: Int): Span<Int>` answering
  `spanOf(listOf(n, n + 1))` read `1, 1` for `7, 8`. It is the borrow rule (`src/rtl/Span.kt`:
  the list must outlive the span), and no slot rule can keep it. So it is the compiler's
  report, at the `return`, naming the rule and the two ways out; before it the program
  compiled. Five shapes are pinned, each a folder of its own: a list made in the `return`
  (`stress/diagnostic-task-view`), a list the task declares (`-local`), a literal
  (`-literal` - the text is a copy the task holds), a view stored into a list of views
  through a method (`-stored`), and one handed to a callee by value (`-by-value`).

  **The rule** (`TskMachinery.returnedViewsOwn`, `src/linear/Task.kt`). *A view* is the
  declared return type through its aliases (`Span<T>`, `StrView`) - never a callee's name; a
  task that does not answer one is not asked. *The task's own storage* is the storage of every
  name the body declares - its locals, its lowering slots (locals of `run()`) - and of a
  parameter it holds by value, which is the task's copy. The caller's storage is reached
  through an indirection: a pointer parameter, directly or through a copy of the pointer, or a
  view handed in. A static is the program's. A parameter is read as the borrow rewrite left it
  - one the body only reads has been a pointer since before the type pass.

  Every value is read by the type the type pass gives it (`semTypeOfExpr`: the pass's answer
  for one expression, under the body's names). A value that *holds* an indirection - a view, a
  pointer, a counted reference, read out of a name or out of a part of one - reaches storage of
  its own: where it points is asked of the name's definitions, so a list of views of the
  caller's list can hand one of them back. Anything else is stored where the place it was read
  from is, and a callee *reading through* it - the receiver of a member call, an argument at a
  pointer parameter (by the callee's declaration, `yldArgumentAddressed`) - is lent that
  storage. A call is read by what it may view: its receiver, its arguments at pointer
  positions, and by value the views and the indirections it is handed, which it may hand back;
  a construction takes every argument by value. A definition is an initializer or an
  assignment. What else the body stores into a name is read once, before the rewrite: a method
  called on it with arguments stores what those arguments are - `parts.append(spanOf(*ys))` is
  refused, `parts.append(v)` of the caller's view is not; a callee it is handed to by address
  any other way may store anything; and so may a method of a class the program declares, which
  sees its own object. What the walk cannot read is reported, never passed: a refusal is the
  status quo's wrong answer turned into a report.

  `stress/task-view` is the control, nine shapes that build and answer what their source says:
  the owner returned; `spanOf(xs)` on a pointer parameter, directly; the same held in a field
  of the task across a suspension and sliced; through a copy of the pointer; a view handed in
  and handed back; a view of a static; a view built in the `return` itself
  (`spanOf(xs).slice(1)`); one out of a list of views of the caller's list that the task made;
  and one out of a data class the task made from it. All nine answer the same under the
  previous compiler, and the last three are shapes a coarser first cut of the rule refused -
  it read every local of the task as its storage whole. Beyond the cases, thirty-seven
  throwaway shapes were transpiled,
  compiled and run before and after (2026-12-05): seventeen that read a dead frame are refused
  at their `return`, thirteen that were right build and answer what they did, and seven are
  another question's (below, and step 11's argument). By the sources, no task in the
  compiler's tree, in the examples or in the benchmarks answers a view, so the refusal moves
  no program but its own cases.

  **What it does not read.** A view *inside* what a task returns - `Opt<Span<Int>>`, a data
  class with a view for a field - is not asked: the declared return type is not a view, and
  those programs read the dead frame they read before. A plain function is the same hole
  (`fun f(): Span<Int>` returning a view of its own local), which says it is the borrow rule's,
  in every function - recorded here, not closed. And the walk is conservative where a callee
  makes the views: a method called on a local of the task is read as lending it that local's
  storage, whatever its result looks into. Hand the task a pointer and build from it instead
  (`return spanOfStr(text).slice(0, n)`).

  Workaround, which is what the report says: return the owner (`List<Int>`, a `Str`), or view
  the caller's storage through a pointer parameter (`spanOf(*xs)`).
- **An indirect call** that could reach a suspension (above).
- **A task in a value position** is not a restriction any more: with `suspend` a modifier rather
  than `Async<T>` a type, there is no type to write in a parameter, a field or a local - the
  lowering's storage for a suspension is the compiler's, and a program cannot name it at all.

## Status

Done: `!!` (`src/parser/Propagate.kt`, `stress/propagate`), **including inside a lambda** -
the target is the parameter's function-type result, so a transformer can be an inline lambda
(`stress/propagate-lambda`); the coloring with its dump -
`src/sema/Async.kt`, `--showAsync`, checked against `examples/async/src/main.kt`
(`copyFile` and `main` inferred async, the two leaves declared, `describe` and the whole prelude
synchronous, and the compiler's own 903 declarations all synchronous); and the **work pool as
named queues** (`src/rtl/tasks.kt` + the `tasks` section, `stress/tasks`) - the half of the
runtime that has nothing to do with tasks: an `Int`-identified queue per kind with its own
workers, a reference transferred under the queue's lock, values crossing and handles never, one
shared completion side, and a structural join. Its surface is synchronous on purpose - submit,
join, read what settled - so it could be built and verified before any of the machine work
started. *(The pool was rewritten from one work queue to the named-queue table while the server
was being designed; the compiler's own emitted bytes did not move, because nothing under
`src` reaches the pool.)*

The **task header and the loop** are done as well, proved by a hand-written two-task chain rather
than by the lowering (`stress/task-chain`): the ref-counted frame with a status orthogonal to
`branch`, the loop-only ready queue, the `Suspended -> Runnable` enqueue guard, and the release
order - the child drops its parent reference *before* resuming it, and the parent reads the result
*before* dropping the child - all exercised with no machine, no compiler change and no thread.
`emitTask` replaces the chain; the header and the loop are what it emits against. The **push
machine and `emitTask`** have since landed on top of it (`src/linear/Task.kt`, `emitTask` in
`src/codegen/Codegen.kt`), with **no fast path** - every suspension is a heap task the loop runs
(the `ValueTask`-style shortcut is noted in the runtime, not taken). A suspending body lowers to a
task class; a call becomes `<f>_smNew(args)` then `tasksSuspendAt(handle, k)` then a `return`, with
the resume label reading `<f>_smResult(handle)` and releasing it; `return v` stores `result` and
calls `tasksFinish()`. The protocol is free functions over an opaque `RawPtr` handle (`tasksBranch`,
`tasksSuspendAt`, `tasksFinish`, `tasksReleaseHandle` in the `tasks` section), so the lowering never
names a task type, and a suspending `main` is the root task (`simse_tasksStart` + `simse_tasksRunLoop`).
`stress/suspend` (`suspend fun answer(): Int { return 42 }`, called by `main`) runs the whole chain:
root enqueued, `answer` created and suspended on, the loop resumes the root, 42 read at the resume
label. The *waiting* leaf is what is still missing, which is the next step.

**A documentation step of its own, deliberately last.** While the machinery is being built,
`ai/`, `README.md`, `docs/state-of-the-field.md`, `docs/language-tour.md` and
`examples/async` are *not* chased: the stress counts and the "no threads" sentence have
already drifted, and the example still writes the body-less leaves. One pass at the end updates
them together - the counts, the `suspend` story, the runtime's opt-in thread pool, and the
example's narrative.

**`suspend` is a declaration modifier** now, and `Async<...>` is gone from the language: the
scanner reserves the keyword, the parser carries the `IsSuspend` attribute (`src/parser/
Parser.kt`, with/without an `@SmGen` attribute), the coloring keys on it (`src/sema/Async.kt`),
and `Propagate.kt`'s one-wrapper hop is dropped, so `!!` reads a plain `Res<T>`. A declaration's
signature keeps its plain return type, so there is nothing for a caller to spell and no reserved
type name - `examples/async/src/main.kt` writes `suspend fun readFileTextAsync(path: Str):
Res<Str>`, and `--showAsync` still infers `copyFile` and `main` while `describe` stays
synchronous. `stress/suspend` pins the syntax (`suspend fun answer(): Int { return 42 }`, called
by `main`).

Next, in order: the **file leaves** - `readFileTextAsync`/`writeFileAsync` as body-less `suspend`
`@SmGen` declarations whose C++ submits to a pool queue and completes the task from the loop's
completion side, plus the corpus case (file present, file absent); then
`asyncRunTransform`/`runAndForget` lowering (the dynamic fan-out, which needs a child-handle list
and a pending count in the frame); then the socket read/write/accept leaves and the async server.
The documentation pass above is last.
