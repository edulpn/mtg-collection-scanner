@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.backup.CreateBackup.Outcome
import dev.edulpn.cardscanner.domain.backup.CreateBackup.Trigger
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CreateBackupTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)
    private val create = CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock)

    @Test
    fun aBackupLandsInTheFolderAndTheStagedFileIsRemoved() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }

        val outcome = create.toFolder(Trigger.MANUAL)

        val info = assertIs<Outcome.Saved>(outcome).info
        assertEquals(1, info.copies)
        assertEquals(listOf("collection-20261130T021500Z.mtgbackup"), backups.inFolder.keys.toList())
        assertEquals(store.state, backups.inFolder.values.single().state)
        assertEquals(emptyMap(), backups.staged)
        assertEquals(clock.now, backups.status.lastBackupAt)
        assertNull(backups.status.lastError)
    }

    @Test
    fun onlyTheNewestTenOfThisAppsBackupsAreKept() = runTest {
        backups.inFolder["holiday.jpg"] = backups.content(CollectionState.EMPTY, clock.now)
        backups.inFolder["before-restore-20200101T000000Z.mtgbackup"] = backups.content(CollectionState.EMPTY, clock.now)
        repeat(12) {
            create.toFolder(Trigger.MANUAL)
            clock.now += 1.days
        }

        val ours = backups.inFolder.keys.filter { it.startsWith("collection-") }.sorted()
        assertEquals(10, ours.size)
        assertEquals("collection-20261202T021500Z.mtgbackup", ours.first()) // the two oldest are gone
        assertEquals("collection-20261211T021500Z.mtgbackup", ours.last())
        assertEquals(12, backups.inFolder.size) // files this app didn't name are left alone
    }

    @Test
    fun aCopySavedIntoTheFolderIsNeverPruned() = runTest {
        val copy = BackupNames.copy(clock.now)
        backups.inFolder[copy] = backups.content(CollectionState.EMPTY, clock.now)
        repeat(12) {
            clock.now += 1.days
            create.toFolder(Trigger.MANUAL)
        }

        assertEquals(10, backups.inFolder.keys.count { it.startsWith("collection-2") })
        assertTrue(copy in backups.inFolder) // the user saved it on purpose; only daily and manual backups rotate
    }

    @Test
    fun theDailyBackupIsSkippedWhenNothingChangedSinceTheLastOne() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        clock.now += 1.days

        assertEquals(Outcome.NothingNew, create.toFolder(Trigger.DAILY))
        assertEquals(1, backups.inFolder.size)

        ledger.commit("Add another") { listOf(CopyAdded(aCopy(2))) }
        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        assertEquals(2, backups.inFolder.size)
    }

    @Test
    fun pickingAnotherFolderMakesTheNextDailyBackupRun() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        clock.now += 1.days
        backups.inFolder.clear() // the new folder starts empty

        backups.folder.choose("content://tree/another")

        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        assertEquals(1, backups.inFolder.size)
        assertEquals(Outcome.NothingNew, create.toFolder(Trigger.DAILY))
    }

    @Test
    fun aManualBackupRunsEvenWhenNothingChanged() = runTest {
        create.toFolder(Trigger.MANUAL)
        clock.now += 1.days

        assertIs<Outcome.Saved>(create.toFolder(Trigger.MANUAL))
        assertEquals(2, backups.inFolder.size)
    }

    @Test
    fun withNoFolderScheduledBackupsAreOffAndAManualOneSaysWhatToDo() = runTest {
        backups.folderName = null

        assertEquals(Outcome.NoFolder, create.toFolder(Trigger.DAILY))
        assertEquals(Outcome.NoFolder, create.toFolder(Trigger.IMPORT))
        val error = assertFailsWith<BackupError.NoFolder> { create.toFolder(Trigger.MANUAL) }
        assertEquals("Pick a backup folder first.", error.message)
        assertEquals(emptyMap(), backups.staged)
    }

    @Test
    fun aFailedBackupIsRememberedAndLeavesNoStagedFile() = runTest {
        backups.folderFailure = BackupError.FolderUnavailable()

        assertFailsWith<BackupError.FolderUnavailable> { create.toFolder(Trigger.DAILY) }

        assertEquals("The backup folder can't be reached. Pick it again.", backups.status.lastError)
        assertNull(backups.status.lastBackupAt)
        assertEquals(emptyMap(), backups.staged)

        backups.folderFailure = null
        create.toFolder(Trigger.DAILY)
        assertNull(backups.status.lastError)
    }

    @Test
    fun anUnexpectedFailureBecomesABackupError() = runTest {
        backups.failNextCreate = IllegalStateException("disk full")

        val error = assertFailsWith<BackupError.Failed> { create.toFolder(Trigger.MANUAL) }

        assertEquals("Couldn't save the backup: disk full.", error.message)
        assertEquals(error.message, backups.status.lastError)
    }

    @Test
    fun aCopyGoesToThePickedDocumentWithoutTouchingTheFolder() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        backups.folderName = null

        val info = create.toDocument("content://drive/doc-1")

        assertEquals(1, info.copies)
        assertEquals(store.state, backups.picked.getValue("content://drive/doc-1").state)
        assertEquals(emptyMap(), backups.staged)
        assertEquals(emptyMap(), backups.inFolder)
        assertNull(backups.status.lastBackupAt)
    }

    @Test
    fun onlyAManualBackupSavesACollectionThatCannotBeOpened() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        val unopened = CollectionLedger(store, clock, SequentialIds("other"))
        val create = CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, unopened, clock)
        store.failLoad = IllegalStateException("Unknown container kind: BOX")

        val error = assertFailsWith<BackupError.Failed> { create.toFolder(Trigger.DAILY) }

        assertEquals("Couldn't save the backup: The collection couldn't be opened: Unknown container kind: BOX.", error.message)
        assertEquals(emptyMap(), backups.inFolder)
        assertEquals(error.message, backups.status.lastError)

        assertIs<Outcome.Saved>(create.toFolder(Trigger.MANUAL))
        assertEquals(1, backups.inFolder.size)
    }
}
