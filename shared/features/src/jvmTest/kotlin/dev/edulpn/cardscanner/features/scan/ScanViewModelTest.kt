package dev.edulpn.cardscanner.features.scan

import androidx.lifecycle.ViewModelStore
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.OffListChoice
import dev.edulpn.cardscanner.domain.scan.ScanCandidate
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.domain.scan.TrayStatus
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeCardCapture
import dev.edulpn.cardscanner.testing.FakeCardSearchRepository
import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ScanViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, setCode = "c21", collectorNumber = "263", finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val solOld = aPrinting(2, name = "Sol Ring", oracle = 1, setCode = "c13", collectorNumber = "259", releasedAt = "2013-11-01")
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, setCode = "clb", collectorNumber = "187")
    private val app = TestCollection(listOf(sol, solOld, bolt))
    private val deck = aDeck(1, name = "Atraxa")
    private val camera = FakeCardCapture()
    private val search = FakeCardSearchRepository()
    private val localizedStore = InMemoryLocalizedPrintingStore()
    private val localizedSource = FakeLocalizedPrintingSource()
    private var scopeClosed = false

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(
        target: ContainerId = ContainerId.UNSORTED,
        intent: ScanIntent = ScanIntent.NEW_CARDS,
        localized: LocalizedPrintingStore = localizedStore,
    ) = ScanViewModel(
        targetId = target,
        intent = intent,
        startScanSession = app.startScanSession,
        capture = camera,
        ledger = app.ledger,
        catalog = app.catalog,
        search = search,
        localizedPrintings = localized,
        resolveLocalizedPrintings = ResolveLocalizedPrintings(app.ledger, app.catalog, localizedStore, localizedSource, app.clock),
        sessionScope = AutoCloseable { scopeClosed = true },
    )

    private fun sure(printing: Printing, language: Language? = Language.ENGLISH) =
        ScanReading(listOf(ScanCandidate(printing, 1.0)), 1.0, language, autoAccept = true)

    private fun unsure(vararg printings: Printing) =
        ScanReading(printings.mapIndexed { i, p -> ScanCandidate(p, 0.6 - i * 0.1) }, 0.6, Language.ENGLISH, autoAccept = false)

    private fun loaded(vm: ScanViewModel): ScanState = assertIs<ViewState.Loaded<ScanState>>(vm.state.value).value

    private fun TestScope.started(target: ContainerId = ContainerId.UNSORTED, intent: ScanIntent = ScanIntent.NEW_CARDS): ScanViewModel =
        viewModel(target, intent).also { advanceUntilIdle() }

    private fun TestScope.scan(vm: ScanViewModel, reading: ScanReading) {
        camera.next(reading)
        vm.capture()
        advanceUntilIdle()
    }

    @Test
    fun aSureCardGoesStraightIntoTheTarget() = runTest(dispatcher) {
        val vm = started()

        scan(vm, sure(sol))

        val card = loaded(vm).cards.single()
        assertEquals("Sol Ring", card.name)
        assertEquals(TrayStatus.ADDED, card.item.status)
        assertEquals(sol.thumbnailUrl, card.image)
        assertEquals(listOf(sol.id), app.state().copiesIn(ContainerId.UNSORTED).map { it.printingId })
        assertEquals(1, loaded(vm).committed)
        assertFalse(loaded(vm).capturing)
    }

    @Test
    fun anUnsureCardWaitsUntilTheUserPicksIt() = runTest(dispatcher) {
        val vm = started()

        scan(vm, unsure(bolt, sol))

        val waiting = loaded(vm).cards.single()
        assertEquals(TrayStatus.NEEDS_REVIEW, waiting.item.status)
        assertEquals(1, loaded(vm).needsReview)
        assertTrue(app.state().copies.isEmpty())

        vm.choose(waiting.item.id, sol)
        advanceUntilIdle()

        assertEquals(TrayStatus.ADDED, loaded(vm).cards.single().item.status)
        assertEquals(listOf(sol.id), app.state().copies.values.map { it.printingId })
    }

    @Test
    fun aCardNothingCouldBeReadFromShowsItsPhoto() = runTest(dispatcher) {
        val vm = started()

        scan(vm, ScanReading.UNREADABLE)

        val card = loaded(vm).cards.single()
        assertEquals(ScanViewModel.UNKNOWN_CARD_NAME, card.name)
        assertEquals("photo-1", card.image)
        assertEquals(TrayStatus.NEEDS_REVIEW, card.item.status)
    }

    @Test
    fun aCardThatNeedsReviewKeepsItsPhotoBesideTheGuessUntilItIsIn() = runTest(dispatcher) {
        val vm = started()

        scan(vm, unsure(bolt, sol))
        val waiting = loaded(vm).cards.single()
        assertEquals(bolt.thumbnailUrl, waiting.image)
        assertEquals("photo-1", photoBesideTheGuess(waiting))

        vm.choose(waiting.item.id, bolt)
        advanceUntilIdle()
        assertNull(photoBesideTheGuess(loaded(vm).cards.single()))

        scan(vm, ScanReading.UNREADABLE)
        val unknown = loaded(vm).cards.first()
        assertEquals("photo-2", unknown.image)
        assertNull(photoBesideTheGuess(unknown))
    }

    @Test
    fun aCameraFailureIsAMessageAndScanningGoesOn() = runTest(dispatcher) {
        val vm = started()
        camera.failure = CaptureFailed("The camera isn't ready yet.")

        vm.capture()
        advanceUntilIdle()

        assertEquals("The camera isn't ready yet.", loaded(vm).message)
        assertFalse(loaded(vm).capturing)
        assertTrue(loaded(vm).cards.isEmpty())

        vm.messageShown()
        scan(vm, sure(sol))
        assertNull(loaded(vm).message)
        assertEquals(1, loaded(vm).cards.size)
    }

    @Test
    fun aSecondPressWhileCapturingScansTheCardOnce() = runTest(dispatcher) {
        val vm = started()
        camera.gate = CompletableDeferred()
        camera.next(sure(sol))

        vm.capture()
        advanceUntilIdle()
        assertTrue(loaded(vm).capturing)
        vm.capture()
        advanceUntilIdle()
        camera.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, camera.captures)
        assertEquals(1, loaded(vm).cards.size)
    }

    @Test
    fun theFinishChipCyclesThroughThePrintingsFinishes() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id

        vm.cycleFinish(id)
        advanceUntilIdle()
        assertEquals(Finish.FOIL, loaded(vm).cards.single().item.finish)
        assertEquals(Finish.FOIL, app.state().copies.values.single().finish)

        vm.cycleFinish(id)
        advanceUntilIdle()
        assertEquals(Finish.NONFOIL, loaded(vm).cards.single().item.finish)
    }

    @Test
    fun aPrintingWithOneFinishKeepsIt() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(bolt))
        val commits = app.store.commits

        vm.cycleFinish(loaded(vm).cards.single().item.id)
        advanceUntilIdle()

        assertEquals(commits, app.store.commits)
    }

    @Test
    fun theSheetOffersTheCardsPrintingsAndChoosingOneChangesTheCopy() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id

        vm.open(id)
        advanceUntilIdle()

        val open = loaded(vm).open!!
        assertEquals(listOf(sol.id, solOld.id), open.printings.map { it.id })
        assertEquals(sol.id, open.copy?.printingId)

        vm.choose(id, solOld)
        advanceUntilIdle()

        assertNull(loaded(vm).open)
        assertEquals(solOld.id, app.state().copies.values.single().printingId)
        assertEquals(1, app.state().copies.size)
    }

    @Test
    fun aSheetClosedWhileItLoadsStaysClosed() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))

        vm.open(loaded(vm).cards.single().item.id)
        vm.close()
        advanceUntilIdle()

        assertNull(loaded(vm).open)
    }

    @Test
    fun takingOutAnotherCardLeavesTheOpenSheetOpen() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        scan(vm, sure(bolt))
        val (boltId, solId) = loaded(vm).cards.map { it.item.id }
        vm.open(solId)
        advanceUntilIdle()

        vm.remove(boltId)
        advanceUntilIdle()

        assertEquals(solId, loaded(vm).open?.card?.item?.id)
        assertEquals(listOf(solId), loaded(vm).cards.map { it.item.id })
    }

    @Test
    fun wrongCardSearchesNamesAndTheResultReplacesTheCard() = runTest(dispatcher) {
        search.results = { query -> if (query == "bolt") listOf(CardSearchResult(bolt.oracleId, bolt, 1.0)) else emptyList() }
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id
        vm.open(id)
        advanceUntilIdle()

        vm.search("bolt")
        advanceUntilIdle()
        assertEquals("bolt", loaded(vm).open!!.query)
        assertEquals(listOf(bolt.id), loaded(vm).open!!.results.map { it.printing.id })

        vm.choose(id, bolt)
        advanceUntilIdle()

        assertEquals(listOf(bolt.id), app.state().copies.values.map { it.printingId })
        assertEquals("Lightning Bolt", loaded(vm).cards.single().name)
    }

    @Test
    fun removingACommittedCardTakesItBackOutAndAnUncommittedOneIsJustDropped() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        scan(vm, unsure(bolt))
        val (waiting, added) = loaded(vm).cards

        vm.remove(added.item.id)
        advanceUntilIdle()
        assertTrue(app.state().copies.isEmpty())
        assertEquals(listOf(waiting.item.id), loaded(vm).cards.map { it.item.id })

        vm.remove(waiting.item.id)
        advanceUntilIdle()
        assertTrue(loaded(vm).cards.isEmpty())
    }

    @Test
    fun aCardChangedElsewhereCanStillBeTakenOutOfTheTray() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id
        val copy = app.state().copies.values.single()
        app.editCopy(copy.id, sol) { it.copy(notes = "signed at the prerelease") }

        vm.remove(id)
        advanceUntilIdle()
        assertTrue(loaded(vm).message!!.startsWith("Can't undo this"))
        assertEquals(1, loaded(vm).cards.size)

        vm.forget(id)
        advanceUntilIdle()
        assertTrue(loaded(vm).cards.isEmpty())
        assertEquals(1, app.state().copies.size)
    }

    @Test
    fun undoLastTakesTheNewestCardsBackOut() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        scan(vm, sure(bolt))
        scan(vm, sure(sol))

        vm.undoLast(2)
        advanceUntilIdle()

        assertEquals(listOf(sol.id), app.state().copies.values.map { it.printingId })
        assertEquals(1, loaded(vm).cards.size)
        assertEquals("Took 2 cards back out.", loaded(vm).message)
    }

    @Test
    fun aCardThatIsNotOnTheDecksListAsksOnce() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = started(deck.id)

        scan(vm, sure(bolt))
        assertTrue(loaded(vm).asksAboutOffListCards)
        assertEquals(TrayStatus.NOT_ON_LIST, loaded(vm).cards.single().item.status)

        vm.answerOffList(OffListChoice.SEND_HOME)
        advanceUntilIdle()

        assertFalse(loaded(vm).asksAboutOffListCards)
        assertEquals(ContainerId.UNSORTED, app.state().copies.values.single().containerId)

        scan(vm, sure(bolt))
        assertFalse(loaded(vm).asksAboutOffListCards)
        assertEquals(2, app.state().copiesIn(ContainerId.UNSORTED).size)
    }

    @Test
    fun aCardInAnotherLanguageThatWaitedForTheAnswerGetsItsPrintedNameToo() = runTest(dispatcher) {
        localizedSource.cards = mapOf(
            "clb/187/de" to LocalizedPrinting.Details(PrintingId(testUuid(900)), "Blitzschlag", "https://img.test/small-de.jpg", "https://img.test/de.jpg"),
        )
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = started(deck.id)
        scan(vm, sure(bolt, language = Language("de")))
        assertEquals(emptyList(), localizedSource.requests)

        vm.answerOffList(OffListChoice.SEND_HOME)
        advanceUntilIdle()

        assertEquals("Blitzschlag", loaded(vm).cards.single().name)
    }

    @Test
    fun localizedNamesThatCannotBeReadDoNotStopTheSession() = runTest(dispatcher) {
        val broken = object : LocalizedPrintingStore by localizedStore {
            override suspend fun all(): List<LocalizedPrinting> = throw IllegalStateException("disk")
        }
        val vm = viewModel(localized = broken).also { advanceUntilIdle() }

        scan(vm, sure(sol))

        assertEquals(TrayStatus.ADDED, loaded(vm).cards.single().item.status)
    }

    @Test
    fun aCardInAnotherLanguageGetsItsPrintedNameRightAfterTheScan() = runTest(dispatcher) {
        localizedSource.cards = mapOf(
            "clb/187/de" to LocalizedPrinting.Details(PrintingId(testUuid(900)), "Blitzschlag", "https://img.test/small-de.jpg", "https://img.test/de.jpg"),
        )
        val vm = started()

        scan(vm, sure(bolt, language = Language("de")))

        val card = loaded(vm).cards.single()
        assertEquals("Blitzschlag", card.name)
        assertEquals("https://img.test/small-de.jpg", card.image)
        assertEquals(Language("de"), app.state().copies.values.single().language)
        assertEquals(listOf("clb/187/de"), localizedSource.requests)
    }

    @Test
    fun aLocalizedLookupThatFailsLeavesTheCatalogName() = runTest(dispatcher) {
        localizedSource.failOn = "clb/187/de" to IllegalStateException("offline")
        val vm = started()

        scan(vm, sure(bolt, language = Language("de")))

        assertEquals("Lightning Bolt", loaded(vm).cards.single().name)
        assertNull(loaded(vm).message)
    }

    @Test
    fun moreOptionsChangesTheCopy() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id

        vm.edit(id, CopyDetails(Condition.LP, Language("ja"), pricePaid = null, acquiredOn = "2026-11-30", notes = "from Ana", flags = setOf(CopyFlag.SIGNED)))
        advanceUntilIdle()

        val copy = app.state().copies.values.single()
        assertEquals(Condition.LP, copy.condition)
        assertEquals(Language("ja"), copy.language)
        assertEquals("2026-11-30", copy.acquiredOn)
        assertEquals("from Ana", copy.notes)
        assertEquals(setOf(CopyFlag.SIGNED), copy.flags)
        assertEquals(Language("ja"), loaded(vm).cards.single().item.language)
        assertEquals(listOf("c21/263/ja"), localizedSource.requests)
    }

    @Test
    fun theCameraStatusReachesTheScreen() = runTest(dispatcher) {
        camera.camera.value = CameraStatus.Starting
        val vm = started()
        assertEquals(CameraStatus.Starting, loaded(vm).camera)

        camera.camera.value = CameraStatus.Unavailable("Another app is using the camera.")
        advanceUntilIdle()

        assertEquals(CameraStatus.Unavailable("Another app is using the camera."), loaded(vm).camera)
    }

    @Test
    fun recognitionIsMadeReadyWhenTheSessionStarts() = runTest(dispatcher) {
        started()

        assertTrue(camera.prepared)
    }

    @Test
    fun aPinchZoomsTheCamera() = runTest(dispatcher) {
        started().zoomBy(1.5f)

        assertEquals(listOf(1.5), camera.zooms)
    }

    @Test
    fun aTargetThatIsGoneIsAnErrorAndAlreadyLoggedNeedsADeck() = runTest(dispatcher) {
        assertIs<ViewState.Error>(started(ContainerId("nowhere")).state.value)
        assertIs<ViewState.Error>(started(ContainerId.UNSORTED, ScanIntent.ALREADY_LOGGED).state.value)
    }

    @Test
    fun leavingTheScreenClosesTheSessionScope() = runTest(dispatcher) {
        val store = ViewModelStore()
        store.put("scan", started())

        store.clear()

        assertTrue(scopeClosed)
    }
}
