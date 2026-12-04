package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NameClueReaderTest {
    private val names = listOf(
        "Sol Ring", "Lightning Bolt", "Lightning Helix", "Lightning Axe", "Fire // Ice", "Fire", "Ice",
        "Borrowing 100,000 Arrows", "Jötun Grunt", "Urza's Saga", "Forest", "Forest Bear", "Go for the Throat",
    )
    private val oracle = names.withIndex().associate { (index, name) -> name to oracleIdOf(index + 1) }
    private val reader = NameClueReader(TrigramNameMatcher(names.map { CardName(oracle.getValue(it), it) }))

    private fun read(text: String, confidence: Double = 0.9) = reader.read(TextReading(text, confidence))

    @Test
    fun anExactNameScoresOne() {
        val clue = read("Lightning Bolt")!!

        assertEquals(NameCandidate(oracle.getValue("Lightning Bolt"), "Lightning Bolt", 1.0), clue.candidates.first())
        assertEquals("Lightning Bolt", clue.text)
        assertEquals(0.9, clue.confidence)
    }

    @Test
    fun anyKindOfWhitespaceSeparatesTheWords() {
        val spaced = NameCandidate(oracle.getValue("Sol Ring"), "Sol Ring", 0.995)

        assertEquals(spaced, read("Sol Ring\t1")!!.candidates.first())
        assertEquals(spaced, read("Sol Ring\u00A01")!!.candidates.first())
        assertEquals(spaced, read("Sol\u00A0Ring 1")!!.candidates.first())
    }

    @Test
    fun strayCharactersFromTheManaCostAreDropped() {
        assertEquals(NameCandidate(oracle.getValue("Sol Ring"), "Sol Ring", 0.995), read("Sol Ring 1")!!.candidates.first())
        assertEquals("Lightning Bolt", read("Lightning Bolt R")!!.candidates.first().name)
        assertEquals("Forest", read("Forest 2 GG")!!.candidates.first().name)
    }

    @Test
    fun aManaCostReadAsOneWordIsDroppedToo() {
        // Recorded from the owner's cards: three mana symbols came back as "3e0".
        assertEquals(NameCandidate(oracle.getValue("Go for the Throat"), "Go for the Throat", 0.995), read("Go for the Throat 3e0")!!.candidates.first())
        assertEquals(NameCandidate(oracle.getValue("Lightning Helix"), "Lightning Helix", 0.995), read("Lightning Helix 1UUU")!!.candidates.first())
    }

    @Test
    fun aNumberThatBelongsToTheNameIsKept() {
        assertEquals(1.0, read("Borrowing 100,000 Arrows")!!.candidates.first().score)
    }

    @Test
    fun aNameReadInFullBeatsItsOwnBeginning() {
        val clue = read("Fire // Ice")!!

        assertEquals("Fire // Ice", clue.candidates.first().name)
        assertEquals(1.0, clue.candidates.first().score)
    }

    @Test
    fun aRealShortLastWordIsNotLost() {
        // "Go for the" would match nothing; the full name does.
        assertEquals(1.0, read("Go for the Throat")!!.candidates.first().score)
        assertEquals("Lightning Axe", read("Lightning Axe")!!.candidates.first().name)
    }

    @Test
    fun misreadsStillFindTheCard() {
        assertEquals("Lightning Bolt", read("Lightning Bo1t")!!.candidates.first().name)
        assertEquals("Lightning Bolt", read("Lightnirg Bolt")!!.candidates.first().name)
        assertEquals("Jötun Grunt", read("Jotun Grunt")!!.candidates.first().name)
        assertEquals("Urza's Saga", read("Urzas Saga")!!.candidates.first().name)
        assertEquals("Borrowing 100,000 Arrows", read("Borrowing 100.000 Arrows")!!.candidates.first().name)
    }

    @Test
    fun aMisreadScoresBelowAnExactRead() {
        val score = read("Lightnirg Bolt")!!.candidates.first().score

        assertTrue(score < 1.0 && score > 0.9, "score was $score")
    }

    @Test
    fun aPartialNameGivesSeveralCandidatesAndNoneScoresHigh() {
        val clue = read("Lightning")!!

        assertEquals(setOf("Lightning Bolt", "Lightning Helix", "Lightning Axe"), clue.candidates.map { it.name }.toSet())
        assertTrue(clue.candidates.all { it.score < 0.75 })
    }

    @Test
    fun candidatesAreBestFirstOnePerCard() {
        val clue = read("Forest")!!

        assertEquals(listOf("Forest", "Forest Bear"), clue.candidates.map { it.name }.take(2))
        assertEquals(clue.candidates.sortedByDescending { it.score }, clue.candidates)
        assertEquals(clue.candidates.map { it.oracleId }.distinct(), clue.candidates.map { it.oracleId })
    }

    @Test
    fun onlyTheFirstLineIsTheName() {
        assertEquals("Sol Ring", read("Sol Ring\nArtifact")!!.candidates.first().name)
    }

    @Test
    fun textThatIsNoCardNameGivesNothing() {
        assertNull(read(""))
        assertNull(read("  "))
        assertNull(read("Zzzzqqq Xxxxwww"))
        assertNull(read("12 //"))
    }

    @Test
    fun aNameOneLetterFromAnotherCardsIsFlaggedEvenWhenThatCardIsNotACandidate() {
        // Ten names begin with "Vex"; each ranks above "Hex", so the matcher's best few never include it.
        val crowded = listOf("Vex", "Hex") + (1..10).map { "Vex${'a' + it}ing Devil" }
        val vexes = NameClueReader(TrigramNameMatcher(crowded.mapIndexed { index, name -> CardName(oracleIdOf(index + 1), name) }))

        val clue = vexes.read(TextReading("Vex", 0.9))!!

        assertEquals("Vex", clue.candidates.first().name)
        assertTrue(clue.candidates.none { it.name == "Hex" })
        assertTrue(clue.bestHasNearTwin)
    }

    @Test
    fun aNameWithNoNeighbourOneLetterAwayIsNotFlagged() {
        assertEquals(false, read("Sol Ring")!!.bestHasNearTwin)
        // "Forest Bear" starts with "Forest" but is five letters longer.
        assertEquals(false, read("Forest")!!.bestHasNearTwin)
        // The same name under two cards (a card and its Art Series twin) is no neighbour.
        val twins = NameClueReader(TrigramNameMatcher(listOf(CardName(oracleIdOf(1), "Sol Ring"), CardName(oracleIdOf(2), "Sol Ring"))))
        assertEquals(false, twins.read(TextReading("Sol Ring", 0.9))!!.bestHasNearTwin)
    }
}
