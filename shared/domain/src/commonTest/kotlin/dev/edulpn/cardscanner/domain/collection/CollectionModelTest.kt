package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CollectionModelTest {
    @Test
    fun idsRejectBlankValues() {
        assertFailsWith<IllegalArgumentException> { CopyId(" ") }
        assertFailsWith<IllegalArgumentException> { ContainerId("") }
        assertFailsWith<IllegalArgumentException> { SlotId("") }
        assertFailsWith<IllegalArgumentException> { BatchId("") }
    }

    @Test
    fun unsortedIsTheFixedRoot() {
        assertEquals(ContainerId.UNSORTED, Container.Unsorted.id)
        assertEquals("Unsorted", Container.Unsorted.name)
        assertNull(Container.Unsorted.parentId)
    }

    @Test
    fun containersNeedANameAndCantTakeUnsortedsId() {
        assertFailsWith<IllegalArgumentException> { aFolder(1, name = "  ") }
        assertFailsWith<IllegalArgumentException> { aDeck(1, name = "") }
        assertFailsWith<IllegalArgumentException> {
            Container.Folder(ContainerId.UNSORTED, "Sneaky", parentId = null, createdAt = aFolder(1).createdAt)
        }
    }

    @Test
    fun aDeckGoesHomeToUnsortedByDefault() {
        assertEquals(ContainerId.UNSORTED, aDeck(1).homeContainerId)
    }

    @Test
    fun acquiredDatesMustBeIsoDates() {
        aCopy(1).copy(acquiredOn = "2026-11-29")
        assertFailsWith<IllegalArgumentException> { aCopy(1).copy(acquiredOn = "29/11/2026") }
    }

    @Test
    fun onlyAPrintingsOwnFinishesAreAllowed() {
        val printing = aPrinting(1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
        assertEquals(Finish.FOIL, printing.requireFinish(Finish.FOIL))
        val error = assertFailsWith<CollectionError.InvalidFinish> { printing.requireFinish(Finish.ETCHED) }
        assertEquals(Finish.ETCHED, error.finish)
        assertEquals(printing.id, error.printingId)
    }

    @Test
    fun aSlotWithoutACopyIsMissing() {
        val printing = aPrinting(1)
        val deck = aDeck(1)
        assertTrue(aSlot(1, deck.id, printing.oracleId).isMissing)
        assertFalse(aSlot(2, deck.id, printing.oracleId, copyId = CopyId("copy-1")).isMissing)
    }

    @Test
    fun formatsKnowTheirScryfallLegalityKey() {
        assertEquals("commander", FormatId.COMMANDER.scryfallKey)
        assertEquals("pauper", FormatId.PAUPER.scryfallKey)
        assertNull(FormatId.CASUAL.scryfallKey)
    }
}
