package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode

/**
 * What the collector line at a card's bottom left says (spec §5.5). Modern frames only; any part can be missing
 * when it couldn't be read. At least one of [setCode], [collectorNumber] and [language] is set.
 */
data class CollectorClue(
    val setCode: SetCode?,
    val collectorNumber: CollectorNumber?,
    val language: Language?,
    val rarity: Rarity?,
    /** How sure the text reader was of the text this came from, 0.0 to 1.0. */
    val confidence: Double,
)

/**
 * Reads a collector line out of recognized text. Both layouts are understood:
 *
 * ```
 * 100/269 R                 C 0100
 * M15 • EN  Chase Stone     MOM • EN  Campbell White
 * ```
 *
 * The set code is checked against [knownSetCodes] (the installed catalog's), which is also what lets a misread such
 * as `M0M` be put right. Build a new parser after a catalog swap.
 */
class CollectorLineParser(knownSetCodes: Set<SetCode>) {
    private val known: Set<String> = knownSetCodes.map { it.value.uppercase() }.toSet()

    /** Known codes by their [skeleton]; a skeleton two codes share maps to null, so a misread never picks between them. */
    private val bySkeleton: Map<String, String?> =
        known.groupBy(::skeleton).mapValues { (_, codes) -> codes.singleOrNull() }

    /**
     * One word of the text, upper-cased. [printedInCapitals] is false when the text reader saw a lower-case letter in
     * it: set codes and languages are printed in capitals, so "it" in a rules text that strayed into the collector
     * line's region isn't Italian, and "Raven" isn't the set RAV.
     */
    private class Token(val line: Int, val position: Int, val text: String, val printedInCapitals: Boolean) {
        fun isLanguage() = printedInCapitals && text in PRINTED_LANGUAGES
    }

    /** Returns null when [text] holds no set code, collector number or language. */
    fun parse(text: String, confidence: Double = 1.0): CollectorClue? {
        val tokens = text.joinCollectorFraction().lines().flatMapIndexed { line, content ->
            content.split(WORD_SEPARATORS).filter { it.isNotEmpty() }.mapIndexed { position, word ->
                Token(line, position, word.uppercase(), printedInCapitals = word.none { it.isLowerCase() })
            }
        }
        if (tokens.isEmpty()) return null

        val (setToken, set, languageToken) = findSetAndLanguage(tokens)
        val used = setOfNotNull(setToken, languageToken)
        // The copyright line's year ("™ & © 2025 Wizards of the Coast") is a number too: it is taken only as a last resort.
        val numberToken = tokens.filter { it !in used }.let { free ->
            free.firstOrNull { '/' in it.text && numberOf(it.text) != null }
                ?: free.firstOrNull { numberOf(it.text) != null && !YEAR.matches(it.text) }
                ?: free.firstOrNull { numberOf(it.text) != null }
        }
        val number = numberToken?.let { numberOf(it.text) }
        val language = languageToken?.let { token -> PRINTED_LANGUAGES[token.text] ?: PRINTED_LANGUAGES[token.text.takeLast(2)] }
        if (set == null && number == null && language == null) return null

        return CollectorClue(
            setCode = set?.let(SetCode::of),
            collectorNumber = number?.let(::CollectorNumber),
            language = language,
            rarity = numberToken?.let { gluedRarity(it.text) ?: rarityNextTo(it, tokens) },
            confidence = confidence,
        )
    }

    /**
     * Cards from before 2015 print no set code and no language, only `141/350` after the artist or the copyright
     * line. Returns null when [text] holds no number of that shape.
     */
    fun parseNumberOfTotal(text: String, confidence: Double = 1.0): CollectorClue? {
        val number = text.joinCollectorFraction().uppercase().split(SEPARATORS)
            .firstNotNullOfOrNull { token -> if ('/' in token) numberOf(token) else null }
            ?: return null
        return CollectorClue(setCode = null, collectorNumber = CollectorNumber(number), language = null, rarity = null, confidence = confidence)
    }

    // OCR can insert a space in a printed fraction, as in "101/ 184 C".
    private fun String.joinCollectorFraction(): String = replace(SPACED_FRACTION) { match ->
        "${match.groupValues[1]}/${match.groupValues[2]}"
    }

    private data class SetAndLanguage(val setToken: Token?, val set: String?, val languageToken: Token?)

    /**
     * The set code stands right before the language (`M15 • EN`), which tells it apart from an artist's name that
     * happens to spell a set code. Without that pair, each is looked for separately.
     */
    private fun findSetAndLanguage(tokens: List<Token>): SetAndLanguage {
        val pairs = tokens.zipWithNext().filter { (first, second) -> first.line == second.line && first.printedInCapitals && second.isLanguage() }
        pairs.firstOrNull { (first, _) -> first.text in known }?.let { (first, second) -> return SetAndLanguage(first, first.text, second) }
        // Right before the language, a word is the set code even if it could also pass for a number ("5LD").
        pairs.firstOrNull { (first, _) -> fuzzySet(first.text, mayLookLikeANumber = true) != null }
            ?.let { (first, second) -> return SetAndLanguage(first, fuzzySet(first.text, mayLookLikeANumber = true), second) }
        val languageToken = tokens.firstOrNull { it.isLanguage() }
        if (languageToken == null) {
            // The dot between them was lost and the two were read as one word: "DOMEN". Whichever comes first wins,
            // a set code standing alone or this: the one that opens the line, not an artist's name after it
            // ("Allen" is the set ALL followed by EN, "Eve" a set code).
            val first = tokens.firstOrNull { it.printedInCapitals && (it.text in known || isGluedSetAndLanguage(it)) }
            if (first != null && first.text !in known) return SetAndLanguage(first, first.text.dropLast(2), first)
        }

        // What follows the language on its own line is the artist's name, never the set.
        val candidates = tokens.filter { it.printedInCapitals }
            .filterNot { languageToken != null && it.line == languageToken.line && it.position > languageToken.position }
        val setToken = candidates.firstOrNull { it.text in known } ?: candidates.firstOrNull { it !== languageToken && fuzzySet(it.text) != null }
        return SetAndLanguage(setToken, setToken?.let { if (it.text in known) it.text else fuzzySet(it.text) }, languageToken)
    }

