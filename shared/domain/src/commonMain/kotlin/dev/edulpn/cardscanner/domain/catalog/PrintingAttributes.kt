package dev.edulpn.cardscanner.domain.catalog

enum class Finish(val scryfallName: String) {
    NONFOIL("nonfoil"),
    FOIL("foil"),
    ETCHED("etched");

    companion object {
        fun fromScryfall(name: String): Finish? = entries.firstOrNull { it.scryfallName == name }
    }
}

enum class Rarity(val scryfallName: String) {
    COMMON("common"),
    UNCOMMON("uncommon"),
    RARE("rare"),
    MYTHIC("mythic"),
    SPECIAL("special"),
    BONUS("bonus");

    companion object {
        /** Unknown rarities map to [SPECIAL] rather than dropping the printing. */
        fun fromScryfall(name: String): Rarity = entries.firstOrNull { it.scryfallName == name } ?: SPECIAL
    }
}

/** A value of Scryfall's per-format `legalities`. */
enum class Legality(val scryfallName: String) {
    LEGAL("legal"),
    NOT_LEGAL("not_legal"),
    RESTRICTED("restricted"),
    BANNED("banned");

    companion object {
        fun fromScryfall(name: String): Legality? = entries.firstOrNull { it.scryfallName == name }
    }
}

/** A color in a card's color identity. */
enum class ManaColor(val symbol: Char) {
    WHITE('W'),
    BLUE('U'),
    BLACK('B'),
    RED('R'),
    GREEN('G');

    companion object {
        /** Parses Scryfall's color letters, e.g. `"UR"`; unknown letters are ignored. */
        fun parse(letters: String): Set<ManaColor> = letters.mapNotNull { letter -> entries.firstOrNull { it.symbol == letter } }.toSet()
    }
}
