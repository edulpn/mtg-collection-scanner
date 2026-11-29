package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.scryfall.ScryfallCardDto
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

/** Maps one Scryfall card object to a catalog row, or says why it was left out. Never throws on bad data. */
class ScryfallCardMapper(private val json: Json) {

    sealed interface Result {
        data class Mapped(val row: CatalogRow) : Result
        data class Skipped(val reason: SkipReason) : Result
    }

    enum class SkipReason { DIGITAL, NO_ORACLE_ID, NO_FINISHES, INVALID }

    fun map(card: ScryfallCardDto): Result {
        if (card.digital) return Result.Skipped(SkipReason.DIGITAL)
        val front = card.cardFaces?.firstOrNull()
        val oracleId = card.oracleId ?: front?.oracleId ?: return Result.Skipped(SkipReason.NO_ORACLE_ID)
        val finishes = card.finishes.mapNotNull(Finish::fromScryfall).toSet()
        if (finishes.isEmpty()) return Result.Skipped(SkipReason.NO_FINISHES)
        val images = card.imageUris ?: front?.imageUris
        val faces = card.cardFaces.orEmpty()

        val printing = try {
            Printing(
                id = PrintingId(card.id),
                oracleId = OracleId(oracleId),
                illustrationId = (card.illustrationId ?: front?.illustrationId)?.let(::IllustrationId),
                name = card.name,
                setCode = SetCode.of(card.set),
                setName = card.setName,
                collectorNumber = CollectorNumber(card.collectorNumber),
                language = Language(card.lang),
                rarity = Rarity.fromScryfall(card.rarity),
                finishes = finishes,
                releasedAt = card.releasedAt,
                isPromo = card.promo,
                isArtSeries = card.layout == ART_SERIES_LAYOUT,
                artist = card.artist ?: front?.artist,
                typeLine = card.typeLine ?: faces.mapNotNull { it.typeLine }.joinToString(" // "),
                thumbnailUrl = images?.small,
                imageUrl = images?.normal,
                prices = Prices(
                    usd = Money.parseOrNull(card.prices.usd, Currency.USD),
                    usdFoil = Money.parseOrNull(card.prices.usdFoil, Currency.USD),
                    usdEtched = Money.parseOrNull(card.prices.usdEtched, Currency.USD),
                    eur = Money.parseOrNull(card.prices.eur, Currency.EUR),
                    eurFoil = Money.parseOrNull(card.prices.eurFoil, Currency.EUR),
                ),
                legalities = card.legalities.mapNotNull { (format, value) -> Legality.fromScryfall(value)?.let { format to it } }.toMap(),
                colorIdentity = ManaColor.parse(card.colorIdentity.joinToString("")),
            )
        } catch (_: IllegalArgumentException) {
            return Result.Skipped(SkipReason.INVALID)
        }

        return Result.Mapped(
            CatalogRow(
                printing = printing,
                layout = card.layout,
                frame = card.frame,
                manaCost = card.manaCost,
                manaValue = card.cmc,
                colorIdentity = card.colorIdentity.joinToString(""),
                legalitiesJson = json.encodeToString(LEGALITIES_SERIALIZER, card.legalities),
                imageLarge = images?.large,
                imageArtCrop = images?.artCrop,
                faces = faces.mapIndexed { index, face -> FaceRow(index, face.name, face.manaCost, face.typeLine) },
                names = buildSet {
                    add(card.name)
                    faces.forEach { add(it.name) }
                },
            ),
        )
    }

    private companion object {
        val LEGALITIES_SERIALIZER = MapSerializer(String.serializer(), String.serializer())
    }
}
