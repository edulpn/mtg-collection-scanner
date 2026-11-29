@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.ScryfallFixtures
import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.FileSystem
import okio.GzipSink
import okio.buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class ScryfallCatalogInstallerTest {
    private val fs = FileSystem.SYSTEM
    private val files = CatalogFiles(fs, newTempDirectory())
    private val json = scryfallJson()
    private val holder = CatalogDatabaseHolder(files, JdbcCatalogDriverFactory())
    private val store = SqlCatalogStore(holder, Dispatchers.Unconfined)
    private var bulkLines = ScryfallFixtures.ALL_LINES

    private fun gzip(lines: List<String>): ByteArray {
        val buffer = Buffer()
        GzipSink(buffer).buffer().use { it.writeUtf8(lines.joinToString("\n")) }
        return buffer.readByteArray()
    }

    private val engine = MockEngine { request ->
        when (request.url.host) {
            "data.scryfall.io" -> respond(gzip(bulkLines), HttpStatusCode.OK)
            else -> respond("""{"object":"list","has_more":false,"data":[]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
    }

    private fun installer() = ScryfallCatalogInstaller(
        client = ScryfallClient(scryfallHttpClient(engine, "test", json), RateLimiter()),
        builder = CatalogBuilder(fs, JdbcCatalogDriverFactory(), ScryfallCardMapper(json), json, CatalogValidation(2, setOf("Sol Ring"))),
        files = files,
        holder = holder,
        io = Dispatchers.Unconfined,
    )

    private fun download(uri: String = "https://data.scryfall.io/default-cards/x.jsonl.gz") = CatalogAction.Download(
        downloadUri = uri,
        bulkUpdatedAt = Instant.parse("2026-11-29T10:06:25.324Z"),
        gameplayHash = "sha256:abc",
        compressedSizeBytes = null,
        reason = CatalogAction.Download.Reason.MISSING,
    )

    @Test
    fun installsAndCleansUp() = runTest {
        val progress = mutableListOf<InstallProgress>()
        val meta = installer().install(download()) { progress += it }

        assertEquals(meta, store.meta())
        assertTrue(progress.any { it is InstallProgress.Downloading })
        assertTrue(progress.any { it is InstallProgress.Building })
        assertEquals(InstallProgress.Swapping, progress.last())
        assertFalse(fs.exists(files.download))
        assertFalse(fs.exists(files.next))
    }

    @Test
    fun aFailedInstallKeepsTheOldCatalog() = runTest {
        val first = installer().install(download()) {}
        bulkLines = listOf(ScryfallFixtures.DIGITAL_ONLY)

        assertFailsWith<CatalogError.ValidationFailed> { installer().install(download()) {} }

        assertEquals(first, store.meta())
        assertFalse(fs.exists(files.next))
    }

    @Test
    fun refusesDownloadsFromOtherHosts() = runTest {
        assertFailsWith<CatalogError.ValidationFailed> { installer().install(download("https://example.com/x.gz")) {} }
    }

    @Test
    fun networkErrorsBecomeDownloadFailed() = runTest {
        val failing = MockEngine { respond("", HttpStatusCode.InternalServerError) }
        val installer = ScryfallCatalogInstaller(
            client = ScryfallClient(scryfallHttpClient(failing, "test", json), RateLimiter()),
            builder = CatalogBuilder(fs, JdbcCatalogDriverFactory(), ScryfallCardMapper(json), json, CatalogValidation(2, setOf("Sol Ring"))),
            files = files,
            holder = holder,
            io = Dispatchers.Unconfined,
        )
        val error = assertFailsWith<CatalogError.DownloadFailed> { installer.install(download()) {} }
        assertIs<Exception>(error.cause)
    }
}
