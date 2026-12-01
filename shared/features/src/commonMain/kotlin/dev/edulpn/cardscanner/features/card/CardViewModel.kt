package dev.edulpn.cardscanner.features.card

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.MoveTarget
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.moveTargets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * One owned copy and where it is. [printing] is null when the catalog no longer lists it. [printedName] is the name
 * on the card when the copy is in another language than its catalog printing and Scryfall's printing in that
 * language is known (spec §5.7).
 */
data class CopyRow(val copy: Copy, val printing: Printing?, val location: Container, val printedName: String? = null)

data class CardScreenState(
    val oracleId: OracleId,
    val name: String,
    /** Newest first. Empty when the catalog no longer lists the card. */
    val printings: List<Printing>,
    val copies: List<CopyRow>,
    /** Where Add puts new copies unless the user picks another place: the container the screen was opened from. */
    val addTarget: Container,
    /** Set when the screen was opened from a deck, so the card can go on that deck's list without a copy. */
    val deck: Container.Deck?,
    /** Every place copies can go: Add's choices, and the move sheet's (minus the copy's own container). */
    val targets: List<MoveTarget>,
    val message: String? = null,
)

/** A card's printings and the user's copies of it, with Add (spec §12 M1: card detail with "add copy"). */
class CardViewModel(
    private val oracleId: OracleId,
    private val contextContainerId: ContainerId?,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val addCopies: AddCopies,
    private val editCopy: EditCopy,
    private val moveCopies: MoveCopies,
    private val removeCopies: RemoveCopies,
    private val slots: ManageSlots,
    private val localizedPrintings: LocalizedPrintingStore,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<CardScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<CardScreenState>> = _state.asStateFlow()

    private val message = MutableStateFlow<String?>(null)
    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    fun add(printing: Printing, finish: Finish, condition: Condition, count: Int, target: ContainerId) = act {
        addCopies(target, listOf(AddCopies.Request(printing, finish, count = count, condition = condition)))
    }

    fun addToDeckList(printing: Printing) = act {
        val deckId = contextContainerId ?: return@act
        slots.addMissing(deckId, oracleId, preferredPrintingId = printing.id)
    }

    fun edit(copyId: CopyId, printing: Printing, finish: Finish, condition: Condition) = act {
        editCopy(copyId, printing) { it.copy(printingId = printing.id, finish = finish, condition = condition) }
    }

    fun move(copyId: CopyId, target: ContainerId, zone: Zone) = act { moveCopies(listOf(copyId), target, zone) }

    fun remove(copyId: CopyId) = act { removeCopies(listOf(copyId)) }

    fun messageShown() {
        message.value = null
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
            val printings = try {
                ledger.current()
                catalog.printingsOf(oracleId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
                return@launch
            }
            combine(ledger.state.filterNotNull(), message) { collection, note -> collection to note }
                .collect { (collection, note) -> _state.value = build(collection, printings, printedNames(), note) }
        }
    }

    /** The names printed on cards in other languages, by printing and language. Without them the catalog's names show. */
    private suspend fun printedNames(): Map<Pair<PrintingId, Language>, String> = try {
        localizedPrintings.all().mapNotNull { stored -> stored.details?.let { (stored.printingId to stored.language) to it.name } }.toMap()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyMap()
    }

    private fun build(
        collection: CollectionState,
        printings: List<Printing>,
        printedNames: Map<Pair<PrintingId, Language>, String>,
        note: String?,
    ): ViewState<CardScreenState> {
        val copies = collection.copies.values.filter { it.oracleId == oracleId }.sortedBy { it.id.value }
        if (printings.isEmpty() && copies.isEmpty()) return ViewState.Empty
        val byId = printings.associateBy { it.id }
        val context = contextContainerId?.let { collection.containers[it] }
        return ViewState.Loaded(
            CardScreenState(
                oracleId = oracleId,
                name = printings.firstOrNull()?.name ?: UNKNOWN_CARD,
                printings = printings,
                copies = copies.map { copy ->
                    CopyRow(copy, byId[copy.printingId], collection.containers.getValue(copy.containerId), printedNames[copy.printingId to copy.language])
                },
                addTarget = context ?: Container.Unsorted,
                deck = context as? Container.Deck,
                targets = moveTargets(collection),
                message = note,
            ),
        )
    }
}
