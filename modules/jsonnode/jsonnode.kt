package jsonnode

// The `json` module's *dynamic* reader and writer, its own module so a program using only the typed
// writer (`import json`) does not carry the parser (`--module modules/jsonnode` opts in). `JsonNode`
// is a tagged union over the six JSON shapes (`None` is `null`); `parseJson` reads, `toJson()` writes.
// The recursive arms are handle lists (`List<&JsonNode>`), the only complete-type shape
// (`containers.hpp`; inline storage would embed its elements).

// ---- the value ----

union class JsonNode(
    var Boolean: Bool,
    var Number: Float64,
    var Text: Str,
    var Items: List<&JsonNode>,
    var Members: List<&JsonMember>
)

data class JsonMember(var key: Str, var value: &JsonNode)

// ---- reading a node ----

fun JsonNode.isNull(): Bool {
    return this.isOfType(SmJsonNodeTypes.None)
}

fun JsonNode.isArray(): Bool {
    return this.isOfType(SmJsonNodeTypes.Items)
}

fun JsonNode.isObject(): Bool {
    return this.isOfType(SmJsonNodeTypes.Members)
}

fun JsonNode.isBool(): Bool {
    return this.isOfType(SmJsonNodeTypes.Boolean)
}

fun JsonNode.isNumber(): Bool {
    return this.isOfType(SmJsonNodeTypes.Number)
}

fun JsonNode.isText(): Bool {
    return this.isOfType(SmJsonNodeTypes.Text)
}

// The string arm, or `""` when another arm is live.
fun JsonNode.text(): Str {
    if (this.isOfType(SmJsonNodeTypes.Text)) {
        return this.Text
    }
    return ""
}

// The number arm, or `0` when another arm is live.
fun JsonNode.number(): Float64 {
    if (this.isOfType(SmJsonNodeTypes.Number)) {
        return this.Number
    }
    return 0.0
}

// The boolean arm, or `false` when another arm is live.
fun JsonNode.boolean(): Bool {
    if (this.isOfType(SmJsonNodeTypes.Boolean)) {
        return this.Boolean
    }
    return false
}

// The element count of an array or object, and `0` for anything else.
fun JsonNode.size(): Int {
    if (this.isOfType(SmJsonNodeTypes.Items)) {
        return this.Items.size()
    }
    if (this.isOfType(SmJsonNodeTypes.Members)) {
        return this.Members.size()
    }
    return 0
}

// The array's element at `index`, or JSON `null` when this is not an array or the index is
// out of range - so a chain of reads never fails, it just stops at a `null` node.
fun JsonNode.at(index: Int): JsonNode {
    if (this.isOfType(SmJsonNodeTypes.Items) && index >= 0 && index < this.Items.size()) {
        val handle: &JsonNode = this.Items[index]
        return *handle
    }
    return JsonNode()
}

// The object's member named `key`, or JSON `null`.
fun JsonNode.get(key: Str): JsonNode {
    if (!this.isOfType(SmJsonNodeTypes.Members)) {
        return JsonNode()
    }
    for (member in this.Members) {
        if (member.key == key) {
            val handle: &JsonNode = member.value
            return *handle
        }
    }
    return JsonNode()
}

fun JsonNode.has(key: Str): Bool {
    if (!this.isOfType(SmJsonNodeTypes.Members)) {
        return false
    }
    for (member in this.Members) {
        if (member.key == key) {
            return true
        }
    }
    return false
}

// ---- building a node ----

fun jsonNull(): JsonNode {
    return JsonNode()
}

fun jsonBool(value: Bool): JsonNode {
    var node: JsonNode = JsonNode()
    node.setBoolean(value)
    return node
}

fun jsonNumber(value: Float64): JsonNode {
    var node: JsonNode = JsonNode()
    node.setNumber(value)
    return node
}

fun jsonText(value: Str): JsonNode {
    var node: JsonNode = JsonNode()
    node.setText(value)
    return node
}

