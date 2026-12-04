package dev.edulpn.cardscanner.recognition.clues

/**
 * Clues from a burst (spec §5.4): each frame's reading of a region votes for **what it says**, not for its exact
 * text. Three frames that read "Lightning Bolt R", "Lightning Bolt" and "Lightning Bolt 8" agree on the card, and
 * comparing them as text would count three disagreeing votes and throw a good clue away.
 */

/** The name clue of the card most frames agree on. Frames that match no card vote by their text. */
fun NameClueReader.read(readings: List<TextReading>): NameClue? {
    val winner = TextAgreement.combine(readings) { text ->
        read(TextReading(text, 1.0))?.candidates?.first()?.oracleId?.value ?: text.trim().uppercase()
    }
    return winner?.let(::read)
}

/** The collector clue most frames agree on: frames vote by the set code, number and language they read. */
fun CollectorLineParser.parse(readings: List<TextReading>): CollectorClue? {
    val winner = TextAgreement.combine(readings) { text ->
        parse(text)?.let { "${it.setCode?.value}/${it.collectorNumber?.value}/${it.language?.code}" } ?: text.trim().uppercase()
    }
    return winner?.let { parse(it.text, it.confidence) }
}

/** The old-frame collector number most frames agree on. */
fun CollectorLineParser.parseNumberOfTotal(readings: List<TextReading>): CollectorClue? {
    val winner = TextAgreement.combine(readings) { text -> parseNumberOfTotal(text)?.collectorNumber?.value ?: text.trim().uppercase() }
    return winner?.let { parseNumberOfTotal(it.text, it.confidence) }
}
