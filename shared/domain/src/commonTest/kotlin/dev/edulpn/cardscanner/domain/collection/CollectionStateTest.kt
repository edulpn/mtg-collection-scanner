package dev.edulpn.cardscanner.domain.collection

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
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CollectionStateTest {
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2)
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Mono-Red")
    private val looseSol = aCopy(1, printing = sol)
    private val deckBolt = aCopy(2, printing = bolt, containerId = deck.id, origin = binder.id)
    private val boltSlot = aSlot(1, deck.id, bolt.oracleId, copyId = deckBolt.id)
    private val missingSol = aSlot(2, deck.id, sol.oracleId)

    /** Unsorted, a folder and a deck; one loose copy; one deck copy filling its slot; one missing slot. */
    private val state = CollectionState.EMPTY.applyAll(
        listOf(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(looseSol),
            CopyAdded(deckBolt),
            SlotAdded(boltSlot.copy(copyId = null)),
            SlotFilled(boltSlot.id, deckBolt.id),
            SlotAdded(missingSol),
        ),
    )

    @Test
    fun theFixtureStateIsValid() {
        state.checkInvariants()
        assertEquals(listOf(looseSol), state.copiesIn(ContainerId.UNSORTED))
        assertEquals(boltSlot, state.slotFilledBy(deckBolt.id))
        assertEquals(deck, state.deck(deck.id))
    }

    @Test
    fun everyEventIsUndoneByItsInverse() {
        val events = listOf(
            CopyAdded(aCopy(3, printing = sol, containerId = binder.id)),
            CopyRemoved(looseSol),
            CopyMoved(looseSol.id, from = ContainerId.UNSORTED, to = binder.id, originBefore = null, originAfter = ContainerId.UNSORTED),
            CopyEdited(looseSol, looseSol.copy(condition = Condition.LP, notes = "corner wear")),
            SlotAdded(aSlot(3, deck.id, bolt.oracleId)),
            SlotRemoved(missingSol),
            SlotEdited(missingSol, missingSol.copy(zone = Zone.SIDEBOARD)),
            SlotCleared(boltSlot.id, deckBolt.id),
            ContainerCreated(aFolder(2)),
            ContainerEdited(binder, binder.copy(name = "Trade binder")),
        )
        events.forEach { event ->
            assertEquals(state, state.apply(event).apply(event.inverse()), "inverse of $event")
        }
        val filled = state.apply(SlotCleared(boltSlot.id, deckBolt.id))
        assertEquals(filled, filled.apply(SlotFilled(boltSlot.id, deckBolt.id)).apply(SlotFilled(boltSlot.id, deckBolt.id).inverse()))
        val empty = state.apply(ContainerCreated(aFolder(3)))
        assertEquals(empty, empty.apply(ContainerDeleted(aFolder(3))).apply(ContainerDeleted(aFolder(3)).inverse()))
    }

    @Test
    fun staleEventsAreRejected() {
        assertFailsWith<CollectionError.InvalidOperation> {
            state.apply(CopyMoved(looseSol.id, from = binder.id, to = ContainerId.UNSORTED, originBefore = null, originAfter = binder.id))
        }
        assertFailsWith<CollectionError.InvalidOperation> {
            state.apply(CopyEdited(looseSol.copy(notes = "not what it is"), looseSol.copy(notes = "x")))
        }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(CopyAdded(looseSol)) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(CopyRemoved(deckBolt)) } // still fills a slot
    }

    @Test
    fun editsCantMoveACopy() {
        assertFailsWith<CollectionError.InvalidOperation> {
            state.apply(CopyEdited(looseSol, looseSol.copy(containerId = binder.id)))
        }
    }

    @Test
    fun aCopyInADeckMustFillOneOfItsSlots() {
        val moveIn = CopyMoved(looseSol.id, from = ContainerId.UNSORTED, to = deck.id, originBefore = null, originAfter = ContainerId.UNSORTED)
        assertFailsWith<CollectionError.InvalidOperation> { state.applyAll(listOf(moveIn)) }
        state.applyAll(listOf(moveIn, SlotFilled(missingSol.id, looseSol.id))).checkInvariants()
    }

    @Test
    fun aCopyFillsAtMostOneSlotAndOnlyForItsOwnCard() {
        val secondBoltSlot = aSlot(4, deck.id, bolt.oracleId)
        val withSlot = state.apply(SlotAdded(secondBoltSlot))
        assertFailsWith<CollectionError.InvalidOperation> { withSlot.apply(SlotFilled(secondBoltSlot.id, deckBolt.id)) }
        val cleared = state.apply(SlotCleared(boltSlot.id, deckBolt.id))
        assertFailsWith<CollectionError.InvalidOperation> { cleared.apply(SlotFilled(missingSol.id, deckBolt.id)) }
    }

    @Test
    fun onlyEmptyContainersCanBeDeleted() {
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerDeleted(deck)) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerDeleted(Container.Unsorted)) }
        val child = aFolder(2, parentId = binder.id)
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerCreated(child)).apply(ContainerDeleted(binder)) }
    }

    @Test
    fun containerTreesStayValid() {
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerCreated(aFolder(2, parentId = deck.id))) }
        val child = aFolder(2, parentId = binder.id)
        val nested = state.apply(ContainerCreated(child))
        assertFailsWith<CollectionError.InvalidOperation> { nested.apply(ContainerEdited(binder, binder.copy(parentId = child.id))) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerCreated(aDeck(2, home = deck.id))) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerEdited(binder, aDeck(9).copy(id = binder.id))) }
        assertEquals(listOf<Container>(binder, deck), state.childrenOf(null))
    }

    @Test
    fun quantitiesAreCountedFromCopies() {
        val more = state.apply(CopyAdded(aCopy(5, printing = sol))).apply(CopyAdded(aCopy(6, printing = bolt)))
        assertEquals(mapOf(sol.oracleId to 2, bolt.oracleId to 1), more.quantitiesIn(ContainerId.UNSORTED))
    }
}
