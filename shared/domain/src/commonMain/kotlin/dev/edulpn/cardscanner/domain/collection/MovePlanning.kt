package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotCleared
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled

/**
 * Moves a copy into [target] and keeps deck slots consistent (spec §6.5):
 * - Leaving a deck clears the copy's slot, which stays in the deck list as missing.
 * - Entering a deck fills [slotId] if given, else the best matching missing slot, else a new slot in [zone].
 *
 * [recordOrigin] sets the copy's origin to the container it left. Relocations caused by deleting a folder keep the old
 * origin instead.
 */
internal fun PlanBuilder.moveCopy(
    copyId: CopyId,
    target: ContainerId,
    zone: Zone = Zone.MAIN,
    slotId: SlotId? = null,
    recordOrigin: Boolean = true,
) {
    val copy = state.copies[copyId] ?: throw CollectionError.NotFound("A card")
    if (target !in state.containers) throw CollectionError.NotFound("That folder or deck")
    if (copy.containerId == target) {
        if (slotId != null && state.slotFilledBy(copyId)?.id != slotId) {
            throw CollectionError.InvalidOperation("That card is already in this deck.")
        }
        return
    }
    state.slotFilledBy(copyId)?.let { emit(SlotCleared(it.id, copyId)) }
    emit(
        CopyMoved(
            copyId = copyId,
            from = copy.containerId,
            to = target,
            originBefore = copy.originContainerId,
            originAfter = if (recordOrigin) copy.containerId else copy.originContainerId,
        ),
    )
    if (state.containers[target] is Container.Deck) fillSlot(copyId, target, zone, slotId)
}

/** Makes [copyId], already inside deck [deckId], fill [slotId] or the best matching missing slot, adding one in [zone] if none matches. */
internal fun PlanBuilder.fillSlot(copyId: CopyId, deckId: ContainerId, zone: Zone, slotId: SlotId?) {
    val copy = state.copies.getValue(copyId)
    val slot = if (slotId != null) {
        val chosen = state.slots[slotId] ?: throw CollectionError.NotFound("That deck slot")
        if (chosen.deckId != deckId || !chosen.isMissing || chosen.oracleId != copy.oracleId) {
            throw CollectionError.InvalidOperation("That card can't fill this slot.")
        }
        chosen
    } else {
        bestMissingSlot(deckId, copy)
            ?: DeckSlot(SlotId(newId()), deckId, zone, copy.oracleId, preferredPrintingId = null, copyId = null)
                .also { emit(SlotAdded(it)) }
    }
    emit(SlotFilled(slot.id, copyId))
}

/** The missing slot [copy] should fill: one preferring its printing first, then by zone order, then by slot id. */
private fun PlanBuilder.bestMissingSlot(deckId: ContainerId, copy: Copy): DeckSlot? =
    state.slotsOf(deckId)
        .filter { it.isMissing && it.oracleId == copy.oracleId }
        .minWithOrNull(
            compareBy<DeckSlot>(
                { if (it.preferredPrintingId == copy.printingId) 0 else 1 },
                { it.zone.ordinal },
                { it.id.value },
            ),
        )

/**
 * Where Return sends [copy] (spec §6.2): its origin, or its deck's home when it has none. That's Unsorted if the
 * container no longer exists, and null when the copy is already there or has nowhere to go.
 */
fun CollectionState.returnTarget(copy: Copy): ContainerId? {
    val origin = copy.originContainerId ?: deck(copy.containerId)?.homeContainerId ?: return null
    val target = if (origin in containers) origin else ContainerId.UNSORTED
    return target.takeIf { it != copy.containerId }
}
