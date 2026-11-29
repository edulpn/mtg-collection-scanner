package dev.edulpn.cardscanner.data.catalog

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import okio.Path
import java.util.Properties

class JdbcCatalogDriverFactory : CatalogDriverFactory {
    override fun open(path: Path): SqlDriver = JdbcSqliteDriver("jdbc:sqlite:$path", Properties(), CatalogDatabase.Schema)
}
