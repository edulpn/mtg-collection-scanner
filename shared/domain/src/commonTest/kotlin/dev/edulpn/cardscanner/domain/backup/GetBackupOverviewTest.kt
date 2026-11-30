@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class GetBackupOverviewTest {
    private val backups = FakeBackups(InMemoryCollectionStore())
    private val overview = GetBackupOverview(backups.archive, backups.folder, backups.settings)
    private val at = Instant.parse("2026-11-30T02:15:00Z")
    private val file = backups.content(CollectionState.EMPTY, at)

    @Test
    fun listsThisAppsBackupsNewestFirstAndTheCopiesOnThePhone() = runTest {
        backups.inFolder["collection-20261129T021500Z.mtgbackup"] = file
        backups.inFolder["collection-20261130T021500Z.mtgbackup"] = file
        backups.inFolder["holiday.jpg"] = file
        backups.staged["before-restore-20261128T000000Z.mtgbackup"] = file
        backups.staged["incoming-20261130T000000Z.mtgbackup"] = file
        backups.status = backups.status.copy(lastBackupAt = at, lastError = "The last one failed.")

        val result = overview()

        assertEquals("Backups", result.folderName)
        assertEquals(
            listOf("collection-20261130T021500Z.mtgbackup", "collection-20261129T021500Z.mtgbackup"),
            result.inFolder.map { it.name },
        )
        assertEquals(listOf("before-restore-20261128T000000Z.mtgbackup"), result.onPhone.map { it.name })
        assertEquals(at, result.lastBackupAt)
        assertEquals("The last one failed.", result.lastError)
        assertNull(result.folderProblem)
    }

    @Test
    fun withNoFolderPickedThereIsNothingInIt() = runTest {
        backups.folderName = null

        val result = overview()

        assertNull(result.folderName)
        assertEquals(emptyList(), result.inFolder)
    }

    @Test
    fun aFolderThatCannotBeListedIsReportedNotThrown() = runTest {
        backups.folderFailure = IllegalStateException("permission revoked")

        val result = overview()

        assertEquals("The backup folder can't be reached. Pick it again.", result.folderProblem)
        assertEquals(emptyList(), result.inFolder)
    }
}
