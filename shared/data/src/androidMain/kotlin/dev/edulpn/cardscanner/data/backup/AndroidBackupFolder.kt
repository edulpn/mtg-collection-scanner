package dev.edulpn.cardscanner.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.edulpn.cardscanner.domain.backup.BackupDocuments
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.sink
import okio.source
import okio.use
import java.io.IOException

/**
 * The backup folder and single backup documents through the Storage Access Framework (spec §4.1, §9). The folder is
 * a tree URI the user picked once; the app keeps a persisted permission to it. Files move between documents and
 * [directory], the app's own backup directory, because SQLite and the zip reader need real files.
 *
 * Google Drive offers single documents but not folders to this API, so Drive works with "Save a copy to…" and
 * "Restore from a file…", not as the backup folder.
 */
class AndroidBackupFolder(
    private val context: Context,
    private val settings: BackupSettings,
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val io: CoroutineDispatcher,
) : BackupFolder, BackupDocuments {
    private val resolver get() = context.contentResolver

    override suspend fun name(): String? = withContext(io) {
        val tree = tree() ?: return@withContext null
        // A folder that can't be reached right now is still the picked folder: it keeps a name, and using it fails.
        runCatching { displayName(folderDocument(tree)) }.getOrNull() ?: tree.lastPathSegment ?: tree.toString()
    }

    override suspend fun choose(reference: String) {
        inFolder { previous ->
            val picked = Uri.parse(reference)
            resolver.takePersistableUriPermission(picked, PERMISSIONS)
            settings.update { it.copy(folder = reference, lastError = null) }
            if (previous != null && previous != picked) {
                runCatching { resolver.releasePersistableUriPermission(previous, PERMISSIONS) }
            }
        }
    }

    override suspend fun list(): List<StoredBackup> = inFolder { tree ->
        if (tree == null) return@inFolder emptyList()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<StoredBackup>()
        resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE), null, null, null)
            ?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (!name.endsWith(BackupNames.EXTENSION)) continue
                    val document = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                    found += StoredBackup(document.toString(), name, if (cursor.isNull(2)) null else cursor.getLong(2))
                }
            }
            ?: throw IOException("The folder gave no listing.")
        found.sortedByDescending { it.name }
    }

    override suspend fun save(backup: StagedBackup) {
        inFolder { tree ->
            tree ?: throw BackupError.NoFolder()
            val created = DocumentsContract.createDocument(resolver, folderDocument(tree), MIME_TYPE, backup.name)
                ?: throw IOException("The folder refused a new file.")
            try {
                copyOut(backup.name, created)
            } catch (e: Exception) {
                // A half-written file has a backup's name: it would be listed, and counted among the newest 10.
                runCatching { DocumentsContract.deleteDocument(resolver, created) }
                throw e
            }
        }
    }

    override suspend fun fetch(backup: StoredBackup, stagedName: String) {
        inFolder { copyIn(Uri.parse(backup.id), stagedName) }
    }

    override suspend fun delete(backup: StoredBackup) {
        inFolder { DocumentsContract.deleteDocument(resolver, Uri.parse(backup.id)) }
    }

    override suspend fun export(backup: StagedBackup, document: String) {
        withContext(io) { copyOut(backup.name, Uri.parse(document)) }
    }

    override suspend fun import(document: String, stagedName: String) {
        withContext(io) { copyIn(Uri.parse(document), stagedName) }
    }

    private suspend fun tree(): Uri? = settings.read().folder?.let(Uri::parse)

    private fun folderDocument(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun displayName(document: Uri): String? =
        resolver.query(document, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun copyOut(stagedName: String, document: Uri) {
        // "wt" truncates. Plain "w" keeps the old bytes past the new end when the user picked an existing, larger
        // file to overwrite, and a zip is read from its end.
        val output = resolver.openOutputStream(document, "wt") ?: throw IOException("The file can't be written.")
        output.sink().buffer().use { sink -> fileSystem.source(directory / stagedName).use { sink.writeAll(it) } }
    }

    private fun copyIn(document: Uri, stagedName: String) {
        val input = resolver.openInputStream(document) ?: throw IOException("The file can't be read.")
        fileSystem.createDirectories(directory)
        input.source().use { source -> fileSystem.sink(directory / stagedName).buffer().use { it.writeAll(source) } }
    }

    /**
     * Runs a folder operation off the main thread. Document providers fail in their own ways (a revoked permission, a
     * removed SD card, a file deleted behind our back), so every failure here means the folder can't be used now.
     */
    private suspend fun <T> inFolder(block: suspend (Uri?) -> T): T = withContext(io) {
        try {
            block(tree())
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupError) {
            throw e
        } catch (e: Exception) {
            throw BackupError.FolderUnavailable(e)
        }
    }

    private companion object {
        const val MIME_TYPE = "application/octet-stream"
        const val PERMISSIONS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
