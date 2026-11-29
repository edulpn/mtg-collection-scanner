package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import java.util.Properties

/** A fresh `collection.db` in memory, created with the real schema. */
fun inMemoryCollectionDatabase(): CollectionDatabase =
    CollectionDatabase(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), CollectionDatabase.Schema))
