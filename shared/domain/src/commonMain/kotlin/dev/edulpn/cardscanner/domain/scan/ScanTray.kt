package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import kotlin.jvm.JvmInline

/** One scanned card in a session's tray. */
@JvmInline
value class TrayItemId(val value: String) {
    init { require(value.isNotBlank()) { "Tray item id is blank" } }
}

/** Where a scanned card stands (spec §5.8, §6.4). */
enum class TrayStatus {
    /** Recognition wasn't sure, failed, or the commit failed. Nothing is in the collection until the user picks the card. */
    NEEDS_REVIEW,

    /** Recognized, but the deck's list doesn't have it and the user hasn't said yet what happens to such cards. */
    NOT_ON_LIST,

    /** Resolved: a new copy was created. */
    ADDED,

    /** Resolved by "Already logged": an existing copy was moved, so nothing is counted twice. */
    MOVED,

    /** "Already logged" found no copy to move, so a new one was created. */
    ADDED_AS_NEW,

    /** "Already logged" found the copy already where it belongs; nothing changed. */
    ALREADY_THERE;

    /** True once the card is in the collection where the session put it. */
    val isCommitted: Boolean get() = this != NEEDS_REVIEW && this != NOT_ON_LIST
}

/** One card in the scan tray (spec §5.8). */
data class TrayItem(
    val id: TrayItemId,
    val status: TrayStatus,
    /** What recognition made of the card. Its candidates are what "Wrong card" offers first. */
    val reading: ScanReading,
    /** The platform's reference to the captured photo, kept for the session (spec §7.9). */
    val photo: String?,
    /** The copy's printing once committed; before that, the best guess, or null when there is none. */
    val printing: Printing?,
    val finish: Finish?,
    val language: Language?,
    val copyId: CopyId? = null,
    /** Where the copy is now: the target, or the deck's home for a card that isn't on the list. */
    val containerId: ContainerId? = null,
    /** The batches this item made, oldest first. Undoing the item undoes them newest first. */
    val batchIds: List<BatchId> = emptyList(),
    /** Why the last automatic commit failed. The item then needs review, and choosing a card tries again. */
    val error: String? = null,
)

data class ScanSessionState(
    /** Newest first. */
    val items: List<TrayItem> = emptyList(),
    /** What happens to cards that aren't on the deck's list; null until the user has been asked (spec §6.5). */
    val offListChoice: OffListChoice?,
) {
    /** True while a card waits for the user's answer about cards that aren't on the list. Asked once per session. */
    val asksAboutOffListCards: Boolean get() = offListChoice == null && items.any { it.status == TrayStatus.NOT_ON_LIST }
}
