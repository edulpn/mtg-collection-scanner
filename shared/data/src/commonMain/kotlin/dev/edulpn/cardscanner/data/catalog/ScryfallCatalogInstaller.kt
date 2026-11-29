package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Download, then build, then validate, then swap. Temporary files are removed whatever happens. */
class ScryfallCatalogInstaller(
    private val client: ScryfallClient,
    private val builder: CatalogBuilder,
    private val files: CatalogFiles,
    private val holder: CatalogDatabaseHolder,
    private val io: CoroutineDispatcher,
) : CatalogInstaller {

    override suspend fun install(download: CatalogAction.Download, onProgress: (InstallProgress) -> Unit): CatalogMeta =
        withContext(io) {
            if (!download.downloadUri.startsWith(ALLOWED_DOWNLOAD_PREFIX)) {
                throw CatalogError.ValidationFailed("unexpected download location ${download.downloadUri}")
            }
            try {
                files.prepare()
                client.download(download.downloadUri, files.fileSystem, files.download) { read, total ->
                    onProgress(InstallProgress.Downloading(read, total))
                }
                val sets = client.sets()
                val meta = builder.build(files.download, files.next, sets, download.bulkUpdatedAt, download.gameplayHash) {
                    onProgress(InstallProgress.Building(it))
                }
                onProgress(InstallProgress.Swapping)
                holder.swapIn(files.next)
                meta
            } catch (e: CancellationException) {
                throw e
            } catch (e: CatalogError) {
                throw e
            } catch (e: Exception) {
                throw CatalogError.DownloadFailed(e)
            } finally {
                files.deleteTemporaries()
            }
        }

    companion object {
        /** Only Scryfall's file host is trusted as a catalog source, whatever the manifest says. */
        const val ALLOWED_DOWNLOAD_PREFIX = "https://data.scryfall.io/"
    }
}
