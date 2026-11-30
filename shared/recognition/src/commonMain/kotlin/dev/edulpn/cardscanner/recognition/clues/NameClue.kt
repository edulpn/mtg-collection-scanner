package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.recognition.names.NameNormalizer
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.recognition.names.osaDistance

/** A card the name bar's text could be, with how closely the text matches its name (1.0 is exact). */
data class NameCandidate(val oracleId: OracleId, val name: String, val score: Double)

/** The cards a name bar's text could be, best first (spec §5.5). Never empty. */
data class NameClue(
    val text: String,
    val candidates: List<NameCandidate>,
    /** How sure the text reader was of [text], 0.0 to 1.0. */
    val confidence: Double,
)

/**
 * Turns the text read off a name bar into candidate cards with the fuzzy matcher (spec §7.5). Build a new reader,
 * with a new matcher, after a catalog swap.
 */
class NameClueReader(private val matcher: TrigramNameMatcher) {

    /** Returns null when no card name is close enough to [reading]'s text. */
    fun read(reading: TextReading): NameClue? {
        val best = HashMap<OracleId, NameCandidate>()
        variants(reading.text).forEachIndexed { dropped, variant ->
            val key = NameNormalizer.matchKey(variant)
            if (key.isEmpty()) return@forEachIndexed
            for (match in matcher.match(variant, limit = MATCHES_PER_VARIANT)) {
                val score = similarity(key, NameNormalizer.matchKey(match.name)) - dropped * DROPPED_WORD_PENALTY
                val known = best[match.oracleId]
                if (score >= MIN_SCORE && (known == null || score > known.score)) {
                    best[match.oracleId] = NameCandidate(match.oracleId, match.name, score)
                }
            }
        }
        if (best.isEmpty()) return null
        val candidates = best.values.sortedWith(compareByDescending<NameCandidate> { it.score }.thenBy { it.name }).take(MAX_CANDIDATES)
        return NameClue(reading.text, candidates, reading.confidence)
    }

    /**
     * The text as read, then with one, two and three trailing words dropped. A name bar ends in the mana cost, which
     * a text reader turns into stray characters ("Sol Ring 1", "Lightning Bolt R"). Only short words are dropped, so
     * a real last word never is.
     */
    private fun variants(text: String): List<String> {
        val words = text.lines().firstOrNull { it.isNotBlank() }.orEmpty().split(WHITESPACE).filter { it.isNotEmpty() }
        val variants = mutableListOf(words.joinToString(" "))
        var kept = words
        while (kept.size > 1 && variants.size <= MAX_DROPPED_WORDS && kept.last().length <= MAX_STRAY_WORD_LENGTH) {
            kept = kept.dropLast(1)
            variants += kept.joinToString(" ")
        }
        return variants
    }

    private fun similarity(a: String, b: String): Double =
        if (a == b) 1.0 else 1.0 - osaDistance(a, b).toDouble() / maxOf(a.length, b.length)

    private companion object {
        /** Any whitespace; the non-breaking space is listed because `\s` does not cover it on every platform. */
        val WHITESPACE = Regex("[\\s\\u00A0]+")

        const val MATCHES_PER_VARIANT = 8
        const val MAX_CANDIDATES = 5
        const val MIN_SCORE = 0.5
        const val MAX_DROPPED_WORDS = 3
        const val MAX_STRAY_WORD_LENGTH = 2

        /** Keeps a name read in full ahead of the same text with a word dropped; small enough to still count as exact. */
        const val DROPPED_WORD_PENALTY = 0.005
    }
}
