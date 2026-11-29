package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.testing.CollectionHarness
import dev.edulpn.cardscanner.testing.collectionActions
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The same random action sequences as the domain properties, against SQLite: the tables always match the ledger. */
class SqlCollectionPropertiesTest {
    private val sequences = Arb.list(collectionActions, 1..30)

    @Test
    fun theDatabaseAlwaysMatchesTheLedger() = runTest {
        checkAll(60, sequences) { actions ->
            val database = inMemoryCollectionDatabase()
            val harness = CollectionHarness(SqlCollectionStore(database, Dispatchers.Unconfined))
            actions.forEach { action ->
                harness.run(action)
                assertEquals(harness.ledger.current(), SqlCollectionStore(database, Dispatchers.Unconfined).load(), "after $action")
            }
        }
    }

    @Test
    fun undoAndRedoRoundTripThroughTheDatabase() = runTest {
        checkAll(60, sequences) { actions ->
            val database = inMemoryCollectionDatabase()
            val harness = CollectionHarness(SqlCollectionStore(database, Dispatchers.Unconfined))
            actions.forEach { action ->
                val before = harness.ledger.current()
                val batch = harness.run(action) ?: return@forEach
                val after = harness.ledger.current()
                val undo = harness.ledger.undo(batch.id)
                assertEquals(before, SqlCollectionStore(database, Dispatchers.Unconfined).load(), "undo after $action")
                harness.ledger.undo(undo.id)
                assertEquals(after, SqlCollectionStore(database, Dispatchers.Unconfined).load(), "redo after $action")
            }
        }
    }
}
