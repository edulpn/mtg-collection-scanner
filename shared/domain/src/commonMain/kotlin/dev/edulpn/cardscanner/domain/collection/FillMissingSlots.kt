package dev.edulpn.cardscanner.domain.collection

/** Builds a deck from owned copies (spec §6.5 "Fill missing"). */
class FillMissingSlots(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    /** [best] is the copy to use, if one is free; [inOtherDecks] are copies the user could take from another deck. */
    data class Suggestion(val slot: DeckSlot, val best: Copy?, val inOtherDecks: List<Copy>)

    /** One suggestion per missing slot, in zone order. Each free copy is offered to one slot at most. */
    suspend fun suggest(deckId: ContainerId): List<Suggestion> {
        val state = ledger.current()
        state.deck(deckId) ?: throw CollectionError.NotFound("That deck")
        val offered = mutableSetOf<CopyId>()
        return state.slotsOf(deckId)
            .filter { it.isMissing }
            .sortedWith(compareBy({ it.zone.ordinal }, { it.id.value }))
            .map { slot ->
                val found = CopyFinder.candidates(state, slot.oracleId, slot.preferredPrintingId, deckId, exclude = offered)
                val best = found.available.firstOrNull()?.also { offered += it.id }
                Suggestion(slot, best, found.inOtherDecks)
            }
    }

    /** Moves each chosen copy into the deck to fill its slot. Copies taken from other decks leave those slots missing. */
    suspend fun fill(deckId: ContainerId, choices: Map<SlotId, CopyId>): Batch? {
        val label = if (choices.size == 1) "Fill a missing card" else "Fill ${choices.size} missing cards"
        return ledger.commit(label) { current ->
            current.deck(deckId) ?: throw CollectionError.NotFound("That deck")
            plan(current, ids) { choices.forEach { (slotId, copyId) -> moveCopy(copyId, deckId, slotId = slotId) } }
        }
    }
}
