package dev.edulpn.cardscanner.recognition.image

/**
 * A rectangle inside an image, as fractions of its width and height, so the same region fits any resolution.
 * `(0, 0)` is the top-left corner.
 */
data class Region(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init {
        require(left >= 0.0 && top >= 0.0 && right <= 1.0 && bottom <= 1.0 && left < right && top < bottom) {
            "Not a region inside the image: $left, $top, $right, $bottom"
        }
    }

    companion object {
        val FULL = Region(0.0, 0.0, 1.0, 1.0)
    }
}

/**
 * Brightness only: one byte per pixel, row by row. A camera preview frame's Y plane is exactly this, and
 * [rowStride] is how many bytes each of its rows takes, which can be more than [width].
 */
class LumaFrame(val width: Int, val height: Int, val luma: ByteArray, val rowStride: Int = width) {
    init {
        require(width > 0 && height > 0 && rowStride >= width) { "Bad frame size: $width x $height, stride $rowStride" }
        require(luma.size >= rowStride * (height - 1) + width) { "Frame data is too short for $width x $height" }
    }
}

/** A colour image: one ARGB int per pixel, row by row. */
class PixelImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0) { "Bad image size: $width x $height" }
        require(pixels.size == width * height) { "Expected ${width * height} pixels, got ${pixels.size}" }
    }
}

/** The pixels a [Region] covers: `x0 until x1`, `y0 until y1`. Never empty. */
internal class PixelBounds(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

internal fun Region.boundsIn(width: Int, height: Int): PixelBounds {
    val x0 = (left * width).toInt().coerceIn(0, width - 1)
    val y0 = (top * height).toInt().coerceIn(0, height - 1)
    val x1 = (right * width).toInt().coerceIn(x0 + 1, width)
    val y1 = (bottom * height).toInt().coerceIn(y0 + 1, height)
    return PixelBounds(x0, y0, x1, y1)
}
