@file:OptIn(ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.features.recovery

import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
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
import kotlin.test.assertIs

class CollectionHealthViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = InMemoryCollectionStore()
    private val ledger = CollectionLedger(store, FakeClock(), SequentialIds("batch"))

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aCollectionThatOpensIsReady() = runTest(dispatcher) {
        val vm = CollectionHealthViewModel(ledger)
        assertEquals(ViewState.Loading, vm.state.value)

        advanceUntilIdle()

        assertEquals(ViewState.Loaded(CollectionReady), vm.state.value)
    }

    @Test
    fun aCollectionThatCannotBeOpenedIsAnErrorUntilARestorePublishesOne() = runTest(dispatcher) {
        store.failLoad = IllegalStateException("Unknown container kind: BOX")
        val vm = CollectionHealthViewModel(ledger)
        advanceUntilIdle()

        val error = assertIs<ViewState.Error>(vm.state.value).error
        assertIs<CollectionError.Unreadable>(error)
        assertEquals("The collection couldn't be opened: Unknown container kind: BOX", error.message)

        ledger.reloadAfter { store.replaceWith(CollectionState.EMPTY) }
        advanceUntilIdle()

        assertEquals(ViewState.Loaded(CollectionReady), vm.state.value)
    }

    @Test
    fun tryAgainOpensTheCollectionOnceItCanBeRead() = runTest(dispatcher) {
        store.failLoad = IllegalStateException("disk error")
        val vm = CollectionHealthViewModel(ledger)
        advanceUntilIdle()

        vm.retry()
        advanceUntilIdle()
        assertIs<ViewState.Error>(vm.state.value)

        store.failLoad = null
        vm.retry()
        advanceUntilIdle()

        assertEquals(ViewState.Loaded(CollectionReady), vm.state.value)
    }
}
