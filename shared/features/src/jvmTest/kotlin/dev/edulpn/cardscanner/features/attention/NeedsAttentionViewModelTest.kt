package dev.edulpn.cardscanner.features.attention

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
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

@OptIn(ExperimentalCoroutinesApi::class)
class NeedsAttentionViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val deletedSol = aPrinting(2, name = "Sol Ring", oracle = 1) // not in the catalog
    private val orphan = aPrinting(3, name = "Gone Card") // not in the catalog, and neither is any printing of its card
    private val app = TestCollection(listOf(sol))
    private val binder = aFolder(1, name = "Binder")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = NeedsAttentionViewModel(app.needsAttention, app.ledger, app.catalog)

    @Test
    fun listsCopiesOnPrintingsTheCatalogLacksWithTheCardsName() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder),
            CopyAdded(aCopy(1, printing = sol)),
            CopyAdded(aCopy(2, printing = deletedSol, containerId = binder.id)),
            CopyAdded(aCopy(3, printing = orphan)),
        )

        val vm = viewModel()
        advanceUntilIdle()

        val rows = (vm.state.value as ViewState.Loaded).value
        assertEquals(
            listOf(Triple("Sol Ring", "Binder", 1), Triple(UNKNOWN_CARD, "Unsorted", 0)),
            rows.map { Triple(it.name, it.location.name, it.otherPrintings) },
        )
    }

    @Test
    fun pickingAnotherPrintingTakesTheCopyOffTheList() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(2, printing = deletedSol)))
        val vm = viewModel()
        advanceUntilIdle()

        app.editCopy(CopyId("copy-2"), sol) { it.copy(printingId = sol.id) }
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }

    @Test
    fun nothingNeedingAttentionIsEmpty() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol)))
        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }
}
