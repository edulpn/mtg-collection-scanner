package dev.edulpn.cardscanner.data.collection

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase

class AndroidCollectionDriverFactory(private val context: Context) : CollectionDriverFactory {
    override fun open(): SqlDriver = AndroidSqliteDriver(CollectionDatabase.Schema, context, DATABASE_NAME)

    private companion object {
        const val DATABASE_NAME = "collection.db"
    }
}
