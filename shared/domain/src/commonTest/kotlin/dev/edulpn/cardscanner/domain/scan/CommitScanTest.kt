@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.domain.scan.CommitScan.Kind
import dev.edulpn.cardscanner.domain.scan.CommitScan.Outcome
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CommitScanTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val commitScan = CommitScan(ledger, clock, SequentialIds())

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val solOther = aPrinting(2, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, finishes = setOf(Finish.FOIL, Finish.ETCHED))
    private val binder = aFolder(1, name = "Binder")
    private val box = aFolder(2, name = "Box")
    private val deck = aDeck(1, home = binder.id)
    private val otherDeck = aDeck(2)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    private suspend fun seedContainers() = seed(ContainerCreated(binder), ContainerCreated(box), ContainerCreated(deck), ContainerCreated(otherDeck))

    private fun at(seconds: Long) = Instant.fromEpochSeconds(1_700_000_000 + seconds)

    // --- New cards ---------------------------------------------------------------------------------------------

    @Test
    fun aNewCardScannedIntoUnsortedIsOneNewCopyInOneBatch() = runTest {
        val outcome = commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(sol))

        assertIs<Outcome.Committed>(outcome)
        assertEquals(Kind.CREATED, outcome.kind)
        assertEquals(ContainerId.UNSORTED, outcome.containerId)
        assertEquals("Scan Sol Ring", outcome.batch.label)
        val copy = ledger.current().copies.getValue(outcome.copyId)
        assertEquals(sol.id, copy.printingId)
        assertEquals(Finish.NONFOIL, copy.finish)
        assertEquals(Language.ENGLISH, copy.language)
        assertEquals(clock.now, copy.createdAt)
        assertNull(copy.originContainerId)
        assertEquals(1, store.commits)
    }

    @Test
    fun theDefaultFinishIsNonfoilWhenThePrintingHasItAndItsFirstOtherwise() = runTest {
        assertEquals(Finish.NONFOIL, sol.defaultFinish())
        assertEquals(Finish.FOIL, bolt.defaultFinish())

        val outcome = commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(bolt)) as Outcome.Committed

        assertEquals(Finish.FOIL, ledger.current().copies.getValue(outcome.copyId).finish)
    }

    @Test
    fun theLanguageReadOffTheCardIsRecorded() = runTest {
        val outcome = commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(sol, language = Language("ja"))) as Outcome.Committed

        val copy = ledger.current().copies.getValue(outcome.copyId)
        assertEquals(Language("ja"), copy.language)
        assertEquals(sol.id, copy.printingId)
    }

    @Test
    fun aFinishThePrintingDoesntHaveIsRefused() = runTest {
        assertFailsWith<CollectionError.InvalidFinish> {
            commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(solOther, finish = Finish.FOIL))
        }
        assertEquals(0, store.commits)
    }

    @Test
    fun aTargetThatIsGoneIsReported() = runTest {
        assertFailsWith<CollectionError.NotFound> {
            commitScan(ContainerId("folder-9"), ScanIntent.NEW_CARDS, CommitScan.Request(sol))
        }
    }

    @Test
    fun aNewCardScannedIntoADeckFillsItsMissingSlotAndReturnsToTheDecksHome() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId, zone = Zone.SIDEBOARD)))

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol), offList = null) as Outcome.Committed

        val state = ledger.current()
        assertEquals(deck.id, outcome.containerId)
        assertEquals(outcome.copyId, state.slots.getValue(SlotId("slot-1")).copyId)
        assertEquals(1, state.slotsOf(deck.id).size)
        assertEquals(binder.id, state.copies.getValue(outcome.copyId).originContainerId)
    }

    @Test
    fun aDeckWithNoListTakesEveryCardIntoItsMainZone() = runTest {
        seedContainers()

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol)) as Outcome.Committed

        val slot = ledger.current().slotsOf(deck.id).single()
        assertEquals(Zone.MAIN, slot.zone)
        assertEquals(outcome.copyId, slot.copyId)
    }

    @Test
    fun aCardThatIsNotOnTheListWaitsForTheUsersChoice() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val commitsBefore = store.commits

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(bolt), offList = null)

        assertEquals(Outcome.NotOnList, outcome)
        assertEquals(commitsBefore, store.commits)
        assertTrue(ledger.current().copies.isEmpty())
    }

    @Test
    fun aCardThatIsNotOnTheListCanBeSentToTheDecksHome() = runTest {
        seedContainers()

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME) as Outcome.Committed

        val state = ledger.current()
        assertEquals(binder.id, outcome.containerId)
        assertEquals(Kind.CREATED, outcome.kind)
        assertEquals(binder.id, state.copies.getValue(outcome.copyId).containerId)
        assertNull(state.copies.getValue(outcome.copyId).originContainerId)
        assertTrue(state.slotsOf(deck.id).isEmpty())
    }

    @Test
    fun aCardOnTheListGoesIntoTheDeckEvenWhenOffListCardsAreSentHome() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(solOther), offList = OffListChoice.SEND_HOME) as Outcome.Committed

        assertEquals(deck.id, outcome.containerId)
    }

    @Test
    fun aSecondCopyOfACardWhoseSlotIsAlreadyFilledIsOffTheList() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol), offList = null)

        assertEquals(Outcome.NotOnList, commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol), offList = null))
    }

    // --- Already logged ----------------------------------------------------------------------------------------

    @Test
    fun anAlreadyLoggedCardIsMovedNotCounted() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = sol)))

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        val state = ledger.current()
        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(CopyId("copy-1"), outcome.copyId)
        assertEquals(1, state.copies.size)
        assertEquals(deck.id, state.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(ContainerId.UNSORTED, state.copies.getValue(CopyId("copy-1")).originContainerId)
        assertEquals(CopyId("copy-1"), state.slotsOf(deck.id).single().copyId)
    }

    @Test
    fun theSamePrintingIsPreferredOverWhereTheCopyIs() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = solOther)), // another printing, in Unsorted
            CopyAdded(aCopy(2, printing = sol, containerId = box.id)), // the scanned printing, in a folder
        )

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(CopyId("copy-2"), outcome.copyId)
    }

    @Test
    fun unsortedIsPreferredOverAFolderAndThenTheNewestCopy() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = sol, containerId = box.id, createdAt = at(300))),
            CopyAdded(aCopy(2, printing = sol, createdAt = at(100))),
            CopyAdded(aCopy(3, printing = sol, createdAt = at(200))),
        )

        val first = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed
        val second = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed
        val third = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(listOf(CopyId("copy-3"), CopyId("copy-2"), CopyId("copy-1")), listOf(first.copyId, second.copyId, third.copyId))
    }

    @Test
    fun anotherPrintingOfTheCardIsMovedWhenTheScannedOneIsNotOwned() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = solOther, containerId = box.id)))

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(solOther.id, ledger.current().copies.getValue(outcome.copyId).printingId)
    }

    @Test
    fun copiesTheDeckAlreadyHoldsAreNeverTakenForTheScannedCard() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = sol, containerId = deck.id)),
            SlotAdded(aSlot(1, deck.id, sol.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            CopyAdded(aCopy(2, printing = sol)),
        )

        // The deck's second Sol Ring, scanned in a session picked up again: the spare is moved in.
        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(CopyId("copy-2"), outcome.copyId)
        assertEquals(2, ledger.current().copiesIn(deck.id).size)
    }

    @Test
    fun aCopyStandsForOneScanOnly() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)))

        // Two Lightning Bolts that aren't on the list are sent to the deck's home, where one copy already is.
        val first = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME)
        val second = commitScan(
            deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME, claimed = setOf(CopyId("copy-1")),
        ) as Outcome.Committed

        assertEquals(Outcome.AlreadyThere(CopyId("copy-1"), binder.id), first)
        assertEquals(Kind.ADDED_AS_NEW, second.kind)
        assertEquals(binder.id, second.containerId)
        assertEquals(2, ledger.current().copiesIn(binder.id).size)
    }

    @Test
    fun copiesInAnyDeckAreLeftAloneAndANewCopyIsMarkedAddedAsNew() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = sol, containerId = otherDeck.id)),
            SlotAdded(aSlot(1, otherDeck.id, sol.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            CopyAdded(aCopy(2, printing = sol, containerId = deck.id)),
            SlotAdded(aSlot(2, deck.id, sol.oracleId)),
            SlotFilled(SlotId("slot-2"), CopyId("copy-2")),
        )

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        val state = ledger.current()
        assertEquals(Kind.ADDED_AS_NEW, outcome.kind)
        assertEquals(3, state.copies.size)
        assertEquals(otherDeck.id, state.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(binder.id, state.copies.getValue(outcome.copyId).originContainerId)
    }

    @Test
    fun alreadyLoggedOnlyWorksForADeck() = runTest {
        seedContainers()

        val error = assertFailsWith<CollectionError.InvalidOperation> {
            commitScan(box.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol))
        }

        assertEquals("\"Already logged\" scans go into a deck.", error.message)
    }

    @Test
    fun anAlreadyLoggedCardThatIsOffTheListMovesToTheDecksHome() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = bolt)))

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME) as Outcome.Committed

        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(binder.id, outcome.containerId)
        assertEquals(binder.id, ledger.current().copies.getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun anAlreadyLoggedCardAlreadyInTheDecksHomeChangesNothing() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)))
        val commitsBefore = store.commits

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME)

        assertEquals(Outcome.AlreadyThere(CopyId("copy-1"), binder.id), outcome)
        assertEquals(commitsBefore, store.commits)
    }

    // --- Undo --------------------------------------------------------------------------------------------------

    @Test
    fun undoingAScanPutsEverythingBack() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = sol, containerId = box.id)), SlotAdded(aSlot(1, deck.id, bolt.oracleId)))
        val before = ledger.current()

        val moved = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed
        val created = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(bolt)) as Outcome.Committed
        ledger.undo(created.batch.id)
        ledger.undo(moved.batch.id)

        assertEquals(before, ledger.current())
    }
}
