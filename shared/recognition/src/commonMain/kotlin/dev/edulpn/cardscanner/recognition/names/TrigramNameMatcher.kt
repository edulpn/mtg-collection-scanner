package dev.edulpn.cardscanner.recognition.names

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.OracleId

/**
 * In-memory fuzzy matcher over every card and face name (spec §7.5). Candidates come from a sorted-prefix scan
 * plus a trigram index, and are re-ranked by edit distance. Immutable and safe to share between threads.
 */
class TrigramNameMatcher(names: List<CardName>) {

    data class Match(val oracleId: OracleId, val name: String, val score: Double)

    private class Entry(val oracleId: OracleId, val name: String, val key: String)

    private val entries: List<Entry> =
        names.map { Entry(it.oracleId, it.name, NameNormalizer.matchKey(it.name)) }.filter { it.key.isNotEmpty() }

    private val sortedByKey: IntArray = entries.indices.sortedBy { entries[it].key }.toIntArray()

    private val trigramIndex: Map<String, IntArray> = buildMap<String, MutableList<Int>> {
        this@TrigramNameMatcher.entries.forEachIndexed { index, entry ->
            trigrams(entry.key).forEach { getOrPut(it) { mutableListOf() }.add(index) }
        }
    }.mapValues { it.value.toIntArray() }

    fun match(query: String, limit: Int = 10): List<Match> {
        val key = NameNormalizer.matchKey(query)
        if (key.isEmpty()) return emptyList()

        return (prefixCandidates(key) + trigramCandidates(key))
            .map { entries[it] to score(key, entries[it].key) }
            .sortedByDescending { it.second }
            .distinctBy { it.first.oracleId }
            .take(limit)
            .map { (entry, score) -> Match(entry.oracleId, entry.name, score) }
    }

    /**
     * True when another card's name is one edit from [name]: a letter added, missing, changed, or swapped with the
     * one next to it ("Flight" and "Blight", "Vex" and "Hex"). Every name is asked, not [match]'s best few: a short
     * name has more names beginning with it than [match] returns, and those rank above a one-letter neighbour.
     */
    fun hasNameOneEditFrom(name: String): Boolean {
        val key = NameNormalizer.matchKey(name)
        if (key.isEmpty()) return false
        return entries.any { it.key.length - key.length in -1..1 && it.key != key && osaDistance(key, it.key) <= 1 }
    }

    private fun prefixCandidates(key: String): Set<Int> {
        var low = 0
        var high = sortedByKey.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[sortedByKey[mid]].key < key) low = mid + 1 else high = mid
        }
        val found = LinkedHashSet<Int>()
        var i = low
        while (i < sortedByKey.size && found.size < MAX_PREFIX_CANDIDATES && entries[sortedByKey[i]].key.startsWith(key)) {
            found += sortedByKey[i]
            i++
        }
        return found
    }

    private fun trigramCandidates(key: String): Set<Int> {
        val shared = HashMap<Int, Int>()
        for (trigram in trigrams(key)) {
            trigramIndex[trigram]?.forEach { shared[it] = (shared[it] ?: 0) + 1 }
        }
        return shared.entries.sortedByDescending { it.value }.take(MAX_TRIGRAM_CANDIDATES).map { it.key }.toSet()
    }

    internal companion object {
        private const val MAX_PREFIX_CANDIDATES = 50
        private const val MAX_TRIGRAM_CANDIDATES = 200

        fun trigrams(key: String): Set<String> {
            val padded = "  $key "
            return (0..padded.length - 3).map { padded.substring(it, it + 3) }.toSet()
        }

        fun score(query: String, key: String): Double = when {
            key == query -> 1.0
            key.startsWith(query) -> 0.9 + 0.09 * query.length / key.length
            else -> {
                val distance = osaDistance(query, key)
                (1.0 - distance.toDouble() / maxOf(query.length, key.length)).coerceAtLeast(0.0) * 0.9
            }
        }
    }
}
