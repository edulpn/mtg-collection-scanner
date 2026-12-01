package dev.edulpn.cardscanner.platform.camera

import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.recognition.image.PixelImage
import kotlinx.coroutines.flow.StateFlow

/**
 * The device's camera (spec §4.1). The platform opens it while its viewfinder is on screen and closes it when the
 * viewfinder leaves, so nothing here opens or closes it.
 */
interface CameraSource {
    val status: StateFlow<CameraStatus>

    /**
     * Focuses on the middle of [area], takes one picture and returns the part of it inside [area], upright, scaled
     * down so its longer side is at most [longSide] pixels. The pixels are the caller's: nothing else holds on to
     * them. Throws [CameraFailure] when the camera isn't ready or the picture can't be taken.
     */
    suspend fun capture(area: FrameArea, longSide: Int): PixelImage

    /** Multiplies the zoom by [factor], within the camera's limits. Does nothing while the camera isn't open. */
    fun zoomBy(factor: Double)
}

class CameraFailure(message: String, cause: Throwable? = null) : Exception(message, cause)
