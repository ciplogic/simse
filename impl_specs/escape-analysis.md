# Escape analysis, borrowing, and refcount promotion

Status: **all three landed** - refcount promotion (`src/linear/PromoteRefs.kt`), a proof-of-concept
auto-borrow (`src/parser/BorrowParams.kt`), and the escape-parameter analysis the promotion's
call rules read (`src/linear/EscapeIl.kt`); what is deliberately left out is named in each
section. This is the architecture for the things the language should do by itself, without
asking an author to write `*`:

1. **Auto-borrow** - a value that does not escape is passed/held by pointer instead of by value,
   so no deep copy is made. The language already converts a value to a `*T` at a call whose
   parameter is `*T` (`specs/memory-model.md`, "Automatic dereference"), so an escape-free local
   whose storage is never *observed* to change can be represented by a pointer internally.
2. **Refcount promotion** - a counted reference (`&T`) is a heap box plus a refcount
   (`specs/ref-counted-layout.md`). When the handle never escapes and is bound once, the box can
   be built on the **stack** and the handle made a raw pointer to it, so the refcount traffic
   disappears and the value is destroyed with the scope.

The evidence that the target shape is expressible and correct is one hand-written program
(`impl_specs/expr-reuse.md`'s sibling): `var c: &Cell = &Cell(7); c.value = 1` emits

```cpp
Ref<ns1_Cell> c;  c = makeRef<ns1_Cell>(7);  c->value = _sm_base1;
```

while the promoted shape emits

```cpp
ns1_Cell _sm_stk3;  ns1_Cell* c;  _sm_stk3 = ns1_Cell{7};  c = &_sm_stk3;  c->value = _sm_base1;
```

- one heap allocation and its refcount traffic gone, the value destroyed at scope end - and every
  existing use of `c` (`c.value`, `c[i]`, a method receiver) spells the same C++ either way
  (`cx->value`), because the emitter already auto-derefs both a counted reference and a raw
  pointer.

## The escape property

Escape is a property of a **slot's storage**, computed per body over the linear IL. A slot does
not escape when every occurrence of it is one of a fixed set of *safe* uses; the *first* use that
is not, marks it. The rules, and why each is one:

| use | escapes? | why |
| --- | --- | --- |
| a base of `x.f`, `x[i]`, `&x.f`, `&x[i]` (`GetField`/`SetField`/`GetIndex`/`SetIndex`/`FieldAddr`/`IndexAddr`, the base operand) | no | the emitter auto-derefs a `&T` and a `*T` to the same `x->f` |
| a receiver of a call whose receiver is a **value** parameter (`T* self`) | no | `receiverArg` unwraps a `&T` with `.get()` and passes a `*T` as it is - unless the escape analysis proved the callee retains the receiver (`linear/EscapeIl.kt`) |
| an argument of a call whose parameter is `*T` or a value `T` | no | automatic dereference reads through / takes the address - unless the analysis proved the parameter retains it |
| `*x` (`Deref`) | **yes** | `*` on a `&T` is `.get()`; on a `*T` it is the value - a different meaning |
| an argument of a call whose parameter is `&T` | yes | a raw pointer cannot become a counted reference |
| a field/array/static store of the handle, a `Pack` element | yes | the box would outlive the frame once stored |
| a handle copy (`x = y` where `x: &T`), a `return` of a `&T` | yes | same |
| a lambda capture | yes | the closure outlives the frame |
| a second definition of the slot | yes | `var h: &Cell = &Cell(1); h = &Cell(2)` re-binds: the author means a longer-lived object, and `h = null` deliberately |

The last row is the user's rule: **a doubly-assigned handle is not promoted** - assigning `null`
is the author saying the handle has a life of its own.

The purity rule of `linear/ReusePure.kt` (`ilReuseCall`) is what makes "a call to a *pure*
function does not count as escape" true: a `data` function's argument is not written through, so
it cannot be. That is `ilReuseArgSafe`.

## Slices 1-2: stack promotion of a `&T` local (landed)

`src/linear/PromoteRefs.kt`, run per unit beside the reuse passes
(`IlCodeGen.emitBodyAt`/`dumpIl`, after `ilFuseConcatUnit`, before `ilReuseUnit`).

A slot `c` is promoted when:

- its declared type is a counted reference (`TypeReference`, i.e. `&T`);
- it is written **exactly once**, and that write is one of two shapes:
  - a `CallCtor` (the `&Ctor(args)` box, `ilBoxedCtorText`) standing in the body's **first block**
    (`ilReuseFirstBlockEnd`), so the stack value is built on every path before any branch and no
    jump crosses its declaration; or
  - a `Box c, src` (`&src`) whose source `src` is a value slot built once - by its own `CallCtor`,
    or by a single `initByValue` call (the `union class` path below) - and used *nowhere else*:
    pointing at `src`'s own storage then drops the copy the box made, and no temporary is created,
    so the destructor story is unchanged;
- every occurrence of `c` is a **safe** position:
  - a **base** (`GetField`/`GetIndex`/`FieldAddr`/`IndexAddr` operand 1, `SetField`/`SetIndex`
    operand 0);
  - a copy of the pointee read out of `c` (`CopyValue`, and a `SetVar` into a *value*
    destination): the emitter reads through and nothing stores the handle;
  - a `*c` (`.get()`) whose destination is a raw pointer (`Deref` to a `TypePointer` slot), and a
    null test against `c` (the `SetVar_Null` placeholder): a promoted pointer spells both the same
    way;
  - a **receiver** of a call whose receiver is declared by value (or as a raw pointer) - the
    emitter's `T* self`, which a raw pointer already is. A counted-reference receiver is the handle
    itself and refuses. `IlMethod.recvIsValue` carries the distinction, recorded once per method in
    `IlExtractor.methodIndex` - and the escape analysis must not have proved the callee retains the
    receiver (`linear/EscapeIl.kt`);
  - the argument of `print`/`println` - mapped as borrows by the escape analysis;
- its payload type declares no `unInit` and is a named type the facts know, `TypeNamed` or
  `TypeGeneric` (a `CallCtor` payload becomes a fresh temporary, so a destructor would run twice;
  the `Box` shape reuses an existing value and so is exempt). A `union class` payload is refused
  here - `&U(v)` reaches the arms of the value path below instead.

The `CallCtor` rewrite is four edits on the IL, no new opcodes:

1. a `*T` type entry (`ilPointerNode`) is appended and becomes `c`'s type, in `vars[c].typeIndex`
   **and** in `inferredTypes[c.name]` - the emitter seeds its `localTypes` from the latter, and
   `receiverArg`/`ExprIndex` read a receiver's type from there;
2. a value slot for the box's payload is appended, typed by the `&T`'s **inner** node. The box's
   own `Type` operand is the generic spelling `Cell<>`, which only a `makeRef` can name - a value
   declaration spells it `ns1_Cell<>`, which is not a type. The inner node is the plain `Cell`,
   which both the declaration and the construction (`T{args}`) spell correctly;
3. the `CallCtor`'s destination becomes the value slot. **The box-vs-value spelling is driven by
   the destination's type** (`ilBoxedCtorText` returns nothing for a non-`&T` destination), so the
   construction becomes `T{args}` with no other change;
4. a `Declare` for the value slot joins the hoisted declarations and a `Deref c, stackSlot` follows
   the construction - the `*x`/borrow spelling, `c = &stack`.

Everything after is the emitter doing what it already does: `c->value` and `c->add(x)` for both
handle kinds, and the value destroyed with the C++ scope.

The `Box` rewrite is smaller still: `Box c, src` becomes `Deref c, src` (`c = &src`) and `c`'s type
becomes `*T`. There is no new slot and no type entry for the payload - `src` already is the stack
value (`var valList = List<Int>(); var list = *valList;`).

Two payloads the earlier slices refused are carried now. A **generic data class**
(`&Gen<Int>(v)`) is retargeted to `Gen<Int>{v}` like a plain one. A **`union class`** never builds
in place at all: `isBoxedConstruction` excludes it, so `&Opt<Int>(v)` lowers as the construction
into a value temp (`CallVoid initByValue, temp, args` - the arm is picked by the generated
overload) and a `Box` of that temp. `call` routes an expression-position union construction
(`&U(v)`, `f(U(v))`, `x = U(v)`) through the same arms, which is what also fixes the boxed form:
`o = makeRef<Opt<Int>>(temp)` copies the constructed value, where the old in-place
`makeRef<Opt<Int>>(v)` was C++ that could not compile.

One safe position is conditional on the escape analysis: the `Deref` that takes a handle's address
for a `*T` argument is safe only while the analysis has not proved the parameter retains it.
`ilPromoteRefs` marks such temps first (`argEscape`) and `ilPromoteUseSafe` reads the mark.

### What it does not model (refuses, so stays a box)

- `c` as a `&T` argument, a store of `c` into a field/array/static, a `Pack` element, a `return`,
  a capture, and any second definition;
- a receiver whose declared type is a counted reference (`&T`/`PList`) - and a value receiver the
  escape analysis proved retains its receiver;
- a `Box` whose source is read anywhere else (the box's copy is observable there);
- an in-place `CallCtor` payload with an `unInit`, or one the facts cannot name (a `union class`
  is routed through `initByValue`, not refused);
- a `&T` **parameter**: the parameter is the callee's, and the ABI binds it to a `Ref<T>` at the
  call - a raw pointer cannot stand in for it even when the escape analysis proves the body never
  retains it. Auto-borrow is what turns such a parameter into a `*T`.

Each is a *refusal*, so an unmodeled use is never silently promoted - the failure mode is a box
that could have been a stack value, never a dangling pointer.

## The escape-parameter analysis (landed)

`src/linear/EscapeIl.kt`, built once during codegen (`src/codegen/IlEscapeScan.kt`, once the
reach - `collectReach`, `src/codegen/IlReach.kt` - has lowered every body the program reaches)
over the ops of every held unit - the whole-program table the promotion's call
rules read (`linear/PromoteRefs.kt`). It was a pre-sema scan of the syntax
(`src/parser/EscapeParams.kt`; deleted); the fixpoint is the same and the per-body scan is now a
walk over the lineally lowered units. The question is *retention*, not writes: may the callee keep
what a parameter refers to past the call?
The answer is three states per `(name, index)` - a method's receiver is index 0, so a call's operand
positions map straight onto it:

- **Clean** - every declaration of the name proved it never retains the value, and every call
  position it reaches is Clean;
- **Escapes** - some occurrence hands it out: `return p`, `yield p`, a store of it as a value into a
  field/index/static, `&p`, `*p` as a value, a lambda capture, a construction that stores it in a
  field, or an argument/receiver position whose callee parameter is already Escapes;
- **Unknown** - everything else: a call the table has no proof for, a body-less declaration with no
  mark, a recursive cycle. The promotion keeps its structural rules for Unknown.

A member read is *not* an escape: `return u.Value` copies the arm, and only `&p.f`, `*p.f` and the
`*` spellings derive the base's address. A write through a parameter is not one either. On the
form the scan keeps a per-slot *provenance*: an address derivation (`Addr`, `FieldAddr`,
`IndexAddr`, `Box`, a handle `Deref`) roots at the parameter, while a value read (`GetField`,
`GetIndex`, arithmetic, a call result) drops the root - the copy is the caller's value, not its
storage. A store hands a parameter out when the stored value is address-derived or its declared
type is a handle (a value copy of a value parameter stores nothing retained); a call argument
whose slot is rooted at the parameter adds an event, which the round resolves against the
callee's own row. Machine and task units carry the instance's `self` in slot 0, so their declared
parameters are mapped to tree indices with a shift of one; a capture is by the closures' source
names.

The fixpoint grows from below like `bpInferReads` - a name joins Clean only when every declaration
of it voted clean in one round, and neither set ever loses a member - so a cycle is never assumed
clean, and a name that was Clean and later turns Escapes reads as Escapes. Trust:

- a body-less declaration is trusted only by a mark: `borrow`/`data` (read-only, so it cannot
  store), or a `union class`'s generated accessors (the compiler's own shapes);
- `print`/`println` are mapped as borrows (`epBuiltinBorrow`): the emitter spells them with no
  declaration, and `simse_print` takes the value by `const T&` (`IlPrintCall.kt`);
- a body-less `@SmGen` native without a mark stays Unknown - the structural rules are the fallback,
  which is what keeps `xs.append(3)` promoting.

**What the promotion reads it for.**

- a method receiver: `T* self` is only right when the analysis has not proved the method hands the
  receiver out - `stress/escape-params`' `stash`/`leak` keep their caller's box (`makeRef` and
  `.get()` in the golden) while a method that only writes through `this` still promotes;
- a `*T` argument: `ilPromoteRefs` marks the pointer temp of a parameter proved Escapes
  (`argEscape`), and the `Deref` that took the handle's address is then not a safe use;
- `print`/`println`: the mapped borrow is the allowance (the old name test is gone).

`--showEscape` prints one line per name the analysis weighed, `escape <name> <kind>,<kind>...` - the
same view `--showBorrow` gives. `--no-escape` is its escape hatch (and the A/B switch): the pass
returns no table, so every call position falls back to the structural rules and `print`/`println`
are not mapped. `stress/escape-params` pins every shape: the two retained parameters, the promoted
`keep`, the print read-through, `&Opt<Int>(v)` through `initByValue`, and `&Gen<Int>(v)` through
the value `CallCtor`.

## Auto-borrow: a read-only parameter becomes a `*T` (landed)

`src/parser/BorrowParams.kt`, run from the driver right after `cpFoldConstParams` - the same
whole-program, **before-sema** AST rewrite, so the checker, the lowering, the emitter and every call
site see the borrowed declaration and nothing downstream knows the optimization exists (the
`specs/functions.md` handle inference already turns a value argument into the address for a `*T`
parameter). The parameter becomes `*T`, the author's choice: `const T&` would forbid a mutation the
language's borrow spelling permits, and would be a second style of code.

The rule is the simplest one that is sound, and it refuses by default - *unsure means it escapes*:

- a body may call only a **borrow-clean** callee: one that writes nothing observable, so it cannot
  write through a parameter it is handed. The fact is a *mark* for a body-less declaration - `data`
  (pure) or `borrow` (read-only, the weaker of the two - `specs/functions.md`) - and is **proved**
  from the body by the borrow-clean fixpoint below for one that has a body, so a plain helper is
  trusted too. A *construction* (`Point(1, 2)`) is not a call on the parameter and is allowed;
- **the `for` lowering's machine step is trusted** (`_sm_for<n>.tryAdvance(...)`,
  `bpMachineStep`): the step's callee carries the template's stamp (`ForTemplate = "step"`,
  `impl_specs/for.md`), which a program never writes, and a machine can only come from an
  `iterValues`/`iter` call in the same body, so the call that built it has already been
  weighed and the step reads the container it was built over;
