# Statics: implementation plan

Status: slice 1 (file-level `var`/`val`) implemented and green; the `object` slices (2-5) are
specified here, not implemented. Language rules: `specs/statics.md`. This file is the
contract: the AST schema, the emitted shapes, and the slices.

## AST schema

Two new declaration roles alongside `DataClass`/`Enum`/`TypeAlias`/`Function`:

```xml
<!-- a file-level static variable: var requests: Int = 0 -->
<Var kind='Var' line='3' column='5' name='requests' isVar='true'>
  <Type kind='Type.Named' name='Int'/>        <!-- same Type schema as fields -->
  <Init> ...expression... </Init>             <!-- omitted when there is no initializer -->
</Var>

<!-- object Defaults { var retries: Int = 3 ... } -->
<Object kind='Object' line='7' column='1' name='Defaults'>
  <TypeParam name='T'/>                       <!-- zero or more, as data classes -->
  <Var .../>                                  <!-- the static variables -->
  <Function .../>                             <!-- methods: later slice -->
</Object>
```

`Var` reuses the `Stmt.VarDecl` shape (`type`, `isVar`, `Init`) so the parser and
the emitters have one variable shape to handle. `Object` reuses `TypeParam` from
data classes and `Var` for its fields.

## Emitted shapes

The language's rules (`specs/statics.md`) map onto plain C++ globals plus one generated pass:
storage is value-initialized (starts empty), the pass assigns the initializers, and `main` calls
the pass first.

```cpp
// package counters:  var requests: Int = 0
Int ns1_requests{};

// object Defaults { var retries: Int = 3   var label: Str = "simse" }
SIMSE_PACK_PUSH
struct ns1_Defaults { Int retries; Str label; };
SIMSE_PACK_POP
ns1_Defaults ns1_Defaults_instance{};

// package app:  fun main(): Int { ... }
void simse_initStatics() {                 // emitted before main, called first
    {
        ns1_requests = 0;
    ns1_Defaults_instance.retries = 3;
        ns1_Defaults_instance.label = "simse";
    }
}

int main() {
    simse_initStatics();
    // ... the body
}
```

A generic object cannot be enumerated from its declaration, so the emitter **collects its
instantiations at reification time** (`impl_specs/reification.md`, below):

- every mention of an object with **concrete** type arguments (`Cache<Int>`, in a type
  position, a member access or a call) is recorded as (object, rendered arguments),
  deduplicated by that rendered text - the same text the emitted C++ uses, so the pass names
  the instance exactly as the program does;
- a mention inside a **generic body** is recorded against that body as a template mention
  (object name plus the argument expression as written, type parameters and all). When the
  body is itself reified with concrete arguments - the only way its code can run - the
  recorded mentions are substituted and joined to the concrete set.

The pass then emits, for each collected instantiation, that instantiation's
initializers against its instance. The mention that never gets a concrete
reification stays on the accessor's function-local static (the shape below),
which initializes it on first use.

Emitted shape: every object field is reached through an accessor that owns the
run-once guarantee, so the concrete and the residual case share one storage shape
and an initializer runs **once**, whichever path reaches it first:

```cpp
// object Cache<T> { var count: Int = 0   var label: Str = "c" }
template <class T>
SIMSE_PACK_PUSH
struct ns1_Cache { Int count; Str label; };
SIMSE_PACK_POP

// Storage is a zero-initialized variable template: no C++ dynamic initialization
// runs before the pass, and an untracked instantiation starts empty (never
// indeterminate).
template <class T> inline ns1_Cache<T> ns1_Cache_instance;
template <class T> inline bool ns1_Cache_initialized = false;

template <class T> void ns1_Cache_init();

template <class T>
ns1_Cache<T>& ns1_Cache_access() {
    if (!ns1_Cache_initialized<T>) {
        ns1_Cache_initialized<T> = true;      // first, so an initializer that reads
        ns1_Cache_init<T>();                  // the object sees the same state
    }
    return ns1_Cache_instance<T>;
}

template <class T>
void ns1_Cache_init() {
    ns1_Cache_access<T>().count = 0;
    ns1_Cache_access<T>().label = "c";
}

// collected: run each reified instantiation's initializers once, before main
void simse_initStatics() {
    ns1_Cache_initialized<Int> = true;
    ns1_Cache_init<Int>();
    ns1_Cache_initialized<Str> = true;
    ns1_Cache_init<Str>();
}
```

