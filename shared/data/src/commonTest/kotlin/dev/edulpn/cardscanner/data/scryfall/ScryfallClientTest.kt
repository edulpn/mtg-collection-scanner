package dev.edulpn.cardscanner.data.scryfall

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ScryfallClientTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val bulkJson = """
        {"object":"bulk_data","type":"default_cards","updated_at":"2026-11-29T10:06:25.324+00:00",
         "jsonl_download_uri":"https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
         "compressed_size":81334802,"name":"Default Cards"}
    """.trimIndent()

    private val requests = mutableListOf<HttpRequestData>()

    private fun TestScope.client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): ScryfallClient {
        val engine = MockEngine { request ->
            requests += request
            handler(this, request)
        }
        return ScryfallClient(scryfallHttpClient(engine, appVersion = "1.2.3", json = scryfallJson()), RateLimiter(testScheduler.timeSource))
    }

    @Test
    fun sendsIdentifyingHeadersAndParsesBulkData() = runTest {
        val client = client { respond(bulkJson, HttpStatusCode.OK, jsonHeaders) }
        val bulk = client.bulkData("default_cards")

        assertEquals("https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz", bulk.fileUri)
        assertEquals(81_334_802, bulk.compressedSize)
        val request = requests.single()
        assertEquals("https://api.scryfall.com/bulk-data/default_cards", request.url.toString())
        assertEquals("CardScanner/1.2.3", request.headers[HttpHeaders.UserAgent])
        assertTrue(request.headers.getAll(HttpHeaders.Accept).orEmpty().isNotEmpty())
    }

    @Test
    fun rateLimitedResponsesPauseThenRetry() = runTest {
        var calls = 0
        val client = client {
            calls++
            if (calls == 1) respond("", HttpStatusCode.TooManyRequests) else respond(bulkJson, HttpStatusCode.OK, jsonHeaders)
        }
        client.bulkData("default_cards")
        assertEquals(2, calls)
        assertTrue(testScheduler.currentTime >= 30_000)
    }

    @Test
    fun persistentRateLimitingGivesUp() = runTest {
        val client = client { respond("", HttpStatusCode.TooManyRequests) }
        assertFailsWith<ScryfallException.RateLimited> { client.bulkData("default_cards") }
        assertEquals(4, requests.size)
    }

    @Test
    fun errorStatusesThrow() = runTest {
        val client = client { respond("""{"object":"error","status":404}""", HttpStatusCode.NotFound, jsonHeaders) }
        val error = assertFailsWith<ScryfallException.Http> { client.bulkData("nope") }
        assertEquals(404, error.status)
    }

    @Test
    fun parsesSets() = runTest {
        val client = client {
            respond(
                """{"object":"list","has_more":false,"data":[
                   {"object":"set","code":"isd","name":"Innistrad","set_type":"expansion","released_at":"2011-09-30",
                    "icon_svg_uri":"https://svgs.scryfall.io/sets/isd.svg","digital":false}]}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        }
        val set = client.sets().single()
        assertEquals("isd", set.code)
        assertEquals("expansion", set.setType)
    }

    @Test
    fun downloadsFilesWithProgress() = runTest {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val client = client { respond(bytes, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, bytes.size.toString())) }
        val fileSystem = FakeFileSystem()
        val target = "/catalog/default_cards.jsonl.gz".toPath()
        fileSystem.createDirectories(target.parent!!)
        var lastProgress = 0L

        client.download("https://data.scryfall.io/default-cards/x.jsonl.gz", fileSystem, target) { read, _ -> lastProgress = read }

        assertEquals(bytes.toList(), fileSystem.read(target) { readByteArray() }.toList())
        assertEquals(bytes.size.toLong(), lastProgress)
    }

    @Test
    fun bulkItemsWithoutAJsonLinesFileAreRejected() {
        val jsonArrayOnly = BulkDataDto(
            type = "default_cards",
            updatedAt = "2026-11-29T10:06:25.324+00:00",
            downloadUri = "https://data.scryfall.io/default-cards/default-cards-20261129100625.json",
        )
        assertFailsWith<IllegalArgumentException> { jsonArrayOnly.fileUri }
    }
}
