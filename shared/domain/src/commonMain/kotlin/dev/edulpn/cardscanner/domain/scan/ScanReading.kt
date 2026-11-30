package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing

/** One printing a scanned card could be, and how well the clues agree with it (0.0 to 1.0). */
data class ScanCandidate(val printing: Printing, val score: Double)

/** What recognition made of one scanned card (spec §5.6). */
data class ScanReading(
    /** Best first, at most five. Empty when nothing on the card could be matched. */
    val candidates: List<ScanCandidate>,
    /** How sure the best candidate is, 0.0 to 1.0. */
    val confidence: Double,
    /** The language printed on the card; null when it couldn't be read. */
    val language: Language?,
    /** At or above the auto-accept threshold: the card is committed without asking. Below it, it needs review. */
    val autoAccept: Boolean,
) {
    val best: ScanCandidate? get() = candidates.firstOrNull()

    companion object {
        /** A capture nothing could be read from. It still becomes a tray item, so scanning never blocks (spec §11.1). */
        val UNREADABLE = ScanReading(emptyList(), 0.0, null, autoAccept = false)
    }
}

/** The finish a scanned card gets until the user picks one in the tray: nonfoil when the printing has it. */
fun Printing.defaultFinish(): Finish = Finish.entries.first { it in finishes }
