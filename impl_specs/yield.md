# `yield`: a state machine, produced by lowering

`yield` is **not a semantic feature**. The parser produces one statement kind for it, and
everything else is a *rewrite*, so nothing in sema, the type pass or the emitter knows what
a yield is:

```text
fun everyOther(n: Int): ..Int {        struct ns1_everyOther_yieldable {
    var i: Int = 0                         Int branch{};   // where the machine is
    while (i < n) {                        Int current{};  // what it last yielded
        if (i % 2 == 0) {                  Int n{};
            yield i                        Int i{};
        }                              };
        i = i + 1                      Bool advance(ns1_everyOther_yieldable* self) {
    }                                      if (self->branch == -1) goto LYend;
}                                          if (self->branch == 1) goto LY1;
                                           self->i = 0;        // branch 0: the start
                                       L1:;
                                       _sm_expr1 = self->i < self->n;
                                       if (!(_sm_expr1)) goto L2;
                                       ...                     // the loop, as labels
                                       self->current = self->i;
                                       self->branch = 1;
                                       return true;
                                   LY1:;                       // the resumption point
                                       ...
                                   LYend:;
                                       self->branch = -1;
                                       return false;
                                   }
                                   ns1_everyOther_yieldable ns1_everyOther(Int n) { ... }
```

The class carries the values that cross a yield and nothing else: it is a plain data class.
The step that advances it is a **free extension function** (`advance(M* self)`), the shape a
lambda's call has (`<sym>_invoke`, `impl_specs/memory-model.md`), so the fields are reached
through `self->` exactly as any receiver function reaches its receiver's. A *generic* machine
is a class template, and the method is a template beside it (`advance(M<T>* self)`); a call
site spells `advance(&m)`. `tryAdvance(M* self, E* out)` - the contract's one method, what
every `for` and every authored machine-receiver body steps with - is generated beside it, as
a wrapper over that step ("One protocol").

## The two pieces of syntax

- `yield <expr>` - a statement, parsed like `return`.
- `..T` in a return position - a marker type: "this body yields `T`". It is **not a
  value type** on its own (`spellable()` refuses a nameless one), but the type pass names the
  machine's class from the creating function (`semMachineType`: `everyOther_yieldable`,
  `Span_iter_yieldable<T>`), so a binding's declaration spells the class rather than an
  `auto`. The parser produces it, the emitter maps it to the machine's class.

A name declared on one receiver **more than once** would give two machines one class, so for
those the parameter types are appended (`Str_splitIter_yieldable_StrView` /
`..._Char`, `semMachineParamSuffix`). `Emitter.computeMachineSuffixes` fills the suffix once,
and both `CgFn.machineSuffix` and `SemFnFact.machineSuffix` carry it, so the struct the factory
defines is the class a slot spells; `SemInfer.memberReturn` prefers the candidate whose
parameters the arguments can reach, which is what picks `Char` for `splitIter(';')`.

## Where the rewrite runs, and why there

**On the linear body** - after `lowerForEmission` (control flow is already labels and gotos,
`if`/`while` are gone, the yielded value is one operand) and after the type pass (a local has
the type its field needs), in `linear::lowerYield` (`src/linear/Yield.kt`):

1. **The fields** are `branch`, `current`, the receiver of an extension function, then the
   parameters and every local the body declares - except the lowering's own storage
   (`isSlotName`), which is per-statement and re-initialised on every entry, so it stays a
   local of the method, *unless it has to be a field after all* (the next section: a field
   holds its address, or it is live across a suspension).
2. **The dispatcher** is a chain of conditional jumps: `if (branch == -1) goto LYend;` then
   `if (branch == n) goto LYn;` for every yield. Branch `0` falls through, so it is the start.
   There is no `switch`: a `when` is already an `if`/`else` chain by this stage.
3. **`yield e`** becomes a named marker, `sm_suspend_point(n, e)`, which `YldMachinery.method`
   then expands to `current = e; branch = n; return true; LYn:;` - the label *is* the
   resumption point. Keeping the suspension distinct from what it lowers to
   (`linear::yldSuspendPoint` / `yldExpandSuspend`) means the control flow around it and the
   suspension itself are lowered separately, so the shape a suspend point takes lives in one
   place and a later pass can see where a body suspends before those points become gotos.
