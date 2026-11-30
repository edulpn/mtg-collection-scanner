package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.LocalizedCardDto
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode

/** Scryfall's `/cards/:set/:number/:lang` (spec §5.7). */
class ScryfallLocalizedPrintingSource(private val client: ScryfallClient) : LocalizedPrintingSource {

    override suspend fun fetch(setCode: SetCode, collectorNumber: CollectorNumber, language: Language): LocalizedPrinting.Details? {
        val card = client.localizedCard(setCode.value, collectorNumber.value, language.code) ?: return null
        // Anything but the language asked for, or an id that isn't one, is treated as "Scryfall doesn't have it".
        if (card.lang != language.code) return null
        val id = try {
            PrintingId(card.id)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val images = card.imageUris ?: card.cardFaces?.firstOrNull()?.imageUris
        return LocalizedPrinting.Details(id, card.printedName(), images?.small, images?.normal)
    }

    /** The name as printed: the card's own, else its faces' joined like Scryfall joins English ones, else the English name. */
    private fun LocalizedCardDto.printedName(): String =
        printedName
            ?: cardFaces?.takeIf { faces -> faces.any { it.printedName != null } }?.joinToString(" // ") { it.printedName ?: it.name }
            ?: name
}
