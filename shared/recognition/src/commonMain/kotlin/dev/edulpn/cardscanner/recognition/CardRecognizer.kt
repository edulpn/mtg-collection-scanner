package dev.edulpn.cardscanner.recognition

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.recognition.regions.ClueExtractor
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.recognition.resolver.Resolver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * From the text on a card to what the card is: the clue extractor and the resolver behind one call. The name matcher
 * and the set codes come from the installed catalog, so they are rebuilt when [catalogVersion] changes (a catalog
 * swap), the way the card search rebuilds its matcher.
 */
class CardRecognizer(
    private val catalog: CatalogStore,
    private val catalogVersion: StateFlow<Long>,
    private val compute: CoroutineDispatcher,
) {
    private val resolver = Resolver(catalog)
    private val mutex = Mutex()
    private var cached: Pair<Long, ClueExtractor>? = null

    /** What recognition made of one capture. */
    data class Recognition(val reading: ScanReading, val extraction: ClueExtractor.Extraction?)

    /**
     * [frames] holds the text lines of each frame of one capture. With no catalog installed, or nothing legible,
     * the reading is [ScanReading.UNREADABLE]. A catalog swap during recognition sends the candidates to review.
     */
    suspend fun recognize(frames: List<List<TextLine>>): Recognition {
        val version = catalogVersion.value
        val extractor = extractor() ?: return Recognition(ScanReading.UNREADABLE, null)
        val extraction = withContext(compute) { extractor.extract(frames) } ?: return Recognition(ScanReading.UNREADABLE, null)
        val resolved = resolver.resolve(extraction.clues)
        val reading = if (version == catalogVersion.value) resolved else resolved.copy(autoAccept = false)
        return Recognition(reading, extraction)
    }

    /** Builds the matcher now, so the first capture doesn't wait for it. */
    suspend fun warmUp() {
        extractor()
    }

    private suspend fun extractor(): ClueExtractor? = mutex.withLock {
        val version = catalogVersion.value
        cached?.takeIf { it.first == version }?.second ?: run {
            val names = catalog.allNames()
            if (names.isEmpty()) {
                null
            } else {
                val setCodes = catalog.setCodes()
                withContext(compute) { ClueExtractor(NameClueReader(TrigramNameMatcher(names)), CollectorLineParser(setCodes)) }
                    .also { cached = version to it }
            }
        }
    }
}
