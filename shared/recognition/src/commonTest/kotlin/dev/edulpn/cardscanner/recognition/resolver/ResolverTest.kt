package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameCandidate
import dev.edulpn.cardscanner.recognition.clues.NameClue
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.clues.TextReading
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResolverTest {
    private val catalog = FakeCatalogStore(printings = FixtureCatalog.printings, names = FixtureCatalog.names)
    private val resolver = Resolver(catalog)
    private val nameReader = NameClueReader(TrigramNameMatcher(FixtureCatalog.names))
    private val collectorParser = CollectorLineParser(FixtureCatalog.printings.map { it.setCode }.toSet())

    /** Text in, reading out: what the scan pipeline does once the text reader has run. */
    private suspend fun resolve(nameText: String?, collectorText: String?, confidence: Double = 0.9): ScanReading = resolver.resolve(
        Clues(
            name = nameText?.let { nameReader.read(TextReading(it, confidence)) },
            collector = collectorText?.let { collectorParser.parse(it, confidence) },
        ),
    )

    private fun nameClue(vararg candidates: Pair<Printing, Double>, confidence: Double = 0.9) =
        NameClue("text", candidates.map { (printing, score) -> NameCandidate(printing.oracleId, printing.name, score) }, confidence)

    private fun collectorClue(set: String?, number: String?, language: String? = "en", confidence: Double = 0.9) =
        CollectorClue(set?.let(SetCode::of), number?.let(::CollectorNumber), language?.let(::Language), rarity = null, confidence = confidence)

    private val Printing.key get() = "${setCode.value}/${collectorNumber.value}"

    @Test
    fun everyFixtureResolvesAsItSays() = runTest {
        val failures = clueFixtures.mapNotNull { fixture ->
            val reading = resolve(fixture.nameText, fixture.collectorText)
            val actual = Triple(reading.best?.printing?.key, reading.autoAccept, reading.language?.code)
            val expected = Triple(fixture.expected, fixture.autoAccept, fixture.language)
            if (actual == expected) null else "${fixture.description}: expected $expected but was $actual (confidence ${reading.confidence})"
        }

        assertEquals(emptyList(), failures)
    }

    @Test
    fun aCollectorLineAndANameThatAgreeAreConclusive() = runTest {
        val reading = resolve("Lightning Bolt", "117/331 R\n2X2 • EN")

        assertEquals(FixtureCatalog.bolt2x2, reading.best?.printing)
        assertEquals(1.0, reading.confidence)
        assertTrue(reading.autoAccept)
    }

    @Test
    fun aNameAloneCannotChooseBetweenPrintings() = runTest {
        val reading = resolve("Lightning Bolt", null)

        assertFalse(reading.autoAccept)
        assertEquals(0.4, reading.confidence, absoluteTolerance = 1e-9)
        // The default order of spec §5.6: the most recent printing that isn't a promo first, promos last.
        assertEquals(
            listOf(FixtureCatalog.bolt2x2, FixtureCatalog.boltClb, FixtureCatalog.boltM11, FixtureCatalog.boltM10, FixtureCatalog.boltPromo),
            reading.candidates.map { it.printing },
        )
    }

    @Test
    fun aCollectorLineAloneIsNotEnoughToAccept() = runTest {
        val reading = resolve(null, "117/331 R\n2X2 • EN")

        assertEquals(listOf(FixtureCatalog.bolt2x2), reading.candidates.map { it.printing })
        assertEquals(0.6, reading.confidence, absoluteTolerance = 1e-9)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun whenTheCluesDisagreeBothCardsAreOffered() = runTest {
        val reading = resolve("Lightning Helix", "168/269 C\nDOM • EN")

        assertFalse(reading.autoAccept)
        assertEquals(listOf(FixtureCatalog.helix, FixtureCatalog.elves), reading.candidates.map { it.printing }.take(2))
    }

    @Test
    fun aNumberOneDigitOffNeverBringsInTheNeighbouringCard() = runTest {
        // 238 read as 237: the collector line now names Talisman of Conviction, whose name is close to what was read.
        val reading = resolve("Talisman of Creativity", "U 0237\nCMM • EN")

        assertFalse(reading.autoAccept)
        assertEquals("Talisman of Creativity", reading.best?.printing?.name)
        assertTrue(reading.candidates.any { it.printing == FixtureCatalog.conviction })
    }

    @Test
    fun anExactNameDoesNotOverruleALineThatNamesAnotherCard() = runTest {
        val oneEach = Resolver(FakeCatalogStore(printings = listOf(FixtureCatalog.conviction, FixtureCatalog.creativity)))
        val name = nameClue(FixtureCatalog.creativity to 1.0, FixtureCatalog.conviction to 0.64)

        val reading = oneEach.resolve(Clues(name = name, collector = collectorClue("cmm", "237")))

        // The line names Conviction and the name another card: half support each, so both are offered.
        assertFalse(reading.autoAccept)
        assertEquals(FixtureCatalog.creativity, reading.best?.printing)
        assertTrue(reading.candidates.any { it.printing == FixtureCatalog.conviction })
    }

    @Test
    fun aNameMisreadIntoACardWithOnePrintingInTheSetDoesNotOverruleAReadableLine() = runTest {
        // The card is Blight (M10 #8), the name was read as "Flight", which has one printing in M10.
        val blight = aPrinting(80, name = "Blight", oracle = 80, setCode = "m10", collectorNumber = "8", releasedAt = "2009-07-17")
        val flight = aPrinting(81, name = "Flight", oracle = 81, setCode = "m10", collectorNumber = "50", releasedAt = "2009-07-17")
        val names = listOf(blight, flight).map { CardName(it.oracleId, it.name) }
        val resolver = Resolver(FakeCatalogStore(printings = listOf(blight, flight), names = names))
        val name = NameClueReader(TrigramNameMatcher(names)).read(TextReading("Flight", 0.9))
        val collector = CollectorLineParser(setOf(SetCode.of("m10"))).parse("C 0008\nM10 • EN", 0.9)

        val reading = resolver.resolve(Clues(name = name, collector = collector))

        assertFalse(reading.autoAccept)
        assertEquals(setOf(blight, flight), reading.candidates.map { it.printing }.toSet())
    }

    @Test
    fun aMisreadNameAndAMisreadNumberTogetherAreNotAccepted() = runTest {
        val reading = resolve("Phyrexian Ragar", "C 0103\nONE • EN")

        assertFalse(reading.autoAccept)
        assertEquals(listOf(FixtureCatalog.rager, FixtureCatalog.warhorse), reading.candidates.map { it.printing })
    }

    @Test
    fun aCollectorLinesCardThatIsOnlySecondByNameIsNotAccepted() = runTest {
        // Two cards fit the name almost equally; a number one digit off could name either, so the line can't pick one.
        val name = nameClue(FixtureCatalog.creativity to 0.93, FixtureCatalog.conviction to 0.9)

        val reading = resolver.resolve(Clues(name = name, collector = collectorClue("cmm", "237")))

        assertFalse(reading.autoAccept)
        val offered = reading.candidates.map { it.printing }
        assertTrue(FixtureCatalog.creativity in offered)
        assertTrue(FixtureCatalog.conviction in offered)
    }

    private val ikoria = aPrinting(70, name = "Invasion of Ikoria", oracle = 70, setCode = "mom", collectorNumber = "190", releasedAt = "2023-04-21")
    private val ixalan = aPrinting(71, name = "Invasion of Ixalan", oracle = 71, setCode = "mom", collectorNumber = "191", releasedAt = "2023-04-21")
    private val neighbours = listOf(ikoria, ixalan)

    @Test
    fun aNameThatFitsTwoCardsEquallyDoesNotAcceptTheOneTheCollectorLineNames() = runTest {
        // Glare left only "Invasion of I"; the number, misread, names Ixalan's printing.
        val names = neighbours.map { CardName(it.oracleId, it.name) }
        val resolver = Resolver(FakeCatalogStore(printings = neighbours, names = names))
        val name = NameClueReader(TrigramNameMatcher(names)).read(TextReading("Invasion of I", 0.9))
        val collector = CollectorLineParser(setOf(SetCode.of("mom"))).parse("U 0191\nMOM • EN", 0.9)

        val reading = resolver.resolve(Clues(name = name, collector = collector))

        assertFalse(reading.autoAccept)
        assertEquals(setOf(ikoria, ixalan), reading.candidates.map { it.printing }.toSet())
    }

    @Test
    fun aTieByNameIsNotBrokenByTheCollectorLine() = runTest {
        val name = nameClue(ikoria to 0.722, ixalan to 0.722)

        val reading = Resolver(FakeCatalogStore(printings = neighbours)).resolve(Clues(name = name, collector = collectorClue("mom", "191")))

        assertFalse(reading.autoAccept)
        assertEquals(setOf(ikoria, ixalan), reading.candidates.map { it.printing }.toSet())
    }

    @Test
    fun anExactNameIsNotOverruledByANeighbourWithinTheMargin() = runTest {
        val name = nameClue(ikoria to 1.0, ixalan to 0.985)

        val reading = Resolver(FakeCatalogStore(printings = neighbours)).resolve(Clues(name = name, collector = collectorClue("mom", "191")))

        assertFalse(reading.autoAccept)
    }

    @Test
    fun anExactNameAndTheCollectorLineNamingItIsStillAccepted() = runTest {
        val name = nameClue(ikoria to 1.0, ixalan to 0.985)

        val reading = Resolver(FakeCatalogStore(printings = neighbours)).resolve(Clues(name = name, collector = collectorClue("mom", "190")))

        assertEquals(ikoria, reading.best?.printing)
        assertTrue(reading.autoAccept)
    }

    @Test
    fun aNumberWithoutItsSetNeverPicksAPrintingByItself() = runTest {
        // The card is M10's 146, read as 149: that is M11's number.
        val reading = resolve("Lightning Bolt", "149/249 C")

        assertFalse(reading.autoAccept)
        assertEquals(FixtureCatalog.boltM11, reading.best?.printing)
        assertEquals(0.7, reading.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun anExactNameWithOnlyOnePrintingIsAccepted() = runTest {
        val reading = resolve("Aven Mindcensor Seer", null)

        assertEquals(FixtureCatalog.seer, reading.best?.printing)
        assertEquals(1.0, reading.confidence)
        assertTrue(reading.autoAccept)
    }

    @Test
    fun aMisreadNameOfACardPrintedOnceIsNotAccepted() = runTest {
        // One character off: close, but nothing else confirms it.
        val reading = resolve("Aven Mindcensor Seen", null)

        assertEquals(FixtureCatalog.seer, reading.best?.printing)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun theSetAloneAcceptsWhenTheCardHasOnePrintingInIt() = runTest {
        assertTrue(resolve("Llanowar Elves", "DOM • EN").autoAccept)

        val twoInTheSet = resolve("Invasion of Zendikar", "MOM • EN")
        assertFalse(twoInTheSet.autoAccept)
        assertEquals(0.7, twoInTheSet.confidence, absoluteTolerance = 1e-9)
        assertEquals(listOf(FixtureCatalog.invasion, FixtureCatalog.invasionShowcase), twoInTheSet.candidates.map { it.printing })
    }

    @Test
    fun aSetTheCardIsNotInIsAContradictionNotAConfirmation() = runTest {
        val reading = resolve("Aven Mindcensor Seer", "MOM • EN")

        assertEquals(FixtureCatalog.seer, reading.best?.printing)
        assertEquals(0.4, reading.confidence, absoluteTolerance = 1e-9)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun aNumberThatFitsNoPrintingOfTheCardIsTakenForAMisread() = runTest {
        // The card has one printing; the number read off it is wrong.
        assertTrue(resolve("Aven Mindcensor Seer", "C 0056").autoAccept)
    }

    @Test
    fun aSetMisreadAsItsSiblingIsCaughtByTheNumber() = runTest {
        // The card is C13's Sol Ring, number 259; "C13" was read as "C18", where Sol Ring is number 222.
        val c13 = aPrinting(60, name = "Sol Ring", oracle = 60, setCode = "c13", collectorNumber = "259", releasedAt = "2013-11-01")
        val c18 = aPrinting(61, name = "Sol Ring", oracle = 60, setCode = "c18", collectorNumber = "222", releasedAt = "2018-08-09")
        val commander = Resolver(FakeCatalogStore(printings = listOf(c13, c18)))

        val reading = commander.resolve(Clues(name = nameClue(c13 to 1.0), collector = collectorClue("c18", "259")))

        assertFalse(reading.autoAccept)
        assertEquals(setOf(c13, c18), reading.candidates.map { it.printing }.toSet())
    }

    @Test
    fun twoCardsWhoseNamesFitEquallyWellAreNeverAccepted() = runTest {
        val clue = nameClue(FixtureCatalog.seer to 1.0, FixtureCatalog.axe to 0.97)

        val reading = resolver.resolve(Clues(name = clue))

        assertFalse(reading.autoAccept)
        assertEquals(listOf(FixtureCatalog.seer, FixtureCatalog.axe), reading.candidates.map { it.printing })
    }

    @Test
    fun theNameMustAgreeWellEnoughWithTheCollectorLine() = runTest {
        val collector = collectorClue("2x2", "117")

        val weak = resolver.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 0.6), collector = collector))
        val fair = resolver.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 0.65), collector = collector))

        assertEquals(0.84, weak.confidence, absoluteTolerance = 1e-9)
        assertFalse(weak.autoAccept)
        assertEquals(0.86, fair.confidence, absoluteTolerance = 1e-9)
        assertTrue(fair.autoAccept)
    }

    @Test
    fun aClueTheReaderWasUnsureOfIsTreatedAsMissing() = runTest {
        val unsureCollector = resolver.resolve(
            Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0), collector = collectorClue("2x2", "117", language = "ja", confidence = 0.45)),
        )
        val unsureName = resolver.resolve(
            Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0, confidence = 0.3), collector = collectorClue("2x2", "117")),
        )

        assertEquals(0.4, unsureCollector.confidence, absoluteTolerance = 1e-9)
        assertNull(unsureCollector.language)
        assertEquals(0.6, unsureName.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun theLanguageOnTheCardIsReportedWithTheEnglishPrinting() = runTest {
        val reading = resolve(null, "U 0194\nMOM • JP")

        assertEquals(Language("ja"), reading.language)
        assertEquals(FixtureCatalog.invasion, reading.best?.printing)
        assertEquals(Language.ENGLISH, reading.best?.printing?.language)
    }

    @Test
    fun atMostFiveCandidatesBestFirstAndEveryCardTheNameCouldBeIsAmongThem() = runTest {
        val reading = resolve("Lightning", null)

        assertEquals(5, reading.candidates.size)
        assertEquals(reading.candidates.sortedByDescending { it.score }, reading.candidates)
        assertEquals(setOf("Lightning Bolt", "Lightning Helix", "Lightning Axe"), reading.candidates.map { it.printing.name }.toSet())
        assertFalse(reading.autoAccept)
    }

    @Test
    fun nothingReadIsAnEmptyReading() = runTest {
        assertEquals(ScanReading.UNREADABLE, resolver.resolve(Clues()))
        assertEquals(ScanReading.UNREADABLE, resolve("Zzzzqqq Xxxxwww", null))
    }

    @Test
    fun withNoCatalogInstalledNothingResolves() = runTest {
        val empty = Resolver(FakeCatalogStore())

        val reading = empty.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0), collector = collectorClue("2x2", "117")))

        assertTrue(reading.candidates.isEmpty())
        assertEquals(Language.ENGLISH, reading.language)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun anArtSeriesCardRanksBelowTheRealCardOfTheSameName() = runTest {
        val real = aPrinting(50, name = "Mystic Vista", oracle = 50, setCode = "mh2", collectorNumber = "250", releasedAt = "2021-06-18")
        val artCard = aPrinting(51, name = "Mystic Vista", oracle = 50, setCode = "amh2", collectorNumber = "12", releasedAt = "2021-06-18", isArtSeries = true)
        val both = Resolver(FakeCatalogStore(printings = listOf(artCard, real)))

        val reading = both.resolve(Clues(name = nameClue(real to 1.0)))

        assertEquals(listOf(real, artCard), reading.candidates.map { it.printing })
    }

    @Test
    fun theArtClueIsIgnoredUntilM3() = runTest {
        val art = ArtClue(listOf(ArtMatch(IllustrationId(testUuid(200_001)), 0.99)))

        assertEquals(resolve("Lightning Bolt", null), resolver.resolve(Clues(name = nameReader.read(TextReading("Lightning Bolt", 0.9)), art = art)))
    }

    @Test
    fun theWeightsAndTheThresholdAreConfigurable() = runTest {
        val nameOnly = Resolver(catalog, Resolver.Config(nameWeight = 1.0, collectorWeight = 0.0))
        val strict = Resolver(catalog, Resolver.Config(autoAcceptThreshold = 1.01))

        assertTrue(nameOnly.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0))).autoAccept)
        assertFalse(strict.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0), collector = collectorClue("2x2", "117"))).autoAccept)
        assertFailsWith<IllegalArgumentException> { Resolver.Config(nameWeight = 0.0, collectorWeight = 0.0) }
    }
}
