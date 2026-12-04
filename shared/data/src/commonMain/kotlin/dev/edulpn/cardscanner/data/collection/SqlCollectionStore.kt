@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * `collection.db` behind the [CollectionStore] port. Each batch updates the current-state tables event by event and is
 * appended to the log in the same transaction, so a failure leaves both untouched (spec §6.6, §11.1).
 */
class SqlCollectionStore(
    private val database: CollectionDatabase,
    private val io: CoroutineDispatcher,
) : CollectionStore {
    private val queries get() = database.collectionQueries

    override suspend fun load(): CollectionState = withContext(io) {
        CollectionState(
            containers = queries.allContainers().executeAsList().map { it.toDomain() }.associateBy { it.id },
            copies = queries.allCopies().executeAsList().map { it.toDomain() }.associateBy { it.id },
            slots = queries.allSlots().executeAsList().map { it.toDomain() }.associateBy { it.id },
        )
    }

    override suspend fun commitAtomically(batches: List<Batch>) {
        withContext(io) {
            database.transaction {
                for (batch in batches) {
                    batch.events.forEach(::write)
                    queries.insertBatch(batch.id.value, batch.label, batch.createdAt.toString(), batch.undoesBatchId?.value)
                    batch.events.forEachIndexed { position, event ->
                        queries.insertEvent(batch.id.value, position.toLong(), encodeEvent(event))
                    }
                    batch.undoesBatchId?.let { queries.markUndone(batch.id.value, it.value) }
                }
            }
        }
    }

    override suspend fun history(limit: Int): List<BatchSummary> = withContext(io) {
        queries.recentBatches(limit.toLong()).executeAsList().map {
            BatchSummary(
                id = BatchId(it.id),
                label = it.label,
                createdAt = Instant.parse(it.created_at),
                eventCount = it.event_count.toInt(),
                undoesBatchId = it.undoes_id?.let(::BatchId),
                undoneByBatchId = it.undone_by_id?.let(::BatchId),
            )
        }
    }

    override suspend fun batch(id: BatchId): Batch? = withContext(io) {
        queries.batchById(id.value).executeAsOneOrNull()?.let { row ->
            Batch(
                id = BatchId(row.id),
                label = row.label,
                createdAt = Instant.parse(row.created_at),
                events = queries.eventsOf(row.id).executeAsList().map(::decodeStored),
                undoesBatchId = row.undoes_id?.let(::BatchId),
                undoneByBatchId = row.undone_by_id?.let(::BatchId),
            )
        }
    }

    /**
     * A log restored from a backup can hold events a newer version of the app wrote (spec §9). They can't be read
     * here, so the batch can't be undone here; the current-state tables don't depend on them.
     */
    private fun decodeStored(payload: String): CollectionEvent = try {
        decodeEvent(payload)
    } catch (_: IllegalArgumentException) { // unknown event type or enum value (SerializationException is one)
        throw CollectionError.InvalidOperation(NEWER_VERSION_CHANGE)
    } catch (_: IllegalStateException) {
        throw CollectionError.InvalidOperation(NEWER_VERSION_CHANGE)
    }

    private fun write(event: CollectionEvent) {
        when (event) {
            is CollectionEvent.CopyAdded -> queries.insertCopy(event.copy.toRow())
            is CollectionEvent.CopyRemoved -> queries.deleteCopy(event.copy.id.value)
            is CollectionEvent.CopyMoved -> queries.moveCopy(event.to.value, event.originAfter?.value, event.copyId.value)
            is CollectionEvent.CopyEdited -> queries.replaceCopy(event.after.toRow())
            is CollectionEvent.SlotAdded -> queries.insertSlot(event.slot.toRow())
            is CollectionEvent.SlotRemoved -> queries.deleteSlot(event.slot.id.value)
            is CollectionEvent.SlotEdited -> queries.replaceSlot(event.after.toRow())
            is CollectionEvent.SlotFilled -> queries.setSlotCopy(event.copyId.value, event.slotId.value)
            is CollectionEvent.SlotCleared -> queries.setSlotCopy(null, event.slotId.value)
            is CollectionEvent.ContainerCreated -> queries.insertContainer(event.container.toRow())
            is CollectionEvent.ContainerEdited -> queries.replaceContainer(event.after.toRow())
            is CollectionEvent.ContainerDeleted -> queries.deleteContainer(event.container.id.value)
        }
    }

    private companion object {
        const val NEWER_VERSION_CHANGE =
            "This change was recorded by a newer version of the app, so this version can't undo it. Update the app to undo it."
    }
}
