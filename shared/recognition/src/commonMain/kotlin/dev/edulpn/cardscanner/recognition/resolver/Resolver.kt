package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.scan.ScanCandidate
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.NameCandidate
import dev.edulpn.cardscanner.recognition.clues.NameClue
import dev.edulpn.cardscanner.recognition.names.NameNormalizer
import dev.edulpn.cardscanner.recognition.names.osaDistance

/**
 * Turns the clues read off one card into ranked printings (spec §5.6).
 *
 * Candidates come from every clue: the printing the collector line names, and the printings of the cards the name
 * could be. Each is scored by how far the clues agree with it:
 *
 * `score = nameWeight × name agreement + collectorWeight × collector agreement`
 *
 * - **Name agreement** is how closely the name bar's text matches the printing's card (1.0 is exact).
 * - **Collector agreement** is 1.0 for the printing the collector line names, **unless the name doesn't pick that
 *   printing's card out**: sets number their cards alphabetically, so one misread digit usually names a neighbour with
 *   a similar name. The name picks a card out when it is the name's best card and either the name was read exactly
 *   (a tie then counts: cards that share a name, such as Unstable's variants, are told apart only by the collector
 *   line) or every other card the name could be scores clearly lower. A card that goes by the same name as the
 *   line's card (an Art Series card, a token's twin) isn't another card the name could be. Otherwise, and for a printing
 *   that matches only the set or only the number, it is [Config.partialAgreement]. It is also 1.0 when the name is
 *   read exactly and the card was **printed only once**: then there is nothing left for a collector line to tell
 *   apart. Not when the collector line speaks against that printing, not when
 *   another card's name is one character away, and not when the name wasn't found where a card's name is
 *   ([Clues.placed]).
 *
 * So a card is accepted without asking in two cases: the collector line's set and number name a printing of the card
 * the name picks out, or the name is exact and the card has a single printing. A name alone can't choose between a
 * card's printings, a set without its number or a number without its set can't either, and a collector line alone
 * may be one misread digit away from another card; all of those go to review with the best guesses first. So does
 * everything read off a picture that showed more than one card can ([Clues.crowded]), or whose collector
 * identifier is close to a same-named printing's or can be printed on both copies.
 */
