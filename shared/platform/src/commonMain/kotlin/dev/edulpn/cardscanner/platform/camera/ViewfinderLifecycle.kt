package dev.edulpn.cardscanner.platform.camera

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/** Rebind on foregrounding so CameraX reapplies the viewfinder's saved settings. */
internal suspend fun runCameraWhileStarted(
    started: Flow<Boolean>,
    open: suspend () -> Unit,
    close: () -> Unit,
) {
    started.distinctUntilChanged().collectLatest { isStarted ->
        if (!isStarted) return@collectLatest
        try {
            open()
            awaitCancellation()
        } finally {
            close()
        }
    }
}
