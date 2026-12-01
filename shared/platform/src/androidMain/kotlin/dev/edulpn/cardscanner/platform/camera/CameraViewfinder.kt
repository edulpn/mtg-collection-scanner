package dev.edulpn.cardscanner.platform.camera

import androidx.camera.compose.CameraXViewfinder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The camera's live picture. The camera is open exactly while this is on screen, and the screen stays on meanwhile:
 * a phone lying in the stand gets no touches for minutes at a time.
 */
@Composable
fun CameraViewfinder(camera: CameraXCamera, modifier: Modifier = Modifier) {
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    LaunchedEffect(camera, owner) { camera.open(owner) }
    DisposableEffect(camera, owner, view) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            camera.close(owner)
        }
    }
    val request by camera.surfaceRequest.collectAsStateWithLifecycle()
    val openFor by camera.owner.collectAsStateWithLifecycle()
    // A screen that is fading out while the next one has the camera shows nothing: a surface request is answered once.
    if (openFor === owner) request?.let { CameraXViewfinder(surfaceRequest = it, modifier = modifier) }
}
