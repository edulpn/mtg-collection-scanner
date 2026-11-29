package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing

/**
 * A deck's format warnings (spec §6.3). Every entry counts, filled or missing, because the list is the deck.
 * Each entry uses its preferred printing, or else the card's newest printing. Cards the catalog doesn't know are skipped.
 */
class CheckDeck(private val ledger: CollectionLedger, private val catalog: CatalogStore) {
    suspend operator fun invoke(deckId: ContainerId): List<DeckWarning> {
        val state = ledger.current()
        val deck = state.deck(deckId) ?: throw CollectionError.NotFound("That deck")
        val format = Format.of(deck.format)
        val newest = mutableMapOf<OracleId, Printing?>()
        val cards = state.slotsOf(deckId).mapNotNull { slot ->
            val printing = slot.preferredPrintingId?.let { catalog.printing(it) }
                ?: newest.getOrPut(slot.oracleId) { catalog.printingsOf(slot.oracleId).firstOrNull() }
                ?: return@mapNotNull null
            DeckCard(
                oracleId = slot.oracleId,
                name = printing.name,
                typeLine = printing.typeLine,
                zone = slot.zone,
                legality = format.id.scryfallKey?.let { printing.legalities[it] },
                colorIdentity = printing.colorIdentity,
            )
        }
        return DeckRules.warnings(format, cards)
    }
}
