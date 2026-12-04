package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.recognition.resolver.Resolver
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The whole text path, from what ML Kit read off the owner's cards to a ranked reading (spec §11.2). */
class RecordedCapturesTest {
    private val catalog = FakeCatalogStore(printings = RecordedCatalog.printings, names = RecordedCatalog.names)
    private val extractor = ClueExtractor(
        NameClueReader(TrigramNameMatcher(RecordedCatalog.names)),
        CollectorLineParser(RecordedCatalog.printings.map { it.setCode }.toSet()),
    )
    private val resolver = Resolver(catalog)

    @Test
    fun everyRecordedCaptureResolvesAsItSays() = runTest {
        val failures = recordedCaptures.mapNotNull { capture ->
            val extraction = extractor.extract(listOf(capture.lines))
            val reading = extraction?.let { resolver.resolve(it.clues) }
            val best = reading?.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" }
            val actual = listOf(best, reading?.autoAccept ?: false, extraction?.template?.id, extraction?.upsideDown ?: false)
            val expected = listOf(capture.expected, capture.autoAccept, capture.template, capture.upsideDown)
            if (actual == expected) null else "${capture.description}: expected $expected but was $actual"
        }

        assertEquals(emptyList(), failures)
    }

    @Test
    fun nothingRecordedIsAcceptedAsTheWrongPrinting() = runTest {
        // The target of spec §5.9 that matters most: a wrong printing is never committed without asking.
        val wronglyAccepted = recordedCaptures.filter { capture ->
            val reading = extractor.extract(listOf(capture.lines))?.let { resolver.resolve(it.clues) }
            val best = reading?.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" }
            reading?.autoAccept == true && best != capture.actualPrinting
        }

        assertEquals(emptyList(), wronglyAccepted.map { it.description })
        assertTrue(recordedCaptures.isNotEmpty())
    }

