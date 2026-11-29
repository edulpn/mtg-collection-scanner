@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Where copies live (spec §6.2). */
sealed interface Container {
    val id: ContainerId
    val name: String

    /** The folder this sits in; null at the top level. */
    val parentId: ContainerId?
    val createdAt: Instant

    /** The root. Exactly one exists, and it can't be renamed, moved or deleted. */
    data object Unsorted : Container {
        override val id: ContainerId = ContainerId.UNSORTED
        override val name: String = "Unsorted"
        override val parentId: ContainerId? = null
        override val createdAt: Instant = Instant.fromEpochMilliseconds(0)
    }

    data class Folder(
        override val id: ContainerId,
        override val name: String,
        override val parentId: ContainerId?,
        override val createdAt: Instant,
    ) : Container {
        init { requireValid(id, name) }
    }

    data class Deck(
        override val id: ContainerId,
        override val name: String,
        override val parentId: ContainerId?,
        override val createdAt: Instant,
        val format: FormatId,
        /** Where copies created directly in this deck return to (spec §6.2). */
        val homeContainerId: ContainerId = ContainerId.UNSORTED,
    ) : Container {
        init { requireValid(id, name) }
    }
}

private fun requireValid(id: ContainerId, name: String) {
    require(id != ContainerId.UNSORTED) { "Only Unsorted may use the id ${id.value}" }
    require(name.isNotBlank()) { "Container name is blank" }
}
