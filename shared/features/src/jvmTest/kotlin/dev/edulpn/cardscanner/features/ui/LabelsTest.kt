@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class LabelsTest {
    @Test
    fun countsReadNaturally() {
        assertEquals("1 card", cardCount(1))
        assertEquals("0 cards", cardCount(0))
        assertEquals("4 cards", cardCount(4))
    }

    @Test
    fun finishesAndZonesHaveSentenceCaseNames() {
        assertEquals(listOf("Nonfoil", "Foil", "Etched"), listOf(Finish.NONFOIL, Finish.FOIL, Finish.ETCHED).map(::finishName))
        assertEquals("Signature spell", zoneName(Zone.SIGNATURE_SPELL))
    }

    @Test
    fun containersSayWhatKindTheyAre() {
        assertEquals("Unsorted", kindOf(Container.Unsorted))
        assertEquals("Folder", kindOf(aFolder(1)))
        assertEquals("Pauper deck", kindOf(aDeck(1, format = FormatId.PAUPER)))
    }

    @Test
    fun timesShowTheMinuteInUtc() {
        assertEquals("2026-11-29 14:03 UTC", formatInstant(Instant.parse("2026-11-29T14:03:27Z")))
    }
}
