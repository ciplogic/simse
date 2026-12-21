package deep_member_chain

// A member chain longer than the emitter's fold bound compiles. The emitter folds a run of
// single-use temporaries into one expression and rebuilds it by recursion, to twenty-four
// levels (`ilFoldDepth`, src/codegen/IlSlot.kt): a link asked deeper was spelled as nothing,
// and the transpile failed - `internal: the body of 'ns1_f' is not expressible in the IL
// ('GetField' cannot be expressed yet)` - at twenty-five links read whole, twenty-five in a
// comparison, twenty-four in a call's argument. A link past the bound is a named slot now,
// and the links above it start again from its name. The expected output is by hand: the
// last node's value (201); `0`, since the chain's end is the last node and not null;
// the value at the chain's middle plus one (102); and that last value 200 times
// over, 40200.


data class Node(val v: Int, val next: *Node)

fun addOne(x: Int): Int {
    return x + 1
}

// The chain, read whole into a value.
fun chainEnd(b: *Node): Int {
    val v: Int = b.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.v
    return v
}

// The chain against null: its end is the last node.
fun chainIsNull(b: *Node): Int {
    var r: Int = 0
    if (b.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next == null) {
        r = 1
    }
    return r
}

// Half the chain, as a call's argument.
fun chainArgument(b: *Node): Int {
    return addOne(b.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.v)
}

// The chain 200 times over: the links of one chain are named slots, and a body holds
// many chains.
fun chainSum(b: *Node): Int {
    var total: Int = 0
    var i: Int = 0
    while (i < 200) {
        total = total + b.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.next.v
        i++
    }
    return total
}

fun main(): Unit {
    val count: Int = 201
    val nodes: List<Node> = List<Node>()
    var i: Int = 0
    while (i < count) {
        nodes.append(Node(i + 1, null))
        i++
    }
    val view: Span<Node> = spanOf(nodes)
    i = 0
    while (i + 1 < count) {
        nodes[i].next = view.atPtr(i + 1)
        i++
    }
    val b: *Node = view.atPtr(0)
    println(chainEnd(b).toString())
    println(chainIsNull(b).toString())
    println(chainArgument(b).toString())
    println(chainSum(b).toString())
}
