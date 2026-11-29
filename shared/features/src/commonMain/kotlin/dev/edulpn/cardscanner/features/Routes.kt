package dev.edulpn.cardscanner.features

import kotlinx.serialization.Serializable

/** Every destination. Routes carry ids, never models (spec §4.2). */
@Serializable
data object SearchRoute

@Serializable
data object SettingsRoute
