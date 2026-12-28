# `yield`: a state machine, produced by lowering

`yield` is **not a semantic feature**. The parser produces one statement kind for it, and the
lowerer writes the suspension as the operations of a state machine, so nothing in sema or the
type pass knows what a yield is. A function that yields is lowered as any body is - straight
to the typed linear IL - with a small kit writing the three things a machine has and a body
has not (`src/linear/LinearFormMachine.kt`); a pass then makes the instance, deciding which
slots of the frame live in it and rewriting their uses through it (`src/linear/MachineIl.kt`):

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

## How the machine is made

The body is the parser's own, lowered straight to ops by the lowerer every body has
(`LinearFormLower.kt`) in the frame a method has: the instance is the frame's `self`, and the
source's `this` is a parameter named as the source names it (`ilMachineFor`). Three things are
the kit's (`LinearFormMachine.kt`), written as the body is lowered:

1. **`yield e`** is `self->current = e; self->branch = n; return true; LYn:;` - four ops, the
   label *is* the resumption point, and `n` counts the yields in source order. The value is
   evaluated before them, as any operand is.
2. **A `return`**, or the end of the body, finishes the machine: `self->branch = -1; return
   false;` - `yield break`. A `return` *with a value* is refused at the statement: a machine
   answers its values by `yield`, and one a `return` carries has nowhere to go. (The statement
   rewrite refused it too, by the way: the value became an expression statement, and "an
   expression statement must be a call" was the report.) A bare `return` and a `Unit`-valued
   one (`return println(x)`) finish the machine.
3. **The dispatcher** is built last, when the count of suspensions is known, and spliced in
   after the frame's declarations: `b = self->branch; if (b == -1) goto LYend;` then
   `if (b == n) goto LYn;` for every yield - a chain, no `switch`, each test reading the field
   into a slot of its own so that it is spelled in place (`if (self->branch == 1) goto LY1;`).
   Branch `0` matches no test and falls through: it is the start. The end is tested first, so a
   finished machine is finished whatever it is told to resume at; `LYend` is the body's own
   end. The optimizer then merges `LYend` into the label the body's last path already ends at,
   and a resumption label into the one it jumps to (`LY1:; goto L1;`), which is why the emitted
   method names fewer labels than there are suspensions.

Then the instance - the next section - and then the passes every body goes through
(`emitUnit`: the optimizer, the span binding, the for-walk, the concat fusion, the reference
promotion, the pure-call reuse, the local merge), each answering to the verifier under
`--verify-il`.

**Refusals**, each with the statement rewrite's message: a parameter or a local the lowerer
could not type - a field is declared by its type - (`yield: the local 'x' has no type to make
a field of`; for a `for` over a machine a call creates, the hint to collect the values into a
`List` first), and a parameter written `this` other than a leading one
(`fun f(n: Int, this: Int)`), which cannot be a field.

### The instance: which slots are fields

The class carries `branch`, `current`, then - in the frame's order:

- **every parameter and every local the source wrote**, those with a type. Whatever a resume
  reads: this is what the statement rewrite made, and the corpus and the compiler's own tree
  measure it well.
- **a lowering temporary that is live where a suspension resumes** - read there before any
  write of the next step reaches it. Liveness over the ops, backwards to a fixed point
  (`ilMachineLive`): a temporary is a local of the step, and the step is entered again at the
  label. Nothing reaches this rule today. With it disabled, the corpus in both configurations
  and every shape tried on top (a range loop with a yield, a list walk, loops two deep, a
  string built across yields, a lambda made per iteration) transpile and run the same: on this
  path everything that crosses a resume is a declared local or a held temporary (next). It
  stays for the shape the lowering does not make yet, and the verifier guards it: a lowering
  slot the step reads after a resume is the analysis's own finding ("is read where no write
  reaches it on every path" - a resuming `return` is no slot's edge), which for a machine's
  step is reported rather than taken as the form's own (`ilVerifyMachineStep`), and a later
  pass that makes one is reported at that pass like any other.
- **a temporary whose address a field's definition keeps** (`ilMachineHeld`): a field holding
  the address of a step-local dangles after the step returns. A worklist over definitions,
  seeded by the stores into fields, that keeps a slot whose *storage* an op reaches: a
  receiver a method call addresses (a value receiver is passed as `T* self`), an object a
  field or an index is read or written through, the source of an address (`Addr`), of a box
  (`Box`), of a deref over a value, an argument the call's record names a place or fills
  (`places`, `writes`), or whose parameter is declared `*T` - and a copy is followed to what it
  was made from, all the way down. This reads the record's own masks, where the statement
  rewrite over-approximated (a receiver, and any argument that was a name or `&name`): the
  `Int` count that `slice` takes by value is a local of the step now, not a field of
  `splitIter`'s machine. And a literal bound for a pointer parameter, which the rewrite bound
  to a local of the step, is a field here (`0 until n`, `stress/for-walk-counter`).
  `stress/yield-span` pins the shapes: a view yielded from a list made in the loop, a slice of
  it, a call's result, two loops deep, a literal.

  Two rules the statement rewrite needed are not rules here. A `yield`'s store into `current`
  is a store like any other in the IL (`SetField`), and seeds the worklist with the rest. A
  literal bound to a pointer parameter is a slot the lowerer makes (`convertArgument`), which
  the held rule then keeps; the rewrite had to bind it to a declared local ahead of its
  statement.

A field keeps its frame name unless that names a member of the machine or an earlier field:
`branch`, `current`, `_sm_self` and `advance` give way as `_sm_f_<name>`
(`ilMachineFieldName`). The receiver's field, `_sm_self`, is named first, so a parameter named
like it gives way too.

### How a field is used

The pass rewrites every use of a field through `self`:

```text
a definition          t = <op>;   self->f = t        (a plain copy is the store itself)
a receiver, an object   a = &self->f, and `a` where the slot stood
a place or a storage    an untyped read, inlined at the use: `&self->item` where the call's
                       record says `places`, `*self->p`, `makeRef<...>(self->x)` for a box
any other read          a typed read of the field's type: a scalar or a handle is inlined
                       (`self->i`), a record is a named copy (`_sm_base13 = self->source;`)
a call through it       the callable copied into a typed slot, and the call's record renamed
                       to it (`k = self->keep; k(item)`)
```

A read is typed because two readers decide by a slot's type. The printer does (`ilReceiverArg`
passes a pointer-typed receiver as the value it holds, and so does the wrap that reads a
machine behind a pointer), and so does the concat fusion, which runs after the field pass and
writes an interpolation item's digits by its type: `"n=$n"` with `n` a field. The statement
rewrite's extraction produced the same shape - scalars and handles in place, records as named
copies - which is the shape those passes were written against. A call's callee is typed and
*not* inlined because the printer names a callee by the slot its record names, and a field has
no name of its own in the method: the copy is the form the lowerer makes for a capture that a
lambda calls.

