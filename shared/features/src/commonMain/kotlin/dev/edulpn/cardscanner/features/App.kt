package dev.edulpn.cardscanner.features

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.edulpn.cardscanner.features.catalog.CatalogGate
import dev.edulpn.cardscanner.features.catalog.CatalogStatus
import dev.edulpn.cardscanner.features.catalog.CatalogViewModel
import dev.edulpn.cardscanner.features.search.CardSearchScreen
import dev.edulpn.cardscanner.features.settings.SettingsScreen
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun App() {
    MaterialTheme {
        val catalogViewModel = koinViewModel<CatalogViewModel>()
        val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
        CatalogGate(
            state = catalogState,
            onDownload = catalogViewModel::downloadNow,
            onRetry = catalogViewModel::retry,
        ) { status ->
            AppNavHost(catalogStatus = status, onSyncNow = catalogViewModel::syncNow)
        }
    }
}

@Composable
private fun AppNavHost(catalogStatus: CatalogStatus, onSyncNow: () -> Unit) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = SearchRoute()) {
        composable<SearchRoute> {
            CardSearchScreen(
                viewModel = koinViewModel(),
                catalogStatus = catalogStatus,
                onOpenSettings = { navController.navigate(SettingsRoute) },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(catalogStatus = catalogStatus, onSyncNow = onSyncNow, onBack = { navController.popBackStack() })
        }
    }
}
