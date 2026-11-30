@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * Fetches the localized printing of every copy whose language isn't its catalog printing's (spec §5.7).
 *
 * Nothing marks a copy as "pending": a copy is pending when its language differs from its printing's and no
 * localized printing is stored for the pair. So a card scanned offline, a language changed under "More options"
 * and a restored backup are all picked up by the next run, with nothing to keep in step.
 */
class ResolveLocalizedPrintings(
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val store: LocalizedPrintingStore,
    private val source: LocalizedPrintingSource,
    private val clock: Clock,
) {
    data class Result(
        /** Localized printings fetched and stored by this run. */
        val fetched: Int,
        /** Pairs Scryfall has no card for; they are asked about again after [RETRY_UNAVAILABLE_AFTER]. */
        val unavailable: Int,
        /** Pairs left for a later run because of [limit]. */
        val remaining: Int,
    )

    /**
     * Fetches at most [limit] printings, one request a second. A request that fails doesn't stop the ones after it,
     * so one printing Scryfall keeps failing on can't hold up the rest; after [MAX_FAILURES_IN_A_ROW] the run gives
     * up, because then Scryfall itself is unreachable. What was fetched stays stored either way, and the first
     * failure is thrown once the run is over.
     */
    suspend operator fun invoke(limit: Int = DEFAULT_LIMIT): Result {
        val pending = pending()
        val now = clock.now()
        var fetched = 0
        var unavailable = 0
        var firstFailure: Exception? = null
        var failuresInARow = 0
        for ((printing, language) in pending.take(limit)) {
            val details = try {
                source.fetch(printing.setCode, printing.collectorNumber, language)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (firstFailure == null) firstFailure = e
                if (++failuresInARow >= MAX_FAILURES_IN_A_ROW) break
                continue
            }
            failuresInARow = 0
            store.put(LocalizedPrinting(printing.id, language, details, now))
            if (details != null) fetched++ else unavailable++
        }
        firstFailure?.let { throw it }
        return Result(fetched, unavailable, remaining = pending.size - fetched - unavailable)
    }

    /** In a stable order, so every run asks for the same pairs first. */
    private suspend fun pending(): List<Pair<Printing, Language>> {
        val wanted: Set<Pair<PrintingId, Language>> = ledger.current().copies.values.map { it.printingId to it.language }.toSet()
        if (wanted.isEmpty()) return emptyList()
        // A printing the catalog doesn't have can't be looked up by set and number; "needs attention" covers it.
        val printings = catalog.printings(wanted.map { it.first }.toSet())
        val known = store.all().associateBy { it.printingId to it.language }
        val retryBefore = clock.now() - RETRY_UNAVAILABLE_AFTER
        return wanted
            .sortedWith(compareBy({ it.first.value }, { it.second.code }))
            .mapNotNull { (printingId, language) ->
                val printing = printings[printingId] ?: return@mapNotNull null
                if (printing.language == language) return@mapNotNull null
                val stored = known[printingId to language]
                val due = stored == null || (stored.details == null && stored.checkedAt <= retryBefore)
                if (due) printing to language else null
            }
    }

    companion object {
        /** One run's share of the one-request-a-second lane: under a minute, well inside a background job's time. */
        const val DEFAULT_LIMIT = 50

        const val MAX_FAILURES_IN_A_ROW = 3

        /** Scryfall adds a new set's other languages over its first weeks, so "not there" is asked again. */
        val RETRY_UNAVAILABLE_AFTER: Duration = 7.days
    }
}