// The value is boxed into a handle: `jsonField("k", jsonText(..))`, no `&` spelled.
fun jsonField(key: Str, value: JsonNode): &JsonMember {
    var boxed: JsonNode = value
    return &JsonMember(key, &boxed)
}

// An array: each element is boxed into a handle, so the call site passes plain `JsonNode`s.
fun jsonArray(items: List<JsonNode>): JsonNode {
    var handles: List<&JsonNode> = List<&JsonNode>()
    for (boxed in items) {
        handles.append(&boxed)
    }
    var node: JsonNode = JsonNode()
    node.setItems(handles)
    return node
}

// An object: the members are already handles (`jsonField` builds them).
fun jsonObject(members: List<&JsonMember>): JsonNode {
    var node: JsonNode = JsonNode()
    node.setMembers(members)
    return node
}

// ---- writing a node ----

// A number is a `Float64`, but a JSON number should read back as written: C++'s `to_string` always
// prints six decimals, so integral values lose trailing zeros, fractional ones keep significant digits.
fun jsonNumberText(value: Float64): Str {
    val printed: Str = value.toString()
    if (printed.find(".") < 0) {
        return printed
    }
    var end: Int = printed.size()
    while (end > 0 && printed[end - 1] == '0') {
        end--
    }
    if (end > 0 && printed[end - 1] == '.') {
        end--
    }
    return printed.substr(0, end)
}

// One JSON string, quoted and escaped, appended to `out`.
fun jsonWriteQuoted(out: *Str, value: Str): Unit {
    out.append('"')
    for (ch in value) {
        if (ch == '"') {
            out.append('\\')
            out.append('"')
        } else if (ch == '\\') {
            out.append('\\')
            out.append('\\')
        } else if (ch == '\n') {
            out.append('\\')
            out.append('n')
        } else if (ch == '\r') {
            out.append('\\')
            out.append('r')
        } else if (ch == '\t') {
            out.append('\\')
            out.append('t')
        } else {
            out.append(ch)
        }
    }
    out.append('"')
}

// The writer walks a node into one buffer, so a nested structure costs one `Str` and no
// intermediate node text.
data class JsonWriter(var out: Str) {
    fun write(node: JsonNode): Unit {
        when (node) {
            None -> {
                this.out.appendStr("null")
            }

            Boolean -> {
                if (node.Boolean) {
                    this.out.appendStr("true")
                } else {
                    this.out.appendStr("false")
                }
            }

            Number -> {
                this.out.appendStr(jsonNumberText(node.Number))
            }

            Text -> {
                jsonWriteQuoted(*this.out, node.Text)
            }

            Items -> {
                this.out.append('[')
                var i: Int = 0
                while (i < node.Items.size()) {
                    if (i > 0) {
                        this.out.append(',')
                    }
                    val handle: &JsonNode = node.Items[i]
                    this.write(*handle)
                    i++
                }
                this.out.append(']')
            }

            Members -> {
                this.out.append('{')
                var i: Int = 0
                while (i < node.Members.size()) {
                    if (i > 0) {
                        this.out.append(',')
                    }
                    val member: &JsonMember = node.Members[i]
                    jsonWriteQuoted(*this.out, member.key)
                    this.out.append(':')
                    val handle: &JsonNode = member.value
                    this.write(*handle)
                    i++
                }
                this.out.append('}')
            }
        }
    }
}

fun JsonNode.toJson(): Str {
    var writer: JsonWriter = JsonWriter(Str())
    writer.write(this)
    return writer.out
}

// ---- the parser ----

// The reader: a cursor over the text; `Res` failures carry the byte they happened at (no exceptions).
data class JsonReader(var text: Str, var at: Int) {
    fun fail(message: Str): Res<JsonNode> {
        return Res<JsonNode>.err(fmtStr("json: | at byte |", message, this.at.toString()))
    }

