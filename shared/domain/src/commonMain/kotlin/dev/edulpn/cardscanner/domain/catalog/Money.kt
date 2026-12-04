package dev.edulpn.cardscanner.domain.catalog

enum class Currency { USD, EUR }

/** An amount in minor units (cents). */
data class Money(val minorUnits: Long, val currency: Currency) {
    init { require(minorUnits >= 0) { "Negative amount: $minorUnits" } }

    companion object {
        private val DECIMAL = Regex("^(\\d+)(?:\\.(\\d{1,2}))?$")

        /** Parses Scryfall's decimal price strings such as "0.25" or "12". */
        fun parseOrNull(decimal: String?, currency: Currency): Money? {
            val match = decimal?.trim()?.let(DECIMAL::matchEntire) ?: return null
            val whole = match.groupValues[1]
            val fraction = match.groupValues[2].padEnd(2, '0')
            val minorUnits = (whole + fraction).toLongOrNull() ?: return null
            return Money(minorUnits, currency)
        }
    }
}
