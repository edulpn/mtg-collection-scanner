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
 * holding one copy (`copy-1`) of printing 1, and a Scryfall migration checkpoint.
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
        driver.execute(null, "INSERT INTO collection_meta VALUES ('scryfall_migration_last_id', 'migration-7')", 0)
    }
}
