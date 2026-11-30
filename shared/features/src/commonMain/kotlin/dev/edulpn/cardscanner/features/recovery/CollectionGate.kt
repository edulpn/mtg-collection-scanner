package dev.edulpn.cardscanner.features.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.features.backup.BackupPanel
import dev.edulpn.cardscanner.features.backup.BackupViewModel
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ViewState

/** Shows [content] once the collection has opened, and [recovery] when it can't be. */
@Composable
fun CollectionGate(
    state: ViewState<CollectionReady>,
    recovery: @Composable (Throwable) -> Unit,
    content: @Composable () -> Unit,
) {
    when (state) {
        ViewState.Loading, ViewState.Empty -> CenteredMessage("Opening your collection…", showProgress = true)
        is ViewState.Error -> recovery(state.error)
        is ViewState.Loaded -> content()
    }
}

/**
 * What the user sees when the collection can't be opened: what went wrong, and the two ways out. Restoring a backup
 * replaces the damaged data; "Save a copy to…" keeps the damaged data as it is, for a later repair.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecoveryScreen(error: Throwable, backupViewModel: BackupViewModel, onRetry: () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("Your collection needs a repair") }) }) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(error.message ?: "The collection couldn't be opened.", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Nothing has been deleted. Restore a backup to replace the collection. " +
                    "To keep what is there now, use \"Save a copy to…\" first: the copy holds the data exactly as it is.",
            )
            OutlinedButton(onClick = onRetry) { Text("Try again") }
            HorizontalDivider()
            BackupPanel(backupViewModel)
        }
    }
}
