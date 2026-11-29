package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited

/** A Scryfall card migration (spec §7.3 step 5): an old card id merged into a new one, or deleted. */
data class CardMigration(
    val id: String,
    val strategy: Strategy,
    val oldPrintingId: PrintingId,
    val newPrintingId: PrintingId?,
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
 * Deleted ids are left alone and reported, so the UI can ask the user to pick a printing. Merges to printings the
 * catalog doesn't have yet are skipped and retried on the next run.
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
        val merges = migrations
            .filter { it.strategy == CardMigration.Strategy.MERGE && it.newPrintingId != null }
            .associate { it.oldPrintingId to it.newPrintingId!! }
        val deleted = migrations.filter { it.strategy == CardMigration.Strategy.DELETE }.map { it.oldPrintingId }.toSet()

        val before = ledger.current()
        val referenced = before.copies.values.map { it.printingId } + before.slots.values.mapNotNull { it.preferredPrintingId }
        val replacements = mutableMapOf<PrintingId, Printing>()
        var waitingForCatalog = false
        referenced.toSet().forEach { old ->
            val target = resolve(old, merges) ?: return@forEach
            val printing = catalog.printing(target)
            if (printing == null) waitingForCatalog = true else replacements[old] = printing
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
        // Scryfall lists a merge before its bulk file (and so our catalog) has the new printing. Until every merge could
        // be applied, keep the checkpoint where it was, so the next run reads these migrations again. Re-running is safe:
        // merges already applied no longer match any copy.
        if (!waitingForCatalog) checkpoint.setLastAppliedId(migrations.last().id)
        val onDeleted = ledger.current().copies.values.filter { it.printingId in deleted }.map { it.id }.sortedBy { it.value }
        return Result(updatedCopies, updatedSlots, onDeleted)
    }

    /** Follows merge chains (A→B, B→C gives C). Null when [id] wasn't merged. */
    private fun resolve(id: PrintingId, merges: Map<PrintingId, PrintingId>): PrintingId? {
        var current = id
        repeat(merges.size) { current = merges[current] ?: return current.takeIf { it != id } }
        return current.takeIf { it != id }
    }
}
