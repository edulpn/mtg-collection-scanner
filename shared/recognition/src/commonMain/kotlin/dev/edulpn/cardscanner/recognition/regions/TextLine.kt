package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.image.Region

/**
 * One line of text a text reader found in a picture of a card, and where: [box] is in fractions of the picture, like
 * every [Region].
 */
data class TextLine(
    val text: String,
    val box: Region,
    /** How sure the text reader was of [text], 0.0 to 1.0. */
    val confidence: Double,
)
