package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.ScryfallException
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode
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
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScryfallLocalizedPrintingSourceTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val requested = mutableListOf<String>()

    private fun TestScope.source(status: HttpStatusCode = HttpStatusCode.OK, body: String): ScryfallLocalizedPrintingSource {
        val engine = MockEngine { request ->
            requested += request.url.toString()
            respond(body, status, jsonHeaders)
        }
        val client = ScryfallClient(scryfallHttpClient(engine, appVersion = "test", json = scryfallJson()), RateLimiter(testScheduler.timeSource))
        return ScryfallLocalizedPrintingSource(client)
    }

    private val dom = SetCode.of("dom")
    private val german = Language("de")

    @Test
    fun readsThePrintedNameAndImagesOfTheCardInThatLanguage() = runTest {
        val source = source(
            body = """
                {"object":"card","id":"${testUuid(9_001)}","lang":"de","name":"Llanowar Elves","printed_name":"Llanowarelfen",
                 "set":"dom","collector_number":"168","oracle_text":"ignored",
                 "image_uris":{"small":"https://cards.scryfall.io/small/de.jpg","normal":"https://cards.scryfall.io/normal/de.jpg"}}
            """.trimIndent(),
        )

        val details = source.fetch(dom, CollectorNumber("168"), german)

        assertEquals(
            LocalizedPrinting.Details(PrintingId(testUuid(9_001)), "Llanowarelfen", "https://cards.scryfall.io/small/de.jpg", "https://cards.scryfall.io/normal/de.jpg"),
            details,
        )
        assertEquals(listOf("https://api.scryfall.com/cards/dom/168/de"), requested)
    }

    @Test
    fun aCardScryfallDoesNotHaveInThatLanguageIsNull() = runTest {
        val source = source(HttpStatusCode.NotFound, """{"object":"error","code":"not_found","status":404,"details":"No card found"}""")

        assertNull(source.fetch(dom, CollectorNumber("168"), Language("ko")))
    }

    @Test
    fun otherFailuresAreNotMistakenForAMissingCard() = runTest {
        val source = source(HttpStatusCode.InternalServerError, "oops")

        val error = assertFailsWith<ScryfallException.Http> { source.fetch(dom, CollectorNumber("168"), german) }

        assertEquals(500, error.status)
    }

    @Test
    fun aTwoFacedCardJoinsItsFacesPrintedNamesAndUsesTheFrontImage() = runTest {
        val source = source(
            body = """
                {"id":"${testUuid(9_002)}","lang":"ja","name":"Delver of Secrets // Insectile Aberration",
                 "card_faces":[
                   {"name":"Delver of Secrets","printed_name":"秘密を掘り下げる者","image_uris":{"small":"https://cards.scryfall.io/small/front.jpg","normal":"https://cards.scryfall.io/normal/front.jpg"}},
                   {"name":"Insectile Aberration","printed_name":"昆虫の逸脱者","image_uris":{"small":"https://cards.scryfall.io/small/back.jpg"}}
                 ]}
            """.trimIndent(),
        )

        val details = source.fetch(SetCode.of("isd"), CollectorNumber("51"), Language("ja"))!!

        assertEquals("秘密を掘り下げる者 // 昆虫の逸脱者", details.name)
        assertEquals("https://cards.scryfall.io/normal/front.jpg", details.imageUrl)
    }

    @Test
    fun withoutAPrintedNameTheEnglishNameStands() = runTest {
        val source = source(body = """{"id":"${testUuid(9_003)}","lang":"de","name":"Llanowar Elves"}""")

        val details = source.fetch(dom, CollectorNumber("168"), german)!!

        assertEquals("Llanowar Elves", details.name)
        assertNull(details.imageUrl)
    }

    @Test
    fun anAnswerInAnotherLanguageOrWithABadIdCountsAsMissing() = runTest {
        assertNull(source(body = """{"id":"${testUuid(9_004)}","lang":"en","name":"Llanowar Elves"}""").fetch(dom, CollectorNumber("168"), german))
        assertNull(source(body = """{"id":"not-an-id","lang":"de","name":"Llanowar Elves"}""").fetch(dom, CollectorNumber("168"), german))
    }

    @Test
    fun collectorNumbersWithSymbolsAreEscapedInTheAddress() = runTest {
        val source = source(HttpStatusCode.NotFound, "{}")

        source.fetch(SetCode.of("war"), CollectorNumber("180★"), Language("ja"))

        assertTrue(requested.single().startsWith("https://api.scryfall.com/cards/war/180%E2%98%85/ja"), requested.single())
    }

    @Test
    fun lookupsArePacedAtOneASecond() = runTest {
        val source = source(HttpStatusCode.NotFound, "{}")

        repeat(3) { source.fetch(dom, CollectorNumber("${it + 1}"), german) }

        assertTrue(testScheduler.currentTime >= 2_000, "took ${testScheduler.currentTime} ms")
    }
}
