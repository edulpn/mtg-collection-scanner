@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Makes a backup of the collection (spec §9): into the picked folder, where the newest [KEEP] are kept, or into one
 * document the user picked.
 */
class CreateBackup(
    private val archive: BackupArchive,
    private val folder: BackupFolder,
    private val documents: BackupDocuments,
    private val settings: BackupSettings,
    private val ledger: CollectionLedger,
    private val clock: Clock,
) {
    /** What asked for the backup. [IMPORT] is for imports of 50 or more rows (spec §9), which arrive in M4. */
    enum class Trigger { MANUAL, DAILY, IMPORT }

    sealed interface Outcome {
        data class Saved(val info: BackupInfo) : Outcome

        /** No folder is picked, so scheduled backups are off. */
        data object NoFolder : Outcome

        /** Nothing changed since the last backup, so the daily one was skipped. */
        data object NothingNew : Outcome
    }

    /**
     * Backs up into the picked folder. With no folder picked, a [Trigger.MANUAL] backup throws
     * [BackupError.NoFolder] and the others return [Outcome.NoFolder]. A failure is remembered in the settings, so
     * the Backups screen can show that the last backup failed, and is thrown as a [BackupError]. A collection that
     * can't be opened is such a failure for every trigger except [Trigger.MANUAL].
     */
    suspend fun toFolder(trigger: Trigger): Outcome = asBackupError("save the backup") {
        if (folder.name() == null) {
            if (trigger == Trigger.MANUAL) throw BackupError.NoFolder()
            return@asBackupError Outcome.NoFolder
        }
        try {
            val status = settings.read()
            val fingerprint = fingerprint(status.folder)
            // Ten identical daily backups would push every older, different one out of the folder.
            if (trigger == Trigger.DAILY && status.lastFingerprint == fingerprint) return@asBackupError Outcome.NothingNew
            // An unattended backup of a collection that can't be opened would push a good backup out of the folder.
            // A manual one is allowed: on the recovery screen it is how the damaged data gets saved.
            if (trigger != Trigger.MANUAL) ledger.current()
            val now = clock.now()
            val staged = archive.create(BackupNames.regular(now), now)
            try {
                folder.save(staged)
                prune()
            } finally {
                // Even when the caller was cancelled (a worker stopped mid-save), so no staged file is left behind.
                withContext(NonCancellable) { archive.discard(staged.name) }
            }
            settings.update { it.copy(lastBackupAt = now, lastFingerprint = fingerprint, lastError = null) }
            Outcome.Saved(staged.info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e as? BackupError ?: BackupError.Failed("save the backup", e)
            settings.update { it.copy(lastError = error.message) }
            throw error
        }
    }

    /** "Save a copy to…": writes one backup to the document the user just created with the system file picker. */
    suspend fun toDocument(document: String): BackupInfo = asBackupError("save the copy") {
        val now = clock.now()
        val staged = archive.create(BackupNames.copy(now), now)
        try {
            documents.export(staged, document)
        } finally {
            withContext(NonCancellable) { archive.discard(staged.name) }
        }
        staged.info
    }

    /**
     * Deletes the folder's own backups beyond the newest [KEEP]. Files it didn't name, and copies the user saved
     * there with "Save a copy to…", are left alone.
     */
    private suspend fun prune() {
        folder.list()
            .filter { BackupNames.isRegular(it.name) }
            .sortedByDescending { it.name }
            .drop(KEEP)
            .forEach { folder.delete(it) }
    }

    /**
     * The folder and the newest change in the log. It differs whenever the collection has changed, and whenever
     * another folder was picked: a new folder gets a backup even of an unchanged collection.
     */
    private suspend fun fingerprint(folderReference: String?): String =
        "$folderReference|${ledger.history(limit = 1).firstOrNull()?.id?.value ?: NO_CHANGES}"

    /** Whatever goes wrong, the caller gets a [BackupError] with a message it can show. */
    private suspend fun <T> asBackupError(what: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: BackupError) {
        throw e
    } catch (e: Exception) {
        throw BackupError.Failed(what, e)
    }

    companion object {
        /** Spec §9: the app keeps the last 10. */
        const val KEEP = 10
        private const val NO_CHANGES = "no-changes"
    }
}
