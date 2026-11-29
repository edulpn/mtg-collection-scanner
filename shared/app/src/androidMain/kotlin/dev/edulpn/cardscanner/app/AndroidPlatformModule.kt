package dev.edulpn.cardscanner.app

import dev.edulpn.cardscanner.data.AndroidNetworkStatus
import dev.edulpn.cardscanner.data.catalog.AndroidCatalogDriverFactory
import dev.edulpn.cardscanner.data.catalog.CatalogDriverFactory
import dev.edulpn.cardscanner.data.collection.AndroidCollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
import dev.edulpn.cardscanner.domain.catalog.NetworkStatus
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val androidPlatformModule = module {
    single<HttpClientEngine> { OkHttp.create() }
    single<FileSystem> { FileSystem.SYSTEM }
    // noBackupFilesDir: the catalog is disposable and must not go into Android's auto-backup.
    single<Path>(Qualifiers.CatalogDirectory) { androidContext().noBackupFilesDir.toOkioPath() / "catalog" }
    single<CatalogDriverFactory> { AndroidCatalogDriverFactory(androidContext()) }
    single<CollectionDriverFactory> { AndroidCollectionDriverFactory(androidContext()) }
    single<NetworkStatus> { AndroidNetworkStatus(androidContext()) }
}
