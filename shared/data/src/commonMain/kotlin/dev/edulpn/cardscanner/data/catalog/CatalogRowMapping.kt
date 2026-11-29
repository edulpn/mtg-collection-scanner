package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.Face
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import dev.edulpn.cardscanner.data.catalog.db.Printing as PrintingRow

/** Scryfall's `layout` for Art Series cards. */
internal const val ART_SERIES_LAYOUT = "art_series"

internal fun CatalogRow.toPrintingRow(): PrintingRow = PrintingRow(
    id = printing.id.value,
    oracle_id = printing.oracleId.value,
    illustration_id = printing.illustrationId?.value,
    name = printing.name,
    lang = printing.language.code,
    set_code = printing.setCode.value,
    set_name = printing.setName,
    collector_number = printing.collectorNumber.value,
    rarity = printing.rarity.name,
    finishes = printing.finishes.sortedBy { it.ordinal }.joinToString(",") { it.name },
    layout = layout,
    frame = frame,
    promo = if (printing.isPromo) 1L else 0L,
    released_at = printing.releasedAt,
    artist = printing.artist,
    type_line = printing.typeLine,
    mana_cost = manaCost,
    mana_value = manaValue,
    color_identity = colorIdentity,
    legalities = legalitiesJson,
    image_small = printing.thumbnailUrl,
    image_normal = printing.imageUrl,
    image_large = imageLarge,
    image_art_crop = imageArtCrop,
    usd_cents = printing.prices.usd?.minorUnits,
    usd_foil_cents = printing.prices.usdFoil?.minorUnits,
    usd_etched_cents = printing.prices.usdEtched?.minorUnits,
    eur_cents = printing.prices.eur?.minorUnits,
    eur_foil_cents = printing.prices.eurFoil?.minorUnits,
)

internal fun CatalogRow.toFaceRows(): List<Face> =
    faces.map { Face(printing.id.value, it.index.toLong(), it.name, it.manaCost, it.typeLine) }

internal fun PrintingRow.toDomain(): Printing = Printing(
    id = PrintingId(id),
    oracleId = OracleId(oracle_id),
    illustrationId = illustration_id?.let(::IllustrationId),
    name = name,
    setCode = SetCode.of(set_code),
    setName = set_name,
    collectorNumber = CollectorNumber(collector_number),
    language = Language(lang),
    rarity = Rarity.valueOf(rarity),
    finishes = finishes.split(',').map(Finish::valueOf).toSet(),
    releasedAt = released_at,
    isPromo = promo != 0L,
    isArtSeries = layout == ART_SERIES_LAYOUT,
    artist = artist,
    typeLine = type_line,
    thumbnailUrl = image_small,
    imageUrl = image_normal,
    prices = Prices(
        usd = usd_cents?.let { Money(it, Currency.USD) },
        usdFoil = usd_foil_cents?.let { Money(it, Currency.USD) },
        usdEtched = usd_etched_cents?.let { Money(it, Currency.USD) },
        eur = eur_cents?.let { Money(it, Currency.EUR) },
        eurFoil = eur_foil_cents?.let { Money(it, Currency.EUR) },
    ),
    legalities = parseLegalities(legalities),
    colorIdentity = ManaColor.parse(color_identity),
)

private val LEGALITIES_SERIALIZER = MapSerializer(String.serializer(), String.serializer())
private val LEGALITIES_JSON = Json { ignoreUnknownKeys = true }

/** Reads the stored `legalities` JSON; values Scryfall adds later are skipped, and unreadable JSON means "unknown". */
private fun parseLegalities(json: String): Map<String, Legality> =
    runCatching { LEGALITIES_JSON.decodeFromString(LEGALITIES_SERIALIZER, json) }.getOrDefault(emptyMap())
        .mapNotNull { (format, value) -> Legality.fromScryfall(value)?.let { format to it } }
        .toMap()
