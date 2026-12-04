package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.platform.camera.CameraFailure
import dev.edulpn.cardscanner.platform.camera.CameraSource
import dev.edulpn.cardscanner.platform.text.TextReader
import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardScannerTest {
    private val sol = aPrinting(1, name = "Sol Ring", setCode = "c21", collectorNumber = "263")
    private val catalog = FakeCatalogStore(printings = listOf(sol), names = listOf(CardName(sol.oracleId, sol.name)))
    private val solRingLines = listOf(
        TextLine("Sol Ring", Region(0.15, 0.12, 0.45, 0.16), 0.95),
        TextLine("U 0263", Region(0.14, 0.86, 0.26, 0.88), 0.9),
        TextLine("C21 • EN", Region(0.14, 0.88, 0.3, 0.9), 0.9),
    )

    private class FakeCamera : CameraSource {
        override val status = MutableStateFlow<CameraStatus>(CameraStatus.Ready)
        var failure: Exception? = null
        var gate: CompletableDeferred<Unit>? = null
        val areas = mutableListOf<FrameArea>()
        val zooms = mutableListOf<Double>()

        override fun zoomBy(factor: Double) {
            zooms += factor
        }

        override suspend fun capture(area: FrameArea, longSide: Int): PixelImage {
            areas += area
            gate?.await()
            failure?.let { throw it }
            return PixelImage(2, 2, IntArray(4))
        }
    }

    private class FakeTextReader(var lines: List<TextLine>, var failure: Exception? = null) : TextReader {
        override suspend fun read(image: PixelImage): List<TextLine> {
            failure?.let { throw it }
            return lines
        }
    }

    private class FakePhotos(var failure: Exception? = null) : ScanPhotos {
        var saved = 0
        var cleared = false

        override suspend fun save(image: PixelImage): String {
            failure?.let { throw it }
            return "photo-${++saved}"
        }

        override fun clear() {
            cleared = true
        }
    }

    private class Recorded : CaptureRecorder {
        val readings = mutableListOf<ScanReading>()
        override suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition) {
            readings += recognition.reading
        }
    }

    private val camera = FakeCamera()
    private val reader = FakeTextReader(solRingLines)
    private val photos = FakePhotos()
    private val recorder = Recorded()

    private fun TestScope.scanner() = CardScanner(
        camera,
        reader,
        CardRecognizer(catalog, MutableStateFlow(1L), StandardTestDispatcher(testScheduler)),
        photos,
        recorder,
        CaptureTrigger(),
    )

    @Test
    fun aCaptureReadsTheCardAndKeepsItsPhoto() = runTest {
        val captured = scanner().capture()!!

        assertEquals(sol.id, captured.reading.best?.printing?.id)
        assertTrue(captured.reading.autoAccept)
        assertEquals("photo-1", captured.photo)
        assertEquals(listOf(CardScanner.CAPTURE_AREA), camera.areas)
        assertEquals(listOf(captured.reading), recorder.readings)
    }

    @Test
    fun aPictureNothingCanBeReadFromIsStillACapturedCard() = runTest {
        reader.lines = emptyList()

        val captured = scanner().capture()!!

        assertEquals(ScanReading.UNREADABLE, captured.reading)
        assertEquals("photo-1", captured.photo)
    }

    @Test
    fun aTextReaderThatFailsLeavesTheCardUnreadable() = runTest {
        reader.failure = IllegalStateException("model missing")

        assertEquals(ScanReading.UNREADABLE, scanner().capture()!!.reading)
    }

    @Test
    fun aPhotoThatCannotBeSavedDoesNotLoseTheCard() = runTest {
        photos.failure = IllegalStateException("disk full")

        val captured = scanner().capture()!!

        assertNull(captured.photo)
        assertEquals(sol.id, captured.reading.best?.printing?.id)
        assertFalse(captured.reading.autoAccept)
        assertEquals(listOf(captured.reading), recorder.readings)
    }

    @Test
    fun aCameraFailureIsReportedAndTheNextCaptureStillWorks() = runTest {
        val scanner = scanner()
        camera.failure = CameraFailure("The camera isn't ready yet.")

        val failure = assertFailsWith<CaptureFailed> { scanner.capture() }
        assertEquals("The camera isn't ready yet.", failure.message)

        camera.failure = null
        assertEquals(sol.id, scanner.capture()!!.reading.best?.printing?.id)
    }

    @Test
    fun preparingBuildsTheNameIndexBeforeTheFirstCapture() = runTest {
        val scanner = scanner()

        scanner.prepare()
        assertEquals(1, catalog.allNamesCalls)

        scanner.capture()
        assertEquals(1, catalog.allNamesCalls)
    }

    @Test
    fun aPinchZoomsTheCamera() = runTest {
        scanner().zoomBy(1.2)

        assertEquals(listOf(1.2), camera.zooms)
    }

    @Test
    fun aSecondPressDuringACaptureTakesNoSecondPicture() = runTest {
        val scanner = scanner()
        camera.gate = CompletableDeferred()
        val first = async { scanner.capture() }
        runCurrent()

        assertNull(scanner.capture())

        camera.gate!!.complete(Unit)
        assertEquals(sol.id, first.await()!!.reading.best?.printing?.id)
        assertEquals(1, camera.areas.size)
    }

    @Test
    fun cancellingACaptureLeavesTheShutterAvailable() = runTest {
        val scanner = scanner()
        camera.gate = CompletableDeferred()
        val first = async { scanner.capture() }
        runCurrent()
        assertEquals(1, camera.areas.size)

        first.cancelAndJoin()
        camera.gate = null

        assertEquals(sol.id, scanner.capture()?.reading?.best?.printing?.id)
        assertEquals(2, camera.areas.size)
    }
}
