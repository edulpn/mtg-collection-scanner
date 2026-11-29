package dev.edulpn.cardscanner.features.ui

/** The one shape every ViewModel exposes (spec §4.2). `Empty` is its own case, so Views never derive it. */
sealed interface ViewState<out T> {
    data object Loading : ViewState<Nothing>
    data class Loaded<T>(val value: T) : ViewState<T>
    data object Empty : ViewState<Nothing>
    data class Error(val error: Throwable) : ViewState<Nothing>
}
