@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.Card_copy
import dev.edulpn.cardscanner.data.collection.db.Deck_slot
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.Zone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import dev.edulpn.cardscanner.data.collection.db.Container as ContainerRow

internal const val KIND_UNSORTED = "UNSORTED"
internal const val KIND_FOLDER = "FOLDER"
internal const val KIND_DECK = "DECK"

internal fun Container.toRow(): ContainerRow = when (this) {
    Container.Unsorted -> ContainerRow(id.value, KIND_UNSORTED, name, null, null, null, createdAt.toString())
    is Container.Folder -> ContainerRow(id.value, KIND_FOLDER, name, parentId?.value, null, null, createdAt.toString())
    is Container.Deck -> ContainerRow(id.value, KIND_DECK, name, parentId?.value, format.name, homeContainerId.value, createdAt.toString())
}

internal fun ContainerRow.toDomain(): Container = when (kind) {
    KIND_UNSORTED -> Container.Unsorted
    KIND_FOLDER -> Container.Folder(ContainerId(id), name, parent_id?.let(::ContainerId), Instant.parse(created_at))
    KIND_DECK -> Container.Deck(
        id = ContainerId(id),
        name = name,
        parentId = parent_id?.let(::ContainerId),
        createdAt = Instant.parse(created_at),
        format = FormatId.valueOf(requireNotNull(format) { "Deck $id has no format" }),
        homeContainerId = ContainerId(requireNotNull(home_id) { "Deck $id has no home" }),
    )
    else -> error("Unknown container kind: $kind")
}

internal fun Copy.toRow(): Card_copy = Card_copy(
    id = id.value,
    printing_id = printingId.value,
    oracle_id = oracleId.value,
    finish = finish.name,
    condition = condition.name,
    language = language.code,
    container_id = containerId.value,
    origin_id = originContainerId?.value,
    price_paid_minor = pricePaid?.minorUnits,
    price_paid_currency = pricePaid?.currency?.name,
    acquired_on = acquiredOn,
    notes = notes,
    flags = flags.sortedBy { it.ordinal }.joinToString(",") { it.name },
    created_at = createdAt.toString(),
)

internal fun Card_copy.toDomain(): Copy = Copy(
    id = CopyId(id),
    printingId = PrintingId(printing_id),
    oracleId = OracleId(oracle_id),
    finish = Finish.valueOf(finish),
    condition = Condition.valueOf(condition),
    language = Language(language),
    containerId = ContainerId(container_id),
    originContainerId = origin_id?.let(::ContainerId),
    pricePaid = price_paid_minor?.let { Money(it, Currency.valueOf(requireNotNull(price_paid_currency))) },
    acquiredOn = acquired_on,
    notes = notes,
    flags = flags.split(',').filter { it.isNotEmpty() }.map(CopyFlag::valueOf).toSet(),
    createdAt = Instant.parse(created_at),
)

internal fun DeckSlot.toRow(): Deck_slot =
    Deck_slot(id.value, deckId.value, zone.name, oracleId.value, preferredPrintingId?.value, copyId?.value)

internal fun Deck_slot.toDomain(): DeckSlot = DeckSlot(
    id = SlotId(id),
    deckId = ContainerId(deck_id),
    zone = Zone.valueOf(zone),
    oracleId = OracleId(oracle_id),
    preferredPrintingId = preferred_printing_id?.let(::PrintingId),
    copyId = copy_id?.let(::CopyId),
)
