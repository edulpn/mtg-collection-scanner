package dev.edulpn.cardscanner.data.scryfall

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/** Name sent in every request's User-Agent. It identifies the app and never the user (spec §7.6). */
const val APP_USER_AGENT_NAME = "CardScanner"

fun scryfallJson(): Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

fun scryfallHttpClient(engine: HttpClientEngine, appVersion: String, json: Json): HttpClient = HttpClient(engine) {
    expectSuccess = false
    install(UserAgent) { agent = "$APP_USER_AGENT_NAME/$appVersion" }
    install(ContentNegotiation) { json(json) }
    defaultRequest { header(HttpHeaders.Accept, "application/json;q=0.9,*/*;q=0.8") }
}
