package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.testing.aPrinting

/**
 * Clue fixtures (spec §11.2): the text a text reader returns for a card's name bar and collector line, and the
 * printing it should resolve to. These are written by hand from how the cards are printed. M2b adds fixtures
 * recorded from the owner's cards in the stand; the photos themselves are never committed.
 */
data class ClueFixture(
    val description: String,
    /** The name bar's text; null when glare left nothing to read. */
    val nameText: String?,
    /** The collector line's text; null on frames without one, or when it was glared out. */
    val collectorText: String?,
    /** The best candidate, as `set/number`; null when there should be none. */
    val expected: String?,
    val autoAccept: Boolean,
    val language: String? = null,
)

/** A small catalog with the cases that matter: reprints, a promo, a card printed once, two printings in one set. */
object FixtureCatalog {
    val boltM10 = aPrinting(1, name = "Lightning Bolt", oracle = 1, setCode = "m10", collectorNumber = "146", releasedAt = "2009-07-17")
    val boltM11 = aPrinting(2, name = "Lightning Bolt", oracle = 1, setCode = "m11", collectorNumber = "149", releasedAt = "2010-07-16")
    val bolt2x2 = aPrinting(3, name = "Lightning Bolt", oracle = 1, setCode = "2x2", collectorNumber = "117", releasedAt = "2022-07-08")
    val boltClb = aPrinting(4, name = "Lightning Bolt", oracle = 1, setCode = "clb", collectorNumber = "187", releasedAt = "2022-06-10")
    val boltPromo = aPrinting(5, name = "Lightning Bolt", oracle = 1, setCode = "pf25", collectorNumber = "1", releasedAt = "2025-02-01", isPromo = true)
    val helix = aPrinting(6, name = "Lightning Helix", oracle = 2, setCode = "2x2", collectorNumber = "240", releasedAt = "2022-07-08")
    val axe = aPrinting(7, name = "Lightning Axe", oracle = 3, setCode = "soi", collectorNumber = "170", releasedAt = "2016-04-08")

    /** Printed once. */
    val seer = aPrinting(8, name = "Aven Mindcensor Seer", oracle = 4, setCode = "dom", collectorNumber = "55", releasedAt = "2018-04-27")

    /** Two printings in one set: the regular one and a showcase one. */
    val invasion = aPrinting(9, name = "Invasion of Zendikar", oracle = 5, setCode = "mom", collectorNumber = "194", releasedAt = "2023-04-21")
    val invasionShowcase = aPrinting(10, name = "Invasion of Zendikar", oracle = 5, setCode = "mom", collectorNumber = "309", releasedAt = "2023-04-21")
    val elves = aPrinting(11, name = "Llanowar Elves", oracle = 6, setCode = "dom", collectorNumber = "168", releasedAt = "2018-04-27")
    val elvesM19 = aPrinting(12, name = "Llanowar Elves", oracle = 6, setCode = "m19", collectorNumber = "314", releasedAt = "2018-07-13")
    val fire = aPrinting(13, name = "Fire // Ice", oracle = 7, setCode = "mh2", collectorNumber = "290", releasedAt = "2021-06-18")

    /** Neighbours in one set: numbered alphabetically, so they are a digit apart and their names are alike. */
    val conviction = aPrinting(14, name = "Talisman of Conviction", oracle = 8, setCode = "cmm", collectorNumber = "237", releasedAt = "2023-08-04")
    val creativity = aPrinting(15, name = "Talisman of Creativity", oracle = 9, setCode = "cmm", collectorNumber = "238", releasedAt = "2023-08-04")
    val creativityEtched = aPrinting(16, name = "Talisman of Creativity", oracle = 9, setCode = "cmm", collectorNumber = "638", releasedAt = "2023-08-04")
    val rager = aPrinting(17, name = "Phyrexian Rager", oracle = 10, setCode = "one", collectorNumber = "102", releasedAt = "2023-02-10")
    val warhorse = aPrinting(18, name = "Phyrexian Warhorse", oracle = 11, setCode = "one", collectorNumber = "103", releasedAt = "2023-02-10")

    val printings: List<Printing> = listOf(
        boltM10, boltM11, bolt2x2, boltClb, boltPromo, helix, axe, seer, invasion, invasionShowcase, elves, elvesM19, fire,
        conviction, creativity, creativityEtched, rager, warhorse,
    )

