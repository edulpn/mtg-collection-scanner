package dev.edulpn.cardscanner.features.scan

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanSheetsTest {
    @Test
    fun aPriceIsDollarsAndCents() {
        assertEquals(Money(1250, Currency.USD), parsePrice("12.5"))
        assertEquals(Money(1250, Currency.USD), parsePrice("12.50"))
        assertEquals(Money(1200, Currency.USD), parsePrice(" 12 "))
        assertEquals(Money(5, Currency.USD), parsePrice("0.05"))
    }

    @Test
    fun blankTextIsNoPriceAndNotAnError() {
        assertNull(parsePrice(""))
        assertNull(parsePrice("  "))
        assertTrue(isPriceText(""))
        assertTrue(isPriceText("12.50"))
    }

    @Test
    fun textThatIsNotAPriceIsAnError() {
        listOf("abc", "-1", "1.234", "1,50", "$5", "12.").forEach { text ->
            assertNull(parsePrice(text), text)
            assertFalse(isPriceText(text), text)
        }
    }

    @Test
    fun aDateIsYearMonthDay() {
        assertTrue(isDateText(""))
        assertTrue(isDateText("2026-11-30"))
        assertFalse(isDateText("30/11/2026"))
        assertFalse(isDateText("2026-1-3"))
    }

    @Test
    fun undoLastOffersTheFewerCardsAndAllOfThem() {
        assertEquals(emptyList(), undoChoices(0))
        assertEquals(listOf(1), undoChoices(1))
        assertEquals(listOf(1, 2), undoChoices(2))
        assertEquals(listOf(1, 2, 3, 4), undoChoices(4))
        assertEquals(listOf(1, 2, 3, 5, 9), undoChoices(9))
    }
}
