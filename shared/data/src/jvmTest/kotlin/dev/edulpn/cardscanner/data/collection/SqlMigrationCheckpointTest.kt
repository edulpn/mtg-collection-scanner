package dev.edulpn.cardscanner.data.collection

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SqlMigrationCheckpointTest {
    @Test
    fun remembersTheLastAppliedMigration() = runTest {
        val database = inMemoryCollectionDatabase()
        val checkpoint = SqlMigrationCheckpoint(database, Dispatchers.Unconfined)
        assertNull(checkpoint.lastAppliedId())
        checkpoint.setLastAppliedId("m1")
        checkpoint.setLastAppliedId("m2")
        assertEquals("m2", SqlMigrationCheckpoint(database, Dispatchers.Unconfined).lastAppliedId())
    }
}
