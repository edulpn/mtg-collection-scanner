package dev.edulpn.cardscanner.features.card

import dev.edulpn.cardscanner.testing.testUuid
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CardViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring", releasedAt = "2020-01-01", finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val newerSol = aPrinting(2, name = "Sol Ring", oracle = 1, releasedAt = "2025-01-01")
    private val app = TestCollection(listOf(sol, newerSol))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Atraxa")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(context: ContainerId? = null, oracleId: OracleId = sol.oracleId) = CardViewModel(
        oracleId, context, app.ledger, app.catalog, app.addCopies, app.editCopy, app.moveCopies, app.removeCopies, app.slots, localized,
    )

    private val localized = InMemoryLocalizedPrintingStore()

    private fun loaded(vm: CardViewModel): CardScreenState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun listsPrintingsNewestFirstAndEveryCopyOfTheCardWithWhereItIs() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder),
            CopyAdded(aCopy(1, printing = sol)),
            CopyAdded(aCopy(2, printing = newerSol, containerId = binder.id)),
            CopyAdded(aCopy(3, printing = aPrinting(3))), // another card
        )

        val vm = viewModel()
        advanceUntilIdle()

        val state = loaded(vm)
        assertEquals("Sol Ring", state.name)
        assertEquals(listOf(newerSol, sol), state.printings)
        assertEquals(listOf(CopyId("copy-1") to "Unsorted", CopyId("copy-2") to "Binder"), state.copies.map { it.copy.id to it.location.name })
        assertEquals(Container.Unsorted, state.addTarget)
        assertNull(state.deck)
    }

    @Test
    fun addPutsCopiesWhereTheScreenWasOpenedFromInOneBatch() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(context = binder.id)
        advanceUntilIdle()
        assertEquals(binder, loaded(vm).addTarget)
        val commitsBefore = app.store.commits

        vm.add(sol, Finish.FOIL, Condition.LP, count = 2, target = binder.id)
        advanceUntilIdle()

        assertEquals(commitsBefore + 1, app.store.commits)
        assertEquals(listOf(Finish.FOIL to Condition.LP, Finish.FOIL to Condition.LP), app.state().copiesIn(binder.id).map { it.finish to it.condition })
        assertEquals(2, loaded(vm).copies.size)
    }

    @Test
    fun fromADeckTheCardCanGoOnTheListAndACopyFillsThatEntry() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel(context = deck.id)
        advanceUntilIdle()
        assertEquals(deck, loaded(vm).deck)

        vm.addToDeckList(newerSol)
        advanceUntilIdle()
        val entry = app.state().slotsOf(deck.id).single()
        assertTrue(entry.isMissing)
        assertEquals(newerSol.id, entry.preferredPrintingId)

        vm.add(sol, Finish.NONFOIL, Condition.NM, count = 1, target = deck.id)
        advanceUntilIdle()
        assertEquals(app.state().copiesIn(deck.id).single().id, app.state().slotsOf(deck.id).single().copyId)
    }

    @Test
    fun editChangesPrintingFinishAndCondition() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol, finish = Finish.FOIL)))
        val vm = viewModel()
        advanceUntilIdle()

        vm.edit(CopyId("copy-1"), newerSol, Finish.NONFOIL, Condition.MP)
        advanceUntilIdle()

        val copy = app.state().copies.getValue(CopyId("copy-1"))
        assertEquals(Triple(newerSol.id, Finish.NONFOIL, Condition.MP), Triple(copy.printingId, copy.finish, copy.condition))
    }

    @Test
    fun aFinishThePrintingLacksIsRefusedWithAMessage() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol)))
        val vm = viewModel()
        advanceUntilIdle()

        vm.edit(CopyId("copy-1"), newerSol, Finish.FOIL, Condition.NM) // newerSol is nonfoil only
        advanceUntilIdle()

        assertEquals("That printing doesn't come in foil.", loaded(vm).message)
        assertEquals(sol.id, app.state().copies.getValue(CopyId("copy-1")).printingId)
    }

    @Test
    fun aCardNobodyKnowsAndNobodyOwnsIsEmpty() = runTest(dispatcher) {
        val vm = viewModel(oracleId = aPrinting(9).oracleId)
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }

    @Test
    fun aCopyInAnotherLanguageShowsTheNamePrintedOnIt() = runTest(dispatcher) {
        val german = Language("de")
        localized.put(LocalizedPrinting(sol.id, german, LocalizedPrinting.Details(PrintingId(testUuid(900)), "Sonnenring", null, null), app.clock.now()))
        app.seed(CopyAdded(aCopy(1, printing = sol).copy(language = german)), CopyAdded(aCopy(2, printing = sol).copy(language = Language("ja"))), CopyAdded(aCopy(3, printing = sol)))

        val vm = viewModel()
        advanceUntilIdle()

        val (inGerman, inJapanese, inEnglish) = loaded(vm).copies
        assertEquals("Sonnenring", inGerman.printedName)
        assertEquals("Nonfoil · NM · German: Sonnenring · in Unsorted", copyDetails(inGerman))
        assertEquals("Nonfoil · NM · Japanese · in Unsorted", copyDetails(inJapanese))
        assertEquals("Nonfoil · NM · in Unsorted", copyDetails(inEnglish))
    }

    @Test
    fun cardDetailsShowTheSavedNoteOfThatCopy() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol).copy(condition = Condition.LP, notes = "M2b reviewed")))
        val vm = viewModel()
        advanceUntilIdle()

        assertEquals("Nonfoil · LP · in Unsorted\nM2b reviewed", copyDetails(loaded(vm).copies.single()))
    }
}
