package dev.edulpn.cardscanner.domain.catalog

import dev.edulpn.cardscanner.testing.aPrinting
import kotlin.test.Test
import kotlin.test.assertFailsWith

class PrintingTest {
    @Test
    fun aPrintingNeedsAtLeastOneFinish() {
        assertFailsWith<IllegalArgumentException> { aPrinting(finishes = emptySet()) }
    }

    @Test
    fun releaseDateMustBeIsoDate() {
        assertFailsWith<IllegalArgumentException> { aPrinting(releasedAt = "30/09/2011") }
    }

    @Test
    fun nameMustNotBeBlank() {
        assertFailsWith<IllegalArgumentException> { aPrinting(name = " ") }
    }
}
