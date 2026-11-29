@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.IdGenerator
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.Zone
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val FIXTURE_TIME = Instant.fromEpochSeconds(1_700_000_000)

fun aCopy(
    n: Int,
    printing: Printing = aPrinting(n),
    containerId: ContainerId = ContainerId.UNSORTED,
    origin: ContainerId? = null,
    finish: Finish = printing.finishes.first(),
    createdAt: Instant = Instant.fromEpochSeconds(FIXTURE_TIME.epochSeconds + n),
): Copy = Copy(
    id = CopyId("copy-$n"),
    printingId = printing.id,
    oracleId = printing.oracleId,
    finish = finish,
    condition = Condition.NM,
    language = printing.language,
    containerId = containerId,
    originContainerId = origin,
    pricePaid = null,
    acquiredOn = null,
    notes = "",
    flags = emptySet(),
    createdAt = createdAt,
)

fun aFolder(n: Int, name: String = "Folder $n", parentId: ContainerId? = null): Container.Folder =
    Container.Folder(ContainerId("folder-$n"), name, parentId, FIXTURE_TIME)

fun aDeck(
    n: Int,
    name: String = "Deck $n",
    format: FormatId = FormatId.CASUAL,
    home: ContainerId = ContainerId.UNSORTED,
    parentId: ContainerId? = null,
): Container.Deck = Container.Deck(ContainerId("deck-$n"), name, parentId, FIXTURE_TIME, format, home)

fun aSlot(
    n: Int,
    deckId: ContainerId,
    oracleId: OracleId,
    zone: Zone = Zone.MAIN,
    preferred: PrintingId? = null,
    copyId: CopyId? = null,
): DeckSlot = DeckSlot(SlotId("slot-$n"), deckId, zone, oracleId, preferred, copyId)

/** Ids `prefix-1`, `prefix-2`, … so tests can predict them. */
class SequentialIds(private val prefix: String = "id") : IdGenerator {
    private var counter = 0
    override fun next(): String = "$prefix-${++counter}"
}

class FakeClock(var now: Instant = Instant.fromEpochSeconds(1_800_000_000)) : Clock {
    override fun now(): Instant = now
}
