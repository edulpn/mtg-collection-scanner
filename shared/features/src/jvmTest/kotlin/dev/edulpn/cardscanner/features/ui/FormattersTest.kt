package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import kotlin.test.Test
import kotlin.test.assertEquals

class FormattersTest {
    @Test
    fun formatsMinorUnits() {
        assertEquals("$1.49", formatMoney(Money(149, Currency.USD)))
        assertEquals("€0.05", formatMoney(Money(5, Currency.EUR)))
        assertEquals("$120.00", formatMoney(Money(12_000, Currency.USD)))
    }
}
