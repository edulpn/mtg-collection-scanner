package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Finds owned copies that could go into a deck (spec §6.4, §6.5). */
object CopyFinder {
    /**
     * [available]: copies in Unsorted or a folder, best first. [inOtherDecks]: copies other decks hold, which the user
     * may take deliberately.
     */
    data class Candidates(val available: List<Copy>, val inOtherDecks: List<Copy>)

    fun candidates(
        state: CollectionState,
        oracleId: OracleId,
        preferredPrintingId: PrintingId?,
        deckId: ContainerId,
        exclude: Set<CopyId> = emptySet(),
    ): Candidates {
        val matching = state.copies.values.filter { it.oracleId == oracleId && it.containerId != deckId && it.id !in exclude }
        val (inDecks, free) = matching.partition { state.containers[it.containerId] is Container.Deck }
        val order = compareBy<Copy>(
            { if (it.containerId == ContainerId.UNSORTED) 0 else 1 },
            { if (it.printingId == preferredPrintingId) 0 else 1 },
            { -it.createdAt.toEpochMilliseconds() },
            { it.id.value },
        )
        return Candidates(free.sortedWith(order), inDecks.sortedWith(order))
    }
}
