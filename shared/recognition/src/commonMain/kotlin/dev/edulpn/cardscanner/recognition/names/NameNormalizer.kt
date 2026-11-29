package dev.edulpn.cardscanner.recognition.names

/** Turns card names, and text read off cards, into comparable keys (spec §7.5). */
object NameNormalizer {
    private val FOLDS: Map<Char, String> = mapOf(
        'á' to "a", 'à' to "a", 'â' to "a", 'ä' to "a", 'ã' to "a", 'å' to "a",
        'é' to "e", 'è' to "e", 'ê' to "e", 'ë' to "e",
        'í' to "i", 'ì' to "i", 'î' to "i", 'ï' to "i",
        'ó' to "o", 'ò' to "o", 'ô' to "o", 'ö' to "o", 'õ' to "o",
        'ú' to "u", 'ù' to "u", 'û' to "u", 'ü' to "u",
        'ñ' to "n", 'ç' to "c", 'æ' to "ae", 'œ' to "oe",
    )
    private val APOSTROPHES = setOf('\'', '’')

    /** Applied to both catalog names and recognized text, so a misread folds onto the same key as the real name. */
    private val OCR_CONFUSIONS = listOf("rn" to "m", "0" to "o", "1" to "l", "5" to "s")

    /** Lower case, diacritics folded, apostrophes dropped, other punctuation turned into single spaces. */
    fun normalize(raw: String): String {
        val out = StringBuilder(raw.length)
        for (ch in raw.lowercase()) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> out.append(ch)
                ch in APOSTROPHES -> Unit
                else -> out.append(FOLDS[ch] ?: " ")
            }
        }
        return out.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** [normalize] plus confusion folding: the key the matcher compares. */
    fun matchKey(raw: String): String =
        OCR_CONFUSIONS.fold(normalize(raw)) { key, (from, to) -> key.replace(from, to) }
}
