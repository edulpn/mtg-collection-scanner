package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.domain.catalog.CatalogError

/** Checks a candidate catalog before it may be swapped in (spec §7.3 step 3). */
class CatalogValidation(
    private val minPrintings: Long,
    private val requiredNames: Set<String>,
) {
    fun check(db: CatalogDatabase) {
        val queries = db.catalogQueries
        val count = queries.printingCount().executeAsOne()
        if (count < minPrintings) {
            throw CatalogError.ValidationFailed("only $count printings, expected at least $minPrintings")
        }
        val missing = requiredNames.filter { queries.nameCount(it).executeAsOne() == 0L }
        if (missing.isNotEmpty()) {
            throw CatalogError.ValidationFailed("missing ${missing.joinToString()}")
        }
    }

    companion object {
        /** default_cards has over 100k non-digital rows; a file far below that is truncated or wrong. */
        val PRODUCTION = CatalogValidation(
            minPrintings = 80_000,
            requiredNames = setOf("Island", "Sol Ring", "Lightning Bolt"),
        )
    }
}
