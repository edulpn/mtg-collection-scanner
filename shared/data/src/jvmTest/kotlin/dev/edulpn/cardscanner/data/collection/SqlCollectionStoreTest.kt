package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerDeleted
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyRemoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotCleared
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SqlCollectionStoreTest {
    private val database = inMemoryCollectionDatabase()
    private val store = SqlCollectionStore(database, Dispatchers.Unconfined)
    private val clock = FakeClock()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))

    private fun reopened() = SqlCollectionStore(database, Dispatchers.Unconfined)

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2)
    private val binder = aFolder(1, name = "Binder")
    private val spare = aFolder(2, name = "Spare")
    private val deck = aDeck(1, name = "Burn", format = FormatId.MODERN, home = binder.id)
    private val looseSol = aCopy(1, printing = sol).copy(pricePaid = Money(250, Currency.USD), acquiredOn = "2026-11-01", notes = "hi", flags = setOf(CopyFlag.SIGNED, CopyFlag.PROXY))
    private val deckBolt = aCopy(2, printing = bolt, containerId = deck.id, origin = binder.id)

    @Test
    fun aNewDatabaseHoldsOnlyUnsorted() = runTest {
        assertEquals(CollectionState.EMPTY, store.load())
    }

    @Test
    fun everyKindOfEventLandsInTheTables() = runTest {
        ledger.commit("Set up") {
            listOf(
                ContainerCreated(binder),
                ContainerCreated(spare),
                ContainerCreated(deck),
                CopyAdded(looseSol),
                CopyAdded(deckBolt),
                SlotAdded(aSlot(1, deck.id, bolt.oracleId)),
                SlotFilled(aSlot(1, deck.id, bolt.oracleId).id, deckBolt.id),
                SlotAdded(aSlot(2, deck.id, sol.oracleId)),
            )
        }
        assertEquals(ledger.current(), reopened().load())

        val moved = looseSol.copy(containerId = binder.id, originContainerId = ContainerId.UNSORTED)
        ledger.commit("Change things") {
            listOf(
                CopyMoved(looseSol.id, ContainerId.UNSORTED, binder.id, originBefore = null, originAfter = ContainerId.UNSORTED),
                CopyEdited(moved, moved.copy(condition = Condition.LP, notes = "")),
                SlotEdited(aSlot(2, deck.id, sol.oracleId), aSlot(2, deck.id, sol.oracleId, zone = Zone.SIDEBOARD, preferred = sol.id)),
                ContainerEdited(binder, binder.copy(name = "Trade binder")),
            )
        }
        assertEquals(ledger.current(), reopened().load())

        ledger.commit("Clean up") { current ->
            listOf(
                SlotCleared(aSlot(1, deck.id, bolt.oracleId).id, deckBolt.id),
                CopyMoved(deckBolt.id, deck.id, ContainerId.UNSORTED, originBefore = binder.id, originAfter = deck.id),
                SlotRemoved(current.slots.getValue(aSlot(1, deck.id, bolt.oracleId).id).copy(copyId = null)),
                SlotRemoved(current.slots.getValue(aSlot(2, deck.id, sol.oracleId).id)),
                CopyRemoved(current.copies.getValue(looseSol.id)),
                ContainerDeleted(spare),
            )
        }
        assertEquals(ledger.current(), reopened().load())
    }

    @Test
    fun historyIsNewestFirstAndRemembersUndo() = runTest {
        val create = ledger.commit("Create binder") { listOf(ContainerCreated(binder)) }!!
        val add = ledger.commit("Add Sol Ring") { listOf(CopyAdded(looseSol)) }!!
        val undo = ledger.undo(add.id)

        val history = reopened().history(limit = 10)

        assertEquals(listOf(undo.id, add.id, create.id), history.map { it.id })
        assertEquals(add.id, history[0].undoesBatchId)
        assertEquals(undo.id, history[1].undoneByBatchId)
        assertEquals(listOf(1, 1, 1), history.map { it.eventCount })
        assertEquals(listOf(undo.id), reopened().history(limit = 1).map { it.id })
    }

    @Test
    fun aBatchComesBackWithItsEventsInOrder() = runTest {
        val batch = ledger.commit("Set up") { listOf(ContainerCreated(binder), CopyAdded(looseSol.copy(containerId = binder.id))) }!!
        assertEquals(batch, reopened().batch(batch.id))
        assertNull(reopened().batch(BatchId("missing")))
    }

    @Test
    fun aFailingBatchLeavesNothingBehind() = runTest {
        val broken = Batch(BatchId("broken"), "Broken", clock.now, listOf(CopyAdded(looseSol), CopyAdded(looseSol)))
        assertFails { store.commit(broken) }
        assertEquals(CollectionState.EMPTY, reopened().load())
        assertEquals(emptyList(), reopened().history(limit = 10))
    }

    @Test
    fun aFailedReplacementRollsBackBothTheOriginalCopyAndItsUndoMarker() = runTest {
        val original = ledger.commit("Add Sol Ring") { listOf(CopyAdded(looseSol)) }!!
        val undo = Batch(BatchId("undo"), "Undo: Add Sol Ring", clock.now, listOf(CopyRemoved(looseSol)), undoesBatchId = original.id)
        val wrongId = Batch(original.id, "Add Lightning Bolt", clock.now, listOf(CopyAdded(looseSol.copy(printingId = bolt.id, oracleId = bolt.oracleId))))
        val history = store.history(limit = 10)

        assertFails { store.commitAtomically(listOf(undo, wrongId)) }

        assertEquals(mapOf(looseSol.id to looseSol), reopened().load().copies)
        assertEquals(history, reopened().history(limit = 10))
    }

    @Test
    fun aChangeFromANewerVersionIsListedButCannotBeUndone() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(looseSol)) }
        val queries = database.collectionQueries
        queries.insertBatch("batch-from-the-future", "Teleport a card", "2027-01-01T00:00:00Z", null)
        queries.insertEvent("batch-from-the-future", 0, """{"type":"copy_teleported","copyId":"copy-1"}""")
        queries.insertBatch("batch-with-a-new-finish", "Add a card", "2027-01-02T00:00:00Z", null)
        queries.insertEvent("batch-with-a-new-finish", 0, encodeEvent(CopyAdded(looseSol)).replace("NONFOIL", "HOLOGRAPHIC"))

        assertEquals(listOf("Add a card", "Teleport a card", "Add"), store.history(10).map { it.label })
        val error = assertFailsWith<CollectionError.InvalidOperation> { ledger.undo(BatchId("batch-from-the-future")) }
        assertEquals(
            "This change was recorded by a newer version of the app, so this version can't undo it. Update the app to undo it.",
            error.message,
        )
        assertFailsWith<CollectionError.InvalidOperation> { store.batch(BatchId("batch-with-a-new-finish")) }
        assertEquals(1, ledger.current().copies.size)
    }
}
