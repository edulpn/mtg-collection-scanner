package dev.edulpn.cardscanner.features.changes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.formatInstant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(viewModel: HistoryViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ScreenMessage((state as? ViewState.Loaded)?.value?.message, viewModel::messageShown)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("History") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("No changes yet. Everything you change shows up here, and you can undo it.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> LazyColumn(Modifier.fillMaxSize()) {
                    items(current.value.batches, key = { it.id.value }) { batch ->
                        HistoryRow(batch, onUndo = { viewModel.undo(batch.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(batch: BatchSummary, onUndo: () -> Unit) {
    val undone = batch.undoneByBatchId != null
    ListItem(
        headlineContent = { Text(batch.label) },
        supportingContent = { Text(formatInstant(batch.createdAt) + if (undone) " · Undone" else "") },
        trailingContent = { if (!undone) TextButton(onClick = onUndo) { Text("Undo") } },
    )
}
