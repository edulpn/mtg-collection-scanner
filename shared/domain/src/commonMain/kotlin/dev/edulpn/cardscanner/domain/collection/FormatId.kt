package dev.edulpn.cardscanner.domain.collection

/** The formats a deck can declare (spec §6.3). [scryfallKey] is the key in Scryfall's `legalities`; Casual has none. */
enum class FormatId(val displayName: String, val scryfallKey: String?) {
    COMMANDER("Commander", "commander"),
    PAUPER("Pauper", "pauper"),
    STANDARD("Standard", "standard"),
    PIONEER("Pioneer", "pioneer"),
    MODERN("Modern", "modern"),
    LEGACY("Legacy", "legacy"),
    VINTAGE("Vintage", "vintage"),
    BRAWL("Brawl", "brawl"),
    OATHBREAKER("Oathbreaker", "oathbreaker"),
    CASUAL("Casual", null),
}
