package fixtures

import unsafe

// A callee no table places (impl_specs/for-walk.md, "The callees no table places"; `--for-walk`
// in `compiler-args`). The walk's proof asks of every call in a loop what the callee writes.
// Four declarations are named `shr`; three are pure bodies, and the fourth - `UInt64.shr`, a
// native with no body - had no mark, which blocked the whole name. So a loop that shifts a
// `UInt32` right was refused as `call: unplaced shr`, and its machine stayed in the file.
// This is `gzCrc32`'s shape (`modules/gzip/api.kt`), reduced to that call.
//
// Every expectation is by hand (`main`).

fun crc8(bytes: List<Int>): UInt32 {
    var crc: UInt32 = UInt32(-1)
    for (byte in bytes) {
        crc = crc.xorWith(UInt32(byte)).xorWith(crc.shr(8))
    }
    return crc.xorWith(UInt32(-1))
}

// `UInt32.shr` masks its result with 0x00FFFFFF. One byte: 0xFFFFFFFF ^ 1 ^ 0x00FFFFFF is
// 0xFF000001, and ^ 0xFFFFFFFF is 0x00FFFFFE: 16777214. Two bytes: 0xFF000001 ^ 2 ^
// 0x00FF0000 is 0xFFFF0003, and ^ 0xFFFFFFFF is 0x0000FFFC: 65532. No byte: 0.
fun main(): Unit {
    val a: UInt32 = crc8(listOf(1))
    val b: UInt32 = crc8(listOf(1, 2))
    val c: UInt32 = crc8(listOf<Int>())
    println("crc8 [1] = " + a.toString())
    println("crc8 [1, 2] = " + b.toString())
    println("crc8 [] = " + c.toString())
}