A field initializer is therefore emitted exactly once and runs exactly once: the
pass marks the instantiation initialized before running its initializers, and
the accessor does the same on the first use of an instantiation the collection
did not see (`tools/statics_probe.cpp` counts the runs to pin that). Default
member initializers are deliberately **not** used - with a pass that assigns the
same expressions, a constructor-applied initializer would run twice.

Accesses: `requests` -> `ns1_requests`; `Defaults.retries` ->
`ns1_Defaults_instance.retries`; `Cache<Int>.count` ->
`ns1_Cache_instance<Int>().count`. Prefixing follows the package rules
(`impl_specs/rtl-abi.md`).

## The initializer is a body

Each file-level variable's initializer is spelled from the IL, as a function's own
expressions are (`impl_specs/linear-form-plan.md`, step 14). It used to be spelled from the
syntax alone (`expr` on the initializer), which gave it none of the lowering a body gets -
a lambda in one was `unsupported: a lambda outside a closure construction`, and a union
class's construction was refused - and which kept a call resolved by name in the emitter a
second time.

`emitStaticInit` (`src/codegen/CgEmitType.kt`) makes each initializer the statement
`name = initializer` (`cgStaticInitStmt`) and gives each **file's** statements to
`cgStaticInitBody`: the stages `emitFunction` runs, in its order - the lowering, the type
pass, the finishing, `emitBodyAt` - on a declaration made for the body (no parameters, no
receiver, at the file's first initializer; the destructor's is the precedent,
`emitUninit`). The text is spelled in a block of its own inside `simse_initStatics()`:

```cpp
// val base: Int = 40   val xs: List<Int> = listOf(1, 2, 3)   val box: Box = Box(5)
void simse_initStatics() {
    {
        ns1_Box _sm_base2;
        List<Int> _sm_base1;
        ns1_base = 40;
        _sm_base1 = List<Int>{1, 2, 3};
        ns1_xs = _sm_base1;
        _sm_base2 = ns1_Box{5};
        ns1_box = _sm_base2;
    }
}
```

- **One block per file.** Each body is extracted on its own and numbers its temporaries from
  the first, so in one scope two files' would meet. The block is also what keeps a report
  true: the body's file is the one its initializers stand in.
- **What a body gets, an initializer gets.** A literal or a name is spelled exactly as
  before; a call's value goes through a declared temporary first, because a call's result
  stays one (`impl_specs/linear-form-plan.md`, step 5). A lambda is a closure class, and its
  omitted parameter types come from the variable's declared type as a local's come from the
  local's; a union class is constructed through its `initByValue` arm.
- **A static of callable type is called through its value.** `handler(2)` on a file-level
  `handler: (Int) -> Int` used to be spelled `handler(2)`, unqualified, and C++ refused it;
  the extraction reads the static into a slot and calls through it, as it does for a
  captured callable (`ilCalleeIsCallableStatic`).
- **A function an initializer calls takes the ABI its calls give it.** `collectSretFns`
  (`src/codegen/CgCore.kt`) used to keep every name an initializer mentions by value,
  because the by-name spelling could not spell the out-parameter form. On the compiler's
  own tree 15 functions take it now.
- **The emitter asks `ilCallSurface` in one place.** The rule is asked at the extraction and
  read from the call's record; the emitter's own tables no longer ask it
  (`callSurfaceFromSyntax` is gone), and neither is the spelling of a list literal from
  syntax (`listLiteralText`) - the extraction's `Pack` spells `listOf(...)` in an
  initializer as it does in a body.
- **The order is today's.** The initializers stand in the pass in the order they did, which
  is all the language promises about them (`specs/statics.md`, "Initialization").

`stress/statics-init` pins the lambda, the union class's construction, the call through the
callable static and the rest with an emission golden; the previous compiler refuses it.
`stress/statics-list`, `stress/enum-toint` and `stress/statics-member` keep their answers.

## When a file-level variable folds to its literal

A file-level `val` or `var` of a simple type (`Str`, `Bool`, `Char`, the `Int*`
widths, the `Float*` ones) whose initializer is a literal is a candidate for the
form's constants pass (`src/linear/ConstIl.kt`, over the table
`src/linear/ConstGlobals.kt` builds): every read of the name, a `GetStatic` on the
form, becomes the literal. It stays one only while nothing in the program writes it,
takes its address (a method call's receiver among them - it is handed over as
`T* self`), binds the name (a parameter or a local of that name is what the name
means there), or passes it to a function that takes a handle. The analysis is by
name over the whole program, because the AST does not record what a name
resolved to - so one binding anywhere retires the name everywhere.