    /** Like the catalog's `names`: every card name, and each face of a split card. */
    val names: List<CardName> =
        printings.map { CardName(it.oracleId, it.name) }.distinct() + listOf(CardName(fire.oracleId, "Fire"), CardName(fire.oracleId, "Ice"))
}

val clueFixtures: List<ClueFixture> = listOf(
    ClueFixture("2014 layout, both clues clean", "Llanowar Elves", "168/269 C\nDOM • EN ✎ Chris Rahn", "dom/168", autoAccept = true, language = "en"),
    ClueFixture("2023 layout, both clues clean", "Invasion of Zendikar", "U 0194\nMOM • EN ✎ Someone", "mom/194", autoAccept = true, language = "en"),
    ClueFixture("showcase printing told apart by its number", "Invasion of Zendikar", "U 0309\nMOM • EN ✎ Someone", "mom/309", autoAccept = true, language = "en"),
    ClueFixture("mana cost read into the name", "Lightning Bolt R", "117/331 R\n2X2 • EN ✎ Someone", "2x2/117", autoAccept = true, language = "en"),
    ClueFixture("name misread, collector line clean", "Lightnirg Bo1t", "117/331 R\n2X2 • EN ✎ Someone", "2x2/117", autoAccept = true, language = "en"),
    ClueFixture("look-alike characters in the collector line", "Llanowar Elves", "l68/269 C\nD0M . EN", "dom/168", autoAccept = true, language = "en"),
    ClueFixture("a Japanese card: the name isn't Latin text, the collector line is", null, "U 0194\nMOM • JP ✎ Someone", "mom/194", autoAccept = false, language = "ja"),
    ClueFixture("a German card whose name is close to the English one", "Llanowarelfen", "168/269 C\nDOM • DE ✎ Chris Rahn", "dom/168", autoAccept = true, language = "de"),
    ClueFixture("a German card whose name is nothing like the English one", "Blitzschlag", "117/331 R\n2X2 • DE ✎ Someone", "2x2/117", autoAccept = false, language = "de"),
    ClueFixture("name glared out", null, "117/331 R\n2X2 • EN ✎ Someone", "2x2/117", autoAccept = false, language = "en"),
    ClueFixture("collector line glared out, card printed once", "Aven Mindcensor Seer", null, "dom/55", autoAccept = true),
    ClueFixture("collector line glared out, card printed many times", "Lightning Bolt", null, "2x2/117", autoAccept = false),
    ClueFixture("old frame: no collector line at all", "Lightning Bolt", "Illus. Christopher Rush", "2x2/117", autoAccept = false),
    ClueFixture("number unreadable, one printing in the set: the set alone confirms nothing", "Llanowar Elves", "DOM • EN ✎ Chris Rahn", "dom/168", autoAccept = false, language = "en"),
    ClueFixture("number unreadable, two printings in the set", "Invasion of Zendikar", "MOM • EN ✎ Someone", "mom/194", autoAccept = false, language = "en"),
    ClueFixture("set unreadable: the number puts its printing first, for review", "Llanowar Elves", "314/280 C", "m19/314", autoAccept = false),
    ClueFixture("collector line says another card than the name", "Lightning Helix", "168/269 C\nDOM • EN", "2x2/240", autoAccept = false, language = "en"),
    ClueFixture("one digit off names the neighbouring card", "Talisman of Creativity", "U 0237\nCMM • EN", "cmm/238", autoAccept = false, language = "en"),
    ClueFixture("name and number each one character off", "Phyrexian Ragar", "C 0103\nONE • EN", "one/102", autoAccept = false, language = "en"),
    ClueFixture("a much-reprinted card with one digit off and no set", "Lightning Bolt", "149/249 C", "m11/149", autoAccept = false),
    ClueFixture("the name fits a card that isn't in the set that was read", "Aven Mindcensor Seer", "MOM • EN", "dom/55", autoAccept = false, language = "en"),
    ClueFixture("only half the name", "Lightning", null, "soi/170", autoAccept = false),
    ClueFixture("a split card read in full", "Fire // Ice", "290/303 U\nMH2 • EN", "mh2/290", autoAccept = true, language = "en"),
    ClueFixture("a number the set doesn't have, name clean", "Llanowar Elves", "999/999 C\nDOM • EN", "dom/168", autoAccept = false, language = "en"),
    ClueFixture("nothing legible", null, null, null, autoAccept = false),
    ClueFixture("text that is no card", "Zzzzqqq Xxxxwww", "™ & © Wizards", null, autoAccept = false),
)
