package dev.edulpn.cardscanner.features.deck

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.features.CardRoute
import dev.edulpn.cardscanner.features.DeckRoute
import dev.edulpn.cardscanner.features.FillMissingRoute
import dev.edulpn.cardscanner.features.HistoryRoute
import dev.edulpn.cardscanner.features.ScanRoute
import dev.edulpn.cardscanner.features.SearchRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

fun NavGraphBuilder.deckDestinations(navController: NavController) {
    composable<DeckRoute> { entry ->
        val route = entry.toRoute<DeckRoute>()
        DeckScreen(
            viewModel = koinViewModel<DeckViewModel> { parametersOf(route.deckId) },
            onOpenCard = { navController.navigate(CardRoute(it.value, contextContainerId = route.deckId)) },
            onAddCards = { navController.navigate(SearchRoute(contextContainerId = route.deckId)) },
            onScan = { navController.navigate(ScanRoute(route.deckId, it.name)) { launchSingleTop = true } },
            onFillMissing = { navController.navigate(FillMissingRoute(route.deckId)) },
            onOpenHistory = { navController.navigate(HistoryRoute) },
            onBack = { navController.popBackStack() },
        )
    }
    composable<FillMissingRoute> { entry ->
        val route = entry.toRoute<FillMissingRoute>()
        FillMissingScreen(
            viewModel = koinViewModel<FillMissingViewModel> { parametersOf(route.deckId) },
            onDone = { navController.popBackStack() },
            onBack = { navController.popBackStack() },
        )
    }
}
