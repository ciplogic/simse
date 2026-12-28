# The math folds: exact identities and the power-of-two division

Status: landed on the form (`src/linear/ConstIl.kt`, the rules; the `modules/math` module).
The two rules were a whole-program AST-to-AST rewrite before sema (`src/parser/FoldMath.kt`,
deleted 2026-12-28); they are fold rules in the body pass's constant round now - the
identity fold in `ilFoldOp`'s `Call` arm, the division peephole in its `BinaryOp` arm - so
the lowerer, the passes and the emitter see the unfolded program, and the fold happens on
the IL like every other fold's. The gate is the call's own record (`method.symbol` names
the wrapper), exact per call where the tree gate was name-level; the reach records a
folded call's name, so a `libm` section whose calls all folded is emitted whole now (it
was not, before). The rules below are unchanged.

## The `math` module

`modules/math` (`--module modules/math`, `import math`): the standard math library over
`Float64` and, for the functions a float-heavy program actually calls, `Float32` - one
thin inline wrapper per function in `_res.md`'s `libm` section (`simse_math_sin`, never
a bare `sin`), `<cmath>` included exactly when a program reaches for one of them. Every
declaration is marked `data`: read-only, a pure function of its arguments, so the borrow
fixpoint trusts callers through them and the purity machinery may reuse repeated calls.

## The identity fold: `sin(0.0)` is `0.0`

A call to a math wrapper whose literal argument matches an **exact identity** of the
correctly rounded function is replaced by the literal the function answers - never an
evaluated approximation, so a folded program is bit-identical to the unfolded one:

- the zero-preserving functions (`sin`, `tan`, `asin`, `atan`, `sinh`, `tanh`, `cbrt`)
  answer the zero they were given, sign included (`sin(-0.0)` is `-0.0`);
- `cos`, `cosh`, `exp` answer `1.0` at zero;
- the logarithms (`log`, `log2`, `log10`) answer `0.0` at one;
- `sqrt` answers the zero and the one it was given;
- `pow`'s C99 identities: `pow(x, 0.0)` is `1.0` for every `x` (NaN included),
  `pow(x, 1.0)` is `x` (only when `x` is already a float literal, so the call's type
  never moves), and `pow(1.0, y)` is `1.0` for every `y`;
- `atan2(0.0, 1.0)` is `0.0`;
- `abs` of a float literal drops its sign - an exact negation.

Every replacement is a *float* literal (a zero text gains `.0` when it lacks one), so
the float type the call answered is always what stands in its place. The gate is the
call's own record: `method.symbol` is the module's wrapper for the callee's name
(`simse_math_sin` / `simse_math_sinf` for the two widths) - exact per call, where the
tree pass gated the whole *name* and refused it when any declaration of it was the
program's own. A program that calls its own same-named `sin` still folds its `math.sin`
calls, because the record is the resolution.

## The division peephole: `x / 2.0` is `x * 0.5`

The one place a float operation is rewritten without knowing the operands' values. A
division whose divisor is a float literal whose text is an **exact power of two** becomes
a multiplication by the reciprocal:

- the integer-significand family (`2.0`, `4.0`, `1024.0`, up to 2^27) answers
  `"0." + 5^k padded to k digits` (2^-4 is `0.0625`);
- the fraction family (`0.5`, `0.25`, `0.125`) answers `2^k + ".0"`;
- a sign travels (`x / -2.0` is `x * -0.5`); an exponent form declines.

Both operations are bit-identical for every input - signs, zeros, infinities, NaNs and
subnormals included, because scaling a binary float by a power of two is exact in both
directions, and the reciprocal's decimal spelling round-trips exactly because powers of
two are finite decimals (`FoldExprs`' "a Float64 fold needs a spelling that parses back
to the same bits", satisfied by construction). An integer division never qualifies: it
truncates, and `x / 2` is not `x * 0.5`. The reward is the divider: `mulsd` is four
cycles of latency against `divsd`'s ~thirteen, and nothing on the divide unit.

## The walk, and the round

The tree pass was a bottom-up rewrite per module with the `foldExprsUnder` discipline -
a child that folds rebuilds its parent - and one lesson it had to learn the hard way:
the "changed" signal is a **fresh state per child**, not a shared one-way latch. A shared
latch cannot say "this subtree folded" once an earlier sibling has set it, and the
parent entered after a fold then discards its own folded children - exactly the shape
that lost every fold but the first declaration's (`fm module done changed=true
loud999=1`, the debug line that found it). The compiler's own fold walk carried the same
latch until 2026-12-09 (`foldExprsUnder`, `src/optimizations/FoldExprs.kt`): one run folded
one statement's expressions, and a temp merged in the same round kept its constant
unfolded for good (`impl_specs/linear-form-plan.md`, under step 13; `stress/fold-walk`).
On the form the lesson is the constant round's own: the rules run in
`ilFoldConstantsRound` to a fixed point, and a fold's literal is available to the reads
after it in the same walk. The two operands of the division rewrite spell differently -
the operator a `Text` operand (a positive pool index), the reciprocal a literal `Value`
(the encoded negative) - which the verifier catches one at a time.

## Measured, honestly

The peephole's A/B on this machine (the loop-carried `x / 2.0` / `y / 4.0` chain, old
vs new compiler binaries, interleaved): **~3%, inside noise** - because MSVC lowers a
power-of-two literal float division to a multiplication itself (`dumpbin /disasm`:
`fdiv=1 fmul=16` in *both* binaries, the one `fdiv` in the float printer). The
transformation is still the compiler's to make: it holds at `-O0` and `/Od` (where the
backend does nothing), on backends that decline it, and it composes with the fold
pipeline (`5.0 / 2.0` folds to `5.0 * 0.5` ahead of any later float work). The identity
fold needs no measurement - removing a call is removing a call.

## The pins

`stress/fold-math` (with `--module modules/math`): the identities fold (`0.0 + 1.0` in
the golden, no wrapper call beside them), `sin(0.75)` reaches the wrapper at run time
(the printed value is libm's own), and the peephole shows both families
(`5.0 * 0.5`, `0.5 * 4.0`).
