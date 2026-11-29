package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddEditRemoveTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val addCopies = AddCopies(ledger, clock, ids)
    private val editCopy = EditCopy(ledger)
    private val removeCopies = RemoveCopies(ledger, ids)

    private val solNonfoil = aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL))
    private val solFoil = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2)
    private val home = aFolder(1, name = "Binder")
    private val deck = aDeck(1, home = home.id)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    @Test
    fun addsCopiesToUnsortedWithNoOrigin() = runTest {
        val batch = addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solNonfoil, Finish.NONFOIL, count = 2)))!!

        assertEquals("Add 2 cards", batch.label)
        val copies = ledger.current().copiesIn(ContainerId.UNSORTED)
        assertEquals(listOf(CopyId("id-1"), CopyId("id-2")), copies.map { it.id })
        assertTrue(copies.all { it.originContainerId == null && it.oracleId == solNonfoil.oracleId && it.createdAt == clock.now })
    }

    @Test
    fun aFinishThePrintingDoesntHaveIsRejected() = runTest {
        assertFailsWith<CollectionError.InvalidFinish> {
            addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solNonfoil, Finish.FOIL)))
        }
        assertEquals(0, store.commits)
    }

    @Test
    fun copiesCreatedInADeckFillMissingSlotsThenGetNewOnes() = runTest {
        seed(ContainerCreated(home), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, solNonfoil.oracleId, preferred = solFoil.id)))

        addCopies(deck.id, listOf(AddCopies.Request(solNonfoil, Finish.NONFOIL, count = 2)))

        val state = ledger.current()
        val slots = state.slotsOf(deck.id)
        assertEquals(2, slots.size)
        assertEquals(setOf(CopyId("id-1"), CopyId("id-2")), slots.mapNotNull { it.copyId }.toSet())
        assertEquals(CopyId("id-1"), state.slots.getValue(SlotId("slot-1")).copyId)
        assertTrue(state.copiesIn(deck.id).all { it.originContainerId == home.id })
    }

    @Test
    fun aCopyFillsTheSlotThatPrefersItsPrinting() = runTest {
        seed(
            ContainerCreated(home),
            ContainerCreated(deck),
            SlotAdded(aSlot(1, deck.id, solNonfoil.oracleId)),
            SlotAdded(aSlot(2, deck.id, solNonfoil.oracleId, preferred = solFoil.id)),
        )

        addCopies(deck.id, listOf(AddCopies.Request(solFoil, Finish.FOIL)))

        assertEquals(CopyId("id-1"), ledger.current().slots.getValue(SlotId("slot-2")).copyId)
    }

    @Test
    fun newSlotsGoInTheRequestedZone() = runTest {
        seed(ContainerCreated(home), ContainerCreated(deck))

        addCopies(deck.id, listOf(AddCopies.Request(bolt, Finish.NONFOIL, zone = Zone.SIDEBOARD)))

        assertEquals(listOf(Zone.SIDEBOARD), ledger.current().slotsOf(deck.id).map { it.zone })
    }

    @Test
    fun editsChangeDetailsAndCanSwitchToAnotherPrintingOfTheSameCard() = runTest {
        addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solNonfoil, Finish.NONFOIL)))
        val id = CopyId("id-1")

        editCopy(id, solNonfoil) { it.copy(condition = Condition.LP, notes = "corner wear") }
        editCopy(id, solFoil) { it.copy(printingId = solFoil.id, finish = Finish.FOIL) }

        val copy = ledger.current().copies.getValue(id)
        assertEquals(Condition.LP, copy.condition)
        assertEquals(solFoil.id, copy.printingId)
        assertEquals(Finish.FOIL, copy.finish)
    }

    @Test
    fun editsAreCheckedAgainstThePrinting() = runTest {
        addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solFoil, Finish.FOIL)))
        val id = CopyId("id-1")

        assertFailsWith<CollectionError.InvalidFinish> { editCopy(id, solNonfoil) { it.copy(printingId = solNonfoil.id) } }
        assertFailsWith<CollectionError.InvalidOperation> { editCopy(id, bolt) { it.copy(printingId = bolt.id, oracleId = bolt.oracleId, finish = Finish.NONFOIL) } }
        assertFailsWith<CollectionError.InvalidOperation> { editCopy(id, solFoil) { it.copy(containerId = deck.id) } }
        assertNull(editCopy(id, solFoil) { it })
    }

    @Test
    fun removingACardInADeckLeavesItsSlotMissing() = runTest {
        seed(ContainerCreated(home), ContainerCreated(deck))
        addCopies(deck.id, listOf(AddCopies.Request(bolt, Finish.NONFOIL)))

        removeCopies(listOf(CopyId("id-1")))

        val state = ledger.current()
        assertTrue(state.copies.isEmpty())
        assertEquals(listOf(true), state.slotsOf(deck.id).map { it.isMissing })
    }

    @Test
    fun removingAnUnknownCardFails() = runTest {
        assertFailsWith<CollectionError.NotFound> { removeCopies(listOf(CopyId("ghost"))) }
    }
}
