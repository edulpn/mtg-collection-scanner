package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClueExtractorTest {
    private val names = listOf("Sol Ring", "Lightning Bolt", "Fire // Ice", "Fire", "Ice", "Island", "Solemn Simulacrum")
        .mapIndexed { i, name -> CardName(oracleIdOf(if (name == "Fire" || name == "Ice") 3 else i + 1), name) }
    private val extractor = ClueExtractor(
        NameClueReader(TrigramNameMatcher(names)),
        CollectorLineParser(setOf("c21", "clb", "mh2", "m10").map(SetCode::of).toSet()),
    )

    private fun line(text: String, left: Double, top: Double, right: Double, bottom: Double, confidence: Double = 0.9) =
        TextLine(text, Region(left, top, right, bottom), confidence)

    /** A 2020+ card as the guide's cut-out shows it: the name at the top, rules text, the collector line at the bottom left. */
    private val solRing = listOf(
        line("Sol Ring 1", 0.15, 0.13, 0.6, 0.16),
        line("Artifact", 0.15, 0.55, 0.3, 0.58),
        line("Add two colorless mana.", 0.15, 0.65, 0.7, 0.68),
        line("U 0263", 0.13, 0.86, 0.25, 0.875),
        line("C21 • EN > Mike Bierek", 0.13, 0.88, 0.45, 0.895),
        line("TM & © 2021 Wizards of the Coast", 0.55, 0.88, 0.9, 0.895),
    )

    @Test
    fun readsTheNameAndTheCollectorLineOffAModernCard() {
        val extraction = assertNotNull(extractor.extract(listOf(solRing)))

        assertEquals("standard", extraction.template.id)
        assertEquals(false, extraction.upsideDown)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(SetCode.of("c21"), extraction.clues.collector?.setCode)
        assertEquals(CollectorNumber("263"), extraction.clues.collector?.collectorNumber)
        assertEquals(Language("en"), extraction.clues.collector?.language)
        assertTrue(extraction.clues.placed)
        assertEquals(false, extraction.clues.crowded)
    }

    @Test
    fun aClippedCardBackIsUnreadableEvenWhenItsMarkResemblesACardName() {
        val library = listOf(
            CardName(oracleIdOf(20), "Dahar Master"),
            CardName(oracleIdOf(21), "Alluring Suitor"),
            CardName(oracleIdOf(21), "Deadly Dancer"),
        )
        val extractor = ClueExtractor(NameClueReader(TrigramNameMatcher(library)), CollectorLineParser(emptySet()))
        val firstCapture = listOf(
            line("GIC", 0.748, 0.325, 0.933, 0.407, 0.44),
            line("TM", 0.897, 0.397, 0.923, 0.412, 0.47),
            line("The Gathering\"", 0.676, 0.403, 0.906, 0.426, 0.80),
            line("DECKMASCER", 0.518, 0.723, 0.856, 0.750, 0.55),
        )
        val secondCapture = listOf(
            line("GIC", 0.736, 0.330, 0.910, 0.406, 0.36),
            line("IM", 0.897, 0.396, 0.923, 0.414, 0.48),
            line("The Gathering", 0.675, 0.403, 0.896, 0.426, 0.86),
            line("DECKODASCER", 0.524, 0.722, 0.864, 0.751, 0.50),
        )

        assertNull(extractor.extract(listOf(firstCapture)))
        assertNull(extractor.extract(listOf(secondCapture)))
    }

    @Test
    fun theCopyrightLineOnTheRightIsNotPartOfTheCollectorLine() {
        // Without the number line, the only number on the card is the copyright year.
        val extraction = assertNotNull(extractor.extract(listOf(solRing.filterNot { it.text == "U 0263" })))

        assertEquals("standard", extraction.template.id)
        assertNull(extraction.clues.collector?.collectorNumber)
        assertEquals(SetCode.of("c21"), extraction.clues.collector?.setCode)
    }

    @Test
    fun aNumberAndItsRarityReadAsTwoPiecesAreOneLine() {
        val pieces = solRing.filterNot { it.text == "U 0263" } + listOf(line("263", 0.13, 0.86, 0.18, 0.875), line("U", 0.22, 0.861, 0.235, 0.874))

        val collector = assertNotNull(extractor.extract(listOf(pieces))).clues.collector

        assertEquals(CollectorNumber("263"), collector?.collectorNumber)
        assertEquals(Rarity.UNCOMMON, collector?.rarity)
    }

    @Test
    fun aCardLyingUpsideDownIsReadTurnedRound() {
        val turned = solRing.map { it.copy(box = Region(1 - it.box.right, 1 - it.box.bottom, 1 - it.box.left, 1 - it.box.top)) }

        val extraction = assertNotNull(extractor.extract(listOf(turned)))

        assertTrue(extraction.upsideDown)
        assertTrue(extraction.clues.placed)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(CollectorNumber("263"), extraction.clues.collector?.collectorNumber)
    }

    /** The flavour text's attribution, in the part of an upright card that is an upside-down card's name bar. */
    private val attribution = line("—Solemn Simulacrum", 0.3, 0.81, 0.7, 0.83)

    @Test
    fun aFlavourTextsAttributionIsNotAnUpsideDownCardsName() {
        // The collector line wasn't read and the name bar only poorly; the attribution reads perfectly. The copyright
        // line still says which end is the bottom.
        val glared = solRing.filterNot { it.text == "U 0263" || it.text.startsWith("C21") }
            .map { if (it.text == "Sol Ring 1") it.copy(confidence = 0.6) else it }

        val extraction = assertNotNull(extractor.extract(listOf(glared + attribution)))

        assertEquals(false, extraction.upsideDown)
        assertTrue(extraction.clues.placed)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
    }

    @Test
    fun aSurvivingBodyLineAndCopyrightDoNotPlaceTheCardsName() {
        val bottom = solRing.last()
        for (body in listOf("—Solemn Simulacrum", "Solemn Simulacrum")) {
            val first = line(body, 0.15, 0.53, 0.55, 0.56)
            val second = line("Add two colorless mana.", 0.15, 0.72, 0.5, 0.75)
            for (glared in listOf(listOf(first, bottom), listOf(first, second, bottom))) {
                val clues = assertNotNull(extractor.extract(listOf(glared))).clues

                assertEquals("Solemn Simulacrum", clues.name?.candidates?.first()?.name)
                assertEquals(false, clues.placed)
            }
        }
    }

    @Test
    fun withNothingAtEitherEndToGoByTheNameIsNotPlaced() {
        // Neither the collector line nor the copyright line was read, so the attribution may be taken for the name.
        // What matters is that the clues say so, which keeps the resolver from accepting the name alone.
        val bare = solRing.filterNot { it.text == "U 0263" || it.text.startsWith("C21") || it.text.startsWith("TM") }

        val extraction = assertNotNull(extractor.extract(listOf(bare + attribution)))

        assertEquals(false, extraction.clues.placed)
    }

    @Test
    fun aSecondCardsCollectorLineInThePictureIsSaid() {
        val neighbour = line("CLB • EN > Someone Else", 0.13, 0.93, 0.45, 0.945)

        assertTrue(assertNotNull(extractor.extract(listOf(solRing + neighbour))).clues.crowded)
    }

    @Test
    fun whatACardPrintsOnceStandingThereTwiceIsTwoCards() {
        val second = mapOf(
            "the same set and language again" to line("C21 • EN > Someone Else", 0.13, 0.93, 0.45, 0.945),
            "a line with a language and no known set" to line("PRM ★ EN", 0.13, 0.93, 0.3, 0.945),
            "a number with its rarity" to line("R 0100", 0.13, 0.84, 0.25, 0.855),
            "a copyright line" to line("TM & © 2020 Wizards of the Coast", 0.55, 0.86, 0.9, 0.875),
            "a number row left of the card" to line("R 0100", 0.0, 0.86, 0.1, 0.875),
            "a set row left of the card" to line("C21 •", 0.0, 0.88, 0.1, 0.895),
            "a bottom at the other end" to line("124/269", 0.6, 0.1, 0.7, 0.115),
            "a line under the card's last" to line("Enchantment", 0.13, 0.93, 0.3, 0.945),
        )

        second.forEach { (what, extra) ->
            assertTrue(assertNotNull(extractor.extract(listOf(solRing + extra))).clues.crowded, what)
        }
    }

    @Test
    fun aCopyrightLineBesideTheNumberWithTheSetRowUnderItIsOneCard() {
        // Frames since 2015 print the copyright line level with the number on cards without a power and toughness.
        val level = solRing.map { if (it.text.startsWith("TM")) it.copy(box = Region(0.55, 0.86, 0.9, 0.875)) else it }

        val clues = assertNotNull(extractor.extract(listOf(level))).clues

        assertEquals(false, clues.crowded)
        assertTrue(clues.placed)
    }

    @Test
    fun aManaCostOrRulesLineThatReadsLikeANumberAndRarityIsNotASecondCard() {
        val cost = line("1 R", 0.75, 0.13, 0.85, 0.16)
        val rules = line("U 1", 0.15, 0.7, 0.22, 0.73)

        listOf(cost, rules).forEach { extra ->
            assertEquals(false, assertNotNull(extractor.extract(listOf(solRing + extra))).clues.crowded, extra.text)
        }
    }

    @Test
    fun moreRowsAtTheBottomThanACardHasAreTwoCards() {
        // No copyright line and no set code here: only the depth of the bottom says a second card's rows are there.
        val bottom = listOf(line("Illus. Mark Tedin", 0.3, 0.86, 0.6, 0.875), line("TM 1993 Wizards", 0.3, 0.88, 0.6, 0.895))
        val old = solRing.take(3) + bottom

        assertEquals(false, assertNotNull(extractor.extract(listOf(old))).clues.crowded)
        val deeper = old + listOf(line("Something", 0.13, 0.91, 0.3, 0.925), line("Something else", 0.13, 0.93, 0.3, 0.945))
        assertTrue(assertNotNull(extractor.extract(listOf(deeper))).clues.crowded)
    }

    @Test
    fun textAboveTheNameOrWhereTheArtIsMeansTheNameIsNotPlaced() {
        val logoAbove = line("ULTRA PRO", 0.3, 0.09, 0.5, 0.11)
        val underTheName = line("Somebody's", 0.15, 0.2, 0.4, 0.23)
        val besideTheName = line("Somebody's", 0.65, 0.13, 0.9, 0.16)

        listOf(logoAbove, underTheName, besideTheName).forEach { extra ->
            val clues = assertNotNull(extractor.extract(listOf(solRing + extra))).clues
            assertEquals(false, clues.placed, extra.text)
            assertEquals(false, clues.crowded, extra.text)
        }
    }

    @Test
    fun aSecondCardsNameFarAboveTheNameIsTwoCards() {
        // Too far above for both to be in the name bar: the card's own name is then outside it, and still a name.
        val farAbove = line("Lightning Bolt", 0.15, 0.03, 0.5, 0.06)

        assertTrue(assertNotNull(extractor.extract(listOf(solRing + farAbove))).clues.crowded)
    }

    @Test
    fun aSecondCardsNameInTheNameBarJoinsTheCandidates() {
        // Another card's name bar just above this card's: both lines are names, and neither may win by coming first.
        val above = line("Lightning Bolt", 0.15, 0.09, 0.5, 0.12)

        listOf(solRing + above, listOf(above) + solRing).forEach { lines ->
            val name = assertNotNull(assertNotNull(extractor.extract(listOf(lines))).clues.name)
            assertEquals(setOf("Lightning Bolt", "Sol Ring"), name.candidates.take(2).map { it.name }.toSet())
            assertTrue(name.candidates[1].score > 0.99)
        }
    }

    @Test
    fun aCardThatIsSmallAndOffCentreIsReadTheSame() {
        // The same card at 60 % of the size, in the picture's lower right: zoomed out in the stand.
        val small = solRing.map { it.copy(box = Region(0.35 + it.box.left * 0.6, 0.3 + it.box.top * 0.6, 0.35 + it.box.right * 0.6, 0.3 + it.box.bottom * 0.6)) }

        val extraction = assertNotNull(extractor.extract(listOf(small)))

        assertEquals("standard", extraction.template.id)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(CollectorNumber("263"), extraction.clues.collector?.collectorNumber)
        assertEquals(SetCode.of("c21"), extraction.clues.collector?.setCode)
    }

    @Test
    fun withOnlyOneLegibleLineWhatItSaysDecides() {
        // Glare left one line. Nothing says where on the card it is, so it is tried as the name and as the collector line.
        assertEquals("Sol Ring", assertNotNull(extractor.extract(listOf(listOf(line("Sol Ring", 0.4, 0.5, 0.6, 0.53))))).clues.name?.text)
        val collector = assertNotNull(extractor.extract(listOf(listOf(line("C21 • EN", 0.4, 0.5, 0.6, 0.53))))).clues.collector
        assertEquals(SetCode.of("c21"), collector?.setCode)
        assertEquals(false, assertNotNull(extractor.extract(listOf(listOf(line("Sol Ring", 0.4, 0.5, 0.6, 0.53))))).clues.placed)
    }

    @Test
    fun anOldFramesNumberIsReadFromAnywhereAlongTheBottom() {
        val bolt = listOf(
            line("Lightning Bolt", 0.15, 0.13, 0.5, 0.16),
            line("Instant", 0.15, 0.55, 0.3, 0.58),
            line("Christopher Moeller", 0.48, 0.86, 0.66, 0.88),
            line("TM & © 1993-2009 Wizards of the Coast LLC 146/249", 0.42, 0.89, 0.86, 0.905),
        )

        val extraction = assertNotNull(extractor.extract(listOf(bolt)))

        assertEquals("old-frame", extraction.template.id)
        assertEquals(CollectorNumber("146"), extraction.clues.collector?.collectorNumber)
        assertNull(extraction.clues.collector?.setCode)
    }

    @Test
    fun aSplitCardsNamesRunUpItsLeftEdge() {
        val fireIce = listOf(
            line("Fire", 0.14, 0.7, 0.19, 0.85),
            line("Ice", 0.14, 0.27, 0.19, 0.4),
            line("Fire deals 2 damage divided as you choose", 0.3, 0.55, 0.36, 0.9),
            line("U 0290", 0.13, 0.86, 0.25, 0.875),
            line("MH2 • EN", 0.13, 0.88, 0.3, 0.895),
        )

        val extraction = assertNotNull(extractor.extract(listOf(fireIce)))

        assertEquals("split", extraction.template.id)
        assertEquals("Fire", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(SetCode.of("mh2"), extraction.clues.collector?.setCode)
    }

    @Test
    fun sidewaysTextIsNeverAnUprightCardsName() {
        // What ML Kit read off a split card lying well right of the guide: turned half round, "Fire" lands in the top band.
        val fireIce = listOf(line("Fire", 0.4, 0.74, 0.45, 0.88), line("Ice", 0.4, 0.34, 0.45, 0.47), line("MH2 • EN", 0.38, 0.94, 0.6, 0.955))

        val extraction = assertNotNull(extractor.extract(listOf(fireIce)))

        assertEquals("split", extraction.template.id)
        assertEquals(false, extraction.upsideDown)
    }

    @Test
    fun anUprightCardsRulesTextIsNeverASplitCardsName() {
        // The rules text names another card, low on the left: where a split card's first name runs.
        val tutor = solRing + line("Sol Ring", 0.15, 0.7, 0.4, 0.73)
        val named = tutor.map { if (it.text == "Sol Ring 1") it.copy(text = "Lightning Bolt") else it }

        val extraction = assertNotNull(extractor.extract(listOf(named)))

        assertEquals("standard", extraction.template.id)
        assertEquals("Lightning Bolt", extraction.clues.name?.candidates?.first()?.name)
    }

    @Test
    fun rulesTextThatNamesAnotherCardIsNotTheName() {
        // "Sol Ring" appears in the text box of a card whose own name bar was glared out.
        val glared = listOf(
            line("Search your library for Sol Ring", 0.15, 0.65, 0.8, 0.68),
            line("C 0146", 0.13, 0.86, 0.25, 0.875),
            line("M10 • EN", 0.13, 0.88, 0.3, 0.895),
        )

        val extraction = assertNotNull(extractor.extract(listOf(glared)))

        assertNull(extraction.clues.name)
        assertEquals(CollectorNumber("146"), extraction.clues.collector?.collectorNumber)
    }

    @Test
    fun theLineThatIsACardsNameWinsOverOtherTextInTheNameBand() {
        // A sleeve's logo just above the name and the mana cost read as a line of its own, both inside the name bar.
        val sleeved = solRing.map { if (it.text == "Sol Ring 1") it.copy(text = "Sol Ring") else it } +
            listOf(line("ULTRA PRO", 0.3, 0.115, 0.5, 0.128), line("3e0", 0.75, 0.13, 0.85, 0.16))

        val extraction = assertNotNull(extractor.extract(listOf(sleeved)))

        assertEquals("standard", extraction.template.id)
        assertEquals("Sol Ring", extraction.clues.name?.text)
    }

    @Test
    fun aBurstsFramesVoteOnWhatTheySay() {
        val misread = solRing.map { if (it.text == "Sol Ring 1") it.copy(text = "Solemn Simulacrum") else it }

        val extraction = assertNotNull(extractor.extract(listOf(solRing, misread, solRing)))

        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
    }

    @Test
    fun aPictureWithNoCardTextGivesNothing() {
        assertNull(extractor.extract(listOf(emptyList())))
        assertNull(extractor.extract(listOf(listOf(line("zzzz qqqq", 0.2, 0.4, 0.6, 0.45)))))
    }
}
