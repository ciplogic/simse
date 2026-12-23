package interpitems

// An item a string interpolation or a hand-written `fmtStr`/`fmtStrWith` takes is its text,
// whichever way the call is answered. The concat fusion takes the whole call when the
// template is a literal (and the separator of an `fmtStrWith`), writing a number, a bool or
// a `Char` straight into the one buffer; a template or a separator read from a name is
// answered by the runtime's `fmtStr`, which takes a `*List<Str>`. That list was spelled with
// the items as they stood - `List<Str>{n}` - and C++ read a number as the list's *count*:
// the item was gone and the template came back (`x|y` for `x14y`), or cl.exe refused the
// file (a float; an item with no text of its own). A literal item was the same, fused or
// not: `"x${5}y"` printed `x@y`. An item is its text now, each kind where it is met: a
// literal at the constants pass, a type the fusion can never append through its `toString`
// at the extraction, and the rest as one `Concat` where the pack stands - the write the
// fusion itself makes of that item. A float prints as its `toString` does (`std::to_string`),
// which the control line here pins beside it. An enum has no `toString` by design and is its
// value, as `println` prints it.

enum class Color { Red, Green = 5 }

data class Pt(var x: Int, var y: Int) {
    fun toString(): Str {
        return fmtStr("(|, |)", this.x.toString(), this.y.toString())
    }
}

fun twice(n: Int): Int {
    return n * 2
}

fun main(): Int {
    // A number, a bool and a char no pass can know the value of: fused, then the same three
    // through the runtime.
    val n: Int = twice(7)
    val flag: Bool = n > 10
    val mark: Char = '!'
    println("n=$n b=$flag c=$mark")
    var nbc: Str = "n=| b=| c=|"
    val nbcView: StrView = spanOfStr(nbc)
    println(fmtStr(nbcView, n, flag, mark))

    // A literal item: its text, fused and through the runtime.
    var xy: Str = "x|y"
    val xyView: StrView = spanOfStr(xy)
    println("x${5}y")
    println(fmtStr("x|y", 5))
    println(fmtStr(xyView, 5))
    println(fmtStr(xyView, true))
    println(fmtStr(xyView, 'Z'))
    println("big ${5000000000} hex ${0x1F}")
    println(fmtStr(xyView, 5000000000))

    // A float: its `toString`, fused and through the runtime, a `Float32` and a literal too.
    val f: Float64 = 2.5
    val half: Float32 = 0.5
    println(f.toString())
    println("f=$f half=$half")
    println(fmtStr(xyView, f))
    println(fmtStr("f|", 1.25))

    // A value with a `toString` of its own.
    val p: Pt = Pt(1, 2)
    println("p=$p")
    println(fmtStr(xyView, p))

    // A separator read from a name: the runtime answers, with the same items.
    val sep: Char = '|'
    println(fmtStrWith(sep, "x|y", n))
    val at: Char = '@'
    println(fmtStrWith(at, "x@y@", n, flag))

    // A count that does not line up gets its template back, as ever.
    println(fmtStr("x|y", n, n))
    println(fmtStr(xyView, n, n))

    // A `Str` item and a borrowed one are themselves.
    val s: Str = "s"
    val ps: *Str = *s
    println(fmtStr(xyView, s))
    println(fmtStr(xyView, ps))

    // An enum is its value, as `println` prints it: fused, through the runtime, and a
    // member spelled in the item.
    val e: Color = Color.Green
    println("e=$e r=${Color.Red}")
    println(fmtStr(xyView, e))
    println(e)
    return 0
}
