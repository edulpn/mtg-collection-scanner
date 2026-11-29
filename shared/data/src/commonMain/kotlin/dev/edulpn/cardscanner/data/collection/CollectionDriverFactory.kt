package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.SqlDriver

/** Opens `collection.db`, creating it with the schema on first use. */
fun interface CollectionDriverFactory {
    fun open(): SqlDriver
}
