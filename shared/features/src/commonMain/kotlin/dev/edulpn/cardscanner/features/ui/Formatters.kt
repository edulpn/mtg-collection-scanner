@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Money
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

fun formatMoney(money: Money): String {
    val symbol = when (money.currency) {
        Currency.USD -> "$"
        Currency.EUR -> "€"
    }
    val cents = (money.minorUnits % 100).toString().padStart(2, '0')
    return "$symbol${money.minorUnits / 100}.$cents"
}

fun cardCount(count: Int): String = if (count == 1) "1 card" else "$count cards"

fun finishName(finish: Finish): String = when (finish) {
    Finish.NONFOIL -> "Nonfoil"
    Finish.FOIL -> "Foil"
    Finish.ETCHED -> "Etched"
}

/** A UTC time to the minute, such as "2026-11-29 14:03 UTC". */
fun formatInstant(instant: Instant): String {
    val text = instant.toString()
    return "${text.substring(0, 10)} ${text.substring(11, 16)} UTC"
}
