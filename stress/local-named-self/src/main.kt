package localnamedself

// A local the program calls `self`. The receiver's slot is named `self` in the frame, and
// the compiler's own code reads the receiver through that name; the statement lowering
// renamed a local of it (`_sm_self_2`) in the tree before the extractor read the body, so
// a lookup by the name found the receiver. A body lowered from the syntax keeps the
// program's names - `self` resolves through the scopes to the local wherever it is in
// scope - so the receiver is reached by its slot (`selfSlot`), never by the name.
// `pick` reads both; `g` reads the file-level `self` after the block of a local of that
// name ended, as `local-after-block` does.
data class Holder(val n: Int) {
    fun pick(): Int {
        val self: Int = this.n * 2
        return self + this.n
    }
}

val self: Str = "static"

fun g(): Str {
    if (true) {
        val self: Str = "local"
        println(self)
    }
    return self
}

fun main(): Unit {
    println(Holder(3).pick())
    println(g())
}
