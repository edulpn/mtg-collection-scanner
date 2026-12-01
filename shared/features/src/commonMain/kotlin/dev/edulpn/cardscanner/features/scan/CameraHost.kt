package dev.edulpn.cardscanner.features.scan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent

/** The host's camera pieces (spec §4.1), like FilePicker: the permission to use the camera and the viewfinder. */
interface CameraHost {
    /** True when the app may use the camera. */
    fun hasCameraAccess(): Boolean

    /** Asks the user for the camera. [onResult] gets false when they refuse, or when the system no longer asks. */
    fun requestCameraAccess(onResult: (Boolean) -> Unit)

    /** Opens this app's page in the system settings, where a refused permission can be given after all. */
    fun openAppSettings()

    /**
     * True for a key-down that a held key repeats, where the platform says so (Android does). The scan screen also
     * keeps track itself, so a host that can't tell returns false.
     */
    fun isKeyRepeat(event: KeyEvent): Boolean = false

    /** The live camera picture, filling [modifier]'s bounds with the whole picture (aspect 3:4, upright). */
    @Composable
    fun Viewfinder(modifier: Modifier)
}

val LocalCameraHost = staticCompositionLocalOf<CameraHost> {
    error("No camera host: show screens inside the app shell, which provides one.")
}
