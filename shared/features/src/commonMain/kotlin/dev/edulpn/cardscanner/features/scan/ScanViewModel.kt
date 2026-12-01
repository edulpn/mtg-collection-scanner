package dev.edulpn.cardscanner.features.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CardCapture
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.OffListChoice
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.domain.scan.ScanSession
import dev.edulpn.cardscanner.domain.scan.StartScanSession
import dev.edulpn.cardscanner.domain.scan.TrayItem
import dev.edulpn.cardscanner.domain.scan.TrayItemId
import dev.edulpn.cardscanner.domain.scan.TrayStatus
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One card in the tray, as the strip shows it (spec §5.8). */
data class TrayCard(
    val item: TrayItem,
    /** The name printed on the card when it is in another language and that printing is known; else the catalog's. */
    val name: String,
    /** The card's image. For a card nothing is known about yet, the captured photo (spec §7.9). */
    val image: String?,
)

/** The card whose sheet is open. */
data class OpenCard(
    val card: TrayCard,
    /** Every printing of the card, newest first: the printing picker (spec §5.8). Empty until the card is known. */
    val printings: List<Printing>,
    /** The copy in the collection, for "More options". Null until the card is committed. */
    val copy: Copy?,
    /** "Wrong card": the name being searched for and what it found. */
    val query: String = "",
    val results: List<CardSearchResult> = emptyList(),
)

/** What "More options" can change on a scanned card (spec §5.8). */
data class CopyDetails(
    val condition: Condition,
    val language: Language,
    val pricePaid: Money?,
    /** ISO-8601 date, `yyyy-MM-dd`. */
    val acquiredOn: String?,
    val notes: String,
    val flags: Set<CopyFlag>,
)

data class ScanState(
    val target: Container,
    val intent: ScanIntent,
    val camera: CameraStatus,
    /** The part of the viewfinder the card has to fill. */
    val guide: FrameArea,
    val capturing: Boolean = false,
    /** Newest first. */
    val cards: List<TrayCard> = emptyList(),
    /** A card that isn't on the deck's list waits for the answer that covers the whole session (spec §6.5). */
    val asksAboutOffListCards: Boolean = false,
    val open: OpenCard? = null,
    val message: String? = null,
) {
    val needsReview: Int get() = cards.count { !it.item.status.isCommitted }
    val committed: Int get() = cards.count { it.item.status.isCommitted }
}

/**
 * The scan screen (spec §5.8): the viewfinder, the shutter and the tray of one scan session. The session's camera
 * pipeline and photos live in the scan-session scope, which [sessionScope] closes when the screen is left for good.
 */
