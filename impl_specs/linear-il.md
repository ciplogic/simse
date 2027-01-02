# The linear IL

The form is built from the syntax in one pass and is an instruction list: control flow is
labels, gotos and conditional jumps, every value position is one operation deep, and every
declaration sits once at the top of the body - or stays an `auto` where its type cannot be
spelled. A later optimization reads one instruction at a time. The model is Smali's
(`.method` / `.registers` / `.local` / `const-string` next to the `invoke-*` family).

Status: **implemented, and the only codegen.** `src/linear/LinearForm.kt` holds the model
and the extractor's entry (`ilLowerUnit`); `src/linear/LinearFormLower.kt` lowers a body's
statements to ops; `src/codegen/IlCodeGen.kt` is the backend (`emitIlBodyText` /
`ilEmitOps` / `emitClosureClass`). `--showLinearRepresentation` dumps the IL; the statement
emitter and its `--linearCodegen` / `--statementsCodegen` flags are deleted, so what the IL
cannot spell is a hard error, not a fallback. Every body is lowered straight from the
syntax ("Lowering from the syntax", below) - a function, a lambda, a file initializer, a
machine's method, a task's `run`; the statement lowering and the type pass over statements
are gone.

## Body

```
IlBody {
    file:    Str                # for the source comments (`// file:line`)
    types:   List<Str>          # every type this body mentions
    vars:    List<IlVar>        # the frame
    pool:    List<Str>          # text: string literals, field names, operators
    inferred: Map<Str, Type>    # what the lowerer proved for every name
    methods: List<IlMethod>     # every callee this body calls
    labels:  List<Str>          # label names; an operand indexes this
    ops:     List<IlOp>         # the instructions
    lines:   List<Int>          # source line per instruction (parallel to `ops`)
}

IlVar    { name: Str; typeIndex: Int; kind: IlVarKind }
IlMethod { name: Str; kind: IlMethodKind; argCount: Int; staticBase: Int;
           returnType: Int; argTypes: List<Int> }
IlOp     { kind: IlOpKind; operands: List<Int> }

IlVarKind    = Argument | Local | Expression | Temp
IlMethodKind = Function | Method | Constructor
IlOpKind     = Label | Goto | IfTrue | IfFalse | ...   # one per row of the table below
```

- **Arguments come first**, `self`/`this` among them, so a callee's parameter *i* is
  variable *i* - the frame is the calling convention, and a call's operands are
  already in the callee's order.
- **`Local` is a variable the program wrote** (`var`/`val`); **`Expression` is storage
  the lowerer introduced** (`_sm_expr<n>`, `simse_sw_<n>`, the closure slot of a
  lambda); `Temp` is the extractor's untyped temporary. The kind is what a later
  liveness/slot-reuse pass leans on: an `Expression` slot is not observable, a `Local` is.
- **Types are canonical text**, fully qualified and spelled the language's way:
  `rtl_Str`, `ns1_Point`, `rtl_SmallVector<Int, 4>`, handles as `&T` / `*T`, type
  parameters symbolic (`Box<T>`). The backend reads the index, the dump reads the text.
- **A name is unique in the table.** The frame is flat, so shadowing is resolved before
  the IL, by the lowerer's frame name (`frameNameFor`): a declaration answers from where
  it stands, so a use before it is what the enclosing scopes bind, and a declaration
  whose name the frame cannot hold is spelled `_sm_<name>_<n>`; the dump may keep the
  original name.
- **Text is a pool index**: a string literal, a field name, an operator spelling
  (`"+"`), a native's symbol. A callee is **not** here - it has its own table (below) -
  so a call operand is never ambiguous with a string.
- **A call's record says what the callee writes, and whether that is known at all.**
  Beyond the signature, `IlMethod` carries what a proof on the form asks of a call: the
  positions the callee writes (`writes`), whether it grows its receiver (`grows`), which
  `places` it fills, and the `surface` it is spelled by. And `unplaced`
  (`ilCallUnplaced`): the borrow fixpoint could not place the callee - not a
  construction, not proved to write nothing under its own name, not `mutates`-marked,
  and no write signature. Such a callee may write what no mask names - a file-level
  variable that is a loop's root, a value parameter it mutates through - so a proof that
  rests on the masks refuses it whatever its operands (`src/linear/ForWalkIl.kt`), as
  the walk of the syntax did. The dump prints `:unplaced` on the record. A mask of all
  zeros is a statement; `unplaced` is the absence of one.
- **A type's text can be in the table with no node behind it.** The frame registers a
  text for a callee's argument type, a machine's class, a record's word, with an empty
  node, and takes the first node that comes for that text (`typeIndex`). The dump prints
  the text either way, and the text is what a backend spells a declaration from - a slot
  typed by such an index alone is declared `auto`; a pass that types a slot of its own
  making gives the text its node (`ilForType`, `src/linear/ForWalkRewrite.kt`). A
  machine's step says `?` for the element it writes: what the machine *yields* is the
  type - its declaration's `..T`, with the arguments the construction bound - and it
  holds where nothing on the body does, a task's state class being synthesized and no
  declared type.
- **An opcode is an enum, not a string** (`IlOpKind`), and the signature table is keyed
  by it: a row *is* its `IlOpKind`, so `ilOperandKind(op, index)` reads an operand's kind
  from the row's tokens at `op.kind.toInt()` - a lookup, not a search over spellings. The
  spelling (`"CallIndirectVoid"`) exists only for the dump (`ilOpKindText`) and
  diagnostics; the backend switches on the enum and never compares text. An instruction
  the extractor cannot build is `IlOpKind::Unsupported` - a value in the enum, not a
  missing string.
- **The IL infers nothing.** Every slot has the type the type rules gave it, and the
  backend decides spelling from those types (`+` on two `Str`s is an append,
  `simse_addressOf(x)` vs `x.get()` follows `*T` vs `&T`): that is a *lookup*, not an
  inference. What the IL needs instead is a **verifier** - operand counts and kinds
  from the signature table, jump targets in range, a call's argument count against its
  `IlMethod`, a `BinaryOp` whose operand types make sense.
- **`inferred` is the lowerer's whole record, and it says more than `vars` does.** A
  slot holding a state machine is `..T`, a type a *declaration* is never written with
  (the emitted C++ types it `auto`, and `src/linear/LinearFormMachine.kt` relies on that to
  refuse a `for` over a machine inside a yielding body), so `vars[i].typeIndex` is `?` for it. The frame
  still has to know: a `for` wraps what it iterates in `iter()` and on a machine that wrap
  is the *identity*, a decision only the receiver's type can make (`impl_specs/for.md`). So
  the body carries what the lowerer proved, and a backend seeds its spelling frame from it -
  declared slot types seeded after and winning, since they are the spelled ones
  (`ilSeedFrameTypes`).
- **`Label` is an instruction**, so a label's position *is* its position in `ops`, and
  a jump carries a **label index**, not an op index:

  ```
  12,  Label   3                      # L4:  (labels[3] == "L4")
  13,  IfFalse 5, 3                   # if (!(vars[5])) goto L4
  ```

  That is why labels are kept: inserting or removing instructions does not invalidate an
  operand, which matters because the peephole and the folding rewrite the list. A backend
  prints `L4:;`/`goto L4;` and resolves nothing; a bytecode backend resolves a label index
  to an offset in one pass over `ops`.
- **`lines` is not optional**: the emitter's `// file:line` comments, the goldens and
  every diagnostic come from it. One line per instruction is enough - a body is in one
  file.

## Lowering from the syntax

