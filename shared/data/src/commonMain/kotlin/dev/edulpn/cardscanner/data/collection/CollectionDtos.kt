package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.Card_copy
import dev.edulpn.cardscanner.data.collection.db.Deck_slot
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.SlotId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import dev.edulpn.cardscanner.data.collection.db.Container as ContainerRow

/** The change log's JSON format. Field names are stable: logs written by one version are read by every later one. */
internal val collectionJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
}

@Serializable
internal data class CopyDto(
    val id: String,
    val printingId: String,
    val oracleId: String,
    val finish: String,
    val condition: String,
    val language: String,
    val containerId: String,
    val originId: String? = null,
    val pricePaidMinor: Long? = null,
    val pricePaidCurrency: String? = null,
    val acquiredOn: String? = null,
    val notes: String = "",
    val flags: String = "",
    val createdAt: String,
)

@Serializable
internal data class ContainerDto(
    val id: String,
    val kind: String,
    val name: String,
    val parentId: String? = null,
    val format: String? = null,
    val homeId: String? = null,
    val createdAt: String,
)

@Serializable
internal data class SlotDto(
    val id: String,
    val deckId: String,
    val zone: String,
    val oracleId: String,
    val preferredPrintingId: String? = null,
    val copyId: String? = null,
)

@Serializable
internal sealed interface EventDto {
    @Serializable @SerialName("copy_added")
    data class CopyAdded(val copy: CopyDto) : EventDto

    @Serializable @SerialName("copy_removed")
    data class CopyRemoved(val copy: CopyDto) : EventDto

    @Serializable @SerialName("copy_moved")
    data class CopyMoved(val copyId: String, val from: String, val to: String, val originBefore: String? = null, val originAfter: String? = null) : EventDto

    @Serializable @SerialName("copy_edited")
    data class CopyEdited(val before: CopyDto, val after: CopyDto) : EventDto

    @Serializable @SerialName("slot_added")
    data class SlotAdded(val slot: SlotDto) : EventDto

    @Serializable @SerialName("slot_removed")
    data class SlotRemoved(val slot: SlotDto) : EventDto

    @Serializable @SerialName("slot_edited")
    data class SlotEdited(val before: SlotDto, val after: SlotDto) : EventDto

    @Serializable @SerialName("slot_filled")
    data class SlotFilled(val slotId: String, val copyId: String) : EventDto

    @Serializable @SerialName("slot_cleared")
    data class SlotCleared(val slotId: String, val copyId: String) : EventDto

    @Serializable @SerialName("container_created")
    data class ContainerCreated(val container: ContainerDto) : EventDto

    @Serializable @SerialName("container_edited")
    data class ContainerEdited(val before: ContainerDto, val after: ContainerDto) : EventDto

    @Serializable @SerialName("container_deleted")
    data class ContainerDeleted(val container: ContainerDto) : EventDto
}

internal fun encodeEvent(event: CollectionEvent): String = collectionJson.encodeToString(EventDto.serializer(), event.toDto())

internal fun decodeEvent(json: String): CollectionEvent = collectionJson.decodeFromString(EventDto.serializer(), json).toDomain()

private fun Copy.toDto(): CopyDto = toRow().let {
    CopyDto(it.id, it.printing_id, it.oracle_id, it.finish, it.condition, it.language, it.container_id, it.origin_id,
        it.price_paid_minor, it.price_paid_currency, it.acquired_on, it.notes, it.flags, it.created_at)
}

private fun CopyDto.toDomain(): Copy = Card_copy(id, printingId, oracleId, finish, condition, language, containerId, originId,
    pricePaidMinor, pricePaidCurrency, acquiredOn, notes, flags, createdAt).toDomain()

private fun Container.toDto(): ContainerDto = toRow().let {
    ContainerDto(it.id, it.kind, it.name, it.parent_id, it.format, it.home_id, it.created_at)
}

private fun ContainerDto.toDomain(): Container = ContainerRow(id, kind, name, parentId, format, homeId, createdAt).toDomain()

private fun DeckSlot.toDto(): SlotDto = toRow().let { SlotDto(it.id, it.deck_id, it.zone, it.oracle_id, it.preferred_printing_id, it.copy_id) }

private fun SlotDto.toDomain(): DeckSlot = Deck_slot(id, deckId, zone, oracleId, preferredPrintingId, copyId).toDomain()

private fun CollectionEvent.toDto(): EventDto = when (this) {
    is CollectionEvent.CopyAdded -> EventDto.CopyAdded(copy.toDto())
    is CollectionEvent.CopyRemoved -> EventDto.CopyRemoved(copy.toDto())
    is CollectionEvent.CopyMoved -> EventDto.CopyMoved(copyId.value, from.value, to.value, originBefore?.value, originAfter?.value)
    is CollectionEvent.CopyEdited -> EventDto.CopyEdited(before.toDto(), after.toDto())
    is CollectionEvent.SlotAdded -> EventDto.SlotAdded(slot.toDto())
    is CollectionEvent.SlotRemoved -> EventDto.SlotRemoved(slot.toDto())
    is CollectionEvent.SlotEdited -> EventDto.SlotEdited(before.toDto(), after.toDto())
    is CollectionEvent.SlotFilled -> EventDto.SlotFilled(slotId.value, copyId.value)
    is CollectionEvent.SlotCleared -> EventDto.SlotCleared(slotId.value, copyId.value)
    is CollectionEvent.ContainerCreated -> EventDto.ContainerCreated(container.toDto())
    is CollectionEvent.ContainerEdited -> EventDto.ContainerEdited(before.toDto(), after.toDto())
    is CollectionEvent.ContainerDeleted -> EventDto.ContainerDeleted(container.toDto())
}

private fun EventDto.toDomain(): CollectionEvent = when (this) {
    is EventDto.CopyAdded -> CollectionEvent.CopyAdded(copy.toDomain())
    is EventDto.CopyRemoved -> CollectionEvent.CopyRemoved(copy.toDomain())
    is EventDto.CopyMoved -> CollectionEvent.CopyMoved(CopyId(copyId), ContainerId(from), ContainerId(to), originBefore?.let(::ContainerId), originAfter?.let(::ContainerId))
    is EventDto.CopyEdited -> CollectionEvent.CopyEdited(before.toDomain(), after.toDomain())
    is EventDto.SlotAdded -> CollectionEvent.SlotAdded(slot.toDomain())
    is EventDto.SlotRemoved -> CollectionEvent.SlotRemoved(slot.toDomain())
    is EventDto.SlotEdited -> CollectionEvent.SlotEdited(before.toDomain(), after.toDomain())
    is EventDto.SlotFilled -> CollectionEvent.SlotFilled(SlotId(slotId), CopyId(copyId))
    is EventDto.SlotCleared -> CollectionEvent.SlotCleared(SlotId(slotId), CopyId(copyId))
    is EventDto.ContainerCreated -> CollectionEvent.ContainerCreated(container.toDomain())
    is EventDto.ContainerEdited -> CollectionEvent.ContainerEdited(before.toDomain(), after.toDomain())
    is EventDto.ContainerDeleted -> CollectionEvent.ContainerDeleted(container.toDomain())
}
