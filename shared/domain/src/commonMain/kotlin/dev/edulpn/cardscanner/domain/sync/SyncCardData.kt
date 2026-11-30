package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One pass over Scryfall's data (spec §7.3): refresh the catalog when it is due, apply Scryfall's card migrations to
 * the collection (step 5), then fetch the localized printings that are still pending (spec §5.7). The app runs it on
 * launch and from "Sync now"; the scheduler runs [inBackground].
 *
 * Runs never overlap: a second caller waits for the first, then checks freshness again and usually finds nothing left
 * to do. Without that, the app and the scheduler could both build `catalog_next.db` at once.
 */
class SyncCardData(
    private val refresh: RefreshCatalog,
    private val migrations: ApplyScryfallMigrations,
    private val catalog: CatalogStore,
    private val localized: ResolveLocalizedPrintings,
) {
    sealed interface MigrationOutcome {
        data class Applied(val result: ApplyScryfallMigrations.Result) : MigrationOutcome

        /** There is no catalog to check merges against, or the device is offline. */
        data object Skipped : MigrationOutcome

        /** Scryfall couldn't be read or the collection couldn't be opened. The catalog outcome stands. */
        data class Failed(val error: Exception) : MigrationOutcome
    }

    sealed interface LocalizedOutcome {
        data class Resolved(val result: ResolveLocalizedPrintings.Result) : LocalizedOutcome

        /** There is no catalog to look printings up in, or the device is offline. */
        data object Skipped : LocalizedOutcome

        /** Scryfall couldn't be read or the collection couldn't be opened. What was fetched before that is kept. */
        data class Failed(val error: Exception) : LocalizedOutcome
    }

    data class Result(val catalog: RefreshOutcome, val migrations: MigrationOutcome, val localized: LocalizedOutcome)

    private val mutex = Mutex()

    /**
     * [onCatalog] is called as soon as the catalog part is decided, before the migrations are read, so a screen
     * doesn't wait on them.
     */
    suspend operator fun invoke(
        force: Boolean = false,
        allowMetered: Boolean = false,
        onProgress: (InstallProgress) -> Unit = {},
        onCatalog: (RefreshOutcome) -> Unit = {},
    ): Result = mutex.withLock {
        val outcome = refresh(force, allowMetered, onProgress)
        onCatalog(outcome)
        // After the migrations: a copy they moved to another printing is looked up under its new one.
        Result(outcome, migrate(outcome), localize(outcome))
    }

    /**
     * The scheduled run. It never downloads the first catalog: that belongs to the app's first launch, which shows
     * progress and asks before using mobile data. Returns false when the run failed and is worth retrying soon.
     */
    suspend fun inBackground(): Boolean {
        if (catalog.meta() == null) return true
        val result = invoke()
        return result.catalog !is RefreshOutcome.Failed &&
            result.migrations !is MigrationOutcome.Failed &&
            result.localized !is LocalizedOutcome.Failed
    }

    private suspend fun migrate(outcome: RefreshOutcome): MigrationOutcome {
        if (outcome is RefreshOutcome.Offline || catalog.meta() == null) return MigrationOutcome.Skipped
        return try {
            MigrationOutcome.Applied(migrations())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MigrationOutcome.Failed(e)
        }
    }

    private suspend fun localize(outcome: RefreshOutcome): LocalizedOutcome {
        if (outcome is RefreshOutcome.Offline || catalog.meta() == null) return LocalizedOutcome.Skipped
        return try {
            LocalizedOutcome.Resolved(localized())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LocalizedOutcome.Failed(e)
        }
    }
}
