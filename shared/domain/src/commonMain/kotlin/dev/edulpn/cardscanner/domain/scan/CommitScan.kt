@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.IdGenerator
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.domain.collection.fillSlot
import dev.edulpn.cardscanner.domain.collection.moveCopy
import dev.edulpn.cardscanner.domain.collection.plan
import dev.edulpn.cardscanner.domain.collection.requireFinish
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** What a scan session does with each card (spec §6.4). */
enum class ScanIntent {
    /** Each scan is a card the app doesn't know yet: a new copy is created. */
    NEW_CARDS,

    /** The cards are already in the collection and are being built into a deck: an existing copy is moved. */
    ALREADY_LOGGED,
}

/** What happens to a card scanned into a deck whose list doesn't have it (spec §6.5). */
enum class OffListChoice {
    /** It joins the deck's main zone. */
    ADD_TO_MAIN,

    /** It goes to the deck's home container instead of the deck. */
    SEND_HOME,
}

/**
 * Puts one scanned card into the collection as one undoable batch (spec §6.4).
 *
 * - **New cards:** a new copy is created in the target. In a deck it fills a matching missing slot.
 * - **Already logged** (decks only): each scan stands for one copy the collection already has. The best copy that
 *   isn't in a deck is moved in: one of the same printing before any other printing of the card, in Unsorted before
 *   a folder, the most recently added first. When there is none, a new copy is created and the outcome says so.
 *   Copies the target deck already holds are never taken for the scanned card: a session that is picked up again
 *   must be able to add the deck's third and fourth Forest. A copy stands for one scan only: the caller passes the
 *   copies earlier scans of the session already accounted for.
 * - **A card that isn't on the deck's list** (no missing slot wants it) follows [OffListChoice]. With no choice
 *   made yet, nothing is written and the outcome is [Outcome.NotOnList], so the session can ask once.
 */
class CommitScan(
    private val ledger: CollectionLedger,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    data class Request(
        val printing: Printing,
        val finish: Finish = printing.defaultFinish(),
        val language: Language = printing.language,
        val condition: Condition = Condition.NM,
        val pricePaid: Money? = null,
        val acquiredOn: String? = null,
        val notes: String = "",
        val flags: Set<CopyFlag> = emptySet(),
    )

    enum class Kind {
        /** A new copy, as "New cards" always makes. */
        CREATED,

        /** "Already logged" found the copy and moved it. */
        MOVED,

        /** "Already logged" found no copy, so a new one was created: the tray marks it "added as new". */
        ADDED_AS_NEW,
    }

    sealed interface Outcome {
        /** The card is now [copyId], in [containerId]. */
        data class Committed(val batch: Batch, val copyId: CopyId, val containerId: ContainerId, val kind: Kind) : Outcome

        /** "Already logged" found [copyId] already where the card belongs, so nothing changed. */
        data class AlreadyThere(val copyId: CopyId, val containerId: ContainerId) : Outcome

        /** The card isn't on the deck's list and no [OffListChoice] was given. Nothing was written. */
        data object NotOnList : Outcome
    }

    /**
     * [offList] only matters when [target] is a deck. Pass null while the user hasn't been asked yet. [claimed] only
     * matters for "Already logged": the copies this session's earlier scans found, which can't stand for another
     * card. It keeps two cards sent to the deck's home from both resolving to the one copy that is already there. Throws [CollectionError] when the target is gone, the finish isn't one the printing has, or
     * "Already logged" is used on something other than a deck.
     */
    suspend operator fun invoke(
        target: ContainerId,
        intent: ScanIntent,
        request: Request,
        offList: OffListChoice? = OffListChoice.ADD_TO_MAIN,
        claimed: Set<CopyId> = emptySet(),
    ): Outcome {
        val printing = request.printing
        printing.requireFinish(request.finish)
        val now = clock.now()
        var outcome: Outcome = Outcome.NotOnList
        var copyId: CopyId? = null
        var kind = Kind.CREATED
        var destination = target

        val batch = ledger.commit("Scan ${printing.name}") { current ->
            val container = current.containers[target] ?: throw CollectionError.NotFound("That folder or deck")
            val deck = container as? Container.Deck
            if (intent == ScanIntent.ALREADY_LOGGED && deck == null) {
                throw CollectionError.InvalidOperation("\"Already logged\" scans go into a deck.")
            }
            if (deck != null && current.slotsOf(deck.id).none { it.isMissing && it.oracleId == printing.oracleId }) {
                when (offList) {
                    null -> return@commit emptyList()
                    OffListChoice.SEND_HOME -> destination = deck.homeContainerId
                    OffListChoice.ADD_TO_MAIN -> Unit
                }
            }
            val existing = if (intent == ScanIntent.ALREADY_LOGGED) current.bestLoggedCopy(printing, claimed) else null
            if (existing != null && existing.containerId == destination) {
                outcome = Outcome.AlreadyThere(existing.id, destination)
                return@commit emptyList()
            }
            plan(current, ids) {
                if (existing != null) {
                    copyId = existing.id
                    kind = Kind.MOVED
                    moveCopy(existing.id, destination)
                } else {
                    val created = Copy(
                        id = CopyId(newId()),
                        printingId = printing.id,
                        oracleId = printing.oracleId,
                        finish = request.finish,
                        condition = request.condition,
                        language = request.language,
                        containerId = destination,
                        // A copy created in a deck returns to the deck's home (spec §6.2).
                        originContainerId = deck?.homeContainerId?.takeIf { destination == deck.id },
                        pricePaid = request.pricePaid,
                        acquiredOn = request.acquiredOn,
                        notes = request.notes,
                        flags = request.flags,
                        createdAt = now,
                    )
                    copyId = created.id
                    kind = if (intent == ScanIntent.ALREADY_LOGGED) Kind.ADDED_AS_NEW else Kind.CREATED
                    emit(CollectionEvent.CopyAdded(created))
                    if (destination == deck?.id) fillSlot(created.id, destination, Zone.MAIN, slotId = null)
                }
            }
        }
        return if (batch != null) Outcome.Committed(batch, copyId!!, destination, kind) else outcome
    }

    /** The copy "Already logged" moves: never one a deck holds (spec §6.4), nor one another scan already stands for. */
    private fun CollectionState.bestLoggedCopy(printing: Printing, claimed: Set<CopyId>): Copy? =
        copies.values
            .filter { it.oracleId == printing.oracleId && it.id !in claimed && containers[it.containerId] !is Container.Deck }
            .minWithOrNull(
                compareBy<Copy>(
                    { it.printingId != printing.id },
                    { it.containerId != ContainerId.UNSORTED },
                    { -it.createdAt.toEpochMilliseconds() },
                    { it.id.value },
                ),
            )
}
