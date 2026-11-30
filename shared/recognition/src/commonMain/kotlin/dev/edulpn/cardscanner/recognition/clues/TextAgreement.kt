package dev.edulpn.cardscanner.recognition.clues

/** Text a text reader found in one region of one frame, and how sure it was of it (0.0 to 1.0). */
data class TextReading(val text: String, val confidence: Double)

/**
 * Combines what several frames of one burst read in the same region (spec §5.4): the text most frames agree on wins,
 * each frame's vote weighted by its confidence.
 */
object TextAgreement {
    /**
     * Returns the winning reading, or null when there is nothing to read. Readings are the same text when [key]
     * gives the same value for them; the default ignores case and spacing.
     *
     * The result's confidence is the winners' confidence spread over every frame that read something, so frames that
     * disagree pull it down: three frames at 0.9 that agree give 0.9, two of three give 0.6.
     */
    fun combine(readings: List<TextReading>, key: (String) -> String = ::spacingAndCaseFolded): TextReading? {
        val legible = readings.filter { it.text.isNotBlank() }
        if (legible.isEmpty()) return null
        val winners = legible.groupBy { key(it.text) }.values.maxWith(
            compareBy<List<TextReading>> { group -> group.sumOf { it.confidence } }.thenBy { group -> group.maxOf { it.confidence } },
        )
        return TextReading(
            text = winners.maxBy { it.confidence }.text,
            confidence = winners.sumOf { it.confidence } / legible.size,
        )
    }

    private fun spacingAndCaseFolded(text: String): String = text.uppercase().split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

    private val WHITESPACE = Regex("\\s+")
}
