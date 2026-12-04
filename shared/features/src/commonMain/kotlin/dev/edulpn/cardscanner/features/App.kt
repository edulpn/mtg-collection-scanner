package dev.edulpn.cardscanner.features

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.attention.attentionDestinations
import dev.edulpn.cardscanner.features.backup.FilePicker
import dev.edulpn.cardscanner.features.backup.LocalFilePicker
import dev.edulpn.cardscanner.features.backup.backupDestinations
import dev.edulpn.cardscanner.features.card.cardDestinations
import dev.edulpn.cardscanner.features.catalog.CatalogGate
import dev.edulpn.cardscanner.features.catalog.CatalogStatus
import dev.edulpn.cardscanner.features.catalog.CatalogViewModel
import dev.edulpn.cardscanner.features.changes.UndoViewModel
import dev.edulpn.cardscanner.features.changes.changesDestinations
import dev.edulpn.cardscanner.features.collection.collectionDestinations
import dev.edulpn.cardscanner.features.deck.deckDestinations
import dev.edulpn.cardscanner.features.recovery.CollectionGate
import dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel
import dev.edulpn.cardscanner.features.recovery.RecoveryScreen
import dev.edulpn.cardscanner.features.scan.CameraHost
import dev.edulpn.cardscanner.features.scan.LocalCameraHost
import dev.edulpn.cardscanner.features.scan.scanDestinations
import dev.edulpn.cardscanner.features.search.CardSearchScreen
import dev.edulpn.cardscanner.features.settings.SettingsScreen
import dev.edulpn.cardscanner.features.ui.LocalSnackbars
import dev.edulpn.cardscanner.features.ui.ViewState
import org.koin.compose.viewmodel.koinViewModel

/**
 * The whole app. [filePicker] is the host's document pickers (spec §4.1): the Android activity provides one over the
 * Storage Access Framework. [cameraHost] is its camera permission and viewfinder.
 */
@Composable
fun App(filePicker: FilePicker, cameraHost: CameraHost) {
    MaterialTheme {
        val snackbars = remember { SnackbarHostState() }
        CompositionLocalProvider(
            LocalSnackbars provides snackbars,
            LocalFilePicker provides filePicker,
            LocalCameraHost provides cameraHost,
        ) {
            Box(Modifier.fillMaxSize()) {
                val health = koinViewModel<CollectionHealthViewModel>()
                val healthState by health.state.collectAsStateWithLifecycle()
                // The collection opens before anything else: no screen, and no catalog check, runs over one that can't.
                CollectionGate(
                    state = healthState,
                    recovery = { error -> RecoveryScreen(error, backupViewModel = koinViewModel(), onRetry = health::retry) },
                ) {
                    val undoViewModel = koinViewModel<UndoViewModel>()
                    val catalogViewModel = koinViewModel<CatalogViewModel>()
                    val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
                    CatalogGate(
                        state = catalogState,
                        onDownload = catalogViewModel::downloadNow,
                        onRetry = catalogViewModel::retry,
                    ) { status ->
                        AppNavHost(catalogStatus = status, onSyncNow = catalogViewModel::syncNow, onScanning = undoViewModel::mute)
                    }
                    UndoSnackbar(viewModel = undoViewModel, snackbars = snackbars)
                }
                // Above bottom bars (selection bars, Fill), which are about 80 dp tall.
                SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
            }
        }
    }
}

/** Shows each change with Undo (spec §6.6). Choosing Undo undoes that batch; anything else dismisses it. */
@Composable
private fun UndoSnackbar(viewModel: UndoViewModel, snackbars: SnackbarHostState) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snack = (state as? ViewState.Loaded)?.value ?: return
    LaunchedEffect(snack) {
        val batchId = snack.batchId
        val result = snackbars.showSnackbar(
            message = snack.text,
            actionLabel = if (batchId != null) "Undo" else null,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed && batchId != null) viewModel.undo(batchId) else viewModel.dismissed(snack)
    }
}

@Composable
private fun AppNavHost(catalogStatus: CatalogStatus, onSyncNow: () -> Unit, onScanning: (Boolean) -> Unit) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = ContainerRoute(ContainerId.UNSORTED.value)) {
        collectionDestinations(navController)
        deckDestinations(navController)
        cardDestinations(navController)
        changesDestinations(navController)
        attentionDestinations(navController)
        backupDestinations(navController)
        scanDestinations(navController, onScanning)
        composable<SearchRoute> { entry ->
            val route = entry.toRoute<SearchRoute>()
            CardSearchScreen(
                viewModel = koinViewModel(),
                catalogStatus = catalogStatus,
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onOpenCard = { navController.navigate(CardRoute(it.value, route.contextContainerId)) },
                onBack = { navController.popBackStack() },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                catalogStatus = catalogStatus,
                onSyncNow = onSyncNow,
                onBack = { navController.popBackStack() },
                onOpenBackups = { navController.navigate(BackupRoute) },
            )
        }
    }
}
