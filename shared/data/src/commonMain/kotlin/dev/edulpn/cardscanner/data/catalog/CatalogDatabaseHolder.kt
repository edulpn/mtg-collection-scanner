package dev.edulpn.cardscanner.data.catalog

import app.cash.sqldelight.db.SqlDriver
import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path

fun interface CatalogDriverFactory {
    /** Opens (creating if needed) the catalog database at [path]. */
    fun open(path: Path): SqlDriver
}

/**
 * Owns the connection to the installed catalog. Reads and swaps are serialised, so a swap never
 * closes a connection mid-query. [version] increases on every swap, which tells caches to rebuild.
 */
class CatalogDatabaseHolder(
    private val files: CatalogFiles,
    private val driverFactory: CatalogDriverFactory,
) {
    private val mutex = Mutex()
    private var driver: SqlDriver? = null
    private var database: CatalogDatabase? = null
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    /** Runs [block] against the installed catalog, or returns null when none is installed. */
    suspend fun <T> read(block: (CatalogDatabase) -> T): T? = mutex.withLock { openIfPresent()?.let(block) }

    /** Replaces the installed catalog with [candidate], a closed and validated database file. */
    suspend fun swapIn(candidate: Path) {
        mutex.withLock {
            closeCurrent()
            files.deleteSidecars(files.current)
            files.deleteSidecars(candidate)
            files.fileSystem.atomicMove(candidate, files.current)
            _version.value += 1
        }
    }

    private fun openIfPresent(): CatalogDatabase? {
        database?.let { return it }
        if (!files.fileSystem.exists(files.current)) return null

        var opened: SqlDriver? = null
        val schema = try {
            opened = driverFactory.open(files.current)
            CatalogDatabase(opened).catalogQueries.metaValue(MetaKeys.SCHEMA_VERSION).executeAsOneOrNull()?.toIntOrNull()
        } catch (_: Exception) {
            null // Unreadable or corrupt: treat it like a missing catalog so the app downloads a fresh one.
        }
        if (opened == null || schema != CATALOG_SCHEMA_VERSION) {
            runCatching { opened?.close() }
            files.deleteWithSidecars(files.current)
            return null
        }
        val candidate = CatalogDatabase(opened)
        driver = opened
        database = candidate
        return candidate
    }

    private fun closeCurrent() {
        driver?.close()
        driver = null
        database = null
    }
}

internal object MetaKeys {
    const val BULK_UPDATED_AT = "bulk_updated_at"
    const val GAMEPLAY_HASH = "gameplay_hash"
    const val SCHEMA_VERSION = "schema_version"
    const val PRINTING_COUNT = "printing_count"
}
