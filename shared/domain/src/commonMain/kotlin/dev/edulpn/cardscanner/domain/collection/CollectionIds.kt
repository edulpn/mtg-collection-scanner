package dev.edulpn.cardscanner.domain.collection

import kotlin.jvm.JvmInline

/** One physical card the user owns. */
@JvmInline
value class CopyId(val value: String) {
    init { require(value.isNotBlank()) { "Copy id is blank" } }
}

/** Unsorted, a folder or a deck. */
@JvmInline
value class ContainerId(val value: String) {
    init { require(value.isNotBlank()) { "Container id is blank" } }

    companion object {
        /** The single root container, which always exists (spec §6.2). */
        val UNSORTED = ContainerId("unsorted")
    }
}

/** One line of a deck list. */
@JvmInline
value class SlotId(val value: String) {
    init { require(value.isNotBlank()) { "Slot id is blank" } }
}

/** One user action in the change log (spec §6.6). */
@JvmInline
value class BatchId(val value: String) {
    init { require(value.isNotBlank()) { "Batch id is blank" } }
}

/** Source of new unique ids: random UUIDs in the app, a counter in tests. */
fun interface IdGenerator {
    fun next(): String
}
