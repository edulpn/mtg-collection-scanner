@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.ScryfallFixtures
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.GzipSink
import okio.Path
import okio.buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CatalogBuilderTest {
    private val fs = FileSystem.SYSTEM
    private val files = CatalogFiles(fs, newTempDirectory())
    private val json = scryfallJson()
    private val bulkUpdatedAt = Instant.parse("2026-11-29T10:06:25.324Z")
    private val sets = listOf(SetDto(code = "c21", name = "Commander 2021", setType = "commander"))

    private fun builder(validation: CatalogValidation = CatalogValidation(minPrintings = 2, requiredNames = setOf("Sol Ring"))) =
        CatalogBuilder(fs, JdbcCatalogDriverFactory(), ScryfallCardMapper(json), json, validation)

    private fun writeGzip(path: Path, lines: List<String>) {
        GzipSink(fs.sink(path)).buffer().use { it.writeUtf8(lines.joinToString("\n", postfix = "\n")) }
    }

    @Test
    fun buildsFromGzippedJsonLines() = runTest {
        files.prepare()
        writeGzip(files.download, ScryfallFixtures.ALL_LINES + "")
        val progress = mutableListOf<Long>()

        val meta = builder().build(files.download, files.next, sets, bulkUpdatedAt, "sha256:abc") { progress += it }

        assertEquals(3, meta.printingCount)
        assertEquals("sha256:abc", meta.gameplayHash)
        assertEquals(3L, progress.last())

        val holder = CatalogDatabaseHolder(files, JdbcCatalogDriverFactory())
        holder.swapIn(files.next)
        val store = SqlCatalogStore(holder, Dispatchers.Unconfined)
        assertEquals(meta, store.meta())
        assertEquals("Sol Ring", store.printing(PrintingId(ScryfallFixtures.SOL_RING_ID))?.name)
        assertTrue(store.allNames().any { it.name == "Insectile Aberration" })
    }

    @Test
    fun acceptsUncompressedFilesToo() {
        files.prepare()
        fs.write(files.download) { writeUtf8(ScryfallFixtures.ALL_LINES.joinToString("\n")) }
        assertEquals(3, builder().build(files.download, files.next, sets, bulkUpdatedAt, null) {}.printingCount)
    }

    @Test
    fun skipsLinesThatDoNotParse() {
        files.prepare()
        writeGzip(files.download, ScryfallFixtures.ALL_LINES + """{"object":"card","id":42}""")
        assertEquals(3, builder().build(files.download, files.next, sets, bulkUpdatedAt, null) {}.printingCount)
    }

    @Test
    fun failsValidationWhenRequiredCardsAreMissing() {
        files.prepare()
        writeGzip(files.download, ScryfallFixtures.ALL_LINES)
        val strict = builder(CatalogValidation(minPrintings = 2, requiredNames = setOf("Sol Ring", "Lightning Bolt")))
        val error = assertFailsWith<CatalogError.ValidationFailed> {
            strict.build(files.download, files.next, sets, bulkUpdatedAt, null) {}
        }
        assertTrue(error.message!!.contains("Lightning Bolt"))
    }

    @Test
    fun failsValidationWhenTooSmall() {
        files.prepare()
        writeGzip(files.download, listOf(ScryfallFixtures.SOL_RING))
        assertFailsWith<CatalogError.ValidationFailed> {
            builder().build(files.download, files.next, sets, bulkUpdatedAt, null) {}
        }
    }
}
