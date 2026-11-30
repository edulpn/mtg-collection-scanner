@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.QueryResult
import dev.edulpn.cardscanner.data.catalog.newTempDirectory
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Every schema change to `collection.db` must open the databases older builds left behind, with the data intact. */
class CollectionSchemaMigrationTest {
    private val path = newTempDirectory() / "collection.db"

    @Test
    fun aSchemaOneDatabaseOpensWithItsDataAndGainsLocalizedPrintings() = runTest {
        writeSchemaOneDatabase(path)

        val driver = JdbcCollectionDriverFactory().open(path)
        try {
            val database = CollectionDatabase(driver)
            val state = SqlCollectionStore(database, Dispatchers.Unconfined).load()
            state.checkInvariants()
            assertEquals("Binder", state.containers.getValue(ContainerId("folder-1")).name)
            val copy = state.copies.getValue(CopyId("copy-1"))
            assertEquals(aPrinting(1).id, copy.printingId)
            assertEquals(Language("de"), copy.language)
            assertEquals("migration-7", SqlMigrationCheckpoint(database, Dispatchers.Unconfined).lastAppliedId())
            // The deck, its slot and the card filling it.
            val slot = state.slots.getValue(SlotId("slot-1"))
            assertEquals(ContainerId("deck-1"), slot.deckId)
            assertEquals(CopyId("copy-2"), slot.copyId)
            assertEquals(ContainerId("deck-1"), state.copies.getValue(CopyId("copy-2")).containerId)
            // The change log, events and all.
            val store = SqlCollectionStore(database, Dispatchers.Unconfined)
            assertEquals(listOf("Add binder", "Fill deck"), store.history(10).map { it.label }.reversed())
            assertEquals(listOf(2, 4), store.history(10).map { it.eventCount }.reversed())
            val fill = store.batch(BatchId("old-batch-2"))!!
            assertEquals(4, fill.events.size)
            assertEquals(CollectionEvent.SlotFilled(SlotId("slot-1"), CopyId("copy-2")), fill.events.last())

            val localized = SqlLocalizedPrintingStore(database, Dispatchers.Unconfined)
            assertEquals(emptyList(), localized.all())
            val unavailable = LocalizedPrinting(copy.printingId, Language("de"), details = null, checkedAt = Instant.parse("2026-12-01T00:00:00Z"))
            localized.put(unavailable)
            assertEquals(listOf(unavailable), localized.all())

            val version = driver.executeQuery(null, "PRAGMA user_version", { cursor -> QueryResult.Value(cursor.next().value.let { cursor.getLong(0) }) }, 0).value
            assertEquals(CollectionDatabase.Schema.version, version)
        } finally {
            driver.close()
        }
    }

    @Test
    fun openingItASecondTimeChangesNothing() = runTest {
        writeSchemaOneDatabase(path)
        JdbcCollectionDriverFactory().open(path).close()

        val driver = JdbcCollectionDriverFactory().open(path)
        try {
            val state = SqlCollectionStore(CollectionDatabase(driver), Dispatchers.Unconfined).load()
            assertEquals(setOf(CopyId("copy-1"), CopyId("copy-2")), state.copies.keys)
        } finally {
            driver.close()
        }
    }
}
