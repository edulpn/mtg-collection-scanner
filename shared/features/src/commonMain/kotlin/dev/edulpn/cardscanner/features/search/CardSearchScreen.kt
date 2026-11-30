package dev.edulpn.cardscanner.features.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.features.catalog.CatalogBanner
import dev.edulpn.cardscanner.features.catalog.CatalogStatus
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.formatMoney

private const val CARD_ASPECT_RATIO = 63f / 88f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardSearchScreen(
    viewModel: CardSearchViewModel,
    catalogStatus: CatalogStatus,
    onOpenSettings: () -> Unit,
    onOpenCard: (OracleId) -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Card search") },
                navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("Back") } },
                actions = { TextButton(onClick = onOpenSettings) { Text("Settings") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            CatalogBanner(catalogStatus)
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::onQueryChange,
                label = { Text("Card name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Searching…", showProgress = true)
                ViewState.Empty -> CenteredMessage(
                    if (query.isBlank()) "Type at least two letters of a card name." else "No cards match \"$query\".",
                )
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> SearchResults(current.value, onOpenCard)
            }
        }
    }
}

@Composable
private fun SearchResults(results: List<CardSearchResult>, onOpenCard: (OracleId) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(results, key = { it.oracleId.value }) { SearchResultRow(it, onOpenCard) }
    }
}

@Composable
private fun SearchResultRow(result: CardSearchResult, onOpenCard: (OracleId) -> Unit) {
    val printing = result.printing
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onOpenCard(result.oracleId) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Full card image, uncropped and undistorted (spec §7.9).
        AsyncImage(
            model = printing.thumbnailUrl,
            contentDescription = printing.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(56.dp).aspectRatio(CARD_ASPECT_RATIO),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(printing.name, style = MaterialTheme.typography.titleMedium)
            Text("${printing.setName} · #${printing.collectorNumber.value}", style = MaterialTheme.typography.bodySmall)
        }
        printing.prices.usd?.let { Text(formatMoney(it), style = MaterialTheme.typography.bodyMedium) }
    }
}
