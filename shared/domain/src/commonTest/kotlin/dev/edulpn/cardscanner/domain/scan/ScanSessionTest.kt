package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanSessionTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val solOld = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL), releasedAt = "2020-01-01")
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, finishes = setOf(Finish.FOIL, Finish.ETCHED))
    private val catalog = FakeCatalogStore(printings = listOf(sol, solOld, bolt))
    private val start = StartScanSession(ledger, catalog, CommitScan(ledger, clock, ids), EditCopy(ledger), SequentialIds("item"))

    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, home = binder.id)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    private fun sure(printing: Printing, language: Language? = null) =
        ScanReading(listOf(ScanCandidate(printing, 1.0)), confidence = 1.0, language = language, autoAccept = true)

    private fun unsure(vararg printings: Printing) =
        ScanReading(printings.mapIndexed { index, printing -> ScanCandidate(printing, 0.4 - index * 0.01) }, confidence = 0.4, language = null, autoAccept = false)

    private suspend fun copies() = ledger.current().copies

    // --- Scanning ----------------------------------------------------------------------------------------------

    @Test
    fun aSureReadingIsCommittedAtOnce() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(sure(sol), photo = "content://photo/1")

        assertEquals(TrayStatus.ADDED, item.status)
        assertEquals(sol, item.printing)
        assertEquals(Finish.NONFOIL, item.finish)
        assertEquals(Language.ENGLISH, item.language)
        assertEquals("content://photo/1", item.photo)
        assertEquals(ContainerId.UNSORTED, item.containerId)
        assertEquals(1, item.batchIds.size)
        assertEquals(sol.id, copies().getValue(item.copyId!!).printingId)
        assertEquals(listOf(item), session.state.value.items)
    }

    @Test
    fun anUnsureReadingWaitsForReviewAndNothingIsWritten() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(unsure(sol, solOld))

        assertEquals(TrayStatus.NEEDS_REVIEW, item.status)
        assertEquals(sol, item.printing)
        assertNull(item.copyId)
        assertTrue(copies().isEmpty())
        assertEquals(0, store.commits)
    }

    @Test
    fun anUnreadableCaptureStillBecomesATrayItem() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(ScanReading.UNREADABLE, photo = "content://photo/1")

        assertEquals(TrayStatus.NEEDS_REVIEW, item.status)
        assertNull(item.printing)
        assertNull(item.finish)
        assertEquals("content://photo/1", item.photo)
    }

    @Test
    fun theTrayIsNewestFirst() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val first = session.add(sure(sol))
        val second = session.add(unsure(bolt))
        val third = session.add(sure(bolt))

        assertEquals(listOf(third.id, second.id, first.id), session.state.value.items.map { it.id })
    }

    @Test
    fun theLanguageReadOffTheCardGoesOnTheCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(sure(sol, language = Language("ja")))

        assertEquals(Language("ja"), item.language)
        assertEquals(Language("ja"), copies().getValue(item.copyId!!).language)
    }

    @Test
    fun aCommitThatFailsLeavesTheCardForReviewAndScanningGoesOn() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        store.failNextCommit = IllegalStateException("disk full")

        val failed = session.add(sure(sol))
        val next = session.add(sure(bolt))

        assertEquals(TrayStatus.NEEDS_REVIEW, failed.status)
        assertEquals("disk full", failed.error)
        assertEquals(sol, failed.printing)
        assertEquals(TrayStatus.ADDED, next.status)

        // Choosing the card tries again.
        val retried = session.choose(failed.id, sol)
        assertEquals(TrayStatus.ADDED, retried.status)
        assertNull(retried.error)
    }

    @Test
    fun scansArrivingTogetherAreAllCommitted() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        List(20) { async { session.add(sure(sol)) } }.awaitAll()

        assertEquals(20, session.state.value.items.size)
        assertEquals(20, copies().size)
        assertEquals(20, session.state.value.items.map { it.id }.distinct().size)
    }

    // --- Starting ----------------------------------------------------------------------------------------------

    @Test
    fun aSessionNeedsATargetThatExists() = runTest {
        assertFailsWith<CollectionError.NotFound> { start(ContainerId("folder-9"), ScanIntent.NEW_CARDS) }
    }

    @Test
    fun alreadyLoggedNeedsADeck() = runTest {
        seed(ContainerCreated(binder))

        assertFailsWith<CollectionError.InvalidOperation> { start(binder.id, ScanIntent.ALREADY_LOGGED) }
        assertFailsWith<CollectionError.InvalidOperation> { start(ContainerId.UNSORTED, ScanIntent.ALREADY_LOGGED) }
    }

    // --- Resolving and correcting ------------------------------------------------------------------------------

    @Test
    fun choosingACardResolvesAnItemThatNeededReview() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(unsure(sol, solOld))

        val resolved = session.choose(item.id, solOld)

        assertEquals(TrayStatus.ADDED, resolved.status)
        assertEquals(solOld, resolved.printing)
        assertEquals(solOld.id, copies().values.single().printingId)
        assertEquals(listOf(resolved), session.state.value.items)
    }

    @Test
    fun theFinishPickedBeforeResolvingIsUsed() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(unsure(sol))

        session.setFinish(item.id, Finish.FOIL)
        val resolved = session.choose(item.id, sol)

        assertEquals(Finish.FOIL, copies().getValue(resolved.copyId!!).finish)
    }

    @Test
    fun aFinishTheChosenPrintingDoesntHaveFallsBackToItsDefault() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(unsure(sol, bolt))

        val resolved = session.choose(item.id, bolt)

        // The guess was nonfoil Sol Ring; this Lightning Bolt only comes in foil and etched.
        assertEquals(Finish.FOIL, resolved.finish)
    }

    @Test
    fun anotherPrintingOfTheSameCardIsAnEditThatKeepsTheCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        session.setFinish(item.id, Finish.FOIL)
        session.edit(item.id) { it.copy(condition = Condition.LP, notes = "signed at GP") }

        val changed = session.choose(item.id, solOld)

        val copy = copies().values.single()
        assertEquals(item.copyId, copy.id)
        assertEquals(solOld.id, copy.printingId)
        // Foil doesn't exist for the older printing, so the finish falls back; the other details stay.
        assertEquals(Finish.NONFOIL, copy.finish)
        assertEquals(Condition.LP, copy.condition)
        assertEquals("signed at GP", copy.notes)
        assertEquals(4, changed.batchIds.size)
        assertEquals(TrayStatus.ADDED, changed.status)
    }

    @Test
    fun aWrongCardIsUndoneAndCommittedAgainAsTheRightOne() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        val corrected = session.choose(item.id, bolt)

        val copy = copies().values.single()
        assertEquals(bolt.id, copy.printingId)
        assertEquals(bolt.oracleId, copy.oracleId)
        assertEquals(Finish.FOIL, copy.finish)
        assertEquals(item.id, corrected.id)
        assertEquals(1, corrected.batchIds.size)
        assertEquals(listOf("Scan Lightning Bolt", "Undo: Scan Sol Ring", "Scan Sol Ring"), ledger.history().map { it.label })
    }

    @Test
    fun correctingTheCardKeepsTheNewCopysSavedDetails() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        val paid = Money(725, Currency.USD)
        session.edit(item.id) {
            it.copy(
                condition = Condition.LP,
                language = Language("de"),
                pricePaid = paid,
                acquiredOn = "2026-11-23",
                notes = "Signed at GP",
                flags = setOf(CopyFlag.SIGNED),
            )
        }

        session.choose(item.id, bolt)

        val corrected = copies().values.single()
        assertEquals(bolt.id, corrected.printingId)
        assertEquals(Condition.LP, corrected.condition)
        assertEquals(Language("de"), corrected.language)
        assertEquals(paid, corrected.pricePaid)
        assertEquals("2026-11-23", corrected.acquiredOn)
        assertEquals("Signed at GP", corrected.notes)
        assertEquals(setOf(CopyFlag.SIGNED), corrected.flags)

        session.undo(item.id)

        assertTrue(copies().isEmpty())
    }

    @Test
    fun correctingAnAddedAsNewCopyKeepsItsDetailsWhileWaitingForTheOffListAnswer() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))
        assertEquals(TrayStatus.ADDED_AS_NEW, item.status)
        session.edit(item.id) { it.copy(notes = "Signed at GP") }

        val waiting = session.choose(item.id, bolt)

        assertEquals(TrayStatus.NOT_ON_LIST, waiting.status)
        assertEquals("Signed at GP", copies().getValue(item.copyId!!).notes)
        assertEquals(item.copyId, ledger.current().slotsOf(deck.id).single().copyId)
        session.answerOffList(OffListChoice.SEND_HOME)

        val corrected = copies().values.single()
        assertEquals(bolt.id, corrected.printingId)
        assertEquals(binder.id, corrected.containerId)
        assertEquals("Signed at GP", corrected.notes)
    }

    @Test
    fun aFailedCorrectionLeavesTheOriginalCopyAndHistoryIntactForRetry() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        session.edit(item.id) { it.copy(notes = "Signed at GP") }

        val collection = store.state
        val history = ledger.history()
        val tray = session.state.value
        store.failNextCommit = IllegalStateException("disk full")
        val error = assertFailsWith<IllegalStateException> { session.choose(item.id, bolt) }
        assertEquals("disk full", error.message)

        assertEquals(collection, store.state)
        assertEquals(history, ledger.history())
        assertEquals(tray, session.state.value)

        session.choose(item.id, bolt)

        assertEquals("Signed at GP", copies().values.single().notes)
    }

    @Test
    fun correctingToAnOwnedCopyKeepsBothItsUntouchedFieldsAndTheScanEdits() = runTest {
        val owned = aCopy(1, printing = bolt, containerId = ContainerId.UNSORTED)
            .copy(condition = Condition.LP, finish = Finish.ETCHED, notes = "From a draft")
        seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(owned))
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))
        val price = Money(725, Currency.USD)
        session.edit(item.id) { it.copy(pricePaid = price, notes = "Signed at GP") }

        val corrected = session.choose(item.id, bolt)

        assertEquals(TrayStatus.MOVED, corrected.status)
        assertEquals(owned.id, corrected.copyId)
        assertEquals(owned.copy(containerId = deck.id, originContainerId = owned.containerId, pricePaid = price, notes = "Signed at GP"), copies().values.single())
        session.undo(item.id)
        assertEquals(owned, copies().values.single())
    }

    @Test
    fun correctingToACopyAlreadyAtHomeSavesEditsAndUndoRestoresItsDetails() = runTest {
        val owned = aCopy(1, printing = bolt, containerId = binder.id).copy(notes = "From a draft")
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)), CopyAdded(owned))
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))
        session.edit(item.id) { it.copy(flags = setOf(CopyFlag.SIGNED)) }

        session.choose(item.id, bolt)
        session.answerOffList(OffListChoice.SEND_HOME)

        assertEquals(TrayStatus.ALREADY_THERE, session.state.value.items.single().status)
        assertEquals(owned.copy(flags = setOf(CopyFlag.SIGNED)), copies().values.single())
        session.undo(item.id)
        assertEquals(owned, copies().values.single())
    }

    @Test
    fun correctingAnOwnedMatchAgainCarriesOnlyTheScanEdits() = runTest {
        val owned = aCopy(1, printing = bolt).copy(condition = Condition.LP, notes = "Signed at GP")
        val third = aPrinting(4, name = "Llanowar Elves")
        val fourth = aPrinting(5, name = "Giant Growth")
        seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(owned))
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))
        session.edit(item.id) { it.copy(notes = "Signed at GP") }
        session.choose(item.id, bolt)

        session.choose(item.id, third)
        val corrected = session.choose(item.id, fourth)

        assertEquals(owned, copies().getValue(owned.id))
        val replacement = copies().getValue(corrected.copyId!!)
        assertEquals(fourth.id, replacement.printingId)
        assertEquals(Condition.NM, replacement.condition)
        assertEquals("Signed at GP", replacement.notes)
    }

    @Test
    fun aFailedOffListCorrectionReshowsTheSavedOriginalForUndoOrRetry() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        session.choose(item.id, bolt)
        store.failNextCommit = IllegalStateException("disk full")

        session.answerOffList(OffListChoice.SEND_HOME)

        assertEquals(item.copy(error = "disk full"), session.state.value.items.single())
        assertEquals(item.copyId, copies().values.single().id)
        assertEquals(OffListChoice.SEND_HOME, session.state.value.offListChoice)
        session.undo(item.id)
        assertTrue(copies().isEmpty())
    }

    @Test
    fun choosingThePrintingAnItemAlreadyHasChangesNothing() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        assertEquals(item, session.choose(item.id, sol))
        assertEquals(1, store.commits)
    }

    @Test
    fun theFinishChipEditsTheCommittedCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        val foil = session.setFinish(item.id, Finish.FOIL)

        assertEquals(Finish.FOIL, foil.finish)
        assertEquals(Finish.FOIL, copies().getValue(item.copyId!!).finish)
        assertEquals(2, foil.batchIds.size)
        assertFailsWith<CollectionError.InvalidFinish> { session.setFinish(item.id, Finish.ETCHED) }
    }

    @Test
    fun moreOptionsEditTheCommittedCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        val edited = session.edit(item.id) { it.copy(language = Language("de"), flags = setOf(CopyFlag.SIGNED)) }

        assertEquals(Language("de"), edited.language)
        assertEquals(setOf(CopyFlag.SIGNED), copies().getValue(item.copyId!!).flags)
    }

    @Test
    fun moreOptionsAndTheFinishNeedACardFirst() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val unreadable = session.add(ScanReading.UNREADABLE)
        val unresolved = session.add(unsure(sol))

        assertFailsWith<CollectionError.InvalidOperation> { session.setFinish(unreadable.id, Finish.FOIL) }
        assertFailsWith<CollectionError.InvalidOperation> { session.edit(unresolved.id) { it.copy(notes = "x") } }
    }

    @Test
    fun anItemThatIsGoneIsReported() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        assertFailsWith<CollectionError.NotFound> { session.choose(TrayItemId("item-99"), sol) }
    }

    // --- Undo and discard --------------------------------------------------------------------------------------

    @Test
    fun undoingAnItemTakesTheCardOutWithAllItsEdits() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val kept = session.add(sure(bolt))
        val item = session.add(sure(sol))
        session.setFinish(item.id, Finish.FOIL)

        session.undo(item.id)

        assertEquals(listOf(kept.id), session.state.value.items.map { it.id })
        assertEquals(listOf(kept.copyId), copies().keys.toList())
    }

    @Test
    fun undoLastTakesTheNewestCommittedCardsAndSkipsThoseNeedingReview() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val first = session.add(sure(sol))
        session.add(sure(bolt))
        val review = session.add(unsure(sol))
        session.add(sure(sol))

        val undone = session.undoLast(2)

        assertEquals(2, undone)
        assertEquals(listOf(review.id, first.id), session.state.value.items.map { it.id })
        assertEquals(1, copies().size)
        assertEquals(1, session.undoLast(5))
        assertEquals(0, session.undoLast(1))
    }

    @Test
    fun anUndoBlockedByALaterChangeKeepsTheItem() = runTest {
        seed(ContainerCreated(binder))
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        // The user moved the card from another screen in the meantime.
        MoveCopies(ledger, ids)(listOf(item.copyId!!), binder.id)

        assertFailsWith<CollectionError.UndoConflict> { session.undo(item.id) }

        assertEquals(listOf(item), session.state.value.items)
        assertEquals(1, copies().size)
    }

    @Test
    fun aCorrectionBlockedByAnotherChangeLeavesAllOfTheOriginalBatchesStanding() = runTest {
        seed(ContainerCreated(binder))
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        MoveCopies(ledger, ids)(listOf(item.copyId!!), binder.id)
        val edited = session.setFinish(item.id, Finish.FOIL)

        // The finish edit can be undone; the scan itself can't, because the card has moved since.
        assertFailsWith<CollectionError.UndoConflict> { session.choose(item.id, bolt) }

        val now = session.state.value.items.single()
        assertEquals(edited.batchIds, now.batchIds)
        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(Finish.FOIL, copies().getValue(item.copyId!!).finish)
    }

    @Test
    fun aCardUndoneFromAnotherScreenCanStillBeClearedOrCorrected() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val cleared = session.add(sure(sol))
        val corrected = session.add(sure(sol))
        // The user undid both scans from History.
        ledger.undo(cleared.batchIds.single())
        ledger.undo(corrected.batchIds.single())
        assertTrue(copies().isEmpty())

        session.undo(cleared.id)
        val now = session.choose(corrected.id, bolt)

        assertEquals(listOf(corrected.id), session.state.value.items.map { it.id })
        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(bolt.id, copies().values.single().printingId)
    }

    @Test
    fun aScanUndoneAndRedoneElsewhereIsTakenOutByUndo() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        val undone = ledger.undo(item.batchIds.single())
        ledger.undo(undone.id)
        assertEquals(1, copies().size)

        session.undo(item.id)

        assertTrue(copies().isEmpty())
        assertTrue(session.state.value.items.isEmpty())
    }

    @Test
    fun aScanUndoneAndRedoneElsewhereIsReplacedWhenAnotherCardIsChosen() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        val undone = ledger.undo(item.batchIds.single())
        ledger.undo(undone.id)

        session.choose(item.id, bolt)

        assertEquals(listOf(bolt.id), copies().values.map { it.printingId })
        assertEquals(bolt.id, session.state.value.items.single().printing?.id)
    }

    @Test
    fun aCardRemovedFromAnotherScreenCanStillBeClearedOrCorrected() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val cleared = session.add(sure(sol))
        val corrected = session.add(sure(sol))
        RemoveCopies(ledger, ids)(listOf(cleared.copyId!!, corrected.copyId!!))

        session.undo(cleared.id)
        val now = session.choose(corrected.id, bolt)

        assertEquals(listOf(corrected.id), session.state.value.items.map { it.id })
        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(bolt.id, copies().values.single().printingId)
    }

    @Test
    fun aFailedLookupAfterTheCommitStillShowsTheCardAsCommitted() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(aCopy(1, printing = solOld, containerId = binder.id)))
        val failingCatalog = object : CatalogStore by catalog {
            override suspend fun printing(id: PrintingId): Printing? = throw IllegalStateException("database is locked")
        }
        val session = StartScanSession(ledger, failingCatalog, CommitScan(ledger, clock, ids), EditCopy(ledger), SequentialIds("item"))(deck.id, ScanIntent.ALREADY_LOGGED)

        val item = session.add(sure(sol))

        assertEquals(TrayStatus.MOVED, item.status)
        assertEquals(CopyId("copy-1"), item.copyId)
        assertEquals(1, item.batchIds.size)
        assertNull(item.error)
        assertEquals(1, copies().size)
        assertEquals(deck.id, copies().getValue(CopyId("copy-1")).containerId)

        session.undo(item.id)

        assertEquals(binder.id, copies().getValue(CopyId("copy-1")).containerId)
        assertTrue(session.state.value.items.isEmpty())
    }

    @Test
    fun aScanCancelledAfterItsCommitStillReachesTheTray() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(aCopy(1, printing = solOld, containerId = binder.id)))
        val gate = CompletableDeferred<Unit>()
        val slowCatalog = object : CatalogStore by catalog {
            override suspend fun printing(id: PrintingId): Printing? {
                gate.await()
                return catalog.printing(id)
            }
        }
        val session = StartScanSession(ledger, slowCatalog, CommitScan(ledger, clock, ids), EditCopy(ledger), SequentialIds("item"))(deck.id, ScanIntent.ALREADY_LOGGED)

        val scan = launch { session.add(sure(sol)) }
        runCurrent()
        scan.cancel()
        gate.complete(Unit)
        scan.join()

        val item = session.state.value.items.single()
        assertEquals(TrayStatus.MOVED, item.status)
        assertEquals(1, item.batchIds.size)
        assertEquals(1, copies().size)
        assertEquals(deck.id, copies().getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun aCardUndoneFromAnotherScreenIsCommittedAfreshWhenAnotherPrintingIsChosen() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        ledger.undo(item.batchIds.single())
        assertTrue(copies().isEmpty())

        val now = session.choose(item.id, solOld)

        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(solOld, now.printing)
        assertEquals(1, now.batchIds.size)
        assertEquals(solOld.id, copies().getValue(now.copyId!!).printingId)
        assertEquals(1, copies().size)
    }

    @Test
    fun aCardRemovedFromAnotherScreenIsCommittedAfreshWhenAnotherPrintingIsChosen() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        RemoveCopies(ledger, ids)(listOf(item.copyId!!))
        assertTrue(copies().isEmpty())

        val now = session.choose(item.id, solOld)

        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(1, now.batchIds.size)
        assertEquals(solOld.id, copies().getValue(now.copyId!!).printingId)
        assertEquals(1, copies().size)
    }

    @Test
    fun aCardUndoneFromAnotherScreenIsCommittedAfreshWhenTheSamePrintingIsChosen() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        ledger.undo(item.batchIds.single())

        val now = session.choose(item.id, sol)

        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(1, now.batchIds.size)
        assertEquals(sol.id, copies().getValue(now.copyId!!).printingId)
        assertEquals(1, copies().size)
    }

    @Test
    fun anItemTheTrayCanNoLongerUndoCanBeForgotten() = runTest {
        seed(ContainerCreated(binder))
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        MoveCopies(ledger, ids)(listOf(item.copyId!!), binder.id)
        assertFailsWith<CollectionError.UndoConflict> { session.undo(item.id) }

        session.forget(item.id)

        assertTrue(session.state.value.items.isEmpty())
        assertEquals(binder.id, copies().getValue(item.copyId!!).containerId)
    }

    @Test
    fun discardingDropsAnItemThatWasNeverCommitted() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val review = session.add(unsure(sol))
        val committed = session.add(sure(sol))

        session.discard(review.id)

        assertEquals(listOf(committed.id), session.state.value.items.map { it.id })
        assertFailsWith<CollectionError.InvalidOperation> { session.discard(committed.id) }
        // And the other way round: a card that was never committed has nothing to undo.
        val anotherReview = session.add(unsure(sol))
        assertFailsWith<CollectionError.InvalidOperation> { session.undo(anotherReview.id) }
    }

    // --- Decks -------------------------------------------------------------------------------------------------

    @Test
    fun aDeckWithoutAListTakesEveryCardWithoutAsking() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck))
        val session = start(deck.id, ScanIntent.NEW_CARDS)

        val item = session.add(sure(sol))

        assertEquals(TrayStatus.ADDED, item.status)
        assertEquals(deck.id, item.containerId)
        assertFalse(session.state.value.asksAboutOffListCards)
        assertEquals(OffListChoice.ADD_TO_MAIN, session.state.value.offListChoice)
    }

    @Test
    fun aDeckWithAListAsksOnceAboutCardsThatAreNotOnIt() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)

        val onList = session.add(sure(sol))
        val offList = session.add(sure(bolt))
        val alsoOffList = session.add(sure(sol)) // the list wants one Sol Ring, and it has it now

        assertEquals(TrayStatus.ADDED, onList.status)
        assertEquals(TrayStatus.NOT_ON_LIST, offList.status)
        assertEquals(TrayStatus.NOT_ON_LIST, alsoOffList.status)
        assertTrue(session.state.value.asksAboutOffListCards)
        assertEquals(1, copies().size)

        session.answerOffList(OffListChoice.SEND_HOME)

        val items = session.state.value.items
        assertFalse(session.state.value.asksAboutOffListCards)
        assertEquals(listOf(TrayStatus.ADDED, TrayStatus.ADDED, TrayStatus.ADDED), items.map { it.status })
        assertEquals(listOf(binder.id, binder.id, deck.id), items.map { it.containerId })
        // Committed oldest first, so the history reads in scan order.
        assertEquals(listOf("Scan Sol Ring", "Scan Lightning Bolt"), ledger.history().take(2).map { it.label })

        // The answer holds for the rest of the session.
        assertEquals(binder.id, session.add(sure(bolt)).containerId)
    }

    @Test
    fun aSecondOffListAnswerDoesNotChangeWhereLaterCardsGo() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)
        session.add(sure(bolt))

        session.answerOffList(OffListChoice.SEND_HOME)
        session.answerOffList(OffListChoice.ADD_TO_MAIN)
        val later = session.add(sure(bolt))

        assertEquals(binder.id, later.containerId)
        assertEquals(OffListChoice.SEND_HOME, session.state.value.offListChoice)
    }

    @Test
    fun hidingTheFirstCopyFromTheTrayDoesNotLetItStandForASecondCard() = runTest {
        val owned = aCopy(1, printing = bolt, containerId = binder.id)
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)), CopyAdded(owned))
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        session.answerOffList(OffListChoice.SEND_HOME)
        val first = session.add(sure(bolt))
        assertEquals(TrayStatus.ALREADY_THERE, first.status)

        session.forget(first.id)
        val second = session.add(sure(bolt))

        assertEquals(TrayStatus.ADDED_AS_NEW, second.status)
        assertEquals(2, copies().size)
        assertEquals(owned, copies()[owned.id])
    }

    @Test
    fun cardsNotOnTheListCanJoinTheMainZoneInstead() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)
        session.add(sure(bolt))

        session.answerOffList(OffListChoice.ADD_TO_MAIN)

        assertEquals(deck.id, session.state.value.items.single().containerId)
        assertEquals(2, ledger.current().slotsOf(deck.id).size)
    }

    @Test
    fun aCardWaitingForTheAnswerCanBeCorrectedOrDiscarded() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)
        val waiting = session.add(sure(bolt))
        val other = session.add(sure(bolt))

        // It was a Sol Ring after all, which is on the list.
        val corrected = session.choose(waiting.id, sol)
        session.discard(other.id)

        assertEquals(TrayStatus.ADDED, corrected.status)
        assertEquals(deck.id, corrected.containerId)
        assertFalse(session.state.value.asksAboutOffListCards)
    }

    @Test
    fun alreadyLoggedMovesTheCopyAndTheTrayShowsThatCopy() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(aCopy(1, printing = solOld, containerId = binder.id)))
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)

        val moved = session.add(sure(sol, language = Language("ja")))
        val addedAsNew = session.add(sure(bolt))

        assertEquals(TrayStatus.MOVED, moved.status)
        assertEquals(CopyId("copy-1"), moved.copyId)
        // The copy that was found is the older printing, in English: that is what the tray shows.
        assertEquals(solOld, moved.printing)
        assertEquals(Language.ENGLISH, moved.language)
        assertEquals(TrayStatus.ADDED_AS_NEW, addedAsNew.status)
        assertEquals(2, copies().size)
    }

    @Test
    fun correctingAMovedCardPutsItBackAndMovesTheRightOne() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = bolt, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))

        val corrected = session.choose(item.id, bolt)

        assertEquals(TrayStatus.MOVED, corrected.status)
        assertEquals(CopyId("copy-2"), corrected.copyId)
        assertEquals(binder.id, copies().getValue(CopyId("copy-1")).containerId)
        assertEquals(deck.id, copies().getValue(CopyId("copy-2")).containerId)
    }

    @Test
    fun correctingAMovedCardDoesNotCarryTheMovedCopysDetailsOver() = runTest {
        val existing = aCopy(1, printing = sol, containerId = binder.id, finish = Finish.FOIL)
            .copy(language = Language("ja"), condition = Condition.LP, notes = "An unrelated copy")
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(existing),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))
        assertEquals(Language("ja"), item.language)

        // It was a Lightning Bolt, which isn't logged: the new copy takes nothing from the Sol Ring that was moved.
        val corrected = session.choose(item.id, bolt)

        assertEquals(TrayStatus.ADDED_AS_NEW, corrected.status)
        val created = copies().getValue(corrected.copyId!!)
        assertEquals(Language.ENGLISH, created.language)
        assertEquals(bolt.defaultFinish(), created.finish)
        assertEquals(Condition.NM, created.condition)
        assertEquals("", created.notes)
        assertEquals(existing, copies().getValue(existing.id))
    }

    @Test
    fun aSessionPickedUpAgainMovesTheCopiesStillToCome() = runTest {
        val forest = aPrinting(9, name = "Forest", oracle = 9)
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            *(1..4).map { SlotAdded(aSlot(it, deck.id, forest.oracleId)) }.toTypedArray(),
            *(1..4).map { CopyAdded(aCopy(it, printing = forest, containerId = binder.id)) }.toTypedArray(),
        )
        val first = start(deck.id, ScanIntent.ALREADY_LOGGED)
        first.add(sure(forest))
        first.add(sure(forest))

        // The screen was left, or the app killed: the tray is gone. The two Forests still in the pile are scanned.
        val second = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val rest = listOf(second.add(sure(forest)), second.add(sure(forest)))

        assertEquals(listOf(TrayStatus.MOVED, TrayStatus.MOVED), rest.map { it.status })
        assertEquals(4, ledger.current().copiesIn(deck.id).size)
        assertTrue(ledger.current().slotsOf(deck.id).none { it.isMissing })
        assertEquals(4, copies().size)
    }

    @Test
    fun aDeckWithNoListCanAlsoBePickedUpAgain() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = sol, containerId = binder.id)),
        )
        start(deck.id, ScanIntent.ALREADY_LOGGED).add(sure(sol))

        val item = start(deck.id, ScanIntent.ALREADY_LOGGED).add(sure(sol))

        assertEquals(TrayStatus.MOVED, item.status)
        assertEquals(2, ledger.current().copiesIn(deck.id).size)
    }

    @Test
    fun twoCardsSentToTheDecksHomeAreTwoDifferentCopies() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            SlotAdded(aSlot(1, deck.id, sol.oracleId)),
            CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        session.answerOffList(OffListChoice.SEND_HOME)

        val items = listOf(session.add(sure(bolt)), session.add(sure(bolt)))

        // The first is the copy already in the binder; the second can't be that copy too.
        assertEquals(listOf(TrayStatus.ALREADY_THERE, TrayStatus.ADDED_AS_NEW), items.map { it.status })
        assertEquals(2, items.map { it.copyId }.distinct().size)
        assertEquals(2, ledger.current().copiesIn(binder.id).size)
    }

    @Test
    fun twoCopiesOfACardInOnePileAreTwoDifferentCopies() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = sol, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)

        val items = listOf(session.add(sure(sol)), session.add(sure(sol)), session.add(sure(sol)))

        assertEquals(listOf(TrayStatus.MOVED, TrayStatus.MOVED, TrayStatus.ADDED_AS_NEW), items.map { it.status })
        assertEquals(3, items.map { it.copyId }.distinct().size)
        assertEquals(3, ledger.current().copiesIn(deck.id).size)
    }

    @Test
    fun aCardAlreadyInPlaceIsListedAndUndoingItOnlyRemovesTheItem() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            SlotAdded(aSlot(1, deck.id, sol.oracleId)),
            CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        session.answerOffList(OffListChoice.SEND_HOME)
        val commitsBefore = store.commits

        val item = session.add(sure(bolt))

        assertEquals(TrayStatus.ALREADY_THERE, item.status)
        assertEquals(binder.id, item.containerId)
        assertTrue(item.batchIds.isEmpty())

        session.undo(item.id)

        assertTrue(session.state.value.items.isEmpty())
        assertEquals(commitsBefore, store.commits)
    }
}
