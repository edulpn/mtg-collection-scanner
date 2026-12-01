package dev.edulpn.cardscanner.app

import dev.edulpn.cardscanner.app.work.CardDataSyncWorker
import dev.edulpn.cardscanner.app.work.DailyBackupWorker
import dev.edulpn.cardscanner.data.AndroidNetworkStatus
import dev.edulpn.cardscanner.data.backup.AndroidBackupFolder
import dev.edulpn.cardscanner.data.catalog.AndroidCatalogDriverFactory
import dev.edulpn.cardscanner.data.catalog.CatalogDriverFactory
import dev.edulpn.cardscanner.data.collection.AndroidCollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
import dev.edulpn.cardscanner.domain.backup.BackupDocuments
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.catalog.NetworkStatus
import dev.edulpn.cardscanner.platform.camera.CameraSource
import dev.edulpn.cardscanner.platform.camera.CameraXCamera
import dev.edulpn.cardscanner.platform.scan.CaptureRecorder
import dev.edulpn.cardscanner.platform.scan.FileCaptureRecorder
import dev.edulpn.cardscanner.platform.scan.FileScanPhotos
import dev.edulpn.cardscanner.platform.scan.ScanPhotos
import dev.edulpn.cardscanner.platform.text.MlKitTextReader
import dev.edulpn.cardscanner.platform.text.TextReader
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.workerOf
import org.koin.dsl.bind
import org.koin.dsl.binds
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.io.File

val androidPlatformModule = module {
    single<HttpClientEngine> { OkHttp.create() }
    single<FileSystem> { FileSystem.SYSTEM }
    // noBackupFilesDir: the catalog is disposable and must not go into Android's auto-backup.
    single<Path>(Qualifiers.CatalogDirectory) { androidContext().noBackupFilesDir.toOkioPath() / "catalog" }
    // Also outside Android's backup: the folder setting holds a permission that doesn't move to another phone.
    single<Path>(Qualifiers.BackupDirectory) { androidContext().noBackupFilesDir.toOkioPath() / "backup" }
    single<CatalogDriverFactory> { AndroidCatalogDriverFactory(androidContext()) }
    single<CollectionDriverFactory> { AndroidCollectionDriverFactory(androidContext()) }
    single<NetworkStatus> { AndroidNetworkStatus(androidContext()) }
    single {
        AndroidBackupFolder(
            context = androidContext(),
            settings = get(),
            fileSystem = get(),
            directory = get(Qualifiers.BackupDirectory),
            io = get(Qualifiers.Io),
        )
    } binds arrayOf(BackupFolder::class, BackupDocuments::class)
    // One camera for the app: the viewfinder opens and closes it, the scan session takes pictures with it.
    single { CameraXCamera(context = androidContext(), compute = get(Qualifiers.Compute)) } bind CameraSource::class
    single<TextReader> { MlKitTextReader() }
    single<CaptureRecorder> {
        val captures = androidContext().getExternalFilesDir(null)
        if (get<AppConfig>().recordCaptures && captures != null) {
            FileCaptureRecorder(directory = File(captures, "captures"), io = get(Qualifiers.Io))
        } else {
            CaptureRecorder.None
        }
    }
    scope(Qualifiers.ScanSession) {
        // In the cache, outside Android's backup. Photos a killed app left behind go when this session saves its first.
        scoped<ScanPhotos> {
            FileScanPhotos(root = File(androidContext().cacheDir, "scan-photos"), io = get(Qualifiers.Io))
        } onClose { it?.clear() }
    }
    workerOf(::CardDataSyncWorker)
    workerOf(::DailyBackupWorker)
}
