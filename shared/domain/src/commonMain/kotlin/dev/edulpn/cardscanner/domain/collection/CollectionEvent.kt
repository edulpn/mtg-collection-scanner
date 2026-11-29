package dev.edulpn.cardscanner.domain.collection

/** Change-log events (spec §6.6). Each carries enough to be inverted, so undo never needs anything else. */
sealed interface CollectionEvent {
    data class CopyAdded(val copy: Copy) : CollectionEvent

    data class CopyRemoved(val copy: Copy) : CollectionEvent

    /** Moves change only container and origin; [originBefore] and [originAfter] make the move invertible. */
    data class CopyMoved(
        val copyId: CopyId,
        val from: ContainerId,
        val to: ContainerId,
        val originBefore: ContainerId?,
        val originAfter: ContainerId?,
    ) : CollectionEvent

    /** Any change except container and origin. */
    data class CopyEdited(val before: Copy, val after: Copy) : CollectionEvent

    /** Slots are always added missing, then filled with [SlotFilled]. */
    data class SlotAdded(val slot: DeckSlot) : CollectionEvent

    /** Only missing slots can be removed. */
    data class SlotRemoved(val slot: DeckSlot) : CollectionEvent

    /** Zone, card or preferred printing; never the deck or the filling copy. */
    data class SlotEdited(val before: DeckSlot, val after: DeckSlot) : CollectionEvent

    data class SlotFilled(val slotId: SlotId, val copyId: CopyId) : CollectionEvent

    data class SlotCleared(val slotId: SlotId, val copyId: CopyId) : CollectionEvent

    data class ContainerCreated(val container: Container) : CollectionEvent

    data class ContainerEdited(val before: Container, val after: Container) : CollectionEvent

    /** Only empty containers can be deleted: no copies, slots, child containers or decks using it as home. */
    data class ContainerDeleted(val container: Container) : CollectionEvent
}

/** The event that exactly reverses this one. Undo applies a batch's inverses in reverse order (spec §6.6). */
fun CollectionEvent.inverse(): CollectionEvent = when (this) {
    is CollectionEvent.CopyAdded -> CollectionEvent.CopyRemoved(copy)
    is CollectionEvent.CopyRemoved -> CollectionEvent.CopyAdded(copy)
    is CollectionEvent.CopyMoved -> CollectionEvent.CopyMoved(copyId, from = to, to = from, originBefore = originAfter, originAfter = originBefore)
    is CollectionEvent.CopyEdited -> CollectionEvent.CopyEdited(before = after, after = before)
    is CollectionEvent.SlotAdded -> CollectionEvent.SlotRemoved(slot)
    is CollectionEvent.SlotRemoved -> CollectionEvent.SlotAdded(slot)
    is CollectionEvent.SlotEdited -> CollectionEvent.SlotEdited(before = after, after = before)
    is CollectionEvent.SlotFilled -> CollectionEvent.SlotCleared(slotId, copyId)
    is CollectionEvent.SlotCleared -> CollectionEvent.SlotFilled(slotId, copyId)
    is CollectionEvent.ContainerCreated -> CollectionEvent.ContainerDeleted(container)
    is CollectionEvent.ContainerEdited -> CollectionEvent.ContainerEdited(before = after, after = before)
    is CollectionEvent.ContainerDeleted -> CollectionEvent.ContainerCreated(container)
}
