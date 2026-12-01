@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CheckDeck
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.domain.collection.DismantleDeck
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.FillMissingSlots
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import dev.edulpn.cardscanner.domain.scan.CommitScan
import dev.edulpn.cardscanner.domain.scan.StartScanSession
import kotlin.time.ExperimentalTime

/**
 * What a screen test drives: a ledger over an in-memory store, every M1a use case and scan sessions over it, and a fake catalog holding
 * [printings]. Copies, folders and slots made by the use cases get ids `id-1`, `id-2`, …; batches get `batch-1`, ….
 */
class TestCollection(printings: List<Printing> = emptyList()) {
    val clock = FakeClock()
    val ids = SequentialIds("id")
    val store = InMemoryCollectionStore()
    val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    val catalog = FakeCatalogStore(meta = aCatalogMeta(), printings = printings)
    val lookup = CardLookup(catalog)
    val needsAttention = CopiesNeedingAttention(ledger, catalog)
    val addCopies = AddCopies(ledger, clock, ids)
    val editCopy = EditCopy(ledger)
    val removeCopies = RemoveCopies(ledger, ids)
    val moveCopies = MoveCopies(ledger, ids)
    val returnToOrigin = ReturnToOrigin(ledger, ids)
    val dismantle = DismantleDeck(ledger, ids)
    val fillMissing = FillMissingSlots(ledger, ids)
    val containers = ManageContainers(ledger, clock, ids)
    val slots = ManageSlots(ledger, ids)
    val checkDeck = CheckDeck(ledger, catalog)
    val commitScan = CommitScan(ledger, clock, ids)
    val startScanSession = StartScanSession(ledger, catalog, commitScan, editCopy, ids)

    /** Commits [events] as one batch labelled "seed". */
    suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    /** The current state; the ledger loads it on first use. */
    suspend fun state(): CollectionState = ledger.current()
}
