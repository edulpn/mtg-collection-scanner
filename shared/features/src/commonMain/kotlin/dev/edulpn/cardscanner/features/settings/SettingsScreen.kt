package dev.edulpn.cardscanner.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.features.catalog.CatalogStatus

/** The notices spec §10 requires. */
const val LEGAL_NOTICE =
    "Card Scanner is free software under the GNU General Public License v3.0.\n\n" +
        "Card data and images are provided by Scryfall. This app is not affiliated with or endorsed by Scryfall.\n\n" +
        "Card Scanner is unofficial Fan Content permitted under the Fan Content Policy. Not approved/endorsed by Wizards. " +
        "Portions of the materials used are property of Wizards of the Coast. ©Wizards of the Coast LLC."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(catalogStatus: CatalogStatus, onSyncNow: () -> Unit, onBack: () -> Unit, onOpenBackups: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Card data", style = MaterialTheme.typography.titleMedium)
            val meta = when (catalogStatus) {
                is CatalogStatus.Ready -> catalogStatus.meta
                is CatalogStatus.Installing -> catalogStatus.current
                is CatalogStatus.NeedsDownloadConsent -> null
            }
            meta?.let {
                Text("Scryfall data from ${it.bulkUpdatedAt}")
                Text("${it.printingCount} printings")
            }
            val syncing = catalogStatus is CatalogStatus.Installing
            Button(onClick = onSyncNow, enabled = !syncing) { Text(if (syncing) "Syncing…" else "Sync now") }
            HorizontalDivider()
            Text("Backups", style = MaterialTheme.typography.titleMedium)
            Text("Save copies of your collection, or restore one.")
            Button(onClick = onOpenBackups) { Text("Manage backups") }
            HorizontalDivider()
            Text("About", style = MaterialTheme.typography.titleMedium)
            Text(LEGAL_NOTICE, style = MaterialTheme.typography.bodySmall)
        }
    }
}
