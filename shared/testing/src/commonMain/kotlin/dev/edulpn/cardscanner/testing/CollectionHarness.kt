package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.DismantleDeck
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.FillMissingSlots
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.domain.collection.ContainerId

/** Three cards, five printings, with deliberately different finishes so finish rules get exercised. */
object CollectionScenario {
    val printings: List<Printing> = listOf(
        aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL)),
        aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL), releasedAt = "2025-01-01"),
        aPrinting(3, name = "Lightning Bolt", oracle = 2, finishes = setOf(Finish.NONFOIL, Finish.FOIL, Finish.ETCHED)),
        aPrinting(4, name = "Island", oracle = 3, finishes = setOf(Finish.FOIL)),
        aPrinting(5, name = "Island", oracle = 3, finishes = setOf(Finish.NONFOIL)),
    )
}

/** The whole collection domain wired to one store, plus a runner for random [CollectionAction]s. */
class CollectionHarness(val store: CollectionStore = InMemoryCollectionStore()) {
    private val ids = SequentialIds()
    private val clock = FakeClock()
    val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    val catalog = FakeCatalogStore(
        printings = CollectionScenario.printings,
        names = CollectionScenario.printings.map { CardName(it.oracleId, it.name) }.distinct(),
    )
    val addCopies = AddCopies(ledger, clock, ids)
    val editCopy = EditCopy(ledger)
    val removeCopies = RemoveCopies(ledger, ids)
    val moveCopies = MoveCopies(ledger, ids)
    val returnToOrigin = ReturnToOrigin(ledger, ids)
    val dismantleDeck = DismantleDeck(ledger, ids)
    val fillMissing = FillMissingSlots(ledger, ids)
    val containers = ManageContainers(ledger, clock, ids)
    val slots = ManageSlots(ledger, ids)

    /** Runs [action]; returns its batch, or null when the domain rejected it or it changed nothing. */
    suspend fun run(action: CollectionAction): Batch? {
        val state = ledger.current()
        val allContainers = state.containers.values.sortedBy { it.id.value }
        val folders = allContainers.filter { it !is Container.Deck }
        val decks = allContainers.filterIsInstance<Container.Deck>()
        val copies = state.copies.values.sortedBy { it.id.value }
        val slotList = state.slots.values.sortedBy { it.id.value }
        val printings = CollectionScenario.printings
        fun <T> List<T>.pick(i: Int): T? = if (isEmpty()) null else this[i % size]
        fun zone(i: Int) = Zone.entries[i % Zone.entries.size]
        fun finish(i: Int) = Finish.entries[i % Finish.entries.size]
        return try {
            when (action) {
                is CollectionAction.Add -> {
                    val target = allContainers.pick(action.target)!!.id
                    addCopies(target, listOf(AddCopies.Request(printings.pick(action.printing)!!, finish(action.finish), action.count, zone = zone(action.zone))))
                }
                is CollectionAction.Move -> copies.pick(action.copy)?.let { moveCopies(listOf(it.id), allContainers.pick(action.target)!!.id, zone(action.zone)) }
                is CollectionAction.Return -> copies.pick(action.copy)?.let { returnToOrigin(listOf(it.id)) }
                is CollectionAction.Remove -> copies.pick(action.copy)?.let { removeCopies(listOf(it.id)) }
                is CollectionAction.Edit -> copies.pick(action.copy)?.let { copy ->
                    val sameCard = printings.filter { it.oracleId == copy.oracleId }
                    val printing = sameCard.pick(action.printing)!!
                    editCopy(copy.id, printing) { it.copy(printingId = printing.id, finish = finish(action.finish)) }
                }
                is CollectionAction.CreateFolder -> {
                    containers.createFolder("Folder", parentId = action.parent?.let { folders.filterIsInstance<Container.Folder>().pick(it)?.id })
                    latestBatch()
                }
                is CollectionAction.CreateDeck -> {
                    containers.createDeck(
                        "Deck",
                        FormatId.CASUAL,
                        parentId = action.parent?.let { folders.filterIsInstance<Container.Folder>().pick(it)?.id },
                        homeContainerId = folders.pick(action.home)?.id ?: ContainerId.UNSORTED,
                    )
                    latestBatch()
                }
                is CollectionAction.Delete -> allContainers.pick(action.container)?.let { containers.delete(it.id) }
                is CollectionAction.AddMissing -> decks.pick(action.deck)?.let { deck ->
                    val printing = printings.pick(action.printing)!!
                    slots.addMissing(deck.id, printing.oracleId, printing.id, zone(action.zone))
                }
                is CollectionAction.RemoveSlot -> slotList.pick(action.slot)?.let { slots.remove(listOf(it.id)) }
                is CollectionAction.Dismantle -> decks.pick(action.deck)?.let { deck ->
                    dismantleDeck(deck.id, destination = action.toFolder?.let { folders.pick(it)?.id })
                }
                is CollectionAction.FillMissing -> decks.pick(action.deck)?.let { deck ->
                    val choices = fillMissing.suggest(deck.id).mapNotNull { s -> s.best?.let { s.slot.id to it.id } }.toMap()
                    if (choices.isEmpty()) null else fillMissing.fill(deck.id, choices)
                }
                is CollectionAction.Undo -> ledger.history(limit = action.back + 1).getOrNull(action.back)?.let { ledger.undo(it.id) }
            }
        } catch (_: CollectionError) {
            null
        }
    }

    private suspend fun latestBatch(): Batch? = ledger.history(limit = 1).firstOrNull()?.let { store.batch(it.id) }

    /** Every copy's finish is one of its printing's finishes (spec §6.2). */
    fun assertFinishesLegal(state: CollectionState) {
        state.copies.values.forEach { copy ->
            val printing = CollectionScenario.printings.single { it.id == copy.printingId }
            check(copy.finish in printing.finishes) { "Copy ${copy.id.value} has ${copy.finish}, which ${printing.id.value} doesn't come in" }
        }
    }
}
