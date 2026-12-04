@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.app

import app.cash.sqldelight.db.SqlDriver
import dev.edulpn.cardscanner.data.backup.FileBackupSettings
import dev.edulpn.cardscanner.data.backup.SqlBackupArchive
import dev.edulpn.cardscanner.data.catalog.CatalogBuilder
import dev.edulpn.cardscanner.data.catalog.CatalogDatabaseHolder
import dev.edulpn.cardscanner.data.catalog.CatalogFiles
import dev.edulpn.cardscanner.data.catalog.CatalogValidation
import dev.edulpn.cardscanner.data.catalog.DefaultCardSearchRepository
import dev.edulpn.cardscanner.data.catalog.ScryfallCardMapper
import dev.edulpn.cardscanner.data.catalog.ScryfallCatalogInstaller
import dev.edulpn.cardscanner.data.catalog.SqlCatalogStore
import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.ScryfallLocalizedPrintingSource
import dev.edulpn.cardscanner.data.collection.ScryfallMigrationSource
import dev.edulpn.cardscanner.data.collection.SqlCollectionStore
import dev.edulpn.cardscanner.data.collection.SqlLocalizedPrintingStore
import dev.edulpn.cardscanner.data.collection.SqlMigrationCheckpoint
import dev.edulpn.cardscanner.data.collection.UuidIdGenerator
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.data.freshness.HttpFreshnessSource
import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.backup.BackupArchive
import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CatalogFreshnessPolicy
import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CardMigrationSource
import dev.edulpn.cardscanner.domain.collection.CheckDeck
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.domain.collection.DismantleDeck
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.FillMissingSlots
import dev.edulpn.cardscanner.domain.collection.IdGenerator
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import dev.edulpn.cardscanner.domain.scan.CardCapture
import dev.edulpn.cardscanner.domain.scan.CommitScan
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.domain.scan.StartScanSession
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.domain.sync.SyncCardData
import dev.edulpn.cardscanner.features.attention.NeedsAttentionViewModel
import dev.edulpn.cardscanner.features.backup.BackupViewModel
import dev.edulpn.cardscanner.features.card.CardViewModel
import dev.edulpn.cardscanner.features.catalog.CatalogViewModel
import dev.edulpn.cardscanner.features.changes.HistoryViewModel
import dev.edulpn.cardscanner.features.changes.UndoViewModel
import dev.edulpn.cardscanner.features.collection.ContainerViewModel
import dev.edulpn.cardscanner.features.deck.DeckViewModel
import dev.edulpn.cardscanner.features.deck.FillMissingViewModel
import dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel
import dev.edulpn.cardscanner.features.scan.ScanViewModel
import dev.edulpn.cardscanner.features.search.CardSearchViewModel
import dev.edulpn.cardscanner.platform.scan.CardScanner
import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import okio.Path
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime

data class AppConfig(
    val appVersion: String,
    val manifestUrl: String,
    /** Debug builds keep every capture's picture and text, to make clue fixtures from (spec §11.2). */
    val recordCaptures: Boolean = false,
)

object Qualifiers {
    val Io = named("io")
    val Compute = named("compute")
    val CatalogDirectory = named("catalogDirectory")

    /** The app's own backup directory: staged `.mtgbackup` files, before-restore copies and the backup settings. */
    val BackupDirectory = named("backupDirectory")

    /** The one open connection to `collection.db`. */
    val CollectionDriver = named("collectionDriver")

    /**
     * The scan-session scope (spec §4.3): what lives exactly as long as one scan session. It holds the session's
     * capture pipeline, its trigger state and its photos. The tray is the session's `ScanSession`, which the scan
     * screen's ViewModel starts and holds for the same lifetime: starting it can fail with a message for the screen.
     */
    val ScanSession = named("scanSession")
}

/**
 * The composition root. Platform modules add: `HttpClientEngine`, `okio.FileSystem`, `okio.Path` named
 * [Qualifiers.CatalogDirectory] and [Qualifiers.BackupDirectory], `CatalogDriverFactory`, `CollectionDriverFactory`,
 * `NetworkStatus`, `BackupFolder`, `BackupDocuments`, `CameraSource`, `TextReader`, `CaptureRecorder` and, in the
 * [Qualifiers.ScanSession] scope, `ScanPhotos`.
 */
fun appModules(config: AppConfig): List<Module> = listOf(domainModule, dataModule(config), scanModule, featuresModule)

private val domainModule = module {
    single { CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days) }
    factoryOf(::RefreshCatalog)
    single<Clock> { Clock.System }
    singleOf(::CollectionLedger)
    factoryOf(::AddCopies)
    factoryOf(::EditCopy)
    factoryOf(::RemoveCopies)
    factoryOf(::MoveCopies)
    factoryOf(::ReturnToOrigin)
    factoryOf(::DismantleDeck)
    factoryOf(::FillMissingSlots)
    factoryOf(::ManageContainers)
    factoryOf(::ManageSlots)
    factoryOf(::CheckDeck)
    factoryOf(::ApplyScryfallMigrations)
    singleOf(::SyncCardData) // one instance, so the app and the scheduler share its lock
    factoryOf(::CardLookup)
    factoryOf(::CopiesNeedingAttention)
    factoryOf(::CreateBackup)
    factoryOf(::RestoreBackup)
    factoryOf(::GetBackupOverview)
    factoryOf(::ResolveLocalizedPrintings)
    factoryOf(::CommitScan)
    factoryOf(::StartScanSession)
}