A body the parser wrote becomes the form in **one pass**: `ilLowerUnit`
(`src/linear/LinearForm.kt`) makes an extractor over the body's function record, and
`loweredRun` (`src/linear/LinearFormLower.kt`) reads its statements to ops. No statement
stage runs before it - no rounds, no peephole over statements, no hoisting pass, no type
pass over statements: what those did is done here, once, as each statement is met, and
what it leaves the form's passes take ("The optimizer on the form"). Every body is
lowered so: a function, its fresh-handle twin, a destructor, a file's initializers and
the lambdas inside them enter by `emitSyntaxAt` (`src/codegen/IlMachine.kt`); a yielding
body's methods by `ilLowerYieldable`/`emitMachineLowered` (`IlMachine.kt`,
`LinearFormMachine.kt`); a task's `run` by `ilLowerTaskable`/`emitTask`
(`src/codegen/CgTask.kt`, `LinearFormTask.kt`). The statement lowering and the type pass
over statements are deleted.

**Scopes.** A stack of scopes, each a source name to its slot; `varIndex` answers through
it, innermost first, and an argument is in scope from the first statement while a local is
bound by the statement that declares it - *after* its initializer is read, so `val x = x + 1`
names what `x` meant before. A compiler-made name (`_sm_`) answers from the flat frame in
either form. The receiver is held by its index (`selfSlot`) and never looked up by the name
`self`, which a local of the program's shadows wherever it is in scope; `this` is that slot.
A captured variable is a field of the closure, read and written through the receiver's slot -
only where no scope binds the name.

**Names.** The frame is flat and the language lets two scopes reuse a name, so a
declaration's slot takes a *frame name* (`frameNameFor`): the program's own unless the
frame cannot hold it - a name the body's C++ scope already declares (a parameter,
`self`), one an earlier slot has, one the body met free before this declaration (a use
that stood for a file-level val or a function), one an enclosing list declares, or one
its own initializer names - and then `_sm_<name>_<n>`, the spelling the rename before it
made and the span binding reads the program's name back from (`ilSpanSourceName`). A name
the body meets free *after* a local of it was declared (`noteFreeName`) renames that
local's slot in the frame alone as it is met - every op names a slot by its index
(`stress/local-after-block`, where the old path read a stale local for a file-level
name).

**What the type rules see.** The lowerer asks the rules (`semTypeOfExpr`) what a value's type
is, and the frame it hands them (`frameTypes`) is rebuilt from the
scopes by the *source* names - a local is in it from its declaration to the end of its block
- and, by their own frame names, the compiler-named slots (a synthesized expression names its
slot by that name; a spelled-over local, `_sm_x_2`, sits in no scope under it). So a local in
scope shadows a parameter of the same name for the rules as it does in the source.

**Statements.** The shapes, as ops:

- `if (c) T else E` - `lowerIf`: the condition chooses between two labels
  (`lowerCondition`), the arms follow each behind its own, and the then-arm jumps past the
  else-arm. A branch keeps the condition it was given: nothing inverts a jump.
- `while (c) B` - `lowerWhile`: the condition's label, the test jumping past the loop, the
  body, the jump back. `break` is a jump to the end label and `continue` to the condition's;
  sema is the only place that checks they are legal.
- A condition is one jump per leaf when it is `&&`/`||`/`!` over leaves that hold no
  short-circuit of their own (`linIsDecomposable`), `!` swapping the two outcomes; a leaf is
  `IfTrue` to its true target and a `goto` to the other, which the jump cleanup folds where
  it can. Any other condition is one leaf.
- A short-circuit in a *value* is the jump shape (`lowerShortCircuit`): one `_sm_expr<n>`
  slot written from each operand of the chain and a guard jump after every operand but the
  last - `||` decided by a true operand, `&&` by a false one, a nested chain of the same
  operator sharing the slot and the end label; the last operand's value is the expression's.
- A block is a scope of its own - unless it is the construction a parenthesized `return`
  desugars to, which lowers to the `Return` (`lowerCtorBlock`).
- Three shapes the parser makes are recognized before they lower: that block; a
  destructuring bind (`val (a, b) = e`: one declaration per binder, `lowerDestructure`);
  and a `for` template's element binding, `val x = _sm_item<n>` - the slot its machine's step
  fills took the loop variable's name where the template declared it (`bindLoopElement`), so
  the binding lowers to nothing and no copy is made per iteration (`isElementBinding`).

**Values and declarations.** A value the body does not hold in one operation is read as deep
as it was written (`lowerValue`): what is not one operation gets a typed `_sm_expr<n>` slot
(`IlVarKind.Expression`), or the extractor's untyped temporary where the rules name none, and
`into` writes the ops, one per operation, each at its expression's own position - which is
what a report the spelling makes names. A declaration is typed as it is made (`lowerOneDecl`):
by what is written, else by what the rules prove, else - a `for` template's out slot - by its
machine's element type. A type the body can *spell* (every name in it a type parameter in
scope, a declared type or an RTL type, `semSpellable`) is declared with the frame at the top
of the body and assigned where the declaration stood, so evaluation order does not move; any
other keeps an `auto` where it stands, the one place a value is inlined at its use.
`var x = T(a)` is the construction convention: declared empty, set by `T.initByValue`.

**Labels and temporaries.** Labels are `L<n>` from 1, one counter per body, never
reused; a value short-circuit's slot and a value's temporary are `_sm_expr<n>` of the
same body. The exact numbers are not a contract - the corpus asks only that a run is
reproducible.

**Types the rules decide.** A type parameter in scope is spelled symbolically (the C++ is a
template; nothing is reified at lowering). A type is written only when every name in it is a
type parameter in scope, a declared type or an RTL type (`semSpellable`), so `*Unit` is
`RawPtr` while bare `Unit` stays unspellable; anything else keeps an `auto` where it stands.
A lambda and a `null` initializer are left to their position - the expected callable type and
the expected type - and `&x`, `*x`, `copy(x)` are typed as the rules' own answers. A proven
type is kept even where it cannot be spelled (a machine's `..T`): it travels in
`IlBody.inferredTypes` for the passes that ask by name, while a declaration leaves it out.
A type is a node with a role, so a type lifted out of a declaration and put back somewhere
else is re-rooted (`semReRole`).

**Aliases and lambdas.** Every alias walk shares one resolver, `semResolveTypeAlias`
(`sema/TypeInfer.kt`): a generic alias carries its arguments into the target (`Row<Int>` is
`List<Int>`), and a call's resolution unifies both sides through their alias chains. A
lambda's body is lowered with its own frame (`lambdaOf`, `src/linear/LinearFormCall.kt`): its
omitted parameter types are proved by `semInferLambdaParams` (`sema/LambdaInfer.kt` - a
pass-through argument, a member call's receiver or its arguments, a field's one owner; every
arity-matching declaration must agree), and the lambda's annotations and its body's proved
answer must agree with the callable position it is used against, a disagreement travelling
on `IlClosure.error` to the emitter's report at the lambda
(`stress/diagnostic-lambda-contract`, `stress/lambda-infer`). A `Unit` on either side is the
supported drop-the-value shape and is not compared.

**What it costs.** Over the compiler's own roots, release, both compilers in one
sitting: emission 2,348 ms, bodies 2,209. The lowering from the syntax, timed under
`extraction`, is 1,013 ms against the 614 the three deleted statement stages took
(2 ms just before they were deleted - the 19 machine bodies); it types every declaration
it makes and resolves every name through the scopes, and the passes after it are as they
were. The compiler's own C++ is 128,094 lines. The goldens moved (50 of the 54,
re-pinned): a branch's position and label numbers, a temporary's family and number, the
local merge's choices, a call folded into its consumer, declarations grouped and ordered
by first use.

## Operand kinds

