package dev.edulpn.cardscanner.features.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.features.collection.ContainerScreen
import dev.edulpn.cardscanner.features.collection.ContainerViewModel
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class MoveAndReturnUiTest {
    private val sol = aPrinting(1, name = "Sol Ring").withoutImages()
    private val app = TestCollection(listOf(sol))
    private val binder = aFolder(1, name = "Binder")

    private fun viewModel(id: ContainerId) = ContainerViewModel(
        id, app.ledger, app.lookup, app.needsAttention, app.containers, app.moveCopies, app.returnToOrigin, app.removeCopies,
    )

    @Test
    fun aLongPressSelectsACardAndTheMoveSheetMovesEveryCopyOfIt() = runComposeUiTest {
        runBlocking { app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = sol))) }
        val home = viewModel(ContainerId.UNSORTED)
        setContent {
            TestHost {
                ContainerScreen(
                    home,
                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {}, onScan = {},
                    onOpenHistory = {}, onOpenSettings = {}, onOpenNeedsAttention = {}, onBack = null,
                )
            }
        }

        waitUntilExactlyOneExists(hasText("Sol Ring"))
        onNodeWithText("Sol Ring").performTouchInput { longClick() }
        waitUntilExactlyOneExists(hasText("Move"))
        onNodeWithText("Move").performClick()
        waitUntilExactlyOneExists(hasTestTag("move-to-${binder.id.value}"))
        onNodeWithTag("move-to-${binder.id.value}").performClick()

        waitUntil(timeoutMillis = 5_000) { app.ledger.state.value?.copiesIn(binder.id)?.size == 2 }
        waitUntilDoesNotExist(hasText("Sol Ring"))
    }

    @Test
    fun returnSendsTheSelectedCardsBackWhereTheyCameFrom() = runComposeUiTest {
        runBlocking {
            app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)))
            app.moveCopies(listOf(CopyId("copy-1")), binder.id)
        }
        val inBinder = viewModel(binder.id)
        setContent {
            TestHost {
                ContainerScreen(
                    inBinder,
                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {}, onScan = {},
                    onOpenHistory = {}, onOpenSettings = {}, onOpenNeedsAttention = {}, onBack = {},
                )
            }
        }

        waitUntilExactlyOneExists(hasText("Sol Ring"))
        onNodeWithText("Sol Ring").performTouchInput { longClick() }
        waitUntilExactlyOneExists(hasText("Return"))
        onNodeWithText("Return").performClick()

        waitUntil(timeoutMillis = 5_000) {
            app.ledger.state.value?.copies?.get(CopyId("copy-1"))?.containerId == ContainerId.UNSORTED
        }
    }
}
