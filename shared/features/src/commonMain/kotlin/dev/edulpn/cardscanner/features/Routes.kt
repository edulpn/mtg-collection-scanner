package dev.edulpn.cardscanner.features

import kotlinx.serialization.Serializable

// Every destination. Routes carry ids as strings, never models (spec §4.2).

/** Card search. Opened from a folder or deck, [contextContainerId] is where the found card's "Add copy" puts copies. */
@Serializable
data class SearchRoute(val contextContainerId: String? = null)

@Serializable
data object SettingsRoute

/** Unsorted (the collection home) or a folder. */
@Serializable
data class ContainerRoute(val containerId: String)

@Serializable
data class DeckRoute(val deckId: String)

/** A card's copies and printings. [contextContainerId] is where "Add copy" puts new copies unless the user picks. */
@Serializable
data class CardRoute(val oracleId: String, val contextContainerId: String? = null)

@Serializable
data class FillMissingRoute(val deckId: String)

/** A scan session into a folder, a deck or Unsorted; [intent] is a `ScanIntent` name. */
@Serializable
data class ScanRoute(val targetId: String, val intent: String)

@Serializable
data object HistoryRoute

@Serializable
data object NeedsAttentionRoute

/** Settings → Backups: the backup folder, backing up and restoring (spec §9). */
@Serializable
data object BackupRoute
