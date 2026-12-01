package dev.edulpn.cardscanner.features.collection

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.features.CardRoute
import dev.edulpn.cardscanner.features.ContainerRoute
import dev.edulpn.cardscanner.features.DeckRoute
import dev.edulpn.cardscanner.features.HistoryRoute
import dev.edulpn.cardscanner.features.NeedsAttentionRoute
import dev.edulpn.cardscanner.features.ScanRoute
import dev.edulpn.cardscanner.features.SearchRoute
import dev.edulpn.cardscanner.features.SettingsRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

fun NavGraphBuilder.collectionDestinations(navController: NavController) {
    composable<ContainerRoute> { entry ->
        val route = entry.toRoute<ContainerRoute>()
        val isHome = route.containerId == ContainerId.UNSORTED.value
        ContainerScreen(
            viewModel = koinViewModel<ContainerViewModel> { parametersOf(route.containerId) },
            onOpenFolder = { navController.navigate(ContainerRoute(it.value)) },
            onOpenDeck = { navController.navigate(DeckRoute(it.value)) },
            onOpenCard = { oracleId, context -> navController.navigate(CardRoute(oracleId.value, context.value)) },
            onAddCards = { navController.navigate(SearchRoute(contextContainerId = it.value)) },
            onScan = { navController.navigate(ScanRoute(it.value, ScanIntent.NEW_CARDS.name)) { launchSingleTop = true } },
            onOpenHistory = { navController.navigate(HistoryRoute) },
            onOpenSettings = { navController.navigate(SettingsRoute) },
            onOpenNeedsAttention = { navController.navigate(NeedsAttentionRoute) },
            onBack = if (isHome) null else ({ navController.popBackStack() }),
        )
    }
}
