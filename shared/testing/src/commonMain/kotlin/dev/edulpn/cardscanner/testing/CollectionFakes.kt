package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import dev.edulpn.cardscanner.domain.collection.summary
import kotlinx.coroutines.CompletableDeferred

/** A [CollectionStore] in memory. It applies batches with the domain's own reducer, like the SQL store's tables do. */
class InMemoryCollectionStore(initial: CollectionState = CollectionState.EMPTY) : CollectionStore {
    var state: CollectionState = initial
        private set
    private val batches = mutableListOf<Batch>()

    /** When set, the next [commit] throws it and stores nothing. */
    var failNextCommit: Exception? = null
    var commits: Int = 0
        private set

    /**
     * When set, [commit] saves the batch and then waits for this before returning, like a write that finished on
     * another thread. Cancelling the caller during the wait leaves the batch saved.
     */
    var afterSave: CompletableDeferred<Unit>? = null

    /** While set, [load] throws it, like a store whose rows can't be read. [replaceWith] clears it. */
    var failLoad: Exception? = null

    override suspend fun load(): CollectionState {
        failLoad?.let { throw it }
        return state
    }

    /** Swaps everything stored for [newState] with an empty log, like a restore does. */
    fun replaceWith(newState: CollectionState) {
        state = newState
        batches.clear()
        failLoad = null
    }

    override suspend fun commitAtomically(batches: List<Batch>) {
        failNextCommit?.let {
            failNextCommit = null
            throw it
        }
        state = batches.fold(state) { current, batch -> current.applyAll(batch.events) }
        for (batch in batches) {
            batch.undoesBatchId?.let { undone ->
                val index = this.batches.indexOfFirst { it.id == undone }
                if (index >= 0) this.batches[index] = this.batches[index].copy(undoneByBatchId = batch.id)
            }
            this.batches += batch
        }
        commits += batches.size
        afterSave?.await()
    }

    override suspend fun history(limit: Int): List<BatchSummary> = batches.asReversed().take(limit).map { it.summary() }

    override suspend fun batch(id: BatchId): Batch? = batches.firstOrNull { it.id == id }
}
