package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Deck zones (spec §6.3). Which ones a deck uses depends on its format. */
enum class Zone { COMMANDER, SIGNATURE_SPELL, MAIN, SIDEBOARD, MAYBEBOARD }

/**
 * One line of a deck list: a card the deck wants, optionally a preferred printing, and the copy filling it.
 * A slot with no copy is **missing** (spec §6.2).
 */
data class DeckSlot(
    val id: SlotId,
    val deckId: ContainerId,
    val zone: Zone,
    val oracleId: OracleId,
    val preferredPrintingId: PrintingId?,
    val copyId: CopyId?,
) {
    val isMissing: Boolean get() = copyId == null
}
