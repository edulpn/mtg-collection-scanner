package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CardLookupTest {
    private val sol = aPrinting(1, name = "Sol Ring")
    private val newerSol = aPrinting(2, name = "Sol Ring", oracle = 1, releasedAt = "2025-01-01")
    private val bolt = aPrinting(3, name = "Lightning Bolt")
    private val lookup = CardLookup(FakeCatalogStore(printings = listOf(sol, newerSol, bolt)))
    private val deck = aDeck(1)

    @Test
    fun resolvesCopiesAndPreferredPrintingsInBulk() = runTest {
        val copy = aCopy(1, printing = sol)
        val slot = aSlot(1, deck.id, bolt.oracleId, preferred = bolt.id)

        val info = lookup.lookUp(listOf(copy), listOf(slot))

        assertEquals(sol, info.printingOf(copy))
        assertEquals(bolt, info.printingFor(slot, filler = null))
    }

    @Test
    fun aMissingEntryWithNoPreferenceShowsTheNewestPrinting() = runTest {
        val slot = aSlot(1, deck.id, sol.oracleId)

        assertEquals(newerSol, lookup.lookUp(emptyList(), listOf(slot)).printingFor(slot, filler = null))
    }

    @Test
    fun aFilledEntryShowsItsCopysPrinting() = runTest {
        val copy = aCopy(1, printing = sol, containerId = deck.id)
        val slot = aSlot(1, deck.id, sol.oracleId, preferred = newerSol.id, copyId = copy.id)

        val info = lookup.lookUp(listOf(copy), listOf(slot))

        assertEquals(sol, info.printingFor(slot, copy))
        assertEquals(emptyMap(), info.newestByOracle)
    }

    @Test
    fun printingsTheCatalogLacksResolveToNull() = runTest {
        val copy = aCopy(9) // aPrinting(9) isn't in the catalog

        assertNull(lookup.lookUp(listOf(copy)).printingOf(copy))
    }

    @Test
    fun nothingToLookUpIsEmpty() = runTest {
        assertEquals(CardInfo.EMPTY, lookup.lookUp(emptyList()))
    }
}
