package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.image.Region

/**
 * Where one kind of card frame prints what recognition reads (spec §5.2).
 *
 * The regions are measured inside the rectangle the card's text covers, from the top of its first line to the bottom
 * of its last: on a card that is the printed area from the name down to the collector line. Until the card's outline
 * is detected (M2c) nothing else says where the card is in the picture; the guide on the scan screen only gets it
 * roughly there. The regions are bands, not tight boxes: which line in a band is the name is decided by what the line
 * says.
 */
data class CardTemplate(
    val id: String,
    /** Where the card's name can be. A frame with two names (a split card's halves) has two. */
    val nameBars: List<Region>,
    /** True when the names are printed sideways, running up the card: then only lines taller than wide are names. */
    val sidewaysNames: Boolean = false,
    /** Where the collector line is printed; null on frames that have none. */
    val collectorLine: Region?,
    val collectorStyle: CollectorStyle,
    /** The art box: nothing reads it until the art clue (M3), but glare is measured there too (spec §5.4). */
    val art: Region,
)

/** What a frame's collector line holds. */
enum class CollectorStyle {
    /** 2015 and later: the number and rarity over the set code and language, at the bottom left. */
    SET_AND_NUMBER,

    /** Before 2015: only `141/350`, after the artist or the copyright line. No set code, no language. */
    NUMBER_OF_TOTAL,
}

/** The frames of spec §5.2. Between templates that read a card equally well, the first wins. */
object CardTemplates {
    /**
     * 2015 and later, and every frame built on it: borderless and showcase cards, full-art lands, adventure cards
     * and the faces of double-faced cards all print the name on top and the collector line at the bottom left.
     */
    val STANDARD = CardTemplate(
        id = "standard",
        nameBars = listOf(Region(0.0, 0.0, 1.0, 0.12)),
        collectorLine = Region(0.0, 0.92, 0.62, 1.0),
        collectorStyle = CollectorStyle.SET_AND_NUMBER,
        art = Region(0.0, 0.07, 1.0, 0.55),
    )

    /** Before 2015: the name on top; the collector number, where there is one, somewhere along the bottom. */
    val OLD_FRAME = CardTemplate(
        id = "old-frame",
        nameBars = listOf(Region(0.0, 0.0, 1.0, 0.12)),
        collectorLine = Region(0.0, 0.9, 1.0, 1.0),
        collectorStyle = CollectorStyle.NUMBER_OF_TOTAL,
        art = Region(0.0, 0.07, 1.0, 0.55),
    )

    /**
     * Split cards: two halves printed sideways, each with its name running up the left side of the card. The first
     * half's name (the one the card is filed under) is the lower one.
     */
    val SPLIT = CardTemplate(
        id = "split",
        nameBars = listOf(Region(0.0, 0.5, 0.3, 1.0), Region(0.0, 0.0, 0.3, 0.5)),
        sidewaysNames = true,
        collectorLine = Region(0.0, 0.92, 0.62, 1.0),
        collectorStyle = CollectorStyle.SET_AND_NUMBER,
        art = Region(0.2, 0.0, 0.6, 1.0),
    )

    val ALL: List<CardTemplate> = listOf(STANDARD, OLD_FRAME, SPLIT)
}
