package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CardMigrationSource
import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint

/** Returns [migrations] after the given id, oldest first, like the real source. */
class FakeMigrationSource(var migrations: List<CardMigration> = emptyList()) : CardMigrationSource {
    var lastRequestedAfter: String? = "never called"
        private set

    override suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration> {
        lastRequestedAfter = lastAppliedId
        val start = migrations.indexOfFirst { it.id == lastAppliedId } + 1
        return migrations.drop(start)
    }
}

class FakeMigrationCheckpoint(var lastId: String? = null) : MigrationCheckpoint {
    override suspend fun lastAppliedId(): String? = lastId
    override suspend fun setLastAppliedId(id: String) {
        lastId = id
    }
}
