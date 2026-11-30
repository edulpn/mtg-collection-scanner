@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Builds, reads and applies `.mtgbackup` files in the app's own backup directory (spec §9). Every file there is
 * known by its name.
 */
interface BackupArchive {
    /** Snapshots the stored collection, as it is on disk, into a new file called [name]. */
    suspend fun create(name: String, createdAt: Instant): StagedBackup

    /**
     * Reads the file called [name] and checks all of it: that it is a backup, its versions, its checksum, and that its
     * collection loads and keeps the model's rules. Throws [BackupError]; a backup it returns is safe to restore.
     */
    suspend fun open(name: String): StagedBackup

    /**
     * Replaces the stored collection with [backup]'s, all or nothing. Call it only inside
     * [dev.edulpn.cardscanner.domain.collection.CollectionLedger.reloadAfter], which keeps other writers out.
     */
    suspend fun restore(backup: StagedBackup)

    /** The before-restore copies kept on the phone, newest first. */
    suspend fun kept(): List<StoredBackup>

    /** Deletes the file called [name]. Does nothing when there is none. */
    suspend fun discard(name: String)
}

/** The folder the user picked for backups (spec §9), reached through the platform's document API. */
interface BackupFolder {
    /**
     * The picked folder's display name; null when no folder is picked. A picked folder that can't be reached right now
     * still has a name: using it is what fails, with [BackupError.FolderUnavailable].
     */
    suspend fun name(): String?

    /** Remembers the folder the platform's picker returned as [reference], and keeps access to it. */
    suspend fun choose(reference: String)

    /** The `.mtgbackup` files in the folder, newest name first. Empty when no folder is picked. */
    suspend fun list(): List<StoredBackup>

    /** Copies [backup] from the app's backup directory into the folder, under the same name. */
    suspend fun save(backup: StagedBackup)

    /** Copies [backup] from the folder into the app's backup directory as [stagedName]. */
    suspend fun fetch(backup: StoredBackup, stagedName: String)

    suspend fun delete(backup: StoredBackup)
}

/** Single documents the user picks with the system file picker: "Save a copy to…" and "Restore from a file…". */
interface BackupDocuments {
    /** Writes [backup] to the document the picker created as [document]. */
    suspend fun export(backup: StagedBackup, document: String)

    /** Copies the picked [document] into the app's backup directory as [stagedName]. */
    suspend fun import(document: String, stagedName: String)
}

interface BackupSettings {
    suspend fun read(): BackupStatus

    /** Applies [change] to the stored status and saves it, one update at a time. */
    suspend fun update(change: (BackupStatus) -> BackupStatus)
}
