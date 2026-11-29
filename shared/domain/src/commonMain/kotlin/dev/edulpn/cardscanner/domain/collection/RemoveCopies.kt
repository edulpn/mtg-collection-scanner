package dev.edulpn.cardscanner.domain.collection

/** Deletes copies. A copy that filled a deck slot leaves the slot missing, so the deck still lists the card. */
class RemoveCopies(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(copyIds: Collection<CopyId>): Batch? {
        val unique = copyIds.distinct()
        val label = if (unique.size == 1) "Remove a card" else "Remove ${unique.size} cards"
        return ledger.commit(label) { current ->
            plan(current, ids) {
                unique.forEach { id ->
                    if (id !in state.copies) throw CollectionError.NotFound("A card")
                    state.slotFilledBy(id)?.let { emit(CollectionEvent.SlotCleared(it.id, id)) }
                    emit(CollectionEvent.CopyRemoved(state.copies.getValue(id)))
                }
            }
        }
    }
}
