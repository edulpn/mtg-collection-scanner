@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Restores a backup in two steps (spec §9), so the user confirms with the backup's details in front of them:
 * [prepare] brings the file into the app and checks all of it; [restore] backs up the current collection on the
 * phone and then replaces it. It works even when the current collection can't be opened.
 */
class RestoreBackup(
    private val archive: BackupArchive,
    private val folder: BackupFolder,
    private val documents: BackupDocuments,
    private val settings: BackupSettings,
    private val ledger: CollectionLedger,
    private val clock: Clock,
) {
    sealed interface Source {
        /** A backup listed from the picked folder. */
        data class InFolder(val backup: StoredBackup) : Source

        /** A before-restore copy kept on the phone. */
        data class OnPhone(val backup: StoredBackup) : Source

        /** A file picked with the system file picker. */
        data class Document(val reference: String) : Source
    }

    /** Throws [BackupError] when the backup can't be fetched or fails a check. Nothing is changed. */
    suspend fun prepare(source: Source): StagedBackup = wrapping("read the backup") {
        when (source) {
            is Source.OnPhone -> archive.open(source.backup.name)
            is Source.InFolder -> incoming { name -> folder.fetch(source.backup, name) }
            is Source.Document -> incoming { name -> documents.import(source.reference, name) }
        }
    }

    /**
     * Replaces the collection with [backup]'s and publishes it, after taking a before-restore copy of the current
     * one. If that copy can't be made, nothing is restored. The newest [KEEP_BEFORE_RESTORE] copies are kept.
     * Whether it works or not, a backup that was copied in to be read is removed afterwards.
     */
    suspend fun restore(backup: StagedBackup): BackupInfo = wrapping("restore the backup") {
        try {
            // Both steps hold the ledger's lock, so no change can land between the copy and the replacement and be
            // missing from both.
            ledger.reloadAfter {
                val now = clock.now()
                archive.create(BackupNames.beforeRestore(now), now)
                archive.restore(backup)
            }
            archive.kept().drop(KEEP_BEFORE_RESTORE).forEach { archive.discard(it.name) }
            // The next daily backup must run even if the restored log ends in the change that was last backed up.
            settings.update { it.copy(lastFingerprint = null) }
            backup.info
        } finally {
            withContext(NonCancellable) { discardIncoming(backup) }
        }
    }

    /** Drops a prepared backup the user decided not to restore. */
    suspend fun cancel(backup: StagedBackup) = discardIncoming(backup)

    private suspend fun incoming(copyIn: suspend (String) -> Unit): StagedBackup {
        val name = BackupNames.incoming(clock.now())
        try {
            copyIn(name)
            return archive.open(name)
        } catch (e: Exception) {
            withContext(NonCancellable) { archive.discard(name) }
            throw e
        }
    }

    /** Before-restore copies stay; anything copied in to be read is temporary. */
    private suspend fun discardIncoming(backup: StagedBackup) {
        if (backup.name.startsWith(BackupNames.INCOMING_PREFIX)) archive.discard(backup.name)
    }

    private suspend fun <T> wrapping(what: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: BackupError) {
        throw e
    } catch (e: Exception) {
        throw BackupError.Failed(what, e)
    }

    companion object {
        /**
         * Enough that trying several backups in a row doesn't push out the copy of the collection the user started
         * with.
         */
        const val KEEP_BEFORE_RESTORE = 5
    }
}
