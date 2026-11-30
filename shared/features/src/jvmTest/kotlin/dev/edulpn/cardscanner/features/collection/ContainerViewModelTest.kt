package dev.edulpn.cardscanner.features.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ContainerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val bolt = aPrinting(2, name = "Lightning Bolt")
    private val app = TestCollection(listOf(sol, bolt))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Atraxa")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(id: ContainerId = ContainerId.UNSORTED) = ContainerViewModel(
        id, app.ledger, app.lookup, app.needsAttention, app.containers, app.moveCopies, app.returnToOrigin, app.removeCopies,
    )

    private fun loaded(vm: ContainerViewModel): ContainerScreenState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun theHomeListsTopLevelFoldersAndDecksThenTheCardsInUnsorted() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder), ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = sol)), CopyAdded(aCopy(3, printing = bolt)),
        )

        val vm = viewModel()
        advanceUntilIdle()

        val state = loaded(vm)
        assertTrue(state.isHome)
        assertEquals(listOf("Atraxa", "Binder"), state.children.map { it.container.name })
        assertEquals(listOf("Lightning Bolt" to 1, "Sol Ring" to 2), state.groups.map { it.name to it.count })
        assertEquals(listOf("Atraxa", "Binder"), state.moveTargets.map { it.container.name })
    }

    @Test
    fun movingASelectedCardMovesEveryCopyOfItInOneBatch() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = sol)), CopyAdded(aCopy(3, printing = bolt)))
        val vm = viewModel()
        advanceUntilIdle()

        vm.toggle(sol.oracleId)
        advanceUntilIdle()
        assertEquals(listOf(CopyId("copy-1"), CopyId("copy-2")), loaded(vm).selectedCopies)
        val commitsBefore = app.store.commits
        vm.moveSelected(binder.id, Zone.MAIN)
        advanceUntilIdle()

        assertEquals(commitsBefore + 1, app.store.commits)
        assertEquals(2, app.state().copiesIn(binder.id).size)
        assertEquals(listOf("Lightning Bolt"), loaded(vm).groups.map { it.name })
        assertEquals(emptySet(), loaded(vm).selected)
    }

    @Test
    fun returnSendsCardsBackAndSaysSoWhenThereIsNowhereToGo() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = bolt)))
        app.moveCopies(listOf(CopyId("copy-1")), binder.id)
        val inBinder = viewModel(binder.id)
        advanceUntilIdle()

        inBinder.toggle(sol.oracleId)
        advanceUntilIdle()
        inBinder.returnSelected()
        advanceUntilIdle()
        assertEquals(ContainerId.UNSORTED, app.state().copies.getValue(CopyId("copy-1")).containerId)

        val home = viewModel()
        advanceUntilIdle()
        home.toggle(bolt.oracleId) // created in Unsorted, so it has no origin
        advanceUntilIdle()
        home.returnSelected()
        advanceUntilIdle()
        assertEquals("These cards have nowhere to return to.", loaded(home).message)

        home.messageShown()
        advanceUntilIdle()
        assertNull(loaded(home).message)
    }

    @Test
    fun aFolderListsWhatIsInsideAndCreatesNewFoldersAndDecksThere() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(binder.id)
        advanceUntilIdle()

        vm.createFolder("Rares")
        vm.createDeck("Pauper elves", FormatId.PAUPER)
        advanceUntilIdle()

        assertEquals(listOf("Pauper elves", "Rares"), loaded(vm).children.map { it.container.name })
        assertTrue(app.state().childrenOf(null).none { it.name == "Rares" })
    }

    @Test
    fun theHomeCountsCardsThatNeedAttention() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(9))) // aPrinting(9) isn't in the catalog

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(1, loaded(vm).needsAttention)
        assertEquals(listOf("Sol Ring", "Unknown card"), loaded(vm).groups.map { it.name })
    }

    @Test
    fun deletingAFolderReportsBack() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(binder.id)
        advanceUntilIdle()
        var deleted = false

        vm.delete { deleted = true }
        advanceUntilIdle()

        assertTrue(deleted)
        assertNull(app.state().containers[binder.id])
    }

    @Test
    fun aFailedActionBecomesAMessage() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(binder.id)
        advanceUntilIdle()

        vm.rename("   ")
        advanceUntilIdle()

        assertNotNull(loaded(vm).message)
        assertEquals("Binder", app.state().containers.getValue(binder.id).name)
    }
}
