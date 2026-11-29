package dev.edulpn.cardscanner.features.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlin.time.Duration

@OptIn(FlowPreview::class)
class CardSearchViewModel(
    private val search: CardSearchRepository,
    private val debounce: Duration,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<ViewState<List<CardSearchResult>>>(ViewState.Empty)
    val state: StateFlow<ViewState<List<CardSearchResult>>> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _query.debounce(debounce).collectLatest { runSearch(it) }
        }
    }

    fun onQueryChange(value: String) {
        _query.value = value
    }

    fun retry() {
        viewModelScope.launch { runSearch(_query.value) }
    }

    private suspend fun runSearch(query: String) {
        if (query.isBlank()) {
            _state.value = ViewState.Empty
            return
        }
        // Keep results on screen while re-searching, so typing doesn't strobe.
        if (_state.value !is ViewState.Loaded) _state.value = ViewState.Loading
        _state.value = try {
            val results = search.search(query)
            if (results.isEmpty()) ViewState.Empty else ViewState.Loaded(results)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ViewState.Error(e)
        }
    }
}
