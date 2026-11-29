package dev.edulpn.cardscanner.data.catalog

import okio.FileSystem
import okio.Path

/** Bump when Catalog.sq changes: an installed catalog with another version is discarded and re-downloaded. */
const val CATALOG_SCHEMA_VERSION = 1

class CatalogFiles(val fileSystem: FileSystem, val directory: Path) {
    val current: Path get() = directory / "catalog.db"
    val next: Path get() = directory / "catalog_next.db"
    val download: Path get() = directory / "default_cards.jsonl.gz"

    fun prepare() {
        fileSystem.createDirectories(directory)
        deleteTemporaries()
    }

    fun deleteTemporaries() {
        deleteWithSidecars(next)
        fileSystem.delete(download, mustExist = false)
    }

    /** Deletes a database file and its `-wal`, `-shm` and `-journal` companions. */
    fun deleteWithSidecars(database: Path) {
        fileSystem.delete(database, mustExist = false)
        deleteSidecars(database)
    }

    fun deleteSidecars(database: Path) {
        val parent = database.parent ?: return
        SIDECAR_SUFFIXES.forEach { fileSystem.delete(parent / (database.name + it), mustExist = false) }
    }

    private companion object {
        val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
    }
}
