package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClue
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.clues.TextReading
import dev.edulpn.cardscanner.recognition.clues.parse
import dev.edulpn.cardscanner.recognition.clues.parseNumberOfTotal
import dev.edulpn.cardscanner.recognition.clues.read
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.names.NameNormalizer
import dev.edulpn.cardscanner.recognition.names.osaDistance
import dev.edulpn.cardscanner.recognition.resolver.Clues
import kotlin.math.abs

/**
 * Reads the clues off a card's text (spec §5.2, §5.5). The text reader read the whole picture; this decides which
 * lines are the name and which the collector line, by trying every template and keeping the reading the clues are
 * surest of.
 *
 * Which way up the card lies (spec §5.1) is decided first, and only by what stands at a card's bottom: a collector
 * line with its set code, an old frame's "number/total", the copyright line, or an old frame's "Illus." credit. How well a line fits a card's name
 * never decides it: a flavour text's attribution at the bottom of an upright card names a card too ("—Meloku the
 * Clouded Mirror"), and read as an upside-down card's name it would be accepted. With nothing at either end to go
 * by, both ways are tried and the clues say so ([Clues.placed]), which keeps the name from being accepted alone.
 *
 * Until the card's outline is found (M2c), nothing here knows where the card ends, so another card's text in the
 * picture is told only by what a single card can't show ([Clues.crowded]): a card prints its name, its language
 * line, its number with the rarity and its copyright line once each; it has a bottom at one end only, at most
 * [MAX_BOTTOM_ROWS] rows deep, with at most its set row under the copyright line and nothing under the set row; and
 * nothing at its bottom stands left of all its other text. And a card's text runs from its name to its bottom line,
 * with only the mana cost beside the name and the art under it: when anything stands above, beside or under the
 * name, or below the bottom line, the name isn't taken as placed ([Clues.placed]).
 *
 * Build a new extractor, with a new name reader and parser, after a catalog swap.
 */