- **a call to a callable-by-value parameter of the enclosing declaration is not a call at all**
  (`bpCallableParams`): the callee is the caller's own function value, and a signature whose every
  parameter is a value cannot name a place through which to write - the most it can touch is the
  copies its arguments are. `repeat`'s `body(i)` and `forEach`'s `f(x)` are the shapes: their
  declarations prove now, so every caller of them borrows through them (a `(*T) -> Unit` or
  `&T`-parameter signature stays opaque - the callee could write or retain what it is handed);
  a parameter captured by a lambda is still never borrowed, so the consumer side keeps its guard;
- **any** assignment whose target is not a plain name (`x.f = ...`, `x[i] = ...`, `*x = ...`), **or
  is a file-level `var`**, borrows nothing, anywhere in the body - the author's own rule, and the
  cheap guard against a write through an alias the analysis would otherwise have to hunt for. The
  file-level half is what keeps a *caller's* pointer into a global valid: a caller may pass
  `&shared[i]`, and a callee that wrote `shared` would dangle it;
- a parameter under `&`/`*`, an assignment target, or captured by a lambda is not borrowed. A
  capture would copy the *pointer* into the closure, which is exactly an escape;
- `this` is never borrowed - the emitter already passes a value receiver as `T* self`;
- a candidate is a function or a `data class` method with a Simse body, in the prelude or a
  module; not `main`, not native.
  The rewrite touches a declaration only when its **name** is trusted by the fixpoint and the name
  is never used as a *value* (that would put the signature into a function type); a name with a
  declaration the pass cannot read (a bodyless prototype beside a generated body, say) keeps every
  signature, which is what keeps a call site and its definition in step.

