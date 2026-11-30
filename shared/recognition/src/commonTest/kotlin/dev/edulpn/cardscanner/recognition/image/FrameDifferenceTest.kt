package dev.edulpn.cardscanner.recognition.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FrameDifferenceTest {
    private fun frame(width: Int, height: Int, rowStride: Int = width, brightness: (x: Int, y: Int) -> Int): LumaFrame {
        val bytes = ByteArray(rowStride * height) { 77 } // padding bytes hold junk, as a camera's do
        for (y in 0 until height) for (x in 0 until width) bytes[y * rowStride + x] = brightness(x, y).toByte()
        return LumaFrame(width, height, bytes, rowStride)
    }

    @Test
    fun identicalFramesHaveNoEnergy() {
        val a = frame(40, 30) { x, y -> (x * 5 + y) % 256 }
        val b = frame(40, 30) { x, y -> (x * 5 + y) % 256 }

        assertEquals(0.0, FrameDifference.energy(a, b))
    }

    @Test
    fun blackTurningWhiteIsTheMostEnergyThereIs() {
        val black = frame(40, 30) { _, _ -> 0 }
        val white = frame(40, 30) { _, _ -> 255 }

        assertEquals(1.0, FrameDifference.energy(black, white))
        assertEquals(1.0, FrameDifference.energy(white, black))
    }

    @Test
    fun onlyChangesInsideTheAreaCount() {
        val before = frame(40, 40) { _, _ -> 100 }
        // Something moves in the right half only.
        val after = frame(40, 40) { x, _ -> if (x >= 20) 200 else 100 }
        val leftHalf = Region(0.0, 0.0, 0.5, 1.0)
        val rightHalf = Region(0.5, 0.0, 1.0, 1.0)

        assertEquals(0.0, FrameDifference.energy(before, after, leftHalf, step = 1))
        assertEquals(100 / 255.0, FrameDifference.energy(before, after, rightHalf, step = 1), absoluteTolerance = 1e-9)
        assertEquals(50 / 255.0, FrameDifference.energy(before, after, Region.FULL, step = 1), absoluteTolerance = 1e-9)
    }

    @Test
    fun rowPaddingIsNeverRead() {
        val before = frame(30, 20, rowStride = 48) { _, _ -> 10 }
        val after = frame(30, 20, rowStride = 48) { _, _ -> 10 }
        // Different junk in the padding of one frame.
        for (y in 0 until 20) for (x in 30 until 48) after.luma[y * 48 + x] = 200.toByte()

        assertEquals(0.0, FrameDifference.energy(before, after, step = 1))
    }

    @Test
    fun brightnessAbove127IsNotReadAsNegative() {
        val dim = frame(8, 8) { _, _ -> 120 }
        val bright = frame(8, 8) { _, _ -> 130 }

        assertEquals(10 / 255.0, FrameDifference.energy(dim, bright, step = 1), absoluteTolerance = 1e-9)
    }

    @Test
    fun aRegionThinnerThanOnePixelStillReadsOnePixel() {
        val before = frame(10, 10) { _, _ -> 0 }
        val after = frame(10, 10) { _, _ -> 255 }

        assertEquals(1.0, FrameDifference.energy(before, after, Region(0.5, 0.5, 0.501, 0.501)))
    }

    @Test
    fun framesOfDifferentSizesAreRefused() {
        assertFailsWith<IllegalArgumentException> {
            FrameDifference.energy(frame(10, 10) { _, _ -> 0 }, frame(20, 10) { _, _ -> 0 })
        }
    }

    @Test
    fun aRegionMustLieInsideTheImage() {
        assertFailsWith<IllegalArgumentException> { Region(0.2, 0.0, 0.1, 1.0) }
        assertFailsWith<IllegalArgumentException> { Region(0.0, 0.0, 1.1, 1.0) }
        assertFailsWith<IllegalArgumentException> { Region(-0.1, 0.0, 1.0, 1.0) }
    }

    @Test
    fun aFrameMustHoldEnoughBytes() {
        assertFailsWith<IllegalArgumentException> { LumaFrame(10, 10, ByteArray(99)) }
        // The last row needs no padding after it.
        LumaFrame(10, 10, ByteArray(16 * 9 + 10), rowStride = 16)
    }
}
