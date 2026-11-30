package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CopiesNeedingAttentionTest {
    private val sol = aPrinting(1, name = "Sol Ring")
    private val app = TestCollection(listOf(sol))

    @Test
    fun copiesOnPrintingsTheCatalogLacksNeedAttention() = runTest {
        app.seed(CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2))) // aPrinting(2) isn't in the catalog

        assertEquals(listOf(CopyId("copy-2")), app.needsAttention().map { it.id })
    }

    @Test
    fun nothingNeedsAttentionWithoutACatalog() = runTest {
        app.catalog.meta = null
        app.seed(CopyAdded(aCopy(2)))

        assertEquals(emptyList(), app.needsAttention())
    }
}
