@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import dev.edulpn.cardscanner.domain.backup.BackupInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Bump when the layout of a `.mtgbackup` file changes in a way older versions of the app can't read. */
const val BACKUP_FORMAT_VERSION = 1

internal const val MANIFEST_ENTRY = "manifest.json"
internal const val DATABASE_ENTRY = "collection.db"

/** `manifest.json` (spec §9). Field names are stable: every later version reads manifests written by this one. */
@Serializable
internal data class BackupManifestDto(
    val formatVersion: Int,
    val schemaVersion: Long,
    val appVersion: String,
    val createdAt: String,
    val counts: CountsDto,
    val sha256: String,
)

@Serializable
internal data class CountsDto(val copies: Long, val containers: Long, val slots: Long, val batches: Long)

internal val backupJson = Json {
    ignoreUnknownKeys = true
    prettyPrint = true
}

internal fun BackupInfo.toDto() = BackupManifestDto(
    formatVersion = formatVersion,
    schemaVersion = schemaVersion,
    appVersion = appVersion,
    createdAt = createdAt.toString(),
    counts = CountsDto(copies, containers, slots, batches),
    sha256 = sha256,
)

internal fun BackupManifestDto.toDomain() = BackupInfo(
    formatVersion = formatVersion,
    schemaVersion = schemaVersion,
    appVersion = appVersion,
    createdAt = Instant.parse(createdAt),
    copies = counts.copies,
    containers = counts.containers,
    slots = counts.slots,
    batches = counts.batches,
    sha256 = sha256,
)
