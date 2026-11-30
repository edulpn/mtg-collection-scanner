package dev.edulpn.cardscanner.domain.catalog

/** Read access to the installed catalog. Every method returns empty or null when no catalog is installed. */
interface CatalogStore {
    suspend fun meta(): CatalogMeta?
    suspend fun printing(id: PrintingId): Printing?

    /** The printings among [ids] that the catalog has. Ids it doesn't have are absent from the map. */
    suspend fun printings(ids: Collection<PrintingId>): Map<PrintingId, Printing>

    /** Newest release first. */
    suspend fun printingsOf(oracleId: OracleId): List<Printing>
    suspend fun allNames(): List<CardName>

    /**
     * The printing a collector line names (spec §5.5): the card with [collectorNumber] in [setCode]. When a set has
     * that number in several languages, the English one.
     */
    suspend fun printingAt(setCode: SetCode, collectorNumber: CollectorNumber): Printing?

    /** Every set code the catalog has a printing for: what a collector line's set code is checked against. */
    suspend fun setCodes(): Set<SetCode>
}

interface FreshnessSource {
    /** Null when the manifest can't be fetched or understood. */
    suspend fun manifest(): FreshnessManifest?

    /** Null when Scryfall can't be reached. */
    suspend fun bulkInfo(): BulkFileInfo?
}

interface CatalogInstaller {
    /** Downloads, builds, validates and swaps in a new catalog. Throws [CatalogError]; on failure the old catalog stays. */
    suspend fun install(download: CatalogAction.Download, onProgress: (InstallProgress) -> Unit): CatalogMeta
}

interface NetworkStatus {
    fun isUnmetered(): Boolean
}

interface CardSearchRepository {
    /** Best matches for [query], one result per card. Empty for queries shorter than two characters. */
    suspend fun search(query: String, limit: Int = 30): List<CardSearchResult>
}

sealed interface InstallProgress {
    data class Downloading(val bytesRead: Long, val totalBytes: Long?) : InstallProgress
    data class Building(val printingsWritten: Long) : InstallProgress
    data object Swapping : InstallProgress
}

sealed class CatalogError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class DownloadFailed(cause: Throwable) : CatalogError("Card data download failed", cause)
    class ValidationFailed(reason: String) : CatalogError("Card data failed validation: $reason")
    class Unavailable : CatalogError("No card data is installed and Scryfall can't be reached")
}
