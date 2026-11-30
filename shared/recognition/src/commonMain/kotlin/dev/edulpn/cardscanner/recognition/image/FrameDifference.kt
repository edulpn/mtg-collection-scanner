package dev.edulpn.cardscanner.recognition.image

import kotlin.math.abs

/** How much the picture changed between two preview frames: the input of the capture trigger (spec §5.3). */
object FrameDifference {
    /**
     * The mean brightness change inside [area], from 0.0 (identical) to 1.0 (black turned white). Only every
     * [step]th pixel in each direction is read, which is plenty for telling "a card is moving" from "nothing moves".
     */
    fun energy(previous: LumaFrame, current: LumaFrame, area: Region = Region.FULL, step: Int = 4): Double {
        require(previous.width == current.width && previous.height == current.height) {
            "Frames differ in size: ${previous.width} x ${previous.height} and ${current.width} x ${current.height}"
        }
        require(step >= 1) { "step must be at least 1" }
        val bounds = area.boundsIn(current.width, current.height)
        var total = 0L
        var samples = 0
        var y = bounds.y0
        while (y < bounds.y1) {
            var x = bounds.x0
            while (x < bounds.x1) {
                val before = previous.luma[y * previous.rowStride + x].toInt() and 0xFF
                val after = current.luma[y * current.rowStride + x].toInt() and 0xFF
                total += abs(after - before)
                samples++
                x += step
            }
            y += step
        }
        return total.toDouble() / (samples * 255.0)
    }
}
