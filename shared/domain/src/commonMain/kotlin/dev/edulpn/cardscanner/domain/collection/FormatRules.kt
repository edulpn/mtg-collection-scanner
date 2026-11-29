package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.catalog.ManaColor
import dev.edulpn.cardscanner.domain.catalog.OracleId

/** What a format checks (spec §6.3). Violations are warnings and never block an action. */
data class Format(
    val id: FormatId,
    val zones: List<Zone>,
    /** Allowed card count across [countedZones]; null means no check. */
    val deckSize: IntRange?,
    val countedZones: Set<Zone>,
    /** Copies of one card allowed outside the maybeboard; null means no limit. Basic lands are exempt. */
    val copyLimit: Int?,
    val sideboardLimit: Int?,
    val commanderCount: IntRange?,
    val signatureSpellCount: IntRange?,
    val checksColorIdentity: Boolean,
) {
    companion object {
        private val CONSTRUCTED_ZONES = listOf(Zone.MAIN, Zone.SIDEBOARD, Zone.MAYBEBOARD)
        private val COMMANDER_ZONES = listOf(Zone.COMMANDER, Zone.MAIN, Zone.SIDEBOARD, Zone.MAYBEBOARD)

        fun of(id: FormatId): Format = when (id) {
            FormatId.COMMANDER -> commanderStyle(id, commanders = 1..2)
            FormatId.BRAWL -> commanderStyle(id, commanders = 1..1)
            FormatId.OATHBREAKER -> Format(
                id = id,
                zones = listOf(Zone.COMMANDER, Zone.SIGNATURE_SPELL, Zone.MAIN, Zone.SIDEBOARD, Zone.MAYBEBOARD),
                deckSize = 60..60,
                countedZones = setOf(Zone.COMMANDER, Zone.SIGNATURE_SPELL, Zone.MAIN),
                copyLimit = 1,
                sideboardLimit = null,
                commanderCount = 1..1,
                signatureSpellCount = 1..1,
                checksColorIdentity = true,
            )
            FormatId.STANDARD, FormatId.PIONEER, FormatId.MODERN, FormatId.LEGACY, FormatId.VINTAGE, FormatId.PAUPER -> Format(
                id = id,
                zones = CONSTRUCTED_ZONES,
                deckSize = 60..Int.MAX_VALUE,
                countedZones = setOf(Zone.MAIN),
                copyLimit = 4,
                sideboardLimit = 15,
                commanderCount = null,
                signatureSpellCount = null,
                checksColorIdentity = false,
            )
            FormatId.CASUAL -> Format(
                id = id,
                zones = Zone.entries,
                deckSize = null,
                countedZones = setOf(Zone.MAIN),
                copyLimit = null,
                sideboardLimit = null,
                commanderCount = null,
                signatureSpellCount = null,
                checksColorIdentity = false,
            )
        }

        private fun commanderStyle(id: FormatId, commanders: IntRange) = Format(
            id = id,
            zones = COMMANDER_ZONES,
            deckSize = 100..100,
            countedZones = setOf(Zone.COMMANDER, Zone.MAIN),
            copyLimit = 1,
            sideboardLimit = null,
            commanderCount = commanders,
            signatureSpellCount = null,
            checksColorIdentity = true,
        )
    }
}

/** What the rules need to know about one deck-list entry. [legality] is for the deck's format; null when unknown. */
data class DeckCard(
    val oracleId: OracleId,
    val name: String,
    val typeLine: String,
    val zone: Zone,
    val legality: Legality?,
    val colorIdentity: Set<ManaColor>,
)

sealed interface DeckWarning {
    data class DeckSize(val count: Int, val allowed: IntRange) : DeckWarning
    data class TooManyCopies(val name: String, val count: Int, val limit: Int) : DeckWarning
    data class NotLegal(val name: String, val legality: Legality) : DeckWarning
    data class SideboardTooBig(val count: Int, val limit: Int) : DeckWarning
    data class CommanderCount(val count: Int, val allowed: IntRange) : DeckWarning
    data class SignatureSpellCount(val count: Int, val allowed: IntRange) : DeckWarning
    data class OutsideColorIdentity(val name: String) : DeckWarning
    data class ZoneNotInFormat(val zone: Zone, val count: Int) : DeckWarning
}

object DeckRules {
    /** Every rule [cards] break in [format], in a stable order: zones, size, commander, signature spell, sideboard, copies, legality, colors. */
    fun warnings(format: Format, cards: List<DeckCard>): List<DeckWarning> = buildList {
        val byZone = cards.groupBy { it.zone }
        fun countIn(zone: Zone) = byZone[zone].orEmpty().size

        Zone.entries.filter { it !in format.zones && countIn(it) > 0 }.forEach { add(DeckWarning.ZoneNotInFormat(it, countIn(it))) }
        format.deckSize?.let { allowed ->
            val count = format.countedZones.sumOf { countIn(it) }
            if (count !in allowed) add(DeckWarning.DeckSize(count, allowed))
        }
        format.commanderCount?.let { allowed ->
            if (countIn(Zone.COMMANDER) !in allowed) add(DeckWarning.CommanderCount(countIn(Zone.COMMANDER), allowed))
        }
        format.signatureSpellCount?.let { allowed ->
            if (countIn(Zone.SIGNATURE_SPELL) !in allowed) add(DeckWarning.SignatureSpellCount(countIn(Zone.SIGNATURE_SPELL), allowed))
        }
        format.sideboardLimit?.let { limit ->
            if (countIn(Zone.SIDEBOARD) > limit) add(DeckWarning.SideboardTooBig(countIn(Zone.SIDEBOARD), limit))
        }

        val played = cards.filter { it.zone != Zone.MAYBEBOARD }
        played.groupBy { it.oracleId }.values.forEach { same ->
            val card = same.first()
            val limit = when {
                isBasicLand(card.typeLine) -> null
                card.legality == Legality.RESTRICTED -> 1
                else -> format.copyLimit
            }
            if (limit != null && same.size > limit) add(DeckWarning.TooManyCopies(card.name, same.size, limit))
        }
        if (format.id.scryfallKey != null) {
            played.distinctBy { it.oracleId }.forEach { card ->
                val legality = card.legality
                if (legality == Legality.BANNED || legality == Legality.NOT_LEGAL) add(DeckWarning.NotLegal(card.name, legality))
            }
        }
        if (format.checksColorIdentity) {
            val commanders = byZone[Zone.COMMANDER].orEmpty()
            if (commanders.isNotEmpty()) {
                val identity = commanders.flatMap { it.colorIdentity }.toSet()
                played.filter { it.zone != Zone.COMMANDER }.distinctBy { it.oracleId }.forEach { card ->
                    if (!identity.containsAll(card.colorIdentity)) add(DeckWarning.OutsideColorIdentity(card.name))
                }
            }
        }
    }

    fun isBasicLand(typeLine: String): Boolean = "Basic" in typeLine && "Land" in typeLine
}
