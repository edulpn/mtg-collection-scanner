package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.catalog.ManaColor
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeckRulesTest {
    private fun card(
        oracle: Int,
        name: String = "Card $oracle",
        zone: Zone = Zone.MAIN,
        typeLine: String = "Creature — Goblin",
        legality: Legality? = Legality.LEGAL,
        colors: Set<ManaColor> = setOf(ManaColor.RED),
    ) = DeckCard(oracleIdOf(oracle), name, typeLine, zone, legality, colors)

    private fun commanderDeck(mainCount: Int = 99) =
        listOf(card(0, "Krenko", zone = Zone.COMMANDER)) + (1..mainCount).map { card(it) }

    @Test
    fun aValidCommanderDeckHasNoWarnings() {
        assertEquals(emptyList(), DeckRules.warnings(Format.of(FormatId.COMMANDER), commanderDeck()))
    }

    @Test
    fun commanderDecksCountTheCommanderTowardOneHundred() {
        val warnings = DeckRules.warnings(Format.of(FormatId.COMMANDER), commanderDeck(mainCount = 98))
        assertEquals(listOf<DeckWarning>(DeckWarning.DeckSize(99, 100..100)), warnings)
    }

    @Test
    fun singletonFormatsFlagDuplicatesButNotBasicLands() {
        val deck = commanderDeck(96) + card(5) +
            List(2) { card(500, "Mountain", typeLine = "Basic Land — Mountain", colors = emptySet()) }
        val warnings = DeckRules.warnings(Format.of(FormatId.COMMANDER), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.TooManyCopies("Card 5", 2, 1)), warnings)
    }

    @Test
    fun cardsOutsideTheCommandersColorsAreFlagged() {
        val deck = commanderDeck(98) + card(200, "Counterspell", colors = setOf(ManaColor.BLUE))
        assertTrue(DeckWarning.OutsideColorIdentity("Counterspell") in DeckRules.warnings(Format.of(FormatId.COMMANDER), deck))
    }

    @Test
    fun bannedAndNotLegalCardsAreFlaggedOnce() {
        val deck = List(60) { card(it) } + List(2) { card(300, "Banned Thing", legality = Legality.BANNED) }
        val warnings = DeckRules.warnings(Format.of(FormatId.MODERN), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.NotLegal("Banned Thing", Legality.BANNED)), warnings)
    }

    @Test
    fun constructedDecksNeedSixtyAndAtMostFifteenInTheSideboard() {
        val deck = List(59) { card(it) } + List(16) { card(100 + it, zone = Zone.SIDEBOARD) }
        val warnings = DeckRules.warnings(Format.of(FormatId.STANDARD), deck)
        assertEquals(
            listOf(DeckWarning.DeckSize(59, 60..Int.MAX_VALUE), DeckWarning.SideboardTooBig(16, 15)),
            warnings,
        )
    }

    @Test
    fun fourCopiesAreFineButRestrictedCardsAllowOne() {
        val deck = List(56) { card(it) } + List(4) { card(400, "Bolt") } + List(2) { card(401, "Ancestral", legality = Legality.RESTRICTED) }
        val warnings = DeckRules.warnings(Format.of(FormatId.VINTAGE), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.TooManyCopies("Ancestral", 2, 1)), warnings)
    }

    @Test
    fun theMaybeboardIsNeverCounted() {
        val deck = List(60) { card(it) } + List(30) { card(1, zone = Zone.MAYBEBOARD) }
        assertEquals(emptyList(), DeckRules.warnings(Format.of(FormatId.PAUPER), deck))
    }

    @Test
    fun oathbreakerNeedsOneOathbreakerAndOneSignatureSpell() {
        val deck = listOf(card(0, "Chandra", zone = Zone.COMMANDER, typeLine = "Legendary Planeswalker — Chandra")) +
            (1..59).map { card(it) }
        val warnings = DeckRules.warnings(Format.of(FormatId.OATHBREAKER), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.SignatureSpellCount(0, 1..1)), warnings)
    }

    @Test
    fun zonesAFormatDoesntUseAreFlagged() {
        val deck = List(60) { card(it) } + card(900, zone = Zone.COMMANDER)
        assertTrue(DeckWarning.ZoneNotInFormat(Zone.COMMANDER, 1) in DeckRules.warnings(Format.of(FormatId.MODERN), deck))
    }

    @Test
    fun casualChecksNothing() {
        val deck = List(7) { card(1, legality = Legality.BANNED) } + card(2, zone = Zone.COMMANDER)
        assertEquals(emptyList(), DeckRules.warnings(Format.of(FormatId.CASUAL), deck))
    }

    @Test
    fun basicLandsAreRecognisedByTypeLine() {
        assertTrue(DeckRules.isBasicLand("Basic Land — Island"))
        assertTrue(DeckRules.isBasicLand("Basic Snow Land — Forest"))
        assertTrue(!DeckRules.isBasicLand("Land — Island Mountain"))
    }
}
