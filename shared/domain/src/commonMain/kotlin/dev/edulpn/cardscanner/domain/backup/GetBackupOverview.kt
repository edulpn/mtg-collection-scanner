@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlinx.coroutines.CancellationException
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Everything the Backups screen lists. */
data class BackupOverview(
    /** Null when no folder is picked. */
    val folderName: String?,
    /** This app's backups in the folder, newest first. */
    val inFolder: List<StoredBackup>,
    /** The before-restore copies kept on the phone, newest first. */
    val onPhone: List<StoredBackup>,
    val lastBackupAt: Instant?,
    val lastError: String?,
    /** Set when a folder is picked but couldn't be listed. */
    val folderProblem: String? = null,
)

class GetBackupOverview(
    private val archive: BackupArchive,
    private val folder: BackupFolder,
    private val settings: BackupSettings,
) {
    suspend operator fun invoke(): BackupOverview {
        val status = settings.read()
        val name = folder.name()
        var problem: String? = null
        val inFolder = try {
            folder.list().filter { it.createdAt != null }.sortedByDescending { it.name }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = (e as? BackupError ?: BackupError.FolderUnavailable(e)).message
            emptyList()
        }
        return BackupOverview(name, inFolder, archive.kept(), status.lastBackupAt, status.lastError, problem)
    }
}