private fun dataModule(config: AppConfig) = module {
    single { config }
    single<CoroutineDispatcher>(Qualifiers.Io) { Dispatchers.IO }
    single<CoroutineDispatcher>(Qualifiers.Compute) { Dispatchers.Default }
    single { scryfallJson() }
    single { RateLimiter() } // not singleOf: Koin's constructor DSL ignores the default TimeSource argument
    single { scryfallHttpClient(engine = get(), appVersion = config.appVersion, json = get()) }
    singleOf(::ScryfallClient)
    single { CatalogFiles(fileSystem = get(), directory = get(Qualifiers.CatalogDirectory)) }
    singleOf(::CatalogDatabaseHolder)
    single<CatalogStore> { SqlCatalogStore(holder = get(), io = get(Qualifiers.Io)) }
    singleOf(::ScryfallCardMapper)
    single { CatalogValidation.PRODUCTION }
    singleOf(::CatalogBuilder)
    single<CatalogInstaller> {
        ScryfallCatalogInstaller(client = get(), builder = get(), files = get(), holder = get(), io = get(Qualifiers.Io))
    }
    single<FreshnessSource> { HttpFreshnessSource(http = get(), scryfall = get(), manifestUrl = config.manifestUrl) }
    single<CardSearchRepository> {
        DefaultCardSearchRepository(
            catalog = get(),
            catalogVersion = get<CatalogDatabaseHolder>().version,
            compute = get(Qualifiers.Compute),
        )
    }
    single<IdGenerator> { UuidIdGenerator() }
    single<SqlDriver>(Qualifiers.CollectionDriver) { get<CollectionDriverFactory>().open() }
    single { CollectionDatabase(get<SqlDriver>(Qualifiers.CollectionDriver)) }
    single<CollectionStore> { SqlCollectionStore(database = get(), io = get(Qualifiers.Io)) }
    single<CardMigrationSource> { ScryfallMigrationSource(client = get()) }
    single<MigrationCheckpoint> { SqlMigrationCheckpoint(database = get(), io = get(Qualifiers.Io)) }
    single<LocalizedPrintingStore> { SqlLocalizedPrintingStore(database = get(), io = get(Qualifiers.Io)) }
    single<LocalizedPrintingSource> { ScryfallLocalizedPrintingSource(client = get()) }
    single<BackupArchive> {
        SqlBackupArchive(
            driver = get(Qualifiers.CollectionDriver),
            database = get(),
            drivers = get(),
            fileSystem = get(),
            directory = get(Qualifiers.BackupDirectory),
            appVersion = config.appVersion,
            io = get(Qualifiers.Io),
        )
    }
    single<BackupSettings> {
        FileBackupSettings(fileSystem = get(), file = get<Path>(Qualifiers.BackupDirectory) / "settings.json", io = get(Qualifiers.Io))
    }
}

private val scanModule = module {
    // One for the app: it holds the name matcher built from the catalog, which takes a moment to build.
    single { CardRecognizer(catalog = get(), catalogVersion = get<CatalogDatabaseHolder>().version, compute = get(Qualifiers.Compute)) }
    scope(Qualifiers.ScanSession) {
        scoped { CaptureTrigger() } // not scopedOf: Koin's constructor DSL ignores the default thresholds
        scoped<CardCapture> {
            CardScanner(cameraSource = get(), textReader = get(), recognizer = get(), photos = get(), recorder = get(), trigger = get())
        }
    }
}

private val featuresModule = module {
    viewModelOf(::CatalogViewModel)
    viewModel { CardSearchViewModel(search = get(), debounce = 250.milliseconds) }
    viewModelOf(::UndoViewModel)
    viewModelOf(::HistoryViewModel)
    viewModelOf(::NeedsAttentionViewModel)
    viewModelOf(::BackupViewModel)
    viewModelOf(::CollectionHealthViewModel)
    // Navigation arguments arrive as Koin parameters (spec §4.3).
    viewModel { (containerId: String) ->
        ContainerViewModel(ContainerId(containerId), get(), get(), get(), get(), get(), get(), get())
    }
    viewModel { (deckId: String) ->
        DeckViewModel(ContainerId(deckId), get(), get(), get(), get(), get(), get(), get(), get())
    }
    viewModel { (deckId: String) -> FillMissingViewModel(ContainerId(deckId), get(), get(), get()) }
    viewModel { (oracleId: String, contextContainerId: String?) ->
        CardViewModel(OracleId(oracleId), contextContainerId?.let(::ContainerId), get(), get(), get(), get(), get(), get(), get(), get())
    }
    // Each scan screen gets its own scan-session scope, closed when its ViewModel is cleared.
    viewModel { (targetId: String, intent: String) ->
        val session = getKoin().createScope(scopeId = get<IdGenerator>().next(), qualifier = Qualifiers.ScanSession)
        try {
            ScanViewModel(
                targetId = ContainerId(targetId),
                intent = ScanIntent.valueOf(intent),
                startScanSession = get(),
                capture = session.get(),
                ledger = get(),
                catalog = get(),
                search = get(),
                localizedPrintings = get(),
                resolveLocalizedPrintings = get(),
                sessionScope = AutoCloseable { session.close() },
            )
        } catch (e: Exception) {
            // No ViewModel, so nothing would ever close the scope.
            session.close()
            throw e
        }
    }
}
