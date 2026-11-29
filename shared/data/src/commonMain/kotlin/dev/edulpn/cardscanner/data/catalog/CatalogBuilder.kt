@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.data.scryfall.ScryfallCardDto
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import okio.FileSystem
import okio.GzipSource
import okio.Path
import okio.buffer
import okio.use
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Streams a default_cards JSON Lines file (gzipped or plain) into a new catalog database at `target`. */
class CatalogBuilder(
    private val fileSystem: FileSystem,
    private val driverFactory: CatalogDriverFactory,
    private val mapper: ScryfallCardMapper,
    private val json: Json,
    private val validation: CatalogValidation,
) {
    fun build(
        source: Path,
        target: Path,
        sets: List<SetDto>,
        bulkUpdatedAt: Instant,
        gameplayHash: String?,
        onProgress: (printingsWritten: Long) -> Unit,
    ): CatalogMeta {
        fileSystem.delete(target, mustExist = false)
        val driver = driverFactory.open(target)
        try {
            val database = CatalogDatabase(driver)
            val writer = CatalogWriter(database)
            writer.insertSets(sets)

            var written = 0L
            val batch = ArrayList<CatalogRow>(BATCH_SIZE)
            fun flush() {
                if (batch.isEmpty()) return
                writer.insert(batch)
                written += batch.size
                batch.clear()
                onProgress(written)
            }

            openLines(source).use { lines ->
                while (true) {
                    val line = lines.readUtf8Line() ?: break
                    if (line.isBlank()) continue
                    val card = try {
                        json.decodeFromString(ScryfallCardDto.serializer(), line)
                    } catch (_: SerializationException) {
                        continue
                    } catch (_: IllegalArgumentException) {
                        continue
                    }
                    (mapper.map(card) as? ScryfallCardMapper.Result.Mapped)?.let { batch += it.row }
                    if (batch.size == BATCH_SIZE) flush()
                }
            }
            flush()

            validation.check(database)
            val meta = CatalogMeta(bulkUpdatedAt, gameplayHash, written)
            writer.writeMeta(meta)
            return meta
        } finally {
            driver.close()
        }
    }

    private fun openLines(path: Path): BufferedSource {
        val gzipped = fileSystem.read(path) { request(2) && rangeEquals(0, GZIP_MAGIC) }
        val raw = fileSystem.source(path)
        return (if (gzipped) GzipSource(raw) else raw).buffer()
    }

    private companion object {
        const val BATCH_SIZE = 1_000
        val GZIP_MAGIC = "1f8b".decodeHex()
    }
}