4. **A `return`**, or the end of the body, finishes the machine:
   `branch = -1; return false;` - `yield break`.
5. **A reference of a field** - read or written - is `this.<name>`, so a name that lives
   across a yield lives in the instance. A body name that would collide with one of the
   machine's own members is emitted under a mangled one (`linear::yieldFieldName`,
   `_sm_f_current`): `branch`, `current`, the receiver field and `advance` are the machine's.
6. **A block the hoisting leaves behind** (a local it could not move - a construction the
   backend routes through `initByValue`, a lambda) is walked *into*, not past: its statements
   are collected as fields like any other scope's, its suspend points expand where they stand
   (`yldExpandSuspend` recurses), and the resumption label the dispatcher jumps to is the one
   the block holds. Legal C++, because the rewrite has made every user local a field by then -
   the block declares only the lowering's bare slots, and a jump may cross an uninitialized
   declaration. The container convention is the parser's (`yldContainerStmts`): statements sit
   *under* a `Body` child, named `Stmt` - asking for the child by name answers the container
   node itself, which is what this walk used to do, and a block's contents were invisible to
   the machinery. `stress/yield-block` pins the construction crossing a yield (emission
   golden).

### The slots that become fields: two reasons

The exception in step 1 holds while a slot is one statement's temporary. Two things break
that, and both went wrong quietly for as long as the rewrites have existed - this one and the
task lowering that mirrors it (`impl_specs/async.md`). The corpus never met either, because
every `yield` and every suspension sat in a `while`, whose index is a declared local.

**A slot a field holds the address of.** A `for`'s iterator is a declared local
(`_sm_for<n>`), so a field, and it keeps the *address* of what it iterates - a span machine is
made over the span `spanOf(src)` left in a slot - and reads it on every resume, after the step
that made the span has returned. `for (x in xs) { yield x }` over `[true, false]` answered
`true, true`; a list made in the loop's header gave garbage; the indexed form crashed; and the
task lowering answered 29890 for `total(4) = 6`. Nothing in the body's own code reads that
span, which is why liveness cannot find it.

So a slot is a field when a field holds its address (`yldHeldSlots`, one rule for both
rewrites), and - a span being made from the list it views - when a field holds the address of
what *it* was made from, all the way down:

```
_sm_expr1 = List<Int>{10, 20, 30};     the list owns the storage       a field
_sm_expr2 = spanOf(_sm_expr1);         the span views it               a field
_sm_base3 = _sm_expr2.iterValues();    keeps `&_sm_expr2`
_sm_for4  = _sm_base3;                 a declared local: a field
```

A copy (`_sm_for4 = _sm_base3`) holds what the value held, not the value's own address, so
the copy's source is *followed* - its definitions are read as the copy's - and not kept:
`_sm_base3` stays a local. An address is recognised without asking what the callee does with
it: the receiver of a member call, and an argument that is a name or `&name`, the two
spellings that reach a `*T` parameter (a bare `Int` name is addressed into a `*Int` parameter
too, which is why a scalar is not exempt). That keeps a little more than is needed - the
`Int` count that `slice` takes by value is a field of `Str.splitIter`'s machine now - and
never less. The exact answer is each argument's conversion on the call record
(`impl_specs/linear-form-plan.md`, step 8), which these rewrites run too early to read.

The iterator's address is taken into the instance that is stepped, because a machine is
stepped in place from its first entry: `for` copies the source before the first step, and the
body's initialization runs on the copy. A started machine is not copied under a name, since
`..T` cannot be written in a declaration.

**A slot that is live across a suspension.** The step returns at a suspension and re-enters
after it, so a slot written before it and read after it on some path is not there any more.
Under `--for-walk` the prelude turns a range `for` into an index loop that leaves exactly
that:

```
L1:;  _sm_expr1 = self->to;  ...  _sm_expr1 = i;  i++;  add = one();   <- suspends
LT1:; sum = sum + _sm_expr1 * add;                                   <- reads it
```

