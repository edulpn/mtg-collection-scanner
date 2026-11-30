@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogQueries
import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SqlCatalogStore(
    private val holder: CatalogDatabaseHolder,
    private val io: CoroutineDispatcher,
) : CatalogStore {

    override suspend fun meta(): CatalogMeta? = withContext(io) {
        holder.read { readMeta(it.catalogQueries) }
    }

    override suspend fun printing(id: PrintingId): Printing? = withContext(io) {
        holder.read { it.catalogQueries.printingById(id.value).executeAsOneOrNull()?.toDomain() }
    }

    override suspend fun printings(ids: Collection<PrintingId>): Map<PrintingId, Printing> = withContext(io) {
        if (ids.isEmpty()) return@withContext emptyMap()
        holder.read { db ->
            ids.map { it.value }.distinct().chunked(MAX_IDS_PER_QUERY).flatMap { chunk ->
                db.catalogQueries.printingsByIds(chunk).executeAsList().map { it.toDomain() }
            }.associateBy { it.id }
        }.orEmpty()
    }

    override suspend fun printingsOf(oracleId: OracleId): List<Printing> = withContext(io) {
        holder.read { db -> db.catalogQueries.printingsByOracle(oracleId.value).executeAsList().map { it.toDomain() } }.orEmpty()
    }

    override suspend fun allNames(): List<CardName> = withContext(io) {
        holder.read { db ->
            db.catalogQueries.allNames { oracleId, name -> CardName(OracleId(oracleId), name) }.executeAsList()
        }.orEmpty()
    }

    override suspend fun printingAt(setCode: SetCode, collectorNumber: CollectorNumber): Printing? = withContext(io) {
        holder.read { it.catalogQueries.printingAt(setCode.value, collectorNumber.value).executeAsOneOrNull()?.toDomain() }
    }

    override suspend fun setCodes(): Set<SetCode> = withContext(io) {
        holder.read { db -> db.catalogQueries.setCodes().executeAsList().map(SetCode::of).toSet() }.orEmpty()
    }

    private fun readMeta(queries: CatalogQueries): CatalogMeta? {
        val bulk = queries.metaValue(MetaKeys.BULK_UPDATED_AT).executeAsOneOrNull() ?: return null
        return CatalogMeta(
            bulkUpdatedAt = Instant.parse(bulk),
            gameplayHash = queries.metaValue(MetaKeys.GAMEPLAY_HASH).executeAsOneOrNull(),
            printingCount = queries.metaValue(MetaKeys.PRINTING_COUNT).executeAsOneOrNull()?.toLongOrNull() ?: 0,
        )
    }

    private companion object {
        /** SQLite before 3.32 (Android 11 ships 3.28) allows 999 bound variables per statement. */
        const val MAX_IDS_PER_QUERY = 500
    }
}