class ClueExtractor(
    private val names: NameClueReader,
    private val collectorLines: CollectorLineParser,
    private val templates: List<CardTemplate> = CardTemplates.ALL,
) {
    /** What one template made of the card. */
    data class Extraction(val clues: Clues, val template: CardTemplate, val upsideDown: Boolean, val score: Double)

    /**
     * One line of text, placed for the templates: [box] is measured inside the rectangle the card's text covers
     * (see [CardTemplate]), or null when the picture held too little text to tell where the card is.
     */
    private class Placed(val text: String, val confidence: Double, val box: Region?, val sideways: Boolean) {
        fun turnedHalfRound() = Placed(text, confidence, box?.let { Region(1.0 - it.right, 1.0 - it.bottom, 1.0 - it.left, 1.0 - it.top) }, sideways)

        /** True when the line's middle is inside [region]. A line that couldn't be placed fits every region. */
        fun fits(region: Region): Boolean {
            val box = box ?: return true
            val x = (box.left + box.right) / 2
            val y = (box.top + box.bottom) / 2
            return x >= region.left && x <= region.right && y >= region.top && y <= region.bottom
        }
    }

    /** [frames] holds each frame of one capture's burst: the lines the text reader found in it. Null when no template reads anything. */
    fun extract(frames: List<List<TextLine>>): Extraction? {
        val asItLies = frames.filterNot(::showsOnlyCardBackBranding).map(::place)
        val turned = asItLies.map { lines -> lines.map { it.turnedHalfRound() } }
        val uprightAnchors = bottomAnchors(asItLies)
        val turnedAnchors = bottomAnchors(turned)
        // Equal counts say nothing: none either way, lines that couldn't be placed, or two cards lying head to foot.
        val known = uprightAnchors != turnedAnchors
        val orientations = listOfNotNull(
            (false to asItLies).takeIf { !known || uprightAnchors > turnedAnchors },
            (true to turned).takeIf { !known || turnedAnchors > uprightAnchors },
        )
        var best: Extraction? = null
        for ((upsideDown, orientation) in orientations) {
            for (template in templates) {
                val extraction = read(orientation, template, upsideDown) ?: continue
                if (best == null || extraction.score > best.score) best = extraction
            }
        }
        if (best == null) return null
        val lines = if (best.upsideDown) turned else asItLies
        // A bottom at both ends is two cards: one lying the other way round, or a neighbour's bottom edge above this card.
        val crowded = (uprightAnchors > 0 && turnedAnchors > 0) || lines.any(::holdsTwoCards)
        val placed = known && !best.template.sidewaysNames && lines.all { runsFromNameToBottom(it, best.clues.name) }
        return best.copy(clues = best.clues.copy(placed = placed, crowded = crowded))
    }

    /** The logo and Deckmaster mark are enough to identify a card back when there is no other text. */
    private fun showsOnlyCardBackBranding(lines: List<TextLine>): Boolean {
        val labels = lines.map { it to NameNormalizer.normalize(it.text).replace(" ", "") }.filter { it.second.isNotEmpty() }
        val logo = labels.firstOrNull { (_, text) -> text in GATHERING_LOGO }?.first ?: return false
        val mark = labels.singleOrNull { (_, text) ->
            text.startsWith("deck") && text.length in 8..13 && osaDistance(text, "deckmaster") <= 4
        }?.first ?: return false
        val gap = abs(logo.box.bottom - mark.box.bottom)
        // The two marks are far apart. Allow short logo and trademark fragments near the Gathering line.
        return gap >= 0.12 && labels.all { (line, text) ->
            line === logo || line === mark ||
                (text.length <= 7 && text.all(Char::isLetter) && abs(line.box.bottom - logo.box.bottom) < gap / 2)
        }
    }

    /**
     * How much of what stands at a card's bottom is at the bottom of [frames]: a collector line that names a set (or
     * an old frame's "number/total") in a template's collector region, and the copyright line or an old frame's
     * artist credit in the lower half.
     */
    private fun bottomAnchors(frames: List<List<Placed>>): Int {
        val collectorLine = templates.any { template -> collectorIn(frames, template)?.let { it.setCode != null || template.collectorStyle == CollectorStyle.NUMBER_OF_TOTAL } == true }
        val bottomLine = frames.any { lines ->
            lines.any { line -> !line.sideways && line.box != null && (line.box.top + line.box.bottom) / 2 > 0.5 && BOTTOM_LINE.containsMatchIn(line.text) }
        }
        return (if (collectorLine) 1 else 0) + (if (bottomLine) 1 else 0)
    }

    /**
     * True when [lines] hold something a card prints once, twice: a line with its language (`EOC • EN`, `PRM ★ EN`),
     * a number with its rarity (`R 0147`) in the bottom band, the copyright line, or, in the upper half, the names of
     * two different cards. Also when the bottom is too deep or too wide for one card: a line stands wholly below the
     * set-and-language line, which is a card's last; more than one row stands below the copyright line (frames since
     * 2015 print it beside the number, above the set, on cards without a power and toughness); more than
     * [MAX_BOTTOM_ROWS] rows of text begin at the first bottom line; or a line in the bottom band stands wholly to
     * the left of everything above it, where a card has no text (a neighbour's collector rows beside this card's).
     * A piece of a few characters is left out of that last check: the card's own number, read on its own, can start
     * a digit's width left of the text above it when the card lies a little turned.
     */
    private fun holdsTwoCards(lines: List<Placed>): Boolean {
        val upright = lines.filterNot { it.sideways }
        val languageLines = upright.filter { collectorLines.parse(it.text)?.language != null }
        val copyrightLines = upright.filter { COPYRIGHT.containsMatchIn(it.text) }
        // Only in the bottom band: the mana cost and short rules lines can read like one (`1 R`, `U 1`, `1/1 R`).
        val numberLines = upright.filter { (it.box == null || (it.box.top + it.box.bottom) / 2 >= BOTTOM_STARTS) && isNumberWithRarity(it) }
        if (languageLines.size > 1 || copyrightLines.size > 1 || numberLines.size > 1) return true
        val lastLines = languageLines.filter(::namesSetAndLanguage).mapNotNull { it.box }
        if (lastLines.any { last -> upright.any { line -> line.box != null && line.box.top >= last.bottom } }) return true
        val boxes = upright.mapNotNull { it.box }
        // Under the copyright line a card has its set row at most.
        if (copyrightLines.mapNotNull { it.box }.any { copyright -> rows(boxes.filter { it.top >= copyright.bottom }) > 1 }) return true
        val leftMargin = boxes.filter { (it.top + it.bottom) / 2 < BOTTOM_STARTS }.minOfOrNull { it.left }
        val leftOfTheCard = upright.filter { line ->
            val box = line.box ?: return@filter false
            leftMargin != null && (box.top + box.bottom) / 2 >= BOTTOM_STARTS && box.right <= leftMargin && line.text.trim().length > MAX_PIECE_LENGTH
        }
        if (leftOfTheCard.isNotEmpty()) return true
        val firstBottomLine = (languageLines + copyrightLines + numberLines + upright.filter { BOTTOM_LINE.containsMatchIn(it.text) })
            .mapNotNull { it.box }.minByOrNull { it.top }
        if (firstBottomLine != null && rows(boxes.filter { it.top >= firstBottomLine.top }) > MAX_BOTTOM_ROWS) return true
        val named = upright.filter { it.box != null && (it.box.top + it.box.bottom) / 2 < 0.5 }
            .mapNotNull { line -> names.read(TextReading(line.text, line.confidence))?.candidates?.first() }
            .filter { it.score >= ALSO_A_NAME }
        return named.distinctBy { it.oracleId }.size > 1 && named.distinctBy { it.name }.size > 1
    }

    /** How many rows [boxes] stand in: boxes side by side are one row. */
    private fun rows(boxes: List<Region>): Int {
        var count = 0
        var rowBottom = Double.NEGATIVE_INFINITY
        for (box in boxes.sortedBy { it.top }) {
            if ((box.top + box.bottom) / 2 > rowBottom) count++
            rowBottom = maxOf(rowBottom, box.bottom)
        }
        return count
    }

    private fun namesSetAndLanguage(line: Placed): Boolean = collectorLines.parse(line.text)?.let { it.setCode != null && it.language != null } == true

    private fun isNumberWithRarity(line: Placed): Boolean =
        line.text.length <= MAX_NUMBER_ROW_LENGTH && collectorLines.parse(line.text)?.let { it.collectorNumber != null && it.rarity != null } == true

    /** A line only a card's bottom has: see [bottomAnchors]. */
    private fun isBottomLine(line: Placed): Boolean =
        BOTTOM_LINE.containsMatchIn(line.text) || namesSetAndLanguage(line) || isNumberWithRarity(line) || collectorLines.parseNumberOfTotal(line.text) != null

    /**
     * True when the text of [lines] begins with the line [name] was read from and ends with a bottom line: nothing
     * stands wholly above the name's line, nothing wholly below the lowest bottom line, nothing under the name
     * where a card has its art (a second name bar would), and nothing beside the name but its mana cost (a second
     * name bar, half read, would). The regions are measured inside the rectangle all the text covers, which is the
     * card's only if this holds.
     */
    private fun runsFromNameToBottom(lines: List<Placed>, name: NameClue?): Boolean {
        val boxes = lines.filterNot { it.sideways }.mapNotNull { it.box }
        val nameLine = lines.filter { !it.sideways && it.box != null && it.text == name?.text }.minByOrNull { it.box!!.top } ?: return false
        val nameBox = nameLine.box!!
        val besideTheName = lines.filter { it !== nameLine && !it.sideways && it.box != null && it.box.top < nameBox.bottom && it.box.bottom > nameBox.top }
        if (besideTheName.any { it.text.trim().length > MAX_MANA_COST_LENGTH }) return false
        val lastBottom = lines.filter { !it.sideways && it.box != null && isBottomLine(it) }.maxOfOrNull { it.box!!.bottom } ?: return false
        // The first surviving line can belong to the text box. Look for a type line between the art and footer
        // as evidence of a title above it. Some older Aura frames put their Enchant line there.
        val hasTypeLine = lines.any { line ->
            val box = line.box
            if (line.sideways || box == null || !TYPE_LINE.containsMatchIn(line.text)) return@any false
            val middle = (box.top + box.bottom) / 2
            middle >= ART_ENDS && middle < BOTTOM_STARTS
        }
        return hasTypeLine && boxes.none { it.bottom <= nameBox.top } &&
            boxes.none { it.top >= lastBottom } &&
            boxes.none { it.top >= nameBox.bottom && (it.top + it.bottom) / 2 < ART_ENDS }
    }

    /**
     * Measures each line inside the rectangle all the text covers, instead of inside the picture. A card's text runs
     * from its name to its collector line, so that rectangle is the card's printed area wherever the card lies in
     * the picture and however large it is there: zoomed out, off the guide, or beside the middle of the stand. With
     * too little text to span a card (a glared card with one legible line), the lines can't be placed, and what
     * they say has to decide.
     */
    private fun place(lines: List<TextLine>): List<Placed> {
        if (lines.isEmpty()) return emptyList()
        val left = lines.minOf { it.box.left }
        val top = lines.minOf { it.box.top }
        val width = lines.maxOf { it.box.right } - left
        val height = lines.maxOf { it.box.bottom } - top
        val spansACard = height >= MIN_TEXT_HEIGHT && width > 0.0
        return lines.map { line ->
            val box = line.box
            val placed = if (!spansACard) {
                null
            } else {
                Region(
                    left = ((box.left - left) / width).coerceIn(0.0, 1.0),
                    top = ((box.top - top) / height).coerceIn(0.0, 1.0),
                    right = ((box.right - left) / width).coerceIn(0.0, 1.0),
                    bottom = ((box.bottom - top) / height).coerceIn(0.0, 1.0),
                ).takeIf { it.left < it.right && it.top < it.bottom }
            }
            // Sideways text: its box in the picture is taller than wide.
            Placed(line.text, line.confidence, placed, sideways = box.bottom - box.top > box.right - box.left)
        }
    }

    private fun read(frames: List<List<Placed>>, template: CardTemplate, upsideDown: Boolean): Extraction? {
        val name = template.nameBars.firstNotNullOfOrNull { bar -> nameIn(frames, bar, template.sidewaysNames) }
        val collector = collectorIn(frames, template)
        if (name == null && collector == null) return null
        return Extraction(Clues(name, collector), template, upsideDown, score(name, collector))
    }

    private fun collectorIn(frames: List<List<Placed>>, template: CardTemplate): CollectorClue? {
        val region = template.collectorLine ?: return null
        val readings = frames.mapNotNull { lines -> textIn(lines, region) }
        return when (template.collectorStyle) {
            CollectorStyle.SET_AND_NUMBER -> collectorLines.parse(readings)
            CollectorStyle.NUMBER_OF_TOTAL -> collectorLines.parseNumberOfTotal(readings)
        }
    }

    /**
     * The name in [bar]: every line there is tried, because the bar also catches a sleeve's logo or the mana cost
     * read as a line of its own, and the line that is a card's name says so itself. Text running the other way than
     * the frame prints its names is never one: a split card's sideways names aren't an upright card's name, and an
     * upright card's rules text isn't a split card's.
     *
     * When a second line in the bar is a card's name as well (another card's name bar is in the picture), that card
     * joins the candidates: two names that fit equally well must not be settled by the order the lines came in.
     */
    private fun nameIn(frames: List<List<Placed>>, bar: Region, sideways: Boolean): NameClue? {
        val perLine = frames.map { lines ->
            lines.filter { it.fits(bar) && it.sideways == sideways }
                .mapNotNull { line -> names.read(TextReading(line.text, line.confidence))?.let { line to it } }
        }
        val chosen = perLine.map { read -> read.maxByOrNull { (_, clue) -> clue.candidates.first().score } }
        val clue = names.read(chosen.filterNotNull().map { (line, _) -> TextReading(line.text, line.confidence) }) ?: return null
        // Only the other lines of a frame: what the frames of a burst read differently is settled by their vote.
        val alsoNames = perLine.flatMapIndexed { frame, read -> read.filter { it !== chosen[frame] } }
            .map { (_, other) -> other.candidates.first() }
            .filter { it.score >= ALSO_A_NAME }
        // Best first; between equal scores the chosen line's own candidates stay ahead.
        val candidates = (clue.candidates + alsoNames).groupBy { it.oracleId }.map { (_, same) -> same.maxBy { it.score } }.sortedByDescending { it.score }
        return clue.copy(candidates = candidates)
    }

    /**
     * The upright lines in [region] as the text of one block, top to bottom. Pieces the text reader returned
     * separately though they stand side by side (`311` and `R`) are put back on one line, left to right.
     */
    private fun textIn(lines: List<Placed>, region: Region): TextReading? {
        val inside = lines.filter { it.fits(region) && !it.sideways }
        if (inside.isEmpty()) return null
        val unplaced = inside.filter { it.box == null }
        val rows = mutableListOf<MutableList<Placed>>()
        for (line in inside.filter { it.box != null }.sortedBy { it.box!!.top }) {
            val box = line.box!!
            val middle = (box.top + box.bottom) / 2
            val row = rows.lastOrNull()?.takeIf { row -> row.any { middle >= it.box!!.top && middle <= it.box.bottom } }
            if (row != null) row += line else rows += mutableListOf(line)
        }
        val text = (rows.map { row -> row.sortedBy { it.box!!.left }.joinToString(" ") { it.text } } + unplaced.map { it.text }).joinToString("\n")
        return TextReading(text, inside.minOf { it.confidence })
    }

    /** How much the clues say: the name's fit, and how much of the collector line was read. Each is worth up to 1. */
    private fun score(name: NameClue?, collector: CollectorClue?): Double {
        val nameScore = name?.let { it.candidates.first().score * it.confidence } ?: 0.0
        val collectorScore = collector?.let {
            listOfNotNull(it.setCode, it.collectorNumber, it.language).size / 3.0 * it.confidence
        } ?: 0.0
        return nameScore + collectorScore
    }

    private companion object {
        val GATHERING_LOGO = setOf("thegathering", "magicthegathering")

        /** Text covering less of the picture's height than this isn't a whole card's text. */
        const val MIN_TEXT_HEIGHT = 0.25

        /** A second line in the name bar that fits a card's name at least this well is taken for a name too. */
        const val ALSO_A_NAME = 0.9

        /** From its first bottom line down a card has two rows (three with a second legal line), never more. */
        const val MAX_BOTTOM_ROWS = 3

        /** Under the name bar a card has its art, and no text, down to at least this share of the text's height. */
        const val ART_ENDS = 0.3

        /** Where a card's bottom lines begin, as a share of the text's height: the collector rows are the last 8 %. */
        const val BOTTOM_STARTS = 0.85

        /** A piece of the collector line read on its own: `322`, `R`. */
        const val MAX_PIECE_LENGTH = 3

        /** A mana cost read as text beside the name is short: `3e0`, `1UUU`. */
        const val MAX_MANA_COST_LENGTH = 6

        /** A number with its rarity is a short line: `R 0147`, `238/280 R`. Rules text with a number in it is longer. */
        const val MAX_NUMBER_ROW_LENGTH = 12

        val COPYRIGHT = Regex("wizards\\s+of\\s+the\\s+coast", RegexOption.IGNORE_CASE)

        val TYPE_LINE = Regex(
            "^\\s*(?:(?:Basic|Legendary|Snow|World|Ongoing|Token|Kindred|Tribal)\\s+)*" +
                "(?:Artifact|Battle|Creature|Enchantment|Instant|Land|Planeswalker|Sorcery|Interrupt|Summon|Enchant)\\b",
        )

        /**
         * Lines only a card's bottom has: the copyright line ("TM & © 2026 Wizards of the Coast", whatever its symbols
         * were read as), and the artist credit of the frames before 2003 ("Illus. Greg Staples", also read "Ilus,").
         */
        val BOTTOM_LINE = Regex("wizards\\s+of\\s+the\\s+coast|^\\s*Il{1,2}us\\b", RegexOption.IGNORE_CASE)
    }
}
