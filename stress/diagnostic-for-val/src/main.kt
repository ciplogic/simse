package app

// A `for` loop's element variable is a `val` even after the lowering folds the binding into
// the machine's out slot (`linMergeForElements`, impl_specs/linear-form-plan.md step 6):
// assigning to it is the same error as assigning to any other `val`.

fun main(): Int {
    val xs: List<Int> = listOf(1, 2, 3)
    for (v in xs) {
        v = 9
    }
    return 0
}
