@file:OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.CatalogFreshnessPolicy
import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CardMigrationSource
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.sync.SyncCardData.LocalizedOutcome
import dev.edulpn.cardscanner.domain.sync.SyncCardData.MigrationOutcome
import dev.edulpn.cardscanner.testing.FakeCatalogInstaller
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.FakeFreshnessSource
import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
import dev.edulpn.cardscanner.testing.FakeMigrationCheckpoint
import dev.edulpn.cardscanner.testing.FakeMigrationSource
import dev.edulpn.cardscanner.testing.FakeNetworkStatus
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCatalogMeta
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SyncCardDataTest {
    private val old = aPrinting(1, name = "Old Sol", oracle = 1)
    private val merged = aPrinting(2, name = "Sol Ring", oracle = 1)
    private val installed = aCatalogMeta(bulkUpdatedAt = "2026-11-29T10:00:00Z", gameplayHash = "sha256:new")
    private val store = FakeCatalogStore(printings = listOf(merged))
    private val freshness = FakeFreshnessSource(
        manifest = FreshnessManifest(
            bulkUpdatedAt = Instant.parse("2026-11-29T10:00:00Z"),
            downloadUri = "https://data.scryfall.io/default-cards/x.jsonl.gz",
            compressedSizeBytes = 81_000_000,
            gameplayHash = "sha256:new",
            recommendation = Recommendation.FULL,
        ),
    )
    private val installer = FakeCatalogInstaller(store) { installed }
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val source = FakeMigrationSource(listOf(CardMigration("m1", CardMigration.Strategy.MERGE, old.id, merged.id)))
    private val checkpoint = FakeMigrationCheckpoint()
    private val failingSource = object : CardMigrationSource {
        override suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration> = throw IllegalStateException("Scryfall is down")
    }

    private val localizedStore = InMemoryLocalizedPrintingStore()
    private val localizedSource = FakeLocalizedPrintingSource(
        mapOf("tst/2/de" to LocalizedPrinting.Details(PrintingId(testUuid(9_001)), "Sonnenring", null, null)),
    )

    private fun sync(installer: CatalogInstaller = this.installer, source: CardMigrationSource = this.source) = SyncCardData(
        RefreshCatalog(store, freshness, installer, FakeNetworkStatus(), CatalogFreshnessPolicy(7.days, 7.days)),
        ApplyScryfallMigrations(ledger, source, checkpoint, store),
        store,
        ResolveLocalizedPrintings(ledger, store, localizedStore, localizedSource, FakeClock()),
    )

    @Test
    fun migrationsRunAfterTheCatalogRefresh() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old))) }
        val order = mutableListOf<String>()

        val result = sync().invoke(onCatalog = { order += "catalog: ${checkpoint.lastId}" })

        assertIs<RefreshOutcome.Installed>(result.catalog)
        assertEquals(MigrationOutcome.Applied(ApplyScryfallMigrations.Result(1, 0, emptyList())), result.migrations)
        assertEquals(merged.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(listOf("catalog: null"), order) // reported before the migrations ran
        assertEquals("m1", checkpoint.lastId)
    }

    @Test
    fun migrationsAreSkippedOfflineAndWithoutACatalog() = runTest {
        freshness.manifest = null

        assertEquals(MigrationOutcome.Skipped, sync().invoke().migrations) // nothing installed, nothing reachable

        store.meta = installed
        val offline = sync().invoke()
        assertIs<RefreshOutcome.Offline>(offline.catalog)
        assertEquals(MigrationOutcome.Skipped, offline.migrations)
        assertEquals("never called", source.lastRequestedAfter)
    }

    @Test
    fun aMigrationFailureLeavesTheCatalogOutcomeStanding() = runTest {
        store.meta = installed
        val result = sync(source = failingSource).invoke()

        assertIs<RefreshOutcome.UpToDate>(result.catalog)
        assertEquals("Scryfall is down", assertIs<MigrationOutcome.Failed>(result.migrations).error.message)
    }

    @Test
    fun localizedPrintingsAreFetchedAfterTheMigrationsUnderTheNewPrinting() = runTest {
        // A German copy of the old printing: the migration moves it to the merged one first.
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old).copy(language = Language("de")))) }

        val result = sync().invoke()

        assertEquals(LocalizedOutcome.Resolved(ResolveLocalizedPrintings.Result(fetched = 1, unavailable = 0, remaining = 0)), result.localized)
        assertEquals(listOf("tst/2/de"), localizedSource.requests)
        assertEquals("Sonnenring", localizedStore.all().single().details?.name)
    }

    @Test
    fun localizedPrintingsAreSkippedOfflineAndWithoutACatalog() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(2, printing = merged).copy(language = Language("de")))) }
        freshness.manifest = null

        assertEquals(LocalizedOutcome.Skipped, sync().invoke().localized)

        store.meta = installed
        assertEquals(LocalizedOutcome.Skipped, sync().invoke().localized)
        assertEquals(emptyList(), localizedSource.requests)
    }

    @Test
    fun aLocalizedFailureLeavesTheOtherOutcomesStandingAndAsksForARetry() = runTest {
        store.meta = installed
        ledger.commit("seed") { listOf(CopyAdded(aCopy(2, printing = merged).copy(language = Language("de")))) }
        localizedSource.failOn = "tst/2/de" to IllegalStateException("Scryfall is down")

        val result = sync().invoke()

        assertIs<RefreshOutcome.UpToDate>(result.catalog)
        assertIs<MigrationOutcome.Applied>(result.migrations)
        assertEquals("Scryfall is down", assertIs<LocalizedOutcome.Failed>(result.localized).error.message)
        assertFalse(sync().inBackground())
    }

    @Test
    fun twoRunsAtOnceInstallTheCatalogOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val installs = mutableListOf<CatalogAction.Download>()
        val slow = object : CatalogInstaller {
            override suspend fun install(download: CatalogAction.Download, onProgress: (InstallProgress) -> Unit): CatalogMeta {
                installs += download
                gate.await()
                return installed.also { store.meta = it }
            }
        }
        val sync = sync(installer = slow)

        val first = async { sync() }
        val second = async { sync() }
        runCurrent()
        assertEquals(1, installs.size) // the second run is waiting, not downloading
        gate.complete(Unit)

        assertIs<RefreshOutcome.Installed>(first.await().catalog)
        assertIs<RefreshOutcome.UpToDate>(second.await().catalog)
        assertEquals(1, installs.size)
    }

    @Test
    fun theScheduledRunNeverDownloadsTheFirstCatalog() = runTest {
        assertTrue(sync().inBackground())

        assertEquals(0, installer.installs.size)
        assertEquals("never called", source.lastRequestedAfter)
    }

    @Test
    fun theScheduledRunRefreshesAnInstalledCatalogAndMigrates() = runTest {
        store.meta = aCatalogMeta(gameplayHash = "sha256:old")

        assertTrue(sync().inBackground())

        assertEquals(CatalogAction.Download.Reason.GAMEPLAY_CHANGED, installer.installs.single().reason)
        assertEquals("m1", checkpoint.lastId)
    }

    @Test
    fun theScheduledRunAsksForARetryWhenTheDownloadOrTheMigrationsFail() = runTest {
        store.meta = aCatalogMeta(gameplayHash = "sha256:old")
        installer.result = { throw CatalogError.ValidationFailed("too small") }
        assertFalse(sync().inBackground())

        installer.result = { installed }
        assertFalse(sync(source = failingSource).inBackground())
    }
}
