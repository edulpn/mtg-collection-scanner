@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** What a backup's `manifest.json` says about it (spec §9). */
data class BackupInfo(
    val formatVersion: Int,
    val schemaVersion: Long,
    val appVersion: String,
    val createdAt: Instant,
    val copies: Long,
    val containers: Long,
    val slots: Long,
    val batches: Long,
    /** SHA-256 of the `collection.db` inside the backup, in lowercase hex. */
    val sha256: String,
)

/** A `.mtgbackup` file in the app's own backup directory that has been read: [name] is its file name there. */
data class StagedBackup(val name: String, val info: BackupInfo)

/**
 * A backup file listed for the user. In the backup folder, [id] is the platform's reference to the file; for the
 * copies kept on the phone, it is the file name.
 */
data class StoredBackup(val id: String, val name: String, val sizeBytes: Long?) {
    /** When it was made, read from its name. Null for a file this app didn't name. */
    val createdAt: Instant? get() = BackupNames.createdAt(name)
}

/** The backup folder setting and the outcome of the last backup. Kept in a small file, not in `collection.db`. */
data class BackupStatus(
    /** The platform's reference to the picked folder; null when none is picked. */
    val folder: String? = null,
    val lastBackupAt: Instant? = null,
    /** What the collection looked like at the last backup, so an unchanged collection isn't backed up again. */
    val lastFingerprint: String? = null,
    val lastError: String? = null,
)

/** File names carry the time they were made, in UTC: `collection-20261130T021500Z.mtgbackup`. */
object BackupNames {
    const val EXTENSION = ".mtgbackup"
    const val REGULAR_PREFIX = "collection-"

    /** The copy of the collection taken just before a restore replaces it. */
    const val BEFORE_RESTORE_PREFIX = "before-restore-"

    /** A backup copied into the app to be read: from the folder or from a picked file. */
    const val INCOMING_PREFIX = "incoming-"

    /**
     * A copy the user saved with "Save a copy to…". It may land in the backup folder, where it is listed but never
     * pruned: only the folder's own backups rotate. It starts with [REGULAR_PREFIX], so it is checked first.
     */
    const val COPY_PREFIX = "collection-copy-"

    fun regular(at: Instant): String = REGULAR_PREFIX + stamp(at) + EXTENSION

    fun beforeRestore(at: Instant): String = BEFORE_RESTORE_PREFIX + stamp(at) + EXTENSION

    fun incoming(at: Instant): String = INCOMING_PREFIX + stamp(at) + EXTENSION

    fun copy(at: Instant): String = COPY_PREFIX + stamp(at) + EXTENSION

    /** One of the folder's own backups, which [CreateBackup] rotates. */
    fun isRegular(name: String): Boolean = name.startsWith(REGULAR_PREFIX) && !name.startsWith(COPY_PREFIX) && createdAt(name) != null

    fun createdAt(name: String): Instant? {
        val prefix = listOf(COPY_PREFIX, REGULAR_PREFIX, BEFORE_RESTORE_PREFIX, INCOMING_PREFIX).firstOrNull { name.startsWith(it) } ?: return null
        if (!name.endsWith(EXTENSION)) return null
        val stamp = name.substring(prefix.length, name.length - EXTENSION.length)
        if (stamp.length != STAMP_LENGTH) return null
        val iso = "${stamp.substring(0, 4)}-${stamp.substring(4, 6)}-${stamp.substring(6, 11)}:${stamp.substring(11, 13)}:${stamp.substring(13)}"
        return runCatching { Instant.parse(iso) }.getOrNull()
    }

    /** `2026-11-30T02:15:00.123Z` becomes `20261130T021500Z`: whole seconds, safe in a file name, sorts by time. */
    private fun stamp(at: Instant): String = at.toString().substring(0, 19).replace("-", "").replace(":", "") + "Z"

    private const val STAMP_LENGTH = 16
}

/** Why a backup or restore didn't happen. Each message says what to do next (spec §11.1). */
sealed class BackupError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotABackup : BackupError("That file isn't a Card Scanner backup.")

    class Damaged : BackupError("This backup is damaged, so it can't be restored. Try another backup.")

    class FromNewerVersion :
        BackupError("This backup was made by a newer version of Card Scanner. Update the app, then restore it.")

    /** The backup's own data doesn't load or breaks a rule of the collection model. */
    class Unreadable(reason: String) : BackupError("This backup can't be restored: $reason")

    class NoFolder : BackupError("Pick a backup folder first.")

    class FolderUnavailable(cause: Throwable? = null) :
        BackupError("The backup folder can't be reached. Pick it again.", cause)

    /** Anything else: [what] completes "Couldn't …". */
    class Failed(what: String, cause: Throwable) : BackupError("Couldn't $what: ${cause.message ?: "unknown error"}.", cause)
}
