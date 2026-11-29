package dev.edulpn.cardscanner.domain.catalog

import kotlin.jvm.JvmInline

private val SCRYFALL_UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
private val LANGUAGE_CODE = Regex("^[a-z]{2,3}$")

/** A Scryfall card object id: one printing, in one language. */
@JvmInline
value class PrintingId(val value: String) {
    init { require(SCRYFALL_UUID.matches(value)) { "Not a Scryfall id: $value" } }
}

/** Identifies a card regardless of printing. */
@JvmInline
value class OracleId(val value: String) {
    init { require(SCRYFALL_UUID.matches(value)) { "Not an oracle id: $value" } }
}

/** Identifies one piece of artwork, shared by every printing that reuses it. */
@JvmInline
value class IllustrationId(val value: String) {
    init { require(SCRYFALL_UUID.matches(value)) { "Not an illustration id: $value" } }
}

/** Lower-case alphanumeric set code such as `dmu`, `plst` or `30a`. */
@JvmInline
value class SetCode private constructor(val value: String) {
    companion object {
        fun of(raw: String): SetCode {
            val code = raw.trim().lowercase()
            require(code.isNotEmpty() && code.all { it in 'a'..'z' || it in '0'..'9' }) { "Not a set code: $raw" }
            return SetCode(code)
        }
    }
}

/** Collector numbers are text (`123`, `123a`, `★12`). They sort by numeric prefix, then by text. */
@JvmInline
value class CollectorNumber(val value: String) : Comparable<CollectorNumber> {
    init { require(value.isNotBlank()) { "Collector number is blank" } }

    val numericPrefix: Int? get() = value.takeWhile { it.isDigit() }.toIntOrNull()

    override fun compareTo(other: CollectorNumber): Int =
        compareValuesBy(this, other, { it.numericPrefix ?: Int.MAX_VALUE }, { it.value })
}

/** A Scryfall language code such as `en`, `ja` or `zhs`. */
@JvmInline
value class Language(val code: String) {
    init { require(LANGUAGE_CODE.matches(code)) { "Not a Scryfall language code: $code" } }

    companion object {
        val ENGLISH = Language("en")
    }
}
