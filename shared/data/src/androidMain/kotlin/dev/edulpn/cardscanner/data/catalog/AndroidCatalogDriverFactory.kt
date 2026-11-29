package dev.edulpn.cardscanner.data.catalog

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import okio.Path

/** Opens catalog files by absolute path. Android accepts absolute paths as database names. */
class AndroidCatalogDriverFactory(private val context: Context) : CatalogDriverFactory {
    override fun open(path: Path): SqlDriver = AndroidSqliteDriver(CatalogDatabase.Schema, context, path.toString())
}
