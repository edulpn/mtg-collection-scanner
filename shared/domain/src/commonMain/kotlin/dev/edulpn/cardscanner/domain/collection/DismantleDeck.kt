package dev.edulpn.cardscanner.domain.collection

/**
 * Takes a deck apart (spec §6.5). Every copy goes back to its origin, or to [destination] when given. The slots stay
 * as a missing-only list, so the deck can be rebuilt later. Deleting the deck is a separate action.
 */
class DismantleDeck(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(deckId: ContainerId, destination: ContainerId? = null): Batch? {
        val name = ledger.current().deck(deckId)?.name ?: throw CollectionError.NotFound("That deck")
        return ledger.commit("Dismantle $name") { current ->
            current.deck(deckId) ?: throw CollectionError.NotFound("That deck")
            if (destination != null) {
                val chosen = current.containers[destination] ?: throw CollectionError.NotFound("That folder")
                if (chosen is Container.Deck) throw CollectionError.InvalidOperation("Choose a folder or Unsorted.")
            }
            plan(current, ids) {
                current.copiesIn(deckId).forEach { copy ->
                    moveCopy(copy.id, destination ?: state.returnTarget(copy) ?: ContainerId.UNSORTED)
                }
            }
        }
    }
}
