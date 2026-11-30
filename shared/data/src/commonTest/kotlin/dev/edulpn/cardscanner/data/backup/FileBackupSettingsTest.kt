@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import dev.edulpn.cardscanner.domain.backup.BackupStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class FileBackupSettingsTest {
    private val fileSystem = FakeFileSystem()
    private val file = "/data/backup/settings.json".toPath()

    private fun settings() = FileBackupSettings(fileSystem, file, Dispatchers.Unconfined)

    @Test
    fun withNoFileThereAreNoSettings() = runTest {
        assertEquals(BackupStatus(), settings().read())
    }

    @Test
    fun updatesAreSavedAndReadBackByALaterInstance() = runTest {
        val at = Instant.parse("2026-11-30T02:15:00Z")

        settings().update { it.copy(folder = "content://tree/backups") }
        settings().update { it.copy(lastBackupAt = at, lastFingerprint = "batch-9", lastError = "The folder can't be reached.") }

        assertEquals(
            BackupStatus("content://tree/backups", at, "batch-9", "The folder can't be reached."),
            settings().read(),
        )
        assertEquals(listOf(file), fileSystem.list(file.parent!!)) // no partial file left behind
    }

    @Test
    fun aFileThatCannotBeReadCountsAsNoSettings() = runTest {
        fileSystem.createDirectories(file.parent!!)
        fileSystem.write(file) { writeUtf8("{ this is not json") }
        assertEquals(BackupStatus(), settings().read())

        fileSystem.write(file) { writeUtf8("{\"lastBackupAt\": \"yesterday\"}") }
        assertEquals(BackupStatus(), settings().read())

        settings().update { it.copy(folder = "content://tree/new") }
        assertEquals("content://tree/new", settings().read().folder)
    }
}
