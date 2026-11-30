package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.SqlDriver
import okio.Path

/** Opens collection databases, creating them or migrating them to the current schema as needed. */
interface CollectionDriverFactory {
    /** The app's own `collection.db`. */
    fun open(): SqlDriver

    /**
     * A collection database in a file of its own: a backup's, extracted to [path] (spec §9). A file with an older
     * schema is migrated in place, which is how a restore reads old backups.
     */
    fun open(path: Path): SqlDriver
}
