package dev.edulpn.cardscanner.features.backup

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The platform's document pickers (spec §4.1). The host app provides one to `App`. Each result is the platform's own
 * reference to what was picked (a content URI on Android), or null when the user backed out.
 */
interface FilePicker {
    /** Asks for the folder backups go to. */
    fun pickBackupFolder(onPicked: (String?) -> Unit)

    /** Asks for an existing backup file to restore. */
    fun pickBackupFile(onPicked: (String?) -> Unit)

    /** Asks where to save a new backup file, offering [suggestedName]. */
    fun createBackupFile(suggestedName: String, onPicked: (String?) -> Unit)
}

val LocalFilePicker = staticCompositionLocalOf<FilePicker> {
    error("No file picker: show screens inside the app shell, which provides one.")
}
