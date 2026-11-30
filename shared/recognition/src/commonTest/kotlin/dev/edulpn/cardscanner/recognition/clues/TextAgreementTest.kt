package dev.edulpn.cardscanner.recognition.clues

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextAgreementTest {
    private fun assertReading(text: String, confidence: Double, actual: TextReading?) {
        assertEquals(text, actual?.text)
        assertEquals(confidence, actual!!.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatAgreeKeepTheirConfidence() {
        val combined = TextAgreement.combine(listOf(TextReading("Sol Ring", 0.9), TextReading("Sol Ring", 0.9), TextReading("Sol Ring", 0.9)))

        assertReading("Sol Ring", 0.9, combined)
    }

    @Test
    fun theMajorityWinsAndTheDissentLowersTheConfidence() {
        val combined = TextAgreement.combine(listOf(TextReading("C 0100", 0.9), TextReading("C 0108", 0.8), TextReading("C 0100", 0.9)))

        assertReading("C 0100", 0.6, combined)
    }

    @Test
    fun oneSureFrameBeatsTwoUnsureOnesThatAgree() {
        val combined = TextAgreement.combine(listOf(TextReading("Sol Ring", 0.95), TextReading("Sol Rinq", 0.3), TextReading("Sol Rinq", 0.3)))

        assertReading("Sol Ring", 0.95 / 3, combined)
    }

    @Test
    fun aSingleCleanFrameStandsAlone() {
        assertReading("Sol Ring", 0.8, TextAgreement.combine(listOf(TextReading("Sol Ring", 0.8))))
    }

    @Test
    fun framesThatReadNothingDoNotVote() {
        val combined = TextAgreement.combine(listOf(TextReading("", 0.0), TextReading("  ", 0.4), TextReading("Sol Ring", 0.8)))

        assertReading("Sol Ring", 0.8, combined)
    }

    @Test
    fun nothingLegibleGivesNothing() {
        assertNull(TextAgreement.combine(emptyList()))
        assertNull(TextAgreement.combine(listOf(TextReading("", 0.9), TextReading(" \n ", 0.9))))
    }

    @Test
    fun caseAndSpacingDoNotCountAsDisagreement() {
        val combined = TextAgreement.combine(listOf(TextReading("MOM  •  EN", 0.7), TextReading("mom • en", 0.9)))

        // The surest frame's own text is what's kept.
        assertReading("mom • en", 0.8, combined)
    }

    @Test
    fun theCallerDecidesWhatCountsAsTheSameText() {
        val readings = listOf(TextReading("Lightning Bo1t", 0.6), TextReading("Lightning Bolt", 0.9), TextReading("Lightning Bolt!", 0.5))

        val combined = TextAgreement.combine(readings) { it.filter(Char::isLetter).lowercase().replace("bot", "bolt") }

        assertReading("Lightning Bolt", 2.0 / 3, combined)
    }

    @Test
    fun aTieGoesToTheGroupWithTheSurestFrame() {
        val combined = TextAgreement.combine(listOf(TextReading("A", 0.4), TextReading("A", 0.4), TextReading("B", 0.8)))

        assertReading("B", 0.8 / 3, combined)
    }
}
