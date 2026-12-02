package globalptrlist

// A member call - and a member read or write - through a file-level *pointer*: the base is
// the pointer's *value*, as a local pointer's is. `receiverOf` took the file-level
// variable's own address for every file-level name, which is right for a value
// (`plain.size()`: the method takes `*List<Int>`, the variable *is* the list) and wrong
// for a handle: `names.size()` on `var names: *List<Str>` was extracted with
// `GetStaticAddr "names"`, typed `**List<Str>`, and the C++ refused it (`cannot convert
// from 'SmallVector<Str,4>' to 'SmallVector<Str,4> **'`). The compiler's own `inferType`
// read its `ilStampTypes` through a local for that reason, until this was fixed. A call
// that mutates through the pointer must reach the list it points at.

data class Point(var x: Int, var y: Int)

var names: *List<Str> = null
var origin: *Point = null
var plain: List<Int> = List<Int>(0)

fun main(): Int {
    val local: List<Str> = listOf("a", "b")
    names = *local
    println(names.size())
    names.append("c")
    println(local.size())
    val same: *List<Str> = names
    println(same.size())
    val p: Point = Point(1, 2)
    origin = *p
    println(origin.x)
    origin.y = 5
    println(p.y)
    println(plain.size())
    plain.append(8)
    println(plain.size())
    return 0
}
