package dev.edulpn.cardscanner.features.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilExactlyOneExists
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.deck.DeckScreen
import dev.edulpn.cardscanner.features.deck.DeckViewModel
import dev.edulpn.cardscanner.features.deck.FillMissingScreen
import dev.edulpn.cardscanner.features.deck.FillMissingViewModel
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DeckFillAndDismantleUiTest {
    private val sol = aPrinting(1, name = "Sol Ring").withoutImages()
    private val bolt = aPrinting(2, name = "Lightning Bolt").withoutImages()
    private val app = TestCollection(listOf(sol, bolt))
    private val deck = aDeck(1, name = "Atraxa")

    @Test
    fun fillMissingSuggestsOwnedCopiesAndFillsTheDeck() = runComposeUiTest {
        runBlocking {
            app.seed(ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = bolt)))
            app.slots.addMissing(deck.id, sol.oracleId)
            app.slots.addMissing(deck.id, bolt.oracleId)
        }
        val viewModel = FillMissingViewModel(deck.id, app.ledger, app.fillMissing, app.lookup)
        var done = false
        setContent { TestHost { FillMissingScreen(viewModel, onDone = { done = true }, onBack = {}) } }

        waitUntilExactlyOneExists(hasText("Fill 2 cards"))
        onNodeWithTag("fill").performClick()

        waitUntil(timeoutMillis = 5_000) { done }
        val state = runBlocking { app.state() }
        assertTrue(state.slotsOf(deck.id).none { it.isMissing })
        assertEquals(emptyList(), state.copiesIn(ContainerId.UNSORTED))
    }

    @Test
    fun dismantleSendsEveryCardBackAndKeepsTheListAsMissing() = runComposeUiTest {
        runBlocking {
            app.seed(ContainerCreated(deck))
            app.addCopies(deck.id, listOf(AddCopies.Request(sol, Finish.NONFOIL), AddCopies.Request(bolt, Finish.NONFOIL)))
        }
        val viewModel = DeckViewModel(
            deck.id, app.ledger, app.lookup, app.checkDeck, app.containers, app.slots, app.moveCopies, app.returnToOrigin, app.dismantle,
        )
        setContent {
            TestHost {
                DeckScreen(viewModel, onOpenCard = {}, onAddCards = {}, onScan = {}, onFillMissing = {}, onOpenHistory = {}, onBack = {})
            }
        }

        waitUntilExactlyOneExists(hasText("Sol Ring"))
        onNodeWithTag("deck-menu").performClick()
        waitUntilExactlyOneExists(hasTestTag("menu-dismantle"))
        onNodeWithTag("menu-dismantle").performClick()
        waitUntilExactlyOneExists(hasTestTag("confirm"))
        onNodeWithTag("confirm").performClick()

        waitUntil(timeoutMillis = 5_000) { app.ledger.state.value?.copiesIn(deck.id)?.isEmpty() == true }
        val state = runBlocking { app.state() }
        assertEquals(2, state.copiesIn(ContainerId.UNSORTED).size) // created in the deck, so its home is their origin
        assertEquals(2, state.slotsOf(deck.id).count { it.isMissing })
        waitUntilAtLeastOneExists(hasText("Missing"))
    }
}
