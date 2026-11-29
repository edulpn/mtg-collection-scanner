package dev.edulpn.cardscanner.data.scryfall

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The fields of a Scryfall card object that the catalog keeps (spec §7.2). The freshness job's
 * `CARD_FIELDS` / `FACE_FIELDS` in `pipeline/freshness/freshness.py` must list these same fields, minus prices.
 */
@Serializable
data class ScryfallCardDto(
    val id: String,
    @SerialName("oracle_id") val oracleId: String? = null,
    @SerialName("illustration_id") val illustrationId: String? = null,
    val name: String,
    val lang: String,
    val set: String,
    @SerialName("set_name") val setName: String,
    @SerialName("collector_number") val collectorNumber: String,
    val rarity: String,
    val finishes: List<String> = emptyList(),
    val layout: String,
    val frame: String? = null,
    val promo: Boolean = false,
    @SerialName("released_at") val releasedAt: String,
    val artist: String? = null,
    @SerialName("type_line") val typeLine: String? = null,
    @SerialName("mana_cost") val manaCost: String? = null,
    val cmc: Double? = null,
    @SerialName("color_identity") val colorIdentity: List<String> = emptyList(),
    val legalities: Map<String, String> = emptyMap(),
    @SerialName("image_uris") val imageUris: ImageUrisDto? = null,
    @SerialName("card_faces") val cardFaces: List<CardFaceDto>? = null,
    val prices: PricesDto = PricesDto(),
    val digital: Boolean = false,
)

@Serializable
data class CardFaceDto(
    val name: String,
    @SerialName("mana_cost") val manaCost: String? = null,
    @SerialName("type_line") val typeLine: String? = null,
    @SerialName("oracle_id") val oracleId: String? = null,
    @SerialName("illustration_id") val illustrationId: String? = null,
    val artist: String? = null,
    @SerialName("image_uris") val imageUris: ImageUrisDto? = null,
)

@Serializable
data class ImageUrisDto(
    val small: String? = null,
    val normal: String? = null,
    val large: String? = null,
    @SerialName("art_crop") val artCrop: String? = null,
)

@Serializable
data class PricesDto(
    val usd: String? = null,
    @SerialName("usd_foil") val usdFoil: String? = null,
    @SerialName("usd_etched") val usdEtched: String? = null,
    val eur: String? = null,
    @SerialName("eur_foil") val eurFoil: String? = null,
)
