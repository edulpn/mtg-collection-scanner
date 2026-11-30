package dev.edulpn.cardscanner.data.backup

/** CRC-32 as zip files use it (polynomial 0xEDB88320). Okio keeps its own implementation internal. */
internal class Crc32 {
    private var crc = -1

    fun update(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size) {
        for (index in offset until offset + count) {
            crc = TABLE[(crc xor bytes[index].toInt()) and 0xFF] xor (crc ushr 8)
        }
    }

    /** The checksum of everything passed to [update] so far, as an unsigned 32-bit value. */
    val value: Long get() = crc.inv().toLong() and 0xFFFFFFFFL

    private companion object {
        val TABLE = IntArray(256) { n ->
            var c = n
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
            c
        }
    }
}