`suspend fun total(n: Int)` with that loop answered 512 for 6 - found by the commit loop's
second pass, which runs the corpus with the walk on, after the first pass had passed. And it
is not only loops: a plain temporary made before a suspension and read after it
(`pairOf(g(7), one())`, `one()` the suspending call) read a dead frame too. `yldLiveSlots`
is liveness over the statement list, the labels for the jumps: what each statement reads
before it writes on some path from it on, and a slot live *into* a resume point is a field.
A compound assignment (`x += e`, `i++` - one statement in the parser) reads what it writes,
and the walk reads that read too. That one the correctness review found, and nothing
reaches it as the tree stands - counted, with a print in the new branch, over the
compiler's own tree and the whole corpus in both configurations: no compound assignment
takes a slot for its target (164 take a declared local, in the corpus alone), and a
declared local is a field whatever the walk says. It would have been a silent miscompile
the day a pass folded `x = x + e` into `x += e` on one. The test is the extraction's own
(`isCompoundAssignOp`), since the lowering writes an assignment with no `Op` at all
(`linAssign`) and that one is plain.

**The store the rewrite makes itself.** Both rules read the stores the body makes, and one
store is made after them: a `yield`'s value goes to the machine's `current`. Nothing seeded
it, so a view yielded straight out of a temporary left `current` holding the address of a
local of a step that had returned - `yield spanOf(listOf(i, i + 10))` lists the span's list
in a slot, the span in another, and the consumer crashed, or read whatever was in that frame
(`0:128 1:128 2:128`, `stress/yield-span`). A `yield` is read as the definition of one more
field now (`yldStoredName`): what it stores is followed like any copy, and what that was made
from is kept.

**A literal.** The one storage none of the three rules could name. A view yielded from a
*literal* - `yield spanOfStr("wxyz")` - printed `4`, then whatever was in the frame: the
rewrite sees a call whose argument is a literal, and there is no slot to keep, because the
storage is made after the rewrite, by the IL's frame (`_sm_base<n>`, `LinearFormFrame.kt`), as
a local of the step.

