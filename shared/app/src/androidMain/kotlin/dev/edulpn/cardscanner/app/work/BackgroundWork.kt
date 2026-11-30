package dev.edulpn.cardscanner.app.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.KoinApplication
import java.util.concurrent.TimeUnit

/** The app's two scheduled jobs. Scheduling again keeps each job's place in its period and updates its settings. */
object BackgroundWork {
    const val CARD_DATA_SYNC = "card-data-sync"
    const val DAILY_BACKUP = "daily-backup"

    /** Scryfall's bulk data changes about once a day and the freshness manifest every 6 hours (spec §7.4). */
    private const val SYNC_HOURS = 12L
    private const val BACKUP_HOURS = 24L

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        // Spec §7.3: an unmetered network, and charging or a good battery level.
        val sync = PeriodicWorkRequestBuilder<CardDataSyncWorker>(SYNC_HOURS, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build(),
            )
            // Not at install time: the first catalog download belongs to the app's first launch.
            .setInitialDelay(SYNC_HOURS, TimeUnit.HOURS)
            .build()
        manager.enqueueUniquePeriodicWork(CARD_DATA_SYNC, ExistingPeriodicWorkPolicy.UPDATE, sync)

        val backup = PeriodicWorkRequestBuilder<DailyBackupWorker>(BACKUP_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        manager.enqueueUniquePeriodicWork(DAILY_BACKUP, ExistingPeriodicWorkPolicy.UPDATE, backup)
    }
}

/**
 * Hands worker creation to Koin and schedules the jobs. Call inside `startKoin`, after `androidContext` and `modules`.
 * The app's manifest must remove WorkManager's default initializer, or WorkManager starts without Koin's factory.
 */
fun KoinApplication.startBackgroundWork() {
    workManagerFactory()
    BackgroundWork.schedule(koin.get<Context>())
}
