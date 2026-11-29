package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals

class CollectionDtosTest {
    private val copy = aCopy(1).copy(pricePaid = Money(250, Currency.EUR), acquiredOn = "2026-11-01", notes = "gift", flags = setOf(CopyFlag.SIGNED, CopyFlag.PROXY))
    private val deck = aDeck(1, format = FormatId.COMMANDER, home = ContainerId("folder-1"), parentId = ContainerId("folder-1"))
    private val slot = aSlot(1, deck.id, aPrinting(1).oracleId, zone = Zone.COMMANDER, preferred = aPrinting(1).id, copyId = copy.id)

    @Test
    fun everyEventSurvivesTheLog() {
        val events = listOf(
            CollectionEvent.CopyAdded(copy),
            CollectionEvent.CopyRemoved(copy),
            CollectionEvent.CopyMoved(copy.id, ContainerId.UNSORTED, deck.id, originBefore = null, originAfter = ContainerId.UNSORTED),
            CollectionEvent.CopyEdited(copy, copy.copy(notes = "")),
            CollectionEvent.SlotAdded(slot.copy(copyId = null)),
            CollectionEvent.SlotRemoved(slot.copy(copyId = null)),
            CollectionEvent.SlotEdited(slot, slot.copy(zone = Zone.MAIN, preferredPrintingId = null)),
            CollectionEvent.SlotFilled(slot.id, copy.id),
            CollectionEvent.SlotCleared(slot.id, copy.id),
            CollectionEvent.ContainerCreated(deck),
            CollectionEvent.ContainerEdited(aFolder(1), aFolder(1, name = "Renamed")),
            CollectionEvent.ContainerDeleted(Container.Unsorted),
        )
        events.forEach { event ->
            val json = encodeEvent(event)
            assertEquals(event, decodeEvent(json), json)
        }
    }
}
