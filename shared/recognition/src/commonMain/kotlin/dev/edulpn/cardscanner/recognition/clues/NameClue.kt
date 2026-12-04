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
    /**
     * True when another card's name is one edit from the best candidate's ("Vex" and "Hex"), whether or not that
     * card is among [candidates]: one misread letter is then all that separates two cards.
     */
    val bestHasNearTwin: Boolean = false,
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
        val top = candidates.first()
        val nearTwin = top.score >= NEAR_TWIN_ASKED_FROM && matcher.hasNameOneEditFrom(top.name)
        return NameClue(reading.text, candidates, reading.confidence, nearTwin)
    }

    /**
     * The text as read, then with one, two and three trailing words dropped. A name bar ends in the mana cost, which
     * a text reader turns into stray characters ("Sol Ring 1", "Lightning Bolt R", "The Balrog, Flame of Udûn 3e0").
     * Only short words and words with a digit in them are dropped, so a real last word never is.
     */
    private fun variants(text: String): List<String> {
        val words = text.lines().firstOrNull { it.isNotBlank() }.orEmpty().split(WHITESPACE).filter { it.isNotEmpty() }
        val variants = mutableListOf(words.joinToString(" "))
        var kept = words
        while (kept.size > 1 && variants.size <= MAX_DROPPED_WORDS && kept.last().looksStray()) {
            kept = kept.dropLast(1)
            variants += kept.joinToString(" ")
        }
        return variants
    }

    private fun String.looksStray() = length <= MAX_STRAY_WORD_LENGTH || (length <= MAX_STRAY_COST_LENGTH && any { it.isDigit() })

    private fun similarity(a: String, b: String): Double =
        if (a == b) 1.0 else 1.0 - osaDistance(a, b).toDouble() / maxOf(a.length, b.length)

    private companion object {
        /** Any whitespace; the non-breaking space is listed because `\s` does not cover it on every platform. */
        val WHITESPACE = Regex("[\\s\\u00A0]+")

        const val MATCHES_PER_VARIANT = 8
        const val MAX_CANDIDATES = 5
        const val MIN_SCORE = 0.5

        /** Below this the name isn't near enough to exact for a near twin to matter, and the whole index isn't asked. */
        const val NEAR_TWIN_ASKED_FROM = 0.9
        const val MAX_DROPPED_WORDS = 3
        const val MAX_STRAY_WORD_LENGTH = 2

        /** A mana cost read as one word: a digit among other characters, such as "3e0" or "1UUU". */
        const val MAX_STRAY_COST_LENGTH = 6

        /** Keeps a name read in full ahead of the same text with a word dropped; small enough to still count as exact. */
        const val DROPPED_WORD_PENALTY = 0.005
    }
}
