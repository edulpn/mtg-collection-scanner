package dev.edulpn.cardscanner.recognition.names

import kotlin.test.Test
import kotlin.test.assertEquals

class NameNormalizerTest {
    @Test
    fun foldsCaseDiacriticsAndPunctuation() {
        assertEquals("jotun grunt", NameNormalizer.normalize("Jötun Grunt"))
        assertEquals("aether vial", NameNormalizer.normalize("Æther Vial"))
        assertEquals("urzas saga", NameNormalizer.normalize("Urza’s Saga"))
        assertEquals("fire ice", NameNormalizer.normalize("Fire // Ice"))
        assertEquals("borrowing 100 000 arrows", NameNormalizer.normalize("Borrowing 100,000 Arrows"))
    }

    @Test
    fun matchKeyCollapsesCommonMisreads() {
        assertEquals(NameNormalizer.matchKey("Lightning Bolt"), NameNormalizer.matchKey("Lightning Bo1t"))
        assertEquals(NameNormalizer.matchKey("Thorn Elemental"), NameNormalizer.matchKey("Thom Elemental"))
        assertEquals(NameNormalizer.matchKey("Solemn Simulacrum"), NameNormalizer.matchKey("S0lemn Simulacrum"))
    }

    @Test
    fun blankInputGivesEmptyKey() {
        assertEquals("", NameNormalizer.matchKey(" // ! "))
    }
}
