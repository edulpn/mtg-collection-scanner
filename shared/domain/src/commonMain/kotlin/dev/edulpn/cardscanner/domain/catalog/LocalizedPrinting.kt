@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * A printing in a language the catalog doesn't carry (spec §5.7). The catalog holds English printings, so a copy
 * of a German card points at the English printing and records its own language; this is what Scryfall says that
 * printing looks like in German. It is stored with the collection, so it survives catalog refreshes and backups.
 */
data class LocalizedPrinting(
    /** The catalog printing the copies point at. */
    val printingId: PrintingId,
    val language: Language,
    /** Null when Scryfall had no card for this printing in this language at [checkedAt]. */
    val details: Details?,
    val checkedAt: Instant,
) {
    data class Details(
        /** Scryfall's own id for the card in this language. */
        val scryfallId: PrintingId,
        /** The name as printed on the card. */
        val name: String,
        val thumbnailUrl: String?,
        val imageUrl: String?,
    )
}

/** Localized printings kept in `collection.db`. */
interface LocalizedPrintingStore {
    suspend fun all(): List<LocalizedPrinting>

    /** Saves [printing], replacing what was stored for the same printing and language. */
    suspend fun put(printing: LocalizedPrinting)
}

/** Where localized printings come from: Scryfall's `/cards/:set/:number/:lang`, one call per card (spec §5.7). */
interface LocalizedPrintingSource {
    /** Null when Scryfall has no such card in [language]. Throws when Scryfall can't be reached. */
    suspend fun fetch(setCode: SetCode, collectorNumber: CollectorNumber, language: Language): LocalizedPrinting.Details?
}
