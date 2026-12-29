// Glob matching over `Str` (byte for byte, case-sensitive): the only wildcard is `*` (any run,
// including empty; it has no escape, and there is no `?`/`[...]`). A pattern compiles to a tagged
// union - `Exact` (one `==`) or `Parts` (`GlobParts`: anchored ends, middles, a `minLen` reject).
// Compile once, match many: `globCompile` + `.matches`; `globMatches` is the one-shot spelling.

package glob

// The segments of a `*`-carrying pattern: the anchored ends and the middle walk between them. An
// anchor of `""` is that side being `*`-open; `minLen` is the segments' total, the cheapest reject.
data class GlobParts(var prefix: Str, var suffix: Str, var middles: List<Str>, var minLen: Int) {
    // Whether `text` matches these segments; `end` is the suffix's wall the middles may not cross.
    // The body only reads, which is what lets the auto-borrow rewrite take `text` as `*Str` and the
    // whole match chain stay copy-free. Named `matchesText`, not `matches`, on purpose: the borrow
    // fixpoint is name-keyed, and a dispatcher calling a same-named method would never prove.
    fun matchesText(text: Str): Bool {
        if (text.size() < this.minLen) {
            return false
        }
        var at: Int = 0
        if (this.prefix.size() > 0) {
            if (!text.startsWith(this.prefix)) {
                return false
            }
            at = this.prefix.size()
        }
        var end: Int = text.size()
        if (this.suffix.size() > 0) {
            end = end - this.suffix.size()
            if (at > end) {
                return false
            }
        }
        for (*mid in this.middles) {
            val found: Int = text.findFrom(*mid, at)
            if (found < 0) {
                return false
            }
            val after: Int = found + mid.size()
            if (after > end) {
                return false
            }
            at = after
        }
        if (this.suffix.size() > 0) {
            return text.endsWith(this.suffix)
        }
        return true
    }
}

union class Glob(var Exact: Str, var Parts: GlobParts) {
    // The tag decides the rule: an exact word is one view `==` (nothing copied); a `Parts`
    // pattern's rule lives in `GlobParts.matchesText`, whose borrow proof this dispatcher inherits.
    // `None` (`Glob()`) matches nothing: `globCompile` never builds one.
    fun matches(text: Str): Bool {
        when (this.getTypeOf()) {
            SmGlobTypes.Exact -> {
                val word: *Str = this.getExact()
                return text == *word
            }

            SmGlobTypes.Parts -> {
                val parts: *GlobParts = this.getParts()
                return parts.matchesText(text)
            }

            else -> {
                return false
            }
        }
    }
}

// The pattern as the `Glob` a program matches with: the tag is the pattern's own shape, and `find`
// answers the first `*`, so a pattern without one never pays for the split.
fun globCompile(pattern: Str): Glob {
    if (pattern.find("*") < 0) {
        // The arm-constructor convention: `return (v)` builds the arm its type picks (`Exact`). The
        // arm *owns* its `Str`, so the one copy ownership needs happens on the owned local.
        val owned: Str = pattern
        return (owned)
    }
    val parts: List<Str> = pattern.split("*")
    var prefix: Str = ""
    var suffix: Str = ""
    var middles: List<Str> = List<Str>()
    var minLen: Int = 0
    var first: Int = 0
    var last: Int = parts.size() - 1
    if (pattern[0] != '*') {
        val head: Str = parts[0]
        prefix = head
        minLen = minLen + head.size()
        first = first + 1
    }
    if (pattern[pattern.size() - 1] != '*') {
        val tail: Str = parts[last]
        suffix = tail
        minLen = minLen + tail.size()
        last = last - 1
    }
    var i: Int = first
    while (i <= last) {
        val mid: Str = parts[i]
        if (mid.size() > 0) {
            middles.append(mid)
            minLen = minLen + mid.size()
        }
        i = i + 1
    }
    return (GlobParts(prefix, suffix, middles, minLen))
}

// The one-shot spelling: compile, match, drop. The compiled form is thrown away, so a
// loop over many texts against one pattern wants `globCompile` + `.matches` instead.
fun globMatches(pattern: Str, text: Str): Bool {
    val compiled: Glob = globCompile(pattern)
    return compiled.matches(text)
}
