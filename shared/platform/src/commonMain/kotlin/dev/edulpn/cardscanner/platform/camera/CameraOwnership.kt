package dev.edulpn.cardscanner.platform.camera

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tracks which viewfinder may bind the shared camera and publish a preview. Used on the UI thread. */
internal class CameraOwnership<Owner : Any> {
    class Opening<Owner : Any>(val owner: Owner)

    private val active = MutableStateFlow<Opening<Owner>?>(null)
    val opening = active.asStateFlow()

    fun begin(owner: Owner): Opening<Owner> = Opening(owner).also { active.value = it }

    fun isCurrent(opening: Opening<Owner>): Boolean = active.value === opening

    fun end(owner: Owner): Boolean {
        if (active.value?.owner !== owner) return false
        active.value = null
        return true
    }
}
