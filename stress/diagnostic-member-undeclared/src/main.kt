package diagnostic_member_undeclared

fun main(): Int {
    val kids: List<Int> = listOf(1, 2)
    kids.insert(0, 3)
    val p: *Int = kids.getPtr(0)
    println((*p).toString())
    return 0
}
