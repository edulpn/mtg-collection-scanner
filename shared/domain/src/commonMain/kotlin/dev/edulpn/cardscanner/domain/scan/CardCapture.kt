package dev.edulpn.cardscanner.domain.scan

import kotlinx.coroutines.flow.StateFlow

/** A rectangle in the camera's picture, as fractions of its width and height. `(0, 0)` is the top-left corner. */
data class FrameArea(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init {
        require(left >= 0.0 && top >= 0.0 && right <= 1.0 && bottom <= 1.0 && left < right && top < bottom) {
            "Not an area inside the picture: $left, $top, $right, $bottom"
        }
    }
}

/** Whether the camera can take a picture right now. */
sealed interface CameraStatus {
    /** Not open yet: the viewfinder isn't on screen, or the camera is still starting. */
    data object Starting : CameraStatus

    data object Ready : CameraStatus

    /** The camera can't be used; [reason] is shown to the user as it is (spec §11.1). */
    data class Unavailable(val reason: String) : CameraStatus
}

/** One captured card: what recognition made of it, and the platform's reference to its photo (spec §7.9). */
data class CapturedCard(val reading: ScanReading, val photo: String?)

/** No picture could be taken. A picture nothing could be read from is not a failure: it is [ScanReading.UNREADABLE]. */
class CaptureFailed(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The camera and recognition, as a scan session sees them (spec §5): one call takes a card's picture and says what
 * the card is. One instance serves one scan session.
 */
interface CardCapture {
    val camera: StateFlow<CameraStatus>

    /** The part of the viewfinder the card has to fill. The scan screen draws it; the picture is cut to it. */
    val guide: FrameArea

    /** Gets recognition ready (it builds its name index from the catalog), so the first card doesn't wait for that. */
    suspend fun prepare()

    /**
     * The shutter button or a volume key (spec §5.3). Returns null while another capture is still running, so a
     * double press doesn't scan one card twice. Throws [CaptureFailed] when no picture could be taken.
     */
    suspend fun capture(): CapturedCard?

    /**
     * A pinch on the viewfinder: zooms in ([factor] above 1) or out, within what the camera allows. Held by hand the
     * card is moved to fill the guide; in the stand, zooming does that.
     */
    fun zoomBy(factor: Double)
}
