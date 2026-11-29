package dev.edulpn.cardscanner.data.collection

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UuidIdGeneratorTest {
    @Test
    fun producesDistinctUuids() {
        val generator = UuidIdGenerator()
        val ids = List(1000) { generator.next() }
        assertEquals(1000, ids.toSet().size)
        assertTrue(ids.all { Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(it) })
    }
}
