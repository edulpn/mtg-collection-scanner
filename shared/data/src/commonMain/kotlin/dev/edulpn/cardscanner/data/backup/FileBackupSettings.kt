@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.BackupStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The backup folder setting and the last backup's outcome, in one small JSON file. It is not in `collection.db`
 * because a restore replaces everything in there, and the setting belongs to this phone, not to the collection.
 * A file that can't be read counts as no settings: the user picks the folder again.
 */
class FileBackupSettings(
    private val fileSystem: FileSystem,
    private val file: Path,
    private val io: CoroutineDispatcher,
) : BackupSettings {
    private val mutex = Mutex()

    override suspend fun read(): BackupStatus = mutex.withLock { withContext(io) { load() } }

    override suspend fun update(change: (BackupStatus) -> BackupStatus) {
        mutex.withLock { withContext(io) { save(change(load())) } }
    }

    private fun load(): BackupStatus {
        if (!fileSystem.exists(file)) return BackupStatus()
        return try {
            val dto = backupJson.decodeFromString(SettingsDto.serializer(), fileSystem.read(file) { readUtf8() })
            BackupStatus(dto.folder, dto.lastBackupAt?.let(Instant::parse), dto.lastFingerprint, dto.lastError)
        } catch (_: IllegalArgumentException) { // not our JSON, or a date that doesn't parse
            BackupStatus()
        } catch (_: IOException) {
            BackupStatus()
        }
    }

    private fun save(status: BackupStatus) {
        val dto = SettingsDto(status.folder, status.lastBackupAt?.toString(), status.lastFingerprint, status.lastError)
        file.parent?.let { fileSystem.createDirectories(it) }
        val partial = file.parent!! / (file.name + ".part")
        fileSystem.write(partial) { writeUtf8(backupJson.encodeToString(SettingsDto.serializer(), dto)) }
        fileSystem.atomicMove(partial, file)
    }

    @Serializable
    private data class SettingsDto(
        val folder: String? = null,
        val lastBackupAt: String? = null,
        val lastFingerprint: String? = null,
        val lastError: String? = null,
    )
}
