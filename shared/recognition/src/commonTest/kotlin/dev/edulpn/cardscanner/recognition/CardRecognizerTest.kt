package dev.edulpn.cardscanner.recognition

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardRecognizerTest {
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, setCode = "c21", collectorNumber = "263")
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2, setCode = "clb", collectorNumber = "187")
    private val catalog = FakeCatalogStore(printings = listOf(sol), names = listOf(CardName(sol.oracleId, sol.name)))
    private val version = MutableStateFlow(1L)

    private fun TestScope.recognizer() = CardRecognizer(catalog, version, StandardTestDispatcher(testScheduler))

    private fun card(name: String, number: String, set: String) = listOf(
        listOf(
            TextLine(name, Region(0.15, 0.13, 0.5, 0.16), 0.9),
            TextLine("U $number", Region(0.13, 0.86, 0.25, 0.875), 0.9),
            TextLine("$set • EN", Region(0.13, 0.88, 0.3, 0.895), 0.9),
        ),
    )

    @Test
    fun aCardsTextBecomesAReading() = runTest {
        val recognition = recognizer().recognize(card("Sol Ring", "0263", "C21"))

        assertEquals(sol, recognition.reading.best?.printing)
        assertTrue(recognition.reading.autoAccept)
        assertEquals("standard", recognition.extraction?.template?.id)
    }

    @Test
    fun withNoCatalogInstalledEveryCardIsUnreadable() = runTest {
        catalog.names = emptyList()

        val recognition = recognizer().recognize(card("Sol Ring", "0263", "C21"))

        assertEquals(ScanReading.UNREADABLE, recognition.reading)
        assertNull(recognition.extraction)
    }

    @Test
    fun textThatIsNoCardIsUnreadable() = runTest {
        assertEquals(ScanReading.UNREADABLE, recognizer().recognize(listOf(emptyList())).reading)
    }

    @Test
    fun catalogSwapDuringPrintingLookupRequiresReview() = runTest {
        val reprint = aPrinting(3, name = sol.name, oracle = 1, setCode = "c22", collectorNumber = "258")
        val swappingCatalog = object : CatalogStore by catalog {
            override suspend fun printingsOf(oracleId: OracleId): List<Printing> {
                val printings = catalog.printingsOf(oracleId)
                catalog.printings = listOf(sol, reprint)
                version.value = 2L
                return printings
            }
        }
        val recognizer = CardRecognizer(swappingCatalog, version, StandardTestDispatcher(testScheduler))
        val frames = listOf(
            listOf(
                TextLine(sol.name, Region(0.15, 0.13, 0.5, 0.16), 0.9),
                TextLine("Artifact", Region(0.15, 0.55, 0.3, 0.58), 0.9),
                TextLine("C21 • EN", Region(0.13, 0.88, 0.3, 0.895), 0.9),
            ),
        )

        val recognition = recognizer.recognize(frames)

        assertEquals(sol, recognition.reading.best?.printing)
        assertFalse(recognition.reading.autoAccept)
    }

    @Test
    fun theMatcherIsBuiltOncePerCatalogAndAgainAfterASwap() = runTest {
        val recognizer = recognizer()
        recognizer.warmUp()
        recognizer.recognize(card("Sol Ring", "0263", "C21"))
        recognizer.recognize(card("Sol Ring", "0263", "C21"))
        assertEquals(1, catalog.allNamesCalls)
        assertEquals(null, recognizer.recognize(card("Lightning Bolt", "0187", "CLB")).reading.best?.printing?.takeIf { it == bolt })

        catalog.printings = listOf(sol, bolt)
        catalog.names = listOf(CardName(sol.oracleId, sol.name), CardName(bolt.oracleId, bolt.name))
        version.value = 2L

        assertEquals(bolt, recognizer.recognize(card("Lightning Bolt", "0187", "CLB")).reading.best?.printing)
        assertEquals(2, catalog.allNamesCalls)
    }
}