    @Test
    fun aCardNamedInTheTextBoxOfARecordedCardIsNotTakenForItsName() = runTest {
        // What a flavour text's attribution does: the last line of the List card's text box now names a card that was
        // printed once. Read as an upside-down card's name it would be accepted; the "Illus." line says which end is up.
        val capture = recordedCaptures.single { it.description.startsWith("a card from The List") }
        val lines = capture.lines.map { if (it.text == "-1/+1 until end of turn.") it.copy(text = "Aura of Dominion") else it }

        val extraction = assertNotNull(extractor.extract(listOf(lines)))
        val reading = resolver.resolve(extraction.clues)

        assertEquals(false, extraction.upsideDown)
        assertEquals(false, reading.autoAccept)
        assertEquals(capture.expected, reading.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" })
    }

    @Test
    fun aSecondCardsCollectorLineUnderARecordedCardsAcceptsNothing() = runTest {
        // Another printing of the same card lies just below, its collector line in the picture too. The name fits
        // both and each line names a real printing, so nothing here can tell which line is this card's.
        val capture = recordedCaptures.first { it.expected == "eoc/147" }
        val below = listOf(
            TextLine("R 0338", Region(0.371, 0.958, 0.445, 0.97), 0.78),
            TextLine("TDC • EN SOMEONE ELSE", Region(0.372, 0.972, 0.618, 0.989), 0.64),
        )

        val reading = resolver.resolve(assertNotNull(extractor.extract(listOf(capture.lines + below))).clues)

        assertEquals(false, reading.autoAccept)
    }

    /**
     * What a second card in the picture adds, at several distances above and below a recorded card's own text and
     * to the left and right of its first and last lines: the name of a card that was printed once, the collector
     * rows of every other printing of the recorded card, and a card's bottom edge (its copyright line and a power
     * and toughness).
     */
    private fun neighbours(capture: RecordedCapture): List<Pair<String, List<TextLine>>> {
        val top = capture.lines.minOf { it.box.top }
        val bottom = capture.lines.maxOf { it.box.bottom }
        val left = capture.lines.minOf { it.box.left }
        val right = capture.lines.maxOf { it.box.right }
        val card = RecordedCatalog.printings.firstOrNull { "${it.setCode.value}/${it.collectorNumber.value}" == capture.actualPrinting }
        val siblings = RecordedCatalog.printings.filter { it.oracleId == card?.oracleId && it.id != card?.id && it.collectorNumber.value.all(Char::isDigit) }
        val added = mutableListOf<Pair<String, List<TextLine>>>()
        for (gap in listOf(0.005, 0.01, 0.02, 0.03, 0.04, 0.06, 0.08, 0.10, 0.15, 0.20)) {
            // Each block is 0.04 of the picture high; [y] is its upper edge.
            for ((side, y) in listOf("above" to top - gap - 0.04, "below" to bottom + gap)) {
                if (y < 0.0 || y + 0.04 > 1.0) continue
                fun row(text: String, from: Double, to: Double, upper: Boolean) =
                    TextLine(text, Region(left + from, if (upper) y else y + 0.022, left + to, if (upper) y + 0.018 else y + 0.04), 0.85)
                added += "a name $gap $side" to listOf(row("Aura of Dominion", 0.0, 0.3, upper = side == "below"))
                added += "a bottom edge $gap $side" to listOf(row("2/2", 0.4, 0.45, upper = true), row("TM & © 2025 Wizards of the Coast", 0.2, 0.5, upper = false))
                siblings.forEach { sibling ->
                    val number = sibling.collectorNumber.value.padStart(4, '0')
                    val set = sibling.setCode.value.uppercase()
                    added += "$set $number $gap $side" to listOf(row("R $number", 0.0, 0.08, upper = true), row("$set • EN SOMEONE ELSE", 0.0, 0.25, upper = false))
                }
            }
        }
        // Beside the card: level with its first line and with its last, which are its name and its collector rows
        // when the card lies upright, and the other way round when it doesn't.
        for (gap in listOf(0.01, 0.05, 0.1)) {
            for ((level, y) in listOf("first" to top, "last" to bottom - 0.04)) {
                for ((side, x) in listOf("left" to left - gap - 0.3, "right" to right + gap)) {
                    if (x < 0.0 || x + 0.3 > 1.0) continue
                    fun row(text: String, width: Double, upper: Boolean) =
                        TextLine(text, Region(x, if (upper) y else y + 0.022, x + width, if (upper) y + 0.018 else y + 0.04), 0.85)
                    added += "a name $gap $side of the $level line" to listOf(row("Aura of Dominion", 0.3, upper = true))
                    siblings.forEach { sibling ->
                        val number = sibling.collectorNumber.value.padStart(4, '0')
                        val set = sibling.setCode.value.uppercase()
                        added += "$set $number $gap $side of the $level line" to listOf(row("R $number", 0.08, upper = true), row("$set • EN SOMEONE ELSE", 0.25, upper = false))
                        added += "$set $number without its language $gap $side of the $level line" to listOf(row("R $number", 0.08, upper = true), row("$set •", 0.06, upper = false))
                    }
                }
            }
        }
        return added
    }

    @Test
    fun aSecondCardsTextAboveOrBelowARecordedCardIsNeverAcceptedForIt() = runTest {
        val wronglyAccepted = recordedCaptures.flatMap { capture ->
            neighbours(capture).mapNotNull { (what, lines) ->
                val reading = extractor.extract(listOf(capture.lines + lines))?.let { resolver.resolve(it.clues) }
                val best = reading?.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" }
                "${capture.description.take(40)}… with $what: $best".takeIf { reading?.autoAccept == true && best != capture.actualPrinting }
            }
        }

        assertEquals(emptyList(), wronglyAccepted)
    }

    @Test
    fun aCopyrightLineReadWholeBesideTheNumberIsStillOneCard() = runTest {
        // The 2025 card's copyright line stands level with its number, above the set row, and the picture's edge cut
        // it down to "2023 W vard". Read whole, it must not look like a second card's bottom.
        val capture = recordedCaptures.first { it.expected == "eoc/147" }
        val whole = capture.lines.map { if (it.text == "2023 W vard") it.copy(text = "TM & © 2025 Wizards of the Coast", box = it.box.copy(left = 0.7)) else it }
        assertTrue(whole != capture.lines)

        val reading = resolver.resolve(assertNotNull(extractor.extract(listOf(whole))).clues)

        assertTrue(reading.autoAccept)
        assertEquals(capture.expected, reading.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" })
    }

    @Test
    fun aCardNumberedWithOneDigitReadOnItsOwnIsStillOneCard() = runTest {
        // The hand-held card's number came back as its own piece, starting just left of the text above it. With one
        // digit instead of three, that piece stands wholly left of everything above it: it is still the card's own.
        val capture = recordedCaptures.single { it.description.startsWith("held by hand") }
        val oneDigit = capture.lines.map { if (it.text == "322") it.copy(text = "3", box = it.box.copy(right = it.box.left + 0.009)) else it }
        assertTrue(oneDigit != capture.lines)

        assertEquals(false, assertNotNull(extractor.extract(listOf(oneDigit))).clues.crowded)
    }

    @Test
    fun aNeighboursBottomEdgeAboveDoesNotTurnARecordedCardRound() = runTest {
        // The List card with a card's name where its text box ends, and another card's bottom edge above its name:
        // two bottoms in one picture are two cards, not a card lying upside down.
        val capture = recordedCaptures.single { it.description.startsWith("a card from The List") }
        val planted = capture.lines.map { if (it.text == "-1/+1 until end of turn.") it.copy(text = "Aura of Dominion") else it }
        val edge = neighbours(capture).filter { (what, _) -> what.startsWith("a bottom edge") && what.endsWith("above") }
        assertTrue(edge.isNotEmpty())

        edge.forEach { (what, lines) ->
            assertEquals(false, resolver.resolve(assertNotNull(extractor.extract(listOf(planted + lines))).clues).autoAccept, what)
        }
    }
}