class ScanViewModel(
    private val targetId: ContainerId,
    private val intent: ScanIntent,
    private val startScanSession: StartScanSession,
    private val capture: CardCapture,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val search: CardSearchRepository,
    private val localizedPrintings: LocalizedPrintingStore,
    private val resolveLocalizedPrintings: ResolveLocalizedPrintings,
    sessionScope: AutoCloseable,
) : ViewModel(sessionScope) {
    private val _state = MutableStateFlow<ViewState<ScanState>>(ViewState.Loading)
    val state: StateFlow<ViewState<ScanState>> = _state.asStateFlow()

    private var session: ScanSession? = null
    private var localized: Map<Pair<PrintingId, Language>, LocalizedPrinting.Details> = emptyMap()
    private var starting: Job? = null
    private var opening: Job? = null
    private var searching: Job? = null
    private var fetchingLocalized: Job? = null
    private var fetchLocalizedAgain = false

    init {
        start()
    }

    fun retry() {
        if (_state.value is ViewState.Error) start()
    }

    /** The shutter button or a volume key (spec §5.3). */
    fun capture() {
        val session = session ?: return
        val current = loaded() ?: return
        if (current.capturing) return
        update { it.copy(capturing = true) }
        viewModelScope.launch {
            try {
                val captured = capture.capture() ?: return@launch
                val item = session.add(captured.reading, captured.photo)
                if (item.status.isCommitted && item.language != item.printing?.language) fetchLocalized()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "The camera couldn't take a picture.")
            } finally {
                // With the tray as it is now, in one step: a screen waiting for the capture to end must see its card.
                val tray = session.state.value
                update { it.withTray(tray.items, tray.asksAboutOffListCards).copy(capturing = false) }
            }
        }
    }

    /** A pinch on the viewfinder. */
    fun zoomBy(factor: Float) = capture.zoomBy(factor.toDouble())

    /** Opens a card's sheet: its printings, "Wrong card" and "More options". */
    fun open(itemId: TrayItemId) {
        // One sheet at a time: a slower load of an earlier card doesn't replace this one.
        opening?.cancel()
        opening = viewModelScope.launch {
            val card = loaded()?.cards?.firstOrNull { it.item.id == itemId } ?: return@launch
            val (printings, copy) = try {
                card.item.printing?.let { catalog.printingsOf(it.oracleId) }.orEmpty() to card.item.copyId?.let { ledger.current().copies[it] }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList<Printing>() to null
            }
            // The card as the tray has it now: it may have changed, or left the tray, while its sheet loaded.
            update { state ->
                val current = state.cards.firstOrNull { it.item.id == itemId } ?: return@update state
                state.copy(open = OpenCard(current, printings, copy))
            }
        }
    }

    fun close() {
        opening?.cancel()
        searching?.cancel()
        update { it.copy(open = null) }
    }

    /** The printing picker, a "Wrong card" candidate or a search result: the card is (now) [printing]. */
    fun choose(itemId: TrayItemId, printing: Printing) = act(closeSheetOf = itemId) { session ->
        val item = session.choose(itemId, printing)
        if (item.status.isCommitted && item.language != item.printing?.language) fetchLocalized()
    }

    /** The finish chip: the next finish this printing comes in (spec §5.8). */
    fun cycleFinish(itemId: TrayItemId) = act { session ->
        val item = session.state.value.items.firstOrNull { it.id == itemId } ?: return@act
        val finishes = Finish.entries.filter { it in item.printing?.finishes.orEmpty() }
        if (finishes.size < 2) return@act
        session.setFinish(itemId, finishes[(finishes.indexOf(item.finish) + 1) % finishes.size])
    }

    /** "Wrong card": searches card names. */
    fun search(query: String) {
        update { state -> state.copy(open = state.open?.copy(query = query)) }
        searching?.cancel()
        searching = viewModelScope.launch {
            val results = try {
                search.search(query, SEARCH_LIMIT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            update { state -> state.copy(open = state.open?.takeIf { it.query == query }?.copy(results = results) ?: state.open) }
        }
    }

    /** "More options" (spec §5.8). */
    fun edit(itemId: TrayItemId, details: CopyDetails) = act(closeSheetOf = itemId) { session ->
        val item = session.edit(itemId) { copy ->
            copy.copy(
                condition = details.condition,
                language = details.language,
                pricePaid = details.pricePaid,
                acquiredOn = details.acquiredOn,
                notes = details.notes,
                flags = details.flags,
            )
        }
        if (item.language != item.printing?.language) fetchLocalized()
    }

    /** Takes a committed card back out of the collection, or drops one that never went in. */
    fun remove(itemId: TrayItemId) = act(closeSheetOf = itemId) { session ->
        val item = session.state.value.items.firstOrNull { it.id == itemId } ?: return@act
        if (item.status.isCommitted) session.undo(itemId) else session.discard(itemId)
    }

    /**
     * Takes a card out of the tray and leaves the collection as it is: the way out when [remove] is refused because
     * the card was changed from another screen.
     */
    fun forget(itemId: TrayItemId) = act(closeSheetOf = itemId) { session -> session.forget(itemId) }

    /** "Undo last N" (spec §5.8). */
    fun undoLast(count: Int) = act { session ->
        val undone = session.undoLast(count)
        say(if (undone == 1) "Took 1 card back out." else "Took $undone cards back out.")
    }

    /** The answer about cards that aren't on the deck's list; it holds for the rest of the session (spec §6.5). */
    fun answerOffList(choice: OffListChoice) = act { session ->
        session.answerOffList(choice)
        // The answer may have committed the cards that were waiting for it.
        if (session.state.value.items.any { it.status.isCommitted && it.language != it.printing?.language }) fetchLocalized()
    }

    fun messageShown() {
        update { it.copy(message = null) }
    }

    private fun start() {
        starting?.cancel()
        _state.value = ViewState.Loading
        starting = viewModelScope.launch {
            try {
                val started = startScanSession(targetId, intent)
                val target = ledger.current().containers[targetId] ?: throw CollectionError.NotFound("That folder or deck")
                localized = try {
                    storedLocalized()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // English names until the next fetch reads them again.
                    emptyMap()
                }
                session = started
                _state.value = ViewState.Loaded(ScanState(target, intent, capture.camera.value, capture.guide))
                launch { started.state.collect { tray -> update { it.withTray(tray.items, tray.asksAboutOffListCards) } } }
                launch { capture.camera.collect { status -> update { it.copy(camera = status) } } }
                launch {
                    try {
                        capture.prepare()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Then the first capture builds what it needs, or says why it can't.
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
            }
        }
    }

    /** Runs [block]; when it worked and [closeSheetOf] is the card whose sheet is open, closes that sheet. */
    private fun act(closeSheetOf: TrayItemId? = null, block: suspend (ScanSession) -> Unit) {
        val session = session ?: return
        viewModelScope.launch {
            try {
                block(session)
                if (closeSheetOf != null && loaded()?.open?.card?.item?.id == closeSheetOf) close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "That didn't work. Try again.")
            }
        }
    }

    /**
     * Fetches the printing as it looks in the card's language right away, instead of at the next sync (spec §5.7).
     * One fetch at a time; a failure (offline, usually) is left to the next sync.
     */
    private fun fetchLocalized() {
        if (fetchingLocalized?.isActive == true) {
            fetchLocalizedAgain = true
            return
        }
        fetchingLocalized = viewModelScope.launch {
            do {
                fetchLocalizedAgain = false
                try {
                    resolveLocalizedPrintings()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The next card-data sync asks again.
                }
                localized = try {
                    storedLocalized()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    localized
                }
                update { it.withTray(session?.state?.value?.items.orEmpty(), it.asksAboutOffListCards) }
            } while (fetchLocalizedAgain)
        }
    }

    private suspend fun storedLocalized(): Map<Pair<PrintingId, Language>, LocalizedPrinting.Details> =
        localizedPrintings.all().mapNotNull { stored -> stored.details?.let { (stored.printingId to stored.language) to it } }.toMap()

    private fun ScanState.withTray(items: List<TrayItem>, asks: Boolean): ScanState {
        val cards = items.map(::trayCard)
        // The open sheet follows its card; a card that left the tray closes it.
        val stillOpen = open?.let { sheet -> cards.firstOrNull { it.item.id == sheet.card.item.id }?.let { sheet.copy(card = it) } }
        return copy(cards = cards, asksAboutOffListCards = asks, open = stillOpen)
    }

    private fun trayCard(item: TrayItem): TrayCard {
        val printing = item.printing
        val inItsLanguage = if (printing != null && item.language != null) localized[printing.id to item.language] else null
        return TrayCard(
            item = item,
            name = inItsLanguage?.name ?: printing?.name ?: UNKNOWN_CARD_NAME,
            image = inItsLanguage?.thumbnailUrl ?: printing?.thumbnailUrl ?: item.photo,
        )
    }

    private fun say(message: String) = update { it.copy(message = message) }

    private fun loaded(): ScanState? = (_state.value as? ViewState.Loaded)?.value

    private inline fun update(change: (ScanState) -> ScanState) {
        loaded()?.let { _state.value = ViewState.Loaded(change(it)) }
    }

    companion object {
        const val UNKNOWN_CARD_NAME = "Unknown card"
        private const val SEARCH_LIMIT = 20
    }
}

/**
 * The photo of the card itself, shown beside the guess until the card is in the collection (spec §5.6): in the stand
 * the card is under the pile by then. Null when the photo already is the card's picture, because there is no guess.
 */
internal fun photoBesideTheGuess(card: TrayCard): String? = card.item.photo?.takeIf { !card.item.status.isCommitted && it != card.image }

/** How the tray names a card's state (spec §5.8, §6.4). */
fun trayStatusLabel(status: TrayStatus): String = when (status) {
    TrayStatus.NEEDS_REVIEW -> "Needs review"
    TrayStatus.NOT_ON_LIST -> "Not on the list"
    TrayStatus.ADDED -> "Added"
    TrayStatus.MOVED -> "Moved"
    TrayStatus.ADDED_AS_NEW -> "Added as new"
    TrayStatus.ALREADY_THERE -> "Already there"
}
