package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.domain.collection.Zone
import kotlin.test.Test
import kotlin.test.assertEquals

class DeckWarningTextTest {
    @Test
    fun warningsSayWhatIsWrongInPlainWords() {
        assertEquals("2 cards; this format needs 100.", describe(DeckWarning.DeckSize(2, 100..100)))
        assertEquals("30 cards; this format needs at least 60.", describe(DeckWarning.DeckSize(30, 60..Int.MAX_VALUE)))
        assertEquals("5 copies of Lightning Bolt; the limit is 4.", describe(DeckWarning.TooManyCopies("Lightning Bolt", 5, 4)))
        assertEquals("Sol Ring is banned in this format.", describe(DeckWarning.NotLegal("Sol Ring", Legality.BANNED)))
        assertEquals("Sol Ring is not legal in this format.", describe(DeckWarning.NotLegal("Sol Ring", Legality.NOT_LEGAL)))
        assertEquals("3 commanders; this format allows 1–2.", describe(DeckWarning.CommanderCount(3, 1..2)))
        assertEquals("2 cards in Sideboard, which this format doesn't use.", describe(DeckWarning.ZoneNotInFormat(Zone.SIDEBOARD, 2)))
    }
}
