package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.testing.FakeCatalogStore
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
import kotlin.test.assertTrue

class ContainersSlotsCheckTest {
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val containers = ManageContainers(ledger, FakeClock(), ids)
    private val slots = ManageSlots(ledger, ids)

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, legalities = mapOf("modern" to Legality.BANNED))
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2, legalities = mapOf("modern" to Legality.LEGAL))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Burn", home = binder.id)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { listOf(ContainerCreated(binder), ContainerCreated(deck)) + events }
    }

    private suspend fun state() = ledger.current()

    @Test
    fun createsFoldersAndDecksWithNewIds() = runTest {
        val folder = containers.createFolder("  Trade binder ", parentId = null)
        val nested = containers.createDeck("Pauper Elves", FormatId.PAUPER, parentId = folder, homeContainerId = folder)
        val s = state()
        assertEquals("Trade binder", s.containers.getValue(folder).name)
        val created = s.deck(nested)!!
        assertEquals(FormatId.PAUPER, created.format)
        assertEquals(folder, created.parentId)
        assertEquals(folder, created.homeContainerId)
    }

    @Test
    fun namesAreRequiredAndUnsortedIsFixed() = runTest {
        assertFailsWith<CollectionError.InvalidOperation> { containers.createFolder(" ") }
        assertFailsWith<CollectionError.InvalidOperation> { containers.rename(ContainerId.UNSORTED, "Inbox") }
        assertFailsWith<CollectionError.InvalidOperation> { containers.delete(ContainerId.UNSORTED) }
    }

    @Test
    fun foldersCanMoveButNotIntoThemselves() = runTest {
        seed()
        val inner = containers.createFolder("Inner", parentId = binder.id)
        assertFailsWith<CollectionError.InvalidOperation> { containers.moveInto(binder.id, inner) }
        containers.moveInto(inner, null)
        assertEquals(null, state().containers.getValue(inner).parentId)
    }

    @Test
    fun deckSettingsChange() = runTest {
        seed()
        containers.updateDeck(deck.id, FormatId.MODERN, ContainerId.UNSORTED)
        val updated = state().deck(deck.id)!!
        assertEquals(FormatId.MODERN, updated.format)
        assertEquals(ContainerId.UNSORTED, updated.homeContainerId)
        assertFailsWith<CollectionError.InvalidOperation> { containers.updateDeck(deck.id, FormatId.MODERN, deck.id) }
    }

    @Test
    fun deletingAFolderMovesEverythingUpAndRepointsDeckHomes() = runTest {
        seed(CopyAdded(aCopy(1, printing = sol, containerId = binder.id, origin = ContainerId("somewhere"))))
        val inner = containers.createFolder("Inner", parentId = binder.id)

        containers.delete(binder.id)

        val s = state()
        assertTrue(binder.id !in s.containers)
        val copy = s.copies.getValue(CopyId("copy-1"))
        assertEquals(ContainerId.UNSORTED, copy.containerId)
        assertEquals(ContainerId("somewhere"), copy.originContainerId)
        assertEquals(null, s.containers.getValue(inner).parentId)
        assertEquals(ContainerId.UNSORTED, s.deck(deck.id)!!.homeContainerId)
    }

    @Test
    fun deletingADeckReturnsItsCardsAndOneUndoBringsItAllBack() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = bolt, containerId = deck.id, origin = binder.id)),
            SlotAdded(aSlot(1, deck.id, bolt.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            SlotAdded(aSlot(2, deck.id, sol.oracleId)),
        )
        val before = state()

        val batch = containers.delete(deck.id)!!

        val s = state()
        assertTrue(deck.id !in s.containers)
        assertTrue(s.slots.isEmpty())
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).containerId)
        ledger.undo(batch.id)
        assertEquals(before, state())
    }

    @Test
    fun deckListsCanWantCardsTheUserDoesntOwn() = runTest {
        seed()
        slots.addMissing(deck.id, sol.oracleId, preferredPrintingId = sol.id, zone = Zone.SIDEBOARD, count = 2)
        val added = state().slotsOf(deck.id)
        assertEquals(2, added.size)
        assertTrue(added.all { it.isMissing && it.zone == Zone.SIDEBOARD && it.preferredPrintingId == sol.id })
    }

    @Test
    fun removingAFilledEntryReturnsItsCard() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = bolt, containerId = deck.id, origin = binder.id)),
            SlotAdded(aSlot(1, deck.id, bolt.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
        )
        slots.remove(listOf(SlotId("slot-1")))
        val s = state()
        assertTrue(s.slots.isEmpty())
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun entriesCanChangeZoneAndPreferredPrinting() = runTest {
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        slots.setZone(SlotId("slot-1"), Zone.MAYBEBOARD)
        slots.setPreferredPrinting(SlotId("slot-1"), sol.id)
        val slot = state().slots.getValue(SlotId("slot-1"))
        assertEquals(Zone.MAYBEBOARD, slot.zone)
        assertEquals(sol.id, slot.preferredPrintingId)
    }

    @Test
    fun checkDeckReadsLegalityForTheDecksFormat() = runTest {
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)), SlotAdded(aSlot(2, deck.id, bolt.oracleId)))
        containers.updateDeck(deck.id, FormatId.MODERN, binder.id)
        val catalog = FakeCatalogStore(
            printings = listOf(sol, bolt),
            names = listOf(CardName(sol.oracleId, sol.name), CardName(bolt.oracleId, bolt.name)),
        )

        val warnings = CheckDeck(ledger, catalog)(deck.id)

        assertEquals(listOf(DeckWarning.DeckSize(2, 60..Int.MAX_VALUE), DeckWarning.NotLegal("Sol Ring", Legality.BANNED)), warnings)
    }
}
