package dev.edulpn.cardscanner.features.changes

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import dev.edulpn.cardscanner.features.HistoryRoute
import org.koin.compose.viewmodel.koinViewModel

fun NavGraphBuilder.changesDestinations(navController: NavController) {
    composable<HistoryRoute> {
        HistoryScreen(viewModel = koinViewModel(), onBack = { navController.popBackStack() })
    }
}
