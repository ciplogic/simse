package diagnostic_span_place

data class Point(var x: Int, var y: Int)

fun bump(p: *Point): Unit {
    p.x = 7
}

fun main(): Int {
    var xs: List<Point> = List<Point>()
    xs.append(Point(1, 2))
    val span: Span<Point> = spanOf(xs)
    span[0].x = 9
    bump(span[0])
    return xs[0].x
}
