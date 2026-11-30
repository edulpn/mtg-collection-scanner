package dev.edulpn.cardscanner.features.catalog

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ViewState

/** Shows [content] once a catalog is usable, and setup screens until then. */
@Composable
fun CatalogGate(
    state: ViewState<CatalogStatus>,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    content: @Composable (CatalogStatus) -> Unit,
) {
    when (state) {
        ViewState.Loading, ViewState.Empty -> CenteredMessage("Checking card data…", showProgress = true)
        is ViewState.Error -> ErrorMessage(state.error, onRetry)
        is ViewState.Loaded -> {
            val status = state.value
            when {
                status is CatalogStatus.NeedsDownloadConsent -> CenteredMessage(
                    "Card Scanner needs Scryfall's card list (${megabytes(status.compressedSizeBytes)}) before it can search. " +
                        "You're on mobile data.",
                ) {
                    Button(onClick = onDownload) { Text("Download now") }
                }
                status is CatalogStatus.Installing && status.current == null ->
                    CenteredMessage(progressText(status.progress), showProgress = true)
                // One call site for Ready and for an update over a usable catalog. Two call sites would be two
                // places in the composition, so an update starting or ending would throw the content away,
                // and with it the navigation back stack.
                else -> content(status)
            }
        }
    }
}

/** A one-line strip above screen content for background catalog work. */
@Composable
fun CatalogBanner(status: CatalogStatus) {
    val text = when (status) {
        is CatalogStatus.Installing -> progressText(status.progress)
        is CatalogStatus.Ready -> when (status.note) {
            CatalogStatus.Note.NONE -> null
            CatalogStatus.Note.OFFLINE -> "Offline: using card data from ${status.meta.bulkUpdatedAt.toString().take(10)}."
            CatalogStatus.Note.UPDATE_WAITING_FOR_WIFI -> "A card data update will download on Wi-Fi."
            CatalogStatus.Note.UPDATE_FAILED -> "Couldn't update card data; using the current copy."
        }
        is CatalogStatus.NeedsDownloadConsent -> null
    } ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
    if (status is CatalogStatus.Installing) {
        val fraction = (status.progress as? InstallProgress.Downloading)?.let { p -> p.totalBytes?.let { p.bytesRead.toFloat() / it } }
        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

internal fun progressText(progress: InstallProgress): String = when (progress) {
    is InstallProgress.Downloading -> "Downloading card data… ${megabytes(progress.bytesRead)}" +
        (progress.totalBytes?.let { " of ${megabytes(it)}" } ?: "")
    is InstallProgress.Building -> "Building the card list… ${progress.printingsWritten} printings"
    InstallProgress.Swapping -> "Finishing…"
}

private fun megabytes(bytes: Long?): String = bytes?.let { "${it / 1_000_000} MB" } ?: "about 80 MB"
