@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.FakeMigrationCheckpoint
import dev.edulpn.cardscanner.testing.FakeMigrationSource
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCatalogMeta
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class ApplyScryfallMigrationsTest {
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val old = aPrinting(1, name = "Old Sol", oracle = 1, finishes = setOf(Finish.FOIL))
    private val merged = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL))
    private val otherCard = aPrinting(3, name = "Renamed Card", oracle = 9)
    private val gone = aPrinting(4, name = "Deleted", oracle = 4)
    private val chainStart = aPrinting(5, name = "Chain", oracle = 5)
    private val catalog = FakeCatalogStore(
        printings = listOf(merged, otherCard),
        names = listOf(CardName(merged.oracleId, merged.name), CardName(otherCard.oracleId, otherCard.name)),
    )
    private val source = FakeMigrationSource()
    private val checkpoint = FakeMigrationCheckpoint()
    private val apply = ApplyScryfallMigrations(ledger, source, checkpoint, catalog)
    private val deck = aDeck(1)

    private fun merge(id: String, from: Int, to: Int, performedAt: String? = null) =
        CardMigration(id, CardMigration.Strategy.MERGE, aPrinting(from).id, aPrinting(to).id, performedAt?.let(Instant::parse))

    @Test
    fun mergedCopiesAndSlotsMoveToTheNewPrintingInOneBatch() = runTest {
        ledger.commit("seed") {
            listOf(
                ContainerCreated(deck),
                CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL)),
                CopyAdded(aCopy(2, printing = old, containerId = deck.id, origin = ContainerId.UNSORTED, finish = Finish.FOIL)),
                SlotAdded(aSlot(1, deck.id, old.oracleId, preferred = old.id)),
                SlotFilled(SlotId("slot-1"), CopyId("copy-2")),
            )
        }
        source.migrations = listOf(merge("m1", from = 1, to = 2))

        val result = apply()

        val state = ledger.current()
        val copy = state.copies.getValue(CopyId("copy-1"))
        assertEquals(merged.id, copy.printingId)
        assertEquals(Finish.NONFOIL, copy.finish) // FOIL isn't available on the new printing
        assertEquals(merged.id, state.slots.getValue(SlotId("slot-1")).preferredPrintingId)
        assertEquals(ApplyScryfallMigrations.Result(updatedCopies = 2, updatedSlots = 1, copiesOnDeletedPrintings = emptyList()), result)
        assertEquals("m1", checkpoint.lastId)
        assertEquals(listOf("Scryfall card updates", "seed"), ledger.history().map { it.label })
    }

    @Test
    fun aMergeIntoAnotherCardUpdatesTheSlotItFills() = runTest {
        ledger.commit("seed") {
            listOf(
                ContainerCreated(deck),
                CopyAdded(aCopy(1, printing = chainStart, containerId = deck.id, origin = ContainerId.UNSORTED)),
                SlotAdded(aSlot(1, deck.id, chainStart.oracleId)),
                SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            )
        }
        source.migrations = listOf(merge("m1", from = 5, to = 6), merge("m2", from = 6, to = 3))

        apply()

        val state = ledger.current()
        assertEquals(otherCard.id, state.copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(otherCard.oracleId, state.slots.getValue(SlotId("slot-1")).oracleId)
        state.checkInvariants()
    }

    @Test
    fun aMergeIntoAnotherCardCanBeUndone() = runTest {
        ledger.commit("seed") {
            listOf(
                ContainerCreated(deck),
                CopyAdded(aCopy(1, printing = chainStart, containerId = deck.id, origin = ContainerId.UNSORTED)),
                SlotAdded(aSlot(1, deck.id, chainStart.oracleId)),
                SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            )
        }
        val before = ledger.current()
        source.migrations = listOf(merge("m1", from = 5, to = 3))
        apply()

        ledger.undo(ledger.history().first { it.label == "Scryfall card updates" }.id)

        assertEquals(before, ledger.current())
    }

    @Test
    fun deletedPrintingsAreReportedNotTouched() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = gone))) }
        source.migrations = listOf(CardMigration("d1", CardMigration.Strategy.DELETE, gone.id, newPrintingId = null))

        val result = apply()

        assertEquals(listOf(CopyId("copy-1")), result.copiesOnDeletedPrintings)
        assertEquals(gone.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals("d1", checkpoint.lastId)
    }

    @Test
    fun onlyNewMigrationsAreRead() = runTest {
        checkpoint.lastId = "m1"
        source.migrations = listOf(merge("m1", 1, 2))

        val result = apply()

        assertEquals("m1", source.lastRequestedAfter)
        assertEquals(ApplyScryfallMigrations.Result(0, 0, emptyList()), result)
        assertEquals(emptyList(), ledger.history())
    }

    @Test
    fun aMergeToAPrintingTheCatalogLacksIsRetriedOnceTheCatalogHasIt() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        source.migrations = listOf(merge("m1", from = 1, to = 99))

        apply()

        assertEquals(old.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(null, checkpoint.lastId)

        val arrived = aPrinting(99, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.FOIL))
        catalog.printings = listOf(merged, otherCard, arrived)
        apply()

        assertEquals(arrived.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals("m1", checkpoint.lastId)
    }

    @Test
    fun aMergeIsStillWaitedForWhileTheCatalogIsLessThanThreeDaysNewer() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-14T23:59:59Z")
        source.migrations = listOf(merge("m1", from = 1, to = 99, performedAt = "2026-11-12T00:00:00Z"))

        apply()

        assertEquals(null, checkpoint.lastId)
        assertEquals(old.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
    }

    @Test
    fun aMergeWhoseTargetNeverReachesTheCatalogStopsBeingWaitedFor() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-15T00:00:00Z")
        source.migrations = listOf(merge("m1", from = 1, to = 99, performedAt = "2026-11-12T00:00:00Z"))

        val result = apply()

        assertEquals("m1", checkpoint.lastId)
        assertEquals(old.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(ApplyScryfallMigrations.Result(0, 0, emptyList()), result)
        assertEquals(listOf("seed"), ledger.history().map { it.label })
    }

    @Test
    fun anAbandonedMergeDoesNotHoldBackTheOnesThatApply() = runTest {
        ledger.commit("seed") {
            listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL)), CopyAdded(aCopy(2, printing = chainStart)))
        }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-20T10:00:00Z")
        source.migrations = listOf(
            merge("m1", from = 5, to = 99, performedAt = "2026-11-12T00:00:00Z"),
            merge("m2", from = 1, to = 2, performedAt = "2026-11-19T00:00:00Z"),
        )

        apply()

        assertEquals("m2", checkpoint.lastId)
        assertEquals(merged.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(chainStart.id, ledger.current().copies.getValue(CopyId("copy-2")).printingId)
    }

    @Test
    fun aMergeWithNoDateIsNotWaitedForOnceACatalogIsInstalled() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta()
        source.migrations = listOf(merge("m1", from = 1, to = 99))

        apply()

        assertEquals("m1", checkpoint.lastId)
    }

    @Test
    fun theNewestMergeIntoAPrintingDecidesHowLongToWait() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-16T00:00:00Z")
        source.migrations = listOf(
            merge("m1", from = 1, to = 99, performedAt = "2026-11-10T00:00:00Z"),
            merge("m2", from = 7, to = 99, performedAt = "2026-11-15T00:00:00Z"),
        )

        apply()

        assertEquals(null, checkpoint.lastId)
    }
}
