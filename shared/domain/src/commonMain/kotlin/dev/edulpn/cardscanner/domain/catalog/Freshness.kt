@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Informational only: describes the change since the previous manifest (spec §7.4). */
enum class Recommendation { FULL, PRICES, NONE }

data class FreshnessManifest(
    val bulkUpdatedAt: Instant,
    val downloadUri: String,
    val compressedSizeBytes: Long?,
    val gameplayHash: String,
    val recommendation: Recommendation,
)

data class BulkFileInfo(val updatedAt: Instant, val downloadUri: String, val compressedSizeBytes: Long?)

sealed interface CatalogAction {
    data object UpToDate : CatalogAction

    /** Neither the manifest nor Scryfall could be reached. */
    data object Unreachable : CatalogAction

    data class Download(
        val downloadUri: String,
        val bulkUpdatedAt: Instant,
        val gameplayHash: String?,
        val compressedSizeBytes: Long?,
        val reason: Reason,
    ) : CatalogAction

    enum class Reason { MISSING, FORCED, GAMEPLAY_CHANGED, PRICES_STALE, STALE_NO_MANIFEST }
}
