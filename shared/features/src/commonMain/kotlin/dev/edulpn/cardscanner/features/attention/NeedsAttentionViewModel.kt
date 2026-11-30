package dev.edulpn.cardscanner.features.attention

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** A copy whose printing Scryfall no longer lists. [otherPrintings] is how many printings of its card remain. */
data class AttentionRow(val copy: Copy, val name: String, val location: Container, val otherPrintings: Int)

/** Copies on printings the catalog lacks (spec §7.3 step 5): the user picks another printing or removes them. */
class NeedsAttentionViewModel(
    private val needsAttention: CopiesNeedingAttention,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<List<AttentionRow>>>(ViewState.Loading)
    val state: StateFlow<ViewState<List<AttentionRow>>> = _state.asStateFlow()

    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    private fun watch() {
        watching?.cancel()
        _state.value = ViewState.Loading
        watching = viewModelScope.launch {
            try {
                ledger.current()
                ledger.state.filterNotNull().collectLatest { collection -> _state.value = build(collection) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
            }
        }
    }

    private suspend fun build(collection: CollectionState): ViewState<List<AttentionRow>> {
        val copies = needsAttention()
        if (copies.isEmpty()) return ViewState.Empty
        val remaining = copies.map { it.oracleId }.distinct().associateWith { catalog.printingsOf(it) }
        val rows = copies.map { copy ->
            val printings = remaining[copy.oracleId].orEmpty()
            AttentionRow(copy, printings.firstOrNull()?.name ?: UNKNOWN_CARD, collection.containers[copy.containerId] ?: Container.Unsorted, printings.size)
        }
        return ViewState.Loaded(rows.sortedWith(compareBy({ it.name == UNKNOWN_CARD }, { it.name.lowercase() }, { it.copy.id.value })))
    }
}
