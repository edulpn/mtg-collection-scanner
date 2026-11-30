package dev.edulpn.cardscanner.features.attention

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import dev.edulpn.cardscanner.features.CardRoute
import dev.edulpn.cardscanner.features.NeedsAttentionRoute
import org.koin.compose.viewmodel.koinViewModel

fun NavGraphBuilder.attentionDestinations(navController: NavController) {
    composable<NeedsAttentionRoute> {
        NeedsAttentionScreen(
            viewModel = koinViewModel(),
            onOpenCard = { navController.navigate(CardRoute(it.value)) },
            onBack = { navController.popBackStack() },
        )
    }
}
