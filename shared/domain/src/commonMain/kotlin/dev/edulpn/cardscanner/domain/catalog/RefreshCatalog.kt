package dev.edulpn.cardscanner.domain.catalog

sealed interface RefreshOutcome {
    data class UpToDate(val meta: CatalogMeta) : RefreshOutcome
    data class Installed(val meta: CatalogMeta) : RefreshOutcome
    data class Offline(val meta: CatalogMeta) : RefreshOutcome

    /** A download is due, but the network is metered and the user hasn't allowed mobile data. */
    data class WaitingForUnmetered(val current: CatalogMeta?, val pending: CatalogAction.Download) : RefreshOutcome
    data class Failed(val error: CatalogError, val current: CatalogMeta? = null) : RefreshOutcome
}

/** Checks freshness and installs a new catalog when due (spec §7.3, §7.4). Never throws [CatalogError]. */
class RefreshCatalog(
    private val catalog: CatalogStore,
    private val freshness: FreshnessSource,
    private val installer: CatalogInstaller,
    private val network: NetworkStatus,
    private val policy: CatalogFreshnessPolicy,
) {
    suspend operator fun invoke(
        force: Boolean = false,
        allowMetered: Boolean = false,
        onProgress: (InstallProgress) -> Unit = {},
    ): RefreshOutcome {
        val local = catalog.meta()
        val manifest = freshness.manifest()
        val bulk = if (manifest == null) freshness.bulkInfo() else null

        return when (val action = policy.decide(local, manifest, bulk, force)) {
            CatalogAction.UpToDate -> RefreshOutcome.UpToDate(requireNotNull(local))
            CatalogAction.Unreachable ->
                if (local != null) RefreshOutcome.Offline(local) else RefreshOutcome.Failed(CatalogError.Unavailable())
            is CatalogAction.Download ->
                if (!allowMetered && !network.isUnmetered()) {
                    RefreshOutcome.WaitingForUnmetered(local, action)
                } else {
                    try {
                        RefreshOutcome.Installed(installer.install(action, onProgress))
                    } catch (error: CatalogError) {
                        RefreshOutcome.Failed(error, local)
                    }
                }
        }
    }
}
