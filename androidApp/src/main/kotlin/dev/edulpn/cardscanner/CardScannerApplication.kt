package dev.edulpn.cardscanner

import android.app.Application
import dev.edulpn.cardscanner.app.AppConfig
import dev.edulpn.cardscanner.app.androidPlatformModule
import dev.edulpn.cardscanner.app.appModules
import dev.edulpn.cardscanner.app.work.startBackgroundWork
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class CardScannerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@CardScannerApplication)
            val config = AppConfig(appVersion = BuildConfig.VERSION_NAME, manifestUrl = MANIFEST_URL, recordCaptures = BuildConfig.DEBUG)
            modules(appModules(config) + androidPlatformModule)
            startBackgroundWork()
        }
    }

    private companion object {
        const val MANIFEST_URL = "https://edulpn.github.io/mtg-collection-scanner/manifest.json"
    }
}
