package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved

/** Edits a deck's list directly: entries the user wants but doesn't own yet, removals, zones, preferred printings. */
class ManageSlots(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    /** Adds [count] missing entries for a card (spec §6.5); Fill missing or a scan can satisfy them later. */
    suspend fun addMissing(
        deckId: ContainerId,
        oracleId: OracleId,
        preferredPrintingId: PrintingId? = null,
        zone: Zone = Zone.MAIN,
        count: Int = 1,
    ): Batch? {
        require(count >= 1) { "count must be at least 1" }
        return ledger.commit(if (count == 1) "Add a card to the list" else "Add $count cards to the list") { current ->
            current.deck(deckId) ?: throw CollectionError.NotFound("That deck")
            List(count) { SlotAdded(DeckSlot(SlotId(ids.next()), deckId, zone, oracleId, preferredPrintingId, copyId = null)) }
        }
    }

    /** Removes entries from a deck's list. A filled entry's card goes back to its origin first. */
    suspend fun remove(slotIds: Collection<SlotId>): Batch? {
        val unique = slotIds.distinct()
        return ledger.commit(if (unique.size == 1) "Remove a card from the list" else "Remove ${unique.size} cards from the list") { current ->
            plan(current, ids) {
                unique.forEach { slotId ->
                    val slot = state.slots[slotId] ?: throw CollectionError.NotFound("That deck entry")
                    slot.copyId?.let { copyId ->
                        val copy = state.copies.getValue(copyId)
                        moveCopy(copyId, state.returnTarget(copy) ?: ContainerId.UNSORTED)
                    }
                    emit(SlotRemoved(state.slots.getValue(slotId)))
                }
            }
        }
    }

    suspend fun setZone(slotId: SlotId, zone: Zone): Batch? = edit(slotId) { it.copy(zone = zone) }

    suspend fun setPreferredPrinting(slotId: SlotId, printingId: PrintingId?): Batch? =
        edit(slotId) { it.copy(preferredPrintingId = printingId) }

    private suspend fun edit(slotId: SlotId, change: (DeckSlot) -> DeckSlot): Batch? =
        ledger.commit("Edit deck entry") { current ->
            val before = current.slots[slotId] ?: throw CollectionError.NotFound("That deck entry")
            val after = change(before)
            if (after == before) emptyList() else listOf(SlotEdited(before, after))
        }
}