The second group is where the op takes the slot's *place*. There the read is untyped so that
it always inlines and the address lands on the field itself: a typed slot is never inlined
into an `Addr` or a `places` position (`ilTypedTempFolds`), and `&_sm_baseN` would be the
address of a copy.

## A lambda as a machine field

A lambda declared in a yielding body is lowered as any lambda is (`lambdaOf`): a closure class
with a field per capture and a free method. Its class is named `<machineClass>_closure<n>`
because the machine's frame carries the class's symbol (`ilMachineFor`) - a name at namespace
scope, as the statement rewrite stamped it. The local that holds the lambda is a field typed
with the class, and the class is defined right before the machine struct that carries it by
value (`emitMachineLowered`: forward declaration, invoke declaration, struct - the machine is
emitted in the `prototypes` section, which renders before `closures`, so the later definitions
alone would be too late). A generic machine's closure is a template over the machine's own
parameters; the field spells `..._closure1<T>` from the closure table.

The capture is the machine's own storage: the lambda's free names are slots of the machine's
frame - fields once the pass has run - and the construction reads each one off the instance. A
call through the field goes through a typed copy of it, the rule above. A lambda nested inside
another is named after the closure that owns it, as in any body. `stress/yield-lambda` pins
the three shapes (before the loop, inside the loop with a capture, a generic machine) in an
emission golden, no `auto`.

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

- `yield`/`..T` in the parser; the kit that writes the suspension and the dispatcher
  (`src/linear/LinearFormMachine.kt`), the pass that makes the instance
  (`src/linear/MachineIl.kt`), the class, the method and the factory in
  `Emitter.emitYieldable`/`emitMachineLowered` (`src/codegen/IlMachine.kt`); and the cases
  `stress/yield` (a machine advanced by hand, one advanced after it finished, a body that
  names every machine member, both `for` forms) and `stress/generic-yield` (a generic
  yielding extension over `List<Int>` and `List<Str>`), verified by transpiling, compiling and
  running them through the self-hosted compiler. When the statement rewrite went, ten machine
  cases' emission goldens moved and were read and re-pinned; the rest of the corpus's emission
  did not move.
- **The class and the step are separate declarations.** The machine is a fields-only data class
  (`struct M { ... };`) and `advance` is a free *extension* function (`Bool advance(M* self)`, a
  template beside a generic machine's class) - the shape a lambda has (a data class plus a free
  invoke). The pass writes a field's uses as `self-><name>` ops (`GetField`, `SetField`,
  `FieldAddr`), which the printer spells in place, and a call site spells `advance(&m)`
  (`CgCall.kt`).