Everything else a parameter can do is a *read*: `p.f`, `p[i]`, `p.size()`, `p` as a value, and
`return p` (a value return copies, so the pointer does not escape). That is the authored shape -
"string->size() and return" - and few bodies qualify, which is the point: the proof is "this body
only reads".

### The borrowness fixpoint (two flags, not one)

`bpInferReads` (`src/parser/BorrowParams.kt`) grows the trusted set from *below*, so the proof no
longer rests on the author remembering a mark:

- a declaration *with a body* is borrow-clean when it writes nothing observable (no field/index/deref
  store, no file-level `var`) and every call it makes is to a name already in the set;
- a declaration *without* a body (a `@SmGen` native) is trusted only by a mark - `data` (pure) or
  `borrow` (read-only, the weaker promise) - because its C++ is elsewhere and cannot be checked;
- a third mark, a trailing `"mutates"` argument on the `@SmGen`
  (`@SmGen("res", "listops", "simse_str_append", "mutates")`), is the author's word that the
  callee's writes reach **only its receiver**. It never joins the trusted set (it writes!), but a
  body that calls one *on a local the body itself built* - declared with an initializer that
  borrows no `&`/`*`, and never rebound from one - is not dirtied by the call: the storage the
  callee writes is the body's own, which no caller lent. `parts.append(x)` in a body that
  declared `parts` proves; `writer.out.append(x)` does not (the receiver is a field of a
  borrowed pointer, and the write reaches the caller). This is what let `split`/`replace` leave
  the RTL's C++: the append/reserve calls land on the list the body constructed;
