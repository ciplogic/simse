package json

// The `json` module: `value.toJson()` is the value's JSON text. The generator
// (`generators/JsonGen.kt`) emits one `toJson` extension per type the program uses, so a call
// binds to this declaration by the receiver's type (a free `toJson<T>` can't be overloaded).
@SmGen("json")
fun T.toJson<T>(): Str