- **The machine's method is optimized like any other body**: after the field pass it goes
  through the passes of `emitUnit` like any body, under the verifier. What there is to fold in
  it - the contiguity (`L2:; LYend:;` is one label) and the jumps around the dispatcher - the
  optimizer on the form folds (`impl_specs/linear-il.md`, "The optimizer on the form"). The
  verifier reads a machine's step for one more thing than another body's ("The instance").
- The machine's shape:
  - **a generic function can yield**: the machine is a class template, and its name carries
    the function's type parameters wherever it is a *type*.
  - **an extension function can yield**: the receiver is a field of the machine (`_sm_self`,
    `ilMachineReceiverField`) holding what the emitted `self` parameter holds (a pointer for
    a value receiver), so `this.x` reads the caller's object across a yield, and a method
    called on it is passed the pointer it holds (`tryAdvance(self->_sm_self, &self->item)`) -
    which is what a *typed* read of the field is for ("How a field is used"). A receiver
    written as a `this:` parameter is refused.
  - **the dispatcher goes after the hoisted declarations**: a jump that skips a declaration is
    `C2362`, and for a generic machine a declaration *is* `T`, non-trivial for `Str`.
  - **the machine's fields are registered as a data class** in the emitter's type table
    (`registerMachineType`), which tells `memberAccess` and the index spelling what
    `self-><field>` is; the type pass never saw the class the lowering synthesizes.
- **A machine can be a receiver** (`fun ..*T.select<T, U>(...)`): the operator's machine is a
  template over the source machine's class (`_SmIter`), and the call site spells its arguments
  (`ilCallNode`). `modules/linq/linq.kt` is the library built on it (`select`, `where`,
  `take`, `skip`, `toList` - pointer machines end to end, so a chain copies no element), with
  `stress/linq` pinning the lambdas and the chains.
- Not supported (reported, not left to the C++ compiler):
  - a parameter or a local the lowerer could not type - a field is declared by its type, and
    the kit says so instead of guessing (`yield: the local 'x' has no type to make a field
    of`). A machine cannot live across a yield for that reason: a `..T` has no type to make a
    field of, and the report for a `for` over a machine a call creates says to collect the
    values into a `List` first. A `for` inside a yielding body *can*: its iterator has a class
    to spell and is a field, and so are the iterable it points into and anything of it the
    held rule keeps ("The instance").
  - a receiver written as a `this:` parameter (a `this` cannot be a field);
  - a `return` with a value ("How the machine is made");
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
  - a lambda nested inside another captures only what the enclosing closure's frame carries,
    so `val k = 10; val outer = (a: Int) -> { val inner = (b: Int) -> b * 2 + k; inner(a) +
    1 }` is `C2065: 'k': undeclared` - in a plain function alike, and on the compiler before
    this lowering (`ai/status.md`, the lambda note). A lambda whose *result* calls a nested
    lambda (`inner(a) + 1`, `k` a parameter) used to answer `void` for a root of its own - a
    binary over an operand the rules cannot read - and is typed by its operands now, with a
    call through an expression's value (`fs[0](5)`) and a lambda local passed to a callable
    parameter: three shapes the statement rewrite lowered and the lowerer did not, fixed in
    the lowerer before this landed.
  - an argument the rules cannot type off the syntax was the statement rewrite's to type,
    and is the lowerer's now: a call through a lambda local (`f(1)`), which the type pass
    typed as the function it is. `yield "f=${f(1)}"` was `C2664` here and in a plain
    function alike - the lone argument of a pack parameter, passed as it stood - and
    `listOf(f(1))` in a machine ran on the rewrite and was refused by the lowerer. An
    argument's type is read frame first (`argumentType`): a call through a local by its
    callee's own type, a binary, a member read or an index over such operands by the rules'
    own arms; the pack, the `listOf` element, a generic callee's bindings and the argument
    conversion read it, and a value slot the rules left untyped is typed after the
    lowering (`typeValueFromFrame`). The same lets a plain callee's pack take the shape
    (`total(f(1))` on `*List<Int>`). **Left:** a `for` over a list whose literal holds
    such an item (`val xs = listOf(7, f(1))`), which the parser's desugar asks the
    analyzer for and the analyzer cannot type - refused on the compiler before in both
    forms. A packing call skips the member-call check, as every packing call does; that
    class predates this lowering.
- A machine's struct goes after the machines its fields hold by value ("The instance", the
  rule the task's struct follows too - `impl_specs/async.md`, "A machine in a task"): a
  generator whose body `for`s over a generator *declared after it* builds and runs now
  (`stress/task-machine`'s `overMachine`). It was `C3646` on the field, from the emitted
  file - the outer machine's struct named the inner machine's class before the emitter had
  defined it - with no report of the compiler's.
- A view yielded from a literal is kept ("The instance"): its slot is one the lowerer makes,
  and the held rule keeps it. It was known and not rejected once - the program compiled and
  the consumer read a dead frame.
