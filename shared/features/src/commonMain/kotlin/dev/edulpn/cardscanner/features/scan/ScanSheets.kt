package dev.edulpn.cardscanner.features.scan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.features.card.printingLabel
import dev.edulpn.cardscanner.features.ui.CARD_LANGUAGES
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.ChoicePicker
import dev.edulpn.cardscanner.features.ui.SectionHeader

private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/** A price in the copy's existing currency, defaulting to US dollars for a new price. */
fun parsePrice(text: String, currency: Currency = Currency.USD): Money? = Money.parseOrNull(text, currency)

/** True for blank text (no price) and for text [parsePrice] understands. */
fun isPriceText(text: String): Boolean = text.isBlank() || parsePrice(text) != null

/** True for blank text (no date) and for `yyyy-MM-dd`. */
fun isDateText(text: String): Boolean = text.isBlank() || ISO_DATE.matches(text.trim())

/** How many of the committed cards "Undo last…" offers to take back: 1, 2, 3 and 5 when fewer than [committed], then all. */
fun undoChoices(committed: Int): List<Int> = (listOf(1, 2, 3, 5).filter { it < committed } + committed).filter { it > 0 }

private fun priceText(money: Money?): String =
    money?.let { "${it.minorUnits / 100}.${(it.minorUnits % 100).toString().padStart(2, '0')}" }.orEmpty()

/** "Undo last…": how many of the committed cards to take back out. */
@Composable
fun UndoLastDialog(committed: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Undo last…") },
        text = {
            Column {
                undoChoices(committed).forEach { count ->
                    val all = count == committed
                    ListItem(
                        headlineContent = { Text(if (all) "All $count" else "Last $count") },
                        modifier = Modifier.clickable { onPick(count) }.testTag(if (all) "undo-all" else "undo-$count"),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The sheet of one tray card (spec §5.8): printing, "Wrong card", "More options" and the way to take it out again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardSheet(
    open: OpenCard,
    onChoose: (Printing) -> Unit,
    onSearch: (String) -> Unit,
    onEdit: (CopyDetails) -> Unit,
    onRemove: () -> Unit,
    onForget: () -> Unit,
    onDismiss: () -> Unit,
) {
    val item = open.card.item
    var editing by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CardImage(open.card.image, open.card.name, Modifier.width(96.dp))
                photoBesideTheGuess(open.card)?.let { photo ->
                    CardImage(photo, "Your photo of the card", Modifier.width(96.dp).testTag("scan-photo"))
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(open.card.name, style = MaterialTheme.typography.titleMedium)
                    Text(trayStatusLabel(item.status), style = MaterialTheme.typography.bodyMedium)
                    item.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            if (open.printings.isNotEmpty()) {
                // Until the card is in the collection the printing shown is only a guess, so nothing is ticked yet.
                SectionHeader(if (item.status.isCommitted) "Printing" else "Which printing is it?")
                open.printings.forEach { printing ->
                    val current = item.status.isCommitted && printing.id == item.printing?.id
                    ListItem(
                        headlineContent = { Text((if (current) "✓ " else "") + printingLabel(printing)) },
                        modifier = Modifier.clickable { onChoose(printing) }.testTag("printing-${printing.id.value}"),
                    )
                }
            }
            SectionHeader("Wrong card?")
            item.reading.candidates
                .map { it.printing }
                .distinctBy { it.oracleId }
                .filter { it.oracleId != item.printing?.oracleId }
                .forEach { printing ->
                    ListItem(
                        headlineContent = { Text(printing.name) },
                        supportingContent = { Text(printingLabel(printing)) },
                        modifier = Modifier.clickable { onChoose(printing) }.testTag("candidate-${printing.id.value}"),
                    )
                }
            OutlinedTextField(
                value = open.query,
                onValueChange = onSearch,
                label = { Text("Search by name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("wrong-card-search"),
            )
            open.results.forEach { result ->
                ListItem(
                    headlineContent = { Text(result.printing.name) },
                    supportingContent = { Text(printingLabel(result.printing)) },
                    modifier = Modifier.clickable { onChoose(result.printing) }.testTag("result-${result.printing.id.value}"),
                )
            }
            if (open.copy != null) {
                OutlinedButton(
                    onClick = { editing = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("more-options"),
                ) { Text("More options") }
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.status.isCommitted) {
                    Button(onClick = onRemove, modifier = Modifier.fillMaxWidth().testTag("remove-card")) { Text("Undo this card") }
                    OutlinedButton(onClick = onForget, modifier = Modifier.fillMaxWidth().testTag("forget-card")) {
                        Text("Remove from the tray only")
                    }
                } else {
                    Button(onClick = onRemove, modifier = Modifier.fillMaxWidth().testTag("remove-card")) { Text("Discard") }
                }
            }
        }
    }
    if (editing && open.copy != null) {
        CopyDetailsDialog(
            copy = open.copy,
            onSave = {
                editing = false
                onEdit(it)
            },
            onDismiss = { editing = false },
        )
    }
}

/** "More options": condition, language, price paid, date acquired, notes and flags of a scanned copy. */
@Composable
private fun CopyDetailsDialog(copy: Copy, onSave: (CopyDetails) -> Unit, onDismiss: () -> Unit) {
    var condition by remember { mutableStateOf(copy.condition) }
    var language by remember { mutableStateOf(copy.language) }
    var price by remember { mutableStateOf(priceText(copy.pricePaid)) }
    var date by remember { mutableStateOf(copy.acquiredOn.orEmpty()) }
    var notes by remember { mutableStateOf(copy.notes) }
    var flags by remember { mutableStateOf(copy.flags) }
    val currency = copy.pricePaid?.currency ?: Currency.USD
    val languages = if (CARD_LANGUAGES.any { it.first == language }) CARD_LANGUAGES else CARD_LANGUAGES + (language to language.code)
    val valid = isPriceText(price) && isDateText(date)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("More options") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoicePicker("Condition", condition, Condition.entries, { it.name }, { condition = it })
                ChoicePicker("Language", language, languages.map { it.first }, { code -> languages.first { it.first == code }.second }, { language = it })
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it },
                    label = { Text("Price paid (${currency.name})") },
                    isError = !isPriceText(price),
                    supportingText = { if (!isPriceText(price)) Text("Use a price such as 12.50.") },
                    singleLine = true,
                    modifier = Modifier.testTag("price-paid"),
                )
                OutlinedTextField(
                    value = date,
                    onValueChange = { date = it },
                    label = { Text("Date acquired (yyyy-MM-dd)") },
                    isError = !isDateText(date),
                    supportingText = { if (!isDateText(date)) Text("Use a date such as 2026-11-30.") },
                    singleLine = true,
                    modifier = Modifier.testTag("acquired-on"),
                )
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.testTag("notes"))
                CopyFlag.entries.forEach { flag ->
                    Row(
                        Modifier.fillMaxWidth().clickable { flags = if (flag in flags) flags - flag else flags + flag },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = flag in flags, onCheckedChange = { flags = if (it) flags + flag else flags - flag })
                        Text(flagName(flag))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        CopyDetails(
                            condition = condition,
                            language = language,
                            pricePaid = parsePrice(price, currency),
                            acquiredOn = date.trim().ifEmpty { null },
                            notes = notes,
                            flags = flags,
                        ),
                    )
                },
                enabled = valid,
                modifier = Modifier.testTag("confirm"),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun flagName(flag: CopyFlag): String = when (flag) {
    CopyFlag.SIGNED -> "Signed"
    CopyFlag.ALTERED -> "Altered"
    CopyFlag.MISPRINT -> "Misprint"
    CopyFlag.PROXY -> "Proxy"
}
