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
    fun sameNamePrintingsOneCollectorEditApartNeedReview() = runTest {
        val plains = aPrinting(82, name = "Plains", oracle = 82, setCode = "eoe", collectorNumber = "263")
        val anotherPlains = aPrinting(83, name = "Plains", oracle = 82, setCode = "eoe", collectorNumber = "268")
        val catalog = FakeCatalogStore(printings = listOf(plains, anotherPlains))
        val resolver = Resolver(catalog)

        val reading = resolver.resolve(Clues(nameClue(plains to 1.0), collectorClue("eoe", "268")))

        assertFalse(reading.autoAccept)
        assertEquals(anotherPlains, reading.best?.printing)
        assertTrue(reading.candidates.any { it.printing == plains })
    }

    @Test
    fun sameNamePrintingsWithTheSameNumberAndSetCodesOneEditApartNeedReview() = runTest {
        val original = aPrinting(84, name = "Sol Ring", oracle = 84, setCode = "c13", collectorNumber = "259")
        val sibling = aPrinting(85, name = "Sol Ring", oracle = 84, setCode = "c18", collectorNumber = "259")
        val resolver = Resolver(FakeCatalogStore(printings = listOf(original, sibling)))

        val reading = resolver.resolve(Clues(nameClue(original to 1.0), collectorClue("c18", "259")))

        assertFalse(reading.autoAccept)
        assertEquals(sibling, reading.best?.printing)
        assertTrue(reading.candidates.any { it.printing == original })
    }

    @Test
    fun twoCollectorEditsNeedReviewEvenWithAnExactName() = runTest {
        val correct = aPrinting(86, name = "The Theorist, Jace Beleren", oracle = 86, setCode = "fra", collectorNumber = "363")
        val sibling = aPrinting(87, name = correct.name, oracle = 86, setCode = "fra", collectorNumber = "443")
        val resolver = Resolver(FakeCatalogStore(printings = listOf(correct, sibling)))

        for (score in listOf(0.8, 1.0)) {
            val reading = resolver.resolve(Clues(nameClue(correct to score), collectorClue("fra", "443")))

            assertFalse(reading.autoAccept)
            assertEquals(sibling, reading.best?.printing)
            assertTrue(reading.candidates.any { it.printing == correct })
        }
    }

    @Test
    fun aListReprintThatShowsTheOriginalCollectorLineNeedsReview() = runTest {
        val original = aPrinting(88, name = "Expansion // Explosion", oracle = 88, setCode = "grn", collectorNumber = "224")
        val list = aPrinting(89, name = original.name, oracle = 88, setCode = "plst", collectorNumber = "GRN-224")
        val resolver = Resolver(FakeCatalogStore(printings = listOf(original, list)))

        val reading = resolver.resolve(Clues(nameClue(original to 1.0), collectorClue("grn", "224")))

        assertFalse(reading.autoAccept)
        assertEquals(original, reading.best?.printing)
        assertTrue(reading.candidates.any { it.printing == list })
    }

    @Test
    fun aStampedPromoThatShowsTheOriginalCollectorLineNeedsReview() = runTest {
        val original = aPrinting(93, name = "Magistrate's Scepter", oracle = 93, setCode = "m19", collectorNumber = "238")
        val promo = aPrinting(94, name = original.name, oracle = 93, setCode = "pm19", collectorNumber = "238s", isPromo = true)
        val resolver = Resolver(FakeCatalogStore(printings = listOf(original, promo)))

        val reading = resolver.resolve(Clues(nameClue(original to 1.0), collectorClue("m19", "238")))

        assertFalse(reading.autoAccept)
        assertEquals(original, reading.best?.printing)
        assertTrue(reading.candidates.any { it.printing == promo })
    }

    @Test
    fun aMysteryBoosterReprintOfTheSameArtNeedsReview() = runTest {
        val art = IllustrationId(testUuid(95))
        val original = aPrinting(95, name = "Counterspell", oracle = 95, setCode = "tmp", collectorNumber = "57").copy(illustrationId = art)
        val reprint = aPrinting(96, name = original.name, oracle = 95, setCode = "mb2", collectorNumber = "40").copy(illustrationId = art)
        val resolver = Resolver(FakeCatalogStore(printings = listOf(original, reprint)))

        val reading = resolver.resolve(Clues(nameClue(original to 1.0), collectorClue("tmp", "57")))

        assertFalse(reading.autoAccept)
        assertEquals(original, reading.best?.printing)
        assertTrue(reading.candidates.any { it.printing == reprint })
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
    fun aCardAndItsArtSeriesTwinAreToldApartByTheCollectorLineEvenWhenTheNameIsMisread() = runTest {
        // Recorded: art printed over the name gave "The Tieorisrce Beleren"; the Art Series card has the same name.
        val jace = aPrinting(90, name = "The Theorist, Jace Beleren", oracle = 90, setCode = "fra", collectorNumber = "363")
        val artCard = aPrinting(92, name = "The Theorist, Jace Beleren // The Theorist, Jace Beleren", oracle = 91, setCode = "afra", collectorNumber = "47", isArtSeries = true)
        val names = listOf(CardName(jace.oracleId, jace.name), CardName(artCard.oracleId, artCard.name), CardName(artCard.oracleId, "The Theorist, Jace Beleren"))
        val store = FakeCatalogStore(printings = listOf(jace, artCard), names = names)
        val reader = NameClueReader(TrigramNameMatcher(names))
        val parser = CollectorLineParser(setOf(SetCode.of("fra"), SetCode.of("afra")))

        val reading = Resolver(store).resolve(Clues(reader.read(TextReading("The Tieorisrce Beleren", 0.74)), parser.parse("MO363\nFRA EN MILES loHNSTON", 0.68)))

        assertEquals(jace, reading.best?.printing)
        assertTrue(reading.autoAccept)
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
    fun aSetWithoutItsNumberNeverPicksAPrintingByItself() = runTest {
        // Llanowar Elves has one printing in DOM, but one misread character makes a set code its sibling's.
        val oneInTheSet = resolve("Llanowar Elves", "DOM • EN")
        assertFalse(oneInTheSet.autoAccept)
        assertEquals(FixtureCatalog.elves, oneInTheSet.best?.printing)
        assertEquals(0.7, oneInTheSet.confidence, absoluteTolerance = 1e-9)

        val twoInTheSet = resolve("Invasion of Zendikar", "MOM • EN")
        assertFalse(twoInTheSet.autoAccept)
        assertEquals(0.7, twoInTheSet.confidence, absoluteTolerance = 1e-9)
        assertEquals(listOf(FixtureCatalog.invasion, FixtureCatalog.invasionShowcase), twoInTheSet.candidates.map { it.printing })
    }

    @Test
    fun anArtistCreditReadAsASetCodeAcceptsNothing() = runTest {
        // Only the artist's credit is legible. Credits are in small capitals, so "RAVEN" reads as the set RAV glued to
        // EN, where Remand has one printing.
        val remandRav = aPrinting(70, name = "Remand", oracle = 70, setCode = "rav", collectorNumber = "63", releasedAt = "2005-10-07")
        val remandMm2 = aPrinting(71, name = "Remand", oracle = 70, setCode = "mm2", collectorNumber = "56", releasedAt = "2015-05-22")
        val store = FakeCatalogStore(printings = listOf(remandRav, remandMm2), names = listOf(CardName(remandRav.oracleId, "Remand")))
        val parser = CollectorLineParser(setOf(SetCode.of("rav"), SetCode.of("mm2")))
        val reader = NameClueReader(TrigramNameMatcher(store.names))

        val reading = Resolver(store).resolve(Clues(reader.read(TextReading("Remand", 0.9)), parser.parse("> RAVEN MIMURA", 0.9)))

        assertEquals(remandRav, reading.best?.printing)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun aCardPrintedOnceIsStillAcceptedWhenItsSetWasReadWithoutTheNumber() = runTest {
        assertTrue(resolve("Aven Mindcensor Seer", "DOM • EN").autoAccept)
    }

    @Test
    fun aNameOneLetterFromAnotherCardsIsNotAcceptedOnTheNameAlone() = runTest {
        // Both cards were printed once. "Blight" misread as "Flight" is an exact name of the wrong card.
        val flight = aPrinting(80, name = "Flight", oracle = 80, setCode = "lea", collectorNumber = "58", releasedAt = "1993-08-05")
        val blight = aPrinting(81, name = "Blight", oracle = 81, setCode = "leg", collectorNumber = "89", releasedAt = "1994-06-01")
        val seer = FixtureCatalog.seer
        val store = FakeCatalogStore(printings = listOf(flight, blight, seer), names = listOf(flight, blight, seer).map { CardName(it.oracleId, it.name) })
        val reader = NameClueReader(TrigramNameMatcher(store.names))

        val short = Resolver(store).resolve(Clues(name = reader.read(TextReading("Flight", 0.9))))
        assertEquals(flight, short.best?.printing)
        assertFalse(short.autoAccept)

        // A name with no such neighbour is accepted as before.
        assertTrue(Resolver(store).resolve(Clues(name = reader.read(TextReading("Aven Mindcensor Seer", 0.9)))).autoAccept)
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

    @Test
    fun aNameThatWasNotPlacedIsNotAcceptedAlone() = runTest {
        // Printed once and read exactly, but nothing showed the line is the card's name and not a flavour text's attribution.
        val name = nameReader.read(TextReading("Aven Mindcensor Seer", 0.9))

        val alone = resolver.resolve(Clues(name = name, placed = false))
        assertFalse(alone.autoAccept)
        assertEquals("dom/55", alone.best?.printing?.key)
        // A collector line that names the same printing still confirms it.
        assertTrue(resolver.resolve(Clues(name = name, collector = collectorClue("dom", "55"), placed = false)).autoAccept)
    }

    @Test
    fun twoCardsCollectorLinesInThePictureAcceptNothing() = runTest {
        val name = nameReader.read(TextReading("Aven Mindcensor Seer", 0.9))

        val reading = resolver.resolve(Clues(name = name, collector = collectorClue("dom", "55"), crowded = true))

        assertFalse(reading.autoAccept)
        assertEquals("dom/55", reading.best?.printing?.key)
    }

    @Test
    fun aNearTwinTheNameIndexKnowsOfBlocksTheNameAlone() = runTest {
        // "Hex" isn't among the candidates: the index said it exists.
        val vex = aPrinting(90, name = "Vex", oracle = 90, setCode = "inv", collectorNumber = "84", releasedAt = "2000-10-02")
        val invasion = Resolver(FakeCatalogStore(printings = listOf(vex)))
        val name = NameClue("Vex", listOf(NameCandidate(vex.oracleId, "Vex", 1.0)), 0.9)

        assertTrue(invasion.resolve(Clues(name = name)).autoAccept)
        assertFalse(invasion.resolve(Clues(name = name.copy(bestHasNearTwin = true))).autoAccept)
    }

    @Test
    fun cardsThatShareANameDoNotCrowdOutAnotherNameTheTextCouldBe() = runTest {
        // The card is Creativity, #238; its number was read as 237, which is Conviction. Conviction has two tokens
        // of the same name, and the three of them must not fill every place the name's candidates have.
        val conviction = aPrinting(91, name = "Conviction", oracle = 91, setCode = "cmm", collectorNumber = "237")
        val tokenA = aPrinting(92, name = "Conviction", oracle = 92, setCode = "tcmm", collectorNumber = "1")
        val tokenB = aPrinting(93, name = "Conviction", oracle = 93, setCode = "acmm", collectorNumber = "1")
        val creativity = aPrinting(94, name = "Creativity", oracle = 94, setCode = "cmm", collectorNumber = "238")
        val masters = Resolver(FakeCatalogStore(printings = listOf(conviction, tokenA, tokenB, creativity)))

        val reading = masters.resolve(
            Clues(name = nameClue(conviction to 0.8, tokenA to 0.8, tokenB to 0.8, creativity to 0.8), collector = collectorClue("cmm", "237")),
        )

        assertFalse(reading.autoAccept)
        assertTrue(creativity in reading.candidates.map { it.printing })
    }
}