    fun failText(message: Str): Res<Str> {
        return Res<Str>.err(fmtStr("json: | at byte |", message, this.at.toString()))
    }

    fun failChar(message: Str): Res<Char> {
        return Res<Char>.err(fmtStr("json: | at byte |", message, this.at.toString()))
    }

    fun skipSpace(): Unit {
        while (this.at < this.text.size()) {
            val ch: Char = this.text[this.at]
            if (!ch.isSpace()) {
                break
            }
            this.at++
        }
    }

    // Whether `word` is here, and the cursor past it when it is.
    fun consume(word: Str): Bool {
        if (this.at + word.size() > this.text.size()) {
            return false
        }
        if (this.text.substr(this.at, word.size()) == word) {
            this.at = this.at + word.size()
            return true
        }
        return false
    }

    fun parseValue(): Res<JsonNode> {
        this.skipSpace()
        if (this.at >= this.text.size()) {
            return this.fail("unexpected end of input")
        }
        val ch: Char = this.text[this.at]
        if (ch == '{') {
            return this.parseObject()
        }
        if (ch == '[') {
            return this.parseArray()
        }
        if (ch == '"') {
            val parsedText: Res<Str> = this.parseString()
            val text: Str = parsedText!!
            return Res<JsonNode>.ok(jsonText(text))
        }
        if (ch == 't' || ch == 'f' || ch == 'n') {
            return this.parseLiteral()
        }
        return this.parseNumber()
    }

    fun parseLiteral(): Res<JsonNode> {
        if (this.consume("true")) {
            return Res<JsonNode>.ok(jsonBool(true))
        }
        if (this.consume("false")) {
            return Res<JsonNode>.ok(jsonBool(false))
        }
        if (this.consume("null")) {
            return Res<JsonNode>.ok(jsonNull())
        }
        return this.fail("expected a value")
    }

    fun parseNumber(): Res<JsonNode> {
        val start: Int = this.at
        while (this.at < this.text.size()) {
            val ch: Char = this.text[this.at]
            if (ch.isDigit() || ch == '-' || ch == '+' || ch == '.' || ch == 'e' || ch == 'E') {
                this.at++
            } else {
                break
            }
        }
        if (this.at == start) {
            return this.fail("expected a value")
        }
        val token: Str = this.text.substr(start, this.at - start)
        val value: Opt<Float64> = token.toFloat()
        if (!value.hasValue()) {
            return this.fail(fmtStr("bad number '|'", token))
        }
        return Res<JsonNode>.ok(jsonNumber(value.value()))
    }

    // The cursor is on the opening quote.
    fun parseString(): Res<Str> {
        this.at++
        var out: Str = Str()
        while (this.at < this.text.size()) {
            val ch: Char = this.text[this.at]
            this.at++
            if (ch == '"') {
                return Res<Str>.ok(out)
            }
            if (ch != '\\') {
                out.append(ch)
                continue
            }
            if (this.at >= this.text.size()) {
                break
            }
            val esc: Char = this.text[this.at]
            this.at++
            if (esc == '"') {
                out.append('"')
            } else if (esc == '\\') {
                out.append('\\')
            } else if (esc == '/') {
                out.append('/')
            } else if (esc == 'n') {
                out.append('\n')
            } else if (esc == 'r') {
                out.append('\r')
            } else if (esc == 't') {
                out.append('\t')
            } else if (esc == 'b') {
                out.append('\b')
            } else if (esc == 'f') {
                out.append('\f')
            } else if (esc == 'u') {
                val parsedHex: Res<Char> = this.parseUnicodeEscape()
                val decoded: Char = parsedHex!!
                out.append(decoded)
            } else {
                return this.failText("bad escape")
            }
        }
        return this.failText("unterminated string")
    }

