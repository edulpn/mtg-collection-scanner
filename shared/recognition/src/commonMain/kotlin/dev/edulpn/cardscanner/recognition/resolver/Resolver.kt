package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.scan.ScanCandidate
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.NameClue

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
 *   line) or every other card the name could be scores clearly lower. Otherwise, and for a printing
 *   that matches only the set or only the number, it is [Config.partialAgreement]. It is also 1.0 when the name is
 *   read exactly and this is the **only printing that fits** what was read: then there is nothing left for a
 *   collector line to tell apart. Not when the collector line names a printing of another card than the name's:
 *   then each has half support and both go to review.
 *
 * So a card is accepted without asking in two cases: the collector line names a printing of the card the name picks
 * out, or the name is exact and only one printing fits. A name alone can't choose between a card's printings, and a
 * collector line alone may be one misread digit away from another card; both go to review with the best guesses
 * first.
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
        val nameScores: Map<OracleId, Double> = name?.candidates.orEmpty().take(config.maxNameCards).associate { it.oracleId to it.score }
        val printingsByCard: Map<OracleId, List<Printing>> = nameScores.keys.associateWith { catalog.printingsOf(it) }

        val pool = LinkedHashMap<PrintingId, Printing>()
        named?.let { pool[it.id] = it }
        printingsByCard.values.forEach { printings -> printings.forEach { pool.getOrPut(it.id) { it } } }
        if (pool.isEmpty()) return ScanReading(emptyList(), 0.0, collector?.language, autoAccept = false)

        val onlyFit = onlyPrintingThatFits(name, collector, named, printingsByCard)
        // The collector line's printing only counts as confirmed when the name picks its card out: it is the name's best
        // card, and either the name was read exactly or every other card the name could be trails clearly. Otherwise a
        // number one digit off could be naming a neighbour the name fits just as well.
        val namePicksNamedOut = named == null || name == null || run {
            val top = nameScores.values.maxOrNull() ?: 0.0
            val namedScore = nameScores[named.oracleId] ?: 0.0
            namedScore == top && (top >= config.exactName ||
                nameScores.all { (card, score) -> card == named.oracleId || score < top - config.nameMargin })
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
        return ScanReading(candidates, confidence, collector?.language, autoAccept = confidence >= config.autoAcceptThreshold)
    }

    /**
     * When the name was read exactly: the card's one printing, or its one printing in the set that was read. Null
     * when several fit, when the card isn't in the set that was read (then the clues contradict each other), or when
     * the collector line (set and number) names a printing of another card than the name's: a name misread into a
     * card that happens to have one printing in the set must not overrule a line that reads cleanly.
     *
     * The number can't confirm a printing here. With the set, a number that named one of these printings is already
     * the collector line's printing; without the set it proves nothing, because much-reprinted cards have printings
     * a digit apart. It can only speak against: a number that is another printing's of the same card means the set
     * was misread (a sibling set, such as one Commander year for another), so nothing fits.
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
        // A line that names a printing of another card than the name's is half support each, not a confirmation.
        if (named != null && named.oracleId != top.oracleId) return null

        val printings = printingsByCard[top.oracleId].orEmpty()
        val fitting = collector?.setCode?.let { set -> printings.filter { it.setCode == set } } ?: printings
        val only = fitting.singleOrNull() ?: return null
        val numberIsAnotherPrintings = collector?.collectorNumber?.let { number ->
            only.collectorNumber != number && printings.any { it.collectorNumber == number }
        } ?: false
        return if (numberIsAnotherPrintings) null else only.id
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
