// Sections.kt
//
// The amalgamation's sink (impl_specs/generators.md): an ordered list of named pieces, the
// emitter adding a section at a time and a generator through `add`. Rendering writes each
// section's own text then its items, which is what keeps the step byte-neutral whichever
// writer put the text there.
//
// The predefined sections are the emitter's assembly *phases*; a name the emitter does not
// know is appended at the end. `add` is last write wins: a generator that cares checks `has`.

package compiler

data class NamedSection(
    var name: Str,
    var text: Str,
    var items: Dictionary<Str, Str>
)

// A write made to a named section while a capture is on (`Sections.beginCapture`): the
// section's name and the text, kept in the order the writes were made, so that performing
// them later (`Emitter.replayPlanned`) makes them in that order.
data class CapturedWrite(
    var name: Str,
    var text: Str
)

// `current` is an index into `sections`: a new section is always appended, so it never moves.
// The capture is the emitter's planning stage (`planProgramBodies`, codegen/CgReach.kt):
// while `capturing`, no write reaches a section. What the positional writers would add to
// the current section fills `capture`, and a named writer's write joins `captured`. While
// `dry` no write is kept at all: the planning stage runs a definition whose text is another
// pass's to write - a machine's class and its methods, which the prototype pass writes where
// the class is - and wants of it only what the run finds out, the for-walk's rewrites and
// the calls (`Emitter.emitMachineLowered`).
data class Sections(
    var sections: List<NamedSection>,

    var current: Int,

    var capturing: Bool,
    var capture: Str,
    var captured: List<CapturedWrite>,
    var dry: Bool
) {
    fun indexOf(name: *Str): Int {
        var i: Int = 0
        while (i < this.sections.size()) {
            if (this.sections[i].name == name) {
                return i
            }
            i++
        }
        return -1
    }

    fun section(name: *Str): Int {
        val found: Int = this.indexOf(name)
        if (found >= 0) {
            return found
        }
        this.sections.append(NamedSection(name, Str(), Dictionary<Str, Str>()))
        return this.sections.size() - 1
    }

    fun begin(name: *Str): Unit {
        this.current = this.section(name)
    }

    // The capture: from here to `endCapture` no write reaches a section.
    fun beginCapture(): Unit {
        this.capturing = true
        this.capture = Str()
        this.captured = List<CapturedWrite>()
    }

    // Ends the capture with what was written to the current section meanwhile. The writes
    // to named sections are `takeCaptured`'s.
    fun endCapture(): Str {
        this.capturing = false
        val text: Str = this.capture
        this.capture = Str()
        return text
    }

    fun takeCaptured(): List<CapturedWrite> {
        val writes: List<CapturedWrite> = this.captured
        this.captured = List<CapturedWrite>()
        return writes
    }

    fun appendText(text: Str): Unit {
        if (this.dry) {
            return
        }
        if (this.capturing) {
            this.capture.appendStr(text)
            return
        }
        val target: *NamedSection = *this.sections[this.current]
        target.text.appendStr(text)
    }

    fun appendLine(indent: Str, text: Str): Unit {
        if (this.dry) {
            return
        }
        if (this.capturing) {
            this.capture.appendStr(indent)
            this.capture.appendStr(text)
            this.capture.append('\n')
            return
        }
        val target: *NamedSection = *this.sections[this.current]
        target.text.appendStr(indent)
        target.text.appendStr(text)
        target.text.append('\n')
    }

    // Append to a named section without moving `current`. The emitter writes the closure
    // classes and their invoke functions into their own section while it walks the bodies.
    // Under a capture the write is kept with its section's name (`add` is a generator's, and
    // the generators run after the capture: it writes as it stands).
    fun appendTo(name: *Str, text: Str): Unit {
        if (this.dry) {
            return
        }
        if (this.capturing) {
            this.captured.append(CapturedWrite(*name, text))
            return
        }
        val at: Int = this.section(name)
        val target: *NamedSection = *this.sections[at]
        target.text.appendStr(text)
    }

    fun add(name: *Str, key: *Str, text: *Str): Unit {
        val at: Int = this.section(name)
        val target: *NamedSection = *this.sections[at]
        target.items.insert(key, text)
    }

    fun has(name: *Str, key: *Str): Bool {
        val target: *NamedSection = *this.sections[this.section(name)]
        return target.items.has(key)
    }

    fun get(name: *Str, key: *Str): Opt<Str> {
        val target: *NamedSection = *this.sections[this.section(name)]
        return target.items.get(key)
    }

    // In render order: the resource key `<resource>:<name>` is looked up for each.
    fun names(): List<Str> {
        var out: List<Str> = List<Str>()
        for (*section in this.sections) {
            out.append(section.name)
        }
        return out
    }

    // A block of its own: a blank line first, unless the output already ends with one.
    fun appendBlock(out: *Str, text: Str): Unit {
        if (text.size() == 0) {
            return
        }
        if (out.size() > 0 && !out.endsWith("\n\n")) {
            out.append('\n')
        }
        out.appendStr(text)
    }

    fun render(): Str {
        var out = Str()
        for (*section in this.sections) {
            this.appendBlock(*out, section.text)
            val keys: List<Str> = section.items.keys()
            for (itemKey in keys) {
                val item: *Str = section.items.getPtr(itemKey)
                this.appendBlock(*out, *item)
            }
        }
        return out
    }
}

// The predefined sections in assembly order (`impl_specs/generators.md`); `current` starts at
// `includes`, the emitter's first stage. `types` comes before `strings` because the string
// table is an array of `StrView` (a generated `Span<Char>`), and before `forward`/`resources`
// so a hand-written section can spell the alias.
fun sourceGenNewSections(): Sections {
    var list: List<NamedSection> = List<NamedSection>()
    list.append(NamedSection("includes", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("support", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("profile", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("types", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("strings", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("resources", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("forward", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("statics", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("prototypes", Str(), Dictionary<Str, Str>()))
    // The lambda classes and their free invoke functions: a data class at namespace scope
    // (so no `auto operator()` inside a function) plus the method that implements it. After
    // the prototypes, because an invoke body calls the program's functions.
    list.append(NamedSection("closures", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("init", Str(), Dictionary<Str, Str>()))
    list.append(NamedSection("bodies", Str(), Dictionary<Str, Str>()))
    return Sections(list, 0, false, Str(), List<CapturedWrite>(), false)
}

// One per compilation, held as a static so the emitter and every generator take it the same
// way - as `*Sections`, passed and never read through (`impl_specs/generators.md`). The
// driver resets it before anything writes (`sourceGenBegin`).

var sourceGenOutput: Sections = sourceGenNewSections()

fun sourceGenSink(): *Sections {
    return * sourceGenOutput
}

// A fresh assembly, so nothing of a previous compilation survives.
fun sourceGenResetSink(): Unit {
    sourceGenOutput = sourceGenNewSections()
}
