package dev.edulpn.cardscanner.features.collection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.CardGroup
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionViews
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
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

/** A folder or deck inside the container on screen, with how many copies sit directly in it. */
data class ChildRow(val container: Container, val copyCount: Int)

data class ContainerScreenState(
    val container: Container,
    /** The folders and decks directly inside; for Unsorted, the top-level ones. */
    val children: List<ChildRow>,
    val groups: List<CardGroup>,
    /** Cards selected for Move, Return or Remove. Selecting a card selects every copy of it here. */
    val selected: Set<OracleId>,
    val moveTargets: List<MoveTarget>,
    /** On the collection home only: how many copies have a printing the catalog lacks. */
    val needsAttention: Int,
    val message: String? = null,
) {
    val isHome: Boolean get() = container is Container.Unsorted
    val selectedCopies: List<CopyId>
        get() = groups.filter { it.oracleId in selected }.flatMap { group -> group.copies.map { it.id } }
}

/** Unsorted (the collection home) or a folder: what's inside, and moving cards out of it (spec §6.2, §6.5). */
class ContainerViewModel(
    private val containerId: ContainerId,
    private val ledger: CollectionLedger,
    private val lookup: CardLookup,
    private val needsAttention: CopiesNeedingAttention,
    private val containers: ManageContainers,
    private val moveCopies: MoveCopies,
    private val returnToOrigin: ReturnToOrigin,
    private val removeCopies: RemoveCopies,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<ContainerScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<ContainerScreenState>> = _state.asStateFlow()

    private val selection = MutableStateFlow<Set<OracleId>>(emptySet())
    private val message = MutableStateFlow<String?>(null)
    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    fun toggle(oracleId: OracleId) {
        selection.update { if (oracleId in it) it - oracleId else it + oracleId }
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    fun moveSelected(target: ContainerId, zone: Zone) = onSelection { moveCopies(it, target, zone) }

    fun returnSelected() = onSelection { copies ->
        if (returnToOrigin(copies) == null) message.value = "These cards have nowhere to return to."
    }

    fun removeSelected() = onSelection { removeCopies(it) }

    fun createFolder(name: String) = act { containers.createFolder(name, parentId = parentForNew()) }

    fun createDeck(name: String, format: FormatId) = act { containers.createDeck(name, format, parentId = parentForNew()) }

    fun rename(name: String) = act { containers.rename(containerId, name) }

    fun delete(onDeleted: () -> Unit) = act {
        containers.delete(containerId)
        onDeleted()
    }

    fun messageShown() {
        message.value = null
    }

    private fun parentForNew(): ContainerId? = containerId.takeUnless { it == ContainerId.UNSORTED }

    private fun onSelection(block: suspend (List<CopyId>) -> Unit) {
        val copies = (_state.value as? ViewState.Loaded)?.value?.selectedCopies.orEmpty()
        if (copies.isEmpty()) return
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

    private suspend fun build(collection: CollectionState, selected: Set<OracleId>, note: String?): ViewState<ContainerScreenState> {
        val container = collection.containers[containerId] ?: return ViewState.Error(CollectionError.NotFound("This folder"))
        val copies = collection.copiesIn(containerId)
        val groups = CollectionViews.groupByCard(copies, lookup.lookUp(copies))
        val childParent = containerId.takeUnless { container is Container.Unsorted }
        return ViewState.Loaded(
            ContainerScreenState(
                container = container,
                children = collection.childrenOf(childParent).map { ChildRow(it, collection.copiesIn(it.id).size) },
                groups = groups,
                selected = selected.filterTo(mutableSetOf()) { id -> groups.any { it.oracleId == id } },
                moveTargets = moveTargets(collection, excluding = setOf(containerId)),
                needsAttention = if (container is Container.Unsorted) needsAttention().size else 0,
                message = note,
            ),
        )
    }
}
