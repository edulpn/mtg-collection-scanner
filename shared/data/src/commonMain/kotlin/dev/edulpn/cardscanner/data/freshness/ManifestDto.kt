@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.freshness

import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The JSON published by `pipeline/freshness/freshness.py` (spec §7.4). */
@Serializable
data class ManifestDto(
    val schema: Int,
    val scryfall: ScryfallSection,
    val recommendation: String,
) {
    @Serializable
    data class ScryfallSection(
        val bulkUpdatedAt: String,
        val downloadUri: String,
        val compressedSize: Long? = null,
        val gameplayHash: String,
    )

    fun toDomain(): FreshnessManifest? {
        if (schema != SUPPORTED_SCHEMA) return null
        return FreshnessManifest(
            bulkUpdatedAt = Instant.parse(scryfall.bulkUpdatedAt),
            downloadUri = scryfall.downloadUri,
            compressedSizeBytes = scryfall.compressedSize,
            gameplayHash = scryfall.gameplayHash,
            recommendation = Recommendation.entries.firstOrNull { it.name.equals(recommendation, ignoreCase = true) }
                ?: Recommendation.NONE,
        )
    }

    companion object {
        const val SUPPORTED_SCHEMA = 1
    }
}
