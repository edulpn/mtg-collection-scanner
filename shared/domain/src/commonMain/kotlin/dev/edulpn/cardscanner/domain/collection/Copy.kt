@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/**
 * One physical card (spec §6.2). Quantities are never stored: they are counts of copies.
 * [oracleId] is copied from the printing, so decks can match copies to slots without the catalog.
 */
data class Copy(
    val id: CopyId,
    val printingId: PrintingId,
    val oracleId: OracleId,
    val finish: Finish,
    val condition: Condition,
    val language: Language,
    val containerId: ContainerId,
    /** Where Return sends it: the container it last moved out of, or its deck's home if it was created in a deck. */
    val originContainerId: ContainerId?,
    val pricePaid: Money?,
    /** ISO-8601 date, `yyyy-MM-dd`. */
    val acquiredOn: String?,
    val notes: String,
    val flags: Set<CopyFlag>,
    val createdAt: Instant,
) {
    init {
        acquiredOn?.let { require(ISO_DATE.matches(it)) { "Copy ${id.value} has a bad acquired date: $it" } }
    }
}

/**
 * Checks that [finish] is one Scryfall lists for this printing (spec §6.2). Every path that creates a copy or changes
 * its printing or finish goes through here, so the rule lives in the domain rather than the UI.
 */
fun Printing.requireFinish(finish: Finish): Finish {
    if (finish !in finishes) throw CollectionError.InvalidFinish(id, finish)
    return finish
}
