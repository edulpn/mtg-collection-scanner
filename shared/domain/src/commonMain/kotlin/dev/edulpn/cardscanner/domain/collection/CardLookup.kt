package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Printings resolved for display. A copy or deck entry the catalog doesn't know resolves to null. */
data class CardInfo(
    val printings: Map<PrintingId, Printing>,
    /** The newest printing of each card whose deck entries have no copy and no preferred printing to show. */
    val newestByOracle: Map<OracleId, Printing>,
) {
    fun printingOf(copy: Copy): Printing? = printings[copy.printingId]

    /** What a deck entry shows: its copy's printing, else its preferred printing, else the card's newest printing. */
    fun printingFor(slot: DeckSlot, filler: Copy?): Printing? =
        filler?.let { printings[it.printingId] }
            ?: slot.preferredPrintingId?.let { printings[it] }
            ?: newestByOracle[slot.oracleId]

    companion object {
        val EMPTY = CardInfo(emptyMap(), emptyMap())
    }
}

/** Resolves, in bulk, the printings a screen shows (spec §4.2: a simple read, straight to the catalog). */
class CardLookup(private val catalog: CatalogStore) {
    /** [copies] must include the copies filling [slots], so filled entries show the copy's printing. */
    suspend fun lookUp(copies: Collection<Copy>, slots: Collection<DeckSlot> = emptyList()): CardInfo {
        val wanted = copies.map { it.printingId } + slots.mapNotNull { it.preferredPrintingId }
        val printings = if (wanted.isEmpty()) emptyMap() else catalog.printings(wanted.toSet())
        val fillers = copies.associateBy { it.id }
        val newest = slots
            .filter { slot ->
                val fromCopy = slot.copyId?.let { fillers[it] }?.let { printings[it.printingId] }
                val fromPreference = slot.preferredPrintingId?.let { printings[it] }
                fromCopy == null && fromPreference == null
            }
            .map { it.oracleId }
            .distinct()
            .mapNotNull { oracleId -> catalog.printingsOf(oracleId).firstOrNull()?.let { oracleId to it } }
            .toMap()
        return CardInfo(printings, newest)
    }
}
