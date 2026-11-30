package dev.edulpn.cardscanner.features.deck

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FillMissingScreen(viewModel: FillMissingViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.let { "Fill missing in ${it.deck.name}" } ?: "Fill missing") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
        bottomBar = {
            if (loaded != null) {
                BottomAppBar {
                    Text("${cardCount(loaded.chosenCount)} chosen", modifier = Modifier.padding(horizontal = 16.dp).weight(1f))
                    Button(
                        onClick = { viewModel.confirm(onDone) },
                        enabled = loaded.chosenCount > 0,
                        modifier = Modifier.padding(end = 16.dp).testTag("fill"),
                    ) {
                        Text("Fill ${cardCount(loaded.chosenCount)}")
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Looking for your copies…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Nothing is missing from this deck.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> LazyColumn(Modifier.fillMaxSize()) {
                    items(current.value.rows, key = { it.slot.id.value }) { row ->
                        FillRowItem(row, onChoose = { viewModel.choose(row.slot.id, it) })
                    }
                }
            }
        }
    }
}

@Composable
private fun FillRowItem(row: FillRow, onChoose: (CopyId?) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(row.name, style = MaterialTheme.typography.titleMedium)
        if (row.options.isEmpty()) {
            Text("You don't have a copy.", style = MaterialTheme.typography.bodySmall)
        } else {
            row.options.forEach { option ->
                ChoiceRow(optionLabel(option), row.chosen == option.copy.id, onSelect = { onChoose(option.copy.id) })
            }
            ChoiceRow("Leave it missing", row.chosen == null, onSelect = { onChoose(null) })
        }
    }
}

private fun optionLabel(option: FillOption): String {
    val printing = option.printing?.let { "${it.setName} #${it.collectorNumber.value}" } ?: "a printing Scryfall no longer lists"
    return if (option.inAnotherDeck) {
        "Take from ${option.location.name}, leaving it missing there · $printing"
    } else {
        "From ${option.location.name} · $printing"
    }
}
