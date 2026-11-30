@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.backup.BackupArchive
import dev.edulpn.cardscanner.domain.backup.BackupDocuments
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.backup.BackupInfo
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.BackupStatus
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import dev.edulpn.cardscanner.domain.collection.CollectionState
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Every backup port in memory, over one [InMemoryCollectionStore]. A backup file is the state it was made from, so a
 * restore puts exactly that state back. Tests read and seed [staged], [inFolder] and [picked] directly.
 */
class FakeBackups(private val store: InMemoryCollectionStore) {
    /** One backup file. A [problem] makes [BackupArchive.open] refuse it. */
    data class Content(val info: BackupInfo, val state: CollectionState, val problem: BackupError? = null)

    /** The app's own backup directory, by file name. */
    val staged = linkedMapOf<String, Content>()

    /** The picked folder, by file name. */
    val inFolder = linkedMapOf<String, Content>()

    /** Documents picked one at a time, by reference. Exports land here too. */
    val picked = mutableMapOf<String, Content>()

    /** Null when no folder is picked. */
    var folderName: String? = "Backups"
    var status = BackupStatus()

    /** When set, the next [BackupArchive.create] throws it. */
    var failNextCreate: Exception? = null

    /** While set, every folder call except [BackupFolder.name] throws it. */
    var folderFailure: Exception? = null

    fun content(state: CollectionState, createdAt: Instant, problem: BackupError? = null) = Content(
        BackupInfo(
            formatVersion = 1,
            schemaVersion = 1,
            appVersion = "test",
            createdAt = createdAt,
            copies = state.copies.size.toLong(),
            containers = state.containers.size.toLong(),
            slots = state.slots.size.toLong(),
            batches = 0,
            sha256 = "sha-of-${state.copies.size}-copies",
        ),
        state,
        problem,
    )

    val archive: BackupArchive = object : BackupArchive {
        override suspend fun create(name: String, createdAt: Instant): StagedBackup {
            failNextCreate?.let {
                failNextCreate = null
                throw it
            }
            val made = content(store.state, createdAt)
            staged[name] = made
            return StagedBackup(name, made.info)
        }

        override suspend fun open(name: String): StagedBackup {
            val file = staged[name] ?: throw BackupError.NotABackup()
            file.problem?.let { throw it }
            return StagedBackup(name, file.info)
        }

        override suspend fun restore(backup: StagedBackup) = store.replaceWith(staged.getValue(backup.name).state)

        override suspend fun kept(): List<StoredBackup> =
            staged.keys.filter { it.startsWith(BackupNames.BEFORE_RESTORE_PREFIX) }.sortedDescending().map { StoredBackup(it, it, null) }

        override suspend fun discard(name: String) {
            staged.remove(name)
        }
    }

    val folder: BackupFolder = object : BackupFolder {
        override suspend fun name(): String? = folderName

        override suspend fun choose(reference: String) {
            folderFailure?.let { throw it }
            folderName = reference
            status = status.copy(folder = reference)
        }

        override suspend fun list(): List<StoredBackup> {
            folderFailure?.let { throw it }
            if (folderName == null) return emptyList()
            return inFolder.keys.sortedDescending().map { StoredBackup("folder:$it", it, null) }
        }

        override suspend fun save(backup: StagedBackup) {
            folderFailure?.let { throw it }
            inFolder[backup.name] = staged.getValue(backup.name)
        }

        override suspend fun fetch(backup: StoredBackup, stagedName: String) {
            folderFailure?.let { throw it }
            staged[stagedName] = inFolder.getValue(backup.name)
        }

        override suspend fun delete(backup: StoredBackup) {
            folderFailure?.let { throw it }
            inFolder.remove(backup.name)
        }
    }

    val documents: BackupDocuments = object : BackupDocuments {
        override suspend fun export(backup: StagedBackup, document: String) {
            picked[document] = staged.getValue(backup.name)
        }

        override suspend fun import(document: String, stagedName: String) {
            staged[stagedName] = picked[document] ?: throw BackupError.NotABackup()
        }
    }

    val settings: BackupSettings = object : BackupSettings {
        override suspend fun read(): BackupStatus = status

        override suspend fun update(change: (BackupStatus) -> BackupStatus) {
            status = change(status)
        }
    }
}
