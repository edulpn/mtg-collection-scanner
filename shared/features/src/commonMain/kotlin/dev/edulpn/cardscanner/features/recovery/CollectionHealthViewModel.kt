package dev.edulpn.cardscanner.features.recovery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The collection opened. */
data object CollectionReady

/**
 * Opens the collection once at startup. When it can't be opened (a row that doesn't load, or a broken rule of the
 * model), the state is an error and the app shows the recovery screen instead of its screens. A restore publishes a
 * collection, which makes the state ready again.
 */
class CollectionHealthViewModel(private val ledger: CollectionLedger) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<CollectionReady>>(ViewState.Loading)
    val state: StateFlow<ViewState<CollectionReady>> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            ledger.state.filterNotNull().first()
            _state.value = ViewState.Loaded(CollectionReady)
        }
        open()
    }

    fun retry() {
        if (_state.value !is ViewState.Error) return
        _state.value = ViewState.Loading
        open()
    }

    private fun open() {
        viewModelScope.launch {
            try {
                ledger.current()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ledger.state.value == null) _state.value = ViewState.Error(e)
            }
        }
    }
}
