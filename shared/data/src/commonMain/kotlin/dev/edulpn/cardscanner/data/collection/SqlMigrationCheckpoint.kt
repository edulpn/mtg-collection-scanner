package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

class SqlMigrationCheckpoint(
    private val database: CollectionDatabase,
    private val io: CoroutineDispatcher,
) : MigrationCheckpoint {
    override suspend fun lastAppliedId(): String? = withContext(io) {
        database.collectionQueries.metaValue(KEY).executeAsOneOrNull()
    }

    override suspend fun setLastAppliedId(id: String) {
        withContext(io) { database.collectionQueries.putMeta(KEY, id) }
    }

    private companion object {
        const val KEY = "scryfall_migration_last_id"
    }
}
