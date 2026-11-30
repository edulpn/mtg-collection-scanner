@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.testing.testUuid
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class ScryfallMigrationSourceTest {
    private val requested = mutableListOf<String>()

    private fun migration(id: String, strategy: String, old: Int, new: Int?, performedAt: String = "2026-11-12") =
        """{"object":"migration","id":"$id","performed_at":"$performedAt","migration_strategy":"$strategy",
            "old_scryfall_id":"${testUuid(old)}","new_scryfall_id":${new?.let { "\"${testUuid(it)}\"" } ?: "null"},"note":null}"""

    private val pages = mapOf(
        "1" to """{"object":"list","has_more":true,"next_page":"https://api.scryfall.com/migrations?page=2","data":[
            ${migration("m4", "merge", 7, 8)},${migration("m3", "delete", 5, null)}]}""",
        "2" to """{"object":"list","has_more":false,"data":[
            ${migration("m2", "merge", 3, 4, performedAt = "2026-11-10T08:30:00Z")},${migration("m1", "merge", 1, 2, performedAt = "soon")}]}""",
    )

    private fun TestScope.source(): ScryfallMigrationSource {
        val engine = MockEngine { request ->
            requested += request.url.toString()
            respond(pages.getValue(request.url.parameters["page"] ?: "1"), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = ScryfallClient(scryfallHttpClient(engine, appVersion = "test", json = scryfallJson()), RateLimiter(testScheduler.timeSource))
        return ScryfallMigrationSource(client)
    }

    @Test
    fun readsEveryPageOnTheFirstRunAndReturnsOldestFirst() = runTest {
        val all = source().migrationsAfter(null)
        assertEquals(listOf("m1", "m2", "m3", "m4"), all.map { it.id })
        assertEquals(
            CardMigration("m3", CardMigration.Strategy.DELETE, PrintingId(testUuid(5)), null, Instant.parse("2026-11-12T00:00:00Z")),
            all[2],
        )
        assertEquals(listOf("https://api.scryfall.com/migrations?page=1", "https://api.scryfall.com/migrations?page=2"), requested)
    }

    @Test
    fun stopsAtTheLastAppliedMigration() = runTest {
        val newer = source().migrationsAfter("m3")
        assertEquals(listOf("m4"), newer.map { it.id })
        assertEquals(1, requested.size)
    }

    @Test
    fun readsTheDayAMigrationWasPerformed() = runTest {
        val byId = source().migrationsAfter(null).associateBy { it.id }
        assertEquals(Instant.parse("2026-11-12T00:00:00Z"), byId.getValue("m4").performedAt)
        assertEquals(Instant.parse("2026-11-10T08:30:00Z"), byId.getValue("m2").performedAt)
        assertNull(byId.getValue("m1").performedAt)
    }
}
