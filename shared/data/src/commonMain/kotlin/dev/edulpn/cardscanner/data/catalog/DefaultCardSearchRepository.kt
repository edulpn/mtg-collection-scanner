package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Owns search policy: which printing represents a card, that Art Series cards rank below real cards, and when the
 * in-memory matcher is rebuilt.
 */
class DefaultCardSearchRepository(
    private val catalog: CatalogStore,
    private val catalogVersion: StateFlow<Long>,
    private val compute: CoroutineDispatcher,
) : CardSearchRepository {

    private val mutex = Mutex()
    private var cached: Pair<Long, TrigramNameMatcher>? = null

    override suspend fun search(query: String, limit: Int): List<CardSearchResult> {
        if (query.trim().length < MIN_QUERY_LENGTH) return emptyList()
        val matcher = matcher() ?: return emptyList()
        // Over-fetch so Art Series cards, which rank last, rarely crowd real cards out of the limit. It's a
        // heuristic: more than `limit` Art Series matches above every real card can still push real cards out.
        val matches = withContext(compute) { matcher.match(query, limit * 2) }
        return matches
            .mapNotNull { match ->
                val printings = catalog.printingsOf(match.oracleId)
                val representative = printings.firstOrNull { !it.isPromo } ?: printings.firstOrNull() ?: return@mapNotNull null
                CardSearchResult(match.oracleId, representative, match.score)
            }
            .sortedBy { it.printing.isArtSeries } // stable: keeps match order within each group
            .take(limit)
    }

    private suspend fun matcher(): TrigramNameMatcher? = mutex.withLock {
        val version = catalogVersion.value
        cached?.takeIf { it.first == version }?.second ?: run {
            val names = catalog.allNames()
            if (names.isEmpty()) {
                null
            } else {
                withContext(compute) { TrigramNameMatcher(names) }.also { cached = version to it }
            }
        }
    }

    private companion object {
        const val MIN_QUERY_LENGTH = 2
    }
}
