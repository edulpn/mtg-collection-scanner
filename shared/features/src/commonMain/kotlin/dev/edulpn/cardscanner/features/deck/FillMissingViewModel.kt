package dev.edulpn.cardscanner.features.deck

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.FillMissingSlots
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** An owned copy that could fill a missing entry, and where it is now. */
data class FillOption(val copy: Copy, val location: Container, val printing: Printing?) {
    /** Taking it leaves that deck's entry missing (spec §6.5). */
    val inAnotherDeck: Boolean get() = location is Container.Deck
}

/** One missing entry, the copies that could fill it (the suggested one first), and the user's choice. */
data class FillRow(val slot: DeckSlot, val name: String, val options: List<FillOption>, val chosen: CopyId?)

data class FillMissingState(val deck: Container.Deck, val rows: List<FillRow>, val message: String? = null) {
    val chosenCount: Int get() = rows.count { it.chosen != null }
}

/** Fill missing (spec §6.5): pick an owned copy for each missing entry, then fill them all in one batch. */
class FillMissingViewModel(
    private val deckId: ContainerId,
    private val ledger: CollectionLedger,
    private val fillMissing: FillMissingSlots,
    private val lookup: CardLookup,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<FillMissingState>>(ViewState.Loading)
    val state: StateFlow<ViewState<FillMissingState>> = _state.asStateFlow()

    init {
        load()
    }

    fun retry() = load()

    /** Chooses [copyId] (or nothing) for [slotId]. A copy chosen for another entry is taken off it. */
    fun choose(slotId: SlotId, copyId: CopyId?) {
        val current = loadedValue() ?: return
        _state.value = ViewState.Loaded(
            current.copy(
                rows = current.rows.map { row ->
                    when {
                        row.slot.id == slotId -> row.copy(chosen = copyId)
                        copyId != null && row.chosen == copyId -> row.copy(chosen = null)
                        else -> row
                    }
                },
            ),
        )
    }

    fun confirm(onDone: () -> Unit) {
        val current = loadedValue() ?: return
        val choices = current.rows.mapNotNull { row -> row.chosen?.let { row.slot.id to it } }.toMap()
        if (choices.isEmpty()) {
            _state.value = ViewState.Loaded(current.copy(message = "Choose at least one card to fill."))
            return
        }
        viewModelScope.launch {
            try {
                fillMissing.fill(deckId, choices)
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadedValue()?.let { _state.value = ViewState.Loaded(it.copy(message = e.message ?: "That didn't work. Try again.")) }
            }
        }
    }

    fun messageShown() {
        loadedValue()?.let { _state.value = ViewState.Loaded(it.copy(message = null)) }
    }

    private fun loadedValue(): FillMissingState? = (_state.value as? ViewState.Loaded)?.value

    private fun load() {
        _state.value = ViewState.Loading
        viewModelScope.launch {
            _state.value = try {
                val collection = ledger.current()
                val deck = collection.deck(deckId) ?: throw CollectionError.NotFound("This deck")
                val suggestions = fillMissing.suggest(deckId)
                if (suggestions.isEmpty()) {
                    ViewState.Empty
                } else {
                    val copies = suggestions.flatMap { listOfNotNull(it.best) + it.inOtherDecks }
                    val info = lookup.lookUp(copies, suggestions.map { it.slot })
                    val rows = suggestions.map { suggestion ->
                        FillRow(
                            slot = suggestion.slot,
                            name = info.printingFor(suggestion.slot, filler = null)?.name ?: UNKNOWN_CARD,
                            options = (listOfNotNull(suggestion.best) + suggestion.inOtherDecks).map { copy ->
                                FillOption(copy, collection.containers[copy.containerId] ?: Container.Unsorted, info.printingOf(copy))
                            },
                            chosen = suggestion.best?.id,
                        )
                    }
                    ViewState.Loaded(FillMissingState(deck, rows))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ViewState.Error(e)
            }
        }
    }
}
