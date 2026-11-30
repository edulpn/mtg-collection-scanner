package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CollectionViewsTest {
    private val sol = aPrinting(1, name = "Sol Ring")
    private val otherSol = aPrinting(2, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(3, name = "lightning Bolt")
    private val info = CardInfo(listOf(sol, otherSol, bolt).associateBy { it.id }, emptyMap())

    @Test
    fun copiesGroupByCardSortedByNameShowingTheMostCommonPrinting() {
        val copies = listOf(aCopy(1, printing = sol), aCopy(2, printing = otherSol), aCopy(3, printing = otherSol), aCopy(4, printing = bolt))

        val groups = CollectionViews.groupByCard(copies, info)

        assertEquals(listOf("lightning Bolt", "Sol Ring"), groups.map { it.name })
        assertEquals(otherSol, groups[1].printing)
        assertEquals(3, groups[1].count)
        assertEquals(listOf(CopyId("copy-1"), CopyId("copy-2"), CopyId("copy-3")), groups[1].copies.map { it.id })
    }

    @Test
    fun cardsTheCatalogDoesNotKnowSortLast() {
        val groups = CollectionViews.groupByCard(listOf(aCopy(9), aCopy(4, printing = bolt)), info)

        assertEquals(listOf("lightning Bolt", UNKNOWN_CARD), groups.map { it.name })
        assertNull(groups[1].printing)
    }

    @Test
    fun aCommanderDeckListsItsCommanderAndMainZonesWithMissingEntries() {
        val deck = aDeck(1, format = FormatId.COMMANDER)
        val commander = aCopy(1, printing = sol, containerId = deck.id, origin = ContainerId.UNSORTED)
        val state = CollectionState.EMPTY.applyAll(
            listOf(
                ContainerCreated(deck),
                SlotAdded(aSlot(1, deck.id, sol.oracleId, zone = Zone.COMMANDER)),
                CopyAdded(commander),
                SlotFilled(SlotId("slot-1"), commander.id),
                SlotAdded(aSlot(2, deck.id, bolt.oracleId, preferred = bolt.id)),
            ),
        )

        val zones = CollectionViews.deckZones(state, deck.id, info)

        assertEquals(listOf(Zone.COMMANDER, Zone.MAIN), zones.map { it.zone })
        assertEquals(listOf("Sol Ring"), zones[0].rows.map { it.name })
        assertEquals(commander, zones[0].rows.single().copy)
        assertEquals(0, zones[0].missing)
        assertEquals(1, zones[1].missing)
        assertEquals(bolt, zones[1].rows.single().printing)
    }

    @Test
    fun aZoneTheFormatDoesNotUseComesLastWhenItHoldsEntries() {
        val deck = aDeck(1, format = FormatId.PAUPER)
        val state = CollectionState.EMPTY.applyAll(
            listOf(ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId, zone = Zone.COMMANDER))),
        )

        val zones = CollectionViews.deckZones(state, deck.id, info)

        assertEquals(listOf(Zone.MAIN, Zone.COMMANDER), zones.map { it.zone })
        assertEquals(emptyList(), zones[0].rows)
    }
}
