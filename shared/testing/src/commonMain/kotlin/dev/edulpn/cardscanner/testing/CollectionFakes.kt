package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import dev.edulpn.cardscanner.domain.collection.summary

/** A [CollectionStore] in memory. It applies batches with the domain's own reducer, like the SQL store's tables do. */
class InMemoryCollectionStore(initial: CollectionState = CollectionState.EMPTY) : CollectionStore {
    var state: CollectionState = initial
        private set
    private val batches = mutableListOf<Batch>()

    /** When set, the next [commit] throws it and stores nothing. */
    var failNextCommit: Exception? = null
    var commits: Int = 0
        private set

    override suspend fun load(): CollectionState = state

    override suspend fun commit(batch: Batch) {
        failNextCommit?.let {
            failNextCommit = null
            throw it
        }
        state = state.applyAll(batch.events)
        batch.undoesBatchId?.let { undone ->
            val index = batches.indexOfFirst { it.id == undone }
            if (index >= 0) batches[index] = batches[index].copy(undoneByBatchId = batch.id)
        }
        batches += batch
        commits++
    }

    override suspend fun history(limit: Int): List<BatchSummary> = batches.asReversed().take(limit).map { it.summary() }

    override suspend fun batch(id: BatchId): Batch? = batches.firstOrNull { it.id == id }
}
