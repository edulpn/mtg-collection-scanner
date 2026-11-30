package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CollectorLineParserTest {
    private val parser = CollectorLineParser(
        listOf("m15", "dom", "znr", "mom", "fdn", "war", "one", "2x2", "40k", "plst", "sld", "all", "rav", "eve").map(SetCode::of).toSet(),
    )

    private fun clue(set: String?, number: String?, language: String?, rarity: Rarity?, confidence: Double = 1.0) = CollectorClue(
        setCode = set?.let(SetCode::of),
        collectorNumber = number?.let(::CollectorNumber),
        language = language?.let(::Language),
        rarity = rarity,
        confidence = confidence,
    )

    @Test
    fun readsTheLayoutUsedFrom2014() {
        assertEquals(clue("m15", "100", "en", Rarity.RARE), parser.parse("100/269 R\nM15 • EN ✎ Chase Stone"))
        assertEquals(clue("war", "100", "en", Rarity.UNCOMMON), parser.parse("100/264 U\nWAR • EN ✎ Yongjae Choi"))
    }

    @Test
    fun readsTheLayoutUsedFrom2023() {
        assertEquals(clue("mom", "100", "en", Rarity.COMMON), parser.parse("C 0100\nMOM • EN ✎ Campbell White"))
        assertEquals(clue("fdn", "7", "en", Rarity.MYTHIC), parser.parse("M 0007\nFDN • EN ✎ Alexander Mokhov"))
    }

    @Test
    fun theConfidenceIsCarriedThrough() {
        assertEquals(0.62, parser.parse("C 0100\nMOM • EN", confidence = 0.62)?.confidence)
    }

    @Test
    fun aFoilStarInsteadOfTheDotChangesNothing() {
        assertEquals(clue("mom", "234", "en", Rarity.UNCOMMON), parser.parse("U 0234\nMOM ★ EN ✎ Someone"))
    }

    @Test
    fun printedLanguageCodesBecomeScryfallOnes() {
        assertEquals(Language("ja"), parser.parse("C 0100\nMOM • JP")?.language)
        assertEquals(Language("es"), parser.parse("C 0100\nMOM • SP")?.language)
        assertEquals(Language("zhs"), parser.parse("C 0100\nMOM • CS")?.language)
        assertEquals(Language("zht"), parser.parse("C 0100\nMOM • CT")?.language)
        assertEquals(Language("ko"), parser.parse("C 0100\nMOM • KR")?.language)
        assertEquals(Language("de"), parser.parse("C 0100\nMOM • DE")?.language)
    }

    @Test
    fun lookAlikeCharactersAreReadAsWhatFits() {
        // Zeros read as the letter O in the number, and the letter O read as a zero in the set code.
        assertEquals(clue("mom", "100", "en", Rarity.COMMON), parser.parse("C O1OO\nM0M . EN"))
        assertEquals(clue("one", "15", "en", Rarity.RARE), parser.parse("R 00l5\n0NE - EN"))
        assertEquals(clue("dom", "168", "en", Rarity.COMMON), parser.parse("l68/269 C\nD0M • EN"))
    }

    @Test
    fun aLostSeparatorStillSplitsSetAndLanguage() {
        assertEquals(clue("dom", "168", "en", Rarity.COMMON), parser.parse("168/269 C\nDOMEN ✎ Chris Rahn"))
        assertEquals(clue("znr", "200", "en", Rarity.COMMON), parser.parse("200/280 C ZNR EN Wylie Beckert"))
    }

    @Test
    fun setCodesWithDigitsAreNotTakenForTheNumber() {
        assertEquals(clue("2x2", "117", "en", Rarity.RARE), parser.parse("117/331 R\n2X2 • EN ✎ Someone"))
        assertEquals(clue("40k", "8", "en", Rarity.RARE), parser.parse("R 0008\n40K • EN ✎ Someone"))
    }

    @Test
    fun anArtistNameThatSpellsASetCodeIsNotTheSet() {
        assertEquals(clue("war", "100", "en", Rarity.UNCOMMON), parser.parse("100/264 U\nWAR • EN ✎ Dom One"))
        // Even when the artist's name comes first in what was read.
        assertEquals(SetCode.of("znr"), parser.parse("ONE 200/280 C\nZNR • EN")?.setCode)
    }

    @Test
    fun anArtistNameThatEndsLikeALanguageIsNotASetGluedToIt() {
        // "ALLEN" is the set ALL followed by EN, and "RAVEN" is RAV followed by EN; the misread set codes still win.
        assertEquals(clue("mom", "100", "en", Rarity.COMMON), parser.parse("C 0100\nM0M • EN ✎ Allen Williams"))
        assertEquals(clue("sld", "1", "en", Rarity.SPECIAL), parser.parse("S 0001\n5LD • EN ✎ Raven Mimura"))
        assertEquals(SetCode.of("mom"), parser.parse("C 0100\nMOM • EN ✎ Allen Williams")?.setCode)
    }

    @Test
    fun aSetCodeStandingAloneBeatsAnArtistNameThatLooksGlued() {
        // "ALLEN" would be ALL + EN and "RAVEN" RAV + EN, but MOM is a known set code by itself.
        assertEquals(clue("mom", null, null, null), parser.parse("MOM ✎ Allen Williams"))
        assertEquals(clue("mom", null, null, null), parser.parse("MOM • FN ✎ Allen Williams"))
        assertEquals(clue("mom", null, null, null), parser.parse("MOM ✎ Raven Mimura"))
    }

    @Test
    fun aGluedSetAndLanguageThatOpensTheLineBeatsAnArtistNameThatIsASetCode() {
        assertEquals(clue("dom", "168", "en", Rarity.COMMON), parser.parse("C 0168\nDOMEN ✎ Eve Ventrue"))
    }

    @Test
    fun nothingAfterTheLanguageOnItsLineIsTakenForTheSet() {
        val withEve = CollectorLineParser(listOf("dom", "eve", "mom").map(SetCode::of).toSet())

        assertEquals(clue(null, null, "en", null), parser.parse("ZXR • EN ✎ Dom One"))
        assertEquals(clue(null, null, "en", null), withEve.parse("XOM • EN ✎ Eve Ventrue"))
        // The line before it can still hold the set.
        assertEquals(SetCode.of("dom"), withEve.parse("DOM\nXOM • EN ✎ Eve Ventrue")?.setCode)
    }

    @Test
    fun aLetterAfterTheNumberIsKept() {
        assertEquals(CollectorNumber("123a"), parser.parse("123A/250 C\nDOM • EN")?.collectorNumber)
    }

    @Test
    fun anUnknownSetCodeIsLeftOut() {
        assertEquals(clue(null, "123", "en", Rarity.RARE), parser.parse("123/200 R\nXYZ • EN ✎ Someone"))
    }

    @Test
    fun aMisreadThatCouldBeTwoSetsIsLeftOut() {
        val twoCandidates = CollectorLineParser(setOf(SetCode.of("m10"), SetCode.of("mio")))

        assertNull(twoCandidates.parse("C 0100\nM1O • EN")?.setCode)
        assertEquals(SetCode.of("m10"), twoCandidates.parse("C 0100\nM10 • EN")?.setCode)
    }

    @Test
    fun partsThatCouldNotBeReadAreMissing() {
        assertEquals(clue("mom", null, "en", null), parser.parse("MOM • EN ✎ Campbell White"))
        assertEquals(clue(null, "100", null, Rarity.COMMON), parser.parse("C 0100"))
        assertEquals(clue(null, null, "en", null), parser.parse("EN"))
    }

    @Test
    fun landsAndSpecialRaritiesAreRead() {
        assertEquals(Rarity.COMMON, parser.parse("L 0280\nMOM • EN")?.rarity)
        assertEquals(Rarity.SPECIAL, parser.parse("S 0001\nSLD • EN")?.rarity)
        // T is a token's mark, which isn't a rarity.
        assertNull(parser.parse("T 0012\nMOM • EN")?.rarity)
    }

    @Test
    fun theRarityIsTheLetterNextToTheNumberOnly() {
        // "R" here belongs to the artist's initials, not to the number.
        assertNull(parser.parse("0100\nMOM • EN ✎ R Artist")?.rarity)
    }

    @Test
    fun textThatIsNotACollectorLineGivesNothing() {
        assertNull(parser.parse(""))
        assertNull(parser.parse("   \n  "))
        assertNull(parser.parse("Lightning Bolt"))
        assertNull(parser.parse("Illus. Christopher Rush"))
        assertNull(parser.parse("™ & © Wizards of the Coast"))
    }

    @Test
    fun aParserWithNoSetCodesStillReadsTheRest() {
        assertEquals(clue(null, "100", "en", Rarity.COMMON), CollectorLineParser(emptySet()).parse("C 0100\nMOM • EN"))
    }
}
