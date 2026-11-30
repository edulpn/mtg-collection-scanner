package dev.edulpn.cardscanner.features.changes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch

data class HistoryState(val batches: List<BatchSummary>, val message: String? = null)

/** More → History (spec §6.6): every change, newest first, each undoable unless a later change depends on it. */
class HistoryViewModel(private val ledger: CollectionLedger) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<HistoryState>>(ViewState.Loading)
    val state: StateFlow<ViewState<HistoryState>> = _state.asStateFlow()

    private var message: String? = null

    init {
        viewModelScope.launch {
            ledger.committed.onSubscription { reload() }.collect { reload() }
        }
    }

    fun undo(batchId: BatchId) {
        viewModelScope.launch {
            try {
                ledger.undo(batchId)
            } catch (e: CollectionError) {
                message = e.message
                reload()
            }
        }
    }

    fun messageShown() {
        message = null
        val current = _state.value
        if (current is ViewState.Loaded) _state.value = ViewState.Loaded(current.value.copy(message = null))
    }

    fun retry() {
        viewModelScope.launch { reload() }
    }

    private suspend fun reload() {
        _state.value = try {
            val batches = ledger.history()
            if (batches.isEmpty()) ViewState.Empty else ViewState.Loaded(HistoryState(batches, message))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ViewState.Error(e)
        }
    }
}
