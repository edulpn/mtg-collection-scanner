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
    ) : CatalogAction {
        enum class Reason { MISSING, FORCED, GAMEPLAY_CHANGED, PRICES_STALE, STALE_NO_MANIFEST }
    }
}

/**
 * Decides whether the installed catalog should be replaced (spec §7.4). It compares the manifest with local
 * state instead of trusting the manifest's `recommendation`, because a phone may have missed several manifests.
 */
class CatalogFreshnessPolicy(
    private val priceRefreshInterval: kotlin.time.Duration,
    private val fallbackRefreshInterval: kotlin.time.Duration,
) {
    fun decide(local: CatalogMeta?, manifest: FreshnessManifest?, bulk: BulkFileInfo?, force: Boolean): CatalogAction {
        val latest = manifest?.let { Latest(it.downloadUri, it.bulkUpdatedAt, it.gameplayHash, it.compressedSizeBytes) }
            ?: bulk?.let { Latest(it.downloadUri, it.updatedAt, null, it.compressedSizeBytes) }
            ?: return CatalogAction.Unreachable

        val reason = when {
            local == null -> CatalogAction.Download.Reason.MISSING
            force -> CatalogAction.Download.Reason.FORCED
            manifest != null && manifest.gameplayHash != local.gameplayHash -> CatalogAction.Download.Reason.GAMEPLAY_CHANGED
            manifest != null && latest.updatedAt - local.bulkUpdatedAt >= priceRefreshInterval -> CatalogAction.Download.Reason.PRICES_STALE
            manifest == null && latest.updatedAt - local.bulkUpdatedAt >= fallbackRefreshInterval -> CatalogAction.Download.Reason.STALE_NO_MANIFEST
            else -> return CatalogAction.UpToDate
        }
        return CatalogAction.Download(latest.downloadUri, latest.updatedAt, latest.gameplayHash, latest.compressedSizeBytes, reason)
    }

    private data class Latest(
        val downloadUri: String,
        val updatedAt: Instant,
        val gameplayHash: String?,
        val compressedSizeBytes: Long?,
    )
}
