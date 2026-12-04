package dev.edulpn.cardscanner.domain.collection

/** Durable storage for the collection: `collection.db` in the app (spec §7.1). */
interface CollectionStore {
    /** The stored state; a store that was never written returns [CollectionState.EMPTY]. */
    suspend fun load(): CollectionState

    /**
     * Applies [batch]'s events to the stored state and appends the batch to the log, atomically (spec §11.1).
     * When the batch undoes another, that one is marked as undone by it.
     */
    suspend fun commit(batch: Batch) = commitAtomically(listOf(batch))

    /** Applies all batches and their history updates in order, in one transaction. */
    suspend fun commitAtomically(batches: List<Batch>)

    /** The most recent batches, newest first. */
    suspend fun history(limit: Int): List<BatchSummary>

    suspend fun batch(id: BatchId): Batch?
}
