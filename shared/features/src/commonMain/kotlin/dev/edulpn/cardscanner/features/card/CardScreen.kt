package dev.edulpn.cardscanner.features.card

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ChoicePicker
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.MoveSheet
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.SectionHeader
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.finishName
import dev.edulpn.cardscanner.features.ui.languageName

/** "Commander Masters #1 · 2023", the line that tells printings apart. */
fun printingLabel(printing: Printing): String =
    "${printing.setName} #${printing.collectorNumber.value} · ${printing.releasedAt.take(4)}"

private sealed interface CopyDialog {
    val row: CopyRow

    data class Edit(override val row: CopyRow) : CopyDialog
    data class Move(override val row: CopyRow) : CopyDialog
    data class Remove(override val row: CopyRow) : CopyDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardScreen(viewModel: CardViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    var dialog by remember { mutableStateOf<CopyDialog?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.name.orEmpty()) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Scryfall doesn't list this card, and you don't have a copy of it.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "add") { AddCopyPanel(current.value, onAdd = viewModel::add, onAddToDeckList = viewModel::addToDeckList) }
                    item(key = "copies-header") { SectionHeader("Your copies (${current.value.copies.size})") }
                    if (current.value.copies.isEmpty()) {
                        item(key = "no-copies") { Text("You don't have this card yet.", Modifier.padding(16.dp)) }
                    }
                    items(current.value.copies, key = { it.copy.id.value }) { row ->
                        CopyRowItem(
                            row,
                            onEdit = { dialog = CopyDialog.Edit(row) },
                            onMove = { dialog = CopyDialog.Move(row) },
                            onRemove = { dialog = CopyDialog.Remove(row) },
                        )
                    }
                }
            }
        }
    }

    when (val open = dialog) {
        is CopyDialog.Edit -> EditCopyDialog(
            row = open.row,
            printings = loaded?.printings.orEmpty(),
            onSave = { printing, finish, condition ->
                dialog = null
                viewModel.edit(open.row.copy.id, printing, finish, condition)
            },
            onDismiss = { dialog = null },
        )
        is CopyDialog.Move -> MoveSheet(
            title = "Move this card to…",
            targets = loaded?.targets.orEmpty().filter { it.container.id != open.row.copy.containerId },
            onMove = { target, zone ->
                dialog = null
                viewModel.move(open.row.copy.id, target, zone)
            },
            onDismiss = { dialog = null },
        )
        is CopyDialog.Remove -> ConfirmDialog(
            title = "Remove this card?",
            text = "It's removed from your collection. You can undo this.",
            confirmLabel = "Remove",
            onConfirm = {
                dialog = null
                viewModel.remove(open.row.copy.id)
            },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun AddCopyPanel(
    state: CardScreenState,
    onAdd: (Printing, Finish, Condition, Int, ContainerId) -> Unit,
    onAddToDeckList: (Printing) -> Unit,
) {
    if (state.printings.isEmpty()) {
        Text("Scryfall no longer lists this card, so new copies can't be added.", Modifier.padding(16.dp))
        return
    }
    var printing by remember(state.printings) { mutableStateOf(state.printings.first()) }
    var finish by remember(printing) { mutableStateOf(printing.finishes.minBy { it.ordinal }) }
    var condition by remember { mutableStateOf(Condition.NM) }
    var count by remember { mutableStateOf(1) }
    var target by remember(state.addTarget) { mutableStateOf(state.addTarget) }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CardImage(printing.imageUrl, printing.name, Modifier.width(220.dp).align(Alignment.CenterHorizontally))
        ChoicePicker("Printing", printing, state.printings, ::printingLabel, { printing = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            printing.finishes.sortedBy { it.ordinal }.forEach { option ->
                FilterChip(selected = option == finish, onClick = { finish = option }, label = { Text(finishName(option)) })
            }
        }
        ChoicePicker("Condition", condition, Condition.entries, { it.name }, { condition = it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("How many", Modifier.weight(1f))
            TextButton(onClick = { if (count > 1) count-- }) { Text("−") }
            Text("$count", Modifier.testTag("count"))
            TextButton(onClick = { count++ }) { Text("+") }
        }
        ChoicePicker("Add to", target, state.targets.map { it.container }, { it.name }, { target = it })
        Button(
            onClick = { onAdd(printing, finish, condition, count, target.id) },
            modifier = Modifier.fillMaxWidth().testTag("add-copies"),
        ) {
            Text(if (count == 1) "Add a copy" else "Add $count copies")
        }
        state.deck?.let { deck ->
            OutlinedButton(onClick = { onAddToDeckList(printing) }, modifier = Modifier.fillMaxWidth()) {
                Text("Add to ${deck.name}'s list without a copy")
            }
        }
    }
}

/** A copy's condition, language and location, followed by its saved note when present. */
fun copyDetails(row: CopyRow): String {
    val language = row.copy.language.takeIf { it != row.printing?.language }?.let { language ->
        languageName(language) + row.printedName?.let { ": $it" }.orEmpty()
    }
    val summary = listOfNotNull(finishName(row.copy.finish), row.copy.condition.name, language, "in ${row.location.name}").joinToString(" · ")
    return if (row.copy.notes.isBlank()) summary else "$summary\n${row.copy.notes}"
}

@Composable
private fun CopyRowItem(row: CopyRow, onEdit: () -> Unit, onMove: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(row.printing?.let(::printingLabel) ?: "A printing Scryfall no longer lists") },
        supportingContent = { Text(copyDetails(row)) },
        trailingContent = {
            Box {
                TextButton(onClick = { menu = true }) { Text("Change") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Move") }, onClick = { menu = false; onMove() })
                    DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; onRemove() })
                }
            }
        },
    )
}

@Composable
private fun EditCopyDialog(
    row: CopyRow,
    printings: List<Printing>,
    onSave: (Printing, Finish, Condition) -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = row.printing ?: printings.firstOrNull()
    if (initial == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Can't edit this copy") },
            text = { Text("Scryfall no longer lists any printing of this card. You can still move or remove it.") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
        return
    }
    var printing by remember { mutableStateOf(initial) }
    var finish by remember(printing) {
        mutableStateOf(if (row.copy.finish in printing.finishes) row.copy.finish else printing.finishes.minBy { it.ordinal })
    }
    var condition by remember { mutableStateOf(row.copy.condition) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit copy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoicePicker("Printing", printing, printings, ::printingLabel, { printing = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    printing.finishes.sortedBy { it.ordinal }.forEach { option ->
                        FilterChip(selected = option == finish, onClick = { finish = option }, label = { Text(finishName(option)) })
                    }
                }
                ChoicePicker("Condition", condition, Condition.entries, { it.name }, { condition = it })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(printing, finish, condition) }, modifier = Modifier.testTag("confirm")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
