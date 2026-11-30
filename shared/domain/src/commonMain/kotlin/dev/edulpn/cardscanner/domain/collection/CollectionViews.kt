package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** The name shown for a card the catalog doesn't know. */
const val UNKNOWN_CARD = "Unknown card"

/** Every copy of one card in one container, for lists. The count is derived from the copies (spec §6.2). */
data class CardGroup(
    val oracleId: OracleId,
    /** The printing the group shows: the one most of its copies are. Null when the catalog knows none of them. */
    val printing: Printing?,
    val copies: List<Copy>,
) {
    val count: Int get() = copies.size
    val name: String get() = printing?.name ?: UNKNOWN_CARD
}

/** One deck entry for display: the slot, the copy filling it (null when missing), and the printing to show. */
data class SlotRow(val slot: DeckSlot, val copy: Copy?, val printing: Printing?) {
    val name: String get() = printing?.name ?: UNKNOWN_CARD
    val isMissing: Boolean get() = copy == null
}

/** A deck zone's entries, sorted by name. */
data class DeckZone(val zone: Zone, val rows: List<SlotRow>) {
    val missing: Int get() = rows.count { it.isMissing }
}

/** Read models for the collection screens. */
object CollectionViews {
    /** Groups [copies] by card, sorted by name, with cards the catalog doesn't know last. */
    fun groupByCard(copies: Collection<Copy>, info: CardInfo): List<CardGroup> =
        copies.groupBy { it.oracleId }
            .map { (oracleId, group) ->
                val shown = group.groupingBy { it.printingId }.eachCount().entries
                    .sortedWith(compareByDescending<Map.Entry<PrintingId, Int>> { it.value }.thenBy { it.key.value })
                    .firstNotNullOfOrNull { info.printings[it.key] }
                CardGroup(oracleId, shown, group.sortedBy { it.id.value })
            }
            .sortedWith(compareBy<CardGroup>({ it.printing == null }, { it.name.lowercase() }, { it.oracleId.value }))

    /**
     * A deck's entries by zone, in the format's zone order. Main is always listed, and so is the commander zone in
     * formats with commanders. Other zones appear only when they hold entries; one the format doesn't use comes last.
     */
    fun deckZones(state: CollectionState, deckId: ContainerId, info: CardInfo): List<DeckZone> {
        val deck = state.deck(deckId) ?: return emptyList()
        val format = Format.of(deck.format)
        val byZone = state.slotsOf(deckId)
            .map { slot ->
                val copy = slot.copyId?.let { state.copies[it] }
                SlotRow(slot, copy, info.printingFor(slot, copy))
            }
            .groupBy { it.slot.zone }
        val alwaysListed = buildSet {
            add(Zone.MAIN)
            if (Zone.COMMANDER in format.zones && format.commanderCount != null) add(Zone.COMMANDER)
        }
        val order = format.zones + Zone.entries.filter { it !in format.zones }
        return order
            .filter { it in alwaysListed || byZone[it].orEmpty().isNotEmpty() }
            .map { zone ->
                DeckZone(zone, byZone[zone].orEmpty().sortedWith(compareBy<SlotRow>({ it.name.lowercase() }, { it.slot.id.value })))
            }
    }
}
