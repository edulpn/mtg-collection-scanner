@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.data.collection.db.Localized_printing
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Localized printings in `collection.db` (spec §5.7). */
class SqlLocalizedPrintingStore(
    private val database: CollectionDatabase,
    private val io: CoroutineDispatcher,
) : LocalizedPrintingStore {

    /** A row this version can't read (a bad id, say) is skipped: it is fetched again rather than failing every read. */
    override suspend fun all(): List<LocalizedPrinting> = withContext(io) {
        database.collectionQueries.allLocalizedPrintings().executeAsList().mapNotNull { row ->
            try {
                row.toDomain()
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    override suspend fun put(printing: LocalizedPrinting) {
        withContext(io) {
            database.collectionQueries.putLocalizedPrinting(
                Localized_printing(
                    printing_id = printing.printingId.value,
                    lang = printing.language.code,
                    scryfall_id = printing.details?.scryfallId?.value,
                    name = printing.details?.name,
                    image_small = printing.details?.thumbnailUrl,
                    image_normal = printing.details?.imageUrl,
                    checked_at = printing.checkedAt.toString(),
                ),
            )
        }
    }

    private fun Localized_printing.toDomain(): LocalizedPrinting {
        val scryfallId = scryfall_id
        val printedName = name
        return LocalizedPrinting(
            printingId = PrintingId(printing_id),
            language = Language(lang),
            details = if (scryfallId != null && printedName != null) {
                LocalizedPrinting.Details(PrintingId(scryfallId), printedName, image_small, image_normal)
            } else {
                null
            },
            checkedAt = Instant.parse(checked_at),
        )
    }
}
