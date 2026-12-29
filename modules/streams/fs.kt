// The `streams` module: `FileStream`, reading one file a line at a time. Its layout only C++ can
// express, so `@SmGen("cpp")` keeps the hand-written `filestream.hpp` struct (specs/attributes.md);
// bodies are the `filestream` section of the module's `_res.md`; file/directory operations: `io`.

package streams

// An open file read one line at a time; the handle is a raw pointer.
@SmGen("cpp")
data class FileStream()

// `openFileStream` creates the handle (null when the file cannot be opened), `close` releases it.
// Read with ONE of the three reads below: the other two share a readahead buffer, so mixing them
// with `readLine` skips bytes.
@SmGen("res", "filestream", "simse_fileStream_open")
fun openFileStream(path: Str): *FileStream

// The next line without its line ending, or an empty `Opt` at end of file. Allocates a fresh
// `Str` per call; a hot loop wants `readLineInto`.
@SmGen("res", "filestream", "simse_fileStream_readLine")
fun readLine(this: *FileStream): Opt<Str>

// The next line into `buffer` (reused across calls), `false` at end of file.
@SmGen("res", "filestream", "simse_fileStream_readLineInto")
fun readLineInto(this: *FileStream, buffer: *Str): Bool

// The next line as a `StrView` into the stream's readahead buffer, or an empty `Opt` at end of
// file. Valid only until the next read on this stream; copy with `toString()`.
@SmGen("res", "filestream", "simse_fileStream_readLineView")
fun readLineView(this: *FileStream): Opt<StrView>

@SmGen("res", "filestream", "simse_fileStream_close")
fun close(this: *FileStream): Unit

// The file's size in bytes (0 when unknown), for throughput reporting.
@SmGen("res", "filestream", "simse_fileStream_bytes")
fun fileSize(this: *FileStream): Int64
