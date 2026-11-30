@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.Localized_printing
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SqlLocalizedPrintingStoreTest {
    private val database = inMemoryCollectionDatabase()
    private val store = SqlLocalizedPrintingStore(database, Dispatchers.Unconfined)
    private val checkedAt = Instant.parse("2026-12-01T08:30:00Z")

    private val german = LocalizedPrinting(
        printingId = aPrinting(1).id,
        language = Language("de"),
        details = LocalizedPrinting.Details(
            scryfallId = PrintingId(testUuid(9_001)),
            name = "Llanowarelfen",
            thumbnailUrl = "https://cards.scryfall.io/small/front/a/b/de.jpg",
            imageUrl = "https://cards.scryfall.io/normal/front/a/b/de.jpg",
        ),
        checkedAt = checkedAt,
    )

    @Test
    fun aNewCollectionHasNone() = runTest {
        assertEquals(emptyList(), store.all())
    }

    @Test
    fun readsBackWhatWasSaved() = runTest {
        val japanese = german.copy(language = Language("ja"), details = german.details!!.copy(name = "ラノワールのエルフ", thumbnailUrl = null, imageUrl = null))
        val unavailable = LocalizedPrinting(aPrinting(2).id, Language("ko"), details = null, checkedAt = checkedAt)

        store.put(german)
        store.put(japanese)
        store.put(unavailable)

        assertEquals(setOf(german, japanese, unavailable), SqlLocalizedPrintingStore(database, Dispatchers.Unconfined).all().toSet())
    }

    @Test
    fun savingAgainReplacesTheSamePrintingAndLanguage() = runTest {
        store.put(LocalizedPrinting(german.printingId, german.language, details = null, checkedAt = checkedAt))

        val later = german.copy(checkedAt = Instant.parse("2026-12-09T08:30:00Z"))
        store.put(later)

        assertEquals(listOf(later), store.all())
    }

    @Test
    fun aRowThatCannotBeReadIsSkippedNotFatal() = runTest {
        store.put(german)
        database.collectionQueries.putLocalizedPrinting(Localized_printing("not-an-id", "de", null, null, null, null, checkedAt.toString()))
        database.collectionQueries.putLocalizedPrinting(Localized_printing(aPrinting(3).id.value, "de", null, null, null, null, "not a time"))

        assertEquals(listOf(german), store.all())
    }
}
