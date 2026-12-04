package dev.edulpn.cardscanner.features.scan

import androidx.compose.runtime.DisposableEffect
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.features.ScanRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** [onScanning] is told when the scan screen is on screen, so the app can keep its own snackbars quiet meanwhile. */
fun NavGraphBuilder.scanDestinations(navController: NavController, onScanning: (Boolean) -> Unit) {
    composable<ScanRoute> { entry ->
        val route = entry.toRoute<ScanRoute>()
        DisposableEffect(Unit) {
            onScanning(true)
            onDispose { onScanning(false) }
        }
        ScanScreen(
            viewModel = koinViewModel<ScanViewModel> { parametersOf(route.targetId, route.intent) },
            // Only while this screen is the top one: a second tap during the transition must not pop the screen under it.
            onDone = { if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack() },
        )
    }
}
