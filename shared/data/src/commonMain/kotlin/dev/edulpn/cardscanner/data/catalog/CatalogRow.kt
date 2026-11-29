package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.domain.catalog.Printing

/** Everything `catalog.db` stores for one printing: the domain [Printing] plus columns only later milestones read. */
data class CatalogRow(
    val printing: Printing,
    val layout: String,
    val frame: String?,
    val manaCost: String?,
    val manaValue: Double?,
    /** Color identity letters concatenated, e.g. `"WU"`; empty for colorless. */
    val colorIdentity: String,
    /** Scryfall `legalities` as a JSON object. */
    val legalitiesJson: String,
    val imageLarge: String?,
    val imageArtCrop: String?,
    val faces: List<FaceRow>,
    /** Names the matcher indexes: the full name and every face name. */
    val names: Set<String>,
)

data class FaceRow(val index: Int, val name: String, val manaCost: String?, val typeLine: String?)
