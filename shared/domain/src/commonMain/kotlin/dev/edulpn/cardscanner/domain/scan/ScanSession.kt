package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.IdGenerator
import dev.edulpn.cardscanner.domain.collection.requireFinish
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal typealias ScanCopyEdit = (Copy, Printing) -> Copy

/** Starts scan sessions (spec §6.4): every session has a target container and an intent. */
class StartScanSession(
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val commitScan: CommitScan,
    private val editCopy: EditCopy,
    private val ids: IdGenerator,
) {
    /**
     * Throws [CollectionError] when [target] doesn't exist or "Already logged" is asked for something other than a
     * deck.
     *
     * A deck that has missing entries when the session starts is being built against a list, so the first scanned
     * card that isn't on it raises the question of spec §6.5. A deck without missing entries has no list to be off:
     * every card joins its main zone.
     */
    suspend operator fun invoke(target: ContainerId, intent: ScanIntent): ScanSession {
        val state = ledger.current()
        val container = state.containers[target] ?: throw CollectionError.NotFound("That folder or deck")
        if (intent == ScanIntent.ALREADY_LOGGED && container !is Container.Deck) {
            throw CollectionError.InvalidOperation("\"Already logged\" scans go into a deck.")
        }
        val hasList = container is Container.Deck && state.slotsOf(target).any { it.isMissing }
        return ScanSession(target, intent, if (hasList) null else OffListChoice.ADD_TO_MAIN, ledger, catalog, commitScan, editCopy, ids)
    }
}

/**
 * One scan session's tray (spec §5.8): the cards scanned so far, newest first, and everything the tray can do to
 * them. A card is committed to the target as soon as it is resolved, with no confirmation step; every commit is a
 * batch in the change log, so any card can be undone.
 *
 * It lives as long as the session. Cards that need review stay in it until the user resolves or discards them.
 * Safe to call from several coroutines: actions run one at a time.
 */
