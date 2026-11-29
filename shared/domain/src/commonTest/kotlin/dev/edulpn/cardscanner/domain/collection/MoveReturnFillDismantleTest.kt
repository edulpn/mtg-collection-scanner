package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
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

class MoveReturnFillDismantleTest {
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val move = MoveCopies(ledger, ids)
    private val returnToOrigin = ReturnToOrigin(ledger, ids)
    private val dismantle = DismantleDeck(ledger, ids)
    private val fillMissing = FillMissingSlots(ledger, ids)

    private val solA = aPrinting(1, name = "Sol Ring", oracle = 1)
    private val solB = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.FOIL))
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2)
    private val binder = aFolder(1, name = "Binder")
    private val deckA = aDeck(1, name = "Deck A")
    private val deckB = aDeck(2, name = "Deck B")

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { listOf(ContainerCreated(binder), ContainerCreated(deckA), ContainerCreated(deckB)) + events }
    }

    private suspend fun state() = ledger.current()

    @Test
    fun movingIntoAFolderRecordsWhereTheCardCameFrom() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)))
        move(listOf(CopyId("copy-1")), binder.id)
        val copy = state().copies.getValue(CopyId("copy-1"))
        assertEquals(binder.id, copy.containerId)
        assertEquals(ContainerId.UNSORTED, copy.originContainerId)
    }

    @Test
    fun movingIntoADeckFillsAMatchingMissingSlotOrAddsOneInTheChosenZone() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)), CopyAdded(aCopy(2, printing = bolt)), SlotAdded(aSlot(1, deckA.id, solA.oracleId)))
        move(listOf(CopyId("copy-1"), CopyId("copy-2")), deckA.id, zone = Zone.SIDEBOARD)
        val slots = state().slotsOf(deckA.id)
        assertEquals(CopyId("copy-1"), slots.single { it.id == SlotId("slot-1") }.copyId)
        val boltSlot = slots.single { it.oracleId == bolt.oracleId }
        assertEquals(Zone.SIDEBOARD, boltSlot.zone)
        assertEquals(CopyId("copy-2"), boltSlot.copyId)
    }

    @Test
    fun movingBetweenDecksLeavesTheSourceSlotMissing() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = deckA.id, origin = binder.id)),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            SlotAdded(aSlot(2, deckB.id, solA.oracleId)),
        )
        move(listOf(CopyId("copy-1")), deckB.id)
        val s = state()
        assertTrue(s.slots.getValue(SlotId("slot-1")).isMissing)
        assertEquals(CopyId("copy-1"), s.slots.getValue(SlotId("slot-2")).copyId)
        assertEquals(deckA.id, s.copies.getValue(CopyId("copy-1")).originContainerId)
    }

    @Test
    fun movingACardWhereItAlreadyIsDoesNothing() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)))
        assertNull(move(listOf(CopyId("copy-1")), ContainerId.UNSORTED))
    }

    @Test
    fun returnSendsCardsToTheirOriginOrUnsortedWhenThatIsGone() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = binder.id, origin = ContainerId.UNSORTED)),
            CopyAdded(aCopy(2, printing = bolt, containerId = binder.id, origin = ContainerId("deleted-folder"))),
            CopyAdded(aCopy(3, printing = bolt)),
        )
        returnToOrigin(listOf(CopyId("copy-1"), CopyId("copy-2"), CopyId("copy-3")))
        val s = state()
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-2")).containerId)
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-3")).containerId)
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).originContainerId)
    }

    @Test
    fun aCardWithNowhereToGoStaysPut() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)))
        assertNull(returnToOrigin(listOf(CopyId("copy-1"))))
    }

    @Test
    fun dismantlingSendsCardsBackAndKeepsTheListAsMissing() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = deckA.id, origin = binder.id)),
            CopyAdded(aCopy(2, printing = bolt, containerId = deckA.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            SlotAdded(aSlot(2, deckA.id, bolt.oracleId)),
            SlotFilled(SlotId("slot-2"), CopyId("copy-2")),
        )
        dismantle(deckA.id)
        val s = state()
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-2")).containerId)
        assertEquals(listOf(true, true), s.slotsOf(deckA.id).map { it.isMissing })
    }

    @Test
    fun dismantlingCanSendEverythingToOneFolderButNotIntoADeck() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = deckA.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
        )
        assertFailsWith<CollectionError.InvalidOperation> { dismantle(deckA.id, destination = deckB.id) }
        dismantle(deckA.id, destination = binder.id)
        assertEquals(binder.id, state().copies.getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun candidatesPreferUnsortedThenThePreferredPrintingThenNewest() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solB, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = solA)),
            CopyAdded(aCopy(3, printing = solB)),
            CopyAdded(aCopy(4, printing = solA)),
        )
        val found = CopyFinder.candidates(state(), solA.oracleId, preferredPrintingId = solB.id, deckId = deckA.id)
        assertEquals(listOf("copy-3", "copy-4", "copy-2", "copy-1"), found.available.map { it.id.value })
        assertEquals(emptyList(), found.inOtherDecks)
    }

    @Test
    fun suggestionsOfferEachFreeCopyOnceAndListOtherDecksSeparately() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA)),
            CopyAdded(aCopy(2, printing = solA, containerId = deckB.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(9, deckB.id, solA.oracleId)),
            SlotFilled(SlotId("slot-9"), CopyId("copy-2")),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotAdded(aSlot(2, deckA.id, solA.oracleId)),
        )
        val suggestions = fillMissing.suggest(deckA.id)
        assertEquals(listOf(SlotId("slot-1"), SlotId("slot-2")), suggestions.map { it.slot.id })
        assertEquals(CopyId("copy-1"), suggestions[0].best?.id)
        assertNull(suggestions[1].best)
        assertEquals(listOf(CopyId("copy-2")), suggestions[1].inOtherDecks.map { it.id })
    }

    @Test
    fun fillingTakesChosenCopiesAndLeavesTheirOldDeckSlotMissing() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA)),
            CopyAdded(aCopy(2, printing = solA, containerId = deckB.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(9, deckB.id, solA.oracleId)),
            SlotFilled(SlotId("slot-9"), CopyId("copy-2")),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotAdded(aSlot(2, deckA.id, solA.oracleId)),
        )
        fillMissing.fill(deckA.id, mapOf(SlotId("slot-1") to CopyId("copy-1"), SlotId("slot-2") to CopyId("copy-2")))
        val s = state()
        assertEquals(CopyId("copy-1"), s.slots.getValue(SlotId("slot-1")).copyId)
        assertEquals(CopyId("copy-2"), s.slots.getValue(SlotId("slot-2")).copyId)
        assertTrue(s.slots.getValue(SlotId("slot-9")).isMissing)
    }
}
