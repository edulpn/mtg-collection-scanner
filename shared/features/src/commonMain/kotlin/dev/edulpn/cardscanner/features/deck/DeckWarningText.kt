package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.zoneName

/** A deck warning in plain words (spec §6.3). Warnings never block anything. */
fun describe(warning: DeckWarning): String = when (warning) {
    is DeckWarning.DeckSize -> "${cardCount(warning.count)}; this format needs ${needs(warning.allowed)}."
    is DeckWarning.TooManyCopies -> "${warning.count} copies of ${warning.name}; the limit is ${warning.limit}."
    is DeckWarning.NotLegal -> "${warning.name} is ${warning.legality.scryfallName.replace('_', ' ')} in this format."
    is DeckWarning.SideboardTooBig -> "The sideboard has ${cardCount(warning.count)}; the limit is ${warning.limit}."
    is DeckWarning.CommanderCount -> "${counted(warning.count, "commander")}; this format allows ${allows(warning.allowed)}."
    is DeckWarning.SignatureSpellCount -> "${counted(warning.count, "signature spell")}; this format allows ${allows(warning.allowed)}."
    is DeckWarning.OutsideColorIdentity -> "${warning.name} is outside the commander's colors."
    is DeckWarning.ZoneNotInFormat -> "${cardCount(warning.count)} in ${zoneName(warning.zone)}, which this format doesn't use."
}

private fun needs(range: IntRange): String = when {
    range.first == range.last -> "${range.first}"
    range.last == Int.MAX_VALUE -> "at least ${range.first}"
    else -> "${range.first}–${range.last}"
}

private fun allows(range: IntRange): String = needs(range)

private fun counted(count: Int, noun: String): String = if (count == 1) "1 $noun" else "$count ${noun}s"
