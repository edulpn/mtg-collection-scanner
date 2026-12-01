package dev.edulpn.cardscanner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.edulpn.cardscanner.features.App

class MainActivity : ComponentActivity() {
    // A field, not a local: the pickers must be registered before the activity starts.
    private val filePicker = ActivityFilePicker(this)
    private val cameraHost = ActivityCameraHost(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App(filePicker, cameraHost) }
    }
}