class Resolver(
    private val catalog: CatalogStore,
    private val config: Config = Config(),
) {
    data class Config(
        val nameWeight: Double = 0.4,
        val collectorWeight: Double = 0.6,
        /** At or above this, a card is committed without asking (spec §5.6). */
        val autoAcceptThreshold: Double = 0.85,
        /**
         * The collector agreement of a printing the collector line only half supports: it is in the set that was
         * read but not at the number, it has the number but no set was read, or the line names it while the name
         * doesn't pick its card out from another.
         */
        val partialAgreement: Double = 0.5,
        /**
         * A name counts as read exactly from this score, and when the next card scores at least [nameMargin] less.
         * A single misread character scores lower; stray mana-cost characters after the name don't.
         */
        val exactName: Double = 0.98,
        val nameMargin: Double = 0.05,
        /** Another card is worth offering when its best printing scores at least this share of the top score. */
        val otherCardShare: Double = 0.75,
        /** A clue the text reader was less sure of than this is treated as missing. */
        val minClueConfidence: Double = 0.5,
        /** How many of the name's cards are considered. */
        val maxNameCards: Int = 3,
        val maxCandidates: Int = 5,
    ) {
        init {
            require(nameWeight >= 0 && collectorWeight >= 0 && nameWeight + collectorWeight > 0) { "Weights can't be negative or all zero" }
            require(maxCandidates >= 1 && maxNameCards >= 1) { "maxCandidates and maxNameCards must be at least 1" }
        }
    }

    suspend fun resolve(clues: Clues): ScanReading {
        val name = clues.name?.takeIf { it.confidence >= config.minClueConfidence }
        val collector = clues.collector?.takeIf { it.confidence >= config.minClueConfidence }

        val named: Printing? = collector?.let { clue ->
            if (clue.setCode != null && clue.collectorNumber != null) catalog.printingAt(clue.setCode, clue.collectorNumber) else null
        }
        // The best few names, with every card that goes by one of them: an Art Series card or a token shares its
        // card's name, and must not take the place of another name the text could be.
        val nameCards: List<NameCandidate> = name?.candidates.orEmpty().let { all ->
            val considered = all.map { it.name }.distinct().take(config.maxNameCards)
            all.filter { it.name in considered }
        }
        val nameScores: Map<OracleId, Double> = nameCards.associate { it.oracleId to it.score }
        val printingsByCard: Map<OracleId, List<Printing>> = nameScores.keys.associateWith { catalog.printingsOf(it) }

        val pool = LinkedHashMap<PrintingId, Printing>()
        named?.let { pool[it.id] = it }
        printingsByCard.values.forEach { printings -> printings.forEach { pool.getOrPut(it.id) { it } } }
        if (pool.isEmpty()) return ScanReading(emptyList(), 0.0, collector?.language, autoAccept = false)

        val onlyFit = if (clues.placed) onlyPrintingThatFits(name, collector, named, printingsByCard) else null
        // The collector line's printing only counts as confirmed when the name picks its card out: it is the name's best
        // card, and either the name was read exactly or every other card the name could be trails clearly. Otherwise a
        // number one digit off could be naming a neighbour the name fits just as well.
        val namePicksNamedOut = named == null || name == null || run {
            val top = nameScores.values.maxOrNull() ?: 0.0
            val namedScore = nameScores[named.oracleId] ?: 0.0
            // A card that goes by the very same name (an Art Series card and the card it shows, a token and its twin)
            // is no rival reading of the text: between those two only the collector line can tell, and it has.
            val namedAs = name.candidates.firstOrNull { it.oracleId == named.oracleId }?.name
            val rivals = nameCards.filter { it.oracleId != named.oracleId && it.name != namedAs }
            namedScore == top && (top >= config.exactName || rivals.all { it.score < top - config.nameMargin })
        }
        val weightSum = config.nameWeight + config.collectorWeight
        val ranked = pool.values.map { printing ->
            val collectorAgreement = when {
                printing.id == onlyFit -> 1.0
                printing.id == named?.id -> if (namePicksNamedOut) 1.0 else config.partialAgreement
                collector?.setCode != null && printing.setCode == collector.setCode -> config.partialAgreement
                collector?.setCode == null && collector?.collectorNumber != null &&
                    printing.collectorNumber == collector.collectorNumber -> config.partialAgreement
                else -> 0.0
            }
            val score = (config.nameWeight * (nameScores[printing.oracleId] ?: 0.0) + config.collectorWeight * collectorAgreement) / weightSum
            ScanCandidate(printing, score)
        }.sortedWith(RANKING)

        val candidates = withEveryCard(ranked)
        val confidence = candidates.first().score
        val best = candidates.first().printing
        val autoAccept = !clues.crowded && confidence >= config.autoAcceptThreshold &&
            (best.id != named?.id || pool.values.none { it.hasAmbiguousCollectorLine(best) })
        return ScanReading(candidates, confidence, collector?.language, autoAccept = autoAccept)
    }

    /** Nearby identifiers need review. Some reprints show the original identifier on the card. */
    private fun Printing.hasAmbiguousCollectorLine(other: Printing): Boolean {
        if (id == other.id) return false
        if (oracleId != other.oracleId && NameNormalizer.matchKey(name) != NameNormalizer.matchKey(other.name)) return false
        val number = collectorNumber.value
        val otherNumber = other.collectorNumber.value
        if (setCode.value == "plst" && number.equals("${other.setCode.value}-$otherNumber", ignoreCase = true)) return true
        if (setCode.value == "p${other.setCode.value}" && number.startsWith(otherNumber) &&
            number.drop(otherNumber.length).all(Char::isLetter)
        ) return true
        if ((setCode.value == "mb1" || setCode.value == "mb2") && setCode != other.setCode &&
            (illustrationId == null || other.illustrationId == null || illustrationId == other.illustrationId)
        ) return true
        return if (setCode == other.setCode) {
            // The name agrees just as well with either printing, even when it was read exactly.
            osaDistance(number, otherNumber) <= 2
        } else {
            number == otherNumber && osaDistance(setCode.value, other.setCode.value) == 1
        }
    }

    /**
     * When the name was read exactly and its card was printed only once: that printing. Then there is nothing for a
     * collector line to tell apart. Null when the card has several printings, when the collector line speaks against
     * the printing (it names a set the card isn't in, or a printing of another card: a name misread into a card
     * that happens to be printed once must not overrule a line that reads cleanly), or when another card's name is
     * one character away ("Flight" and "Blight"): then one misread letter is all that
     * separates two cards, and nothing here would notice it. The name index is asked for such a neighbour
     * ([NameClue.bestHasNearTwin]); the candidates are checked too, for clues built without one.
     *
     * A set code read without its number confirms nothing, and neither does a number read without its set. A card
     * with several printings in different sets has one printing in the set that was read, but one misread character
     * turns a set code into its sibling (`C13` into `C18`), and much-reprinted cards sit in many sibling sets. Only a
     * set and number that together name a printing can choose between a card's printings.
     */
    private fun onlyPrintingThatFits(
        name: NameClue?,
        collector: CollectorClue?,
        named: Printing?,
        printingsByCard: Map<OracleId, List<Printing>>,
    ): PrintingId? {
        val candidates = name?.candidates.orEmpty()
        val top = candidates.firstOrNull() ?: return null
        if (top.score < config.exactName) return null
        if (candidates.size > 1 && candidates[1].score > top.score - config.nameMargin) return null
        val topKey = NameNormalizer.matchKey(top.name)
        if (name?.bestHasNearTwin == true || candidates.drop(1).any { osaDistance(topKey, NameNormalizer.matchKey(it.name)) <= 1 }) return null
        // A line that names a printing of another card than the name's is half support each, not a confirmation.
        if (named != null && named.oracleId != top.oracleId) return null

        val only = printingsByCard[top.oracleId].orEmpty().singleOrNull() ?: return null
        if (collector?.setCode != null && collector.setCode != only.setCode) return null
        return only.id
    }

    /**
     * The best [Config.maxCandidates], still best first. When that would leave out a card that scores nearly as well
     * as the top one, that card's best printing takes the place of the lowest printing of a card listed more than
     * once: "Wrong card" (spec §5.8) should offer the other cards it could be, not five printings of one.
     */
    private fun withEveryCard(ranked: List<ScanCandidate>): List<ScanCandidate> {
        val picked = ranked.take(config.maxCandidates).toMutableList()
        val worthOffering = ranked.first().score * config.otherCardShare
        for (candidate in ranked.distinctBy { it.printing.oracleId }) {
            if (candidate.score < worthOffering) break
            if (picked.any { it.printing.oracleId == candidate.printing.oracleId }) continue
            val replaced = picked.indexOfLast { listed -> picked.count { it.printing.oracleId == listed.printing.oracleId } > 1 }
            if (replaced < 0) break
            picked[replaced] = candidate
        }
        return picked.sortedWith(RANKING)
    }

    private companion object {
        /**
         * By score; between equal scores, the default of spec §5.6: real cards before Art Series, non-promo before
         * promo, the most recent release first.
         */
        val RANKING: Comparator<ScanCandidate> =
            compareByDescending<ScanCandidate> { it.score }
                .thenBy { it.printing.isArtSeries }
                .thenBy { it.printing.isPromo }
                .thenByDescending { it.printing.releasedAt }
                .thenBy { it.printing.setCode.value }
                .thenBy { it.printing.collectorNumber }
                .thenBy { it.printing.id.value }
    }
}
