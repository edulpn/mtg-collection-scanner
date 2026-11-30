package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.features.ui.zoneName

/** A deck warning in plain words (spec §6.3). Warnings never block anything. */
fun describe(warning: DeckWarning): String = when (warning) {
    is DeckWarning.DeckSize -> "${warning.count} cards; this format needs ${needs(warning.allowed)}."
    is DeckWarning.TooManyCopies -> "${warning.count} copies of ${warning.name}; the limit is ${warning.limit}."
    is DeckWarning.NotLegal -> "${warning.name} is ${warning.legality.scryfallName.replace('_', ' ')} in this format."
    is DeckWarning.SideboardTooBig -> "The sideboard has ${warning.count} cards; the limit is ${warning.limit}."
    is DeckWarning.CommanderCount -> "${warning.count} commanders; this format allows ${allows(warning.allowed)}."
    is DeckWarning.SignatureSpellCount -> "${warning.count} signature spells; this format allows ${allows(warning.allowed)}."
    is DeckWarning.OutsideColorIdentity -> "${warning.name} is outside the commander's colors."
    is DeckWarning.ZoneNotInFormat -> "${warning.count} cards in ${zoneName(warning.zone)}, which this format doesn't use."
}

private fun needs(range: IntRange): String = when {
    range.first == range.last -> "${range.first}"
    range.last == Int.MAX_VALUE -> "at least ${range.first}"
    else -> "${range.first}–${range.last}"
}

private fun allows(range: IntRange): String = needs(range)
