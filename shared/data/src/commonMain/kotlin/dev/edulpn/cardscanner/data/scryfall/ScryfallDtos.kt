package dev.edulpn.cardscanner.data.scryfall

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ListDto<T>(
    val data: List<T>,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("next_page") val nextPage: String? = null,
)

@Serializable
data class BulkDataDto(
    val type: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("download_uri") val downloadUri: String? = null,
    @SerialName("jsonl_download_uri") val jsonlDownloadUri: String? = null,
    @SerialName("compressed_size") val compressedSize: Long? = null,
) {
    val fileUri: String
        // Only the JSON Lines file works: download_uri is one large JSON array, which the catalog builder can't stream.
        get() = requireNotNull(jsonlDownloadUri) { "Bulk item $type has no JSON Lines download" }
}

@Serializable
data class SetDto(
    val code: String,
    val name: String,
    @SerialName("set_type") val setType: String,
    @SerialName("released_at") val releasedAt: String? = null,
    @SerialName("parent_set_code") val parentSetCode: String? = null,
    @SerialName("icon_svg_uri") val iconSvgUri: String? = null,
    val digital: Boolean = false,
)

@Serializable
data class MigrationDto(
    val id: String,
    @SerialName("migration_strategy") val strategy: String,
    @SerialName("old_scryfall_id") val oldId: String,
    @SerialName("new_scryfall_id") val newId: String? = null,
    @SerialName("performed_at") val performedAt: String? = null,
)
