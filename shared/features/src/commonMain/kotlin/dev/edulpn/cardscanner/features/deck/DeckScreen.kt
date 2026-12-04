package dev.edulpn.cardscanner.features.deck

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.SlotRow
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ChoicePicker
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.MoveSheet
import dev.edulpn.cardscanner.features.ui.MoveTarget
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.SectionHeader
import dev.edulpn.cardscanner.features.ui.TextInputDialog
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.kindOf
import dev.edulpn.cardscanner.features.ui.zoneName

private enum class DeckDialog { SCAN, DISMANTLE, SETTINGS, RENAME, DELETE, REMOVE_FROM_LIST }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeckScreen(
    viewModel: DeckViewModel,
    onOpenCard: (OracleId) -> Unit,
    onAddCards: () -> Unit,
    onScan: (ScanIntent) -> Unit,
    onFillMissing: () -> Unit,
    onOpenHistory: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    var dialog by remember { mutableStateOf<DeckDialog?>(null) }
    var moving by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.deck?.name.orEmpty()) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    if (loaded != null) {
                        TextButton(onClick = { dialog = DeckDialog.SCAN }, modifier = Modifier.testTag("scan")) { Text("Scan") }
                        TextButton(onClick = onAddCards) { Text("Add cards") }
                        DeckMenu(onPick = { dialog = it }, onFillMissing = onFillMissing, onOpenHistory = onOpenHistory)
                    }
                },
            )
        },
        bottomBar = {
            if (loaded != null && loaded.selected.isNotEmpty()) {
                BottomAppBar {
                    Text(cardCount(loaded.selectedRows.size), modifier = Modifier.padding(horizontal = 16.dp).weight(1f))
                    TextButton(onClick = { moving = true }) { Text("Move") }
                    TextButton(onClick = viewModel::returnSelected) { Text("Return") }
                    TextButton(onClick = { dialog = DeckDialog.REMOVE_FROM_LIST }) { Text("Remove from list") }
                    TextButton(onClick = viewModel::clearSelection) { Text("Cancel") }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Nothing here.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> DeckContent(current.value, onToggle = viewModel::toggle, onOpenCard = onOpenCard)
            }
        }
    }

    if (moving && loaded != null) {
        MoveSheet(
            title = "Move ${cardCount(loaded.selectedRows.count { !it.isMissing })} to…",
            targets = loaded.moveTargets,
            onMove = { target, zone ->
                moving = false
                viewModel.moveSelected(target, zone)
            },
            onDismiss = { moving = false },
        )
    }
    if (loaded != null) {
        when (dialog) {
            DeckDialog.SCAN -> ScanIntentDialog(
                onPick = { intent ->
                    dialog = null
                    onScan(intent)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.DISMANTLE -> DismantleDialog(
                deckName = loaded.deck.name,
                folders = loaded.folders,
                onConfirm = { destination ->
                    dialog = null
                    viewModel.dismantle(destination)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.SETTINGS -> DeckSettingsDialog(
                deck = loaded.deck,
                folders = loaded.folders,
                onSave = { format, home ->
                    dialog = null
                    viewModel.updateSettings(format, home)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.RENAME -> TextInputDialog(
                title = "Rename deck",
                label = "Name",
                initial = loaded.deck.name,
                confirmLabel = "Rename",
                onConfirm = {
                    dialog = null
                    viewModel.rename(it)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.DELETE -> ConfirmDialog(
                title = "Delete ${loaded.deck.name}?",
                text = "Its cards go back where they came from, then the deck and its list are deleted. You can undo this.",
                confirmLabel = "Delete",
                onConfirm = {
                    dialog = null
                    viewModel.delete(onDeleted = onBack)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.REMOVE_FROM_LIST -> ConfirmDialog(
                title = "Remove ${cardCount(loaded.selectedRows.size)} from the list?",
                text = "Cards you have in these entries go back where they came from. You can undo this.",
                confirmLabel = "Remove",
                onConfirm = {
                    dialog = null
                    viewModel.removeSelectedFromList()
                },
                onDismiss = { dialog = null },
            )
            null -> Unit
        }
    }
}

@Composable
private fun DeckMenu(onPick: (DeckDialog) -> Unit, onFillMissing: () -> Unit, onOpenHistory: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.testTag("deck-menu")) { Text("More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Fill missing") }, onClick = { open = false; onFillMissing() }, modifier = Modifier.testTag("menu-fill-missing"))
            DropdownMenuItem(text = { Text("Dismantle") }, onClick = { open = false; onPick(DeckDialog.DISMANTLE) }, modifier = Modifier.testTag("menu-dismantle"))
            DropdownMenuItem(text = { Text("Deck settings") }, onClick = { open = false; onPick(DeckDialog.SETTINGS) }, modifier = Modifier.testTag("menu-settings"))
            DropdownMenuItem(text = { Text("Rename deck") }, onClick = { open = false; onPick(DeckDialog.RENAME) }, modifier = Modifier.testTag("menu-rename"))
            DropdownMenuItem(text = { Text("Delete deck") }, onClick = { open = false; onPick(DeckDialog.DELETE) }, modifier = Modifier.testTag("menu-delete"))
            DropdownMenuItem(text = { Text("History") }, onClick = { open = false; onOpenHistory() }, modifier = Modifier.testTag("menu-history"))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeckContent(state: DeckScreenState, onToggle: (SlotId) -> Unit, onOpenCard: (OracleId) -> Unit) {
    val selecting = state.selected.isNotEmpty()
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "summary") {
            Text(
                "${kindOf(state.deck)} · ${cardCount(state.entryCount)} · ${state.missingCount} missing",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        }
        items(state.warnings.map(::describe)) { text ->
            ListItem(
                headlineContent = { Text(text) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
            )
        }
        state.zones.forEach { zone ->
            item(key = "zone-${zone.zone.name}") { SectionHeader("${zoneName(zone.zone)} (${zone.rows.size})") }
            if (zone.rows.isEmpty()) {
                item(key = "zone-${zone.zone.name}-empty") { Text("Nothing here yet.", Modifier.padding(horizontal = 16.dp)) }
            }
            items(zone.rows, key = { it.slot.id.value }) { row ->
                SlotRowItem(row, selected = row.slot.id in state.selected, selecting = selecting, onToggle = onToggle, onOpenCard = onOpenCard)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SlotRowItem(
    row: SlotRow,
    selected: Boolean,
    selecting: Boolean,
    onToggle: (SlotId) -> Unit,
    onOpenCard: (OracleId) -> Unit,
) {
    ListItem(
        leadingContent = {
            if (selecting) {
                Checkbox(checked = selected, onCheckedChange = { onToggle(row.slot.id) })
            } else {
                CardImage(row.printing?.thumbnailUrl, row.name, Modifier.width(40.dp))
            }
        },
        headlineContent = { Text(row.name) },
        supportingContent = {
            if (row.isMissing) {
                Text("Missing", color = MaterialTheme.colorScheme.error)
            } else {
                row.printing?.let { Text("${it.setName} · #${it.collectorNumber.value}") }
            }
        },
        colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
        modifier = Modifier.combinedClickable(
            onClick = { if (selecting) onToggle(row.slot.id) else onOpenCard(row.slot.oracleId) },
            onLongClick = { onToggle(row.slot.id) },
        ),
    )
}

@Composable
private fun DismantleDialog(deckName: String, folders: List<MoveTarget>, onConfirm: (ContainerId?) -> Unit, onDismiss: () -> Unit) {
    var destination by remember { mutableStateOf<ContainerId?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dismantle $deckName?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("The list stays, with every card missing, so you can rebuild the deck later.")
                ChoiceRow("Send each card back where it came from", destination == null, onSelect = { destination = null })
                folders.forEach { target ->
                    ChoiceRow(
                        "Move every card to ${target.container.name}",
                        destination == target.container.id,
                        onSelect = { destination = target.container.id },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(destination) }, modifier = Modifier.testTag("confirm")) { Text("Dismantle") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DeckSettingsDialog(
    deck: Container.Deck,
    folders: List<MoveTarget>,
    onSave: (FormatId, ContainerId) -> Unit,
    onDismiss: () -> Unit,
) {
    var format by remember { mutableStateOf(deck.format) }
    var home by remember {
        mutableStateOf<Container>(folders.firstOrNull { it.container.id == deck.homeContainerId }?.container ?: Container.Unsorted)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Deck settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoicePicker("Format", format, FormatId.entries, { it.displayName }, { format = it })
                ChoicePicker("Home", home, folders.map { it.container }, { it.name }, { home = it })
                Text(
                    "Cards added straight into this deck go back to its home when you return or dismantle them.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(format, home.id) }, modifier = Modifier.testTag("confirm")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "Scan into this deck" (spec §6.4): are the cards new to the app, or already in the collection? */
@Composable
private fun ScanIntentDialog(onPick: (ScanIntent) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scan into this deck") },
        text = {
            Column {
                ListItem(
                    headlineContent = { Text("New cards") },
                    supportingContent = { Text("Cards the app doesn't have yet. Each scan adds a copy to this deck.") },
                    modifier = Modifier.clickable { onPick(ScanIntent.NEW_CARDS) }.testTag("scan-new"),
                )
                ListItem(
                    headlineContent = { Text("Already logged") },
                    supportingContent = { Text("Cards already in your collection. Each scan moves a copy into this deck.") },
                    modifier = Modifier.clickable { onPick(ScanIntent.ALREADY_LOGGED) }.testTag("scan-logged"),
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
