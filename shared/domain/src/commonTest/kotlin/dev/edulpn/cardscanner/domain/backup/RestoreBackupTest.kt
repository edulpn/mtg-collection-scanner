@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.backup.RestoreBackup.Source
import dev.edulpn.cardscanner.domain.collection.CollectionError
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
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class RestoreBackupTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)
    private val restore = RestoreBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock)

    private val oneCard = CollectionState.EMPTY.applyAll(listOf(CopyAdded(aCopy(1))))
    private val inFolder = StoredBackup("folder:collection-20261101T000000Z.mtgbackup", "collection-20261101T000000Z.mtgbackup", null)

    private fun seedFolder(problem: BackupError? = null) {
        backups.inFolder[inFolder.name] = backups.content(oneCard, Instant.parse("2026-11-01T00:00:00Z"), problem)
    }

    @Test
    fun preparingChecksTheBackupAndChangesNothing() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()

        val prepared = restore.prepare(Source.InFolder(inFolder))

        assertEquals("incoming-20261130T021500Z.mtgbackup", prepared.name)
        assertEquals(1, prepared.info.copies)
        assertEquals(before, ledger.current())
        assertEquals(before, store.state)
    }

    @Test
    fun restoringReplacesTheCollectionAndPublishesIt() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()
        backups.status = backups.status.copy(lastFingerprint = "batch-1")
        val prepared = restore.prepare(Source.InFolder(inFolder))

        val info = restore.restore(prepared)

        assertEquals(1, info.copies)
        assertEquals(oneCard, ledger.state.value)
        assertEquals(oneCard, ledger.current())
        assertEquals(oneCard, store.state)
        // The collection as it was is kept on the phone; the copied-in file is gone.
        assertEquals(listOf("before-restore-20261130T021500Z.mtgbackup"), backups.staged.keys.toList())
        assertEquals(before, backups.staged.values.single().state)
        assertNull(backups.status.lastFingerprint)
    }

    @Test
    fun aRestoreCanBeTakenBackFromTheCopyOnThePhone() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()
        restore.restore(restore.prepare(Source.InFolder(inFolder)))
        clock.now += 1.hours

        val kept = backups.archive.kept().single()
        restore.restore(restore.prepare(Source.OnPhone(kept)))

        assertEquals(before, ledger.current())
        assertEquals(
            listOf("before-restore-20261130T021500Z.mtgbackup", "before-restore-20261130T031500Z.mtgbackup"),
            backups.staged.keys.sorted(),
        )
    }

    @Test
    fun onlyTheNewestFiveBeforeRestoreCopiesAreKept() = runTest {
        seedFolder()
        repeat(7) {
            restore.restore(restore.prepare(Source.InFolder(inFolder)))
            clock.now += 1.hours
        }

        assertEquals(
            (4..8).map { hour -> "before-restore-20261130T0${hour}1500Z.mtgbackup" }, // the two oldest, 02:15 and 03:15, are gone
            backups.staged.keys.sorted(),
        )
    }

    @Test
    fun aBackupThatFailsItsChecksIsRefusedAndRemoved() = runTest {
        seedFolder(problem = BackupError.Damaged())

        assertFailsWith<BackupError.Damaged> { restore.prepare(Source.InFolder(inFolder)) }

        assertEquals(emptyMap(), backups.staged)
        assertEquals(CollectionState.EMPTY, ledger.current())
    }

    @Test
    fun aPickedFileThatIsNotABackupIsRefused() = runTest {
        val error = assertFailsWith<BackupError.NotABackup> { restore.prepare(Source.Document("content://drive/photo")) }

        assertEquals("That file isn't a Card Scanner backup.", error.message)
        assertEquals(emptyMap(), backups.staged)
    }

    @Test
    fun aPickedBackupFileRestores() = runTest {
        backups.picked["content://drive/doc-1"] = backups.content(oneCard, Instant.parse("2026-11-01T00:00:00Z"))

        restore.restore(restore.prepare(Source.Document("content://drive/doc-1")))

        assertEquals(oneCard, ledger.current())
    }

    @Test
    fun nothingIsRestoredWhenTheCurrentCollectionCannotBeBackedUpFirst() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()
        val prepared = restore.prepare(Source.InFolder(inFolder))
        backups.failNextCreate = IllegalStateException("disk full")

        val error = assertFailsWith<BackupError.Failed> { restore.restore(prepared) }

        assertEquals("Couldn't restore the backup: disk full.", error.message)
        assertEquals(before, ledger.current())
        assertEquals(before, store.state)
        assertEquals(emptyMap(), backups.staged) // the copied-in backup doesn't linger after a failed restore
    }

    @Test
    fun aCollectionThatCannotBeOpenedCanStillBeReplaced() = runTest {
        seedFolder()
        store.failLoad = IllegalStateException("Unknown container kind: BOX")
        assertFailsWith<CollectionError.Unreadable> { ledger.current() }

        restore.restore(restore.prepare(Source.InFolder(inFolder)))

        assertEquals(oneCard, ledger.current())
    }

    @Test
    fun cancellingDropsTheCopiedInFileButNeverACopyKeptOnThePhone() = runTest {
        seedFolder()
        val prepared = restore.prepare(Source.InFolder(inFolder))
        restore.cancel(prepared)
        assertEquals(emptyMap(), backups.staged)

        restore.restore(restore.prepare(Source.InFolder(inFolder)))
        val kept = restore.prepare(Source.OnPhone(backups.archive.kept().single()))
        restore.cancel(kept)
        assertEquals(1, backups.staged.size)
    }
}
