@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Creates new copies in a container (spec §6.4 "New cards"). In a deck, each copy fills a matching missing slot or a
 * new one, and takes the deck's home as its origin.
 */
class AddCopies(
    private val ledger: CollectionLedger,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    data class Request(
        val printing: Printing,
        val finish: Finish,
        val count: Int = 1,
        val condition: Condition = Condition.NM,
        val language: Language = printing.language,
        val pricePaid: Money? = null,
        val acquiredOn: String? = null,
        val notes: String = "",
        val flags: Set<CopyFlag> = emptySet(),
        /** The zone for new deck slots when no missing slot matches. */
        val zone: Zone = Zone.MAIN,
    ) {
        init { require(count >= 1) { "count must be at least 1" } }
    }

    suspend operator fun invoke(target: ContainerId, requests: List<Request>, label: String? = null): Batch? {
        requests.forEach { it.printing.requireFinish(it.finish) }
        val total = requests.sumOf { it.count }
        val name = label ?: if (total == 1) "Add ${requests.single().printing.name}" else "Add $total cards"
        val now = clock.now()
        return ledger.commit(name) { current ->
            val container = current.containers[target] ?: throw CollectionError.NotFound("That folder or deck")
            val origin = (container as? Container.Deck)?.homeContainerId
            plan(current, ids) {
                requests.forEach { request ->
                    repeat(request.count) {
                        val copy = Copy(
                            id = CopyId(newId()),
                            printingId = request.printing.id,
                            oracleId = request.printing.oracleId,
                            finish = request.finish,
                            condition = request.condition,
                            language = request.language,
                            containerId = target,
                            originContainerId = origin,
                            pricePaid = request.pricePaid,
                            acquiredOn = request.acquiredOn,
                            notes = request.notes,
                            flags = request.flags,
                            createdAt = now,
                        )
                        emit(CollectionEvent.CopyAdded(copy))
                        if (container is Container.Deck) fillSlot(copy.id, target, request.zone, slotId = null)
                    }
                }
            }
        }
    }
}
