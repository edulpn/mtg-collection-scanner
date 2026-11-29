@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.freshness

import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.domain.catalog.BulkFileInfo
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class HttpFreshnessSource(
    private val http: HttpClient,
    private val scryfall: ScryfallClient,
    private val manifestUrl: String,
) : FreshnessSource {

    override suspend fun manifest(): FreshnessManifest? = nullOnFailure {
        val response = http.get(manifestUrl)
        if (response.status.isSuccess()) response.body<ManifestDto>().toDomain() else null
    }

    override suspend fun bulkInfo(): BulkFileInfo? = nullOnFailure {
        val bulk = scryfall.bulkData(DEFAULT_CARDS)
        BulkFileInfo(Instant.parse(bulk.updatedAt), bulk.fileUri, bulk.compressedSize)
    }

    private inline fun <T> nullOnFailure(block: () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val DEFAULT_CARDS = "default_cards"
    }
}
