package dev.edulpn.cardscanner.features.changes

import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun loaded(vm: HistoryViewModel): HistoryState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun listsChangesNewestFirstAndRefreshesOnEachChange() = runTest(dispatcher) {
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        val vm = HistoryViewModel(ledger)
        runCurrent()
        assertEquals(listOf("First"), loaded(vm).batches.map { it.label })

        ledger.commit("Second") { listOf(CopyAdded(aCopy(2))) }
        runCurrent()

        assertEquals(listOf("Second", "First"), loaded(vm).batches.map { it.label })
    }

    @Test
    fun undoFromHistoryMarksTheChangeUndone() = runTest(dispatcher) {
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        val vm = HistoryViewModel(ledger)
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()

        val batches = loaded(vm).batches
        assertEquals(listOf("Undo: First", "First"), batches.map { it.label })
        assertEquals(BatchId("batch-2"), batches[1].undoneByBatchId)
    }

    @Test
    fun aRefusedUndoShowsWhyOnce() = runTest(dispatcher) {
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        ledger.undo(BatchId("batch-1"))
        val vm = HistoryViewModel(ledger)
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()
        assertEquals("Can't undo this: it was already undone.", loaded(vm).message)

        vm.messageShown()
        assertNull(loaded(vm).message)
    }

    @Test
    fun noChangesIsEmpty() = runTest(dispatcher) {
        val vm = HistoryViewModel(ledger)
        runCurrent()

        assertEquals(ViewState.Empty, vm.state.value)
    }
}
