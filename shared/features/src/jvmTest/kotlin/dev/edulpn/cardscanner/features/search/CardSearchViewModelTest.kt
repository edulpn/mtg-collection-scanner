package dev.edulpn.cardscanner.features.search

import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeCardSearchRepository
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class CardSearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val solRing = CardSearchResult(aPrinting(1).oracleId, aPrinting(1, name = "Sol Ring"), 1.0)
    private val repository = FakeCardSearchRepository(results = { listOf(solRing) })

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = CardSearchViewModel(repository, debounce = 300.milliseconds)

    @Test
    fun keystrokesWithinTheDebounceIssueOneSearch() = runTest(dispatcher) {
        val vm = viewModel()
        listOf("s", "so", "sol", "sol ", "sol r").forEach(vm::onQueryChange)
        advanceTimeBy(301)
        runCurrent()
        assertEquals(listOf("sol r"), repository.queries)
        assertEquals(ViewState.Loaded(listOf(solRing)), vm.state.value)
    }

    @Test
    fun blankQueryIsEmptyWithoutSearching() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onQueryChange("   ")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)
        assertEquals(emptyList(), repository.queries)
    }

    @Test
    fun noMatchesIsEmpty() = runTest(dispatcher) {
        repository.results = { emptyList() }
        val vm = viewModel()
        vm.onQueryChange("zzzz")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)
    }

    @Test
    fun errorsAreShownAndRetryRecovers() = runTest(dispatcher) {
        repository.error = IllegalStateException("boom")
        val vm = viewModel()
        vm.onQueryChange("sol")
        advanceTimeBy(301)
        runCurrent()
        assertIs<ViewState.Error>(vm.state.value)

        repository.error = null
        vm.retry()
        runCurrent()
        assertEquals(ViewState.Loaded(listOf(solRing)), vm.state.value)
    }

    @Test
    fun resultsStayOnScreenWhileReSearching() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onQueryChange("sol")
        advanceTimeBy(301)
        runCurrent()

        repository.gate = CompletableDeferred()
        vm.onQueryChange("sol ring")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(ViewState.Loaded(listOf(solRing)), vm.state.value)

        repository.gate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("sol", "sol ring"), repository.queries)
    }
}
