package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DefaultCardSearchRepositoryTest {
    private val promo = aPrinting(n = 1, name = "Sol Ring", oracle = 1, releasedAt = "2025-01-01", isPromo = true)
    private val newest = aPrinting(n = 2, name = "Sol Ring", oracle = 1, releasedAt = "2024-06-01")
    private val older = aPrinting(n = 3, name = "Sol Ring", oracle = 1, releasedAt = "2010-01-01")
    private val bolt = aPrinting(n = 4, name = "Lightning Bolt", oracle = 2)
    private val store = FakeCatalogStore(
        printings = listOf(promo, newest, older, bolt),
        names = listOf(CardName(oracleIdOf(1), "Sol Ring"), CardName(oracleIdOf(2), "Lightning Bolt")),
    )
    private val version = MutableStateFlow(1L)
    private val repository = DefaultCardSearchRepository(store, version, Dispatchers.Unconfined)

    @Test
    fun prefersTheNewestNonPromoPrinting() = runTest {
        val result = repository.search("Sol Rinq").first()
        assertEquals(oracleIdOf(1), result.oracleId)
        assertEquals(newest, result.printing)
    }

    @Test
    fun fallsBackToAPromoWhenThatIsAllThereIs() = runTest {
        store.printings = listOf(promo, bolt)
        assertEquals(promo, repository.search("sol ring").first().printing)
    }

    @Test
    fun shortQueriesReturnNothing() = runTest {
        assertTrue(repository.search("s").isEmpty())
        assertEquals(0, store.allNamesCalls)
    }

    @Test
    fun theMatcherIsCachedUntilTheCatalogChanges() = runTest {
        repository.search("sol")
        repository.search("bolt")
        assertEquals(1, store.allNamesCalls)

        version.value = 2
        repository.search("sol")
        assertEquals(2, store.allNamesCalls)
    }

    @Test
    fun noCatalogMeansNoResults() = runTest {
        store.names = emptyList()
        assertTrue(repository.search("sol ring").isEmpty())
    }

    @Test
    fun artSeriesCardsRankBelowRealCards() = runTest {
        val artCard = aPrinting(n = 10, name = "Insectile Aberration // Insectile Aberration", oracle = 10, isArtSeries = true)
        val delver = aPrinting(n = 11, name = "Delver of Secrets // Insectile Aberration", oracle = 11)
        store.printings = listOf(artCard, delver)
        store.names = listOf(
            CardName(oracleIdOf(10), "Insectile Aberration // Insectile Aberration"),
            CardName(oracleIdOf(10), "Insectile Aberration"),
            CardName(oracleIdOf(11), "Delver of Secrets // Insectile Aberration"),
            CardName(oracleIdOf(11), "Insectile Aberration"),
        )

        val results = repository.search("insectile aberation")

        assertEquals(listOf(oracleIdOf(11), oracleIdOf(10)), results.map { it.oracleId })
    }

    @Test
    fun artSeriesCardsDontCrowdRealCardsOutOfTheLimit() = runTest {
        val artCards = (20..24).map { aPrinting(n = it, name = "Sol Ring", oracle = it, isArtSeries = true) }
        store.printings = artCards + newest
        store.names = artCards.map { CardName(it.oracleId, "Sol Ring") } + CardName(oracleIdOf(1), "Sol Rings")

        val results = repository.search("sol ring", limit = 3)

        assertEquals(3, results.size)
        assertEquals(oracleIdOf(1), results.first().oracleId)
    }
}
