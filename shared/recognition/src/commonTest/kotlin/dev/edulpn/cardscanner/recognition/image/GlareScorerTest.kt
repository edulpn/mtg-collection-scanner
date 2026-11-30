package dev.edulpn.cardscanner.recognition.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GlareScorerTest {
    private val scorer = GlareScorer()

    private fun rgb(red: Int, green: Int, blue: Int): Int = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue

    private fun image(width: Int, height: Int, colour: (x: Int, y: Int) -> Int) =
        PixelImage(width, height, IntArray(width * height) { colour(it % width, it / width) })

    @Test
    fun aNormallyLitCardHasNoGlare() {
        val nameBar = image(20, 10) { x, _ -> if (x % 3 == 0) rgb(30, 25, 20) else rgb(215, 205, 180) }

        assertEquals(0.0, scorer.score(nameBar))
    }

    @Test
    fun aBlownOutPatchCountsByItsShareOfTheRegion() {
        // The left quarter is a white hot spot.
        val picture = image(40, 10) { x, _ -> if (x < 10) rgb(255, 255, 252) else rgb(120, 90, 60) }

        assertEquals(0.25, scorer.score(picture))
        assertEquals(1.0, scorer.score(picture, Region(0.0, 0.0, 0.25, 1.0)))
        assertEquals(0.0, scorer.score(picture, Region(0.25, 0.0, 1.0, 1.0)))
    }

    @Test
    fun brightButColourfulPixelsAreNotGlare() {
        val yellow = image(10, 10) { _, _ -> rgb(255, 250, 40) }
        val paleBlue = image(10, 10) { _, _ -> rgb(190, 215, 255) }

        assertEquals(0.0, scorer.score(yellow))
        assertEquals(0.0, scorer.score(paleBlue))
    }

    @Test
    fun paleGreyBelowTheBrightnessLimitIsNotGlare() {
        val whiteCardFrame = image(10, 10) { _, _ -> rgb(232, 230, 224) }

        assertEquals(0.0, scorer.score(whiteCardFrame))
    }

    @Test
    fun theLimitsCanBeTuned() {
        val picture = image(10, 10) { _, _ -> rgb(232, 230, 224) }

        assertEquals(1.0, GlareScorer(minBrightness = 225).score(picture))
        assertEquals(0.0, GlareScorer(minBrightness = 225, maxChroma = 5).score(picture))
    }

    @Test
    fun theAlphaChannelIsIgnored() {
        val opaque = image(4, 4) { _, _ -> rgb(250, 250, 250) }
        val transparent = PixelImage(4, 4, IntArray(16) { 0x00FAFAFA })

        assertEquals(scorer.score(opaque), scorer.score(transparent))
    }

    @Test
    fun anImageMustMatchItsSize() {
        assertFailsWith<IllegalArgumentException> { PixelImage(4, 4, IntArray(15)) }
    }
}
