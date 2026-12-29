package sqlite

// The `sqlite` module: a SQLite binding built entirely on the `native` generator
// (impl_specs/native-interop.md): one body-less declaration per C function, nothing linked. This
// file is the *raw* layer; the friendly layer (`open`/`exec`/`query`/`Row`, the builder) is `sqlite.kt`/`builder.kt`.

// The out-parameter shapes: one field at offset zero, where the library's `sqlite3*` write lands.
native class OpenedDb(var db: RawPtr)

native class PreparedStmt(var stmt: RawPtr)

// ---- the database handle ---------------------------------------------------

// `sqlite3_open_v2`. SQLITE_OK with a null handle means the library never loaded; any
// other code is SQLite's own failure (the message is `sqlite3ErrMsg`).
@SmGen("native", "libsqlite3.so.0", "sqlite3_open_v2")
fun sqlite3Open(path: Str, db: *OpenedDb, flags: Int, vfs: RawPtr): Int

// `sqlite3_close_v2`.
@SmGen("native", "libsqlite3.so.0", "sqlite3_close_v2")
fun sqlite3Close(db: RawPtr): Int

// `sqlite3_errmsg`: the last failure's message; a null handle answers "not an error", which is why
// the open failure says so itself.
@SmGen("native", "libsqlite3.so.0", "sqlite3_errmsg")
fun sqlite3ErrMsg(db: RawPtr): Str

// `sqlite3_exec` with no callback and no error-out: the whole script runs, statement after
// statement (schema, BEGIN/COMMIT, PRAGMA); the trailing slots are untyped pointers passed null.
@SmGen("native", "libsqlite3.so.0", "sqlite3_exec")
fun sqlite3Exec(db: RawPtr, sql: Str, callback: RawPtr, arg: RawPtr, errmsg: RawPtr): Int

@SmGen("native", "libsqlite3.so.0", "sqlite3_changes")
fun sqlite3Changes(db: RawPtr): Int

// ---- the statement lifecycle -------------------------------------------------

// `sqlite3_prepare_v2` over the first statement of `sql`; the tail pointer is untyped and null - a
// module call prepares one statement, a script goes through `sqlite3Exec`. The v2 form re-prepares
// itself across schema changes, which is what a long-lived program wants.
@SmGen("native", "libsqlite3.so.0", "sqlite3_prepare_v2")
fun sqlite3Prepare(db: RawPtr, sql: Str, nByte: Int, stmt: *PreparedStmt, tail: RawPtr): Int

// `sqlite3_step`: SQLITE_ROW while rows come, SQLITE_DONE when the statement is finished.
@SmGen("native", "libsqlite3.so.0", "sqlite3_step")
fun sqlite3Step(stmt: RawPtr): Int

// `sqlite3_reset` / `sqlite3_clear_bindings`: run the same statement again with new binds.
@SmGen("native", "libsqlite3.so.0", "sqlite3_reset")
fun sqlite3Reset(stmt: RawPtr): Int

@SmGen("native", "libsqlite3.so.0", "sqlite3_clear_bindings")
fun sqlite3ClearBindings(stmt: RawPtr): Int

// `sqlite3_finalize`: every prepared statement reaches this exactly once.
@SmGen("native", "libsqlite3.so.0", "sqlite3_finalize")
fun sqlite3Finalize(stmt: RawPtr): Int

@SmGen("native", "libsqlite3.so.0", "sqlite3_bind_parameter_count")
fun sqlite3BindCount(stmt: RawPtr): Int

// ---- the binds ----------------------------------------------------------------

// `sqlite3_bind_*`. Indexes are 1-based, as in C. Text binds with SQLITE_TRANSIENT
// (`rawPtr(Int64(-1))`, in `sqlite.kt`): the statement owns its copy, so the caller's `Str` may die first.
@SmGen("native", "libsqlite3.so.0", "sqlite3_bind_null")
fun sqlite3BindNull(stmt: RawPtr, index: Int): Int

@SmGen("native", "libsqlite3.so.0", "sqlite3_bind_int64")
fun sqlite3BindInt(stmt: RawPtr, index: Int, value: Int64): Int

@SmGen("native", "libsqlite3.so.0", "sqlite3_bind_double")
fun sqlite3BindDouble(stmt: RawPtr, index: Int, value: Float64): Int

@SmGen("native", "libsqlite3.so.0", "sqlite3_bind_text")
fun sqlite3BindText(stmt: RawPtr, index: Int, value: Str, n: Int, destructor: RawPtr): Int

// ---- the columns ---------------------------------------------------------------

// `sqlite3_column_count` / `sqlite3_column_name`: the shape of the current result set.
@SmGen("native", "libsqlite3.so.0", "sqlite3_column_count")
fun sqlite3ColumnCount(stmt: RawPtr): Int

@SmGen("native", "libsqlite3.so.0", "sqlite3_column_name")
fun sqlite3ColumnName(stmt: RawPtr, index: Int): Str

// `sqlite3_column_type` for the current row: INTEGER, FLOAT, TEXT, BLOB (read unexpected bytes as
// text) or NULL.
@SmGen("native", "libsqlite3.so.0", "sqlite3_column_type")
fun sqlite3ColumnType(stmt: RawPtr, index: Int): Int

// `sqlite3_column_int64` / `_double` / `_text` - each reads in its own type, converting as SQLite
// does; a null column reads 0 / 0.0 / "".
@SmGen("native", "libsqlite3.so.0", "sqlite3_column_int64")
fun sqlite3ColumnInt(stmt: RawPtr, index: Int): Int64

@SmGen("native", "libsqlite3.so.0", "sqlite3_column_double")
fun sqlite3ColumnDouble(stmt: RawPtr, index: Int): Float64

@SmGen("native", "libsqlite3.so.0", "sqlite3_column_text")
fun sqlite3ColumnText(stmt: RawPtr, index: Int): Str

// ---- the library itself ----------------------------------------------------------

// `sqlite3_libversion`: which engine answered, worth printing once.
@SmGen("native", "libsqlite3.so.0", "sqlite3_libversion")
fun sqlite3LibVersion(): Str
