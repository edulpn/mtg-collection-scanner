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

    private var mutedBy = 0

    init {
        viewModelScope.launch {
            ledger.committed.collect { batch -> if (mutedBy == 0) _state.value = ViewState.Loaded(Snack(batch.label, batch.id)) }
        }
    }

    /**
     * While [muted] (the scan screen is open: its tray has its own undo), committed batches make no snacks and the one
     * showing is cleared. Un-muting shows nothing from the time it was muted.
     */
    fun mute(muted: Boolean) {
        // Counted: a scan screen that opens while the last one is still fading out mutes before that one un-mutes.
        mutedBy = (mutedBy + if (muted) 1 else -1).coerceAtLeast(0)
        if (muted) _state.value = ViewState.Empty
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
