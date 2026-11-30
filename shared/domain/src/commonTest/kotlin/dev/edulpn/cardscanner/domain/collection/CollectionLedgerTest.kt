package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aFolder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CollectionLedgerTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val binder = aFolder(1)
    private val sol = aCopy(1)

    @Test
    fun aCommitIsPersistedThenPublished() = runTest {
        val batch = ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }!!

        assertEquals(BatchId("batch-1"), batch.id)
        assertEquals(clock.now, batch.createdAt)
        assertEquals(listOf(sol), ledger.current().copiesIn(ContainerId.UNSORTED))
        assertEquals(store.state, ledger.state.value)
        assertEquals(listOf("Add Sol Ring"), ledger.history().map { it.label })
    }

    @Test
    fun aPlanWithNoEventsWritesNothing() = runTest {
        assertNull(ledger.commit("Nothing") { emptyList() })
        assertEquals(0, store.commits)
    }

    @Test
    fun aRuleBreakingPlanChangesNothing() = runTest {
        val stray = aCopy(2, containerId = binder.id)
        assertFailsWith<CollectionError.InvalidOperation> { ledger.commit("Bad") { listOf(CopyAdded(stray)) } }
        assertEquals(0, store.commits)
        assertEquals(CollectionState.EMPTY, ledger.current())
    }

    @Test
    fun aFailedWriteChangesNothing() = runTest {
        store.failNextCommit = IllegalStateException("disk full")
        assertFailsWith<IllegalStateException> { ledger.commit("Add") { listOf(CopyAdded(sol)) } }
        assertEquals(CollectionState.EMPTY, ledger.current())
        assertEquals(CollectionState.EMPTY, store.state)
    }

    @Test
    fun undoRestoresThePreviousStateAsANewBatch() = runTest {
        ledger.commit("Create binder") { listOf(ContainerCreated(binder)) }
        val before = ledger.current()
        val move = ledger.commit("Add and file") {
            listOf(
                CopyAdded(sol),
                CopyMoved(sol.id, ContainerId.UNSORTED, binder.id, originBefore = null, originAfter = ContainerId.UNSORTED),
            )
        }!!

        val undo = ledger.undo(move.id)

        assertEquals(before, ledger.current())
        assertEquals(move.id, undo.undoesBatchId)
        assertEquals("Undo: Add and file", undo.label)
        val history = ledger.history()
        assertEquals(listOf(undo.id, move.id, BatchId("batch-1")), history.map { it.id })
        assertEquals(undo.id, history[1].undoneByBatchId)
    }

    @Test
    fun aBatchCanOnlyBeUndoneOnce() = runTest {
        val add = ledger.commit("Add") { listOf(CopyAdded(sol)) }!!
        ledger.undo(add.id)
        assertFailsWith<CollectionError.UndoConflict> { ledger.undo(add.id) }
    }

    @Test
    fun undoIsRefusedWhenALaterBatchDependsOnIt() = runTest {
        ledger.commit("Create binder") { listOf(ContainerCreated(binder)) }
        val add = ledger.commit("Add") { listOf(CopyAdded(sol)) }!!
        ledger.commit("File") { listOf(CopyMoved(sol.id, ContainerId.UNSORTED, binder.id, null, ContainerId.UNSORTED)) }
        val stateBefore = ledger.current()

        assertFailsWith<CollectionError.UndoConflict> { ledger.undo(add.id) }
        assertEquals(stateBefore, ledger.current())
    }

    @Test
    fun undoingAnUndoRedoesTheChange() = runTest {
        val add = ledger.commit("Add") { listOf(CopyAdded(sol)) }!!
        val after = ledger.current()
        val undo = ledger.undo(add.id)
        ledger.undo(undo.id)
        assertEquals(after, ledger.current())
    }

    @Test
    fun anUnknownBatchCantBeUndone() = runTest {
        assertFailsWith<CollectionError.NotFound> { ledger.undo(BatchId("nope")) }
    }

    @Test
    fun aCommitCancelledAfterItWasSavedIsStillPublished() = runTest {
        val saved = CompletableDeferred<Unit>()
        store.afterSave = saved
        val job = launch { ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) } }
        runCurrent() // the batch is saved and the store is still returning
        job.cancel()
        saved.complete(Unit)
        job.join()

        assertEquals(1, store.commits)
        assertEquals(store.state, ledger.current())
    }

    @Test
    fun committedBatchesArePublishedInOrder() = runTest {
        val seen = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { ledger.committed.collect { seen += it.label } }

        val add = ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }!!
        ledger.undo(add.id)
        runCurrent()
        job.cancel()

        assertEquals(listOf("Add Sol Ring", "Undo: Add Sol Ring"), seen)
    }

    @Test
    fun undoingAnUndoIsARedo() = runTest {
        val add = ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }!!
        val undo = ledger.undo(add.id)
        val redo = ledger.undo(undo.id)

        assertEquals("Redo: Add Sol Ring", redo.label)
        assertEquals("Undo: Add Sol Ring", ledger.undo(redo.id).label)
    }
}
