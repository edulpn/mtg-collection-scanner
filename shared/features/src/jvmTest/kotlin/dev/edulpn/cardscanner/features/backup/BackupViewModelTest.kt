@file:OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.features.backup

import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class BackupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)

    private val oneCardInABinder = CollectionState.EMPTY.applyAll(listOf(ContainerCreated(aFolder(1)), CopyAdded(aCopy(1))))
    private val older = StoredBackup("folder:collection-20261101T000000Z.mtgbackup", "collection-20261101T000000Z.mtgbackup", null)

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = BackupViewModel(
        GetBackupOverview(backups.archive, backups.folder, backups.settings),
        backups.folder,
        CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
        RestoreBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
        clock,
    )

    private fun loaded(vm: BackupViewModel): BackupScreenState = (vm.state.value as ViewState.Loaded).value

    private fun seedFolder(problem: BackupError? = null) {
        backups.inFolder[older.name] = backups.content(oneCardInABinder, Instant.parse("2026-11-01T00:00:00Z"), problem)
    }

    @Test
    fun showsTheFolderAndItsBackups() = runTest(dispatcher) {
        seedFolder()

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals("Backups", loaded(vm).overview.folderName)
        assertEquals(listOf(older.name), loaded(vm).overview.inFolder.map { it.name })
        assertNull(loaded(vm).working)
        assertNull(loaded(vm).message)
    }

    @Test
    fun pickingAFolderRemembersItAndBackingOutChangesNothing() = runTest(dispatcher) {
        backups.folderName = null
        val vm = viewModel()
        advanceUntilIdle()

        vm.folderPicked(null)
        advanceUntilIdle()
        assertNull(loaded(vm).overview.folderName)

        vm.folderPicked("content://tree/cards")
        advanceUntilIdle()
        assertEquals("content://tree/cards", loaded(vm).overview.folderName)
    }

    @Test
    fun aFolderThatCannotBeTakenShowsAMessageInsteadOfCrashing() = runTest(dispatcher) {
        backups.folderName = null
        backups.folderFailure = SecurityException("no permission for this folder")
        val vm = viewModel()
        advanceUntilIdle()

        vm.folderPicked("content://tree/cards")
        advanceUntilIdle()

        assertEquals("That didn't work (no permission for this folder). Try again.", loaded(vm).message)
        assertNull(loaded(vm).overview.folderName)
        assertNull(loaded(vm).working)
    }

    @Test
    fun backUpNowSavesToTheFolderAndSaysSoOnce() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.backUpNow()
        assertEquals(BackupScreenState.Work.BACKING_UP, loaded(vm).working)
        vm.backUpNow() // a second tap while it runs does nothing
        advanceUntilIdle()

        assertEquals(listOf("collection-20261130T021500Z.mtgbackup"), loaded(vm).overview.inFolder.map { it.name })
        assertEquals(clock.now, loaded(vm).overview.lastBackupAt)
        assertEquals("Backup saved.", loaded(vm).message)
        assertNull(loaded(vm).working)

        vm.messageShown()
        assertNull(loaded(vm).message)
    }

    @Test
    fun aFailedBackupShowsWhatToDo() = runTest(dispatcher) {
        backups.folderFailure = BackupError.FolderUnavailable()
        val vm = viewModel()
        advanceUntilIdle()

        vm.backUpNow()
        advanceUntilIdle()

        assertEquals("The backup folder can't be reached. Pick it again.", loaded(vm).message)
        assertEquals("The backup folder can't be reached. Pick it again.", loaded(vm).overview.folderProblem)
    }

    @Test
    fun savingACopyWritesToThePickedFile() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("collection-copy-20261130T021500Z.mtgbackup", vm.newBackupName())

        vm.saveCopyTo(null)
        vm.saveCopyTo("content://drive/doc-1")
        advanceUntilIdle()

        assertEquals(setOf("content://drive/doc-1"), backups.picked.keys)
        assertEquals("Copy saved.", loaded(vm).message)
    }

    @Test
    fun aRestoreAsksFirstAndThenReplacesTheCollection() = runTest(dispatcher) {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val vm = viewModel()
        advanceUntilIdle()

        vm.restoreFrom(RestoreBackup.Source.InFolder(older))
        advanceUntilIdle()

        val pending = assertNotNull(loaded(vm).pendingRestore)
        assertEquals(1, pending.info.copies)
        assertEquals(2, ledger.current().copies.size) // nothing replaced yet

        vm.confirmRestore()
        advanceUntilIdle()

        assertEquals(oneCardInABinder, ledger.current())
        assertNull(loaded(vm).pendingRestore)
        assertEquals("Restored the backup from 2026-11-01 00:00 UTC: 1 card.", loaded(vm).message)
        assertEquals(listOf("before-restore-20261130T021500Z.mtgbackup"), loaded(vm).overview.onPhone.map { it.name })
    }

    @Test
    fun cancellingARestoreChangesNothingAndDropsTheCopiedFile() = runTest(dispatcher) {
        seedFolder()
        val vm = viewModel()
        advanceUntilIdle()
        vm.restoreFrom(RestoreBackup.Source.InFolder(older))
        advanceUntilIdle()

        vm.cancelRestore()
        advanceUntilIdle()

        assertNull(loaded(vm).pendingRestore)
        assertEquals(CollectionState.EMPTY, ledger.current())
        assertEquals(emptyMap(), backups.staged)
    }

    @Test
    fun aBackupThatFailsItsChecksIsNotOfferedForRestore() = runTest(dispatcher) {
        seedFolder(problem = BackupError.FromNewerVersion())
        val vm = viewModel()
        advanceUntilIdle()

        vm.restoreFrom(RestoreBackup.Source.InFolder(older))
        advanceUntilIdle()

        assertNull(loaded(vm).pendingRestore)
        assertEquals("This backup was made by a newer version of Card Scanner. Update the app, then restore it.", loaded(vm).message)
    }

    @Test
    fun aPickedFileIsCheckedLikeAnyOtherBackup() = runTest(dispatcher) {
        backups.picked["content://drive/doc-1"] = backups.content(oneCardInABinder, Instant.parse("2026-11-01T00:00:00Z"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.restoreFromFile(null)
        vm.restoreFromFile("content://drive/photo")
        advanceUntilIdle()
        assertEquals("That file isn't a Card Scanner backup.", loaded(vm).message)

        vm.restoreFromFile("content://drive/doc-1")
        advanceUntilIdle()
        assertNotNull(loaded(vm).pendingRestore)
    }
}
