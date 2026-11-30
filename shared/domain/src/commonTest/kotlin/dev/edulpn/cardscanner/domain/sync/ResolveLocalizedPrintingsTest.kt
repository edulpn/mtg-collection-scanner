@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings.Result
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCatalogMeta
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.ExperimentalTime

class ResolveLocalizedPrintingsTest {
    private val elves = aPrinting(1, name = "Llanowar Elves", oracle = 1, setCode = "dom", collectorNumber = "168")
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2, setCode = "2x2", collectorNumber = "117")
    private val japaneseOnly = aPrinting(3, name = "Jace", oracle = 3, setCode = "war", collectorNumber = "54★", language = Language("ja"))
    private val german = Language("de")
    private val japanese = Language("ja")

    private val collection = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ledger = CollectionLedger(collection, clock, SequentialIds("batch"))
    private val catalog = FakeCatalogStore(meta = aCatalogMeta(), printings = listOf(elves, bolt, japaneseOnly))
    private val store = InMemoryLocalizedPrintingStore()
    private val source = FakeLocalizedPrintingSource(
        mapOf(
            "dom/168/de" to details(9_001, "Llanowarelfen"),
            "dom/168/ja" to details(9_002, "ラノワールのエルフ"),
            "2x2/117/de" to details(9_003, "Blitzschlag"),
        ),
    )
    private val resolve = ResolveLocalizedPrintings(ledger, catalog, store, source, clock)

    private fun details(n: Int, name: String) =
        LocalizedPrinting.Details(PrintingId(testUuid(n)), name, "https://cards.scryfall.io/small/$n.jpg", "https://cards.scryfall.io/normal/$n.jpg")

    private suspend fun own(n: Int, printing: Printing, language: Language) {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(n, printing = printing).copy(language = language))) }
    }

    @Test
    fun aCopyInAnotherLanguageThanItsPrintingGetsItsLocalizedPrinting() = runTest {
        own(1, elves, german)

        val result = resolve()

        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), result)
        assertEquals(listOf(LocalizedPrinting(elves.id, german, details(9_001, "Llanowarelfen"), clock.now)), store.all())
    }

    @Test
    fun copiesInTheirPrintingsOwnLanguageNeedNothing() = runTest {
        own(1, elves, Language.ENGLISH)
        own(2, japaneseOnly, japanese)

        assertEquals(Result(0, 0, 0), resolve())
        assertEquals(emptyList(), source.requests)
    }

    @Test
    fun severalCopiesOfOnePrintingAndLanguageAreOneRequest() = runTest {
        own(1, elves, german)
        own(2, elves, german)
        own(3, elves, japanese)
        own(4, bolt, german)

        val result = resolve()

        assertEquals(Result(fetched = 3, unavailable = 0, remaining = 0), result)
        assertEquals(listOf("dom/168/de", "dom/168/ja", "2x2/117/de"), source.requests)
    }

    @Test
    fun whatIsStoredIsNotFetchedAgain() = runTest {
        own(1, elves, german)
        resolve()
        own(2, bolt, german)

        val second = resolve()

        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), second)
        assertEquals(listOf("dom/168/de", "2x2/117/de"), source.requests)
    }

    @Test
    fun aCardScryfallDoesNotHaveIsRememberedAndAskedAboutAgainAfterAWeek() = runTest {
        own(1, bolt, japanese)

        assertEquals(Result(fetched = 0, unavailable = 1, remaining = 0), resolve())
        assertNull(store.all().single().details)

        clock.now += 7.days - 1.hours
        assertEquals(Result(0, 0, 0), resolve())
        assertEquals(1, source.requests.size)

        // By now Scryfall has added the Japanese card.
        source.cards = source.cards + ("2x2/117/ja" to details(9_004, "稲妻"))
        clock.now += 1.hours
        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), resolve())
        assertEquals("稲妻", store.all().single().details?.name)
    }

    @Test
    fun aRunStopsAtItsLimitAndTheNextRunCarriesOn() = runTest {
        own(1, elves, german)
        own(2, elves, japanese)
        own(3, bolt, german)

        assertEquals(Result(fetched = 2, unavailable = 0, remaining = 1), resolve(limit = 2))
        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), resolve(limit = 2))
        assertEquals(3, store.all().size)
    }

    @Test
    fun aFailurePartWayKeepsWhatWasFetchedAndIsThrown() = runTest {
        own(1, elves, german)
        own(2, bolt, german)
        // Requests go in printing-id order: the elves first, then the bolt.
        source.failOn = "2x2/117/de" to IllegalStateException("connection lost")

        val error = assertFailsWith<IllegalStateException> { resolve() }

        assertEquals("connection lost", error.message)
        assertEquals(listOf(elves.id), store.all().map { it.printingId })

        source.failOn = null
        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), resolve())
    }

    @Test
    fun onePrintingThatKeepsFailingDoesNotHoldUpTheOnesAfterIt() = runTest {
        own(1, elves, german)
        own(2, elves, japanese)
        own(3, bolt, german)
        // The first request in the stable order fails on every run.
        source.failOn = "dom/168/de" to IllegalStateException("HTTP 500")

        assertFailsWith<IllegalStateException> { resolve() }

        assertEquals(listOf("dom/168/de", "dom/168/ja", "2x2/117/de"), source.requests)
        assertEquals(setOf(elves.id to japanese, bolt.id to german), store.all().map { it.printingId to it.language }.toSet())
    }

    @Test
    fun aRunGivesUpAfterThreeFailuresInARow() = runTest {
        val unreachable = FakeLocalizedPrintingSource()
        val failing = object : LocalizedPrintingSource {
            override suspend fun fetch(
                setCode: SetCode,
                collectorNumber: CollectorNumber,
                language: Language,
            ): LocalizedPrinting.Details? {
                unreachable.fetch(setCode, collectorNumber, language)
                throw IllegalStateException("no connection")
            }
        }
        own(1, elves, german)
        own(2, elves, japanese)
        own(3, bolt, german)
        own(4, bolt, japanese)

        assertFailsWith<IllegalStateException> { ResolveLocalizedPrintings(ledger, catalog, store, failing, clock)() }

        assertEquals(3, unreachable.requests.size)
        assertEquals(emptyList(), store.all())
    }

    @Test
    fun aCopyWhosePrintingTheCatalogLacksIsLeftAlone() = runTest {
        own(1, aPrinting(77, setCode = "old", collectorNumber = "7"), german)

        assertEquals(Result(0, 0, 0), resolve())
        assertEquals(emptyList(), source.requests)
    }

    @Test
    fun anEmptyCollectionAsksForNothing() = runTest {
        assertEquals(Result(0, 0, 0), resolve())
    }

    @Test
    fun aCollectionThatCannotBeOpenedIsReported() = runTest {
        collection.failLoad = IllegalStateException("damaged")

        assertFailsWith<CollectionError.Unreadable> { resolve() }
    }
}
