package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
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
class DeckViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val bolt = aPrinting(2, name = "Lightning Bolt")
    private val app = TestCollection(listOf(sol, bolt))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Atraxa", format = FormatId.COMMANDER)

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = DeckViewModel(
        deck.id, app.ledger, app.lookup, app.checkDeck, app.containers, app.slots, app.moveCopies, app.returnToOrigin, app.dismantle,
    )

    private fun loaded(vm: DeckViewModel): DeckScreenState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun showsItsZonesWithMissingEntriesCountsAndWarnings() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, sol.oracleId, sol.id, zone = Zone.COMMANDER)
        app.slots.addMissing(deck.id, bolt.oracleId)
        app.addCopies(deck.id, listOf(AddCopies.Request(sol, Finish.NONFOIL, zone = Zone.COMMANDER)))

        val vm = viewModel()
        advanceUntilIdle()

        val state = loaded(vm)
        assertEquals(listOf(Zone.COMMANDER, Zone.MAIN), state.zones.map { it.zone })
        assertEquals(listOf("Sol Ring"), state.zones[0].rows.map { it.name })
        assertEquals(2, state.entryCount)
        assertEquals(1, state.missingCount)
        assertTrue(state.warnings.any { it is DeckWarning.DeckSize })
    }

    @Test
    fun returnSendsSelectedCardsBackAndLeavesTheirEntriesMissing() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol, containerId = binder.id)))
        app.moveCopies(listOf(CopyId("copy-1")), deck.id)
        val vm = viewModel()
        advanceUntilIdle()

        vm.toggle(app.state().slotsOf(deck.id).single().id)
        advanceUntilIdle()
        vm.returnSelected()
        advanceUntilIdle()

        assertEquals(binder.id, app.state().copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(1, loaded(vm).missingCount)
        assertEquals(emptySet(), loaded(vm).selected)
    }

    @Test
    fun selectingOnlyMissingEntriesHasNothingToMove() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), ContainerCreated(deck))
        app.slots.addMissing(deck.id, bolt.oracleId)
        val vm = viewModel()
        advanceUntilIdle()

        vm.toggle(app.state().slotsOf(deck.id).single().id)
        advanceUntilIdle()
        vm.moveSelected(binder.id, Zone.MAIN)
        advanceUntilIdle()

        assertEquals("Missing entries have no card to move or return.", loaded(vm).message)
    }

    @Test
    fun removingEntriesFromTheListDropsThem() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, bolt.oracleId, count = 2)
        val vm = viewModel()
        advanceUntilIdle()

        app.state().slotsOf(deck.id).forEach { vm.toggle(it.id) }
        advanceUntilIdle()
        vm.removeSelectedFromList()
        advanceUntilIdle()

        assertEquals(emptyList(), app.state().slotsOf(deck.id))
        assertEquals(0, loaded(vm).entryCount)
    }

    @Test
    fun dismantleSendsEveryCardBackAndKeepsTheListAsMissing() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder), ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)), CopyAdded(aCopy(2, printing = bolt, containerId = binder.id)),
        )
        app.moveCopies(listOf(CopyId("copy-1"), CopyId("copy-2")), deck.id)
        val vm = viewModel()
        advanceUntilIdle()

        vm.dismantle(destination = null)
        advanceUntilIdle()

        assertEquals(2, app.state().copiesIn(binder.id).size)
        assertEquals(emptyList(), app.state().copiesIn(deck.id))
        assertEquals(2, loaded(vm).missingCount)
    }

    @Test
    fun dismantlingADeckWithNoCardsSaysSo() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()

        vm.dismantle(destination = null)
        advanceUntilIdle()

        assertEquals("There are no cards in this deck to send back.", loaded(vm).message)
    }

    @Test
    fun settingsChangeTheFormatAndTheHome() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(listOf("Unsorted", "Binder"), loaded(vm).folders.map { it.container.name })

        vm.updateSettings(FormatId.PAUPER, binder.id)
        advanceUntilIdle()

        val updated = app.state().deck(deck.id)!!
        assertEquals(FormatId.PAUPER to binder.id, updated.format to updated.homeContainerId)
        assertEquals(FormatId.PAUPER, loaded(vm).deck.format)
    }

    @Test
    fun deletingTheDeckReportsBack() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()
        var deleted = false

        vm.delete { deleted = true }
        advanceUntilIdle()

        assertTrue(deleted)
        assertEquals(null, app.state().deck(deck.id))
    }
}
