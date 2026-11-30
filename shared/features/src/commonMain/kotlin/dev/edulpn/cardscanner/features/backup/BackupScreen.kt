@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.formatInstant
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(viewModel: BackupViewModel, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backups") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            BackupPanel(viewModel, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
}

/** Everything about backups in one column: the folder, backing up, and restoring. The recovery screen shows it too. */
@Composable
fun BackupPanel(viewModel: BackupViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = LocalFilePicker.current
    ScreenMessage((state as? ViewState.Loaded)?.value?.message, viewModel::messageShown)
    when (val current = state) {
        ViewState.Loading, ViewState.Empty -> CenteredMessage("Loading…", showProgress = true)
        is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
        is ViewState.Loaded -> {
            val screen = current.value
            val overview = screen.overview
            val idle = screen.working == null
            Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                screen.working?.let { work ->
                    Text(workText(work), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    "If Android backup is on for this phone, your collection is part of it. " +
                        "The backups here are extra copies that you keep yourself.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                Text("Backup folder", style = MaterialTheme.typography.titleMedium)
                Text(
                    overview.folderName?.let { "Backups go to $it: one each day the collection changed, keeping the newest 10." }
                        ?: "No folder picked. Pick one and Card Scanner saves a backup there each day the collection changed, " +
                        "keeping the newest 10.",
                )
                overview.lastBackupAt?.let { Text("Last backup: ${formatInstant(it)}", style = MaterialTheme.typography.bodySmall) }
                (overview.folderProblem ?: overview.lastError?.let { "The last backup failed. $it" })?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = { picker.pickBackupFolder(viewModel::folderPicked) }, enabled = idle) {
                    Text(if (overview.folderName == null) "Choose folder" else "Change folder")
                }
                if (overview.folderName != null) {
                    Button(onClick = viewModel::backUpNow, enabled = idle) { Text("Back up now") }
                }
                OutlinedButton(
                    onClick = { picker.createBackupFile(viewModel.newBackupName(), viewModel::saveCopyTo) },
                    enabled = idle,
                ) { Text("Save a copy to…") }

                HorizontalDivider()
                Text("Restore", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Restoring replaces your whole collection with the backup. " +
                        "The collection as it is now is kept on this phone first, so you can go back.",
                )
                OutlinedButton(onClick = { picker.pickBackupFile(viewModel::restoreFromFile) }, enabled = idle) {
                    Text("Restore from a file…")
                }
                if (overview.inFolder.isNotEmpty()) {
                    Text("In the backup folder", style = MaterialTheme.typography.titleSmall)
                    overview.inFolder.forEach { backup ->
                        BackupRow(backup, idle) { viewModel.restoreFrom(RestoreBackup.Source.InFolder(backup)) }
                    }
                }
                if (overview.onPhone.isNotEmpty()) {
                    Text("Kept before a restore", style = MaterialTheme.typography.titleSmall)
                    overview.onPhone.forEach { backup ->
                        BackupRow(backup, idle) { viewModel.restoreFrom(RestoreBackup.Source.OnPhone(backup)) }
                    }
                }
            }
            screen.pendingRestore?.let { backup ->
                ConfirmDialog(
                    title = "Restore this backup?",
                    text = restoreQuestion(backup),
                    confirmLabel = "Restore",
                    onConfirm = viewModel::confirmRestore,
                    onDismiss = viewModel::cancelRestore,
                )
            }
        }
    }
}

@Composable
private fun BackupRow(backup: StoredBackup, enabled: Boolean, onRestore: () -> Unit) {
    ListItem(
        headlineContent = { Text(backup.createdAt?.let(::formatInstant) ?: backup.name) },
        trailingContent = {
            TextButton(onClick = onRestore, enabled = enabled, modifier = Modifier.testTag("restore-${backup.name}")) { Text("Restore") }
        },
    )
}

internal fun workText(work: BackupScreenState.Work): String = when (work) {
    BackupScreenState.Work.BACKING_UP -> "Backing up…"
    BackupScreenState.Work.READING_BACKUP -> "Checking…"
    BackupScreenState.Work.RESTORING -> "Restoring…"
}

/** What the confirmation says, so the user can tell which backup this is before it replaces anything. */
internal fun restoreQuestion(backup: StagedBackup): String {
    val info = backup.info
    val places = info.containers - 1 // every collection has Unsorted
    val placesText = if (places == 1L) "1 folder or deck" else "$places folders and decks"
    return "It was made on ${formatInstant(info.createdAt)} and holds ${cardCount(info.copies.toInt())} in $placesText. " +
        "It replaces your whole collection."
}
