package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BurstReadingsTest {
    private val names = listOf("Lightning Bolt", "Lightning Helix", "Sol Ring")
    private val reader = NameClueReader(TrigramNameMatcher(names.mapIndexed { index, name -> CardName(oracleIdOf(index + 1), name) }))
    private val parser = CollectorLineParser(setOf(SetCode.of("mom"), SetCode.of("dom")))

    @Test
    fun framesThatDifferOnlyInManaCostJunkAgreeOnTheCard() {
        val clue = reader.read(listOf(TextReading("Lightning Bolt R", 0.9), TextReading("Lightning Bolt", 0.9), TextReading("Lightning Bolt 8", 0.9)))!!

        assertEquals("Lightning Bolt", clue.candidates.first().name)
        assertEquals(0.9, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatReadDifferentCardsLowerTheNameCluesConfidence() {
        val clue = reader.read(listOf(TextReading("Lightning Bolt", 0.9), TextReading("Lightning Helix", 0.8), TextReading("Lightning Bolt 1", 0.9)))!!

        assertEquals("Lightning Bolt", clue.candidates.first().name)
        assertEquals(0.6, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatDifferOnlyInTheArtistsNameAgreeOnTheCollectorLine() {
        val clue = parser.parse(
            listOf(
                TextReading("C 0100\nMOM • EN ✎ Campbell White", 0.9),
                TextReading("C 0100\nMOM • EN", 0.8),
                TextReading("C O1OO\nM0M . EN Campbel Whte", 0.7),
            ),
        )!!

        assertEquals(SetCode.of("mom"), clue.setCode)
        assertEquals(CollectorNumber("100"), clue.collectorNumber)
        assertEquals(0.8, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatReadDifferentNumbersLowerTheCollectorCluesConfidence() {
        val clue = parser.parse(listOf(TextReading("C 0100\nMOM • EN", 0.9), TextReading("C 0108\nMOM • EN", 0.9)))!!

        assertEquals(0.45, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun noLegibleFrameIsNoClue() {
        assertNull(reader.read(emptyList()))
        assertNull(reader.read(listOf(TextReading("  ", 0.9))))
        assertNull(parser.parse(listOf(TextReading("", 0.9))))
        assertNull(reader.read(listOf(TextReading("Zzzzqqq Xxxxwww", 0.9), TextReading("Zzzzqqq Xxxxwww", 0.9))))
    }
}
