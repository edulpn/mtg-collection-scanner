package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta

/** Writes into a candidate catalog. Never used on the installed catalog. */
class CatalogWriter(private val database: CatalogDatabase) {
    private val queries = database.catalogQueries

    fun insert(rows: List<CatalogRow>) = database.transaction {
        rows.forEach { row ->
            queries.insertPrinting(row.toPrintingRow())
            row.toFaceRows().forEach(queries::insertFace)
            row.names.forEach { queries.insertName(row.printing.oracleId.value, it) }
        }
    }

    fun insertSets(sets: List<SetDto>) = database.transaction {
        sets.filterNot { it.digital }.forEach {
            queries.insertSet(it.code.lowercase(), it.name, it.setType, it.releasedAt, it.parentSetCode?.lowercase(), it.iconSvgUri)
        }
    }

    /** Written last: a catalog without a schema version is treated as incomplete and discarded. */
    fun writeMeta(meta: CatalogMeta) = database.transaction {
        queries.putMeta(MetaKeys.BULK_UPDATED_AT, meta.bulkUpdatedAt.toString())
        meta.gameplayHash?.let { queries.putMeta(MetaKeys.GAMEPLAY_HASH, it) }
        queries.putMeta(MetaKeys.PRINTING_COUNT, meta.printingCount.toString())
        queries.putMeta(MetaKeys.SCHEMA_VERSION, CATALOG_SCHEMA_VERSION.toString())
    }
}
