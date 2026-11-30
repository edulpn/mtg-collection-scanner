@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** A Scryfall card migration (spec §7.3 step 5): an old card id merged into a new one, or deleted. */
data class CardMigration(
    val id: String,
    val strategy: Strategy,
    val oldPrintingId: PrintingId,
    val newPrintingId: PrintingId?,
    /** The day Scryfall performed it, at midnight UTC. Null when Scryfall gave no date. */
    val performedAt: Instant? = null,
) {
    enum class Strategy { MERGE, DELETE }
}

interface CardMigrationSource {
    /** Migrations performed after [lastAppliedId] (every one when null), oldest first. */
    suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration>
}

/** Remembers the newest migration already applied, so each run reads only what's new. */
interface MigrationCheckpoint {
    suspend fun lastAppliedId(): String?
    suspend fun setLastAppliedId(id: String)
}

/**
 * Keeps `collection.db` pointing at live Scryfall ids (spec §7.3 step 5). Merged ids are rewritten in one undoable
 * batch. A copy keeps its finish when the new printing has it, and otherwise takes the new printing's first finish.
 * Deleted ids are left alone and reported, so the UI can ask the user to pick a printing.
 *
 * A merge to a printing the catalog doesn't have yet is retried on the next run, but only while the catalog could
 * still catch up: once the catalog is [MERGE_WAIT] newer than the migration and still lacks the printing, the catalog
 * filters that printing out and never will have it. The copy then stays on its old id, which the catalog lacks too, so
 * it shows up under "needs attention".
 */
class ApplyScryfallMigrations(
    private val ledger: CollectionLedger,
    private val source: CardMigrationSource,
    private val checkpoint: MigrationCheckpoint,
    private val catalog: CatalogStore,
) {
    data class Result(val updatedCopies: Int, val updatedSlots: Int, val copiesOnDeletedPrintings: List<CopyId>)

    suspend operator fun invoke(): Result {
        val migrations = source.migrationsAfter(checkpoint.lastAppliedId())
        if (migrations.isEmpty()) return Result(0, 0, emptyList())
        val mergeMigrations = migrations.filter { it.strategy == CardMigration.Strategy.MERGE && it.newPrintingId != null }
        val merges = mergeMigrations.associate { it.oldPrintingId to it.newPrintingId!! }
        // Several old ids can merge into one new id; the newest of those merges decides how long to wait for it.
        val performedAt = mergeMigrations.groupBy({ it.newPrintingId!! }, { it.performedAt })
            .mapValues { (_, days) -> days.filterNotNull().maxOrNull() }
        val deleted = migrations.filter { it.strategy == CardMigration.Strategy.DELETE }.map { it.oldPrintingId }.toSet()

        val before = ledger.current()
        val meta = catalog.meta()
        val referenced = before.copies.values.map { it.printingId } + before.slots.values.mapNotNull { it.preferredPrintingId }
        val replacements = mutableMapOf<PrintingId, Printing>()
        var waitingForCatalog = false
        referenced.toSet().forEach { old ->
            val target = resolve(old, merges) ?: return@forEach
            val printing = catalog.printing(target)
            when {
                printing != null -> replacements[old] = printing
                catalogMayStillGet(performedAt[target], meta) -> waitingForCatalog = true
            }
        }

        var updatedCopies = 0
        var updatedSlots = 0
        if (replacements.isNotEmpty()) {
            ledger.commit("Scryfall card updates") { current ->
                val events = mutableListOf<CollectionEvent>()
                val edited = mutableMapOf<CopyId, Copy>()
                current.copies.values.sortedBy { it.id.value }.forEach { copy ->
                    val printing = replacements[copy.printingId] ?: return@forEach
                    val finish = printing.requireFinish(if (copy.finish in printing.finishes) copy.finish else printing.finishes.first())
                    val after = copy.copy(printingId = printing.id, oracleId = printing.oracleId, finish = finish)
                    events += CopyEdited(copy, after)
                    edited[copy.id] = after
                }
                current.slots.values.sortedBy { it.id.value }.forEach { slot ->
                    val filler = slot.copyId?.let { edited[it] ?: current.copies.getValue(it) }
                    val preferred = slot.preferredPrintingId?.let { replacements[it] }
                    val oracle = filler?.oracleId ?: preferred?.oracleId ?: slot.oracleId
                    val preferredId = when {
                        preferred == null -> slot.preferredPrintingId
                        preferred.oracleId == oracle -> preferred.id
                        else -> null // merged into another card than the slot's: drop the dead id
                    }
                    val after = slot.copy(oracleId = oracle, preferredPrintingId = preferredId)
                    if (after != slot) events += SlotEdited(slot, after)
                }
                updatedCopies = edited.size
                updatedSlots = events.size - edited.size
                events
            }
        }
        // Scryfall lists a merge before its bulk file (and so our catalog) has the new printing. While a merge is still
        // worth waiting for, keep the checkpoint where it was, so the next run reads these migrations again. Re-running
        // is safe: merges already applied no longer match any copy.
        if (!waitingForCatalog) checkpoint.setLastAppliedId(migrations.last().id)
        val onDeleted = ledger.current().copies.values.filter { it.printingId in deleted }.map { it.id }.sortedBy { it.value }
        return Result(updatedCopies, updatedSlots, onDeleted)
    }

    /**
     * Whether a later catalog could still bring a merge's new printing. With no catalog installed there is nothing to
     * compare against, so it waits. A migration with no date can't be waited for with a bound, so it doesn't wait.
     */
    private fun catalogMayStillGet(performedAt: Instant?, meta: CatalogMeta?): Boolean =
        meta == null || (performedAt != null && meta.bulkUpdatedAt - performedAt < MERGE_WAIT)

    /** Follows merge chains (A→B, B→C gives C). Null when [id] wasn't merged. */
    private fun resolve(id: PrintingId, merges: Map<PrintingId, PrintingId>): PrintingId? {
        var current = id
        repeat(merges.size) { current = merges[current] ?: return current.takeIf { it != id } }
        return current.takeIf { it != id }
    }

    companion object {
        /** How much newer than a merge the catalog must be before its new printing is given up on. */
        val MERGE_WAIT = 3.days
    }
}
