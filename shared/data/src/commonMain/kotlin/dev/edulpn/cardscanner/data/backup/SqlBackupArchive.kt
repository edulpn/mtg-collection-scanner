@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import app.cash.sqldelight.db.SqlDriver
import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.SqlCollectionStore
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.backup.BackupArchive
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupInfo
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.HashingSink
import okio.HashingSource
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.openZip
import okio.use
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * `.mtgbackup` files in [directory] (spec §9): a zip holding `collection.db`, a consistent snapshot taken with
 * `VACUUM INTO`, and `manifest.json`.
 *
 * A restore never swaps database files under the open connection. It extracts the backup's database, opens it by
 * path (which migrates an older schema), and copies its rows into the live database in one transaction.
 */
class SqlBackupArchive(
    /** The live `collection.db`: [driver] for `VACUUM INTO`, [database] for the restore's writes. */
    private val driver: SqlDriver,
    private val database: CollectionDatabase,
    private val drivers: CollectionDriverFactory,
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val appVersion: String,
    private val io: CoroutineDispatcher,
) : BackupArchive {

    override suspend fun create(name: String, createdAt: Instant): StagedBackup = withContext(io) {
        fileSystem.createDirectories(directory)
        val snapshot = file("$name.db")
        val partial = file("$name.part")
        deleteDatabase(snapshot)
        try {
            // VACUUM INTO refuses to overwrite a file and can't run in a transaction. The path is ours, never user text.
            driver.execute(null, "VACUUM INTO '${snapshot.toString().replace("'", "''")}'", 0)
            val counts = openDatabase(snapshot) { it.collectionQueries.run {
                CountsDto(countCopies().executeAsOne(), countContainers().executeAsOne(), countSlots().executeAsOne(), countBatches().executeAsOne())
            } }
            // Digest only now: opening the snapshot above may have touched its header.
            val digest = digest(snapshot)
            val info = BackupInfo(
                formatVersion = BACKUP_FORMAT_VERSION,
                schemaVersion = CollectionDatabase.Schema.version,
                appVersion = appVersion,
                createdAt = createdAt,
                copies = counts.copies,
                containers = counts.containers,
                slots = counts.slots,
                batches = counts.batches,
                sha256 = digest.sha256,
            )
            val manifest = backupJson.encodeToString(BackupManifestDto.serializer(), info.toDto()).encodeToByteArray()
            fileSystem.sink(partial).buffer().use { sink ->
                val zip = StoredZipWriter(sink)
                zip.entry(MANIFEST_ENTRY, manifest.size.toLong(), Crc32().apply { update(manifest) }.value, Buffer().write(manifest))
                fileSystem.source(snapshot).use { zip.entry(DATABASE_ENTRY, digest.size, digest.crc32, it) }
                zip.finish()
            }
            fileSystem.atomicMove(partial, file(name))
            StagedBackup(name, info)
        } finally {
            deleteDatabase(snapshot)
            fileSystem.delete(partial, mustExist = false)
        }
    }

    override suspend fun open(name: String): StagedBackup = withContext(io) {
        val info = readManifest(name)
        if (info.formatVersion > BACKUP_FORMAT_VERSION || info.schemaVersion > CollectionDatabase.Schema.version) {
            throw BackupError.FromNewerVersion()
        }
        withExtractedDatabase(name, info) { backup ->
            try {
                SqlCollectionStore(backup, io).load().checkInvariants()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw BackupError.Unreadable(e.message ?: "its data is damaged.")
            }
        }
        StagedBackup(name, info)
    }

    override suspend fun restore(backup: StagedBackup) = withContext(io) {
        withExtractedDatabase(backup.name, backup.info) { source ->
            val from = source.collectionQueries
            val to = database.collectionQueries
            database.transaction {
                to.deleteAllEvents()
                to.deleteAllBatches()
                to.deleteAllSlots()
                to.deleteAllCopies()
                to.deleteAllContainers()
                to.deleteAllMeta()
                to.deleteAllLocalizedPrintings()
                from.allContainers().executeAsList().forEach { to.insertContainer(it) }
                from.allCopies().executeAsList().forEach { to.insertCopy(it) }
                from.allSlots().executeAsList().forEach { to.insertSlot(it) }
                // One batch's events at a time, so a long change log is never all in memory.
                from.allBatches().executeAsList().forEach { batch ->
                    to.insertBatchRow(batch)
                    from.eventRowsOf(batch.id).executeAsList().forEach { to.insertEventRow(it) }
                }
                // The Scryfall migration checkpoint travels with the data it describes.
                from.allMeta().executeAsList().forEach { to.putMeta(it.meta_key, it.meta_value) }
                // Localized printings belong to the copies in the backup. A backup from before they existed has none.
                from.allLocalizedPrintings().executeAsList().forEach { to.putLocalizedPrinting(it) }
            }
        }
    }

    override suspend fun kept(): List<StoredBackup> = withContext(io) {
        if (!fileSystem.exists(directory)) return@withContext emptyList()
        fileSystem.list(directory)
            .filter { it.name.startsWith(BackupNames.BEFORE_RESTORE_PREFIX) && it.name.endsWith(BackupNames.EXTENSION) }
            .sortedByDescending { it.name }
            .map { StoredBackup(id = it.name, name = it.name, sizeBytes = fileSystem.metadataOrNull(it)?.size) }
    }

    override suspend fun discard(name: String) {
        withContext(io) {
            fileSystem.delete(file(name), mustExist = false)
            deleteDatabase(file("$name.db"))
            fileSystem.delete(file("$name.part"), mustExist = false)
        }
    }

    private fun readManifest(name: String): BackupInfo = try {
        val text = fileSystem.openZip(file(name)).read(MANIFEST_ENTRY.toPath()) { readUtf8() }
        backupJson.decodeFromString(BackupManifestDto.serializer(), text).toDomain()
    } catch (_: IOException) { // not a zip, or no manifest in it
        throw BackupError.NotABackup()
    } catch (_: IllegalArgumentException) { // not our manifest (SerializationException is one)
        throw BackupError.NotABackup()
    }

    /**
     * Extracts the backup's database next to it, checks it against the manifest's SHA-256, and runs [block] on it.
     * Opening it migrates an older schema in the extracted file. The extracted file is always deleted.
     */
    private suspend fun <T> withExtractedDatabase(name: String, info: BackupInfo, block: suspend (CollectionDatabase) -> T): T {
        val extracted = file("$name.db")
        deleteDatabase(extracted)
        try {
            val entry = try {
                fileSystem.openZip(file(name)).source(DATABASE_ENTRY.toPath())
            } catch (_: IOException) { // not a zip any more, or no database in it
                throw BackupError.NotABackup()
            }
            // A failure while copying (a full disk, say) is not "not a backup": it goes to the caller as it is.
            val sha256 = entry.use { source ->
                val hashing = HashingSink.sha256(fileSystem.sink(extracted))
                hashing.buffer().use { it.writeAll(source) }
                hashing.hash.hex()
            }
            if (sha256 != info.sha256) throw BackupError.Damaged()
            return openDatabase(extracted) { block(it) }
        } finally {
            deleteDatabase(extracted)
        }
    }

    private inline fun <T> openDatabase(path: Path, block: (CollectionDatabase) -> T): T {
        val opened = try {
            drivers.open(path)
        } catch (e: Exception) {
            throw BackupError.Unreadable(e.message ?: "its database can't be opened.")
        }
        try {
            return block(CollectionDatabase(opened))
        } finally {
            opened.close()
        }
    }

    private class Digest(val size: Long, val crc32: Long, val sha256: String)

    /** One pass over [path] for everything the zip entry and the manifest need. */
    private fun digest(path: Path): Digest {
        val crc = Crc32()
        var size = 0L
        val hashing = HashingSource.sha256(fileSystem.source(path))
        hashing.buffer().use { source ->
            val chunk = ByteArray(CHUNK_BYTES)
            while (true) {
                val read = source.read(chunk)
                if (read == -1) break
                crc.update(chunk, 0, read)
                size += read
            }
        }
        return Digest(size, crc.value, hashing.hash.hex())
    }

    /** Deletes a database file and the `-wal`, `-shm` and `-journal` files SQLite may leave beside it. */
    private fun deleteDatabase(path: Path) {
        fileSystem.delete(path, mustExist = false)
        SIDECAR_SUFFIXES.forEach { fileSystem.delete(file(path.name + it), mustExist = false) }
    }

    /** A file directly inside [directory]. Names come from [BackupNames], never from user text. */
    private fun file(name: String): Path {
        require('/' !in name && '\\' !in name && name != "..") { "Not a file name: $name" }
        return directory / name
    }

    private companion object {
        const val CHUNK_BYTES = 64 * 1024
        val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
    }
}
