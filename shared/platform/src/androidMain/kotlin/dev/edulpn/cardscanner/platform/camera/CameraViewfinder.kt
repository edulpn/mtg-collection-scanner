package dev.edulpn.cardscanner.platform.camera

import androidx.camera.compose.CameraXViewfinder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map

/**
 * The camera's live picture. The camera is open exactly while this is on screen, and the screen stays on meanwhile:
 * a phone lying in the stand gets no touches for minutes at a time.
 */
@Composable
fun CameraViewfinder(camera: CameraXCamera, modifier: Modifier = Modifier) {
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    LaunchedEffect(camera, owner, view) {
        view.keepScreenOn = true
        runCameraWhileStarted(
            started = owner.lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) },
            open = { camera.open(owner) },
            close = { camera.close(owner) },
        )
    }
    DisposableEffect(camera, owner, view) {
        onDispose {
            camera.close(owner)
            view.keepScreenOn = camera.opening.value != null
        }
    }
    val request by camera.surfaceRequest.collectAsStateWithLifecycle()
    val opening by camera.opening.collectAsStateWithLifecycle()
    // A screen that is fading out while the next one has the camera shows nothing: a surface request is answered once.
    if (opening?.owner === owner) request?.let { CameraXViewfinder(surfaceRequest = it, modifier = modifier) }
}
