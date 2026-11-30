package dev.edulpn.cardscanner

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import dev.edulpn.cardscanner.features.backup.FilePicker

/**
 * The Storage Access Framework's pickers behind [FilePicker] (spec §4.1). Results are content URIs as strings.
 * One picker is open at a time, so one pending callback is enough. If Android recreates the activity while a picker
 * is open, the callback is gone and the result is dropped: the user picks again.
 */
class ActivityFilePicker(activity: ComponentActivity) : FilePicker {
    private var pending: ((String?) -> Unit)? = null

    private val folder = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { deliver(it) }
    private val existingFile = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { deliver(it) }
    private val newFile = activity.registerForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)) { deliver(it) }

    override fun pickBackupFolder(onPicked: (String?) -> Unit) {
        pending = onPicked
        folder.launch(null)
    }

    override fun pickBackupFile(onPicked: (String?) -> Unit) {
        pending = onPicked
        // Document providers don't know the .mtgbackup extension, so no type filter would match it.
        existingFile.launch(arrayOf("*/*"))
    }

    override fun createBackupFile(suggestedName: String, onPicked: (String?) -> Unit) {
        pending = onPicked
        newFile.launch(suggestedName)
    }

    private fun deliver(uri: Uri?) {
        val callback = pending
        pending = null
        callback?.invoke(uri?.toString())
    }

    private companion object {
        const val BACKUP_MIME_TYPE = "application/octet-stream"
    }
}
