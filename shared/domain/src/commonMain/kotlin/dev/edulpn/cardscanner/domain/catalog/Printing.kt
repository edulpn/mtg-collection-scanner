@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

data class Prices(
    val usd: Money? = null,
    val usdFoil: Money? = null,
    val usdEtched: Money? = null,
    val eur: Money? = null,
    val eurFoil: Money? = null,
)

/** One printing from the catalog. `finishes` is never empty, because a copy's finish must come from it (spec §6.2). */
data class Printing(
    val id: PrintingId,
    val oracleId: OracleId,
    val illustrationId: IllustrationId?,
    val name: String,
    val setCode: SetCode,
    val setName: String,
    val collectorNumber: CollectorNumber,
    val language: Language,
    val rarity: Rarity,
    val finishes: Set<Finish>,
    /** ISO-8601 date, `yyyy-MM-dd`. */
    val releasedAt: String,
    val isPromo: Boolean,
    /**
     * An Art Series card (Scryfall layout `art_series`): collectible and trackable, but not a game card, so it
     * never goes in a deck and ranks below real cards in search.
     */
    val isArtSeries: Boolean = false,
    val artist: String?,
    val typeLine: String,
    /** Scryfall `small` full-card image. */
    val thumbnailUrl: String?,
    /** Scryfall `normal` full-card image. */
    val imageUrl: String?,
    val prices: Prices,
    /** Scryfall's per-format legality, keyed by format name such as `commander` or `pauper` (spec §6.3). */
    val legalities: Map<String, Legality> = emptyMap(),
    val colorIdentity: Set<ManaColor> = emptySet(),
) {
    init {
        require(name.isNotBlank()) { "Printing ${id.value} has no name" }
        require(finishes.isNotEmpty()) { "Printing ${id.value} has no finishes" }
        require(ISO_DATE.matches(releasedAt)) { "Printing ${id.value} has a bad release date: $releasedAt" }
    }
}

/** A searchable name: a card's full name or one of its face names. */
data class CardName(val oracleId: OracleId, val name: String)

data class CardSearchResult(val oracleId: OracleId, val printing: Printing, val score: Double)

data class CatalogMeta(
    val bulkUpdatedAt: Instant,
    /** The manifest hash this catalog was built against; null when it was built from the direct Scryfall fallback. */
    val gameplayHash: String?,
    val printingCount: Long,
)
