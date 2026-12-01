package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CapturedCard
import dev.edulpn.cardscanner.domain.scan.CardCapture
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.ScanReading
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** A camera that "captures" whatever the test queued with [next], in order. With nothing queued, the card is unreadable. */
class FakeCardCapture : CardCapture {
    override val camera = MutableStateFlow<CameraStatus>(CameraStatus.Ready)
    override val guide = FrameArea(0.225, 0.212, 0.775, 0.788)

    private val queued = ArrayDeque<ScanReading>()
    var captures = 0
        private set

    /** When set, the next capture throws it. */
    var failure: Exception? = null

    /** When set, every capture suspends until it completes. */
    var gate: CompletableDeferred<Unit>? = null

    /** True while a capture is running: a second one then returns null, like a second press of the shutter. */
    private var busy = false

    val zooms = mutableListOf<Double>()
    var prepared = false
        private set

    override suspend fun prepare() {
        prepared = true
    }

    override fun zoomBy(factor: Double) {
        zooms += factor
    }

    fun next(vararg readings: ScanReading) {
        queued += readings
    }

    override suspend fun capture(): CapturedCard? {
        if (busy) return null
        busy = true
        try {
            gate?.await()
            failure?.let { failure = null; throw it }
            captures++
            return CapturedCard(queued.removeFirstOrNull() ?: ScanReading.UNREADABLE, photo = "photo-$captures")
        } finally {
            busy = false
        }
    }
}
