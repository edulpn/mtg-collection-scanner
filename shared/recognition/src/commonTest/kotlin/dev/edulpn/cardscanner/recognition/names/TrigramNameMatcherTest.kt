package dev.edulpn.cardscanner.recognition.names

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.testing.oracleIdOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrigramNameMatcherTest {
    private val plainNames = listOf(
        "Sol Ring", "Lightning Bolt", "Lightning Helix", "Lightning Greaves", "Counterspell", "Swords to Plowshares",
        "Jötun Grunt", "Urza's Saga", "Llanowar Elves", "Elvish Mystic", "Thorn Elemental", "Island", "Forest",
        "Solemn Simulacrum", "Sol Talisman", "Brainstorm", "Ponder", "Preordain", "Dark Ritual", "Birds of Paradise",
    )
    private val delver = oracleIdOf(999)
    private val names = plainNames.mapIndexed { i, name -> CardName(oracleIdOf(i), name) } + listOf(
        CardName(delver, "Delver of Secrets // Insectile Aberration"),
        CardName(delver, "Delver of Secrets"),
        CardName(delver, "Insectile Aberration"),
    )
    private val matcher = TrigramNameMatcher(names)

    private fun top(query: String) = matcher.match(query).first()

    @Test
    fun exactNameScoresOne() {
        val match = top("Sol Ring")
        assertEquals("Sol Ring", match.name)
        assertEquals(1.0, match.score)
    }

    @Test
    fun misreadNamesStillMatch() {
        assertEquals("Sol Ring", top("Sol Rinq").name)
        assertEquals("Lightning Bolt", top("Lightning Bo1t").name)
        assertEquals("Swords to Plowshares", top("Swords to Plowsharcs").name)
        assertEquals("Llanowar Elves", top("Llanowar Elvcs").name)
    }

    @Test
    fun diacriticsAndApostrophesAreOptional() {
        assertEquals("Jötun Grunt", top("Jotun Grunt").name)
        assertEquals("Urza's Saga", top("urzas saga").name)
    }

    @Test
    fun prefixesFindTheirCards() {
        val names = matcher.match("lightn", limit = 3).map { it.name }.toSet()
        assertEquals(setOf("Lightning Bolt", "Lightning Helix", "Lightning Greaves"), names)
    }

    @Test
    fun faceNamesResolveToOneResultPerCard() {
        val matches = matcher.match("Insectile Aberation")
        assertEquals(delver, matches.first().oracleId)
        assertEquals(1, matches.count { it.oracleId == delver })
    }

    @Test
    fun emptyQueryMatchesNothing() {
        assertTrue(matcher.match("  !  ").isEmpty())
    }

    @Test
    fun everyKnownNameIsItsOwnBestMatch() = runTest {
        checkAll(Arb.element(plainNames)) { name ->
            assertEquals(name, top(name).name)
        }
    }
}
