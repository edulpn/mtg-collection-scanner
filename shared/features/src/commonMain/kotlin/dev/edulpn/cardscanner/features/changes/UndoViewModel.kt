package dev.edulpn.cardscanner.features.changes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the app's snackbar shows: the latest change, with Undo when [batchId] is set. */
data class Snack(val text: String, val batchId: BatchId?)

/** Every change offers Undo (spec §6.6): each committed batch becomes the snackbar's content. */
class UndoViewModel(private val ledger: CollectionLedger) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<Snack>>(ViewState.Empty)
    val state: StateFlow<ViewState<Snack>> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            ledger.committed.collect { batch -> _state.value = ViewState.Loaded(Snack(batch.label, batch.id)) }
        }
    }

    fun undo(batchId: BatchId) {
        _state.value = ViewState.Empty
        viewModelScope.launch {
            try {
                ledger.undo(batchId)
            } catch (e: CollectionError) {
                _state.value = ViewState.Loaded(Snack(e.message ?: "Couldn't undo that.", batchId = null))
            }
        }
    }

    /** [shown] was dismissed or timed out. A newer snack that replaced it stays. */
    fun dismissed(shown: Snack) {
        if ((_state.value as? ViewState.Loaded)?.value == shown) _state.value = ViewState.Empty
    }
}
