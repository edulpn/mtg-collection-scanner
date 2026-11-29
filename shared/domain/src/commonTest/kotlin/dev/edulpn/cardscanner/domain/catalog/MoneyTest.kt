package dev.edulpn.cardscanner.domain.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MoneyTest {
    @Test
    fun parsesScryfallDecimalStrings() {
        assertEquals(Money(25, Currency.USD), Money.parseOrNull("0.25", Currency.USD))
        assertEquals(Money(1200, Currency.EUR), Money.parseOrNull("12", Currency.EUR))
        assertEquals(Money(1250, Currency.EUR), Money.parseOrNull("12.5", Currency.EUR))
    }

    @Test
    fun missingOrMalformedPricesAreNull() {
        assertNull(Money.parseOrNull(null, Currency.USD))
        assertNull(Money.parseOrNull("", Currency.USD))
        assertNull(Money.parseOrNull("1.234", Currency.USD))
        assertNull(Money.parseOrNull("-1.00", Currency.USD))
    }

    @Test
    fun negativeAmountsAreRejected() {
        assertFailsWith<IllegalArgumentException> { Money(-1, Currency.USD) }
    }
}
