@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.catalog.ManaColor
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Prices
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** A valid, deterministic Scryfall-shaped UUID for test number [n]. */
fun testUuid(n: Int): String = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

fun oracleIdOf(oracle: Int): OracleId = OracleId(testUuid(100_000 + oracle))

fun aPrinting(
    n: Int = 1,
    name: String = "Test Card $n",
    oracle: Int = n,
    setCode: String = "tst",
    collectorNumber: String = "$n",
    releasedAt: String = "2024-01-01",
    isPromo: Boolean = false,
    finishes: Set<Finish> = setOf(Finish.NONFOIL),
    isArtSeries: Boolean = false,
    legalities: Map<String, Legality> = emptyMap(),
    colorIdentity: Set<ManaColor> = emptySet(),
    language: Language = Language.ENGLISH,
    rarity: Rarity = Rarity.COMMON,
): Printing = Printing(
    id = PrintingId(testUuid(n)),
    oracleId = oracleIdOf(oracle),
    illustrationId = IllustrationId(testUuid(200_000 + n)),
    name = name,
    setCode = SetCode.of(setCode),
    setName = "Test Set",
    collectorNumber = CollectorNumber(collectorNumber),
    language = language,
    rarity = rarity,
    finishes = finishes,
    releasedAt = releasedAt,
    isPromo = isPromo,
    isArtSeries = isArtSeries,
    artist = "Test Artist",
    typeLine = "Artifact",
    thumbnailUrl = "https://cards.scryfall.io/small/front/test/$n.jpg",
    imageUrl = "https://cards.scryfall.io/normal/front/test/$n.jpg",
    prices = Prices(usd = Money(100, Currency.USD)),
    legalities = legalities,
    colorIdentity = colorIdentity,
)

fun aCatalogMeta(
    bulkUpdatedAt: String = "2026-11-01T10:00:00Z",
    gameplayHash: String? = "sha256:aaa",
    printingCount: Long = 100,
): CatalogMeta = CatalogMeta(Instant.parse(bulkUpdatedAt), gameplayHash, printingCount)
