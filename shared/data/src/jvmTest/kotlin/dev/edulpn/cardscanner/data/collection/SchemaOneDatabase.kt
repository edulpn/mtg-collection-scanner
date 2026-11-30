package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.testing.testUuid
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/** The committed snapshot of schema 1: what `collection.db` looked like before the first migration. */
private val SCHEMA_ONE_SNAPSHOT = "src/commonMain/collectionSqldelight/databases/1.db".toPath()

/**
 * Writes a schema-1 `collection.db` to [path], as an M1 build of the app left it: a folder "Binder" (`folder-1`)
 * holding one copy (`copy-1`) of printing 1; a deck "Pile" (`deck-1`) homed in the binder, whose one slot (`slot-1`)
 * is filled by a second copy (`copy-2`, of printing 2); the two batches (`old-batch-1`, `old-batch-2`) that made
 * them, with their events in the change log's JSON; and a Scryfall migration checkpoint.
 */
fun writeSchemaOneDatabase(path: Path) {
    FileSystem.SYSTEM.copy(SCHEMA_ONE_SNAPSHOT, path)
    // Opened without a schema, so nothing is created or migrated here.
    JdbcSqliteDriver("jdbc:sqlite:$path").use { driver ->
        // The snapshot carries no version; the app's driver stamped 1 on every database it created.
        driver.execute(null, "PRAGMA user_version = 1", 0)
        driver.execute(null, "INSERT INTO container VALUES ('folder-1', 'FOLDER', 'Binder', NULL, NULL, NULL, '2026-11-01T10:00:00Z')", 0)
        driver.execute(
            null,
            "INSERT INTO card_copy VALUES ('copy-1', '${testUuid(1)}', '${testUuid(100_001)}', 'NONFOIL', 'NM', 'de', 'folder-1', NULL, " +
                "NULL, NULL, NULL, '', '', '2026-11-02T10:00:00Z')",
            0,
        )
        driver.execute(null, "INSERT INTO container VALUES ('deck-1', 'DECK', 'Pile', NULL, 'COMMANDER', 'folder-1', '2026-11-03T10:00:00Z')", 0)
        driver.execute(
            null,
            "INSERT INTO card_copy VALUES ('copy-2', '${testUuid(2)}', '${testUuid(100_002)}', 'NONFOIL', 'NM', 'en', 'deck-1', 'folder-1', " +
                "NULL, NULL, NULL, '', '', '2026-11-03T10:00:00Z')",
            0,
        )
        driver.execute(null, "INSERT INTO deck_slot VALUES ('slot-1', 'deck-1', 'MAIN', '${testUuid(100_002)}', NULL, 'copy-2')", 0)

        val binder = """{"id":"folder-1","kind":"FOLDER","name":"Binder","createdAt":"2026-11-01T10:00:00Z"}"""
        val pile = """{"id":"deck-1","kind":"DECK","name":"Pile","format":"COMMANDER","homeId":"folder-1","createdAt":"2026-11-03T10:00:00Z"}"""
        val first = """{"id":"copy-1","printingId":"${testUuid(1)}","oracleId":"${testUuid(100_001)}","finish":"NONFOIL","condition":"NM","language":"de",""" +
            """"containerId":"folder-1","createdAt":"2026-11-02T10:00:00Z"}"""
        val second = """{"id":"copy-2","printingId":"${testUuid(2)}","oracleId":"${testUuid(100_002)}","finish":"NONFOIL","condition":"NM","language":"en",""" +
            """"containerId":"deck-1","originId":"folder-1","createdAt":"2026-11-03T10:00:00Z"}"""
        val slot = """{"id":"slot-1","deckId":"deck-1","zone":"MAIN","oracleId":"${testUuid(100_002)}"}"""
        driver.execute(null, "INSERT INTO batch (id, label, created_at) VALUES ('old-batch-1', 'Add binder', '2026-11-02T10:00:00Z')", 0)
        listOf("""{"type":"container_created","container":$binder}""", """{"type":"copy_added","copy":$first}""").forEachIndexed { position, payload ->
            driver.execute(null, "INSERT INTO batch_event VALUES ('old-batch-1', $position, '$payload')", 0)
        }
        driver.execute(null, "INSERT INTO batch (id, label, created_at) VALUES ('old-batch-2', 'Fill deck', '2026-11-03T10:00:00Z')", 0)
        listOf(
            """{"type":"container_created","container":$pile}""",
            """{"type":"copy_added","copy":$second}""",
            """{"type":"slot_added","slot":$slot}""",
            """{"type":"slot_filled","slotId":"slot-1","copyId":"copy-2"}""",
        ).forEachIndexed { position, payload ->
            driver.execute(null, "INSERT INTO batch_event VALUES ('old-batch-2', $position, '$payload')", 0)
        }
        driver.execute(null, "INSERT INTO collection_meta VALUES ('scryfall_migration_last_id', 'migration-7')", 0)
    }
}
