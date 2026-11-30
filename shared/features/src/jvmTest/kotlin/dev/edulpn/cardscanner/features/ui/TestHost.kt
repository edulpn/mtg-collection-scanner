package dev.edulpn.cardscanner.features.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.edulpn.cardscanner.domain.catalog.Printing

/** Wraps a screen the way the app shell does: the Material theme, the shared snackbar host and a resumed lifecycle. */
@Composable
fun TestHost(content: @Composable () -> Unit) {
    val owner = remember { ResumedLifecycleOwner() }
    val snackbars = remember { SnackbarHostState() }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalSnackbars provides snackbars) {
        MaterialTheme { content() }
    }
}

private class ResumedLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry.createUnsafe(this)
    override val lifecycle: Lifecycle get() = registry

    init {
        registry.currentState = Lifecycle.State.RESUMED
    }
}

/** The same printing without image URLs, so UI tests never start an image download. */
fun Printing.withoutImages(): Printing = copy(thumbnailUrl = null, imageUrl = null)
