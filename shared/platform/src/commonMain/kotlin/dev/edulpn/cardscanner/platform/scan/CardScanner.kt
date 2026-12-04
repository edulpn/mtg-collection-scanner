package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.CapturedCard
import dev.edulpn.cardscanner.domain.scan.CardCapture
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.platform.camera.CameraSource
import dev.edulpn.cardscanner.platform.text.TextReader
import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/**
 * One scan session's capture pipeline (spec §5): camera → text reader → clues → resolver. The camera cuts the
 * picture to its middle, around the [guide], which stands in for the card outline until stand calibration and outline
 * detection (M2c) find the card themselves.
 *
 * A capture goes through the session's [CaptureTrigger], so a second press while one is running takes no second
 * picture, and the live trigger (M2c) can share it.
 */
class CardScanner(
    private val cameraSource: CameraSource,
    private val textReader: TextReader,
    private val recognizer: CardRecognizer,
    private val photos: ScanPhotos,
    private val recorder: CaptureRecorder,
    private val trigger: CaptureTrigger,
    private val clock: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : CardCapture {
    private val start = clock.markNow()

    /** The trigger isn't thread-safe; every call to it goes through this. */
    private val triggerLock = Mutex()

    override val camera: StateFlow<CameraStatus> get() = cameraSource.status
    override val guide: FrameArea get() = GUIDE

    override suspend fun prepare() = recognizer.warmUp()

    override suspend fun capture(): CapturedCard? {
        if (!triggerLock.withLock { trigger.onManualCapture() }) return null
        try {
            val image = try {
                cameraSource.capture(CAPTURE_AREA, CARD_LONG_SIDE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw CaptureFailed(e.message ?: "The camera couldn't take a picture.", e)
            }
            // From here on nothing fails the capture (spec §11.1): the picture exists, so the card gets a tray item.
            val photo = quietly { photos.save(image) }
            val lines: List<TextLine> = quietly { textReader.read(image) }.orEmpty()
            val result = quietly { recognizer.recognize(listOf(lines)) } ?: CardRecognizer.Recognition(ScanReading.UNREADABLE, null)
            val recognition = if (photo == null && result.reading.autoAccept) {
                result.copy(reading = result.reading.copy(autoAccept = false))
            } else {
                result
            }
            quietly { recorder.record(image, lines, recognition) }
            return CapturedCard(recognition.reading, photo)
        } finally {
            // Always, or the trigger would stay in its capture state and the shutter would stop working.
            withContext(NonCancellable) {
                triggerLock.withLock { trigger.onCaptureFinished(start.elapsedNow().inWholeMilliseconds) }
            }
        }
    }

    override fun zoomBy(factor: Double) = cameraSource.zoomBy(factor)

    private inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        /**
         * A card-shaped area (63 × 88) in the middle of an upright 3:4 picture, 55 % of its width. At 1× zoom a card
         * fills it about 13 cm from the Pixel 10 Pro's main lens, which focuses from 10.5 cm; that is also about the
         * size of a card on the floor of the stand's tray. It is where to aim, not a frame the card must match:
         * the clue extractor finds the card's text wherever it is in the cut-out.
         */
        val GUIDE = FrameArea(left = 0.225, top = 0.212, right = 0.775, bottom = 0.788)

        /**
         * What is cut out of the picture: everything but its outer edge. In the stand the main lens isn't over the
         * middle of the tray, so a card there lies well to one side of the guide, and it grows as the pile does.
         */
        val CAPTURE_AREA = FrameArea(left = 0.09, top = 0.073, right = 0.91, bottom = 0.927)

        /**
         * The cut-out's longer side in pixels. A card on the tray floor is then about 1,240 pixels long; on the Pixel
         * 10 Pro a foil card's collector line still reads at 850 (measured in the stand, 2026-11-30).
         */
        const val CARD_LONG_SIDE = 2000
    }
}
