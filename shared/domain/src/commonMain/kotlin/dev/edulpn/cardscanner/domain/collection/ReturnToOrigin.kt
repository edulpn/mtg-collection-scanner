package dev.edulpn.cardscanner.domain.collection

/** Sends each copy back where it came from (spec §6.2). Copies with nowhere to go are left where they are. */
class ReturnToOrigin(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(copyIds: Collection<CopyId>): Batch? {
        val unique = copyIds.distinct()
        val label = if (unique.size == 1) "Return a card" else "Return ${unique.size} cards"
        return ledger.commit(label) { current ->
            plan(current, ids) {
                unique.forEach { id ->
                    val copy = state.copies[id] ?: throw CollectionError.NotFound("A card")
                    state.returnTarget(copy)?.let { moveCopy(id, it) }
                }
            }
        }
    }
}
