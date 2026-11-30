package dev.edulpn.cardscanner.recognition.image

/**
 * Measures glare (spec §5.4): light bouncing off a sleeve shows up as pixels that are nearly white and have almost
 * no colour left. Both limits are constructor parameters, so they can be tuned against real photos.
 */
class GlareScorer(
    /** A pixel counts as blown out only when its brightest channel is at least this (0–255). */
    private val minBrightness: Int = 240,
    /** …and its brightest and darkest channels are at most this far apart. */
    private val maxChroma: Int = 30,
) {
    /** The fraction of [region]'s pixels that are blown out, from 0.0 (clean) to 1.0 (all glare). */
    fun score(image: PixelImage, region: Region = Region.FULL): Double {
        val bounds = region.boundsIn(image.width, image.height)
        var glared = 0
        for (y in bounds.y0 until bounds.y1) {
            for (x in bounds.x0 until bounds.x1) {
                val pixel = image.pixels[y * image.width + x]
                val red = (pixel shr 16) and 0xFF
                val green = (pixel shr 8) and 0xFF
                val blue = pixel and 0xFF
                val brightest = maxOf(red, green, blue)
                val darkest = minOf(red, green, blue)
                if (brightest >= minBrightness && brightest - darkest <= maxChroma) glared++
            }
        }
        return glared.toDouble() / ((bounds.x1 - bounds.x0) * (bounds.y1 - bounds.y0))
    }
}
