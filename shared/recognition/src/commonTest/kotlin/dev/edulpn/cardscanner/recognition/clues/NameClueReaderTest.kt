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
}