"The whole program" is the whole module: every function's body, a class's member
functions included, and a file-level initializer. The walk used to cover the
top-level functions alone, so three things a member does were invisible to it - a
write, a parameter or local that shadows the name, and a name handed to a member
function through a pointer parameter - and every read of such a name became its
initial literal: `late = late + 1` in a member emitted `ns1_late = 1;`, a
parameter named like a constant read as the constant. `stress/statics-member`
pins the three shapes, and the fold that still reaches a member.

## Slices

Each slice keeps the five differentials byte-identical and the bootstrap fixed point intact,
and adds its own `stress/<name>` case.

1. **File-level `var`/`val`.** Parser: a top-level `var`/`val` declaration. Sema: statics in
   the module symbol table, and expression-name resolution (locals and parameters shadow
   statics). Codegen: storage, the pass, and the call at the top of `main`, plus expression
   names.

   *Landed.* The declaration role is `Var`, the parser requires the `:` type (a missing
   annotation reports `expected ':'`), the module scope is pushed per file by `buildVisible`
   and popped by `run`, and codegen collects the declarations in source order into
   `statics`/`staticsByName` (prelude statics skipped) and emits them before the function
   prototypes, so `simse_initStatics` and `main` can both call them. `stress/statics` pins it;
   `tools/array_layout_probe.cpp` pins the empty-array sharing slice 4 depends on.

   *First use in the compiler:* the scanner's three tables (`reservedWordTable`,
   `multiCharOperatorTable`, `tokenStartTable` in `src/lex/Scanner.kt`) are file-level
   statics: the pass builds each once and the hot comparisons read them through a raw pointer
   (`*List<T>`), where an accessor returning a `List<Str>` rebuilt the table per call -
   `matchOperator` runs for every token, so that was an allocation per token. The driver
   contract this adds: the pass is named `simse_initStatics`, and a host that links a generated
   component **without** a `main` of its own - `tests/*_simse_main.cpp`, the differential
   drivers - must call `simse_initStatics()` before using the component (those four do).
2. **`object` (non-generic).** Parser: `object` with `Var` members. Sema: the
   object name in the declaration namespace; `Name.field` in expressions and as
   an assignment target. Codegen: the struct, the instance, pass entries, member
   access.
3. **Generic `object`.** Sema: type arguments on object access. Codegen: the
   template struct, the per-instantiation accessor, the reification-time
   **instantiation collection** (concrete mentions plus substitutions through
   reified generic bodies), the pass entries for the collected instantiations, and
   instantiation-aware access (`Cache<Int>.count`). The collection is what makes
   "initialized before `main`" hold for every instantiation a program can reach.
4. **The payoff: `arrayEmpty` moves to Simse.**

   ```text
   object EmptyArrayData<T> { var empty: Array<T> = Array<T>(0) }

   fun arrayEmpty<T>(): Array<T> {
       return EmptyArrayData<T>.empty
   }
   ```

   `Array<T>(0)` is the spec's zero-length construction
   (`specs/built-in-types.md`) and is already allocation-free in the shim - `count
   <= 0` returns the shared zero-length block - so the object's initializer needs
   nothing below it: there is no circularity between the object and
   `arrayEmpty`. What leaves C++ is the `@SmGen("res", "listops", "simse_arrayEmpty")`
   declaration
   and its implementation (the `listops` section of `src/rtl/_res.md`); the shim's
   internal zero-length block
   stays, because it is what a C++ `Array<T>` default-constructs to (the type's
   own default, not a language-level static). The first piece of the *language*
   surface written in Simse.
5. **Methods inside `object`** (not in the first three slices): a function in an
   `object` body, lowered to a free function that reads the instance's fields by
   simple name.

## Verification per slice

- `_msvc_build.bat` in `cmake-build-debug`: all five differentials byte-identical
  and `stage1_check` (the two-ring fixed point) still passing.
- `simse_tests.exe`: goldens regenerate only where the emission changed on
  purpose (`--update`, then review, then check mode).
- `bun tools/stress.js` on both rings, including the slice's new case.
- the published bootstrap regenerated when the compiler's own emission changes
  (it is the stage-1 output; `bun build.js --release --bootstrap` writes it and
  compiles it).

`tools/statics_probe.cpp` pins the runtime shape of the design - the empty
storage, the pass, and the per-instantiation generic accessor - before the
language features exist.
