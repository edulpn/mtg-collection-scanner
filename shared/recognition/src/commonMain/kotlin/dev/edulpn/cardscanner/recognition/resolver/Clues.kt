package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.NameClue

/** One artwork the art box could show, with its cosine similarity. */
data class ArtMatch(val illustrationId: IllustrationId, val similarity: Double)

/**
 * The art clue (spec §5.5). Nothing produces one until M3 adds the art index; the resolver already takes it, so
 * that changes no signature. Until then the resolver ignores it.
 */
data class ArtClue(val matches: List<ArtMatch>)

/** Everything read off one card. A clue is null when its region was glared out or nothing legible was in it. */
data class Clues(
    val name: NameClue? = null,
    val collector: CollectorClue? = null,
    val art: ArtClue? = null,
    /**
     * True when the name was found where one card's name is. False when nothing showed which way up the card lies,
     * when the picture held too little text to tell where the name bar is, when the names run sideways, and when the
     * text doesn't look like one card's from top to bottom: something stands above the name's line, beside it (more
     * than a mana cost), under it where a card has its art, or below the last bottom line. The name is then only
     * the line that looked most like a card's name (it may be a flavour text's attribution, or a neighbouring card's
     * name), and it can't be accepted without a collector line that agrees.
     */
    val placed: Boolean = true,
    /**
     * True when the picture showed more than one card can: something a card prints once standing there twice, a
     * bottom at both ends, or bottom lines deeper or further left than a card's. Nothing is accepted without asking
     * then.
     */
    val crowded: Boolean = false,
)
