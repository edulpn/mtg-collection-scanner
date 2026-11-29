package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerDeleted
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyRemoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotCleared
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved

/**
 * The whole collection as plain data, and the only place events change it (spec §6.2, §6.6).
 *
 * [apply] checks one event's preconditions against the current state, so a stale event (one whose "before" no longer
 * matches) is rejected; that is what makes undo refuse when later changes depend on a batch. [applyAll] also checks
 * the invariants, but only after the whole batch, because a batch passes through intermediate states (a copy moved
 * into a deck before it fills a slot).
 */
data class CollectionState(
    val containers: Map<ContainerId, Container>,
    val copies: Map<CopyId, Copy>,
    val slots: Map<SlotId, DeckSlot>,
) {
    fun apply(event: CollectionEvent): CollectionState = when (event) {
        is CopyAdded -> {
            ensure(event.copy.id !in copies) { "Card ${event.copy.id.value} already exists." }
            ensure(event.copy.containerId in containers) { "Container ${event.copy.containerId.value} doesn't exist." }
            copy(copies = copies + (event.copy.id to event.copy))
        }
        is CopyRemoved -> {
            ensure(copies[event.copy.id] == event.copy) { "Card ${event.copy.id.value} changed since." }
            ensure(slotFilledBy(event.copy.id) == null) { "Card ${event.copy.id.value} still fills a deck slot." }
            copy(copies = copies - event.copy.id)
        }
        is CopyMoved -> {
            val current = copies[event.copyId]
            ensure(current != null) { "Card ${event.copyId.value} doesn't exist." }
            current!!
            ensure(current.containerId == event.from && current.originContainerId == event.originBefore) {
                "Card ${event.copyId.value} moved since."
            }
            ensure(event.to in containers) { "Container ${event.to.value} doesn't exist." }
            copy(copies = copies + (event.copyId to current.copy(containerId = event.to, originContainerId = event.originAfter)))
        }
        is CopyEdited -> {
            ensure(copies[event.before.id] == event.before) { "Card ${event.before.id.value} changed since." }
            ensure(
                event.after.id == event.before.id &&
                    event.after.containerId == event.before.containerId &&
                    event.after.originContainerId == event.before.originContainerId,
            ) { "An edit can't move a card." }
            copy(copies = copies + (event.after.id to event.after))
        }
        is SlotAdded -> {
            ensure(event.slot.id !in slots) { "Slot ${event.slot.id.value} already exists." }
            ensure(containers[event.slot.deckId] is Container.Deck) { "Slots belong to decks." }
            ensure(event.slot.isMissing) { "Slots are added empty, then filled." }
            copy(slots = slots + (event.slot.id to event.slot))
        }
        is SlotRemoved -> {
            ensure(slots[event.slot.id] == event.slot) { "Slot ${event.slot.id.value} changed since." }
            ensure(event.slot.isMissing) { "Only missing slots can be removed." }
            copy(slots = slots - event.slot.id)
        }
        is SlotEdited -> {
            ensure(slots[event.before.id] == event.before) { "Slot ${event.before.id.value} changed since." }
            ensure(
                event.after.id == event.before.id &&
                    event.after.deckId == event.before.deckId &&
                    event.after.copyId == event.before.copyId,
            ) { "A slot edit can't change its deck or card copy." }
            // The filler's card is checked against the slot's once the whole batch is applied (checkInvariants): a
            // Scryfall merge into another card changes the copy and its slot together, in either order on undo.
            copy(slots = slots + (event.after.id to event.after))
        }
        is SlotFilled -> {
            val slot = slots[event.slotId]
            ensure(slot != null && slot.isMissing) { "Slot ${event.slotId.value} isn't missing." }
            val filler = copies[event.copyId]
            ensure(filler != null) { "Card ${event.copyId.value} doesn't exist." }
            ensure(slotFilledBy(event.copyId) == null) { "Card ${event.copyId.value} already fills a slot." }
            ensure(filler!!.oracleId == slot!!.oracleId) { "That card can't fill this slot." }
            copy(slots = slots + (slot.id to slot.copy(copyId = event.copyId)))
        }
        is SlotCleared -> {
            val slot = slots[event.slotId]
            ensure(slot != null && slot.copyId == event.copyId) { "Slot ${event.slotId.value} changed since." }
            copy(slots = slots + (slot!!.id to slot.copy(copyId = null)))
        }
        is ContainerCreated -> {
            val container = event.container
            ensure(container !is Container.Unsorted && container.id !in containers) { "Container ${container.id.value} already exists." }
            ensureValidPlacement(container)
            copy(containers = containers + (container.id to container))
        }
        is ContainerEdited -> {
            ensure(containers[event.before.id] == event.before) { "Container ${event.before.id.value} changed since." }
            ensure(event.before !is Container.Unsorted) { "Unsorted can't be changed." }
            ensure(event.after.id == event.before.id && event.after::class == event.before::class) {
                "A folder can't become a deck, or the other way round."
            }
            ensureValidPlacement(event.after)
            copy(containers = containers + (event.after.id to event.after))
        }
        is ContainerDeleted -> {
            val container = event.container
            ensure(container !is Container.Unsorted) { "Unsorted can't be deleted." }
            ensure(containers[container.id] == container) { "Container ${container.id.value} changed since." }
            ensure(copies.values.none { it.containerId == container.id }) { "${container.name} still holds cards." }
            ensure(slots.values.none { it.deckId == container.id }) { "${container.name} still has deck slots." }
            ensure(containers.values.none { it.parentId == container.id }) { "${container.name} still holds folders or decks." }
            ensure(containers.values.none { it is Container.Deck && it.homeContainerId == container.id }) {
                "${container.name} is still a deck's home."
            }
            copy(containers = containers - container.id)
        }
    }

    /** Applies a whole batch, then checks the invariants on the result. */
    fun applyAll(events: List<CollectionEvent>): CollectionState =
        events.fold(this) { state, event -> state.apply(event) }.also { it.checkInvariants() }

    /** The §6.2 invariants. Throws [CollectionError.InvalidOperation] naming the first one broken. */
    fun checkInvariants() {
        ensure(containers[ContainerId.UNSORTED] == Container.Unsorted) { "Unsorted is missing." }
        copies.values.forEach { copy ->
            ensure(copy.containerId in containers) { "Card ${copy.id.value} is in a container that doesn't exist." }
        }
        val fillers = slots.values.mapNotNull { it.copyId }
        ensure(fillers.size == fillers.toSet().size) { "A card fills two deck slots." }
        slots.values.forEach { slot ->
            ensure(containers[slot.deckId] is Container.Deck) { "Slot ${slot.id.value} isn't in a deck." }
            slot.copyId?.let { filler ->
                val copy = copies[filler]
                ensure(copy != null && copy.containerId == slot.deckId && copy.oracleId == slot.oracleId) {
                    "Slot ${slot.id.value} is filled by a card that isn't in its deck."
                }
            }
        }
        val filled = fillers.toSet()
        copies.values.forEach { copy ->
            if (containers[copy.containerId] is Container.Deck) {
                ensure(copy.id in filled) { "Card ${copy.id.value} is in a deck without filling a slot." }
            }
        }
        containers.values.forEach { ensureValidPlacement(it) }
    }

    fun copiesIn(containerId: ContainerId): List<Copy> =
        copies.values.filter { it.containerId == containerId }.sortedBy { it.id.value }

    fun slotsOf(deckId: ContainerId): List<DeckSlot> =
        slots.values.filter { it.deckId == deckId }.sortedBy { it.id.value }

    fun slotFilledBy(copyId: CopyId): DeckSlot? = slots.values.firstOrNull { it.copyId == copyId }

    /** Folders and decks directly inside [parentId] (top level when null), by name. Unsorted is never listed. */
    fun childrenOf(parentId: ContainerId?): List<Container> =
        containers.values.filter { it !is Container.Unsorted && it.parentId == parentId }.sortedBy { it.name.lowercase() }

    fun deck(id: ContainerId): Container.Deck? = containers[id] as? Container.Deck

    /** How many copies of each card [containerId] holds: derived, never stored (spec §6.2). */
    fun quantitiesIn(containerId: ContainerId): Map<OracleId, Int> =
        copiesIn(containerId).groupingBy { it.oracleId }.eachCount()

    private fun ensureValidPlacement(container: Container) {
        container.parentId?.let { parent ->
            ensure(containers[parent] is Container.Folder) { "${container.name} can only sit inside a folder." }
            var ancestor: ContainerId? = parent
            var steps = 0
            while (ancestor != null && steps <= containers.size) {
                ensure(ancestor != container.id) { "A folder can't sit inside itself." }
                ancestor = containers[ancestor]?.parentId
                steps++
            }
        }
        if (container is Container.Deck) {
            val home = containers[container.homeContainerId]
            ensure(home is Container.Folder || home is Container.Unsorted) { "A deck's home must be a folder or Unsorted." }
        }
    }

    companion object {
        /** A new collection: Unsorted and nothing else. */
        val EMPTY = CollectionState(mapOf(ContainerId.UNSORTED to Container.Unsorted), emptyMap(), emptyMap())
    }
}

private inline fun ensure(condition: Boolean, reason: () -> String) {
    if (!condition) throw CollectionError.InvalidOperation(reason())
}
