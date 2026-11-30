@file:OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.features.catalog

import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.CatalogFreshnessPolicy
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.domain.sync.SyncCardData
import dev.edulpn.cardscanner.features.ui.ViewState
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
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CatalogViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val installed = aCatalogMeta(bulkUpdatedAt = "2026-11-29T10:00:00Z", gameplayHash = "sha256:new")
    private val store = FakeCatalogStore()
    private val freshness = FakeFreshnessSource(
        manifest = FreshnessManifest(
            bulkUpdatedAt = Instant.parse("2026-11-29T10:00:00Z"),
            downloadUri = "https://data.scryfall.io/default-cards/x.jsonl.gz",
            compressedSizeBytes = 81_000_000,
            gameplayHash = "sha256:new",
            recommendation = Recommendation.FULL,
        ),
    )
    private val network = FakeNetworkStatus(unmetered = true)
    private val installer = FakeCatalogInstaller(store, progress = listOf(InstallProgress.Building(10))) { installed }
    private val refresh = RefreshCatalog(store, freshness, installer, network, CatalogFreshnessPolicy(7.days, 7.days))
    private val migrations = FakeMigrationSource()
    private val checkpoint = FakeMigrationCheckpoint()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val sync = SyncCardData(
        refresh,
        ApplyScryfallMigrations(ledger, migrations, checkpoint, store),
        store,
        ResolveLocalizedPrintings(ledger, store, InMemoryLocalizedPrintingStore(), FakeLocalizedPrintingSource(), FakeClock()),
    )

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun ready(meta: dev.edulpn.cardscanner.domain.catalog.CatalogMeta, note: CatalogStatus.Note = CatalogStatus.Note.NONE) =
        ViewState.Loaded(CatalogStatus.Ready(meta, note))

    @Test
    fun anUpToDateCatalogIsReadyWithoutInstalling() = runTest(dispatcher) {
        store.meta = installed
        val vm = CatalogViewModel(store, sync)
        runCurrent()
        assertEquals(ready(installed), vm.state.value)
        assertEquals(0, installer.installs.size)
    }

    @Test
    fun firstRunOnWifiInstallsAndReportsProgress() = runTest(dispatcher) {
        val vm = CatalogViewModel(store, sync)
        val states = mutableListOf<ViewState<CatalogStatus>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { states += it } }
        runCurrent()

        assertTrue(states.contains(ViewState.Loaded(CatalogStatus.Installing(InstallProgress.Building(10), current = null))))
        assertEquals(ready(installed), vm.state.value)
    }

    @Test
    fun firstRunOnMobileDataAsksFirst() = runTest(dispatcher) {
        network.unmetered = false
        val vm = CatalogViewModel(store, sync)
        runCurrent()
        assertEquals(ViewState.Loaded(CatalogStatus.NeedsDownloadConsent(81_000_000)), vm.state.value)

        vm.downloadNow()
        runCurrent()
        assertEquals(ready(installed), vm.state.value)
    }

    @Test
    fun anUpdateOnMobileDataKeepsTheCurrentCatalogUsable() = runTest(dispatcher) {
        val old = aCatalogMeta(gameplayHash = "sha256:old")
        store.meta = old
        network.unmetered = false
        val vm = CatalogViewModel(store, sync)
        runCurrent()
        assertEquals(ready(old, CatalogStatus.Note.UPDATE_WAITING_FOR_WIFI), vm.state.value)
    }

    @Test
    fun failureWithoutCatalogIsAnErrorAndRetryRecovers() = runTest(dispatcher) {
        installer.result = { throw CatalogError.ValidationFailed("too small") }
        val vm = CatalogViewModel(store, sync)
        runCurrent()
        assertIs<ViewState.Error>(vm.state.value)

        installer.result = { installed }
        vm.retry()
        runCurrent()
        assertEquals(ready(installed), vm.state.value)
    }

    @Test
    fun syncNowForcesADownload() = runTest(dispatcher) {
        store.meta = installed
        val vm = CatalogViewModel(store, sync)
        runCurrent()

        vm.syncNow()
        runCurrent()
        assertEquals(CatalogAction.Download.Reason.FORCED, installer.installs.single().reason)
        assertEquals(ready(installed), vm.state.value)
    }

    @Test
    fun everyCheckAlsoAppliesScryfallMigrations() = runTest(dispatcher) {
        store.meta = installed
        migrations.migrations = listOf(CardMigration("m1", CardMigration.Strategy.DELETE, aPrinting(9).id, newPrintingId = null))

        val vm = CatalogViewModel(store, sync)
        runCurrent()

        assertEquals(ready(installed), vm.state.value)
        assertEquals("m1", checkpoint.lastId)
    }
}
