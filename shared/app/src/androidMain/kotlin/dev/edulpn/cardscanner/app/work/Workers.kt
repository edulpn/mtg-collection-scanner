package dev.edulpn.cardscanner.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.sync.SyncCardData

/** A failed run is retried with WorkManager's backoff this many times; after that it waits for the next period. */
private const val MAX_ATTEMPTS = 3

/**
 * Refreshes the catalog and applies Scryfall's card migrations in the background (spec §7.3), then fetches localized
 * printings (at most 50 a run).
 */
class CardDataSyncWorker(
    context: Context,
    parameters: WorkerParameters,
    private val sync: SyncCardData,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (sync.inBackground() || runAttemptCount + 1 >= MAX_ATTEMPTS) Result.success() else Result.retry()
}

/** The daily backup into the picked folder (spec §9). With no folder picked it does nothing. */
class DailyBackupWorker(
    context: Context,
    parameters: WorkerParameters,
    private val createBackup: CreateBackup,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        createBackup.toFolder(CreateBackup.Trigger.DAILY)
        Result.success()
    } catch (_: BackupError) {
        // The failure is already recorded for the Backups screen.
        if (runAttemptCount + 1 >= MAX_ATTEMPTS) Result.failure() else Result.retry()
    }
}
