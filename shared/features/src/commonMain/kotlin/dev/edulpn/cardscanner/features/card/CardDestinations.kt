package dev.edulpn.cardscanner.features.card

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.features.CardRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

fun NavGraphBuilder.cardDestinations(navController: NavController) {
    composable<CardRoute> { entry ->
        val route = entry.toRoute<CardRoute>()
        CardScreen(
            viewModel = koinViewModel<CardViewModel> { parametersOf(route.oracleId, route.contextContainerId) },
            onBack = { navController.popBackStack() },
        )
    }
}
