package dev.edulpn.cardscanner.features.collection

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.MoveSheet
import dev.edulpn.cardscanner.features.ui.NewDeckDialog
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.SectionHeader
import dev.edulpn.cardscanner.features.ui.TextInputDialog
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.kindOf

private enum class ContainerDialog { NEW_FOLDER, NEW_DECK, RENAME, DELETE, REMOVE_SELECTED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContainerScreen(
    viewModel: ContainerViewModel,
    onOpenFolder: (ContainerId) -> Unit,
    onOpenDeck: (ContainerId) -> Unit,
    onOpenCard: (OracleId, ContainerId) -> Unit,
    onAddCards: (ContainerId) -> Unit,
    onScan: (ContainerId) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNeedsAttention: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    var dialog by remember { mutableStateOf<ContainerDialog?>(null) }
    var moving by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.let { if (it.isHome) "Collection" else it.container.name }.orEmpty()) },
                navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    if (loaded != null) {
                        TextButton(onClick = { onScan(loaded.container.id) }, modifier = Modifier.testTag("scan")) { Text("Scan") }
                        TextButton(onClick = { onAddCards(loaded.container.id) }) { Text("Add cards") }
                        ContainerMenu(
                            isFolder = loaded.container is Container.Folder,
                            isHome = loaded.isHome,
                            onPick = { dialog = it },
                            onOpenHistory = onOpenHistory,
                            onOpenSettings = onOpenSettings,
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (loaded != null && loaded.selected.isNotEmpty()) {
                SelectionBar(
                    count = loaded.selectedCopies.size,
                    onMove = { moving = true },
                    onReturn = viewModel::returnSelected,
                    onRemove = { dialog = ContainerDialog.REMOVE_SELECTED },
                    onCancel = viewModel::clearSelection,
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Nothing here.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> ContainerContent(
                    state = current.value,
                    onToggle = viewModel::toggle,
                    onOpenChild = { child -> if (child is Container.Deck) onOpenDeck(child.id) else onOpenFolder(child.id) },
                    onOpenCard = { onOpenCard(it, current.value.container.id) },
                    onOpenNeedsAttention = onOpenNeedsAttention,
                )
            }
        }
    }

    if (moving && loaded != null) {
        MoveSheet(
            title = "Move ${cardCount(loaded.selectedCopies.size)} to…",
            targets = loaded.moveTargets,
            onMove = { target, zone ->
                moving = false
                viewModel.moveSelected(target, zone)
            },
            onDismiss = { moving = false },
        )
    }
    when (dialog) {
        ContainerDialog.NEW_FOLDER -> TextInputDialog(
            title = "New folder",
            label = "Name",
            confirmLabel = "Create",
            onConfirm = {
                dialog = null
                viewModel.createFolder(it)
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.NEW_DECK -> NewDeckDialog(
            onConfirm = { name, format ->
                dialog = null
                viewModel.createDeck(name, format)
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.RENAME -> TextInputDialog(
            title = "Rename folder",
            label = "Name",
            initial = loaded?.container?.name.orEmpty(),
            confirmLabel = "Rename",
            onConfirm = {
                dialog = null
                viewModel.rename(it)
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.DELETE -> ConfirmDialog(
            title = "Delete ${loaded?.container?.name.orEmpty()}?",
            text = "Its cards, folders and decks move up into the folder it's in. You can undo this.",
            confirmLabel = "Delete",
            onConfirm = {
                dialog = null
                viewModel.delete(onDeleted = { onBack?.invoke() })
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.REMOVE_SELECTED -> ConfirmDialog(
            title = "Remove ${cardCount(loaded?.selectedCopies?.size ?: 0)}?",
            text = if ((loaded?.selectedCopies?.size ?: 0) == 1) "It's removed from your collection. You can undo this." else "They're removed from your collection. You can undo this.",
            confirmLabel = "Remove",
            onConfirm = {
                dialog = null
                viewModel.removeSelected()
            },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun ContainerMenu(
    isFolder: Boolean,
    isHome: Boolean,
    onPick: (ContainerDialog) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("New folder") }, onClick = { open = false; onPick(ContainerDialog.NEW_FOLDER) })
            DropdownMenuItem(text = { Text("New deck") }, onClick = { open = false; onPick(ContainerDialog.NEW_DECK) })
            if (isFolder) {
                DropdownMenuItem(text = { Text("Rename folder") }, onClick = { open = false; onPick(ContainerDialog.RENAME) })
                DropdownMenuItem(text = { Text("Delete folder") }, onClick = { open = false; onPick(ContainerDialog.DELETE) })
            }
            DropdownMenuItem(text = { Text("History") }, onClick = { open = false; onOpenHistory() })
            if (isHome) DropdownMenuItem(text = { Text("Settings") }, onClick = { open = false; onOpenSettings() })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContainerContent(
    state: ContainerScreenState,
    onToggle: (OracleId) -> Unit,
    onOpenChild: (Container) -> Unit,
    onOpenCard: (OracleId) -> Unit,
    onOpenNeedsAttention: () -> Unit,
) {
    val selecting = state.selected.isNotEmpty()
    LazyColumn(Modifier.fillMaxSize()) {
        if (state.needsAttention > 0) {
            item(key = "attention") {
                ListItem(
                    headlineContent = { Text(if (state.needsAttention == 1) "1 card needs attention" else "${state.needsAttention} cards need attention") },
                    supportingContent = { Text("Scryfall no longer lists their printing.") },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.clickable(onClick = onOpenNeedsAttention),
                )
            }
        }
        if (state.children.isNotEmpty()) {
            item(key = "children-header") { SectionHeader("Folders and decks") }
            items(state.children, key = { "child-" + it.container.id.value }) { child ->
                ListItem(
                    headlineContent = { Text(child.container.name) },
                    supportingContent = { Text("${kindOf(child.container)} · ${cardCount(child.copyCount)}") },
                    modifier = Modifier.clickable { onOpenChild(child.container) },
                )
            }
        }
        item(key = "cards-header") { SectionHeader(if (state.isHome) "Unsorted" else "Cards") }
        if (state.groups.isEmpty()) {
            item(key = "no-cards") {
                Text("No cards here yet. Use Add cards to find one.", modifier = Modifier.padding(16.dp))
            }
        }
        items(state.groups, key = { "card-" + it.oracleId.value }) { group ->
            val selected = group.oracleId in state.selected
            ListItem(
                leadingContent = {
                    if (selecting) {
                        Checkbox(checked = selected, onCheckedChange = { onToggle(group.oracleId) })
                    } else {
                        CardImage(group.printing?.thumbnailUrl, group.name, Modifier.width(40.dp))
                    }
                },
                headlineContent = { Text(group.name) },
                supportingContent = { group.printing?.let { Text("${it.setName} · #${it.collectorNumber.value}") } },
                trailingContent = { Text("${group.count}×") },
                colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
                modifier = Modifier.combinedClickable(
                    onClick = { if (selecting) onToggle(group.oracleId) else onOpenCard(group.oracleId) },
                    onLongClick = { onToggle(group.oracleId) },
                ),
            )
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onMove: () -> Unit, onReturn: () -> Unit, onRemove: () -> Unit, onCancel: () -> Unit) {
    BottomAppBar {
        Text(cardCount(count), modifier = Modifier.padding(horizontal = 16.dp).weight(1f))
        TextButton(onClick = onMove) { Text("Move") }
        TextButton(onClick = onReturn) { Text("Return") }
        TextButton(onClick = onRemove) { Text("Remove") }
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}