An operand is an `int`; *what it indexes* is the opcode's signature, stated once here and read
by the verifier and the printer alike. The table is keyed by the opcode itself
(one row per `IlOpKind`, its tokens split once; `ilOperandKind(op, index)` is the read). **The first `Var` operand of an op
that produces a value is its destination** (Smali's convention), and the table says which ops
produce a value.

| Kind | Indexes |
| --- | --- |
| `Var` | a frame slot - a **destination**, or a place read (`GetField`'s base) |
| `Value` | a frame slot **or a constant** (a negative operand: `pool[-1-n]`) |
| `Text` | a pool entry (`pool`) |
| `Type` | a type (`types`) |
| `Method` | a callee (`methods`) |
| `Label` | a label (`labels`) |

The split keeps the opcodes free of types - the frame says what a slot holds, so `SetVar`
needs no `_Int`/`_String` suffix and a constant rides the instruction as text the backend
prints verbatim - and states which positions must be slots (`Var`) and which accept a
constant (`Value`): what a verifier and a backend need, nothing more.

**One instruction is one operation, over declared slots.** Every operand is a frame slot or a
constant, never an expression, and every slot a body uses is declared by the frame
(`Declare`) with a type: a value position the statements did not hold in a slot of its own (a
read's base, a call's receiver, a borrow's operand) gets one from the extractor, typed by the
same rules (`sema::typeOfExpr`), and the declaration joins the frame at the
top of the instruction list. So `attributes[i].size()` is three instructions, never one
expression:

```
IndexAddr        _sm_base1, attributes, i       # _sm_base1: *Attribute
GetField         _sm_expr1, _sm_base1, "n"      # _sm_expr1 = _sm_base1->n
Call             _sm_expr2, size, _sm_base1     # _sm_expr2 = size(_sm_base1)
```

The **place** instructions are what makes that possible without copying: `IndexAddr`
and `FieldAddr` write the *address* of a place into a `*T` slot, so a call that mutates
its receiver reaches the original, a read copies nothing, and a write through the place
is a write to the original. A base whose *value* is already a handle (`&T`/`*T`) needs
no address instruction - the handle is the base - which is also why an unnameable base
keeps the value form: the address of something whose type is unknown is not a thing the
emitted C++ can spell.

```
Label            label=Label
Goto             target=Label
IfTrue           cond=Value, target=Label
IfFalse          cond=Value, target=Label

Declare          dst=Var                          # a slot comes into being here
SetVar           dst=Var, value=Value             # x = y | x = 5 | x = "abc" | x = true
SetVar_Null      dst=Var                          # x = null (the spelling is the type's)
BinaryOp         dst=Var, op=Text, a=Value, b=Value  # a = b + c   -> ["+", a, b, c]
UnaryOp          dst=Var, op=Text, a=Value        # a = !b      -> ["!", a, b]
Cast             dst=Var, src=Value               # a = Enum.toInt() -> static_cast

Box              dst=Var, src=Var                 # a = &x   a counted handle (std::make_shared)
Deref            dst=Var, src=Var                 # a = *x   a borrow (&x), a `.get()` or a
                                                  #          load of a `*T`, by src's type
CopyValue        dst=Var, src=Var                 # a = copy(x)  the value behind a handle
Store            ptr=Var, value=Value             # *p = v
```

### The conversion: one operation, spelled by its types

`Box`, `Deref` and `CopyValue` are **one operation seen from three call sites** - convert
the value in `src` to the type of `dst`. All three opcodes stay accepted and must spell the
same text for the same pair of types: the instruction *means* the pair, not the opcode, and
the backend reads the spelling from the types.

| `src` | `dst` | C++ | opcode |
| --- | --- | --- | --- |
| `T` | `T` | `(x)` - a copy, C++ value semantics | `CopyValue` |
| `T` | `*T` | `&x` / `simse_addressOf(x)` - the address, no copy | `Deref` |
| `T` | `&T` | `std::make_shared<T>(x)` - a fresh box around a copy | `Box` |
| `&T` | `*T` | `(x).get()` - the pointer inside the box | `Deref` |
| `&T` | `T` | `*(x)` - the value behind the box | `CopyValue` |
| `*T` | `T` | `*x` - a load | `CopyValue`, and `Deref` (which spelled it `*x`) |

Rows not in the table are **illegal**, which the verifier must reject rather than C++: `*T` ->
`&T` is the one that matters (adopting a raw pointer into a box would claim an ownership
nobody granted), and `src == dst` needs no instruction. An illegal pair currently leaks out
as a C++ error in the generated file (`cannot convert from 'AstXmlNode *' to 'const
AstXmlNode &'`) instead of a diagnostic.

Two things the unification must **not** blur, because they are per row:

- **`&T` -> `*T` can be null and `*T` -> `T` can dangle.** Both are the caller's hazard
  and belong to whatever later guards raw pointers (`specs/memory-model.md`); narrowing
  the opcode set is not what makes them safe.
- **`T` -> `&T` is a *snapshot*.** It boxes a copy, so later writes to `x` are not seen
  through the handle and vice versa. It is the only row that allocates.

The table is also what the implicit copy becomes: wherever a `T` is required and the
expression has type `*T`/`&T`, the same instruction is inserted - no new opcode, and no
`copy` in the language. `copy(v)` on a value is the first row (the identity), so `copy`
disappears without the IL gaining anything to replace it - `src/**/*.kt` spells no
`copy(...)`. The positions that ask are a call argument (`specs/functions.md`, "Handles
at a call") and a **binary operand** whose fellow operand is a value
(`specs/memory-model.md`): `out + separator` with `separator: *Str` is `CopyValue` into
a slot and then `out + that` - the same row the explicit `*separator` would spell.

**A parameter the call cannot type is read from the argument.** Three parameter shapes
carry a type the callee's own signature does not fix, so the table above cannot be entered
from `param` alone; the extraction resolves them from the *argument* instead:

- **A native extension's receiver**, which the declaration spells as an explicit `this`
  first parameter (`...has<K, V>(this: Dictionary<K, V>, key: K): Bool`). Consequences
  beyond the conversion: the fact's own `receiver` is *empty*, so `callTarget` counts
  such a declaration as a member through
  `extensionReceiver`/`receiverParams`/`isExtensionDecl` - which is also what tells two
  same-named overloads apart (`append` on a `List<T>` and on a `Str`) - and
  `functionReturn` must *not* match a plain call to one, or `fun find(...)` picks up
  `Str.find`'s signature; the parameters an argument converts against start *after* the
  receiver, which is what `packStart` and the pack-arity test count.
- **A bare type parameter** (`key: K`, `value: T`), which the *receiver* binds and no
  argument can be compared against - a slot typed `K` could not even be declared outside
  the callee's template. Its form is a value, so a handle argument is read through to the
  pointee the argument itself names (`isBareTypeParam`, then the `*T` -> `T` row): this is
  what makes `names.append(xmlAttr(param, Name))` a copy of the string and not a complaint
  about `Str *` against `const Str &`.
- **A construction** the extractor sees as a plain call - a prelude data class, whose C++
  is the struct's own constructor and whose arguments are its `Field` nodes - converts
  against those fields by the same rule (`dataClassDecl`).

What stays *out* of the conversion is the type itself: `List<Int>` against a `*List<Str>`
parameter is the type error it always was. Only the handle is inferred, never the type.

**The destination's type is what spells the conversion, and the emitter reads it there.**
Every instruction whose operand is a value with a declared destination type already says
which row it is, so `emitIlBodyText` reads the spelling off the two types rather than off
the opcode (`needsReadThrough`): a `*T`/`&T` spelled where the destination, the returned
type, the assigned slot or a static's declared type is a `T` is read through, `*(x)`, and
nothing else in that position has to be said. This is what lets a **borrowing accessor**
work: `xmlAttr` returns `*Str` - the address of the attribute's own storage, no string
constructed (`ns2_xmlAttr` is a pointer walk with one `simse_addressOf`) - and its callers
are unchanged, because a `Str` is what they ask for. The two operand sides must agree:
`xmlAttr(a, Name) == xmlAttr(b, Name)` is a *string* comparison, a pair of handles of the
*same* pointee is read through on both sides (`LinearForm.kt`'s `binaryOperand`), and a pair
of *different* handles - and a handle against `null` - is left as it is.

The rest of the instruction list, unchanged:

```
GetField         dst=Var, base=Var, name=Text     # x = a.f
SetField         base=Var, name=Text, value=Value # a.f = b     -> ["f", a, b]
GetIndex         dst=Var, base=Var, index=Value   # x = a[i]
SetIndex         base=Var, index=Value, value=Value  # a[i] = b
IndexAddr        dst=Var, base=Var, index=Value   # the address of a[i] (`ldelema`)
FieldAddr        dst=Var, base=Var, name=Text     # the address of a.f (`ldflda`)
GetStatic        dst=Var, name=Text               # an enum member or a file-level var
GetStaticAddr    dst=Var, name=Text               # the *address* of a file-level var
SpanOf           dst=Var, m=Method, src=Value     # a span over `src`'s storage (`spanOf(c)`)
SetStatic        name=Text, value=Value

Call             dst=Var, callee=Method, args...=Value      # x = f(a, b)
CallVoid         callee=Method, args...=Value               # f(a, b)
CallIndirect     dst=Var, callee=Var, args...=Value         # x = f(a, b), f a callable slot
CallIndirectVoid callee=Var, args...=Value
CallCtor         dst=Var, type=Type, args...=Value          # Point(1, 2), List<Str>(), a closure
Pack             dst=Var, values...=Value                   # List<Str>{a, b}: a container from values (`newarr` + fill)
Concat           dst=Var, parts...=Value                    # the fused `Str` concatenation (`concat`, MergeConcat.kt)

Return           value=Value
ReturnVoid

Lambda           dst=Var            # a body still inside an expression (marker)
Unsupported      dst=Var, why=Text  # anything the extractor cannot express (marker)
```

The two markers are instructions *on purpose*: a shape the extractor cannot write down shows
up as a gap in the dump and a count in the verifier rather than being silently dropped, so a
body whose dump has neither is fully covered by the IL.

- **`BinaryOp` carries the source operator and nothing about types.** `a = b + c` is
  `["+", a, b, c]` whether the operands are `Int`s or `Str`s; the frame's types decide
  what the backend prints, and an optimizer can read the resolved operation from the
  operand types the same way.
- **Calls to natives and to methods are the same op.** A *native* is a `Method` entry
  whose kind says so (the backend's receiver convention differs there, the rule T47
  already follows); a *method* puts the receiver in `args[0]`, whose slot type (`*T` or
  `&T`) decides `simse_addressOf(x)` vs `x.get()`.
- **A callable slot is called by name.** A call through a lambda, a function-typed local
  or a parameter (`val scan = table[code];  scan(view)`) is a `Call` or a `CallVoid`
  whose record is a `Function` *named as the slot*: the emitted C++ resolves the name to
  the slot, as the source did. No operand says so, which is why a pass that reads a body
  by its operands asks `ilNamedCallee` (`LinearFormSig.kt`) - the facts (`IlFacts`) and
  the verifier among them. The first dead-store pass did not, and dropped the slot's
  store and its declaration: in the compiler's own `Scanner.kt` (a `Call`, whose record
  is its second operand), then in three `minui` cases, a closure's `self.custom(...)`
  (a `CallVoid`, whose record is its *first*). The verifier could not see the read
  either; it reads it now, so a pass that drops such a store is reported by name.
  `CallIndirect` and `CallIndirectVoid` name their callee by an operand; nothing
  produces them today.
- **`Cast` exists because the language has exactly one cast**: `Enum.toInt()` is
  `static_cast<Int>(x)`, and `Enum.fromInt(v)` is a *call* to a synthesized helper
  (`ns1_simse_NameKind_fromInt`), so the method table covers it. Every other conversion
  (`toInt`, `toString`, `toFloat`, an integer widening) is a call.
- **Address slots** (`IndexAddr`, `FieldAddr`) are .NET's `ldelema`/`ldflda` pair: a path
  becomes a value of type `*T`, the alias semantics stay visible, and `a[i].append(x)` is
  a call with an address operand.
- **Borrow of a temporary**: `*f()` stays inline (`simse_addressOf(f())`, valid for the call
  it is passed to). An instruction list cannot nest, so the *owned* value moves to a slot
  first (`dst = Call f`, then the address of that slot) - which *extends* the temporary's
  life to the slot's, i.e. safe, never dangling. The one place the IL is deliberately
  blunter than the C++ it emits.
- **`Pack` builds a container from values in one instruction** - the bytecode's
  `newarr`/`fill-array-data`, and the reason a list literal is one operation. Its
  destination's *type* says which container it is, so the instruction carries no type
  operand: `List<Str>{a, b, c}` is `Pack dst, a, b, c` with `dst : List<Str>`. Two
  shapes produce it: the list literal `listOf<Str>(a, b, c)` (a call the extractor turns
  into the construction - `CallCtor` stays `List<Str>()`, the empty list, and
  `List<T>(n)` stays the RTL's count construction, `specs/containers.md`), and a call
  that *packs its trailing arguments* into a last parameter that is a `List<T>` or
  `*List<T>` (`specs/functions.md`), where a `*List<T>` parameter takes the address of
  the fresh slot (`Pack` into a `_sm_base` slot, then `Deref`) so not even the list is
  copied. A backend spells it as the RTL's initializer-list construction, which is what
  makes a packed list of up to four elements allocate nothing (`List` is
  `SmallVector<T, 4>`).
- **A `Pack` into a `List<Str>` holds `Str`s.** The stringification builtins' items
  (`fmtStr`/`fmtStrWith`, and an interpolation through them) reach the pack as they
  are typed, and the backend spells a pack as the list's initializer list - where C++
  reads a number as the list's *count* (`List<Str>{n}` would be `n` empty strings) and
  a float or a class is cl.exe's own refusal. An item is its text at each layer that
  meets it. The extractor makes an item of a type no concatenation appends its
  `toString` (`ilStringItem`, LinearFormExpr.kt) - a member call like any other, so a
  type without one is the compiler's member report at the item; an enum, which has none
  by design, is its value as `println` prints it, `e.toInt().toString()` - and a lone
  argument is the list itself only while it is a list of `Str`s (`packStart`). The
  constants pass makes a literal riding on the pack a string literal (`ilStringified`): a
  number of any width, a bool, a float literal, a `UInt64` built from a literal, or the
  `toString()` of one of those - a `Char` item as its byte, not its value (it had done so
  for a slot's literal only, so `"x${5}y"` printed
  `x@y`). And after the fusion a pack left for the runtime has each remaining item of a
  part type made a one-part `Concat` where the pack stands (`ilPackItemsText`), spelled
  by the expansion that writes the same item inside a fused chain - so `fmtStr(tpl, n)`
  and `"n=$n"` answer alike, a `Char` being its byte in both. The new slots are declared
  with the body's, as the for-walk's are.
- **`Concat` is the fused string concatenation** (`src/linear/MergeConcat.kt`). The
  language's `+` is binary, so `a + b + c` is two `BinaryOp`s with a `Str` temporary
  between them and one allocation per link, and an `fmtStr`/`fmtStrWith` whose format (and
  separator) is a literal is
  a `Pack`/`Deref`/`Call` that re-scans that format at run time. A post-pass over the
  instruction list - the one place a slot's type and a chain's shape are both visible -
  merges the whole chain, and the split format, into *one* instruction over every part,
  which the backend *expands* into a length sum, one `resize` and one slot write per part
  (the Java 9 `StringConcatFactory` shape, `ilConcatStatements` in
  `src/codegen/IlCodeGen.kt`, over the prelude's Simse bodies `strCountDigits`/
  `strAddIntAt`/`strBoolView` - src/rtl/rtl.kt): no call, so a
  *literal* part contributes a compile-time integer to the sum and a destination that is
  the chain's own first part is appended onto in place. A `+` whose destination is `Str`
  takes either operand's text as an item does (`ilIsTextPlus`: a number, a `Bool` or a
  `Char` as written, anything else through `toString()`), so `s + n` is `s` and the digits
  and not one byte; a lone `n.toString()` on a number or a `Bool` is a one-part chain, and
  two literal neighbors are pooled as one literal. It declines rather than guess - a
  format that is not a literal, a separator that is not, a `+`-count that does not match
  the packed items, a destination the chain reads somewhere but first - and leaves the
  call as it was for the runtime's own `fmtStr`/`fmtStrWith` to answer, its items made
  `Str`s first (the `Pack` bullet above). The fusion has no off switch: `--no-concat` is
  gone with the unfused path, which could not build `Str + Char`.
- **A repeated pure call of an unchanged slot is merged into the first one**
  (`src/linear/ReusePure.kt`). A `Str` tested against literals lowers to a view of it per
  test - `spanOfStr(name) == "Int" || spanOfStr(name) == "Int8" || ...` (`Parser.kt`'s
  comparison rewrite) - and every one of those calls answers the same view, because
  `name` is not written in the body and no call could write through it. The pass keeps
  the *first* call of a `(callee, argument)` pair - which must stand in the body's first
  block, so it dominates every use - and every later one becomes a read of its slot. A
  slot a callee receives as a raw pointer or counted reference counts as written (the
  callee may write through it), and a slot a writer outside the group also writes
  refuses the group (its writer set must be the group's own calls). It declines rather
  than guess - a call whose argument is written, a first call outside the first block,
  an untyped slot, an indirect callee - and leaves the code as it was. Which callees it
  may reuse is the emitter's `pureCallees`: every function declared `data` (a *pure*
  function, `specs/functions.md`), the length accessors among them - `lenOf` for
  `Str`/`List` and `Array.count`/`Dictionary.size`/`StrView.size()` (`src/rtl/rtl.kt`)
  are `data` declarations, so nothing is listed by hand. `spanOfStr`, `lenOf` and
  `isEmpty` carry the mark in the prelude, so the shape above folds; a user's
  `data fun Str.toLen()` folds the same way (`stress/pure-function`), while an unmarked
  function's two calls are left alone however alike they look.
- **A call argument's handle is inferred by the extractor** (`specs/functions.md`,
  "Handles at a call"): the instruction list gets a `Deref` (an address, or a counted
  reference's `.get()`), a `CopyValue` (a copy of a pointee) or a `Box` (a boxed copy)
  between the argument and the call - one more instruction, never a change of the
  callee. The types have to match: the conversion is skipped when the argument's
  pointee is not the parameter's, which leaves the call the type error it was.

- **A compound assignment is a read, a fold and a write through the same place.**
  `x op= v` (`+= -= *= /= %=`) and the step forms (`i++`/`i--`, which the parser writes as
  `+= 1`/`-= 1`) lower per target shape, and every shape locates the place *once*
  (`specs/memory-model.md`, "Compound assignment and the step operators"):

  | target | instructions |
  | --- | --- |
  | a local slot `i` | `BinaryOp i, op, i, v` - one instruction, no address |
  | a closure field | `GetField t, self, name` · `BinaryOp u, op, t, v` · `SetField self, name, u` |
  | a file-level `var` | `GetStatic t, name` · `BinaryOp u, op, t, v` · `SetStatic name, u` |
  | `a.f` | `GetField t, base, f` · `BinaryOp u, op, t, v` · `SetField base, f, u` |
  | `a[i]` | `GetIndex t, base, i` · `BinaryOp u, op, t, v` · `SetIndex base, i, u` |
  | `*p` | `Deref t, p` · `BinaryOp u, op, t, v` · `Store p, u` |

  `base` is what the plain write already uses (`receiverOf`: `FieldAddr`/`IndexAddr`/
  `GetStaticAddr` for an inline value, the slot or the handle itself for a name), so a
  write cannot land in a copy - and the base and the index are computed *once* and shared
  by the read and the write, so an index with an effect runs once. The `Deref` in the
  last row is a load (its operand is a `*T`), the same instruction the conversion table
  above spells `*x`.

## The optimizer on the form

The optimizer is on the form: each statement pass moved onto the instruction list once
its twin here held - measured, as the plan's rule has it
(`impl_specs/linear-form-plan.md`, "What this plan does not do") - and with the last of
them `src/optimizations/` and the statement lowering are gone (what the jump cleanup and
the dead stores take, the finishing's re-clean took before them; with it gone the
corpus's emission is byte-identical, 151 cases of 151). What a pass asks of a body is
its facts (`src/linear/OptimizeIl.kt`, `IlFacts`): per instruction the slots it reads
and the slots it writes, and the block it falls in - the run between a boundary and the
next, a boundary being a label or a jump, so no jump lands inside one; once per body,
the slots whose storage is handed out (`ilFactsOf`): an argument of a call, a
construction or a pack, the source of an address, of a box, of a load or a store through
a pointer, and the root of an address into a slot (`FieldAddr`, `IndexAddr`) unless
every read of that address spends it in place, in the block it was taken in. A pass is
checked like the others under `--verify-il`, and the `time` topic times them together.

- **The jump cleanup: every jump lands where it ends** (`src/linear/JumpsIl.kt`) - the
  statement optimizer's `threadJumps` and `foldLabels` and the peephole's two passes, and
  the first of the passes on the form: right after the extraction, before
  the dead stores, the span binding and the for-walk, so they read a body whose jumps land
  where they end and whose labels are the ones a jump names. A jump to `L` lands on the first
  label of the run `L` stands in, or, when a `goto T` follows the run, wherever `T` lands; every
  jump names that label and the rest of the run goes. Then what no path reaches goes - a jump to
  the label right after it, the instructions after a `goto` or a `return` up to the next label,
  and a label no jump names. A round can expose the next (a conditional branch to its own
  label, dropped, leaves a label a `goto` follows), so it runs to a fixed point, under a
  guard; a loop of labels only jumping is left where the guard stops. Nothing is
  reordered. Measured: the corpus is 247,353 lines, as it was - 146 cases byte-identical
  and 5 renumbered (a temporary's or a label's number): `linq`, `span-join`,
  `span-task`, `task-machine` and `yieldable-receiver`.
- **Constants and branches: a slot written once with a literal is that literal at its reads**
  (`src/linear/ConstIl.kt`) - the statement optimizer's `foldConst`, `foldAll` (the
  arithmetic, the comparison and the `toString` folds) and `foldBranch` as one pass, between
  the jump cleanup and the dead stores; the three run again to a fixed point (four rounds at
  most), since a branch a literal decides leaves a `goto` and a label to the cleanup and a
  write nobody reads to the dead stores. A slot the body writes exactly once, with a literal,
  stands for it at every read after the write, in an operand that takes a value, until a label
  or a `goto` clears it; then an operation over literals is its value, and a branch on a
  literal is the `goto` it always takes or nothing. The arithmetic is `Int` only and only into
  a slot of an `Int`'s width - the statement pass computed in `Int` whatever the destination
  was, which an `Int64` destination read wrong - and a division or a remainder by 0 or -1, or
  a shift past 31, is left alone. A constant global is its literal: the program-wide scan
  came whole (`src/linear/ConstGlobals.kt`, `impl_specs/statics.md`), and what did not come
  is the statement walk that applied it. "Never hands out" is read more exactly than the
  statement pass could read it: a slot whose every read takes its value - an operand no callee
  writes, not an address, not a receiver - is not handed out as a call's argument either
  (`h(3)`, `makeRef<Cell>(10)`, a closure's capture), where the facts count every argument as
  handed out. (The facts mark a `Store`'s *pointer*, not its value.) Three reads are not
  that, and each was a `List<Str>{5}` the C++ would not take: a method's receiver, which
  the emitter spells by its address - but for the `toString` with no arguments the pass
  takes whole; an element of a `Pack` that is not of the list's type, since a `List<Str>`
  packs a number or a bool as its text (the stringification builtins' items, `"n is $n"`),
  so the literal stands there as a string literal and any other conversion is left (a
  literal riding on the pack with no slot behind it is its text too, as far as `Int64`'s
  range, `ilIntLiteralText`; the `Pack` bullet under "Operand kinds"); and a slot the
  literal is not a value of, since a narrow `Int` wraps what does not fit (`Int8` holds
  300 as 44). A literal `0` or `-1` is not put into a divisor: the C++ refuses `10 / 0`
  at compile time. A string literal the pass writes is one the reach never pools - it
  pools the source's, `IlBody.sourceLiterals` - so the emitter spells it a `Str` built
  from the literal (`StringTable.spelling`): the literal alone is a `const char*`, which
  `println` reads as a `bool`. Measured: the corpus is 247,036 lines - 111 cases
  byte-identical of the 151 that emit and 40 moved, 35 smaller and 5 as long
  (renumbered), none larger; the largest are `minui-xml` (54 lines), `minui-layout` (52)
  and `minui-dispatch` (44). Eleven goldens moved: a local that became its literal, a
  `toString` that became a string, a separator a `Char` local held (which the concat
  fusion takes as a literal now), and `yieldable-receiver`, its labels renumbered. The
  compiler's own C++ is 129,509 lines, 158 fewer.
- **Dead stores and dead locals: a slot nothing reads** (`src/linear/DeadIl.kt`) - the
  statement optimizer's `deadStores` and `deadLocals`, after the jump cleanup and before the
  span binding and the for-walk, so the form's own passes read a body without what no
  instruction reads. A store to a slot the body
  declares - a local, the lowering's expression slot, a temporary the extractor made, never a
  parameter - that nothing in the body reads goes: a call keeps running without its
  destination, everything else goes whole, a construction and a pack among them (their
  arguments are instructions of their own here, and each keeps its own call; the statement
  pass kept a construction whose argument held a call, since it could not split the two). What
  a dropped instruction read is unread in its turn - one walk keeps a list, and a slot whose
  last reader went puts its own writers on it - and then a declaration nothing names goes. Not
  a liveness analysis: a slot read anywhere in the body keeps every store to it, as the
  statement pass kept them. Measured: 145 cases byte-identical of the 151 that emit, one
  smaller and five larger, 247,353 lines against 247,327. What is larger is one shape,
  left open (`impl_specs/linear-form-next-session.md`): a machine's method writes its
  state through `self`, and a field the program never read was a plain dead local when
  the statement pass ran - before the machine was built. On the form it is a `SetField`,
  and whether a field is read is a question for every method of the class at once; this
  pass sees one body.
- **The local merge: one slot per type and block** (`src/linear/MergeSlotsIl.kt`) - the
  statement optimizer's `mergeLocals`, on the form, and last of all the passes: the fusion and
  the reuse take the single-use temporaries they need first (a `toString` result the fusion
  folds into a concatenation is one read exactly), and the slots they leave are shared. A local
  - a program's own, or the lowering's expression slot - declared bare at the top of the body,
  written once and read once inside one block, is live for that block only, so two in different
  blocks share one declaration: one fewer object constructed and destroyed, for a `Str`, a
  `List` or a class. A `Bool` is the one case the block test misses: its read is usually the
  conditional that opens the *next* block, and the flag is dead once the branch decided.
  It stands after the constant folds, where the statement merge stood before them - a
  `when` subject written once with a literal was merged into a slot written elsewhere,
  and its dispatch stayed. Measured: 247,327 lines over the corpus's 151 cases that emit
  (248,371 before), 112 cases byte-identical, and of the 39 that moved 31 smaller, 7 as
  long and one a line longer (`ref-container`, where the fusion folds digits into a
  concatenation now). The merged slot stays in the frame, named by no instruction.
- **The loop-invariant motion: what a loop cannot change is computed once**
  (`src/linear/LicmIl.kt`) - after the span binding and before the for-walk, reading the loops the
  program wrote. What moves is a loop's header block only, the straight run from the label to its
  first jump - a `while`'s condition: a read that takes no address (`GetField`, `BinaryOp`,
  `UnaryOp`) whose slot operands the loop writes nowhere, by an instruction or through a call's
  write mask, and never hands out, over a value-typed base; and a call the purity table proves,
  over literals and by-value slots the loop leaves alone. Refused: a header jumped into from
  before it, a destination the loop writes again, a division whose divisor is anything but a
  literal other than 0 and -1, a read of literals alone, a loop that writes a static (stage 1's
  callee may read one). A loop's body is never a candidate: what it computes may stand under a
  guard, or past a zero trip. The motion runs to a fixed point, one loop's hoists a round - the
  loops are read again after each, the rewrite having moved every index - and settles, each round
  moving an op across a label. Measured: eleven goldens move, 26,318 lines to 26,298; the
  compiler's own C++ is 122,685 lines, 4 fewer, some two hundred lines moved; a self-transpile
  takes the same 5.6 s with the pass off. `--no-licm` turns it off, `--no-licm-calls` and
  `--no-licm-reads` one stage (`stress/licm-*`; four of the seven pin the hoist in a golden).
- **The index widths: what is only ever an index is declared pointer-wide**
  (`src/linear/WidenIndexIl.kt`) - after the for-walk and before the concat fusion. An `Int`
  slot the frame owns whose every read is the index of a pointer or a span (`base.ptr[i]`,
  `*Char`, unsafe's `ByteView`), an operand of the built-in `+`/`-`/`*` writing such a slot,
  or one side of a built-in comparison whose other side is such a slot or a literal, is
  declared `Int64`: the value is the same (every write stored an `Int`), and the index C++
  spells is the pointer-wide one MSVC's auto-vectorizer asks for. A 32-bit temporary between
  a loop's counter and a load is its reason 1300; a 32-bit *counter* is 1300 again under
  `/GL`, where the function is inlined and the trip count known; and a counter widened beside
  an `Int` bound is 1302, the comparison widening every iteration - so a loop's counter goes
  with its bound and its temporaries, or not at all. And not every counter should: inside a
  loop the two sides of a comparison widen only when the loop writes one of them and not the
  other - the counter, against a bound it leaves alone (`x < w - 1`, computed once before
  the loop). A bound the loop writes itself (`_sm_lw = span.len` in a for-walk's header,
  `while (i < view.len)`) is one C++ loads every iteration, and there the widened loop is
  the worse one: MSVC vectorizes bench `sum`'s span scan at the `Int` counter (103 ms) and
  refuses it widened (1302, 140 ms). Nothing else moves: a slot read as a
  number - a call's argument, a cast, a pack item, a return - keeps its type, as does one
  compared with a slot that does, and an argument is never one (its type is the signature's).
  A read is judged per operand position (`ilOperandKind`): a `BinaryOp`'s symbol is a pool
  index, which is some slot's number as often as not. Measured: bench `blur` through row
  views, its kernel 46 ms to 33 ms under the bench's `/GL` flags (the expert C++ row: 34 ms),
  the loop four pixels per iteration through `movd`/`punpck`/`paddd` either way; without
  `/GL` the standalone compile vectorized at 33 ms all along; the sixteen bench rows as
  `run.js` times them, 0.989x their geometric mean against the compiler before, no row
  outside run-to-run noise. 41 goldens move, the prelude's digit writer (`end`, `pair`) in
  most of them. `--no-index-widths` turns it off.
  Not done, measured: the same `sum` loop written as a C++ `for` runs in 77 ms at either
  counter width - MSVC's canonical shape - against 103 ms for the goto form the emitter
  writes; a `for`-shaped emission is an emitter change that touches every loop.

## Printing it

`--showLinearRepresentation` prints one body per function: the file and signature, the tables,
then one line per instruction with the operands resolved and the source line appended. Every
body the emitter reads is printed - a task's `run`, a machine's method and a lambda's with
the plain ones - as the emitter reads it, after the concat fusion, the reference promotion
and the pure-call reuse; the for-walk, the loop-invariant motion and the span binding read a
body before them, the index widths too, and the topic `spandump` prints it there. Real output, verbatim:

```
# src/codegen/Codegen.kt:54  ns1_cgJoin (*List<Str> parts, Str separator) -> Str
types:   0 *List<Str>   1 Str   2 Int   3 Bool
vars:    0 parts:0:Argument   1 separator:1:Argument   2 _sm_expr1:2:Expression   3 _sm_expr2:3:Expression   4 _sm_expr3:3:Expression   5 _sm_expr4:1:Expression   6 out:1:Local   7 i:2:Local
pool:    0 ""   1 0   2 "<"   3 ">"   4 "+"   5 1
methods: 0 size:Method:1:ret=Int   1 appendStr:Method:2
labels:  0 L1   1 L2   2 L4
4   ,  Declare         out                                # var out: Str  (line 55)
5   ,  SetVar          out, ""                            # out = ""  (line 55)
6   ,  Declare         i                                  # var i: Int  (line 56)
7   ,  SetVar          i, 0                               # i = 0  (line 56)
8   ,  Label           L1                                 # L1:  (line 57)
9   ,  Call            _sm_expr1, size, parts             # _sm_expr1 = parts.size()  (line 57)
11  ,  IfFalse         _sm_expr2, L2                      # if (!_sm_expr2) goto L2  (line 57)
12  ,  BinaryOp        _sm_expr3, ">", i, 0                # _sm_expr3 = i > 0  (line 58)
```

A declaration followed by the instruction that writes it is one line in the emitted C++
(`Str out = "";`, `ilWritesDestination`); a declaration left behind by the slot hoisting
has no instruction of its own and stays a bare `Str _sm_expr1;`.

(`methods:` shows `name:kind:argCount`, plus `:static=<type>` for a static call and
`:ret=<type>` when the call has a result; a `Method`'s receiver is its first argument,
so `size:Method:1` is `parts.size()`.)

The dump is **deterministic** (tables in first-use order, one line per op) because the
build compares outputs byte for byte, so it can become a golden category
(`tests/golden/<fixture>.il.expected`). The extraction is pure and the dump goes to
stderr, so the emitted C++ is byte-identical with and without the flag (checked).

The type table lists only the entries something still names - a slot, a method record's
return or argument type, an op's type operand (`ilLiveTypes`). An entry interned for a slot
that was typed afterwards keeps its index (an index is an identity) but is not printed, so
a `?` in the table is an untyped slot and nothing else.

## What the corpus says

Measured over the whole compiler (`--root src`); the numbers come from
`bun tools/_il_report.mjs il.txt` over the dump
(`--showLinearRepresentation 2> il.txt`):

| | |
| --- | --- |
| bodies | 545 |
| instructions | 38,151 (14,268 of them are `Declare`) |
| `Unsupported` markers | **0** - the instruction set covers every statement shape the lowering produces |
| `Lambda` markers | **0** - a lambda is a closure construction (`CallCtor`) |
| extractor-synthesized slots (`_sm_base<n>`) | 1,595 |
| ... of those, untyped (`?`) | **93** (a `for`'s machine slot is one: the lowering built its class, so no rule names it - the count of them moves with the number of `for` loops in the sources) |
| ... folded at their single use | 15 |
| place instructions (`FieldAddr`/`IndexAddr`/`GetStaticAddr`) | 944 / 139 / 9 - each a declared `*T` slot |
| `Pack` (a container built from values) | 18 - the compiler's own list literals (`List<IlSignature>(...)`, `List<Str>(...)`, ...), one instruction each |
| materialised literals | **0** |
| assignments that copy a slot (`SetVar x, y`) | 408 |

- **A synthesized slot is a frame slot, not a hole in the shape.** It exists because a value
  position held more than a name (`a.f`, `a[i]`, `*p`); the type rules name it in all but 25
  cases over the compiler, so it is declared with the frame and read by name wherever it is
  used.

## Codegen from the IL

The emitter reads the instruction list for every body. Over the whole compiler source set
(`--root src`, 502 bodies) the record was:

| | |
| --- | --- |
| byte-identical with the statement path | 276 |
| the **same code**, with only the forced braces/indentation left | 224 |
| differing (the closure model: a class here, `[=]` in the statement path) | 2 |
| not expressible | **0** |

The backend does not re-spell anything: an operand becomes a leaf node - a slot is a
name, a constant is its literal - and `expr`/`call`/`memberAccess` write the text. A
place instruction is the one operand that has to be *built* rather than named: its text
is the address of what it names (`&x`, or `simse_addressOf(...)`), because that is what
the slot holds.

Three rules do this:

- **One instruction, one statement.** `attributes[i].size()` is an address instruction, a read
  and a call - three lines of C++, one operation each - so a backend never reconstructs an
expression.
- **`Declare`/`DeclareInit`, and the one block the flat form keeps**: a slot with a
  spelled type is declared with the frame (`T name;`, at the top of the body, where every
  `Declare` of a typed slot stands); a slot the type rules could not name is declared
  where its single definition is (`auto name = <value>;`) - the only place a value is
  ever inlined at its use; a shape with no type of its own, such as a bare `null`, prints
  where it is read. Either way the *value* is assigned where the instruction stands.
  Where a jump crosses such a declaration, C++ wants a scope (a `goto` may not skip an
  initialization, [stmt.dcl]/3, MSVC C2362): the backend opens exactly that block and
  closes it at the label the jump lands on - the only reason a body has braces, and why
  "linear" means *no scope the language does not force* (the emitted text still has 154
  bodies with braces).

Verified end to end:

```sh
./cmake-build-debug/simse_transpile.exe --root src -o a.cpp   # from the IL
bun build.js --cpp a.cpp --exe il_simse.exe     # the compiler, from the bytecode
./il_simse.exe --root src -o b.cpp           # it transpiles itself
cmp b.cpp a.cpp                                 # byte-identical
bun tools/stress.js --simse ./il_simse.exe      # 30/30
bun tools/bootstrap.js                          # and the fixed point holds (~0.8 s)
```

The port itself cost no runtime speed: an IL-emitted compiler against a
statement-emitted one measured 0.95 s against 0.93 s, best of 3, release.

The two differing bodies are the two lambdas in the compiler (`ns1_collectPackages`,
`ns3_driverGatherFiles` pass a lambda to `sort`): there the statement path's `[=]`
becomes the closure class the language specifies, which is the one difference the model
owns - and it is the text that is emitted, so a lambda *is* an instance of its class in
the output too.

## Lambdas: the closure, and the class it is

A lambda is projected the way `specs/memory-model.md` models it: a class with one field per
captured value and one method (`invoke`, which C++ spells `operator()`), so the value is an
instance and `&lambda` a counted handle to one.

- **The closure is computed**, not guessed: `IlClosure::captures` is the free variables of the
  body - the names it reads that are not its own parameters and not names it declares - in
  first-read order (reproducible, because the field order is what every downstream table
  follows). `makeAdder`'s `(v: Int) -> v + factor` captures `factor`; the five lambdas in
  `stress/objects`' `lambdas` part capture nothing.
- **The capture is a field, not a copy in the frame**: inside the body a captured
  name is `GetField this <name>` (and a write is `SetField`), and the construction
  passes the enclosing frame's values: `CallCtor dst, <Class>, captures...`, which the
  backend spells `Class{captures}`. An aggregate is not an expression, so its slot is
  never folded into a use - it gets a slot, like a place.
- **The class is emitted just above the first body that constructs it** (a definition
  precedes its construction, and the functions are emitted in a fixed order, so the
  placement is deterministic), and the method's body is the lambda's own `IlBody` -
  flat, and with `self` spelled as C++'s `this`.

```cpp
struct ns1_makeAdder_closure1 {
    Int factor;
    auto operator()(Int v) {
        auto _sm_expr1 = v + this->factor;
        return _sm_expr1;
    }
};
```

The corpus, with the closure classes in the emitted code:

| | |
| --- | --- |
| compiler bodies: byte-identical / same code / differing / not expressible | 170 / 149 / **2** / **0** |
| the 2 differing | `collectPackages` and `driverGatherFiles`: the closure class against the statement path's `[=](...)` - the closure model, by construction (see "Codegen from the IL") |
| `stress/lambdas` (capturing lambda, block-bodied lambda, lambdas as arguments) | builds and prints the golden output; the emitted compiler self-transpiles **byte-identically** and the corpus is 28/28 |

What is *not* projected yet, all outside the corpus: a nested lambda reading an
enclosing lambda's capture (the capture is a field, so it would have to be read into
a slot first), and an explicit capture list or capture by reference (`specs/`
deferred). `&lambda` rides the existing `Box`, i.e. `std::make_shared<Class>(instance)`.

## What stands between here and the flat form everywhere

| # | Item | State | Blocks |
| --- | --- | --- | --- |
| 1 | Every slot has a spelled type | **done for the frame**: the extractor asks `sema::typeOfExpr` for the slots it synthesizes, so 1,611 of the compiler's 1,636 are declared with the frame and 25 stay `?` (a shape with no type of its own, such as a bare `null`), which a backend folds at its single use | - |
| 2 | Shadowed source names become unique frame entries | **done**: the lowerer's frame name is unique in a body (`frameNameFor`, "Lowering from the syntax") | - |
| 3 | Borrow-of-temporary becomes an owned slot | work, small | codegen |
| 4 | Paths become address instructions (`IndexAddr`/`FieldAddr`) | **done**: 949 `FieldAddr`, 216 `IndexAddr`, 9 `GetStaticAddr` - declared `*T` slots the instructions read by name | - |
| 5 | Lambdas become closure classes + an `invoke` method | **done**: the closure is computed, the class carries it as fields, the method is the lambda's own `IlBody` | - |
| 6 | Value-position `&&` / `||` / `?:` materialise into slots through labels | not needed for codegen: `BinaryOp "&&"` prints as C++ `&&`, which already short-circuits; a *bytecode* target would need it (163 synthesized slots are `||`/`&&` chains) | - |
| 7 | Frame size: every slot is live for the whole body | deferred, by design | - |
| 8 | Literals ride the pool as **operand literals** (a negative operand is `pool[-1-n]`) | **done**; 1,486 materialised constants gone | - |
| 9 | Declarations are `Declare`/`DeclareInit` instructions | **done**; the placement is the lowering's, and the backend adds only the scope C++ forces | - |
| 10 | The IL backend (`LinearForm.kt` + `IlCodeGen.kt`) | **done**: the extractor, the printer, the backend (`emitIlBodyText`/`ilEmitOps`/the closure classes) and the two flags | - |

## Next

1. `verifyIlBody` (operand counts and kinds from the signature table, jump targets in
   range, a call's argument count against its `IlMethod`, every label defined).
2. The 25 untyped slots in the compiler, one shape at a time: a bare `null` in a value
   position is the bulk of them, and it needs the *expected* type - which a call's
   signature could supply where the type rules cannot. Each one closed removes a fold and
   makes another body purely instructions.
3. A *bytecode* target, if one is ever wanted: the instruction list is already one
   operation per instruction over declared slots, so what a VM would need on top is a
   register allocator (the frame keeps every slot live for the whole body, by design) and
   the value-position `&&`/`||` materialisation (item 6 below).

## Dropping the statement emitter

The IL is the *only* input to code generation: over `src` the record is the table under
"Codegen from the IL", and the two differences are the closure model's (`[=]` capture
list against the class the language specifies), not gaps in the instruction set.

- **A machine is expressible too.** A state machine's method is lowered as any body is -
  the lowerer every body has, with a kit writing the suspension (`src/linear/
  LinearFormMachine.kt`) and a pass making the instance (`src/linear/MachineIl.kt`) - and
  goes through `emitUnit` like any other (`emitMachineLowered`, `src/codegen/IlMachine.kt`),
  and `stress/yield` reports `5 bodies, 5 identical without
  blocks, 0 differing, 0 not expressible` - the emitted machine compiles and prints the
  expected output for both `for` forms, `continue` and `break` included.
- **A compiler built from IL-emitted output works**: transpiling `src` (the default
  now) and compiling that file gives a compiler that passes the whole stress corpus and
  reproduces its own source byte-for-byte - so the backend is complete for everything the
  compiler's own source needs.

`yield` is done (`emitYieldable`/`emitMachineLowered`: the body lowered to the ops, the
suspension written by a kit, the instance made by a pass - `impl_specs/yield.md`; the
machine's body is just another IL body - `stress/yield`), and `iter`
(`impl_specs/for.md`) is still open.

## Open decisions

1. ~~Operator opcodes typed or untyped?~~ **Untyped**: everything is already typed in the
   frame, so `["+", a, b, c]` and a lookup are enough.
2. **`IlMethod`'s fields**: implemented as `name` + `kind` + `argCount` +
   `staticBase` + `returnType` + `argTypes` - more than the minimum, because the
   verifier and the dump both want them and a call site is where a bug shows.
3. **Literal operands, or materialised constants?** *Decided: there is no `Imm` operand
   kind; the pool carries the literal, and a negative operand in a `Value` position means
   "the literal at `pool[-1 - n]`"* (`0`, `3.14`, `"abc"` - quotes included - `'a'`,
   `true`). That is the one encoding that keeps what the emitter prints *verbatim*: the
   pool holds a string token's own text, an integer's digits and `true`/`false`, which is
   exactly the C++ emitted verbatim - so `i > 0` stays `i > 0` instead of
   `_sm_base1 = 0; ... i > _sm_base1`; a numeric operand would be a second spelling of
   the same thing, and one more kind to resolve. A `null` is the exception and keeps its
   own op (`SetVar_Null`), because its spelling depends on the expected type
   (`Opt<T>()` vs `nullptr`) and the destination slot is where the IL has that type for
   certain.
4. **`SetVar_<Type>` opcodes** - *dropped*: the destination slot is typed, so
   `SetVar dst, value` says everything, and the value's own kind (a slot or a
   constant) is the operand's, not the opcode's. Six opcodes and `Move` collapsed into
   `SetVar`, plus `SetVar_Null` for the one constant whose spelling comes from the
   type rather than from a literal. A `SetVar_Constant`
   opcode was the alternative; it was left out because `SetVar x, 5` and
   `SetVar_Constant x, pool[5]` would then be two spellings of one instruction, and
   because the `Value` operand kind already states that a position accepts a constant.
5. **The dump's operand style**: resolved names next to the raw index only in the
   `?m5`-style fallbacks (which cannot happen for an instruction the extractor built).
6. ~~Does the IL replace the `Stmt` tree, or is it projected from it?~~ **Projected**: the
   extraction is pure and the flag proves the emitted C++ is unchanged.
7. **Declarations: a prologue, or a `Declare` instruction?** *Decided: a `Declare`
   instruction* (`Declare dst=Var`), and the *prologue too*: the lowerer declares a spellable
   slot at the top of the body and turns its initializer into an assignment where it stood,
   so a body has one scope and the emitted code is a prologue by construction. The `Declare`
   op is what is left for the slots that *stay* in place - the ones a type cannot spell in
   full, where `auto x;` is not a declaration. A backend folds `Declare` + the next
   instruction when that instruction writes the slot it declared (`ilWritesDestination`), which
   is how a declaration with an initializer stays one line.
