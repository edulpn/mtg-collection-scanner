package dev.edulpn.cardscanner.features.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf

/** The app's one snackbar host. The Undo snackbar and every screen's messages share it, so they never stack. */
val LocalSnackbars = staticCompositionLocalOf<SnackbarHostState> {
    error("No snackbar host: show screens inside the app shell, which provides one.")
}

/** Shows [message] in the app's snackbar, then reports it shown so the ViewModel clears it. */
@Composable
fun ScreenMessage(message: String?, onShown: () -> Unit) {
    val snackbars = LocalSnackbars.current
    LaunchedEffect(message) {
        if (message != null) {
            snackbars.showSnackbar(message)
            onShown()
        }
    }
}
