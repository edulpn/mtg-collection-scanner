@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import dev.edulpn.cardscanner.testing.FakeCatalogInstaller
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeFreshnessSource
import dev.edulpn.cardscanner.testing.FakeNetworkStatus
import dev.edulpn.cardscanner.testing.aCatalogMeta
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class RefreshCatalogTest {
    private val manifest = FreshnessManifest(
        bulkUpdatedAt = Instant.parse("2026-11-29T10:00:00Z"),
        downloadUri = "https://data.scryfall.io/default-cards/x.jsonl.gz",
        compressedSizeBytes = 81_000_000,
        gameplayHash = "sha256:new",
        recommendation = Recommendation.FULL,
    )
    private val installed = aCatalogMeta(bulkUpdatedAt = "2026-11-29T10:00:00Z", gameplayHash = "sha256:new")

    private val store = FakeCatalogStore()
    private val freshness = FakeFreshnessSource(manifest = manifest)
    private val network = FakeNetworkStatus(unmetered = true)
    private val installer = FakeCatalogInstaller(store) { installed }
    private val refresh = RefreshCatalog(
        catalog = store,
        freshness = freshness,
        installer = installer,
        network = network,
        policy = CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days),
    )

    @Test
    fun firstRunOnWifiInstalls() = runTest {
        val outcome = refresh()
        assertEquals(RefreshOutcome.Installed(installed), outcome)
        assertEquals(CatalogAction.Download.Reason.MISSING, installer.installs.single().reason)
    }

    @Test
    fun firstRunOnMobileDataWaitsForConsent() = runTest {
        network.unmetered = false
        val outcome = assertIs<RefreshOutcome.WaitingForUnmetered>(refresh())
        assertEquals(null, outcome.current)
        assertEquals(0, installer.installs.size)

        assertEquals(RefreshOutcome.Installed(installed), refresh(allowMetered = true))
    }

    @Test
    fun matchingCatalogIsUpToDate() = runTest {
        store.meta = installed
        assertEquals(RefreshOutcome.UpToDate(installed), refresh())
        assertEquals(0, installer.installs.size)
    }

    @Test
    fun unreachableKeepsTheCurrentCatalog() = runTest {
        val current = aCatalogMeta()
        store.meta = current
        freshness.manifest = null
        assertEquals(RefreshOutcome.Offline(current), refresh())
    }

    @Test
    fun unreachableWithoutCatalogFails() = runTest {
        freshness.manifest = null
        val outcome = assertIs<RefreshOutcome.Failed>(refresh())
        assertIs<CatalogError.Unavailable>(outcome.error)
    }

    @Test
    fun installerFailureKeepsTheCurrentCatalog() = runTest {
        val current = aCatalogMeta(gameplayHash = "sha256:old")
        store.meta = current
        val error = CatalogError.ValidationFailed("too few printings")
        installer.result = { throw error }
        val outcome = assertIs<RefreshOutcome.Failed>(refresh())
        assertSame(error, outcome.error)
        assertEquals(current, outcome.current)
    }

    @Test
    fun bulkInfoIsOnlyFetchedWithoutManifest() = runTest {
        refresh()
        assertEquals(0, freshness.bulkCalls)
        freshness.manifest = null
        refresh()
        assertEquals(1, freshness.bulkCalls)
    }

    @Test
    fun progressIsForwarded() = runTest {
        installer.progress = listOf(InstallProgress.Downloading(10, 100), InstallProgress.Swapping)
        val seen = mutableListOf<InstallProgress>()
        refresh(onProgress = { seen += it })
        assertEquals(installer.progress, seen)
    }
}
