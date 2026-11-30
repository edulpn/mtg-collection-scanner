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
)
