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