- a name joins only once **every** declaration with that name is trusted or proved, and the fixpoint
  starts from the marks and iterates to the least fixed point. Growing from below is the sound
  direction: a name left out is simply not trusted, and a recursive cycle is never assumed clean.
  An overloaded name is therefore a conjunction, not a coin toss: `slice` is trusted only when both
  `slice` bodies prove, and a bodyless overload of it blocks the name unless it carries a mark.

Both sides are rewritten - the prelude's Simse bodies borrow like a module's. The one exception is
**a prelude name hand-written C++ may call** (`bpCppCalled`): the resource bodies the emitted
program carries (the `_res.md` sections) are scanned for `<name>(`, and a name the scan finds
keeps its authored signature, because that C++ is compiled against it. The scan is coarse on
purpose (a member call on another type counts), so it can only cost a borrow, never make a wrong
one. The runtime headers were part of the scan once, but in the amalgamation a header precedes
every emitted declaration, so a name it mentions can only be a C++ member (`SmString::find`) and
never a prelude function - counting those members refused borrows for names that merely shared a
spelling, which is how `find` stayed un-borrowed for years after its own C++ caller
(`strops`' `self.find(`) was deleted.

The same proof covers a `for` variable: `SemaCall.promoteForLoops` promotes the value form of a
`for` over a deep element (`bpDeepElement`) to the pointer wrap when `bpLoopReadOnly` (the
parameter rule, over the loop body) holds - `impl_specs/for.md`, "Auto-promotion". It runs in
sema, where the receiver's type is known (a machine has no `iter`), against the `reads`/
`statics`/`types` sets the pass leaves for it (`bpTrustedNames` and friends).

Two facts are at play and they are **not the same flag**:

- **borrowness** (this pass): the callee cannot write through a parameter, so a caller may hand it a
  pointer. It says nothing about the *result*, so a helper returning a fresh `Str`, a `List` or a
  yield-machine is borrow-clean;
- **purity** (`data`, `Codegen.kt`'s `pureCallees`, `linear/ReusePure.kt`): the result is a function
  of the argument, so a repeated call folds. Folding additionally needs the result to be
  identity-free and the body to read no file-level `var` (an intervening call could change a global),
  which the reuse pass owns - so the emitter keeps its own set and this pass does not feed it.

The split matters because the two are satisfied *differently*: a borrow proof needs only "writes
nothing", while a fold needs "the same value, and shareable". One flag would have to be the weaker
promise for borrowing and the stronger one for folding, and would be wrong for one of them.

### Switches

- **`--no-borrow`**: the analysis still runs (so the dump is available), the declaration rewrite does
  not - the emitted C++ is exactly what the author wrote. It also turns off the `for` promotion
  (`SemaCall.promoteForLoops`), so it is the escape hatch for either. It is what `stress/collections`
  builds with, so the *off* side is pinned by a golden.
- **`--showBorrow`**: one line per candidate on stderr - the prelude first, then the modules, -
  `borrow+ <name> <params>` or `borrow- <name> <why>` - the view that turned the next steps from
  guesses into a histogram (`grep '^borrow-' | ...`). `bpNote` collects the lines and the driver
  prints them, so the pass keeps no stderr of its own.

**Where it pays, and where it is neutral.** In a body that only views or re-borrows the parameter
the copy disappears on *both* sides: `fun width(s: Str): Int { return s.size() }` becomes
`Int ns1_width(Str* s) { ... = s->size(); }` and the caller passes `&w`, where `spanOfStr`/`size`
take the pointer straight through. A body that uses the parameter in a *value* position (a `+`, an
arithmetic operand) reads through - `pair(Str* a, Str* b)` called with addresses, but its
`a + "-" + b` still materializes `copy(a)` (`_sm_base1 = *(a)`). The caller's copy moved into the
callee, so that shape is neutral rather than better. A literal argument materializes the temporary
the call site needs (`_sm_base2 = __sm_stringTable[k]; _sm_base1 = &_sm_base2;`) - the "patch the
call place with a new temporary" shape, at the cost the callee used to pay.

**Reach.** A body-less declaration is trusted by its mark, so the RTL's read-only operations carry
`borrow` (`src/rtl/rtl.kt`: the string and character reads and conversions, the `List`/
`Dictionary` reads, `iterValues`/`iter`), as do the compiler's own read-only `common` accessors
(`src/common/xmlutil.kt`) and `fmtStr`. Two shapes an earlier pass got wrong are fixed:
`bpIsConstruct` recognizes a construction with **no type argument** (`AstXmlNode(...)`, `Str(...)`,
and the `Opt`/`Res` statics) - the `specs` always said a construction is not a call on the
parameter, the pass weighed a bare `ExprName` callee as a call - and `Opt.hasValue()` is a
**declared** operation (the `union class`'s own method, `src/rtl/optres.kt`) instead of a
built-in member with nothing to mark, the `lenOf` treatment applied to the `Opt`/`Res`
surface.

What is still out of reach, in the order a histogram of the `borrow-` lines puts it:

- **a body that writes its own local through an untrusted call** (`append`, `insert`, `appendStr`):
  the rule bails on any call it cannot trust, and a writing callee cannot be marked. Over half the
  candidates now, and the irreducible part of the coarse rule.
- **a body that writes any field or index at all** (`writes a field, an index or a pointer`, 112):
  the bail is *body-wide*, so a method that writes `this.<field>` never borrows a parameter it only
  reads. The next lever is to make it *per-parameter*: a write blocks only the parameters its target
  subtree mentions - a write to `this.f` or to a local cannot reach a by-value parameter, whose only
  alias would come from an `&p`/`*p`, which already excludes it - while a target that mentions a
  module-level `var` blocks everything, for the reason the file-level write rule exists.
- *(closed by the `Opt`/`Res` port)* **the one built-in member that could not be declared.**
  `hasValue()`, `isOk()`, `value()` and `error()` are `union class` methods now
  (`src/rtl/optres.kt`), so each carries a declaration the proof reads, and `value()`'s `T`
  comes from the declared method with the receiver's type argument substituted at the call.
- and the cascade behind them - `eprintln`, and the emitter's own helpers (`line`, `emit`,
  `ilValType`, `operandOf`, ...), each blocked by one of the above. Nothing is inferred from a
  whole-program call graph beyond the name-keyed fixpoint, no size model exists, and only a type it
  can name as heavy (`Str`, a `data class`, a container) is borrowed - never a scalar, a handle, or
  `Span`/`Array`.

## The fresh-handle twin ABI (landed)

A `&T`-returning free function whose every return *builds* the value it hands back -
`return &Ctor(...)` - is a **fresh-handle** function (`CgCore.freshHandleEligible`: free, with a
body, non-generic, no lambda in the body, the payload a plain class with no `unInit`): the box
exists only because the authored ABI returns a handle. One is emitted **twice**:

- the authored `Ref<T> f(...)` keeps its `makeRef` - the ABI every call that *keeps* the handle
  takes (the handle stored into a container, compared, handed on);
- a value twin `void f_v(T* _sm_out, ...)` runs the same body with every return's construction
  stored into the caller's storage (`IlEmit`'s twin branches: the aliased `&T` slot declares
  nothing, the `CallCtor` is the one store, the return is the plain exit).

The call site chooses, in the promotion pass (`ilPromoteFind`'s fresh-call arm): a `&T` slot
written once by a call to a fresh name whose handle never escapes - the same use/def analysis the
box promotions read - is retargeted through a method clone named `f_v`, and the sret call arm
spells `f_v(&_sm_stkN, args)` with the handle pointing at the stack storage. `--no-escape` emits
no twins at all. `stress/escape-twin` pins the sketch: the non-escaping `createUser` call is
`_sm_stk0` and a raw pointer with no box on the path, the stored call keeps the authored ABI, and
exactly one `makeRef` exists in the program. The compiler's own `jsonField` and `linEmptyUseDefs`
run through their twins in the self-transpile.

## Decisions

1. **Auto-borrow exposes `*T`, not `const T&`.** Settled by the author: `*T` is the language's
   borrow spelling, so there is one style of code. The proof "the body only reads" is what makes it
   observationally equal to the copy it replaces.
2. **The "heavy" test is a type test, not a size.** `Str`, a `data class`, or a container
   (`List`/`Dictionary`/`Opt`/`Res`) is heavy; a scalar, a handle, `Span` and `Array` are not. A
   `sizeof`-driven threshold is the eventual refinement.
3. **Decided: the read-only proof looks through bodies, and borrowness is its own flag.** A
   name-keyed fixpoint (`bpInferReads`) proves which callees write nothing, so a plain helper is
   trusted; `data` stays the *declared* input, and the emitter keeps the *purity* flag the reuse
   pass reads.
4. **`borrow` is the mark for what the proof cannot see** (the author's suggestion, and the
   weaker sibling of `data` in `specs/functions.md`): a body-less declaration can only be trusted by
   a mark, and the RTL's read-only natives are exactly that. Marking them was worth it because
   `size`-style `data` was the wrong promise - a read-only `toString` returns a fresh `Str` and must
   not be folded, but a caller may still borrow into it.
5. **Two switches, not a mode.** `--no-borrow` disables the rewrite (the escape hatch, and what one
   corpus case builds with so the off side is pinned); `--showBorrow` prints the per-candidate
   decision. Both are the shape the other passes already use
   (`--showLinearRepresentation`). The escape-parameter pass follows with `--showEscape` and
   `--no-escape`.
6. **Escape parameters are their own whole-program pass, not a flag on the borrow fixpoint.**
   Retention and read-only-ness are different properties - `xs.append(1)` writes through its
   receiver without retaining it - so the promotion reads a second table (`linear/EscapeIl.kt`), grown
   from below like the first.
7. **`print`/`println` are borrows, and unmarked natives are `Unknown`.** The builtins have no
   declaration to mark, so the analysis maps them (`epBuiltinBorrow`); a body-less `@SmGen` native
   without a mark is not assumed either way, and the promotion's structural rules remain the
   fallback - which is what keeps a native's receiver (`xs.append(3)`) promotable. A `borrow`/`data`
   mark is the author's word that the C++ never retains what it receives.

## Validation

Proved by the compiler's own build (`bun build.js --release`, twice, since the change is visible in
the emitted C++), the corpus (`bun tools/stress.js`, **88/88**) and the bootstrap fixed point
(`bun tools/bootstrap.js`, byte for byte).

Promotion: `stress/ref-promote`'s `expected.cpp` pins every shape - `bump()`'s `Cell _sm_stk0;
Cell* c; _sm_stk0 = Cell{7}; c = &_sm_stk0;`, the same with a receiver (`ns1_add(c, 4)`), `*c`
(`p = c`), the `Box` shape `List<Int>* xs; _sm_base4 = List<Int>(); xs = &_sm_base4;`, and `make()`'s
returned handle (plus `main`'s `p`) left a `makeRef`. `stress/uninit` is the other half: its
`oneOwner` is a promotable `&Res` box, and the `unInit` refusal is what keeps it a box (a stack
value would run `~Res()` twice).

Auto-borrow: `stress/pure-function` pins every shape - `Int ns1_sum(ns1_Point* p)` and
`Int ns1_width(Str* s)` borrowed (the body only reads, and `simse_lenOf` takes the pointer with no
copy either side), `Int ns1_viaSum(ns1_Point* p)` borrowed through the *unmarked* `sum` the fixpoint
proves, `Str ns1_viaLabel(ns1_Point* p)` borrowed through `label` - a body the fixpoint *cannot*
prove (it builds a local string with `appendStr`) that only carries a `borrow` mark - while
`Str ns1_label(ns1_Point p)` keeps its copy (the mark is the caller's side, not the declaration's),
`Int ns1_bumpPoint(ns1_Point p)` and `ns1_impureTwice(Str s)` stay by value (a field write; a call
to `bump`, which writes the file-level `bumps`) - and the call sites taking addresses
(`_sm_base4 = &p; ns1_sum(_sm_base4);`). `stress/collections` builds with `--no-borrow`, so its
golden is the *unborrowed* shape: the flag is pinned by a case.

Escape parameters and the promotion shapes that grew with them: `stress/escape-params` pins the
whole set - `stash(p: *Cell)` stores its parameter and `Cell.leak()` hands the receiver to it, so
both callers keep their boxes (`c = makeRef<ns1_Cell>(1); _sm_base1 = (c).get(); ns1_stash(_sm_base1);`
and `ns1_leak((c).get());`), while `kept` promotes (`ns1_Cell _sm_stk0; ns1_Cell* c;`) and `printed`
shows the mapped borrow (`Str* x; x = &_sm_base1; simse_print((*(x)), stdout);`). The same golden
carries the type shapes: `&Opt<Int>(7)` through the generated arm
(`initByValue(simse_addressOf(_sm_base1), 7); o = &_sm_base1;`) and `&Gen<Int>(9)` through the value
`CallCtor` (`_sm_stk0 = ns1_Gen<Int>{9}; g = &_sm_stk0;`). On the compiler's own tree the table holds 2513 parameter positions across 1198 names
(`--showEscape`; 847 Escapes, 1571 Clean, 95 Unknown) - the counts are of the disposition, not of
the win. The same tree carries no promotable `&T` local, so the emitted compiler is byte-identical
with the analysis on and off (`cmp`), and the self-transpile A/B (release, `tools/_bench_ab.mjs`,
interleaved) is pure analysis cost - about **+3-4%** (a 9-run sample on a warm machine: 2473 ms
with it, 2393 ms without; a throttled machine keeps the ratio and moves the absolute numbers).
The coverage it *enables* shows on a program instead: a million iterations that box, print and drop
a `&Str` run **196 ms** with the `print` mapping and **212 ms** without (~16 ns of
allocation+refcount per iteration).

On the compiler's own tree the borrowed set is 25 parameters (`--showBorrow`; the count is of the
disposition, not of the win - the shapes above are what unblock the *candidates*); the
self-transpile measured ~1748 ms before the borrowness work and ~1433 ms after
(`bun tools/bootstrap.js`, wall clock). The corpus is
**88/88** and the bootstrap fixed point holds byte for byte.

Note the coverage gap this closes: before this work **nothing** in `src` or `stress` used a
counted reference (`&T`), so the whole `&T` path was untested; `ref-promote` is the first case that
pins it.
