package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money

fun formatMoney(money: Money): String {
    val symbol = when (money.currency) {
        Currency.USD -> "$"
        Currency.EUR -> "€"
    }
    val cents = (money.minorUnits % 100).toString().padStart(2, '0')
    return "$symbol${money.minorUnits / 100}.$cents"
}
