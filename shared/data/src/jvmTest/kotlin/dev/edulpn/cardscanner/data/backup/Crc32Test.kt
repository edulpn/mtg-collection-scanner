package dev.edulpn.cardscanner.data.backup

import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class Crc32Test {
    @Test
    fun matchesTheStandardCheckValue() {
        val crc = Crc32().apply { update("123456789".encodeToByteArray()) }

        assertEquals(0xCBF43926L, crc.value)
    }

    @Test
    fun feedingInPiecesGivesTheSameValueAsTheJdk() {
        val bytes = Random(7).nextBytes(100_000)
        val expected = CRC32().apply { update(bytes) }.value

        val crc = Crc32()
        crc.update(bytes, 0, 1)
        crc.update(bytes, 1, 65_535)
        crc.update(bytes, 65_536, bytes.size - 65_536)

        assertEquals(expected, crc.value)
        assertEquals(0L, Crc32().value)
    }
}
