package dev.edulpn.cardscanner.features.deck

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CheckDeck
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionViews
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.domain.collection.DeckZone
import dev.edulpn.cardscanner.domain.collection.DismantleDeck
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.SlotRow
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.MoveTarget
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.moveTargets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeckScreenState(
    val deck: Container.Deck,
    val zones: List<DeckZone>,
    val warnings: List<DeckWarning>,
    val selected: Set<SlotId>,
    val moveTargets: List<MoveTarget>,
    /** Unsorted and every folder: the choices for the deck's home and for Dismantle's destination. */
    val folders: List<MoveTarget>,
    val message: String? = null,
) {
    val entryCount: Int get() = zones.sumOf { it.rows.size }
    val missingCount: Int get() = zones.sumOf { it.missing }
    val selectedRows: List<SlotRow> get() = zones.flatMap { it.rows }.filter { it.slot.id in selected }
}

/** A deck's list, filled and missing, its format warnings, and the deck operations (spec §6.3, §6.5). */
class DeckViewModel(
    private val deckId: ContainerId,
    private val ledger: CollectionLedger,
    private val lookup: CardLookup,
    private val checkDeck: CheckDeck,
    private val containers: ManageContainers,
    private val slots: ManageSlots,
    private val moveCopies: MoveCopies,
    private val returnToOrigin: ReturnToOrigin,
    private val dismantleDeck: DismantleDeck,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<DeckScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<DeckScreenState>> = _state.asStateFlow()

    private val selection = MutableStateFlow<Set<SlotId>>(emptySet())
    private val message = MutableStateFlow<String?>(null)
    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    fun toggle(slotId: SlotId) {
        selection.update { if (slotId in it) it - slotId else it + slotId }
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    fun moveSelected(target: ContainerId, zone: Zone) = onSelectedCopies { moveCopies(it, target, zone) }

    fun returnSelected() = onSelectedCopies { copies ->
        if (returnToOrigin(copies) == null) message.value = "These cards have nowhere to return to."
    }

    fun removeSelectedFromList() {
        val entries = (_state.value as? ViewState.Loaded)?.value?.selected.orEmpty().toList()
        if (entries.isEmpty()) return
        act {
            slots.remove(entries)
            selection.value = emptySet()
        }
    }

    fun dismantle(destination: ContainerId?) = act {
        if (dismantleDeck(deckId, destination) == null) message.value = "There are no cards in this deck to send back."
    }

    fun updateSettings(format: FormatId, home: ContainerId) = act { containers.updateDeck(deckId, format, home) }

    fun rename(name: String) = act { containers.rename(deckId, name) }

    fun delete(onDeleted: () -> Unit) = act {
        containers.delete(deckId)
        onDeleted()
    }

    fun messageShown() {
        message.value = null
    }

    private fun onSelectedCopies(block: suspend (List<CopyId>) -> Unit) {
        val rows = (_state.value as? ViewState.Loaded)?.value?.selectedRows.orEmpty()
        if (rows.isEmpty()) return
        val copies = rows.mapNotNull { it.copy?.id }
        if (copies.isEmpty()) {
            message.value = "Missing entries have no card to move or return."
            return
        }
        act {
            block(copies)
            selection.value = emptySet()
        }
    }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = e.message ?: "That didn't work. Try again."
            }
        }
    }

    private fun watch() {
        watching?.cancel()
        _state.value = ViewState.Loading
        watching = viewModelScope.launch {
            try {
                ledger.current()
                combine(ledger.state.filterNotNull(), selection, message) { collection, selected, note -> Triple(collection, selected, note) }
                    .collectLatest { (collection, selected, note) -> _state.value = build(collection, selected, note) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
            }
        }
    }

    private suspend fun build(collection: CollectionState, selected: Set<SlotId>, note: String?): ViewState<DeckScreenState> {
        val deck = collection.deck(deckId) ?: return ViewState.Error(CollectionError.NotFound("This deck"))
        val entries = collection.slotsOf(deckId)
        val fillers = entries.mapNotNull { entry -> entry.copyId?.let { collection.copies[it] } }
        val info = lookup.lookUp(fillers, entries)
        val warnings = try {
            checkDeck(deckId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val targets = moveTargets(collection)
        return ViewState.Loaded(
            DeckScreenState(
                deck = deck,
                zones = CollectionViews.deckZones(collection, deckId, info),
                warnings = warnings,
                selected = selected.filterTo(mutableSetOf()) { id -> entries.any { it.id == id } },
                moveTargets = targets.filter { it.container.id != deckId },
                folders = targets.filter { it.container !is Container.Deck },
                message = note,
            ),
        )
    }
}
