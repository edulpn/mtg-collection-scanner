package dev.edulpn.cardscanner

import android.content.Context
import androidx.work.WorkerParameters
import dev.edulpn.cardscanner.app.AppConfig
import dev.edulpn.cardscanner.app.androidPlatformModule
import dev.edulpn.cardscanner.app.appModules
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonConfiguration
import kotlinx.serialization.modules.SerializersModule
import org.junit.Test
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.dsl.module
import org.koin.test.verify.verify
import kotlin.time.Duration
import kotlin.time.TimeSource

/** Fails the build when a definition needs a type nothing provides (spec §4.3). */
class KoinModulesVerificationTest {
    @OptIn(KoinExperimentalAPI::class)
    @Test
    fun everyDefinitionResolves() {
        val all = module {
            includes(appModules(AppConfig(appVersion = "test", manifestUrl = "https://example.invalid/manifest.json")))
            includes(androidPlatformModule)
        }
        all.verify(
            extraTypes = listOf(
                Context::class,                      // supplied by androidContext()
                Duration::class,                     // explicit arguments: search debounce, policy intervals
                String::class,                       // explicit arguments: app version, manifest URL
                Long::class, Set::class,             // CatalogValidation.PRODUCTION's own constructor values
                StateFlow::class,                    // CatalogDatabaseHolder.version, passed explicitly
                TimeSource.WithComparableMarks::class, // RateLimiter's default argument
                HttpClientConfig::class,             // built inside scryfallHttpClient()
                ContainerId::class, OracleId::class, // navigation arguments, passed with parametersOf
                JsonConfiguration::class, SerializersModule::class, // built inside scryfallJson()
                WorkerParameters::class,             // passed by Koin's worker factory when WorkManager builds a worker
                ScanIntent::class,                   // a navigation argument, like the ids above
                AutoCloseable::class,                // the scan-session scope's close, passed to the scan ViewModel
            ),
        )
    }
}
