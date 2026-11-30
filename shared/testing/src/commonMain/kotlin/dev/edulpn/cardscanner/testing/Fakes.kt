package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.BulkFileInfo
import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.NetworkStatus
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode
import kotlinx.coroutines.CompletableDeferred

class FakeCatalogStore(
    var meta: CatalogMeta? = null,
    var printings: List<Printing> = emptyList(),
    var names: List<CardName> = emptyList(),
) : CatalogStore {
    var allNamesCalls = 0
        private set

    override suspend fun meta(): CatalogMeta? = meta
    override suspend fun printing(id: PrintingId): Printing? = printings.firstOrNull { it.id == id }
    override suspend fun printings(ids: Collection<PrintingId>): Map<PrintingId, Printing> =
        printings.filter { it.id in ids }.associateBy { it.id }
    override suspend fun printingsOf(oracleId: OracleId): List<Printing> =
        printings.filter { it.oracleId == oracleId }.sortedByDescending { it.releasedAt }

    override suspend fun allNames(): List<CardName> {
        allNamesCalls++
        return names
    }

    override suspend fun printingAt(setCode: SetCode, collectorNumber: CollectorNumber): Printing? =
        printings.filter { it.setCode == setCode && it.collectorNumber == collectorNumber }
            .minWithOrNull(compareBy({ it.language != Language.ENGLISH }, { it.id.value }))

    override suspend fun setCodes(): Set<SetCode> = printings.map { it.setCode }.toSet()
}

class FakeFreshnessSource(
    var manifest: FreshnessManifest? = null,
    var bulk: BulkFileInfo? = null,
) : FreshnessSource {
    var bulkCalls = 0
        private set

    override suspend fun manifest(): FreshnessManifest? = manifest
    override suspend fun bulkInfo(): BulkFileInfo? {
        bulkCalls++
        return bulk
    }
}

/** Reports [progress] then returns or throws whatever [result] does. Stores the installed meta into [store] when given. */
class FakeCatalogInstaller(
    private val store: FakeCatalogStore? = null,
    var progress: List<InstallProgress> = emptyList(),
    var result: (CatalogAction.Download) -> CatalogMeta,
) : CatalogInstaller {
    val installs = mutableListOf<CatalogAction.Download>()

    override suspend fun install(download: CatalogAction.Download, onProgress: (InstallProgress) -> Unit): CatalogMeta {
        installs += download
        progress.forEach(onProgress)
        return result(download).also { store?.meta = it }
    }
}

class FakeNetworkStatus(var unmetered: Boolean = true) : NetworkStatus {
    override fun isUnmetered(): Boolean = unmetered
}

class FakeCardSearchRepository(
    var results: (String) -> List<CardSearchResult> = { emptyList() },
) : CardSearchRepository {
    val queries = mutableListOf<String>()
    var error: Exception? = null

    /** When set, every search suspends until it completes. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun search(query: String, limit: Int): List<CardSearchResult> {
        queries += query
        gate?.await()
        error?.let { throw it }
        return results(query)
    }
}
