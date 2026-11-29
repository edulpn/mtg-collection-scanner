@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.freshness

import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class HttpFreshnessSourceTest {
    private val manifestUrl = "https://edulpn.github.io/mtg-collection-scanner/manifest.json"
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private var manifestBody = """
        {"schema":1,"generatedAt":"2026-11-29T12:17:03+00:00",
         "scryfall":{"bulkUpdatedAt":"2026-11-29T10:06:25.324+00:00",
                     "downloadUri":"https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
                     "compressedSize":81334802,"gameplayHash":"sha256:abc"},
         "newestSet":{"code":"tst","releasedAt":"2026-11-14"},"recommendation":"prices","artIndex":null}
    """.trimIndent()
    private var manifestStatus = HttpStatusCode.OK

    private val engine = MockEngine { request ->
        if (request.url.toString() == manifestUrl) {
            respond(manifestBody, manifestStatus, jsonHeaders)
        } else {
            respond(
                """{"type":"default_cards","updated_at":"2026-11-28T10:00:00.000+00:00","jsonl_download_uri":"https://data.scryfall.io/default-cards/b.jsonl.gz","compressed_size":80000000}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        }
    }
    private val http = scryfallHttpClient(engine, "test", scryfallJson())
    private val source = HttpFreshnessSource(http, ScryfallClient(http, RateLimiter()), manifestUrl)

    @Test
    fun parsesTheManifest() = runTest {
        val manifest = source.manifest()!!
        assertEquals(Instant.parse("2026-11-29T10:06:25.324Z"), manifest.bulkUpdatedAt)
        assertEquals("sha256:abc", manifest.gameplayHash)
        assertEquals(81_334_802, manifest.compressedSizeBytes)
        assertEquals(Recommendation.PRICES, manifest.recommendation)
    }

    @Test
    fun unknownSchemaIsIgnored() = runTest {
        manifestBody = manifestBody.replace("\"schema\":1", "\"schema\":2")
        assertNull(source.manifest())
    }

    @Test
    fun missingManifestIsNull() = runTest {
        manifestStatus = HttpStatusCode.NotFound
        assertNull(source.manifest())
    }

    @Test
    fun bulkInfoComesFromScryfall() = runTest {
        val bulk = source.bulkInfo()!!
        assertEquals("https://data.scryfall.io/default-cards/b.jsonl.gz", bulk.downloadUri)
        assertEquals(Instant.parse("2026-11-28T10:00:00Z"), bulk.updatedAt)
    }
}
