package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode

class InMemoryLocalizedPrintingStore : LocalizedPrintingStore {
    private val stored = LinkedHashMap<Pair<PrintingId, Language>, LocalizedPrinting>()

    override suspend fun all(): List<LocalizedPrinting> = stored.values.toList()

    override suspend fun put(printing: LocalizedPrinting) {
        stored[printing.printingId to printing.language] = printing
    }
}

/** Answers from [cards], keyed `set/number/language` such as `dom/168/de`. A key that is missing is a card Scryfall doesn't have. */
class FakeLocalizedPrintingSource(
    var cards: Map<String, LocalizedPrinting.Details> = emptyMap(),
) : LocalizedPrintingSource {
    val requests = mutableListOf<String>()

    /** When set, the request with this key throws it, like a connection that drops. */
    var failOn: Pair<String, Exception>? = null

    override suspend fun fetch(setCode: SetCode, collectorNumber: CollectorNumber, language: Language): LocalizedPrinting.Details? {
        val key = "${setCode.value}/${collectorNumber.value}/${language.code}"
        requests += key
        failOn?.let { (failingKey, error) -> if (failingKey == key) throw error }
        return cards[key]
    }
}
