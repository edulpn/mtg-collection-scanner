@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * The single writer of the collection (spec §6.6). It keeps the current state in memory and turns each user action
 * into one [Batch]: plan the events, check them against the domain rules, persist them, and only then publish the new
 * state. A failed check or write leaves both the stored and the published state unchanged.
 */
class CollectionLedger(
    private val store: CollectionStore,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<CollectionState?>(null)

    /** Null until the collection has been loaded; then always the latest committed state. */
    val state: StateFlow<CollectionState?> = _state.asStateFlow()

    private val _committed = MutableSharedFlow<Batch>(extraBufferCapacity = 64)

    /**
     * Every batch committed from now on, undos included, each once it is saved and published. The Undo snackbar and
     * History listen here (spec §6.6). Nothing is replayed to collectors that start later.
     */
    val committed: SharedFlow<Batch> = _committed.asSharedFlow()

    /**
     * The current state, loading it on first use. Throws [CollectionError.Unreadable] when the stored collection
     * can't be loaded or breaks the model's rules; nothing is published then, and the next call tries again.
     */
    suspend fun current(): CollectionState = mutex.withLock { loaded() }

    /**
     * Runs [plan] against the current state and commits the events it returns as one batch named [label].
     * Returns null, and writes nothing, when [plan] returns no events. Errors thrown by [plan] propagate unchanged.
     */
    suspend fun commit(label: String, plan: (CollectionState) -> List<CollectionEvent>): Batch? = mutex.withLock {
        val current = loaded()
        val events = plan(current)
        if (events.isEmpty()) return@withLock null
        val next = current.applyAll(events)
        val batch = Batch(BatchId(ids.next()), label, clock.now(), events)
        persist(listOf(batch), next)
        batch
    }

    /**
     * Undoes [batchId] by committing its inverse events as a new batch (spec §6.6). Throws
     * [CollectionError.UndoConflict] when it was already undone or later changes depend on it.
     */
    suspend fun undo(batchId: BatchId): Batch = mutex.withLock {
        val current = loaded()
        val target = store.batch(batchId) ?: throw CollectionError.NotFound("That change")
        if (target.undoneByBatchId != null) throw CollectionError.UndoConflict("it was already undone.")
        val batch = undoBatch(target)
        persist(listOf(batch), applyUndo(current, batch))
        batch
    }

    /**
     * Plans a scan against the state after undoing the previous scan and its edits, newest first. Returning null
     * leaves the original standing, for example while waiting for an off-list answer. Otherwise the inverses and
     * any replacement are saved together.
     */
    internal suspend fun commitAfterUndoing(
        label: String,
        copyId: CopyId?,
        previous: List<BatchId>,
        plan: (CollectionState) -> List<CollectionEvent>?,
    ): Batch? = mutex.withLock {
        var current = loaded()
        val inverses = mutableListOf<Batch>()
        if (copyId in current.copies) {
            for (id in previous.asReversed()) {
                val standing = standingBatch(id) ?: continue
                val target = store.batch(standing) ?: throw CollectionError.NotFound("That change")
                val undo = undoBatch(target)
                current = applyUndo(current, undo)
                inverses += undo
            }
        }
        val events = plan(current) ?: return@withLock null
        val replacement = events.takeIf { it.isNotEmpty() }?.let { Batch(BatchId(ids.next()), label, clock.now(), it) }
        val batches = inverses + listOfNotNull(replacement)
        if (batches.isNotEmpty()) persist(batches, current.applyAll(events))
        replacement
    }

    private fun undoBatch(target: Batch): Batch = Batch(
        BatchId(ids.next()), undoLabel(target.label), clock.now(),
        target.events.asReversed().map { it.inverse() }, undoesBatchId = target.id,
    )

    private fun applyUndo(current: CollectionState, batch: Batch): CollectionState = try {
        current.applyAll(batch.events)
    } catch (_: CollectionError.InvalidOperation) {
        throw CollectionError.UndoConflict("later changes depend on it.")
    }

    suspend fun history(limit: Int = 200): List<BatchSummary> = store.history(limit)

    /**
     * The batch to undo to take [batchId]'s change back out, or null when the change is already out. An undo can be
     * undone too (History redoes it), so this follows the chain: [batchId], the batch that undid it, the batch that
     * undid that, and so on. With an even number of undos (none, two, ...) the change stands and the last batch of the
     * chain is returned: [batchId] itself when it was never undone. With an odd number it is undone and the result
     * is null.
     */
    suspend fun standingBatch(batchId: BatchId): BatchId? {
        var last = batchId
        var undos = 0
        while (true) {
            last = store.batch(last)?.undoneByBatchId ?: break
            undos++
        }
        return if (undos % 2 == 0) last else null
    }

    /**
     * Runs [replace], which swaps the stored collection for another one (a restore, spec §9), then reads the store
     * again and publishes what it holds now. No commit or undo runs in between, and it doesn't need the current
     * collection to be readable.
     *
     * The store is read again even when [replace] throws, because a replacement can fail after its data is already
     * in place. So the published state always matches the store: unchanged if nothing was replaced, the new
     * collection if it was. [replace]'s failure is then thrown. If the store can't be read afterwards, nothing is
     * published, and the next access tries again.
     */
    suspend fun reloadAfter(replace: suspend () -> Unit): CollectionState = mutex.withLock {
        withContext(NonCancellable) {
            var failure: Throwable? = null
            try {
                replace()
            } catch (e: Throwable) {
                failure = e
            }
            val stored = try {
                read()
            } catch (e: CollectionError.Unreadable) {
                if (failure == null) failure = e
                null
            }
            _state.value = stored
            failure?.let { throw it }
            checkNotNull(stored)
        }
    }

    /**
     * Writes [batches], publishes [next] and announces the batches. All three run even if the caller is cancelled: a write
     * can finish after the caller's scope is gone (a screen closed), and the published state must never fall behind
     * what was saved.
     */
    private suspend fun persist(batches: List<Batch>, next: CollectionState) {
        withContext(NonCancellable) {
            store.commitAtomically(batches)
            _state.value = next
            batches.forEach { _committed.tryEmit(it) }
        }
    }

    private suspend fun loaded(): CollectionState = _state.value ?: read().also { _state.value = it }

    /** Loads the store and checks the §6.2 invariants, so one bad row is reported, not half-loaded. */
    private suspend fun read(): CollectionState = try {
        store.load().also { it.checkInvariants() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw CollectionError.Unreadable(e.message ?: "its data is damaged.")
    }
}

private const val UNDO_PREFIX = "Undo: "
private const val REDO_PREFIX = "Redo: "

/** "Undo: Move 3 cards"; undoing that gives "Redo: Move 3 cards" rather than "Undo: Undo: Move 3 cards". */
internal fun undoLabel(label: String): String = when {
    label.startsWith(UNDO_PREFIX) -> REDO_PREFIX + label.removePrefix(UNDO_PREFIX)
    label.startsWith(REDO_PREFIX) -> UNDO_PREFIX + label.removePrefix(REDO_PREFIX)
    else -> UNDO_PREFIX + label
}