    private fun isGluedSetAndLanguage(token: Token) =
        token.text.length > 2 && token.text.takeLast(2) in PRINTED_LANGUAGES && token.text.dropLast(2) in known

    /** A known set code that [token] is a plausible misreading of: same length, differing only in look-alike characters. */
    private fun fuzzySet(token: String, mayLookLikeANumber: Boolean = false): String? {
        if (token.length !in 3..6 || token in PRINTED_LANGUAGES) return null
        if (!mayLookLikeANumber && numberOf(token) != null) return null
        return bySkeleton[skeleton(token)]
    }

    /**
     * The collector number in [token], without leading zeros and without the set's card count: `100/269` and `0100`
     * are both `100`. Look-alike letters are read as digits when that makes the whole token a number (`O1OO`).
     */
    private fun numberOf(token: String): String? {
        glued(token)?.let { (_, digits) -> return digits.trimStart('0').ifEmpty { "0" } }
        val match = NUMBER.matchEntire(token) ?: run {
            if (token.none { it.isDigit() }) return null
            // Only when every character then is a digit: with a letter left over, "D0M" would pass as "00m".
            DIGITS_ONLY.matchEntire(token.map { DIGIT_LOOKALIKES[it] ?: it }.joinToString("")) ?: return null
        }
        val digits = match.groupValues[1].trimStart('0').ifEmpty { "0" }
        return digits + match.groupValues[2].lowercase()
    }

    /**
     * Since 2020 the line starts `R 0179`, and a text reader often returns it as one word with the zero as a letter:
     * `RO179`. That is a rarity letter and four digits, at least two of which were read as digits, so an artist's
     * name made of look-alike letters ("SOLID") isn't taken for one.
     */
    private fun glued(token: String): Pair<Char, String>? {
        if (token.length != 5 || token[0] !in GLUED_RARITY_LETTERS) return null
        val digits = token.drop(1).map { DIGIT_LOOKALIKES[it] ?: it }.joinToString("")
        if (digits.any { !it.isDigit() } || token.drop(1).count { it.isDigit() } < 2) return null
        return token[0] to digits
    }

    private fun gluedRarity(token: String): Rarity? = glued(token)?.let { (letter, _) -> RARITY_LETTERS[letter.toString()] }

    /** The rarity letter stands next to the number: after it on older cards, before it on newer ones. */
    private fun rarityNextTo(number: Token, tokens: List<Token>): Rarity? =
        tokens.filter { it.line == number.line && (it.position == number.position - 1 || it.position == number.position + 1) }
            .sortedBy { it.position }
            .firstNotNullOfOrNull { RARITY_LETTERS[it.text] }

    private companion object {
        /** Everything that separates words on a collector line: spaces, the dot or foil star, and what a brush icon is read as. */
        val SEPARATORS = Regex("[^A-Z0-9/]+")

        /** The same, before the text is upper-cased. */
        val WORD_SEPARATORS = Regex("[^A-Za-z0-9/]+")

        val SPACED_FRACTION = Regex("(\\d)[ \\t]*/[ \\t]*(\\d)")

        /** Digits, an optional letter suffix (`123a`), an optional card count after a slash. */
        val NUMBER = Regex("(\\d{1,5})([A-Z]?)(?:/\\d{1,5})?")

        val DIGITS_ONLY = Regex("(\\d{1,5})()(?:/\\d{1,5})?")

        /** A bare year, as the copyright line prints it. */
        val YEAR = Regex("(19|20)\\d\\d")

        /** The letters a 2020+ collector line can start with: the rarities, and P (promo) and T (token). */
        const val GLUED_RARITY_LETTERS = "CURMLSPT"

        val DIGIT_LOOKALIKES = mapOf('O' to '0', 'Q' to '0', 'D' to '0', 'I' to '1', 'L' to '1', 'S' to '5', 'B' to '8', 'Z' to '2')

        /** Folds characters a text reader mixes up onto one of them, so `M0M` and `MOM` compare equal. */
        fun skeleton(code: String): String = code.map { SET_LOOKALIKES[it] ?: it }.joinToString("")
        val SET_LOOKALIKES = mapOf('0' to 'O', 'Q' to 'O', '1' to 'I', 'L' to 'I', '5' to 'S', '8' to 'B', '2' to 'Z', '6' to 'G')

        /** The language codes Wizards prints, which aren't always Scryfall's. */
        val PRINTED_LANGUAGES: Map<String, Language> = mapOf(
            "EN" to "en", "SP" to "es", "ES" to "es", "FR" to "fr", "DE" to "de", "IT" to "it", "PT" to "pt",
            "JP" to "ja", "JA" to "ja", "KR" to "ko", "KO" to "ko", "RU" to "ru", "CS" to "zhs", "CT" to "zht", "PH" to "ph",
        ).mapValues { Language(it.value) }

        /** `L` is what basic lands print; Scryfall files them under common. */
        val RARITY_LETTERS = mapOf(
            "C" to Rarity.COMMON, "U" to Rarity.UNCOMMON, "R" to Rarity.RARE, "M" to Rarity.MYTHIC,
            "L" to Rarity.COMMON, "S" to Rarity.SPECIAL,
        )
    }
}
