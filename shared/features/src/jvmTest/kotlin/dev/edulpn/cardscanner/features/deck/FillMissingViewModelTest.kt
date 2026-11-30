package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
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
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FillMissingViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val bolt = aPrinting(2, name = "Lightning Bolt")
    private val app = TestCollection(listOf(sol, bolt))
    private val deck = aDeck(1, name = "Atraxa")
    private val otherDeck = aDeck(2, name = "Elves")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = FillMissingViewModel(deck.id, app.ledger, app.fillMissing, app.lookup)

    private fun loaded(vm: FillMissingViewModel): FillMissingState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun suggestsTheBestFreeCopyAndListsCopiesInOtherDecks() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), ContainerCreated(otherDeck), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = bolt)))
        app.moveCopies(listOf(CopyId("copy-2")), otherDeck.id)
        app.slots.addMissing(deck.id, sol.oracleId)
        app.slots.addMissing(deck.id, bolt.oracleId)

        val vm = viewModel()
        advanceUntilIdle()

        val rows = loaded(vm).rows
        assertEquals(listOf("Sol Ring" to CopyId("copy-1"), "Lightning Bolt" to null), rows.map { it.name to it.chosen })
        assertTrue(rows[1].options.single().inAnotherDeck)
        assertEquals("Elves", rows[1].options.single().location.name)
    }

    @Test
    fun oneCopyFillsOneEntry() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), ContainerCreated(otherDeck), CopyAdded(aCopy(2, printing = bolt)))
        app.moveCopies(listOf(CopyId("copy-2")), otherDeck.id)
        app.slots.addMissing(deck.id, bolt.oracleId, count = 2)
        val vm = viewModel()
        advanceUntilIdle()
        val (first, second) = loaded(vm).rows.map { it.slot.id }

        vm.choose(first, CopyId("copy-2"))
        vm.choose(second, CopyId("copy-2"))

        assertEquals(listOf(null, CopyId("copy-2")), loaded(vm).rows.map { it.chosen })
    }

    @Test
    fun confirmFillsTheChosenEntriesInOneBatch() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol)))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = viewModel()
        advanceUntilIdle()
        val commitsBefore = app.store.commits
        var done = false

        vm.confirm { done = true }
        advanceUntilIdle()

        assertTrue(done)
        assertEquals(commitsBefore + 1, app.store.commits)
        assertEquals(CopyId("copy-1"), app.state().slotsOf(deck.id).single().copyId)
    }

    @Test
    fun confirmingWithNothingChosenAsksForAChoice() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol)))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = viewModel()
        advanceUntilIdle()

        vm.choose(loaded(vm).rows.single().slot.id, null)
        vm.confirm { }
        advanceUntilIdle()

        assertEquals("Choose at least one card to fill.", loaded(vm).message)
    }

    @Test
    fun aDeckWithNothingMissingIsEmpty() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }
}
