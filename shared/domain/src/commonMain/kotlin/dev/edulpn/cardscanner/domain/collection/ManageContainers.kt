@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerDeleted
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Folders and decks: create, rename, move, configure and delete (spec §6.2). Each action is one undoable batch. */
class ManageContainers(
    private val ledger: CollectionLedger,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    suspend fun createFolder(name: String, parentId: ContainerId? = null): ContainerId {
        val folder = Container.Folder(ContainerId(ids.next()), cleanName(name), parentId, clock.now())
        ledger.commit("Create ${folder.name}") { listOf(ContainerCreated(folder)) }
        return folder.id
    }

    suspend fun createDeck(
        name: String,
        format: FormatId,
        parentId: ContainerId? = null,
        homeContainerId: ContainerId = ContainerId.UNSORTED,
    ): ContainerId {
        val deck = Container.Deck(ContainerId(ids.next()), cleanName(name), parentId, clock.now(), format, homeContainerId)
        ledger.commit("Create ${deck.name}") { listOf(ContainerCreated(deck)) }
        return deck.id
    }

    suspend fun rename(id: ContainerId, name: String): Batch? {
        val clean = cleanName(name)
        return edit(id, "Rename to $clean") { container ->
            when (container) {
                is Container.Folder -> container.copy(name = clean)
                is Container.Deck -> container.copy(name = clean)
                Container.Unsorted -> throw CollectionError.InvalidOperation("Unsorted can't be renamed.")
            }
        }
    }

    /** Puts a folder or deck inside [parentId], or at the top level when null. */
    suspend fun moveInto(id: ContainerId, parentId: ContainerId?): Batch? =
        edit(id, "Move folder") { it.withParent(parentId) }

    suspend fun updateDeck(id: ContainerId, format: FormatId, homeContainerId: ContainerId): Batch? =
        edit(id, "Change deck settings") { container ->
            (container as? Container.Deck)?.copy(format = format, homeContainerId = homeContainerId)
                ?: throw CollectionError.InvalidOperation("Only decks have a format and a home.")
        }

    suspend fun delete(id: ContainerId): Batch? {
        if (id == ContainerId.UNSORTED) throw CollectionError.InvalidOperation("Unsorted can't be deleted.")
        val name = ledger.current().containers[id]?.name ?: throw CollectionError.NotFound("That folder or deck")
        return ledger.commit("Delete $name") { current ->
            val container = current.containers[id] ?: throw CollectionError.NotFound("That folder or deck")
            val upward = container.parentId ?: ContainerId.UNSORTED
            plan(current, ids) {
                when (container) {
                    Container.Unsorted -> throw CollectionError.InvalidOperation("Unsorted can't be deleted.")
                    is Container.Folder -> {
                        current.copiesIn(id).forEach { moveCopy(it.id, upward, recordOrigin = false) }
                        current.childrenOf(id).forEach { child ->
                            val latest = state.containers.getValue(child.id)
                            emit(ContainerEdited(latest, latest.withParent(container.parentId)))
                        }
                    }
                    is Container.Deck -> {
                        current.copiesIn(id).forEach { copy ->
                            // recordOrigin = false: the deck is gone, so it mustn't become anyone's origin.
                            moveCopy(copy.id, state.returnTarget(copy)?.takeIf { it != id } ?: ContainerId.UNSORTED, recordOrigin = false)
                        }
                        state.slotsOf(id).forEach { emit(SlotRemoved(it)) }
                    }
                }
                state.containers.values.filterIsInstance<Container.Deck>().filter { it.homeContainerId == id }.forEach { deck ->
                    emit(ContainerEdited(deck, deck.copy(homeContainerId = upward)))
                }
                emit(ContainerDeleted(state.containers.getValue(id)))
            }
        }
    }

    private suspend fun edit(id: ContainerId, label: String, change: (Container) -> Container): Batch? =
        ledger.commit(label) { current ->
            val before = current.containers[id] ?: throw CollectionError.NotFound("That folder or deck")
            if (before is Container.Unsorted) throw CollectionError.InvalidOperation("Unsorted can't be changed.")
            val after = change(before)
            if (after == before) emptyList() else listOf(ContainerEdited(before, after))
        }

    private fun cleanName(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) throw CollectionError.InvalidOperation("A name is required.")
        return clean
    }
}

private fun Container.withParent(parentId: ContainerId?): Container = when (this) {
    is Container.Folder -> copy(parentId = parentId)
    is Container.Deck -> copy(parentId = parentId)
    Container.Unsorted -> throw CollectionError.InvalidOperation("Unsorted can't be moved.")
}
