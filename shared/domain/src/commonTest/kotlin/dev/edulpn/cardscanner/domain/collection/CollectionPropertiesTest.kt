package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.testing.CollectionHarness
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.collectionActions
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The §11.2 domain properties over random sequences of user actions. */
class CollectionPropertiesTest {
    private val sequences = Arb.list(collectionActions, 1..40)

    @Test
    fun theInvariantsHoldAfterEveryAction() = runTest {
        checkAll(200, sequences) { actions ->
            val harness = CollectionHarness()
            actions.forEach { action ->
                harness.run(action)
                val state = harness.ledger.current()
                state.checkInvariants() // a copy is in one existing container and fills at most one slot, of its own deck
                harness.assertFinishesLegal(state)
                assertEquals((harness.store as InMemoryCollectionStore).state, state, "stored and published state differ after $action")
            }
        }
    }

    @Test
    fun quantitiesAlwaysEqualTheNumberOfCopies() = runTest {
        checkAll(100, sequences) { actions ->
            val harness = CollectionHarness()
            actions.forEach { harness.run(it) }
            val state = harness.ledger.current()
            state.containers.keys.forEach { container ->
                val copies = state.copiesIn(container)
                assertEquals(copies.size, state.quantitiesIn(container).values.sum())
                copies.groupBy { it.oracleId }.forEach { (oracle, same) -> assertEquals(same.size, state.quantitiesIn(container)[oracle]) }
            }
        }
    }

    @Test
    fun undoingABatchRestoresTheExactPreviousStateAndRedoingRestoresTheNext() = runTest {
        checkAll(200, sequences) { actions ->
            val harness = CollectionHarness()
            actions.forEach { action ->
                val before = harness.ledger.current()
                val batch = harness.run(action) ?: return@forEach
                val after = harness.ledger.current()

                val undo = harness.ledger.undo(batch.id)
                assertEquals(before, harness.ledger.current(), "undo of ${batch.label} after $action")
                harness.ledger.undo(undo.id)
                assertEquals(after, harness.ledger.current(), "redo of ${batch.label} after $action")
            }
        }
    }
}