    fun parseUnicodeEscape(): Res<Char> {
        if (this.at + 4 > this.text.size()) {
            return this.failChar("bad unicode escape")
        }
        var code: Int = 0
        var i: Int = 0
        while (i < 4) {
            val ch: Char = this.text[this.at]
            this.at++
            val digit: Int = jsonHexValue(ch)
            if (digit < 0) {
                return this.failChar("bad unicode escape")
            }
            code = code * 16 + digit
            i++
        }
        // `Char` is one byte: a code point above ASCII becomes `?` (surrogate pairs and
        // non-Latin text need the UTF-8 work the module does not do yet).
        if (code > 127) {
            return Res<Char>.ok('?')
        }
        return Res<Char>.ok('\0' + code)
    }

    // The cursor is on `[`.
    fun parseArray(): Res<JsonNode> {
        this.at++
        var items: List<&JsonNode> = List<&JsonNode>()
        this.skipSpace()
        if (this.at < this.text.size() && this.text[this.at] == ']') {
            this.at++
            return Res<JsonNode>.ok(this.arrayNode(items))
        }
        while (true) {
            val parsedValue: Res<JsonNode> = this.parseValue()
            var value: JsonNode = parsedValue!!
            items.append(&value)
            this.skipSpace()
            if (this.at >= this.text.size()) {
                return this.fail("unterminated array")
            }
            val ch: Char = this.text[this.at]
            this.at++
            if (ch == ']') {
                return Res<JsonNode>.ok(this.arrayNode(items))
            }
            if (ch != ',') {
                return this.fail("expected ',' or ']'")
            }
        }
    }

    // A node over the array's handles (the parser builds handles directly; `jsonArray` takes values).
    fun arrayNode(items: List<&JsonNode>): JsonNode {
        var node: JsonNode = JsonNode()
        node.setItems(items)
        return node
    }

    // The cursor is on `{`.
    fun parseObject(): Res<JsonNode> {
        this.at++
        var members: List<&JsonMember> = List<&JsonMember>()
        this.skipSpace()
        if (this.at < this.text.size() && this.text[this.at] == '}') {
            this.at++
            return Res<JsonNode>.ok(jsonObject(members))
        }
        while (true) {
            this.skipSpace()
            if (this.at >= this.text.size() || this.text[this.at] != '"') {
                return this.fail("expected a string key")
            }
            val parsedKey: Res<Str> = this.parseString()
            val key: Str = parsedKey!!
            this.skipSpace()
            if (this.at >= this.text.size() || this.text[this.at] != ':') {
                return this.fail("expected ':'")
            }
            this.at++
            val parsedValue: Res<JsonNode> = this.parseValue()
            var value: JsonNode = parsedValue!!
            members.append(&JsonMember(key, &value))
            this.skipSpace()
            if (this.at >= this.text.size()) {
                return this.fail("unterminated object")
            }
            val ch: Char = this.text[this.at]
            this.at++
            if (ch == '}') {
                return Res<JsonNode>.ok(jsonObject(members))
            }
            if (ch != ',') {
                return this.fail("expected ',' or '}'")
            }
        }
    }
}

fun jsonHexValue(ch: Char): Int {
    if (ch >= '0' && ch <= '9') {
        return ch - '0'
    }
    if (ch >= 'a' && ch <= 'f') {
        return ch - 'a' + 10
    }
    if (ch >= 'A' && ch <= 'F') {
        return ch - 'A' + 10
    }
    return -1
}

// The reader's entry point: the whole body, or a `Res` error naming the byte. Trailing whitespace
// is allowed; trailing text is not (a partial parse is a malformed body).
fun parseJson(text: Str): Res<JsonNode> {
    var reader: JsonReader = JsonReader(text, 0)
    val parsed: Res<JsonNode> = reader.parseValue()
    val node: JsonNode = parsed!!
    reader.skipSpace()
    if (reader.at != text.size()) {
        return Res<JsonNode>.err(fmtStr("json: trailing text at byte |", reader.at.toString()))
    }
    return Res<JsonNode>.ok(node)
}
