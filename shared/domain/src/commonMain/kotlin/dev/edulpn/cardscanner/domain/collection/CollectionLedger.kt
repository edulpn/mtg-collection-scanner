@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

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

    /** The current state, loading it on first use. */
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
        persist(batch, next)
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
        val inverse = target.events.asReversed().map { it.inverse() }
        val next = try {
            current.applyAll(inverse)
        } catch (_: CollectionError.InvalidOperation) {
            throw CollectionError.UndoConflict("later changes depend on it.")
        }
        val batch = Batch(BatchId(ids.next()), undoLabel(target.label), clock.now(), inverse, undoesBatchId = target.id)
        persist(batch, next)
        batch
    }

    suspend fun history(limit: Int = 200): List<BatchSummary> = store.history(limit)

    /**
     * Writes [batch], publishes [next] and announces the batch. All three run even if the caller is cancelled: a write
     * can finish after the caller's scope is gone (a screen closed), and the published state must never fall behind
     * what was saved.
     */
    private suspend fun persist(batch: Batch, next: CollectionState) {
        withContext(NonCancellable) {
            store.commit(batch)
            _state.value = next
            _committed.tryEmit(batch)
        }
    }

    private suspend fun loaded(): CollectionState =
        _state.value ?: store.load().also { loadedState ->
            loadedState.checkInvariants()
            _state.value = loadedState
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
