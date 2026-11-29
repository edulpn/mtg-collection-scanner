package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Printing

/**
 * Changes a copy's details: the tray's printing picker and finish chip, and "More options" (spec §5.8).
 * It can't move the copy or turn it into another card.
 */
class EditCopy(private val ledger: CollectionLedger) {
    /** [printing] is the printing the copy has after the edit; the finish is checked against it. */
    suspend operator fun invoke(copyId: CopyId, printing: Printing, change: (Copy) -> Copy): Batch? =
        ledger.commit("Edit ${printing.name}") { current ->
            val before = current.copies[copyId] ?: throw CollectionError.NotFound("That card")
            val after = change(before)
            if (after.printingId != printing.id) {
                throw CollectionError.InvalidOperation("The edit must use the printing it was checked against.")
            }
            if (printing.oracleId != before.oracleId || after.oracleId != before.oracleId) {
                throw CollectionError.InvalidOperation("A printing change must stay the same card.")
            }
            if (after.createdAt != before.createdAt) throw CollectionError.InvalidOperation("A card's creation time can't change.")
            printing.requireFinish(after.finish)
            if (after == before) emptyList() else listOf(CollectionEvent.CopyEdited(before, after))
        }
}
