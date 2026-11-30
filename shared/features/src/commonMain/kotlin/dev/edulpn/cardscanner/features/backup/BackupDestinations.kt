package dev.edulpn.cardscanner.features.backup

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import dev.edulpn.cardscanner.features.BackupRoute
import org.koin.compose.viewmodel.koinViewModel

fun NavGraphBuilder.backupDestinations(navController: NavController) {
    composable<BackupRoute> {
        BackupScreen(viewModel = koinViewModel(), onBack = { navController.popBackStack() })
    }
}
