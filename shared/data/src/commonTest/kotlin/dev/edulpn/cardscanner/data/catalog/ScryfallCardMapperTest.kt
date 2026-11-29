package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.ScryfallFixtures
import dev.edulpn.cardscanner.data.scryfall.ScryfallCardDto
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.catalog.ManaColor
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Rarity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScryfallCardMapperTest {
    private val json = scryfallJson()
    private val mapper = ScryfallCardMapper(json)

    private fun map(line: String) = mapper.map(json.decodeFromString(ScryfallCardDto.serializer(), line))
    private fun row(line: String) = assertIs<ScryfallCardMapper.Result.Mapped>(map(line)).row

    @Test
    fun mapsANormalCard() {
        val row = row(ScryfallFixtures.SOL_RING)
        val printing = row.printing
        assertEquals(ScryfallFixtures.SOL_RING_ID, printing.id.value)
        assertEquals(ScryfallFixtures.SOL_RING_ORACLE, printing.oracleId.value)
        assertEquals("c21", printing.setCode.value)
        assertEquals("263", printing.collectorNumber.value)
        assertEquals(Rarity.UNCOMMON, printing.rarity)
        assertEquals(setOf(Finish.NONFOIL), printing.finishes)
        assertEquals(Money(149, Currency.USD), printing.prices.usd)
        assertEquals(Money(120, Currency.EUR), printing.prices.eur)
        assertNull(printing.prices.usdFoil)
        assertEquals("https://cards.scryfall.io/small/front/0/a/sol.jpg", printing.thumbnailUrl)
        assertEquals("https://cards.scryfall.io/art_crop/front/0/a/sol.jpg", row.imageArtCrop)
        assertEquals(setOf("Sol Ring"), row.names)
        assertTrue(row.legalitiesJson.contains("\"commander\":\"legal\""))
        assertEquals("", row.colorIdentity)
    }

    @Test
    fun doubleFacedCardsTakeImagesAndArtFromTheFrontFace() {
        val row = row(ScryfallFixtures.DELVER)
        assertEquals("https://cards.scryfall.io/small/front/1/1/delver.jpg", row.printing.thumbnailUrl)
        assertEquals("2c4c2d1b-4c53-4f0c-8f1e-1d3a5b6c7d8e", row.printing.illustrationId?.value)
        assertEquals("Matt Stewart", row.printing.artist)
        assertEquals(listOf("Delver of Secrets", "Insectile Aberration"), row.faces.map { it.name })
        assertEquals(setOf("Delver of Secrets // Insectile Aberration", "Delver of Secrets", "Insectile Aberration"), row.names)
        assertEquals(setOf(Finish.NONFOIL, Finish.FOIL), row.printing.finishes)
        assertEquals("U", row.colorIdentity)
    }

    @Test
    fun reversibleCardsTakeTheOracleIdFromTheirFaces() {
        val row = row(ScryfallFixtures.REVERSIBLE)
        assertEquals(ScryfallFixtures.REVERSIBLE_ORACLE, row.printing.oracleId.value)
        assertEquals("Basic Land — Island // Basic Land — Island", row.printing.typeLine)
    }

    @Test
    fun digitalCardsAreSkipped() {
        assertEquals(ScryfallCardMapper.Result.Skipped(ScryfallCardMapper.SkipReason.DIGITAL), map(ScryfallFixtures.DIGITAL_ONLY))
    }

    @Test
    fun cardsWithoutKnownFinishesAreSkipped() {
        val line = ScryfallFixtures.SOL_RING.replace("\"finishes\":[\"nonfoil\"]", "\"finishes\":[\"glossy\"]")
        assertEquals(ScryfallCardMapper.Result.Skipped(ScryfallCardMapper.SkipReason.NO_FINISHES), map(line))
    }

    @Test
    fun malformedValuesAreSkippedNotThrown() {
        val line = ScryfallFixtures.SOL_RING.replace("\"released_at\":\"2021-04-23\"", "\"released_at\":\"soon\"")
        assertEquals(ScryfallCardMapper.Result.Skipped(ScryfallCardMapper.SkipReason.INVALID), map(line))
    }

    @Test
    fun flagsArtSeriesCards() {
        assertFalse(row(ScryfallFixtures.SOL_RING).printing.isArtSeries)
        val artCard = row(ScryfallFixtures.SOL_RING.replace("\"layout\":\"normal\"", "\"layout\":\"art_series\""))
        assertTrue(artCard.printing.isArtSeries)
        assertEquals("art_series", artCard.layout)
    }

    @Test
    fun mapsLegalitiesAndColorIdentity() {
        val sol = row(ScryfallFixtures.SOL_RING).printing
        assertEquals(
            mapOf("commander" to Legality.LEGAL, "vintage" to Legality.RESTRICTED, "pauper" to Legality.NOT_LEGAL),
            sol.legalities,
        )
        assertEquals(emptySet(), sol.colorIdentity)
        assertEquals(setOf(ManaColor.BLUE), row(ScryfallFixtures.DELVER).printing.colorIdentity)
    }
}
