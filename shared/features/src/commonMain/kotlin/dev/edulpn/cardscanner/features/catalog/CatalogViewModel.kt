package dev.edulpn.cardscanner.features.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the app-wide catalog state. On creation it shows any installed catalog right away, then
 * checks freshness in the background (spec §7.4).
 */
class CatalogViewModel(
    private val catalog: CatalogStore,
    private val refresh: RefreshCatalog,
) : ViewModel() {

    private val _state = MutableStateFlow<ViewState<CatalogStatus>>(ViewState.Loading)
    val state: StateFlow<ViewState<CatalogStatus>> = _state.asStateFlow()

    private var current: CatalogMeta? = null
    private var job: Job? = null

    init {
        launchRefresh(force = false, allowMetered = false) {
            current = catalog.meta()
            current?.let { _state.value = ViewState.Loaded(CatalogStatus.Ready(it)) }
        }
    }

    /** The user agreed to download the first catalog over mobile data. */
    fun downloadNow() = launchRefresh(force = false, allowMetered = true)

    /** Settings → Sync now: re-download whatever the freshness check says. */
    fun syncNow() = launchRefresh(force = true, allowMetered = true)

    fun retry() = launchRefresh(force = false, allowMetered = false)

    private fun launchRefresh(force: Boolean, allowMetered: Boolean, before: suspend () -> Unit = {}) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            before()
            if (current == null) _state.value = ViewState.Loading
            val outcome = refresh(force, allowMetered) { progress ->
                _state.value = ViewState.Loaded(CatalogStatus.Installing(progress, current))
            }
            _state.value = outcome.toState()
            ((_state.value as? ViewState.Loaded)?.value as? CatalogStatus.Ready)?.let { current = it.meta }
        }
    }
}

internal fun RefreshOutcome.toState(): ViewState<CatalogStatus> = when (this) {
    is RefreshOutcome.UpToDate -> ViewState.Loaded(CatalogStatus.Ready(meta))
    is RefreshOutcome.Installed -> ViewState.Loaded(CatalogStatus.Ready(meta))
    is RefreshOutcome.Offline -> ViewState.Loaded(CatalogStatus.Ready(meta, CatalogStatus.Note.OFFLINE))
    is RefreshOutcome.WaitingForUnmetered -> current
        ?.let { ViewState.Loaded(CatalogStatus.Ready(it, CatalogStatus.Note.UPDATE_WAITING_FOR_WIFI)) }
        ?: ViewState.Loaded(CatalogStatus.NeedsDownloadConsent(pending.compressedSizeBytes))
    is RefreshOutcome.Failed -> current
        ?.let { ViewState.Loaded(CatalogStatus.Ready(it, CatalogStatus.Note.UPDATE_FAILED)) }
        ?: ViewState.Error(error)
}