The frame makes that storage for one shape of argument, a literal bound to a pointer
parameter (`convertArgument`), and the callee's declaration says which positions those are -
the same facts the frame reads. So before the fields are collected, a body that is about to
become a machine or a task has every such literal bound to a declared local ahead of the
statement it stands in (`yldBindAddressedLiterals`), and a declared local is a field by the
first rule. The test asks nothing about what the callee does with the address, the rule
`yldAddressedSlots` follows: more than is needed, never less. The binding is made where the
literal's statement is, at any depth of the body, because a declared local is a field
wherever it is declared - so a loop writes the field again at every iteration, and nothing is
hoisted. (Binding the lowering's slot instead, as a top-level declaration, was probed first:
it repairs the plain shape, and the loop's does not compile, the slot being declared inside a
scope around the loop's setup.)

The literal is bound wherever its statement is, not only in a `yield`'s own value, because the
store reads its value through copies: through a declared local of the view (`val v: StrView =
spanOfStr("wxyz"); yield v`) the view was as dead as the literal, the local having been a
field all along - and so was a view of it held across a suspension in a task, which shares
the pass (`impl_specs/async.md`).

In all of these a slot the type pass could not type stays the local it was: there is no field
to make of it.

`stress/yield-for` pins thirteen shapes in both configurations of the loop - a list the caller
owns, a list made in the header, a range, the indexed form, two loops, a suspension in some of
the iterations, a loop in a loop, a machine, a loop that completes before the yield, a
value short-circuit as the yielded value (`stress/short-circuit-value`), and the task
lowering's three - and fails on the previous compiler at its first line. `stress/yield-span`
pins ten shapes of a yielded view - a list made in the loop, a slice of it, a call's result,
two loops deep, the `while` form (whose list was a field all along), a literal, a literal
through a declared local, a literal inside a loop, one two loops deep behind a condition, and
the literal bound by hand to a `val` first, which is what this page used to tell the
programmer to do - and answers `0:128 1:128 2:128` on the previous compiler, and `4:` followed
by the frame for `4:wxyz`.

## A lambda as a machine field

A lambda declared in a yielding body lives across the yields, so it is a field - and a field
needs a type. The closure class is **defined on the fly**: before the rewrite, a stamping pass
(`yldStampClosures`) walks the machine body and names every lambda's class
(`<machineClass>_closure<n>`, stamped on the node as `SmClosure`, a lambda-initializer
declaration getting the class as its type). The class is therefore a *named type* while the
body is still an AST: the field spells it, `lambdaOf` mints no symbol of its own (the stamp is
the name, so extraction and emission cannot disagree), and the machine's own emission defines
the class - forward declaration, invoke declaration, struct - right before the machine struct
that carries it by value (the machine is emitted in the `prototypes` section, which renders
before `closures`, so the later definitions alone would be too late). A generic machine's
closure is a template over the machine's own parameters, threaded through `ilMachineMethod`
into `closure.templateParams`; the field spells `..._closure1<T>` from the closure table.

The capture is the machine's own storage: the lambda's free names are resolved against the
machine's fields (`selfDecl`), the construction reads each one off the instance
(`this.<name>`), and a call through the field (`f(i)`, a member call once `f` is a field) is
materialized into a typed slot and spelled as the free invoke with the field read as its first
argument. A lambda nested inside another is not stamped - its class is named after the closure
that owns it, as in any body. `stress/yield-lambda` pins the three shapes (before the loop,
inside the loop with a capture, a generic machine) in an emission golden, no `auto`.

## One protocol

```kt
val evens = everyOther(10)          // a machine on the stack
var value: Int                      // the slot the step fills
while (evens.tryAdvance(&value)) {  // step it; the element lands in the slot
    println(value.toString())
}
```

`tryAdvance(current: *TItem)` is the machine contract's one method: it steps the machine,
writes what it yielded through the caller's slot, and answers whether there was one.
Nothing is constructed per element - no `Opt<T>` to build, ask `hasValue()` of, and unwrap.
Every `for` form uses it (`impl_specs/for.md`), and so does every authored machine-receiver
body (`modules/linq`, `toValues`). `TItem` carries the element's whole shape: for the pointer
wrap (`iter`) it is `*T`, the element's place, which makes `for (*v in xs)` a borrow rather
than a copy. The two prelude conversions between the forms - `toValues`/`toPtrs` - are
machines themselves, so they change a chain's element without draining it
(`impl_specs/for.md`, "The two conversions").

The lowering generates it beside the machine's own step, as a wrapper over the two-member
surface the machine is built of:

```cpp
Bool tryAdvance(M* self, E* out) {
    if (!advance(self)) { return false; }
    *out = self->current;
    return true;
}
```

**There is no `value()`.** One write through the slot is the whole conversion; a `value()`
accessor would copy the element twice (field into the temporary, temporary into the loop
variable).

`advance()` and the `current` field are still there, and a program may still use them by
hand - `while (evens.advance()) { println(evens.current.toString()) }` (`stress/machines`).
`current` has the *element* type (`..T`'s inner), not `Opt<T>`: the type pass types it so,
which makes a typed binding of it rather than an `auto` the emitter would resolve the wrong
native for. That surface is why the step is a wrapper and not the lowering itself. Folding
`advance` into
`tryAdvance` (the machine writing through `out` where it now writes `current`) would remove
a field and a copy from every machine; it is also a change to a surface programs use, so it
is a decision to take rather than a cleanup. `toPtrs` would still need the old surface: its
yield is the *place* of the source's `current`, and a contract that hands out values cannot
give it.

## A machine as a receiver

A yielding *extension* can take a machine as its receiver
(`fun ..*T.select<T, U>(f: (*T) -> U): ..*U`), which is the shape a LINQ-style pipeline is
built from (`modules/linq/linq.kt`). The receiver can also be spelled through the machine
contract's protocol - `fun Yieldable<*T>.select<T, U>(...)`, with
`protocol fun Yieldable<TStateMachine, TItem> TStateMachine.tryAdvance(current: *TItem): Bool`
declared in the
prelude: the subject `TStateMachine` is the pattern's wildcard (spelled by no one, exactly
as `..*T` spells it) and the remaining argument binds the element. The compiler normalizes
the spelling to the `..T` pattern in place right after `collectGlobal`, keeping the
authored name in a `MachineProtocol` attribute - every reader of `..T` reads it unchanged,
the IL names `Yieldable<*T>` where the bare pattern read `*?`, and the two spellings of one
extension transpile byte for byte identically. Still a constraint, not an interface
(`impl_specs/protocols.md`): no value, no boxing, no vtable.

Two rules make it express:

- **The receiver's type parameter is listed in the function's own `<...>`**
  (`..*T.select<T, U>`): the parser reads type parameters from that list, and the receiver
  spelling contributes none - the same rule `Span<T>.iter<T>` follows.
- **The receiver's machine class is a C++ template parameter.** The class belongs to the
  *caller* (`Span_iter_yieldable<Int>`), and no declaration can name it, so a machine
  receiver makes the function a template over it:
  `template <class T, class U, class _SmIter> ... select(_SmIter* self, ...)`
  (`Emitter.machineIter`/`fnTemplateParams`, `type`'s nameless-`TypeYield` case). The call
  spells its template arguments, because C++ deduces neither the function's own parameters
  (they live in the machine's class, or in a callable argument) nor the machine's class:
  `ilCallNode` attaches them to the callee from what the type pass made - the result type's
  arguments in order, then the receiver's machine type (`attachMachineCallArgs`), read through
  a pointer when the slot is the machine's address (a field reached through `this`: a task's,
  or `this` in a machine-receiver function - it was attached as the pointer, `_SmIter = M*`,
  `C2664`) - and the
  linear pass skips its own C++-deducibility check for such a call
  (`semMachineReceiverDecl`). A lambda argument's *result* binds the pattern's return
  parameter (`select`'s `U`), which is why `SemInfer.infer` types a lambda with its body's
  result.

Inside the body `this.tryAdvance(&item)` steps the caller's machine - the receiver already
*is* the machine's address - and the element lands in the body's slot, a place for the
pointer contract (`item: *T`), which a pipeline hands on as it is (`where` yields `item`;
`toValues` copies it, `src/rtl/rtl.kt`). `toPtrs` is the one body still on
`this.advance()`/`this.current`, to yield the place of the *source's* own field ("One
protocol"). A `for` over
`this` is still out (the machine would have to be a field); the adapters step by hand.

## What the caller gets

The function becomes a **factory** that builds the machine on the stack and returns it by value:

```cpp
ns1_everyOther_yieldable ns1_everyOther(Int n) {
    ns1_everyOther_yieldable machine{};
    machine.n = n;
    machine.branch = 0;
    return machine;
}
```

A longer life would be the language's `&T` - `&everyOther(10)` boxes a copy
(`std::make_shared<...>`) - but nothing steps the box today: `advance` is declared for the
machine's pointer and not for a pointer to its box (`val m = &gen(xs); m.advance()` is a C++
`C2665` from the emitted file), and `for (v in m)` refuses the box as `&?`. A machine is held
as itself (`val m = gen(xs)`) and advanced as that, which is all the corpus does. The
parameters and the locals are fields, so nothing about the machine points into the frame that
built it.

## Status

- `yield`/`..T` in the parser, the rewrite in `linear::lowerYield`
  (`src/linear/Yield.kt`), the class and factory in `Emitter::emitYieldable`
  (`src/codegen/Codegen.kt`), and the cases `stress/yield` (a machine advanced by hand,
  one advanced after it finished, a body that names every machine member, both `for` forms)
  and `stress/generic-yield` (a generic yielding extension over `List<Int>` and `List<Str>`),
  verified by transpiling, compiling and running them through the self-hosted compiler and
  by byte-identical emission.
- **The class and the step are separate declarations.** The machine is a fields-only data class
  (`struct M { ... };`) and `advance` is a free *extension* function (`Bool advance(M* self)`, a
  template beside a generic machine's class) - the shape a lambda has (a data class plus a free
  invoke). The lowering still writes field accesses as `this.<name>`; the extension frame spells
  them `self-><name>` (the emitter's `inClosureMethod = false`), and a call site spells
  `advance(&m)` (`CgCall.kt`).
- **The machine's method is optimized like any other body**: the rewrite runs *after* the
  body's own finishing, so its output (the dispatcher, the label runs) is never finished as
  an authored body is. What there is to fold in it - the contiguity (`L2:; LYend:;` is one
  label) and the jumps around it - the optimizer on the form folds, before the body is
  emitted (`emitBodyAt`: the jump cleanup, then the dead stores; `impl_specs/linear-il.md`,
  "The optimizer on the form"). `emitMachine` re-cleaned each method body first until the
  statement optimizer was gone; with that gone the corpus's emission is byte-identical.
- **A `yield` lowers through a named suspend point.** `linear::yldSuspendPoint` leaves a
  `sm_suspend_point(<branch>, <value>)` marker where the yield was, and `linear::yldExpandSuspend`
  is the one place it becomes `current`/`branch`/`return true`/`LYn:` - so the transformation is
  named and reusable rather than inlined per statement, and a later pass can see a body's suspend
  points before they are gotos. Emitted output is unchanged.
- The machine's shape:
  - **a generic function can yield**: the machine is a class template, and its name carries
    the function's type parameters wherever it is a *type*.
  - **an extension function can yield**: the receiver is a field of the machine (`_sm_self`,
    `linear::yieldReceiverField`) holding what the emitted `self` parameter holds (a pointer for
    a value receiver), so `this.x` reads the caller's object across a yield. In a *base*
    position `this` stays that field (spellings dereference it: `this._sm_self->size()`,
    `(*this._sm_self)[i]`); a bare `this` in a value position is read back out of it. A receiver
    written as a parameter (`fun f(this: T)`) cannot yield - `this` cannot name a C++ member.
  - **the dispatcher goes after the hoisted declarations**: a jump that skips a declaration is
    `C2362`, and for a generic machine a declaration *is* `T`, non-trivial for `Str`.
  - **the machine's fields are registered as a data class** in the emitter's type table
    (`emitMachine`), which tells `memberAccess` and the index spelling what `this.<field>` is;
    the type pass never saw the class the lowering synthesizes.
- Constraints: a condition a *lowering* builds carries the `Expr` role while the emitter finds
a statement's condition under `Cond` (`linCondJump` re-roots it); and a `yield`'s value is
hoisted like a `return`'s (`ExpressionLowering.kt`'s `StmtYield` case).
- **A machine can be a receiver** (`fun ..*T.select<T, U>(...)`): the operator's machine is a
  template over the source machine's class (`_SmIter`), and the call site spells its arguments
  (`ilCallNode`). `modules/linq/linq.kt` is the library built on it (`select`, `where`,
  `take`, `skip`, `toList` - pointer machines end to end, so a chain copies no element), with
  `stress/linq` pinning the lambdas and the chains.
- Not supported (reported, not left to the C++ compiler):
  - a local that the type pass could not spell (a field needs a type, and the pass says so
    instead of guessing) - which is what a machine local is, so a machine **cannot live
    across a yield**. A `for` inside a yielding body *can*: its iterator has a class to spell
    and is a field, and so are the iterable it points into and anything of it live across the
    yield ("The slots that become fields"). The report above is what is left - a `for` whose
    iterator has no type;
  - a receiver written as a `this:` parameter (a `this` cannot be a field);
  - a member call on a machine that resolves to nothing and is not the machine's own
    surface: `flags(xs).toList()` with `flags` a `..Bool` machine, or `m.toList()` on the
    machine of a generator that yields by value - *no member `toList` on a machine that
    yields `Bool`*, at the call (`stress/diagnostic-machine-member`, `-local`). The surface
    is a stamp now (`IlCallSurface.MachineStep`: `advance`, `tryAdvance`, by name in
    `ilCallSurface`), and the emitter's arm requires it; it used to spell *any* name on a
    machine receiver as the surface - `ys = advance(&_sm_expr2);` - for C++ to refuse. The
    count came first: over the tree and the corpus, in both configurations, those two names
    and no others reached the arm.
- Known, and left to the C++ compiler for now - each a rejected program, not a wrong one:
  - a boxed machine cannot be stepped ("What the caller gets").
- A machine's struct goes after the machines its fields hold by value ("The slots that become
  fields", the rule the task's struct follows too - `impl_specs/async.md`, "A machine in a
  task"): a generator whose body `for`s over a generator *declared after it* builds and runs
  now (`stress/task-machine`'s `overMachine`). It was `C3646` on the field, from the emitted
  file - the outer machine's struct named the inner machine's class before the emitter had
  defined it - with no report of the compiler's.
- A view yielded from a literal is kept ("The slots that become fields", **A literal**): the
  rewrite binds the literal to a declared local before it collects the fields. It was known
  and not rejected - the program compiled and the consumer read a dead frame.
- `--diagnostics lowering` traces a body that becomes a machine like any other body: the
  statement heads after the lowering, after the type pass and after the finishing. It did not,
  and the shape a machine's body has at the rewrite could only be read by instrumenting it.
