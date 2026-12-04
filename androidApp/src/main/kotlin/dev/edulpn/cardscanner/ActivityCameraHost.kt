package dev.edulpn.cardscanner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.core.content.ContextCompat
import dev.edulpn.cardscanner.features.scan.CameraHost
import dev.edulpn.cardscanner.platform.camera.CameraViewfinder
import dev.edulpn.cardscanner.platform.camera.CameraXCamera
import org.koin.android.ext.android.inject

/** The camera permission and the viewfinder over CameraX. Create it as a field of the activity, like the file picker. */
class ActivityCameraHost(private val activity: ComponentActivity) : CameraHost {
    private val camera: CameraXCamera by activity.inject()
    private var pending: ((Boolean) -> Unit)? = null

    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending?.invoke(granted)
        pending = null
    }

    override fun hasCameraAccess(): Boolean =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun requestCameraAccess(onResult: (Boolean) -> Unit) {
        if (hasCameraAccess()) {
            onResult(true)
            return
        }
        pending = onResult
        permission.launch(Manifest.permission.CAMERA)
    }

    override fun openAppSettings() {
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }

    override fun isKeyRepeat(event: KeyEvent): Boolean = event.nativeKeyEvent.repeatCount > 0

    @Composable
    override fun Viewfinder(modifier: Modifier) = CameraViewfinder(camera, modifier)
}
