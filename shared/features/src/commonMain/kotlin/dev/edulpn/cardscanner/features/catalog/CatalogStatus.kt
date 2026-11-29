package dev.edulpn.cardscanner.features.catalog

import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.InstallProgress

sealed interface CatalogStatus {
    data class Ready(val meta: CatalogMeta, val note: Note = Note.NONE) : CatalogStatus

    /** [current] is the catalog still usable during an update; null on first install. */
    data class Installing(val progress: InstallProgress, val current: CatalogMeta?) : CatalogStatus

    /** No catalog yet and the network is metered: ask before a large download. */
    data class NeedsDownloadConsent(val compressedSizeBytes: Long?) : CatalogStatus

    enum class Note { NONE, OFFLINE, UPDATE_WAITING_FOR_WIFI, UPDATE_FAILED }
}
