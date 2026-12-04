package dev.edulpn.cardscanner.features.changes

import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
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

@OptIn(ExperimentalCoroutinesApi::class)
class UndoViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun shown(vm: UndoViewModel): Snack = (vm.state.value as ViewState.Loaded).value

    @Test
    fun eachChangeOffersUndo() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)

        ledger.commit("Add Sol Ring") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()

        assertEquals(Snack("Add Sol Ring", BatchId("batch-1")), shown(vm))
    }

    @Test
    fun undoRevertsTheChangeAndOffersRedo() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()

        assertEquals(CollectionState.EMPTY, ledger.current())
        assertEquals(Snack("Undo: Add Sol Ring", BatchId("batch-2")), shown(vm))
    }

    @Test
    fun aRefusedUndoExplainsWhy() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(aCopy(1))) }
        ledger.undo(BatchId("batch-1"))
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()

        assertEquals(Snack("Can't undo this: it was already undone.", batchId = null), shown(vm))
    }

    @Test
    fun dismissingClearsOnlyTheSnackThatWasShown() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()
        val first = shown(vm)
        ledger.commit("Second") { listOf(CopyAdded(aCopy(2))) }
        runCurrent()

        vm.dismissed(first)
        assertEquals("Second", shown(vm).text)

        vm.dismissed(shown(vm))
        assertEquals(ViewState.Empty, vm.state.value)
    }

    @Test
    fun whileMutedChangesMakeNoSnackAndTheOneShowingIsCleared() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        ledger.commit("Before") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()

        vm.mute(true)
        assertEquals(ViewState.Empty, vm.state.value)
        ledger.commit("During") { listOf(CopyAdded(aCopy(2))) }
        runCurrent()

        assertEquals(ViewState.Empty, vm.state.value)
    }

    @Test
    fun unmutingShowsNothingFromTheMutedTimeAndLaterChangesShowAgain() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        vm.mute(true)
        ledger.commit("During") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()

        vm.mute(false)
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)

        ledger.commit("After") { listOf(CopyAdded(aCopy(2))) }
        runCurrent()
        assertEquals("After", shown(vm).text)
    }

    @Test
    fun aSecondScanScreenOpeningBeforeTheFirstHasGoneKeepsItMuted() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        vm.mute(true) // the first screen
        vm.mute(true) // the next one opens while the first fades out
        vm.mute(false) // the first is gone

        ledger.commit("During") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)

        vm.mute(false)
        ledger.commit("After") { listOf(CopyAdded(aCopy(2))) }
        runCurrent()
        assertEquals("After", shown(vm).text)
    }
}
