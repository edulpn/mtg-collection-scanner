package dev.edulpn.cardscanner.domain.collection

/** Moves copies anywhere: between folders, into and out of decks, between decks (spec §6.5). */
class MoveCopies(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(copyIds: Collection<CopyId>, target: ContainerId, zone: Zone = Zone.MAIN): Batch? {
        val unique = copyIds.distinct()
        val label = if (unique.size == 1) "Move a card" else "Move ${unique.size} cards"
        return ledger.commit(label) { current ->
            plan(current, ids) { unique.forEach { moveCopy(it, target, zone) } }
        }
    }
}
