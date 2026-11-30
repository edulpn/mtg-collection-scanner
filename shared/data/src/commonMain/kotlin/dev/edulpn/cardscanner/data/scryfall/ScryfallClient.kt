package dev.edulpn.cardscanner.data.scryfall

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import okio.FileSystem
import okio.Path
import okio.buffer
import kotlin.time.Duration.Companion.seconds

class ScryfallClient(
    private val http: HttpClient,
    private val limiter: RateLimiter,
) {
    suspend fun bulkData(type: String): BulkDataDto = getJson("/bulk-data/$type", ScryfallLane.GENERAL)

    suspend fun sets(): List<SetDto> = getJson<ListDto<SetDto>>("/sets", ScryfallLane.GENERAL).data

    /** One page of Scryfall's card migrations, newest first (spec §7.3 step 5). */
    suspend fun migrations(page: Int = 1): ListDto<MigrationDto> = getJson("/migrations?page=$page", ScryfallLane.GENERAL)

    /**
     * One card in one language (spec §5.7), or null when Scryfall has none. This is the rate-limited lookup lane:
     * one request a second.
     */
    suspend fun localizedCard(setCode: String, collectorNumber: String, language: String): LocalizedCardDto? {
        val path = listOf("cards", setCode, collectorNumber, language).joinToString("/", prefix = "/") { it.encodeURLPathPart() }
        return try {
            getJson<LocalizedCardDto>(path, ScryfallLane.CARD_LOOKUP)
        } catch (e: ScryfallException.Http) {
            if (e.status == HttpStatusCode.NotFound.value) null else throw e
        }
    }

    /** Streams a `*.scryfall.io` file to [destination]. File hosts have no rate limit, so this skips the limiter. */
    suspend fun download(
        url: String,
        fileSystem: FileSystem,
        destination: Path,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ) {
        http.prepareGet(url).execute { response ->
            if (!response.status.isSuccess()) throw ScryfallException.Http(response.status.value, url)
            val total = response.contentLength()
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
            var read = 0L
            val sink = fileSystem.sink(destination).buffer()
            try {
                while (true) {
                    val count = channel.readAvailable(buffer, 0, buffer.size)
                    if (count == -1) break
                    sink.write(buffer, 0, count)
                    read += count
                    onProgress(read, total)
                }
            } finally {
                sink.close()
            }
        }
    }

    private suspend inline fun <reified T> getJson(path: String, lane: ScryfallLane): T {
        repeat(MAX_RATE_LIMIT_RETRIES + 1) { attempt ->
            limiter.acquire(lane)
            val response = http.get(API_BASE + path)
            when {
                response.status == HttpStatusCode.TooManyRequests -> limiter.pauseAll(RATE_LIMIT_PAUSE * (1 shl attempt))
                response.status.isSuccess() -> return response.body()
                else -> throw ScryfallException.Http(response.status.value, path)
            }
        }
        throw ScryfallException.RateLimited(path)
    }

    companion object {
        const val API_BASE = "https://api.scryfall.com"
        private const val MAX_RATE_LIMIT_RETRIES = 3
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        private val RATE_LIMIT_PAUSE = 30.seconds
    }
}