class ScanSession internal constructor(
    val target: ContainerId,
    val intent: ScanIntent,
    initialOffListChoice: OffListChoice?,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val commitScan: CommitScan,
    private val editCopy: EditCopy,
    private val ids: IdGenerator,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ScanSessionState(offListChoice = initialOffListChoice))
    val state: StateFlow<ScanSessionState> = _state.asStateFlow()
    // The original scans still standing while their replacements wait for an off-list answer or a retry.
    private val pendingCorrections = mutableMapOf<TrayItemId, TrayItem>()
    // Edits follow the physical card even when a replacement copy already has the same value.
    private val copyEdits = mutableMapOf<TrayItemId, MutableList<ScanCopyEdit>>()
    private val forgottenCopies = mutableSetOf<CopyId>()

    /**
     * Takes one recognized card. A sure reading is committed at once; anything else waits in the tray as needs
     * review. Never throws for a failed commit: the item then needs review and carries the reason, so scanning
     * goes on (spec §11.1).
     */
    suspend fun add(reading: ScanReading, photo: String? = null): TrayItem = mutex.withLock {
        val guess = reading.best?.printing
        val scanned = TrayItem(
            id = TrayItemId(ids.next()),
            status = TrayStatus.NEEDS_REVIEW,
            reading = reading,
            photo = photo,
            printing = guess,
            finish = guess?.defaultFinish(),
            language = reading.language ?: guess?.language,
        )
        // Not cancellable: once the commit is saved, the tray must record it, or the copy would be in the collection
        // with no item to show it, and scanning the card again would count it twice.
        withContext(NonCancellable) {
            val item = if (reading.autoAccept && guess != null) commitOrKeepForReview(scanned, guess) else scanned
            _state.value = _state.value.copy(items = listOf(item) + _state.value.items)
            item
        }
    }

    /**
     * The user picked [printing] for an item: from the candidates, the printing picker or a name search.
     * - An item that isn't committed yet is committed as that printing.
     * - A committed new copy that is the same card just changes printing, keeping its other details.
     * - Anything else (another card, or a copy "Already logged" found) is undone and committed again, keeping
     *   the physical-copy details edited in the tray.
     */
    suspend fun choose(itemId: TrayItemId, printing: Printing): TrayItem = mutex.withLock {
        val item = item(itemId)
        val previous = pendingCorrections[itemId] ?: item.takeIf { it.status.isCommitted }
        // A scan undone, or its card removed, from another screen: the tray lets go of it and commits afresh.
        val copy = previous?.copyId?.let { ledger.current().copies[it] }
        // Not cancellable, as in add: a commit that was saved is always recorded in the tray.
        withContext(NonCancellable) {
            val updated = when {
                previous == null -> commit(item, printing)
                copy != null && previous.printing?.id == printing.id -> previous
                copy != null && previous.createdBySession && previous.printing?.oracleId == printing.oracleId -> {
                    val finish = item.finish?.takeIf { it in printing.finishes } ?: printing.defaultFinish()
                    val batch = editCopy(copy.id, printing) { it.copy(printingId = printing.id, finish = finish) }
                    previous.copy(printing = printing, finish = finish, batchIds = previous.batchIds + listOfNotNull(batch?.id))
                }
                else -> {
                    val pending = if (previous.createdBySession || previous != item) {
                        item
                    } else {
                        // The owned copy brought its own finish and language. Use the scan's reading instead.
                        item.copy(finish = null, language = item.reading.language)
                    }
                    commit(pending, printing, previous)
                }
            }
            if (updated.status.isCommitted) pendingCorrections.remove(itemId)
            replace(updated)
        }
    }

    /** The finish chip: [finish] must be one the item's printing has (spec §5.8). */
    suspend fun setFinish(itemId: TrayItemId, finish: Finish): TrayItem = mutex.withLock {
        val item = item(itemId)
        val printing = item.printing ?: throw CollectionError.InvalidOperation("Pick the card first.")
        printing.requireFinish(finish)
        val copyId = item.copyId
        withContext(NonCancellable) {
            val batch = copyId?.let { editCopy(it, printing) { copy -> copy.copy(finish = finish) } }
            copyEdits.getOrPut(itemId) { mutableListOf() }.add { copy, destination ->
                if (copy.printingId == destination.id && finish in destination.finishes) copy.copy(finish = finish) else copy
            }
            replace(item.copy(finish = finish, batchIds = item.batchIds + listOfNotNull(batch?.id)))
        }
    }

    /** "More options" on a committed item: condition, language, price paid, date acquired, notes and flags. */
    suspend fun edit(itemId: TrayItemId, change: (Copy) -> Copy): TrayItem = mutex.withLock {
        val item = item(itemId)
        val copyId = item.copyId ?: throw CollectionError.InvalidOperation("Pick the card first.")
        val printing = item.printing ?: throw CollectionError.InvalidOperation("Pick the card first.")
        withContext(NonCancellable) {
            lateinit var original: Copy
            lateinit var edited: Copy
            val batch = editCopy(copyId, printing) { copy ->
                original = copy
                edited = change(copy)
                edited
            }
            if (batch != null) copyEdits.getOrPut(itemId) { mutableListOf() }.add(copyEdit(original, edited))
            replace(item.copy(finish = edited.finish, language = edited.language, batchIds = item.batchIds + listOfNotNull(batch?.id)))
        }
    }

    private fun copyEdit(before: Copy, after: Copy): ScanCopyEdit = { copy, printing ->
        val editedFinish = after.finish.takeIf { it != before.finish && copy.printingId == printing.id && it in printing.finishes }
        copy.copy(
            finish = editedFinish ?: copy.finish,
            condition = if (after.condition != before.condition) after.condition else copy.condition,
            language = if (after.language != before.language) after.language else copy.language,
            pricePaid = if (after.pricePaid != before.pricePaid) after.pricePaid else copy.pricePaid,
            acquiredOn = if (after.acquiredOn != before.acquiredOn) after.acquiredOn else copy.acquiredOn,
            notes = if (after.notes != before.notes) after.notes else copy.notes,
            flags = copy.flags - (before.flags - after.flags) + (after.flags - before.flags),
        )
    }

    /**
     * The answer to "this card isn't on the deck's list": it applies to every such card for the rest of the
     * session, starting with the ones that were waiting for it, oldest first.
     */
    suspend fun answerOffList(choice: OffListChoice) = mutex.withLock {
        if (_state.value.offListChoice != null) return@withLock
        _state.value = _state.value.copy(offListChoice = choice)
        // Not cancellable, as in add: a commit that was saved is always recorded in the tray.
        withContext(NonCancellable) {
            _state.value.items.filter { it.status == TrayStatus.NOT_ON_LIST }.asReversed().forEach { waiting ->
                replace(commitOrKeepForReview(waiting, waiting.printing!!))
            }
        }
    }

    /** Takes a committed card back out of the collection, and the item out of the tray. */
    suspend fun undo(itemId: TrayItemId) = mutex.withLock { undoAndRemove(item(itemId)) }

    /** "Undo last N" (spec §5.8): the [count] most recently committed cards, newest first. Returns how many were undone. */
    suspend fun undoLast(count: Int): Int = mutex.withLock {
        require(count >= 1) { "count must be at least 1" }
        val newest = _state.value.items.filter { it.status.isCommitted }.take(count)
        newest.forEach { undoAndRemove(it) }
        newest.size
    }

    /**
     * Takes an item out of the tray and leaves the collection as it is. This is the way out for an item the tray can
     * no longer undo, because its card was changed from another screen since.
     */
    suspend fun forget(itemId: TrayItemId) = mutex.withLock {
        val item = item(itemId)
        item.copyId?.let { forgottenCopies += it }
        remove(item)
    }

    /** Drops an item that was never committed: a misfire, or a card the user decides not to add. */
    suspend fun discard(itemId: TrayItemId) = mutex.withLock {
        val item = item(itemId)
        if (item.status.isCommitted) throw CollectionError.InvalidOperation("That card is already in the collection. Undo it instead.")
        remove(item)
    }

    private suspend fun undoAndRemove(item: TrayItem) {
        if (!item.status.isCommitted) throw CollectionError.InvalidOperation("That card isn't in the collection yet.")
        undoBatches(item)
        remove(item)
    }

    /**
     * Undoes the item's batches, newest first. The tray keeps up with each one, so if a later change elsewhere
     * blocks one of them ([CollectionError.UndoConflict]), the item still lists exactly the batches that stand.
     * A batch the user already undid elsewhere (History, the Undo snackbar) is simply dropped from the item, and so
     * are all of them when the copy itself has been removed since: there is nothing left to take back. A batch undone
     * and then redone elsewhere is taken back by undoing the redo, the batch that stands.
     */
    private suspend fun undoBatches(item: TrayItem): TrayItem {
        var current = item
        val copyIsGone = item.copyId != null && item.copyId !in ledger.current().copies
        for (batchId in item.batchIds.asReversed()) {
            val standing = if (copyIsGone) null else ledger.standingBatch(batchId)
            if (standing != null) ledger.undo(standing)
            current = replace(current.copy(batchIds = current.batchIds - batchId))
        }
        return replace(current.copy(status = TrayStatus.NEEDS_REVIEW, copyId = null, containerId = null))
    }

    private suspend fun commitOrKeepForReview(item: TrayItem, printing: Printing): TrayItem = try {
        commit(item, printing)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val error = e.message ?: "The card couldn't be saved."
        pendingCorrections.remove(item.id)?.copy(error = error)
            ?: item.copy(status = TrayStatus.NEEDS_REVIEW, printing = printing, error = error)
    }

    private suspend fun commit(item: TrayItem, printing: Printing, previous: TrayItem? = pendingCorrections[item.id]): TrayItem {
        val finish = item.finish?.takeIf { it in printing.finishes } ?: printing.defaultFinish()
        // A language read off the card or set by the user is kept; one that only came from the earlier guess is not.
        val language = item.language?.takeIf { it != item.printing?.language } ?: printing.language
        val pending = item.copy(printing = printing, finish = finish, language = language, error = null)
        val request = CommitScan.Request(printing, finish, language)
        // Copies the tray's other items stand for can't also be this card ("Already logged").
        val claimed = (_state.value.items + pendingCorrections.values)
            .filter { it.id != item.id }.mapNotNull { it.copyId }.toSet() + forgottenCopies
        val edits = copyEdits[item.id].orEmpty()
        val updated = when (val outcome = commitScan.commit(target, intent, request, _state.value.offListChoice, claimed, previous, edits)) {
            CommitScan.Outcome.NotOnList -> {
                if (previous != null) pendingCorrections[item.id] = previous
                pending.copy(status = TrayStatus.NOT_ON_LIST, copyId = null, containerId = null, batchIds = emptyList())
            }
            is CommitScan.Outcome.AlreadyThere -> pending.showing(outcome.copyId, outcome.containerId, TrayStatus.ALREADY_THERE)
            is CommitScan.Outcome.Committed -> {
                val status = when (outcome.kind) {
                    CommitScan.Kind.CREATED -> TrayStatus.ADDED
                    CommitScan.Kind.MOVED -> TrayStatus.MOVED
                    CommitScan.Kind.ADDED_AS_NEW -> TrayStatus.ADDED_AS_NEW
                    CommitScan.Kind.ALREADY_THERE -> TrayStatus.ALREADY_THERE
                }
                pending.showing(outcome.copyId, outcome.containerId, status).copy(batchIds = listOf(outcome.batch.id))
            }
        }
        if (updated.status.isCommitted) pendingCorrections.remove(item.id)
        return updated
    }

    /**
     * The item as committed. A copy that "Already logged" found may be another printing than the one scanned: the tray
     * shows the copy. The commit is already saved by now, so nothing here may fail the item: what can't be read falls
     * back to what the item already has.
     */
    private suspend fun TrayItem.showing(copyId: CopyId, containerId: ContainerId, status: TrayStatus): TrayItem {
        val copy = try {
            ledger.current().copies[copyId]
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (copy == null) return copy(status = status, copyId = copyId, containerId = containerId)
        val shown = if (copy.printingId == printing?.id) {
            printing
        } else {
            try {
                catalog.printing(copy.printingId) ?: printing
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                printing
            }
        }
        return copy(status = status, copyId = copyId, containerId = containerId, printing = shown, finish = copy.finish, language = copy.language)
    }

    private val TrayItem.createdBySession: Boolean
        get() = status == TrayStatus.ADDED || status == TrayStatus.ADDED_AS_NEW

    private fun item(id: TrayItemId): TrayItem =
        _state.value.items.firstOrNull { it.id == id } ?: throw CollectionError.NotFound("That scanned card")

    private fun replace(item: TrayItem): TrayItem {
        _state.value = _state.value.copy(items = _state.value.items.map { if (it.id == item.id) item else it })
        return item
    }

    private fun remove(item: TrayItem) {
        pendingCorrections.remove(item.id)?.copyId?.let { forgottenCopies += it }
        copyEdits.remove(item.id)
        _state.value = _state.value.copy(items = _state.value.items.filterNot { it.id == item.id })
    }
}
