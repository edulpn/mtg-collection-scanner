@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import dev.edulpn.cardscanner.testing.aCatalogMeta
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CatalogFreshnessPolicyTest {
    private val policy = CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days)
    private val localTime = "2026-11-01T10:00:00Z"
    private val local = aCatalogMeta(bulkUpdatedAt = localTime, gameplayHash = "sha256:aaa")

    private fun manifest(daysAfterLocal: Int, hash: String = "sha256:aaa") = FreshnessManifest(
        bulkUpdatedAt = Instant.parse(localTime) + daysAfterLocal.days,
        downloadUri = "https://data.scryfall.io/default-cards/manifest.jsonl.gz",
        compressedSizeBytes = 81_000_000,
        gameplayHash = hash,
        recommendation = Recommendation.NONE,
    )

    private fun bulk(daysAfterLocal: Int) = BulkFileInfo(
        updatedAt = Instant.parse(localTime) + daysAfterLocal.days,
        downloadUri = "https://data.scryfall.io/default-cards/bulk.jsonl.gz",
        compressedSizeBytes = 80_000_000,
    )

    private fun download(action: CatalogAction): CatalogAction.Download = assertIs<CatalogAction.Download>(action)

    @Test
    fun noCatalogDownloadsFromTheManifest() {
        val action = download(policy.decide(local = null, manifest = manifest(1), bulk = null, force = false))
        assertEquals(CatalogAction.Download.Reason.MISSING, action.reason)
        assertEquals("https://data.scryfall.io/default-cards/manifest.jsonl.gz", action.downloadUri)
        assertEquals("sha256:aaa", action.gameplayHash)
    }

    @Test
    fun forceAlwaysDownloads() {
        val action = download(policy.decide(local, manifest(0), bulk = null, force = true))
        assertEquals(CatalogAction.Download.Reason.FORCED, action.reason)
    }

    @Test
    fun changedGameplayHashDownloadsImmediately() {
        val action = download(policy.decide(local, manifest(0, hash = "sha256:bbb"), bulk = null, force = false))
        assertEquals(CatalogAction.Download.Reason.GAMEPLAY_CHANGED, action.reason)
        assertEquals("sha256:bbb", action.gameplayHash)
    }

    @Test
    fun pricesRefreshAfterTheInterval() {
        val action = download(policy.decide(local, manifest(7), bulk = null, force = false))
        assertEquals(CatalogAction.Download.Reason.PRICES_STALE, action.reason)
    }

    @Test
    fun recentPriceOnlyChangesWait() {
        assertEquals(CatalogAction.UpToDate, policy.decide(local, manifest(2), bulk = null, force = false))
    }

    @Test
    fun withoutManifestTheBulkFileDecidesWeekly() {
        val stale = download(policy.decide(local, manifest = null, bulk = bulk(8), force = false))
        assertEquals(CatalogAction.Download.Reason.STALE_NO_MANIFEST, stale.reason)
        assertEquals(null, stale.gameplayHash)
        assertEquals(CatalogAction.UpToDate, policy.decide(local, manifest = null, bulk = bulk(1), force = false))
    }

    @Test
    fun nothingReachableIsUnreachable() {
        assertEquals(CatalogAction.Unreachable, policy.decide(local, manifest = null, bulk = null, force = false))
        assertEquals(CatalogAction.Unreachable, policy.decide(null, manifest = null, bulk = null, force = true))
    }
}
