package dev.edulpn.cardscanner.features.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.ScanCandidate
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.features.ui.TestHost
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.withoutImages
import dev.edulpn.cardscanner.testing.FakeCardCapture
import dev.edulpn.cardscanner.testing.FakeCardSearchRepository
import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeCameraHost(private var access: Boolean) : CameraHost {
    var requests = 0
        private set

    override fun hasCameraAccess() = access

    override fun requestCameraAccess(onResult: (Boolean) -> Unit) {
        requests++
        onResult(access)
    }

    override fun openAppSettings() = Unit

    @Composable
    override fun Viewfinder(modifier: Modifier) {
        Box(modifier)
    }
}

@OptIn(ExperimentalTestApi::class)
class ScanUiTest {
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, setCode = "c21", collectorNumber = "263", finishes = setOf(Finish.NONFOIL, Finish.FOIL))
        .withoutImages()
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, setCode = "clb", collectorNumber = "187").withoutImages()
    private val app = TestCollection(listOf(sol, bolt))
    private val camera = FakeCardCapture()

    private fun viewModel(target: ContainerId = ContainerId.UNSORTED, intent: ScanIntent = ScanIntent.NEW_CARDS): ScanViewModel {
        val localized = InMemoryLocalizedPrintingStore()
        return ScanViewModel(
            targetId = target,
            intent = intent,
            startScanSession = app.startScanSession,
            capture = camera,
            ledger = app.ledger,
            catalog = app.catalog,
            search = FakeCardSearchRepository(),
            localizedPrintings = localized,
            resolveLocalizedPrintings = ResolveLocalizedPrintings(app.ledger, app.catalog, localized, FakeLocalizedPrintingSource(), app.clock),
            sessionScope = AutoCloseable {},
        )
    }

    private fun sure(printing: Printing) = ScanReading(listOf(ScanCandidate(printing, 1.0)), 1.0, Language.ENGLISH, autoAccept = true)

    private fun unsure(vararg printings: Printing) =
        ScanReading(printings.mapIndexed { i, p -> ScanCandidate(p, 0.6 - i * 0.1) }, 0.6, Language.ENGLISH, autoAccept = false)

    private fun cards(vm: ScanViewModel): List<TrayCard> = ((vm.state.value as? ViewState.Loaded)?.value)?.cards.orEmpty()

    private val aTrayCard = SemanticsMatcher("is a tray card") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("tray-") == true
    }

    private fun androidx.compose.ui.test.ComposeUiTest.show(vm: ScanViewModel, host: CameraHost = FakeCameraHost(true), onDone: () -> Unit = {}) {
        setContent {
            TestHost {
                CompositionLocalProvider(LocalCameraHost provides host) { ScanScreen(vm, onDone) }
            }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.scan() {
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("shutter").fetchSemanticsNode() }.isSuccess }
        onNodeWithTag("shutter").performClick()
    }

    @Test
    fun aSureScanLandsInTheTrayAsAddedAndTheCopyIsInTheCollection() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol))
        show(vm)

        scan()

        waitUntilAtLeastOneExists(hasText("Added"), timeoutMillis = 5_000)
        waitUntilAtLeastOneExists(aTrayCard, timeoutMillis = 5_000)
        assertEquals(listOf(sol.id), runBlocking { app.state() }.copies.values.map { it.printingId })
        waitUntilAtLeastOneExists(hasText("1 card"), timeoutMillis = 5_000)
    }

    @Test
    fun anUnsureScanNeedsReviewAndTheOtherCandidateFixesIt() = runComposeUiTest {
        val vm = viewModel()
        camera.next(unsure(bolt, sol))
        show(vm)

        scan()
        waitUntilAtLeastOneExists(hasText("Needs review"), timeoutMillis = 5_000)
        assertTrue(runBlocking { app.state() }.copies.isEmpty())

        onNode(aTrayCard).performClick()
        waitUntilExactlyOneExists(hasTestTag("candidate-${sol.id.value}"), timeoutMillis = 5_000)
        onNodeWithTag("candidate-${sol.id.value}").performScrollTo().performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copies.values.map { it.printingId } == listOf(sol.id) }
        waitUntilDoesNotExist(hasTestTag("candidate-${sol.id.value}"), timeoutMillis = 5_000)
        waitUntilAtLeastOneExists(hasText("Added"), timeoutMillis = 5_000)
    }

    @Test
    fun aHeldVolumeKeyScansOneCardAndTheNextPressScansAnother() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt), sure(sol))
        show(vm)
        waitUntilExactlyOneExists(hasTestTag("shutter"), timeoutMillis = 5_000)

        onRoot().performKeyInput {
            keyDown(Key.VolumeDown)
            advanceEventTime(2_000) // the key repeats while it is held
            keyUp(Key.VolumeDown)
        }
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 }
        waitForIdle()
        assertEquals(1, camera.captures)

        onRoot().performKeyInput { pressKey(Key.VolumeUp) }
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 2 }
        assertEquals(2, camera.captures)
    }

    @Test
    fun twoKeysPressedTogetherScanOneCard() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt), sure(sol))
        show(vm)
        waitUntilExactlyOneExists(hasTestTag("shutter"), timeoutMillis = 5_000)

        onRoot().performKeyInput {
            keyDown(Key.VolumeDown)
            keyDown(Key.VolumeUp)
            keyUp(Key.VolumeDown)
            advanceEventTime(2_000) // the second key repeats on its own now
            keyUp(Key.VolumeUp)
        }
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 }
        waitForIdle()

        // The second key's press landed while the first card was being read, and its repeats are no presses.
        assertEquals(1, camera.captures)
    }

    @Test
    fun aKeyDownTheHostCallsARepeatScansNothing() = runComposeUiTest {
        val vm = viewModel()
        show(vm, object : CameraHost by FakeCameraHost(true) {
            override fun isKeyRepeat(event: androidx.compose.ui.input.key.KeyEvent) = true
        })
        waitUntilExactlyOneExists(hasTestTag("shutter"), timeoutMillis = 5_000)

        onRoot().performKeyInput { pressKey(Key.VolumeDown) }
        waitForIdle()

        assertEquals(0, camera.captures)
    }

    @Test
    fun aCaptureThatFailsWhileLeavingKeepsTheScreenAndSaysWhy() = runComposeUiTest {
        var left = 0
        val vm = viewModel()
        val reading = CompletableDeferred<Unit>()
        camera.gate = reading
        camera.failure = CaptureFailed("The camera couldn't take the picture. Try again.")
        show(vm, onDone = { left++ })

        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        reading.complete(Unit)

        waitUntil(timeoutMillis = 5_000) { (vm.state.value as? ViewState.Loaded)?.value?.capturing == false }
        waitForIdle()
        assertEquals(0, left)
        assertTrue(cards(vm).isEmpty())
        assertEquals("The camera couldn't take the picture. Try again.", (vm.state.value as ViewState.Loaded).value.message)

        // A message that was showing before Done was tapped doesn't keep the screen: the next capture succeeds.
        val next = CompletableDeferred<Unit>()
        camera.gate = next
        camera.next(sure(sol))
        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        next.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { left == 1 }
    }

    @Test
    fun leavingWhileACardIsBeingReadWaitsForIt() = runComposeUiTest {
        var left = 0
        val vm = viewModel()
        val reading = CompletableDeferred<Unit>()
        camera.gate = reading
        camera.next(sure(sol), unsure(bolt))
        show(vm, onDone = { left++ })

        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        waitForIdle()
        assertEquals(0, left) // the card isn't in the tray yet

        reading.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { left == 1 }
        assertEquals(listOf(sol.id), runBlocking { app.state() }.copies.values.map { it.printingId })

        // A card that turns out to need review asks, like any other that waits.
        val second = CompletableDeferred<Unit>()
        camera.gate = second
        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        second.complete(Unit)
        waitUntilExactlyOneExists(hasText("Leave these cards?"), timeoutMillis = 5_000)
        assertEquals(1, left)
    }

    @Test
    fun doneInTheSameFrameAsTheShutterWaitsForReview() = runComposeUiTest {
        var left = 0
        val vm = viewModel()
        val reading = CompletableDeferred<Unit>()
        camera.gate = reading
        camera.next(unsure(bolt))
        show(vm, onDone = { left++ })
        waitUntilExactlyOneExists(hasTestTag("shutter"), timeoutMillis = 5_000)
        val shutter = onNodeWithTag("shutter").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val done = onNodeWithTag("scan-done").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

        // Dispatch both callbacks before composition can observe the capture starting.
        runOnUiThread {
            shutter()
            done()
        }
        runOnIdle { assertEquals(0, left) }

        reading.complete(Unit)
        waitUntilExactlyOneExists(hasText("Leave these cards?"), timeoutMillis = 5_000)
        onNodeWithTag("confirm").performClick()
        runOnIdle { assertEquals(1, left) }
    }

    @Test
    fun aVolumeKeyDoesNotScanWithoutCameraAccess() = runComposeUiTest {
        val vm = viewModel()
        show(vm, FakeCameraHost(false))
        waitUntilExactlyOneExists(hasTestTag("allow-camera"), timeoutMillis = 5_000)

        onRoot().performKeyInput { pressKey(Key.VolumeDown) }
        waitForIdle()

        assertEquals(0, camera.captures)
    }

    @Test
    fun theFinishChipCyclesTheFinish() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol))
        show(vm)
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).singleOrNull()?.item?.finish != null }
        val id = cards(vm).single().item.id.value

        onNodeWithTag("finish-$id").performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copies.values.single().finish == Finish.FOIL }
        waitUntilAtLeastOneExists(hasText("Foil"), timeoutMillis = 5_000)
    }

    @Test
    fun savingANoteKeepsTheCopysEuroPrice() = runComposeUiTest {
        val vm = viewModel()
        val price = Money(1250, Currency.EUR)
        camera.next(sure(sol))
        show(vm)
        scan()
        waitUntilAtLeastOneExists(hasText("Added"), timeoutMillis = 5_000)
        runBlocking {
            val copy = app.state().copies.values.single()
            app.editCopy(copy.id, sol) { it.copy(pricePaid = price) }
        }

        onNode(aTrayCard).performClick()
        waitUntilExactlyOneExists(hasTestTag("more-options"), timeoutMillis = 5_000)
        onNodeWithTag("more-options").performScrollTo().performClick()
        waitUntilExactlyOneExists(hasTestTag("notes"), timeoutMillis = 5_000)
        onNodeWithTag("notes").performScrollTo().performTextInput("From a trade")
        onNodeWithTag("confirm").performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copies.values.single().notes == "From a trade" }
        assertEquals(price, runBlocking { app.state() }.copies.values.single().pricePaid)
    }

    @Test
    fun switchingCardsClosesThePreviousCopysOptions() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt))
        show(vm)
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 && !(vm.state.value as ViewState.Loaded).value.capturing }
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 2 && !(vm.state.value as ViewState.Loaded).value.capturing }
        val (boltItem, solItem) = cards(vm).map { it.item.id }
        runOnUiThread { vm.open(solItem) }
        waitUntilExactlyOneExists(hasTestTag("more-options"), timeoutMillis = 5_000)
        onNodeWithTag("more-options").performScrollTo().performClick()
        waitUntilExactlyOneExists(hasTestTag("notes"), timeoutMillis = 5_000)
        onNodeWithTag("notes").performScrollTo().performTextInput("Sol Ring only")

        runOnUiThread { vm.open(boltItem) }

        waitUntil(timeoutMillis = 5_000) { (vm.state.value as ViewState.Loaded).value.open?.card?.item?.id == boltItem }
        waitForIdle()
        onNodeWithTag("notes").assertDoesNotExist()
        assertTrue(runBlocking { app.state() }.copies.values.all { it.notes.isEmpty() })
    }

    @Test
    fun undoLastTakesTheCommittedCardsBackOut() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt))
        show(vm)
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 && !(vm.state.value as ViewState.Loaded).value.capturing }
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 2 && !(vm.state.value as ViewState.Loaded).value.capturing }

        onNodeWithTag("undo-last").performClick()
        waitUntilExactlyOneExists(hasTestTag("undo-1"), timeoutMillis = 5_000)
        onNodeWithTag("undo-1").performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copies.size == 1 }
        assertEquals(listOf(sol.id), runBlocking { app.state() }.copies.values.map { it.printingId })
    }

    @Test
    fun repeatingOneUndoLastChoiceBeforeRecompositionUndoesOnlyOnce() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt))
        show(vm)
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 && !(vm.state.value as ViewState.Loaded).value.capturing }
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 2 && !(vm.state.value as ViewState.Loaded).value.capturing }
        onNodeWithTag("undo-last").performClick()
        waitUntilExactlyOneExists(hasTestTag("undo-1"), timeoutMillis = 5_000)
        val undo = onNodeWithTag("undo-1").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

        runOnUiThread {
            undo()
            undo()
        }

        waitUntil(timeoutMillis = 5_000) { cards(vm).size < 2 }
        waitForIdle()
        assertEquals(listOf(sol.id), runBlocking { app.state() }.copies.values.map { it.printingId })
    }

    @Test
    fun aCardOffTheDecksListAsksAndSendingItHomeAnswersForTheSession() = runComposeUiTest {
        val deck = aDeck(1, name = "Atraxa")
        runBlocking {
            app.seed(ContainerCreated(deck))
            app.slots.addMissing(deck.id, sol.oracleId)
        }
        val vm = viewModel(deck.id)
        camera.next(sure(bolt))
        show(vm)

        scan()

        waitUntilExactlyOneExists(hasText("Not on this deck's list"), timeoutMillis = 5_000)
        onNodeWithTag("off-list-home").performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copiesIn(ContainerId.UNSORTED).size == 1 }
        waitUntilDoesNotExist(hasText("Not on this deck's list"), timeoutMillis = 5_000)
    }

    @Test
    fun withoutCameraAccessTheScreenSaysSoAndOffersTheCamera() = runComposeUiTest {
        val host = FakeCameraHost(access = false)
        show(viewModel(), host)

        waitUntilExactlyOneExists(hasText("Card Scanner needs the camera to scan cards."), timeoutMillis = 5_000)
        waitUntilExactlyOneExists(hasTestTag("allow-camera"), timeoutMillis = 5_000)
        onNodeWithTag("shutter").assertIsNotEnabled()
        assertEquals(1, host.requests)

        onNodeWithTag("allow-camera").performClick()
        assertEquals(2, host.requests)
        assertEquals(0, camera.captures)
    }

    @Test
    fun doneAsksBeforeDroppingACardThatWaitsAndLeavesAtOnceOtherwise() = runComposeUiTest {
        var left = 0
        val vm = viewModel()
        camera.next(unsure(bolt))
        show(vm, onDone = { left++ })

        onNodeWithTag("scan-done").performClick()
        assertEquals(1, left) // nothing waits

        scan()
        waitUntilAtLeastOneExists(hasText("Needs review"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        waitUntilExactlyOneExists(hasText("Leave these cards?"), timeoutMillis = 5_000)
        assertEquals(1, left)
        waitUntilAtLeastOneExists(hasText("1 card still needs review. It isn't in the collection, and leaving drops it."))

        onNodeWithTag("confirm").performClick()
        assertEquals(2, left)
    }
}
