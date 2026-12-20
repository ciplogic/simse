package spanjoin

// A loop whose header is the join label of an `if` before it. The jump into the branch
// enters the loop there, so a span bound ahead of the label would be skipped on that path:
// the binding stands after the label, and the back edges jump to a label of their own.
// The binding is the linear form's (src/linear/SpanHoistIl.kt); the verifier found it
// reading its slot where no write reached it on that path, before the header was split.
fun joinedHead(xs: List<Int>, reset: Bool): Int {
    var total: Int = 0
    var i: Int = 5
    if (reset) {
        i = 0
    }
    while (i < xs.size()) {
        if (xs[i] == 3) {
            i++
            continue
        }
        total += xs[i]
        i++
    }
    return total
}

// The same over a Str, entered where the `if` joins - and the `||` is a jump to the header too.
fun vowelsFrom(text: Str, skipFirst: Bool): Int {
    var n: Int = 0
    var i: Int = 0
    if (skipFirst) {
        i = 1
    }
    while (i < text.size()) {
        val c: Char = text[i]
        if (c == 'a' || c == 'e') {
            n++
            i++
            continue
        }
        i++
    }
    return n
}

// A declaration the place promotion binds by reference is a pointer root on the form: the
// loop's growing call keeps the per-access conversion.
fun tokensOf(spec: *Str): List<Str> {
    var tokens: List<Str> = List<Str>()
    var current: Str = Str()
    var i: Int = 0
    while (i < spec.size()) {
        if (spec[i] == 44) {
            tokens.append(current)
            current = Str()
            i++
            continue
        }
        current = current + spec[i]
        i++
    }
    tokens.append(current)
    return tokens
}

fun main(): Unit {
    val xs: List<Int> = listOf<Int>(1, 2, 3, 4)
    println("1 " + joinedHead(xs, false).toString())
    println("2 " + joinedHead(xs, true).toString())
    var word: Str = "banana"
    println("3 " + vowelsFrom(word, false).toString())
    println("4 " + vowelsFrom(word, true).toString())
    println("5 " + tokensOf(&word).size().toString())
}
