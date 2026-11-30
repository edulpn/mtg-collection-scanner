package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import okio.Path
import java.util.Properties

/** Collection databases for JVM tests: the app's own in memory, others as real files. */
class JdbcCollectionDriverFactory : CollectionDriverFactory {
    override fun open(): SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), CollectionDatabase.Schema)

    override fun open(path: Path): SqlDriver = JdbcSqliteDriver("jdbc:sqlite:$path", Properties(), CollectionDatabase.Schema)
}
