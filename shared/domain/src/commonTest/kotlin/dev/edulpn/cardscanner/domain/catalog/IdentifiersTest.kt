package dev.edulpn.cardscanner.domain.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class IdentifiersTest {
    @Test
    fun printingIdAcceptsScryfallUuidsOnly() {
        PrintingId("0afa0e33-4804-4b00-b625-c2d6b61090fc")
        assertFailsWith<IllegalArgumentException> { PrintingId("not-a-uuid") }
        assertFailsWith<IllegalArgumentException> { PrintingId("0AFA0E33-4804-4B00-B625-C2D6B61090FC") }
    }

    @Test
    fun setCodeIsNormalisedToLowerCase() {
        assertEquals("dmu", SetCode.of(" DMU ").value)
        assertEquals("30a", SetCode.of("30A").value)
        assertFailsWith<IllegalArgumentException> { SetCode.of("") }
        assertFailsWith<IllegalArgumentException> { SetCode.of("dm-u") }
    }

    @Test
    fun collectorNumbersSortByNumericPrefixThenText() {
        val sorted = listOf("123a", "12", "★5", "123", "2").map(::CollectorNumber).sorted().map { it.value }
        assertEquals(listOf("2", "12", "123", "123a", "★5"), sorted)
        assertNull(CollectorNumber("★5").numericPrefix)
    }

    @Test
    fun languageCodesFollowScryfall() {
        assertEquals("en", Language.ENGLISH.code)
        Language("zhs")
        assertFailsWith<IllegalArgumentException> { Language("EN") }
    }

    @Test
    fun finishAndRarityParseScryfallNames() {
        assertEquals(Finish.ETCHED, Finish.fromScryfall("etched"))
        assertNull(Finish.fromScryfall("glossy"))
        assertEquals(Rarity.MYTHIC, Rarity.fromScryfall("mythic"))
        assertEquals(Rarity.SPECIAL, Rarity.fromScryfall("something-new"))
    }
}
