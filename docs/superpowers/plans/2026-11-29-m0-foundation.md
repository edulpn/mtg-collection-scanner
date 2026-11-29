# M0 Foundation Implementation Plan

> **For agentic workers:** Run this plan as an Ultracode dynamic workflow, following **Execution** below. Don't use the Superpowers execution skills (`subagent-driven-development`, `executing-plans`) for it: the workflow is the only orchestrator. Steps use checkbox (`- [ ]`) syntax; tick each one as it's done.

**Goal:** An Android app that downloads Scryfall's card catalog to the device, keeps it fresh through a CI-published freshness manifest, and finds any card by fuzzy name, including names misread by text recognition. It's built on the KMP module structure every later milestone uses.

**Architecture:** Kotlin Multiplatform modules:
- `:shared:domain` (pure rules and ports)
- `:shared:recognition` (pure name matcher)
- `:shared:data` (Scryfall client, SQLDelight catalog, installer)
- `:shared:features` (Compose Multiplatform screens and ViewModels)
- `:shared:app` (Koin modules)
- `:shared:testing` (fakes)

A thin `:androidApp` host sits on top. The catalog is streamed from `data.scryfall.io` into a fresh SQLite file that is validated and then atomically swapped in. A Python job publishes only metadata (`manifest.json`) to GitHub Pages.

**Tech stack:** Kotlin 2.4.21, AGP 9.5.3, Gradle 9.9.3, Compose Multiplatform 1.12.2, Koin 4.2.2, Ktor 3.6.2, SQLDelight 2.4.1, Okio 3.18.2, kotlinx-serialization 1.13.0, kotlinx-coroutines 1.11.0, Coil 3.6.3, Kotest property 6.2.7, Python 3.13 (stdlib only) + pytest 9.2.0.

**Spec:** `docs/superpowers/specs/2026-11-29-mtg-collection-scanner-design.md`. Section numbers like §7.3 refer to it.

## Global constraints

- Package root `dev.edulpn.cardscanner`; Android `applicationId` `dev.edulpn.cardscanner`.
- Android `minSdk 30`, `compileSdk 37`, `targetSdk 37`; JVM bytecode target 17 everywhere; build with JDK 21 (Temurin).
- Every shared module targets `android`, `jvm`, `iosArm64`, `iosSimulatorArm64`. Unit tests run with `jvmTest`.
- `:shared:domain` and `:shared:recognition` depend only on the Kotlin stdlib and kotlinx-coroutines: no Ktor, SQLDelight, Compose or Koin (§4.2).
- Koin is referenced only in `:shared:app` modules, `:androidApp`, and screen entry points (`koinViewModel()`). Every class takes its dependencies as constructor parameters. No `get()`/`inject()` inside classes (§4.3).
- Every ViewModel exposes exactly one `StateFlow<ViewState<T>>`, with `ViewState` being `Loading | Loaded | Empty | Error` (§4.2).
- Scryfall requests carry `User-Agent: CardScanner/<versionName>` and an `Accept` header. API calls go through the shared `RateLimiter`: 200 ms between general calls and 1 s between card lookups, and HTTP 429 pauses all calls for at least 30 s with exponential backoff (§7.6). `*.scryfall.io` downloads skip the limiter.
- The catalog file is only ever replaced by a validated candidate through an atomic move. A failed refresh leaves the old catalog in place (§7.3).
- Our infrastructure hosts **no Scryfall card data**: only `manifest.json` metadata (§7.4, §10.1).
- Card images are shown uncropped and unmodified (`ContentScale.Fit`) (§7.9).
- Commits are authored as `edulpn <4682317+edulpn@users.noreply.github.com>` (already set in the repo's git config). **No trailers of any kind** in commit messages.
- Work happens on branch `m0/foundation`, created from `docs/design-spec`. Never commit to `main`.

---

## Execution

### Dependency graph

| Task | Needs | Touches |
|---|---|---|
| 1 Scaffold + CI | — | root Gradle files, all `build.gradle.kts`, `androidApp/`, `ci.yml`, `README.md` |
| 2 Domain vocabulary + fakes | 1 | `shared/domain`, `shared/testing` |
| 3 Freshness policy + `RefreshCatalog` | 2 | `shared/domain` (`Freshness.kt`, `RefreshCatalog.kt`) |
| 4 Name matcher | 2 | `shared/recognition` |
| 5 Scryfall client | 1 | `shared/data/.../scryfall/` (5 files) |
| 6 Card DTO + mapper | 2, 5 | `shared/data/.../scryfall/ScryfallCardDto.kt`, `.../catalog/`, test fixtures |
| 7 Catalog DB | 5, 6 | `shared/data/.../catalog/`, `Catalog.sq`, `androidMain` driver |
| 8 Builder, installer, freshness source | 5, 7 | `shared/data/.../catalog/`, `.../freshness/`, `androidMain` network status |
| 9 Freshness pipeline | 1 | `pipeline/`, `freshness.yml`, `ci.yml` (append) |
| 10 Card search repository | 4, 7 | `shared/data/.../catalog/DefaultCardSearchRepository.kt` |
| 11 ViewModels | 3 | `shared/features` (ViewModels, `ViewState`, formatter) |
| 12 Screens, Koin, app | 8, 10, 11 | `shared/features` (UI), `shared/app`, `androidApp` |

Task 6 needs Task 5 because the mapper uses `ScryfallCardDto` next to Task 5's DTOs, and Task 7's test uses `SetDto`. Task 10 needs Task 7 only so it lands on a `data` module that already has the catalog package; its code doesn't call Task 7's classes.

### Waves

Run each wave's tasks in parallel. Start a wave only after every task in the previous one is merged.

1. **Wave A:** Task 1. It's the version gate, so nothing starts until `./gradlew :androidApp:assembleDebug jvmTest` passes.
2. **Wave B:** Tasks 2, 5, 9.
3. **Wave C:** Tasks 3, 4, 6.
4. **Wave D:** Tasks 7, 11.
5. **Wave E:** Tasks 8, 10.
6. **Wave F:** Task 12.

That's at most three agents at once, which suits the medium dynamic-workflow size.

### How each task runs

- **One agent per task, in its own git worktree,** branched from the current tip of `m0/foundation`. Parallel Gradle builds in one checkout block each other on locks, so worktrees aren't optional.
- **The implementing agent follows the task's steps exactly, test first.** It writes the failing test, sees it fail for the stated reason, implements, then sees it pass. If a step's code doesn't compile as written (a library API differs from what the plan assumed), the agent changes the smallest thing that fixes it and says so in the commit message. It must not weaken or delete a test to get it to pass.
- **Test counts.** The "N earlier + M new" figures assume the tasks run in order. In a parallel wave, the check is "all tests pass and this task's new tests are among them".
- **Review gate before merging.** A separate reviewer agent reads the task's diff against this plan and the spec sections it cites. It checks that nothing was skipped, nothing extra was added, the Global constraints hold, and the tests test real behavior. The reviewer sends findings back to the implementer. The task merges only when the reviewer passes it.
- **Merging.** Each passed task is merged into `m0/foundation` with `git merge --no-ff`. Then `./gradlew jvmTest` runs on the merged tip before the next wave. If tasks in a wave conflict (only `ci.yml` and test helper files are likely), the orchestrator resolves the conflict on `m0/foundation` and reruns the tests.
- **Commits** stay authored as edulpn, with no trailers, per the Global constraints. Worktrees are removed after their task is merged.

### Stops for the owner

The workflow pauses and asks the owner at each of these points, then continues with the rest:

1. **Task 9 Step 7:** enabling GitHub Pages changes a repository setting.
2. **Task 12 Step 8:** the phone checks need the owner's Pixel. The workflow prints the checklist and waits for the results.
3. **The end:** push `m0/foundation`, then ask before opening a pull request. The owner merges it.

### Done when

The **Done when** list at the end of this plan is met, and the final report lists:
- Every deviation from the plan's code and why.
- Every version change made at the Task 1 gate.
- Anything left unverified.

---

## File map

```
settings.gradle.kts, build.gradle.kts, gradle.properties, gradle/libs.versions.toml, gradlew, gradle/wrapper/*
.github/workflows/ci.yml                     Android build + tests, pipeline tests
.github/workflows/freshness.yml              6-hourly manifest publish to GitHub Pages
androidApp/                                  Application (Koin start), MainActivity, manifest, Koin verify test
shared/domain/  …/domain/catalog/
    Identifiers.kt        PrintingId, OracleId, IllustrationId, SetCode, CollectorNumber, Language
    PrintingAttributes.kt Finish, Rarity
    Money.kt              Currency, Money
    Printing.kt           Prices, Printing, CardName, CardSearchResult, CatalogMeta
    CatalogPorts.kt       CatalogStore, FreshnessSource, CatalogInstaller, NetworkStatus, CardSearchRepository, InstallProgress, CatalogError
    Freshness.kt          Recommendation, FreshnessManifest, BulkFileInfo, CatalogAction, CatalogFreshnessPolicy
    RefreshCatalog.kt     RefreshCatalog use case, RefreshOutcome
shared/testing/ …/testing/  Fixtures.kt, Fakes.kt
shared/recognition/ …/recognition/names/  NameNormalizer.kt, EditDistance.kt, TrigramNameMatcher.kt
shared/data/ …/data/
    scryfall/  ScryfallHttp.kt, RateLimiter.kt, ScryfallClient.kt, ScryfallDtos.kt, ScryfallCardDto.kt, ScryfallException.kt
    catalog/   CatalogRow.kt, ScryfallCardMapper.kt, CatalogFiles.kt, CatalogDatabaseHolder.kt, CatalogRowMapping.kt,
               CatalogWriter.kt, SqlCatalogStore.kt, CatalogValidation.kt, CatalogBuilder.kt,
               ScryfallCatalogInstaller.kt, DefaultCardSearchRepository.kt
    freshness/ ManifestDto.kt, HttpFreshnessSource.kt
    androidMain: AndroidCatalogDriverFactory.kt, AndroidNetworkStatus.kt
    sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq
shared/features/ …/features/
    App.kt, Routes.kt
    ui/ViewState.kt, ui/Components.kt, ui/Formatters.kt
    catalog/CatalogStatus.kt, catalog/CatalogViewModel.kt, catalog/CatalogGate.kt
    search/CardSearchViewModel.kt, search/CardSearchScreen.kt
    settings/SettingsScreen.kt
shared/app/ …/app/  AppModules.kt (common), AndroidPlatformModule.kt (androidMain)
pipeline/freshness/freshness.py, pipeline/freshness/test_freshness.py, pipeline/requirements-dev.txt
```

---

### Task 1: Gradle scaffold, Android host, CI

This task is also the **version gate**. If a plugin or library version in the catalog below fails to resolve or doesn't work with the others, change **only** `gradle/libs.versions.toml` and name the change in the commit message. If AGP rejects the `kotlin { android { … } }` block in a shared module, use `kotlin { androidLibrary { … } }` with the same contents. That is the AGP 8.x name of the same block.

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`
- Create: `shared/{domain,testing,recognition,data,features,app}/build.gradle.kts`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt`
- Create: `androidApp/build.gradle.kts`, `androidApp/src/main/AndroidManifest.xml`, `androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt`
- Create: `.github/workflows/ci.yml`
- Modify: `README.md` (Building section)

**Interfaces:**
- Produces: Gradle project accessors `projects.shared.domain`, `projects.shared.testing`, `projects.shared.recognition`, `projects.shared.data`, `projects.shared.features`, `projects.shared.app`. Version catalog aliases are used by every later task.

- [ ] **Step 1: Create the branch**

```bash
git switch docs/design-spec && git switch -c m0/foundation
```

- [ ] **Step 2: Install Gradle and generate the wrapper**

```bash
brew install gradle
gradle wrapper --gradle-version 9.9.3 --distribution-type bin
```
Expected: `gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.{jar,properties}` exist.

- [ ] **Step 3: Write `gradle/libs.versions.toml`**

```toml
[versions]
kotlin = "2.4.21"
agp = "9.5.3"
compose-multiplatform = "1.12.2"
compose-material3 = "1.9.0"
koin = "4.2.2"
ktor = "3.6.2"
sqldelight = "2.4.1"
kotlinx-coroutines = "1.11.0"
kotlinx-serialization = "1.13.0"
okio = "3.18.2"
jb-lifecycle = "2.11.0"
jb-navigation = "2.10.0"
coil = "3.6.3"
androidx-activity = "1.13.0"
kotest = "6.2.7"
junit = "4.13.2"
android-compileSdk = "37"
android-targetSdk = "37"
android-minSdk = "30"

[libraries]
kotlin-test = { module = "org.jetbrains.kotlin:kotlin-test", version.ref = "kotlin" }
kotlinx-coroutines-core = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version.ref = "kotlinx-coroutines" }
kotlinx-coroutines-test = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-test", version.ref = "kotlinx-coroutines" }
kotlinx-serialization-json = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "kotlinx-serialization" }
okio = { module = "com.squareup.okio:okio", version.ref = "okio" }
okio-fakefilesystem = { module = "com.squareup.okio:okio-fakefilesystem", version.ref = "okio" }
ktor-client-core = { module = "io.ktor:ktor-client-core", version.ref = "ktor" }
ktor-client-content-negotiation = { module = "io.ktor:ktor-client-content-negotiation", version.ref = "ktor" }
ktor-serialization-kotlinx-json = { module = "io.ktor:ktor-serialization-kotlinx-json", version.ref = "ktor" }
ktor-client-okhttp = { module = "io.ktor:ktor-client-okhttp", version.ref = "ktor" }
ktor-client-darwin = { module = "io.ktor:ktor-client-darwin", version.ref = "ktor" }
ktor-client-mock = { module = "io.ktor:ktor-client-mock", version.ref = "ktor" }
sqldelight-runtime = { module = "app.cash.sqldelight:runtime", version.ref = "sqldelight" }
sqldelight-android-driver = { module = "app.cash.sqldelight:android-driver", version.ref = "sqldelight" }
sqldelight-native-driver = { module = "app.cash.sqldelight:native-driver", version.ref = "sqldelight" }
sqldelight-sqlite-driver = { module = "app.cash.sqldelight:sqlite-driver", version.ref = "sqldelight" }
koin-core = { module = "io.insert-koin:koin-core", version.ref = "koin" }
koin-core-viewmodel = { module = "io.insert-koin:koin-core-viewmodel", version.ref = "koin" }
koin-compose = { module = "io.insert-koin:koin-compose", version.ref = "koin" }
koin-compose-viewmodel = { module = "io.insert-koin:koin-compose-viewmodel", version.ref = "koin" }
koin-android = { module = "io.insert-koin:koin-android", version.ref = "koin" }
koin-test = { module = "io.insert-koin:koin-test", version.ref = "koin" }
compose-runtime = { module = "org.jetbrains.compose.runtime:runtime", version.ref = "compose-multiplatform" }
compose-foundation = { module = "org.jetbrains.compose.foundation:foundation", version.ref = "compose-multiplatform" }
compose-ui = { module = "org.jetbrains.compose.ui:ui", version.ref = "compose-multiplatform" }
compose-material3 = { module = "org.jetbrains.compose.material3:material3", version.ref = "compose-material3" }
jb-lifecycle-viewmodel-compose = { module = "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose", version.ref = "jb-lifecycle" }
jb-lifecycle-runtime-compose = { module = "org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose", version.ref = "jb-lifecycle" }
jb-navigation-compose = { module = "org.jetbrains.androidx.navigation:navigation-compose", version.ref = "jb-navigation" }
coil-compose = { module = "io.coil-kt.coil3:coil-compose", version.ref = "coil" }
coil-network-ktor3 = { module = "io.coil-kt.coil3:coil-network-ktor3", version.ref = "coil" }
androidx-activity-compose = { module = "androidx.activity:activity-compose", version.ref = "androidx-activity" }
kotest-property = { module = "io.kotest:kotest-property", version.ref = "kotest" }
junit = { module = "junit:junit", version.ref = "junit" }

[plugins]
kotlin-multiplatform = { id = "org.jetbrains.kotlin.multiplatform", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
compose-compiler = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
compose-multiplatform = { id = "org.jetbrains.compose", version.ref = "compose-multiplatform" }
android-application = { id = "com.android.application", version.ref = "agp" }
android-kmp-library = { id = "com.android.kotlin.multiplatform.library", version.ref = "agp" }
sqldelight = { id = "app.cash.sqldelight", version.ref = "sqldelight" }
```

- [ ] **Step 4: Write `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`**

`settings.gradle.kts`:
```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "mtg-collection-scanner"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":androidApp")
include(":shared:domain")
include(":shared:testing")
include(":shared:recognition")
include(":shared:data")
include(":shared:features")
include(":shared:app")
```

`build.gradle.kts`:
```kotlin
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.sqldelight) apply false
}
```

`gradle.properties`:
```properties
org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8
org.gradle.configuration-cache=true
org.gradle.caching=true
kotlin.code.style=official
kotlin.native.ignoreDisabledTargets=true
android.useAndroidX=true
android.nonTransitiveRClass=true
```

- [ ] **Step 5: Write the shared module build files**

`shared/domain/build.gradle.kts`:
```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

kotlin {
    android {
        namespace = "dev.edulpn.cardscanner.domain"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(projects.shared.testing)
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kotest.property)
        }
    }
}
```

`shared/testing/build.gradle.kts`: same as domain with `namespace = "dev.edulpn.cardscanner.testing"` and these source sets:
```kotlin
    sourceSets {
        commonMain.dependencies {
            api(projects.shared.domain)
            api(libs.kotlinx.coroutines.core)
        }
    }
```

`shared/recognition/build.gradle.kts`: same as domain with `namespace = "dev.edulpn.cardscanner.recognition"` and:
```kotlin
    sourceSets {
        commonMain.dependencies {
            api(projects.shared.domain)
        }
        commonTest.dependencies {
            implementation(projects.shared.testing)
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kotest.property)
        }
    }
```

`shared/data/build.gradle.kts`:
```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
}

kotlin {
    android {
        namespace = "dev.edulpn.cardscanner.data"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(projects.shared.domain)
            implementation(projects.shared.recognition)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.okio)
            implementation(libs.sqldelight.runtime)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sqldelight.android.driver)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.sqldelight.native.driver)
        }
        commonTest.dependencies {
            implementation(projects.shared.testing)
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.okio.fakefilesystem)
        }
        jvmTest.dependencies {
            implementation(libs.sqldelight.sqlite.driver)
        }
    }
}

sqldelight {
    databases {
        create("CatalogDatabase") {
            packageName.set("dev.edulpn.cardscanner.data.catalog.db")
        }
    }
}
```

`shared/features/build.gradle.kts`:
```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    android {
        namespace = "dev.edulpn.cardscanner.features"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(projects.shared.domain)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.jb.lifecycle.viewmodel.compose)
            implementation(libs.jb.lifecycle.runtime.compose)
            implementation(libs.jb.navigation.compose)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
        }
        jvmTest.dependencies {
            implementation(projects.shared.testing)
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
```

`shared/app/build.gradle.kts`:
```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

kotlin {
    android {
        namespace = "dev.edulpn.cardscanner.app"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(projects.shared.domain)
            implementation(projects.shared.recognition)
            implementation(projects.shared.data)
            implementation(projects.shared.features)
            implementation(libs.koin.core)
            implementation(libs.koin.core.viewmodel)
            implementation(libs.ktor.client.core)
            implementation(libs.okio)
        }
        androidMain.dependencies {
            implementation(libs.koin.android)
            implementation(libs.ktor.client.okhttp)
        }
    }
}
```

- [ ] **Step 6: Placeholder `App` composable and Android host**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt`:
```kotlin
package dev.edulpn.cardscanner.features

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun App() {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Text("Card Scanner")
        }
    }
}
```

`androidApp/build.gradle.kts`:
```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "dev.edulpn.cardscanner"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.edulpn.cardscanner"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(projects.shared.app)
    implementation(projects.shared.features)
    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.android)
    testImplementation(libs.junit)
    testImplementation(libs.koin.test)
}
```

`androidApp/src/main/AndroidManifest.xml`:
```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

    <application
        android:allowBackup="false"
        android:label="Card Scanner"
        android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```
`allowBackup="false"`: the catalog is disposable, and the collection gets its own backup file in M1 (§9).

`androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt`:
```kotlin
package dev.edulpn.cardscanner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.edulpn.cardscanner.features.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App() }
    }
}
```

- [ ] **Step 7: Build**

Run: `./gradlew :androidApp:assembleDebug jvmTest`
Expected: `BUILD SUCCESSFUL`. Test tasks report `NO-SOURCE`. If dependency resolution fails, apply the version-gate rule at the top of this task.

- [ ] **Step 8: Write CI**

`.github/workflows/ci.yml`:
```yaml
name: CI

on:
  pull_request:
  push:
    branches: [main]

jobs:
  android:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: "21"
      - uses: gradle/actions/setup-gradle@v6
      - run: ./gradlew check :androidApp:assembleDebug --stacktrace
```
On Linux, iOS targets are skipped (`kotlin.native.ignoreDisabledTargets=true`), so `check` runs the JVM tests, Android unit tests and lint.

- [ ] **Step 9: Document building in the README**

Append to `README.md`:
````markdown
## Building

Requirements: JDK 21 (`JAVA_HOME` set) and the Android SDK with platform 37. Xcode is only needed for iOS targets.

```bash
./gradlew jvmTest                      # all shared unit tests, fast
./gradlew :androidApp:installDebug     # install on a connected phone
./gradlew check                        # everything CI runs (on macOS this also runs iOS simulator tests)
```
````

- [ ] **Step 10: Commit**

```bash
git add -A
git commit -m "Scaffold KMP modules, Android host and CI"
```

---

### Task 2: Domain catalog vocabulary and test fakes

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/{Identifiers,PrintingAttributes,Money,Printing,CatalogPorts}.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/{Fixtures,Fakes}.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/catalog/{IdentifiersTest,MoneyTest,PrintingTest}.kt`

**Interfaces:**
- Produces (package `dev.edulpn.cardscanner.domain.catalog`):
  - `value class PrintingId(val value: String)`, `OracleId`, `IllustrationId` (validated Scryfall UUIDs)
  - `value class SetCode` with `SetCode.of(raw: String)` and `.value`; `value class CollectorNumber(val value: String) : Comparable`; `value class Language(val code: String)` with `Language.ENGLISH`
  - `enum Finish { NONFOIL, FOIL, ETCHED }` with `fromScryfall(String): Finish?`; `enum Rarity` with `fromScryfall(String): Rarity`
  - `enum Currency { USD, EUR }`, `data class Money(minorUnits: Long, currency)` with `Money.parseOrNull(String?, Currency)`
  - `data class Prices(usd, usdFoil, usdEtched, eur, eurFoil: Money?)`, `data class Printing(...)` (fields below), `data class CardName(oracleId, name)`, `data class CardSearchResult(oracleId, printing, score)`, `data class CatalogMeta(bulkUpdatedAt: Instant, gameplayHash: String?, printingCount: Long)`
  - Ports: `CatalogStore`, `FreshnessSource`, `CatalogInstaller`, `NetworkStatus`, `CardSearchRepository`; `sealed interface InstallProgress`; `sealed class CatalogError`
  - `CatalogAction`, `FreshnessManifest`, `BulkFileInfo` and `Recommendation` are declared in Task 3, but `CatalogPorts.kt` already references `CatalogAction.Download`, `FreshnessManifest` and `BulkFileInfo`. So this task creates `Freshness.kt` with **only those data types**, and Task 3 adds the policy class to it.
- Produces (package `dev.edulpn.cardscanner.testing`): `testUuid(n)`, `oracleIdOf(n)`, `aPrinting(...)`, `aCatalogMeta(...)`, `FakeCatalogStore`, `FakeFreshnessSource`, `FakeCatalogInstaller`, `FakeNetworkStatus`, `FakeCardSearchRepository`.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/catalog/IdentifiersTest.kt`:
```kotlin
package dev.edulpn.cardscanner.domain.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class IdentifiersTest {
    @Test
    fun printingIdAcceptsScryfallUuidsOnly() {
        PrintingId("0afa0e33-4804-4b00-b625-c2d6b61090fc")
        assertFailsWith<IllegalArgumentException> { PrintingId("not-a-uuid") }
        assertFailsWith<IllegalArgumentException> { PrintingId("0AFA0E33-4804-4B00-B625-C2D6B61090FC") }
    }

    @Test
    fun setCodeIsNormalisedToLowerCase() {
        assertEquals("dmu", SetCode.of(" DMU ").value)
        assertEquals("30a", SetCode.of("30A").value)
        assertFailsWith<IllegalArgumentException> { SetCode.of("") }
        assertFailsWith<IllegalArgumentException> { SetCode.of("dm-u") }
    }

    @Test
    fun collectorNumbersSortByNumericPrefixThenText() {
        val sorted = listOf("123a", "12", "★5", "123", "2").map(::CollectorNumber).sorted().map { it.value }
        assertEquals(listOf("2", "12", "123", "123a", "★5"), sorted)
        assertNull(CollectorNumber("★5").numericPrefix)
    }

    @Test
    fun languageCodesFollowScryfall() {
        assertEquals("en", Language.ENGLISH.code)
        Language("zhs")
        assertFailsWith<IllegalArgumentException> { Language("EN") }
    }

    @Test
    fun finishAndRarityParseScryfallNames() {
        assertEquals(Finish.ETCHED, Finish.fromScryfall("etched"))
        assertNull(Finish.fromScryfall("glossy"))
        assertEquals(Rarity.MYTHIC, Rarity.fromScryfall("mythic"))
        assertEquals(Rarity.SPECIAL, Rarity.fromScryfall("something-new"))
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/catalog/MoneyTest.kt`:
```kotlin
package dev.edulpn.cardscanner.domain.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MoneyTest {
    @Test
    fun parsesScryfallDecimalStrings() {
        assertEquals(Money(25, Currency.USD), Money.parseOrNull("0.25", Currency.USD))
        assertEquals(Money(1200, Currency.EUR), Money.parseOrNull("12", Currency.EUR))
        assertEquals(Money(1250, Currency.EUR), Money.parseOrNull("12.5", Currency.EUR))
    }

    @Test
    fun missingOrMalformedPricesAreNull() {
        assertNull(Money.parseOrNull(null, Currency.USD))
        assertNull(Money.parseOrNull("", Currency.USD))
        assertNull(Money.parseOrNull("1.234", Currency.USD))
        assertNull(Money.parseOrNull("-1.00", Currency.USD))
    }

    @Test
    fun negativeAmountsAreRejected() {
        assertFailsWith<IllegalArgumentException> { Money(-1, Currency.USD) }
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/catalog/PrintingTest.kt`:
```kotlin
package dev.edulpn.cardscanner.domain.catalog

import dev.edulpn.cardscanner.testing.aPrinting
import kotlin.test.Test
import kotlin.test.assertFailsWith

class PrintingTest {
    @Test
    fun aPrintingNeedsAtLeastOneFinish() {
        assertFailsWith<IllegalArgumentException> { aPrinting(finishes = emptySet()) }
    }

    @Test
    fun releaseDateMustBeIsoDate() {
        assertFailsWith<IllegalArgumentException> { aPrinting(releasedAt = "30/09/2011") }
    }

    @Test
    fun nameMustNotBeBlank() {
        assertFailsWith<IllegalArgumentException> { aPrinting(name = " ") }
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest`
Expected: compilation FAILS with unresolved references (`PrintingId`, `aPrinting`, …).

- [ ] **Step 3: Implement the domain types**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/Identifiers.kt`:
```kotlin
package dev.edulpn.cardscanner.domain.catalog

import kotlin.jvm.JvmInline

private val SCRYFALL_UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
private val LANGUAGE_CODE = Regex("^[a-z]{2,3}$")

/** A Scryfall card object id: one printing, in one language. */
@JvmInline
value class PrintingId(val value: String) {
    init { require(SCRYFALL_UUID.matches(value)) { "Not a Scryfall id: $value" } }
}

/** Identifies a card regardless of printing. */
@JvmInline
value class OracleId(val value: String) {
    init { require(SCRYFALL_UUID.matches(value)) { "Not an oracle id: $value" } }
}

/** Identifies one piece of artwork, shared by every printing that reuses it. */
@JvmInline
value class IllustrationId(val value: String) {
    init { require(SCRYFALL_UUID.matches(value)) { "Not an illustration id: $value" } }
}

/** Lower-case alphanumeric set code such as `dmu`, `plst` or `30a`. */
@JvmInline
value class SetCode private constructor(val value: String) {
    companion object {
        fun of(raw: String): SetCode {
            val code = raw.trim().lowercase()
            require(code.isNotEmpty() && code.all { it in 'a'..'z' || it in '0'..'9' }) { "Not a set code: $raw" }
            return SetCode(code)
        }
    }
}

/** Collector numbers are text (`123`, `123a`, `★12`). They sort by numeric prefix, then by text. */
@JvmInline
value class CollectorNumber(val value: String) : Comparable<CollectorNumber> {
    init { require(value.isNotBlank()) { "Collector number is blank" } }

    val numericPrefix: Int? get() = value.takeWhile { it.isDigit() }.toIntOrNull()

    override fun compareTo(other: CollectorNumber): Int =
        compareValuesBy(this, other, { it.numericPrefix ?: Int.MAX_VALUE }, { it.value })
}

/** A Scryfall language code such as `en`, `ja` or `zhs`. */
@JvmInline
value class Language(val code: String) {
    init { require(LANGUAGE_CODE.matches(code)) { "Not a Scryfall language code: $code" } }

    companion object {
        val ENGLISH = Language("en")
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/PrintingAttributes.kt`:
```kotlin
package dev.edulpn.cardscanner.domain.catalog

enum class Finish(val scryfallName: String) {
    NONFOIL("nonfoil"),
    FOIL("foil"),
    ETCHED("etched");

    companion object {
        fun fromScryfall(name: String): Finish? = entries.firstOrNull { it.scryfallName == name }
    }
}

enum class Rarity(val scryfallName: String) {
    COMMON("common"),
    UNCOMMON("uncommon"),
    RARE("rare"),
    MYTHIC("mythic"),
    SPECIAL("special"),
    BONUS("bonus");

    companion object {
        /** Unknown rarities map to [SPECIAL] rather than dropping the printing. */
        fun fromScryfall(name: String): Rarity = entries.firstOrNull { it.scryfallName == name } ?: SPECIAL
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/Money.kt`:
```kotlin
package dev.edulpn.cardscanner.domain.catalog

enum class Currency { USD, EUR }

/** An amount in minor units (cents). */
data class Money(val minorUnits: Long, val currency: Currency) {
    init { require(minorUnits >= 0) { "Negative amount: $minorUnits" } }

    companion object {
        private val DECIMAL = Regex("^(\\d+)(?:\\.(\\d{1,2}))?$")

        /** Parses Scryfall's decimal price strings such as "0.25" or "12". */
        fun parseOrNull(decimal: String?, currency: Currency): Money? {
            val match = decimal?.trim()?.let(DECIMAL::matchEntire) ?: return null
            val whole = match.groupValues[1].toLong()
            val fraction = match.groupValues[2].padEnd(2, '0').toLong()
            return Money(whole * 100 + fraction, currency)
        }
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/Printing.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

data class Prices(
    val usd: Money? = null,
    val usdFoil: Money? = null,
    val usdEtched: Money? = null,
    val eur: Money? = null,
    val eurFoil: Money? = null,
)

/** One printing from the catalog. `finishes` is never empty, because a copy's finish must come from it (spec §6.2). */
data class Printing(
    val id: PrintingId,
    val oracleId: OracleId,
    val illustrationId: IllustrationId?,
    val name: String,
    val setCode: SetCode,
    val setName: String,
    val collectorNumber: CollectorNumber,
    val language: Language,
    val rarity: Rarity,
    val finishes: Set<Finish>,
    /** ISO-8601 date, `yyyy-MM-dd`. */
    val releasedAt: String,
    val isPromo: Boolean,
    val artist: String?,
    val typeLine: String,
    /** Scryfall `small` full-card image. */
    val thumbnailUrl: String?,
    /** Scryfall `normal` full-card image. */
    val imageUrl: String?,
    val prices: Prices,
) {
    init {
        require(name.isNotBlank()) { "Printing ${id.value} has no name" }
        require(finishes.isNotEmpty()) { "Printing ${id.value} has no finishes" }
        require(ISO_DATE.matches(releasedAt)) { "Printing ${id.value} has a bad release date: $releasedAt" }
    }
}

/** A searchable name: a card's full name or one of its face names. */
data class CardName(val oracleId: OracleId, val name: String)

data class CardSearchResult(val oracleId: OracleId, val printing: Printing, val score: Double)

data class CatalogMeta(
    val bulkUpdatedAt: Instant,
    /** The manifest hash this catalog was built against; null when it was built from the direct Scryfall fallback. */
    val gameplayHash: String?,
    val printingCount: Long,
)
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/Freshness.kt` (data types only; Task 3 adds the policy):
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Informational only: describes the change since the previous manifest (spec §7.4). */
enum class Recommendation { FULL, PRICES, NONE }

data class FreshnessManifest(
    val bulkUpdatedAt: Instant,
    val downloadUri: String,
    val compressedSizeBytes: Long?,
    val gameplayHash: String,
    val recommendation: Recommendation,
)

data class BulkFileInfo(val updatedAt: Instant, val downloadUri: String, val compressedSizeBytes: Long?)

sealed interface CatalogAction {
    data object UpToDate : CatalogAction

    /** Neither the manifest nor Scryfall could be reached. */
    data object Unreachable : CatalogAction

    data class Download(
        val downloadUri: String,
        val bulkUpdatedAt: Instant,
        val gameplayHash: String?,
        val compressedSizeBytes: Long?,
        val reason: Reason,
    ) : CatalogAction

    enum class Reason { MISSING, FORCED, GAMEPLAY_CHANGED, PRICES_STALE, STALE_NO_MANIFEST }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt`:
```kotlin
package dev.edulpn.cardscanner.domain.catalog

/** Read access to the installed catalog. Every method returns empty or null when no catalog is installed. */
interface CatalogStore {
    suspend fun meta(): CatalogMeta?
    suspend fun printing(id: PrintingId): Printing?

    /** Newest release first. */
    suspend fun printingsOf(oracleId: OracleId): List<Printing>
    suspend fun allNames(): List<CardName>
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
```

- [ ] **Step 4: Implement the shared fixtures and fakes**

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Prices
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** A valid, deterministic Scryfall-shaped UUID for test number [n]. */
fun testUuid(n: Int): String = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

fun oracleIdOf(oracle: Int): OracleId = OracleId(testUuid(100_000 + oracle))

fun aPrinting(
    n: Int = 1,
    name: String = "Test Card $n",
    oracle: Int = n,
    setCode: String = "tst",
    collectorNumber: String = "$n",
    releasedAt: String = "2024-01-01",
    isPromo: Boolean = false,
    finishes: Set<Finish> = setOf(Finish.NONFOIL),
): Printing = Printing(
    id = PrintingId(testUuid(n)),
    oracleId = oracleIdOf(oracle),
    illustrationId = IllustrationId(testUuid(200_000 + n)),
    name = name,
    setCode = SetCode.of(setCode),
    setName = "Test Set",
    collectorNumber = CollectorNumber(collectorNumber),
    language = Language.ENGLISH,
    rarity = Rarity.COMMON,
    finishes = finishes,
    releasedAt = releasedAt,
    isPromo = isPromo,
    artist = "Test Artist",
    typeLine = "Artifact",
    thumbnailUrl = "https://cards.scryfall.io/small/front/test/$n.jpg",
    imageUrl = "https://cards.scryfall.io/normal/front/test/$n.jpg",
    prices = Prices(usd = Money(100, Currency.USD)),
)

fun aCatalogMeta(
    bulkUpdatedAt: String = "2026-11-01T10:00:00Z",
    gameplayHash: String? = "sha256:aaa",
    printingCount: Long = 100,
): CatalogMeta = CatalogMeta(Instant.parse(bulkUpdatedAt), gameplayHash, printingCount)
```

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt`:
```kotlin
package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.BulkFileInfo
import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.NetworkStatus
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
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
    override suspend fun printingsOf(oracleId: OracleId): List<Printing> =
        printings.filter { it.oracleId == oracleId }.sortedByDescending { it.releasedAt }

    override suspend fun allNames(): List<CardName> {
        allNamesCalls++
        return names
    }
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
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest`
Expected: PASS, 11 tests.

- [ ] **Step 6: Commit**

```bash
git add shared/domain shared/testing
git commit -m "Add catalog value objects, printing model, ports and test fakes"
```

---

### Task 3: Freshness policy and `RefreshCatalog` use case

**Files:**
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/Freshness.kt` (append the policy)
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/RefreshCatalog.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/catalog/{CatalogFreshnessPolicyTest,RefreshCatalogTest}.kt`

**Interfaces:**
- Consumes: Task 2 types and fakes.
- Produces:
  - `class CatalogFreshnessPolicy(priceRefreshInterval: Duration, fallbackRefreshInterval: Duration)` with `fun decide(local: CatalogMeta?, manifest: FreshnessManifest?, bulk: BulkFileInfo?, force: Boolean): CatalogAction`
  - `class RefreshCatalog(catalog: CatalogStore, freshness: FreshnessSource, installer: CatalogInstaller, network: NetworkStatus, policy: CatalogFreshnessPolicy)` with `suspend operator fun invoke(force: Boolean = false, allowMetered: Boolean = false, onProgress: (InstallProgress) -> Unit = {}): RefreshOutcome`
  - `sealed interface RefreshOutcome`: `UpToDate(meta)`, `Installed(meta)`, `Offline(meta)`, `WaitingForUnmetered(current: CatalogMeta?, pending: CatalogAction.Download)`, `Failed(error: CatalogError, current: CatalogMeta?)`

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogFreshnessPolicyTest.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import dev.edulpn.cardscanner.testing.aCatalogMeta
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CatalogFreshnessPolicyTest {
    private val policy = CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days)
    private val localTime = "2026-11-01T10:00:00Z"
    private val local = aCatalogMeta(bulkUpdatedAt = localTime, gameplayHash = "sha256:aaa")

    private fun manifest(daysAfterLocal: Int, hash: String = "sha256:aaa") = FreshnessManifest(
        bulkUpdatedAt = Instant.parse(localTime) + daysAfterLocal.days,
        downloadUri = "https://data.scryfall.io/default-cards/manifest.jsonl.gz",
        compressedSizeBytes = 81_000_000,
        gameplayHash = hash,
        recommendation = Recommendation.NONE,
    )

    private fun bulk(daysAfterLocal: Int) = BulkFileInfo(
        updatedAt = Instant.parse(localTime) + daysAfterLocal.days,
        downloadUri = "https://data.scryfall.io/default-cards/bulk.jsonl.gz",
        compressedSizeBytes = 80_000_000,
    )

    private fun download(action: CatalogAction): CatalogAction.Download = assertIs<CatalogAction.Download>(action)

    @Test
    fun noCatalogDownloadsFromTheManifest() {
        val action = download(policy.decide(local = null, manifest = manifest(1), bulk = null, force = false))
        assertEquals(CatalogAction.Download.Reason.MISSING, action.reason)
        assertEquals("https://data.scryfall.io/default-cards/manifest.jsonl.gz", action.downloadUri)
        assertEquals("sha256:aaa", action.gameplayHash)
    }

    @Test
    fun forceAlwaysDownloads() {
        val action = download(policy.decide(local, manifest(0), bulk = null, force = true))
        assertEquals(CatalogAction.Download.Reason.FORCED, action.reason)
    }

    @Test
    fun changedGameplayHashDownloadsImmediately() {
        val action = download(policy.decide(local, manifest(0, hash = "sha256:bbb"), bulk = null, force = false))
        assertEquals(CatalogAction.Download.Reason.GAMEPLAY_CHANGED, action.reason)
        assertEquals("sha256:bbb", action.gameplayHash)
    }

    @Test
    fun pricesRefreshAfterTheInterval() {
        val action = download(policy.decide(local, manifest(7), bulk = null, force = false))
        assertEquals(CatalogAction.Download.Reason.PRICES_STALE, action.reason)
    }

    @Test
    fun recentPriceOnlyChangesWait() {
        assertEquals(CatalogAction.UpToDate, policy.decide(local, manifest(2), bulk = null, force = false))
    }

    @Test
    fun withoutManifestTheBulkFileDecidesWeekly() {
        val stale = download(policy.decide(local, manifest = null, bulk = bulk(8), force = false))
        assertEquals(CatalogAction.Download.Reason.STALE_NO_MANIFEST, stale.reason)
        assertEquals(null, stale.gameplayHash)
        assertEquals(CatalogAction.UpToDate, policy.decide(local, manifest = null, bulk = bulk(1), force = false))
    }

    @Test
    fun nothingReachableIsUnreachable() {
        assertEquals(CatalogAction.Unreachable, policy.decide(local, manifest = null, bulk = null, force = false))
        assertEquals(CatalogAction.Unreachable, policy.decide(null, manifest = null, bulk = null, force = true))
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/catalog/RefreshCatalogTest.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import dev.edulpn.cardscanner.testing.FakeCatalogInstaller
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeFreshnessSource
import dev.edulpn.cardscanner.testing.FakeNetworkStatus
import dev.edulpn.cardscanner.testing.aCatalogMeta
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class RefreshCatalogTest {
    private val manifest = FreshnessManifest(
        bulkUpdatedAt = Instant.parse("2026-11-29T10:00:00Z"),
        downloadUri = "https://data.scryfall.io/default-cards/x.jsonl.gz",
        compressedSizeBytes = 81_000_000,
        gameplayHash = "sha256:new",
        recommendation = Recommendation.FULL,
    )
    private val installed = aCatalogMeta(bulkUpdatedAt = "2026-11-29T10:00:00Z", gameplayHash = "sha256:new")

    private val store = FakeCatalogStore()
    private val freshness = FakeFreshnessSource(manifest = manifest)
    private val network = FakeNetworkStatus(unmetered = true)
    private val installer = FakeCatalogInstaller(store) { installed }
    private val refresh = RefreshCatalog(
        catalog = store,
        freshness = freshness,
        installer = installer,
        network = network,
        policy = CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days),
    )

    @Test
    fun firstRunOnWifiInstalls() = runTest {
        val outcome = refresh()
        assertEquals(RefreshOutcome.Installed(installed), outcome)
        assertEquals(CatalogAction.Download.Reason.MISSING, installer.installs.single().reason)
    }

    @Test
    fun firstRunOnMobileDataWaitsForConsent() = runTest {
        network.unmetered = false
        val outcome = assertIs<RefreshOutcome.WaitingForUnmetered>(refresh())
        assertEquals(null, outcome.current)
        assertEquals(0, installer.installs.size)

        assertEquals(RefreshOutcome.Installed(installed), refresh(allowMetered = true))
    }

    @Test
    fun matchingCatalogIsUpToDate() = runTest {
        store.meta = installed
        assertEquals(RefreshOutcome.UpToDate(installed), refresh())
        assertEquals(0, installer.installs.size)
    }

    @Test
    fun unreachableKeepsTheCurrentCatalog() = runTest {
        val current = aCatalogMeta()
        store.meta = current
        freshness.manifest = null
        assertEquals(RefreshOutcome.Offline(current), refresh())
    }

    @Test
    fun unreachableWithoutCatalogFails() = runTest {
        freshness.manifest = null
        val outcome = assertIs<RefreshOutcome.Failed>(refresh())
        assertIs<CatalogError.Unavailable>(outcome.error)
    }

    @Test
    fun installerFailureKeepsTheCurrentCatalog() = runTest {
        val current = aCatalogMeta(gameplayHash = "sha256:old")
        store.meta = current
        val error = CatalogError.ValidationFailed("too few printings")
        installer.result = { throw error }
        val outcome = assertIs<RefreshOutcome.Failed>(refresh())
        assertSame(error, outcome.error)
        assertEquals(current, outcome.current)
    }

    @Test
    fun bulkInfoIsOnlyFetchedWithoutManifest() = runTest {
        refresh()
        assertEquals(0, freshness.bulkCalls)
        freshness.manifest = null
        refresh()
        assertEquals(1, freshness.bulkCalls)
    }

    @Test
    fun progressIsForwarded() = runTest {
        installer.progress = listOf(InstallProgress.Downloading(10, 100), InstallProgress.Swapping)
        val seen = mutableListOf<InstallProgress>()
        refresh(onProgress = { seen += it })
        assertEquals(installer.progress, seen)
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest`
Expected: compilation FAILS (`CatalogFreshnessPolicy`, `RefreshCatalog` unresolved).

- [ ] **Step 3: Implement the policy**

Append to `Freshness.kt`:
```kotlin
/**
 * Decides whether the installed catalog should be replaced (spec §7.4). It compares the manifest with local
 * state instead of trusting the manifest's `recommendation`, because a phone may have missed several manifests.
 */
class CatalogFreshnessPolicy(
    private val priceRefreshInterval: kotlin.time.Duration,
    private val fallbackRefreshInterval: kotlin.time.Duration,
) {
    fun decide(local: CatalogMeta?, manifest: FreshnessManifest?, bulk: BulkFileInfo?, force: Boolean): CatalogAction {
        val latest = manifest?.let { Latest(it.downloadUri, it.bulkUpdatedAt, it.gameplayHash, it.compressedSizeBytes) }
            ?: bulk?.let { Latest(it.downloadUri, it.updatedAt, null, it.compressedSizeBytes) }
            ?: return CatalogAction.Unreachable

        val reason = when {
            local == null -> CatalogAction.Download.Reason.MISSING
            force -> CatalogAction.Download.Reason.FORCED
            manifest != null && manifest.gameplayHash != local.gameplayHash -> CatalogAction.Download.Reason.GAMEPLAY_CHANGED
            manifest != null && latest.updatedAt - local.bulkUpdatedAt >= priceRefreshInterval -> CatalogAction.Download.Reason.PRICES_STALE
            manifest == null && latest.updatedAt - local.bulkUpdatedAt >= fallbackRefreshInterval -> CatalogAction.Download.Reason.STALE_NO_MANIFEST
            else -> return CatalogAction.UpToDate
        }
        return CatalogAction.Download(latest.downloadUri, latest.updatedAt, latest.gameplayHash, latest.compressedSizeBytes, reason)
    }

    private data class Latest(
        val downloadUri: String,
        val updatedAt: Instant,
        val gameplayHash: String?,
        val compressedSizeBytes: Long?,
    )
}
```

- [ ] **Step 4: Implement the use case**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/RefreshCatalog.kt`:
```kotlin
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
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest`
Expected: PASS (11 earlier + 15 new).

- [ ] **Step 6: Commit**

```bash
git add shared/domain
git commit -m "Add catalog freshness policy and RefreshCatalog use case"
```

---

### Task 4: Fuzzy name matcher

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/{NameNormalizer,EditDistance,TrigramNameMatcher}.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/names/{NameNormalizerTest,TrigramNameMatcherTest}.kt`

**Interfaces:**
- Consumes: `CardName`, `OracleId` (Task 2).
- Produces: `object NameNormalizer { fun normalize(raw: String): String; fun matchKey(raw: String): String }`, and `class TrigramNameMatcher(names: List<CardName>)` with `fun match(query: String, limit: Int = 10): List<TrigramNameMatcher.Match>`, where `Match(oracleId: OracleId, name: String, score: Double)`. Scores are 1.0 for an exact key, 0.90–0.99 for a prefix, and at most 0.9 for an edit-distance match. Results contain one entry per oracle id, best first.

- [ ] **Step 1: Write the failing tests**

`shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/names/NameNormalizerTest.kt`:
```kotlin
package dev.edulpn.cardscanner.recognition.names

import kotlin.test.Test
import kotlin.test.assertEquals

class NameNormalizerTest {
    @Test
    fun foldsCaseDiacriticsAndPunctuation() {
        assertEquals("jotun grunt", NameNormalizer.normalize("Jötun Grunt"))
        assertEquals("aether vial", NameNormalizer.normalize("Æther Vial"))
        assertEquals("urzas saga", NameNormalizer.normalize("Urza’s Saga"))
        assertEquals("fire ice", NameNormalizer.normalize("Fire // Ice"))
        assertEquals("borrowing 100 000 arrows", NameNormalizer.normalize("Borrowing 100,000 Arrows"))
    }

    @Test
    fun matchKeyCollapsesCommonMisreads() {
        assertEquals(NameNormalizer.matchKey("Lightning Bolt"), NameNormalizer.matchKey("Lightning Bo1t"))
        assertEquals(NameNormalizer.matchKey("Thorn Elemental"), NameNormalizer.matchKey("Thom Elemental"))
        assertEquals(NameNormalizer.matchKey("Solemn Simulacrum"), NameNormalizer.matchKey("S0lemn Simulacrum"))
    }

    @Test
    fun blankInputGivesEmptyKey() {
        assertEquals("", NameNormalizer.matchKey(" // ! "))
    }
}
```

`shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/names/TrigramNameMatcherTest.kt`:
```kotlin
package dev.edulpn.cardscanner.recognition.names

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.testing.oracleIdOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrigramNameMatcherTest {
    private val plainNames = listOf(
        "Sol Ring", "Lightning Bolt", "Lightning Helix", "Lightning Greaves", "Counterspell", "Swords to Plowshares",
        "Jötun Grunt", "Urza's Saga", "Llanowar Elves", "Elvish Mystic", "Thorn Elemental", "Island", "Forest",
        "Solemn Simulacrum", "Sol Talisman", "Brainstorm", "Ponder", "Preordain", "Dark Ritual", "Birds of Paradise",
    )
    private val delver = oracleIdOf(999)
    private val names = plainNames.mapIndexed { i, name -> CardName(oracleIdOf(i), name) } + listOf(
        CardName(delver, "Delver of Secrets // Insectile Aberration"),
        CardName(delver, "Delver of Secrets"),
        CardName(delver, "Insectile Aberration"),
    )
    private val matcher = TrigramNameMatcher(names)

    private fun top(query: String) = matcher.match(query).first()

    @Test
    fun exactNameScoresOne() {
        val match = top("Sol Ring")
        assertEquals("Sol Ring", match.name)
        assertEquals(1.0, match.score)
    }

    @Test
    fun misreadNamesStillMatch() {
        assertEquals("Sol Ring", top("Sol Rinq").name)
        assertEquals("Lightning Bolt", top("Lightning Bo1t").name)
        assertEquals("Swords to Plowshares", top("Swords to Plowsharcs").name)
        assertEquals("Llanowar Elves", top("Llanowar Elvcs").name)
    }

    @Test
    fun diacriticsAndApostrophesAreOptional() {
        assertEquals("Jötun Grunt", top("Jotun Grunt").name)
        assertEquals("Urza's Saga", top("urzas saga").name)
    }

    @Test
    fun prefixesFindTheirCards() {
        val names = matcher.match("lightn", limit = 3).map { it.name }.toSet()
        assertEquals(setOf("Lightning Bolt", "Lightning Helix", "Lightning Greaves"), names)
    }

    @Test
    fun faceNamesResolveToOneResultPerCard() {
        val matches = matcher.match("Insectile Aberation")
        assertEquals(delver, matches.first().oracleId)
        assertEquals(1, matches.count { it.oracleId == delver })
    }

    @Test
    fun emptyQueryMatchesNothing() {
        assertTrue(matcher.match("  !  ").isEmpty())
    }

    @Test
    fun everyKnownNameIsItsOwnBestMatch() = runTest {
        checkAll(Arb.element(plainNames)) { name ->
            assertEquals(name, top(name).name)
        }
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:recognition:jvmTest`
Expected: compilation FAILS (`NameNormalizer`, `TrigramNameMatcher` unresolved).

- [ ] **Step 3: Implement the normalizer**

`shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/NameNormalizer.kt`:
```kotlin
package dev.edulpn.cardscanner.recognition.names

/** Turns card names, and text read off cards, into comparable keys (spec §7.5). */
object NameNormalizer {
    private val FOLDS: Map<Char, String> = mapOf(
        'á' to "a", 'à' to "a", 'â' to "a", 'ä' to "a", 'ã' to "a", 'å' to "a",
        'é' to "e", 'è' to "e", 'ê' to "e", 'ë' to "e",
        'í' to "i", 'ì' to "i", 'î' to "i", 'ï' to "i",
        'ó' to "o", 'ò' to "o", 'ô' to "o", 'ö' to "o", 'õ' to "o",
        'ú' to "u", 'ù' to "u", 'û' to "u", 'ü' to "u",
        'ñ' to "n", 'ç' to "c", 'æ' to "ae", 'œ' to "oe",
    )
    private val APOSTROPHES = setOf('\'', '’')

    /** Applied to both catalog names and recognized text, so a misread folds onto the same key as the real name. */
    private val OCR_CONFUSIONS = listOf("rn" to "m", "0" to "o", "1" to "l", "5" to "s")

    /** Lower case, diacritics folded, apostrophes dropped, other punctuation turned into single spaces. */
    fun normalize(raw: String): String {
        val out = StringBuilder(raw.length)
        for (ch in raw.lowercase()) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> out.append(ch)
                ch in APOSTROPHES -> Unit
                else -> out.append(FOLDS[ch] ?: " ")
            }
        }
        return out.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** [normalize] plus confusion folding: the key the matcher compares. */
    fun matchKey(raw: String): String =
        OCR_CONFUSIONS.fold(normalize(raw)) { key, (from, to) -> key.replace(from, to) }
}
```

- [ ] **Step 4: Implement edit distance and the matcher**

`shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/EditDistance.kt`:
```kotlin
package dev.edulpn.cardscanner.recognition.names

/** Optimal string alignment distance: insertions, deletions, substitutions and adjacent transpositions. */
internal fun osaDistance(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length

    var beforePrevious = IntArray(b.length + 1)
    var previous = IntArray(b.length + 1) { it }
    var current = IntArray(b.length + 1)

    for (i in 1..a.length) {
        current[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var best = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                best = minOf(best, beforePrevious[j - 2] + 1)
            }
            current[j] = best
        }
        val recycled = beforePrevious
        beforePrevious = previous
        previous = current
        current = recycled
    }
    return previous[b.length]
}
```

`shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/TrigramNameMatcher.kt`:
```kotlin
package dev.edulpn.cardscanner.recognition.names

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.OracleId

/**
 * In-memory fuzzy matcher over every card and face name (spec §7.5). Candidates come from a sorted-prefix scan
 * plus a trigram index, and are re-ranked by edit distance. Immutable and safe to share between threads.
 */
class TrigramNameMatcher(names: List<CardName>) {

    data class Match(val oracleId: OracleId, val name: String, val score: Double)

    private class Entry(val oracleId: OracleId, val name: String, val key: String)

    private val entries: List<Entry> =
        names.map { Entry(it.oracleId, it.name, NameNormalizer.matchKey(it.name)) }.filter { it.key.isNotEmpty() }

    private val sortedByKey: IntArray = entries.indices.sortedBy { entries[it].key }.toIntArray()

    private val trigramIndex: Map<String, IntArray> = buildMap<String, MutableList<Int>> {
        entries.forEachIndexed { index, entry ->
            trigrams(entry.key).forEach { getOrPut(it) { mutableListOf() }.add(index) }
        }
    }.mapValues { it.value.toIntArray() }

    fun match(query: String, limit: Int = 10): List<Match> {
        val key = NameNormalizer.matchKey(query)
        if (key.isEmpty()) return emptyList()

        return (prefixCandidates(key) + trigramCandidates(key))
            .map { entries[it] to score(key, entries[it].key) }
            .sortedByDescending { it.second }
            .distinctBy { it.first.oracleId }
            .take(limit)
            .map { (entry, score) -> Match(entry.oracleId, entry.name, score) }
    }

    private fun prefixCandidates(key: String): Set<Int> {
        var low = 0
        var high = sortedByKey.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[sortedByKey[mid]].key < key) low = mid + 1 else high = mid
        }
        val found = LinkedHashSet<Int>()
        var i = low
        while (i < sortedByKey.size && found.size < MAX_PREFIX_CANDIDATES && entries[sortedByKey[i]].key.startsWith(key)) {
            found += sortedByKey[i]
            i++
        }
        return found
    }

    private fun trigramCandidates(key: String): Set<Int> {
        val shared = HashMap<Int, Int>()
        for (trigram in trigrams(key)) {
            trigramIndex[trigram]?.forEach { shared[it] = (shared[it] ?: 0) + 1 }
        }
        return shared.entries.sortedByDescending { it.value }.take(MAX_TRIGRAM_CANDIDATES).map { it.key }.toSet()
    }

    internal companion object {
        private const val MAX_PREFIX_CANDIDATES = 50
        private const val MAX_TRIGRAM_CANDIDATES = 200

        fun trigrams(key: String): Set<String> {
            val padded = "  $key "
            return (0..padded.length - 3).map { padded.substring(it, it + 3) }.toSet()
        }

        fun score(query: String, key: String): Double = when {
            key == query -> 1.0
            key.startsWith(query) -> 0.9 + 0.09 * query.length / key.length
            else -> {
                val distance = osaDistance(query, key)
                (1.0 - distance.toDouble() / maxOf(query.length, key.length)).coerceAtLeast(0.0) * 0.9
            }
        }
    }
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :shared:recognition:jvmTest`
Expected: PASS, 10 tests.

- [ ] **Step 6: Commit**

```bash
git add shared/recognition
git commit -m "Add fuzzy card name matcher"
```

---

### Task 5: Scryfall HTTP client and rate limiter

**Files:**
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/{ScryfallHttp,RateLimiter,ScryfallClient,ScryfallDtos,ScryfallException}.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/scryfall/{RateLimiterTest,ScryfallClientTest}.kt`

**Interfaces:**
- Produces:
  - `fun scryfallJson(): Json`, `fun scryfallHttpClient(engine: HttpClientEngine, appVersion: String, json: Json): HttpClient`, `const val APP_USER_AGENT_NAME = "CardScanner"`
  - `enum class ScryfallLane(val minInterval: Duration) { CARD_LOOKUP, GENERAL }`, `class RateLimiter(timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic)` with `suspend fun acquire(lane)` and `suspend fun pauseAll(duration)`
  - `class ScryfallClient(http: HttpClient, limiter: RateLimiter)` with `suspend fun bulkData(type: String): BulkDataDto`, `suspend fun sets(): List<SetDto>`, and `suspend fun download(url: String, fileSystem: FileSystem, destination: Path, onProgress: (Long, Long?) -> Unit = { _, _ -> })`
  - DTOs `ListDto<T>`, `BulkDataDto` (with `fileUri`), `SetDto`; `sealed class ScryfallException { Http(status, path), RateLimited(path) }`

- [ ] **Step 1: Write the failing tests**

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/scryfall/RateLimiterTest.kt`:
```kotlin
package dev.edulpn.cardscanner.data.scryfall

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class RateLimiterTest {
    @Test
    fun spacesCallsInTheSameLane() = runTest {
        val limiter = RateLimiter(testScheduler.timeSource)
        repeat(3) { limiter.acquire(ScryfallLane.GENERAL) }
        assertEquals(400, testScheduler.currentTime)
    }

    @Test
    fun lanesAreIndependent() = runTest {
        val limiter = RateLimiter(testScheduler.timeSource)
        limiter.acquire(ScryfallLane.CARD_LOOKUP)
        limiter.acquire(ScryfallLane.GENERAL)
        assertEquals(0, testScheduler.currentTime)
        limiter.acquire(ScryfallLane.CARD_LOOKUP)
        assertEquals(1_000, testScheduler.currentTime)
    }

    @Test
    fun pauseHoldsEveryLane() = runTest {
        val limiter = RateLimiter(testScheduler.timeSource)
        limiter.pauseAll(30.seconds)
        limiter.acquire(ScryfallLane.GENERAL)
        assertTrue(testScheduler.currentTime >= 30_000)
    }
}
```

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClientTest.kt`:
```kotlin
package dev.edulpn.cardscanner.data.scryfall

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ScryfallClientTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val bulkJson = """
        {"object":"bulk_data","type":"default_cards","updated_at":"2026-11-29T10:06:25.324+00:00",
         "jsonl_download_uri":"https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
         "compressed_size":81334802,"name":"Default Cards"}
    """.trimIndent()

    private val requests = mutableListOf<HttpRequestData>()

    private fun TestScope.client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): ScryfallClient {
        val engine = MockEngine { request ->
            requests += request
            handler(this, request)
        }
        return ScryfallClient(scryfallHttpClient(engine, appVersion = "1.2.3", json = scryfallJson()), RateLimiter(testScheduler.timeSource))
    }

    @Test
    fun sendsIdentifyingHeadersAndParsesBulkData() = runTest {
        val client = client { respond(bulkJson, HttpStatusCode.OK, jsonHeaders) }
        val bulk = client.bulkData("default_cards")

        assertEquals("https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz", bulk.fileUri)
        assertEquals(81_334_802, bulk.compressedSize)
        val request = requests.single()
        assertEquals("https://api.scryfall.com/bulk-data/default_cards", request.url.toString())
        assertEquals("CardScanner/1.2.3", request.headers[HttpHeaders.UserAgent])
        assertTrue(request.headers.getAll(HttpHeaders.Accept).orEmpty().isNotEmpty())
    }

    @Test
    fun rateLimitedResponsesPauseThenRetry() = runTest {
        var calls = 0
        val client = client {
            calls++
            if (calls == 1) respond("", HttpStatusCode.TooManyRequests) else respond(bulkJson, HttpStatusCode.OK, jsonHeaders)
        }
        client.bulkData("default_cards")
        assertEquals(2, calls)
        assertTrue(testScheduler.currentTime >= 30_000)
    }

    @Test
    fun persistentRateLimitingGivesUp() = runTest {
        val client = client { respond("", HttpStatusCode.TooManyRequests) }
        assertFailsWith<ScryfallException.RateLimited> { client.bulkData("default_cards") }
        assertEquals(4, requests.size)
    }

    @Test
    fun errorStatusesThrow() = runTest {
        val client = client { respond("""{"object":"error","status":404}""", HttpStatusCode.NotFound, jsonHeaders) }
        val error = assertFailsWith<ScryfallException.Http> { client.bulkData("nope") }
        assertEquals(404, error.status)
    }

    @Test
    fun parsesSets() = runTest {
        val client = client {
            respond(
                """{"object":"list","has_more":false,"data":[
                   {"object":"set","code":"isd","name":"Innistrad","set_type":"expansion","released_at":"2011-09-30",
                    "icon_svg_uri":"https://svgs.scryfall.io/sets/isd.svg","digital":false}]}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        }
        val set = client.sets().single()
        assertEquals("isd", set.code)
        assertEquals("expansion", set.setType)
    }

    @Test
    fun downloadsFilesWithProgress() = runTest {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val client = client { respond(bytes, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, bytes.size.toString())) }
        val fileSystem = FakeFileSystem()
        val target = "/catalog/default_cards.jsonl.gz".toPath()
        fileSystem.createDirectories(target.parent!!)
        var lastProgress = 0L

        client.download("https://data.scryfall.io/default-cards/x.jsonl.gz", fileSystem, target) { read, _ -> lastProgress = read }

        assertEquals(bytes.toList(), fileSystem.read(target) { readByteArray() }.toList())
        assertEquals(bytes.size.toLong(), lastProgress)
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:data:jvmTest`
Expected: compilation FAILS (`RateLimiter`, `ScryfallClient` unresolved).

- [ ] **Step 3: Implement the DTOs, the exception and the HTTP setup**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt`:
```kotlin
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
        get() = requireNotNull(jsonlDownloadUri ?: downloadUri) { "Bulk item $type has no download URI" }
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
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallException.kt`:
```kotlin
package dev.edulpn.cardscanner.data.scryfall

sealed class ScryfallException(message: String) : Exception(message) {
    class Http(val status: Int, val path: String) : ScryfallException("Scryfall returned HTTP $status for $path")
    class RateLimited(val path: String) : ScryfallException("Scryfall kept rate-limiting $path")
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallHttp.kt`:
```kotlin
package dev.edulpn.cardscanner.data.scryfall

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/** Name sent in every request's User-Agent. It identifies the app and never the user (spec §7.6). */
const val APP_USER_AGENT_NAME = "CardScanner"

fun scryfallJson(): Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

fun scryfallHttpClient(engine: HttpClientEngine, appVersion: String, json: Json): HttpClient = HttpClient(engine) {
    expectSuccess = false
    install(UserAgent) { agent = "$APP_USER_AGENT_NAME/$appVersion" }
    install(ContentNegotiation) { json(json) }
    defaultRequest { header(HttpHeaders.Accept, "application/json;q=0.9,*/*;q=0.8") }
}
```

- [ ] **Step 4: Implement the rate limiter**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/RateLimiter.kt`:
```kotlin
package dev.edulpn.cardscanner.data.scryfall

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Each lane is paced at half of Scryfall's published limit for it (spec §7.6). */
enum class ScryfallLane(val minInterval: Duration) {
    /** `/cards/collection` and `/cards/:set/:number/:lang`; Scryfall allows 2/s. */
    CARD_LOOKUP(1.seconds),

    /** Every other api.scryfall.com endpoint; Scryfall allows 10/s. */
    GENERAL(200.milliseconds),
}

/** One instance per app: every api.scryfall.com request acquires a slot first. */
class RateLimiter(private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
    private val mutex = Mutex()
    private val nextSlot = mutableMapOf<ScryfallLane, ComparableTimeMark>()
    private var pausedUntil: ComparableTimeMark? = null

    suspend fun acquire(lane: ScryfallLane) {
        val wait = mutex.withLock {
            val now = timeSource.markNow()
            val slot = listOfNotNull(now, nextSlot[lane], pausedUntil).max()
            nextSlot[lane] = slot + lane.minInterval
            slot - now
        }
        if (wait.isPositive()) delay(wait)
    }

    /** Called after an HTTP 429: no lane may send anything until [duration] has passed. */
    suspend fun pauseAll(duration: Duration) {
        mutex.withLock {
            val until = timeSource.markNow() + duration
            pausedUntil = listOfNotNull(pausedUntil, until).max()
        }
    }
}
```

- [ ] **Step 5: Implement the client**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt`:
```kotlin
package dev.edulpn.cardscanner.data.scryfall

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import okio.FileSystem
import okio.Path
import okio.buffer
import kotlin.time.Duration.Companion.seconds

class ScryfallClient(
    private val http: HttpClient,
    private val limiter: RateLimiter,
) {
    suspend fun bulkData(type: String): BulkDataDto = getJson("/bulk-data/$type", ScryfallLane.GENERAL)

    suspend fun sets(): List<SetDto> = getJson<ListDto<SetDto>>("/sets", ScryfallLane.GENERAL).data

    /** Streams a `*.scryfall.io` file to [destination]. File hosts have no rate limit, so this skips the limiter. */
    suspend fun download(
        url: String,
        fileSystem: FileSystem,
        destination: Path,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ) {
        http.prepareGet(url).execute { response ->
            if (!response.status.isSuccess()) throw ScryfallException.Http(response.status.value, url)
            val total = response.contentLength()
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
            var read = 0L
            val sink = fileSystem.sink(destination).buffer()
            try {
                while (true) {
                    val count = channel.readAvailable(buffer, 0, buffer.size)
                    if (count == -1) break
                    sink.write(buffer, 0, count)
                    read += count
                    onProgress(read, total)
                }
            } finally {
                sink.close()
            }
        }
    }

    private suspend inline fun <reified T> getJson(path: String, lane: ScryfallLane): T {
        repeat(MAX_RATE_LIMIT_RETRIES + 1) { attempt ->
            limiter.acquire(lane)
            val response = http.get(API_BASE + path)
            when {
                response.status == HttpStatusCode.TooManyRequests -> limiter.pauseAll(RATE_LIMIT_PAUSE * (1 shl attempt))
                response.status.isSuccess() -> return response.body()
                else -> throw ScryfallException.Http(response.status.value, path)
            }
        }
        throw ScryfallException.RateLimited(path)
    }

    companion object {
        const val API_BASE = "https://api.scryfall.com"
        private const val MAX_RATE_LIMIT_RETRIES = 3
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        private val RATE_LIMIT_PAUSE = 30.seconds
    }
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :shared:data:jvmTest`
Expected: PASS, 9 tests.

- [ ] **Step 7: Commit**

```bash
git add shared/data
git commit -m "Add Scryfall client with rate limiting and 429 backoff"
```

---

### Task 6: Scryfall card DTO and catalog mapper

**Files:**
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallCardDto.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/{CatalogRow,ScryfallCardMapper}.kt`
- Create: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/ScryfallFixtures.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCardMapperTest.kt`

**Interfaces:**
- Produces:
  - `ScryfallCardDto`, `CardFaceDto`, `ImageUrisDto`, `PricesDto` (serializable)
  - `data class CatalogRow(printing: Printing, layout: String, frame: String?, manaCost: String?, manaValue: Double?, colorIdentity: String, legalitiesJson: String, imageLarge: String?, imageArtCrop: String?, faces: List<FaceRow>, names: Set<String>)`, `data class FaceRow(index: Int, name: String, manaCost: String?, typeLine: String?)`
  - `class ScryfallCardMapper(json: Json)` with `fun map(card: ScryfallCardDto): ScryfallCardMapper.Result`, where `Result` is `Mapped(row)` or `Skipped(reason: SkipReason)` and `SkipReason` is `DIGITAL`, `NO_ORACLE_ID`, `NO_FINISHES` or `INVALID`
  - Test fixtures `ScryfallFixtures.SOL_RING`, `DELVER`, `DIGITAL_ONLY`, `REVERSIBLE`, `ALL_LINES`, plus their ids

- [ ] **Step 1: Write the fixtures and the failing test**

The fixture ids are made up but in Scryfall's format. The field shapes follow Scryfall's card objects.

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/ScryfallFixtures.kt`:
```kotlin
package dev.edulpn.cardscanner.data

/** One Scryfall card object per line, shaped like default_cards. Ids are invented. */
object ScryfallFixtures {
    const val SOL_RING_ID = "0afa0e33-4804-4b00-b625-c2d6b61090fc"
    const val SOL_RING_ORACLE = "6ad8011d-3471-4369-9d68-b264cc027487"
    const val DELVER_ID = "11bf83bb-c95b-4b4f-9a56-ce7a1816307a"
    const val DELVER_ORACLE = "53f6d1c5-1f6b-4f3d-9d7c-5d4b6d0f8a11"
    const val REVERSIBLE_ORACLE = "7a1c2b3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"

    val SOL_RING = """{"object":"card","id":"$SOL_RING_ID","oracle_id":"$SOL_RING_ORACLE","name":"Sol Ring","lang":"en","released_at":"2021-04-23","layout":"normal","image_uris":{"small":"https://cards.scryfall.io/small/front/0/a/sol.jpg","normal":"https://cards.scryfall.io/normal/front/0/a/sol.jpg","large":"https://cards.scryfall.io/large/front/0/a/sol.jpg","art_crop":"https://cards.scryfall.io/art_crop/front/0/a/sol.jpg"},"mana_cost":"{1}","cmc":1.0,"type_line":"Artifact","color_identity":[],"legalities":{"commander":"legal","vintage":"restricted","pauper":"not_legal"},"games":["paper"],"finishes":["nonfoil"],"digital":false,"rarity":"uncommon","artist":"Mike Bierek","illustration_id":"9cfd2ff0-b90e-4f7e-8d71-d9a7a3a6a6b1","set":"c21","set_name":"Commander 2021","collector_number":"263","frame":"2015","promo":false,"prices":{"usd":"1.49","usd_foil":null,"eur":"1.20","tix":"0.03"}}"""

    val DELVER = """{"object":"card","id":"$DELVER_ID","oracle_id":"$DELVER_ORACLE","name":"Delver of Secrets // Insectile Aberration","lang":"en","released_at":"2011-09-30","layout":"transform","cmc":1.0,"type_line":"Creature — Human Wizard // Creature — Human Insect","color_identity":["U"],"legalities":{"pauper":"legal"},"finishes":["nonfoil","foil"],"digital":false,"rarity":"common","set":"isd","set_name":"Innistrad","collector_number":"51","frame":"2003","promo":false,"card_faces":[{"object":"card_face","name":"Delver of Secrets","mana_cost":"{U}","type_line":"Creature — Human Wizard","artist":"Matt Stewart","illustration_id":"2c4c2d1b-4c53-4f0c-8f1e-1d3a5b6c7d8e","image_uris":{"small":"https://cards.scryfall.io/small/front/1/1/delver.jpg","normal":"https://cards.scryfall.io/normal/front/1/1/delver.jpg"}},{"object":"card_face","name":"Insectile Aberration","mana_cost":"","type_line":"Creature — Human Insect","artist":"Matt Stewart","illustration_id":"3d5d3e2c-5d64-4a1d-9a2f-2e4b6c7d8e9f","image_uris":{"small":"https://cards.scryfall.io/small/back/1/1/delver.jpg"}}],"prices":{"usd":"0.25","usd_foil":"2.00"}}"""

    val DIGITAL_ONLY = """{"object":"card","id":"4b2c3d4e-5f60-4a71-8b82-9c93a4b5c6d7","oracle_id":"5c3d4e5f-6071-4b82-8c93-a4b5c6d7e8f9","name":"Arena Only Card","lang":"en","released_at":"2022-01-01","layout":"normal","type_line":"Instant","color_identity":["R"],"legalities":{},"finishes":["nonfoil"],"digital":true,"rarity":"rare","set":"ymid","set_name":"Alchemy: Innistrad","collector_number":"1","promo":false,"prices":{}}"""

    val REVERSIBLE = """{"object":"card","id":"6d4e5f60-7182-4c93-8da4-b5c6d7e8f9a0","name":"Island // Island","lang":"en","released_at":"2023-06-01","layout":"reversible_card","color_identity":[],"legalities":{"commander":"legal"},"finishes":["foil"],"digital":false,"rarity":"common","set":"sld","set_name":"Secret Lair Drop","collector_number":"1501","promo":false,"card_faces":[{"object":"card_face","name":"Island","type_line":"Basic Land — Island","oracle_id":"$REVERSIBLE_ORACLE","artist":"Test Artist","illustration_id":"7e5f6071-8293-4da4-9eb5-c6d7e8f9a0b1","image_uris":{"small":"https://cards.scryfall.io/small/front/6/d/island.jpg"}},{"object":"card_face","name":"Island","type_line":"Basic Land — Island","oracle_id":"$REVERSIBLE_ORACLE","artist":"Test Artist","illustration_id":"8f607182-93a4-4eb5-8fc6-d7e8f9a0b1c2"}],"prices":{"usd_foil":"3.10"}}"""

    val ALL_LINES = listOf(SOL_RING, DELVER, DIGITAL_ONLY, REVERSIBLE)
}
```

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCardMapperTest.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.ScryfallFixtures
import dev.edulpn.cardscanner.data.scryfall.ScryfallCardDto
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Rarity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScryfallCardMapperTest {
    private val json = scryfallJson()
    private val mapper = ScryfallCardMapper(json)

    private fun map(line: String) = mapper.map(json.decodeFromString(ScryfallCardDto.serializer(), line))
    private fun row(line: String) = assertIs<ScryfallCardMapper.Result.Mapped>(map(line)).row

    @Test
    fun mapsANormalCard() {
        val row = row(ScryfallFixtures.SOL_RING)
        val printing = row.printing
        assertEquals(ScryfallFixtures.SOL_RING_ID, printing.id.value)
        assertEquals(ScryfallFixtures.SOL_RING_ORACLE, printing.oracleId.value)
        assertEquals("c21", printing.setCode.value)
        assertEquals("263", printing.collectorNumber.value)
        assertEquals(Rarity.UNCOMMON, printing.rarity)
        assertEquals(setOf(Finish.NONFOIL), printing.finishes)
        assertEquals(Money(149, Currency.USD), printing.prices.usd)
        assertEquals(Money(120, Currency.EUR), printing.prices.eur)
        assertNull(printing.prices.usdFoil)
        assertEquals("https://cards.scryfall.io/small/front/0/a/sol.jpg", printing.thumbnailUrl)
        assertEquals("https://cards.scryfall.io/art_crop/front/0/a/sol.jpg", row.imageArtCrop)
        assertEquals(setOf("Sol Ring"), row.names)
        assertTrue(row.legalitiesJson.contains("\"commander\":\"legal\""))
        assertEquals("", row.colorIdentity)
    }

    @Test
    fun doubleFacedCardsTakeImagesAndArtFromTheFrontFace() {
        val row = row(ScryfallFixtures.DELVER)
        assertEquals("https://cards.scryfall.io/small/front/1/1/delver.jpg", row.printing.thumbnailUrl)
        assertEquals("2c4c2d1b-4c53-4f0c-8f1e-1d3a5b6c7d8e", row.printing.illustrationId?.value)
        assertEquals("Matt Stewart", row.printing.artist)
        assertEquals(listOf("Delver of Secrets", "Insectile Aberration"), row.faces.map { it.name })
        assertEquals(setOf("Delver of Secrets // Insectile Aberration", "Delver of Secrets", "Insectile Aberration"), row.names)
        assertEquals(setOf(Finish.NONFOIL, Finish.FOIL), row.printing.finishes)
        assertEquals("U", row.colorIdentity)
    }

    @Test
    fun reversibleCardsTakeTheOracleIdFromTheirFaces() {
        val row = row(ScryfallFixtures.REVERSIBLE)
        assertEquals(ScryfallFixtures.REVERSIBLE_ORACLE, row.printing.oracleId.value)
        assertEquals("Basic Land — Island // Basic Land — Island", row.printing.typeLine)
    }

    @Test
    fun digitalCardsAreSkipped() {
        assertEquals(ScryfallCardMapper.Result.Skipped(ScryfallCardMapper.SkipReason.DIGITAL), map(ScryfallFixtures.DIGITAL_ONLY))
    }

    @Test
    fun cardsWithoutKnownFinishesAreSkipped() {
        val line = ScryfallFixtures.SOL_RING.replace("\"finishes\":[\"nonfoil\"]", "\"finishes\":[\"glossy\"]")
        assertEquals(ScryfallCardMapper.Result.Skipped(ScryfallCardMapper.SkipReason.NO_FINISHES), map(line))
    }

    @Test
    fun malformedValuesAreSkippedNotThrown() {
        val line = ScryfallFixtures.SOL_RING.replace("\"released_at\":\"2021-04-23\"", "\"released_at\":\"soon\"")
        assertEquals(ScryfallCardMapper.Result.Skipped(ScryfallCardMapper.SkipReason.INVALID), map(line))
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :shared:data:jvmTest`
Expected: compilation FAILS (`ScryfallCardMapper`, `ScryfallCardDto` unresolved).

- [ ] **Step 3: Implement the DTOs**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallCardDto.kt`:
```kotlin
package dev.edulpn.cardscanner.data.scryfall

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The fields of a Scryfall card object that the catalog keeps (spec §7.2). The freshness job's
 * `CARD_FIELDS` / `FACE_FIELDS` in `pipeline/freshness/freshness.py` must list these same fields, minus prices.
 */
@Serializable
data class ScryfallCardDto(
    val id: String,
    @SerialName("oracle_id") val oracleId: String? = null,
    @SerialName("illustration_id") val illustrationId: String? = null,
    val name: String,
    val lang: String,
    val set: String,
    @SerialName("set_name") val setName: String,
    @SerialName("collector_number") val collectorNumber: String,
    val rarity: String,
    val finishes: List<String> = emptyList(),
    val layout: String,
    val frame: String? = null,
    val promo: Boolean = false,
    @SerialName("released_at") val releasedAt: String,
    val artist: String? = null,
    @SerialName("type_line") val typeLine: String? = null,
    @SerialName("mana_cost") val manaCost: String? = null,
    val cmc: Double? = null,
    @SerialName("color_identity") val colorIdentity: List<String> = emptyList(),
    val legalities: Map<String, String> = emptyMap(),
    @SerialName("image_uris") val imageUris: ImageUrisDto? = null,
    @SerialName("card_faces") val cardFaces: List<CardFaceDto>? = null,
    val prices: PricesDto = PricesDto(),
    val digital: Boolean = false,
)

@Serializable
data class CardFaceDto(
    val name: String,
    @SerialName("mana_cost") val manaCost: String? = null,
    @SerialName("type_line") val typeLine: String? = null,
    @SerialName("oracle_id") val oracleId: String? = null,
    @SerialName("illustration_id") val illustrationId: String? = null,
    val artist: String? = null,
    @SerialName("image_uris") val imageUris: ImageUrisDto? = null,
)

@Serializable
data class ImageUrisDto(
    val small: String? = null,
    val normal: String? = null,
    val large: String? = null,
    @SerialName("art_crop") val artCrop: String? = null,
)

@Serializable
data class PricesDto(
    val usd: String? = null,
    @SerialName("usd_foil") val usdFoil: String? = null,
    @SerialName("usd_etched") val usdEtched: String? = null,
    val eur: String? = null,
    @SerialName("eur_foil") val eurFoil: String? = null,
)
```

- [ ] **Step 4: Implement the row and the mapper**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogRow.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.domain.catalog.Printing

/** Everything `catalog.db` stores for one printing: the domain [Printing] plus columns only later milestones read. */
data class CatalogRow(
    val printing: Printing,
    val layout: String,
    val frame: String?,
    val manaCost: String?,
    val manaValue: Double?,
    /** Color identity letters concatenated, e.g. `"WU"`; empty for colorless. */
    val colorIdentity: String,
    /** Scryfall `legalities` as a JSON object. */
    val legalitiesJson: String,
    val imageLarge: String?,
    val imageArtCrop: String?,
    val faces: List<FaceRow>,
    /** Names the matcher indexes: the full name and every face name. */
    val names: Set<String>,
)

data class FaceRow(val index: Int, val name: String, val manaCost: String?, val typeLine: String?)
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCardMapper.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.scryfall.ScryfallCardDto
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Prices
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Maps one Scryfall card object to a catalog row, or says why it was left out. Never throws on bad data. */
class ScryfallCardMapper(private val json: Json) {

    sealed interface Result {
        data class Mapped(val row: CatalogRow) : Result
        data class Skipped(val reason: SkipReason) : Result
    }

    enum class SkipReason { DIGITAL, NO_ORACLE_ID, NO_FINISHES, INVALID }

    fun map(card: ScryfallCardDto): Result {
        if (card.digital) return Result.Skipped(SkipReason.DIGITAL)
        val front = card.cardFaces?.firstOrNull()
        val oracleId = card.oracleId ?: front?.oracleId ?: return Result.Skipped(SkipReason.NO_ORACLE_ID)
        val finishes = card.finishes.mapNotNull(Finish::fromScryfall).toSet()
        if (finishes.isEmpty()) return Result.Skipped(SkipReason.NO_FINISHES)
        val images = card.imageUris ?: front?.imageUris
        val faces = card.cardFaces.orEmpty()

        val printing = try {
            Printing(
                id = PrintingId(card.id),
                oracleId = OracleId(oracleId),
                illustrationId = (card.illustrationId ?: front?.illustrationId)?.let(::IllustrationId),
                name = card.name,
                setCode = SetCode.of(card.set),
                setName = card.setName,
                collectorNumber = CollectorNumber(card.collectorNumber),
                language = Language(card.lang),
                rarity = Rarity.fromScryfall(card.rarity),
                finishes = finishes,
                releasedAt = card.releasedAt,
                isPromo = card.promo,
                artist = card.artist ?: front?.artist,
                typeLine = card.typeLine ?: faces.mapNotNull { it.typeLine }.joinToString(" // "),
                thumbnailUrl = images?.small,
                imageUrl = images?.normal,
                prices = Prices(
                    usd = Money.parseOrNull(card.prices.usd, Currency.USD),
                    usdFoil = Money.parseOrNull(card.prices.usdFoil, Currency.USD),
                    usdEtched = Money.parseOrNull(card.prices.usdEtched, Currency.USD),
                    eur = Money.parseOrNull(card.prices.eur, Currency.EUR),
                    eurFoil = Money.parseOrNull(card.prices.eurFoil, Currency.EUR),
                ),
            )
        } catch (_: IllegalArgumentException) {
            return Result.Skipped(SkipReason.INVALID)
        }

        return Result.Mapped(
            CatalogRow(
                printing = printing,
                layout = card.layout,
                frame = card.frame,
                manaCost = card.manaCost,
                manaValue = card.cmc,
                colorIdentity = card.colorIdentity.joinToString(""),
                legalitiesJson = json.encodeToString(LEGALITIES_SERIALIZER, card.legalities),
                imageLarge = images?.large,
                imageArtCrop = images?.artCrop,
                faces = faces.mapIndexed { index, face -> FaceRow(index, face.name, face.manaCost, face.typeLine) },
                names = buildSet {
                    add(card.name)
                    faces.forEach { add(it.name) }
                },
            ),
        )
    }

    private companion object {
        val LEGALITIES_SERIALIZER = MapSerializer(String.serializer(), String.serializer())
    }
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :shared:data:jvmTest`
Expected: PASS (9 earlier + 6 new).

- [ ] **Step 6: Commit**

```bash
git add shared/data
git commit -m "Map Scryfall card objects to catalog rows"
```

---

### Task 7: `catalog.db` schema, holder, writer and store

**Files:**
- Create: `shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/{CatalogFiles,CatalogDatabaseHolder,CatalogRowMapping,CatalogWriter,SqlCatalogStore}.kt`
- Create: `shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/catalog/AndroidCatalogDriverFactory.kt`
- Create: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/{JdbcCatalogDriverFactory,TempDirectory}.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt`

**Interfaces:**
- Consumes: `CatalogRow`, `FaceRow` (Task 6); `SetDto` (Task 5); the `CatalogStore` port (Task 2).
- Produces:
  - `const val CATALOG_SCHEMA_VERSION = 1`
  - `class CatalogFiles(fileSystem: FileSystem, directory: Path)` with `current`, `next`, `download`, `prepare()`, `deleteTemporaries()`, `deleteWithSidecars(path)`
  - `fun interface CatalogDriverFactory { fun open(path: Path): SqlDriver }`
  - `class CatalogDatabaseHolder(files: CatalogFiles, driverFactory: CatalogDriverFactory)` with `val version: StateFlow<Long>`, `suspend fun <T> read(block: (CatalogDatabase) -> T): T?`, `suspend fun swapIn(candidate: Path)`
  - `class CatalogWriter(database: CatalogDatabase)` with `insert(rows)`, `insertSets(sets)`, `writeMeta(meta)`
  - `class SqlCatalogStore(holder, io: CoroutineDispatcher) : CatalogStore`
  - `class AndroidCatalogDriverFactory(context: Context) : CatalogDriverFactory` (androidMain)

- [ ] **Step 1: Write the schema**

`shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq`:
```sql
-- catalog.db is derived from Scryfall and disposable: rebuilt, validated, then swapped in (spec §7.1–7.3).

CREATE TABLE printing (
  id TEXT NOT NULL PRIMARY KEY,
  oracle_id TEXT NOT NULL,
  illustration_id TEXT,
  name TEXT NOT NULL,
  lang TEXT NOT NULL,
  set_code TEXT NOT NULL,
  set_name TEXT NOT NULL,
  collector_number TEXT NOT NULL,
  rarity TEXT NOT NULL,
  finishes TEXT NOT NULL,
  layout TEXT NOT NULL,
  frame TEXT,
  promo INTEGER NOT NULL,
  released_at TEXT NOT NULL,
  artist TEXT,
  type_line TEXT NOT NULL,
  mana_cost TEXT,
  mana_value REAL,
  color_identity TEXT NOT NULL,
  legalities TEXT NOT NULL,
  image_small TEXT,
  image_normal TEXT,
  image_large TEXT,
  image_art_crop TEXT,
  usd_cents INTEGER,
  usd_foil_cents INTEGER,
  usd_etched_cents INTEGER,
  eur_cents INTEGER,
  eur_foil_cents INTEGER
);

CREATE INDEX printing_oracle ON printing(oracle_id);
CREATE INDEX printing_illustration ON printing(illustration_id);
CREATE INDEX printing_set_number ON printing(set_code, collector_number);

CREATE TABLE face (
  printing_id TEXT NOT NULL,
  face_index INTEGER NOT NULL,
  name TEXT NOT NULL,
  mana_cost TEXT,
  type_line TEXT,
  PRIMARY KEY (printing_id, face_index)
);

CREATE TABLE card_set (
  code TEXT NOT NULL PRIMARY KEY,
  name TEXT NOT NULL,
  set_type TEXT NOT NULL,
  released_at TEXT,
  parent_code TEXT,
  icon_svg_uri TEXT
);

CREATE TABLE card_name (
  oracle_id TEXT NOT NULL,
  name TEXT NOT NULL,
  PRIMARY KEY (oracle_id, name)
);

CREATE TABLE meta (
  meta_key TEXT NOT NULL PRIMARY KEY,
  meta_value TEXT NOT NULL
);

insertPrinting:
INSERT OR REPLACE INTO printing VALUES ?;

insertFace:
INSERT OR REPLACE INTO face VALUES ?;

insertSet:
INSERT OR REPLACE INTO card_set(code, name, set_type, released_at, parent_code, icon_svg_uri) VALUES (?, ?, ?, ?, ?, ?);

insertName:
INSERT OR IGNORE INTO card_name(oracle_id, name) VALUES (?, ?);

putMeta:
INSERT OR REPLACE INTO meta(meta_key, meta_value) VALUES (?, ?);

metaValue:
SELECT meta_value FROM meta WHERE meta_key = ?;

printingById:
SELECT * FROM printing WHERE id = ?;

printingsByOracle:
SELECT * FROM printing WHERE oracle_id = ? ORDER BY released_at DESC, set_code, collector_number;

allNames:
SELECT oracle_id, name FROM card_name;

printingCount:
SELECT count(*) FROM printing;

nameCount:
SELECT count(*) FROM card_name WHERE name = ?;
```

- [ ] **Step 2: Write the JVM test helpers and the failing test**

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/JdbcCatalogDriverFactory.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import okio.Path
import java.util.Properties

class JdbcCatalogDriverFactory : CatalogDriverFactory {
    override fun open(path: Path): SqlDriver = JdbcSqliteDriver("jdbc:sqlite:$path", Properties(), CatalogDatabase.Schema)
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/TempDirectory.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import okio.FileSystem
import okio.Path
import kotlin.random.Random

/** A fresh directory under the system temp dir; SQLite needs real files. */
fun newTempDirectory(): Path {
    val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "cardscanner-test-${Random.nextLong().toULong()}"
    FileSystem.SYSTEM.createDirectories(dir)
    return dir
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SqlCatalogStoreTest {
    private val files = CatalogFiles(FileSystem.SYSTEM, newTempDirectory())
    private val factory = JdbcCatalogDriverFactory()
    private val holder = CatalogDatabaseHolder(files, factory)
    private val store = SqlCatalogStore(holder, Dispatchers.Unconfined)
    private val meta = CatalogMeta(Instant.parse("2026-11-29T10:06:25.324Z"), "sha256:abc", printingCount = 3)

    private fun row(n: Int, oracle: Int = n, releasedAt: String = "2024-01-01", names: Set<String>? = null) = aPrinting(n = n, oracle = oracle, releasedAt = releasedAt).let { printing ->
        CatalogRow(
            printing = printing, layout = "normal", frame = "2015", manaCost = "{1}", manaValue = 1.0, colorIdentity = "",
            legalitiesJson = "{}", imageLarge = null, imageArtCrop = null,
            faces = emptyList(), names = names ?: setOf(printing.name),
        )
    }

    private fun buildCandidate(rows: List<CatalogRow>, meta: CatalogMeta?) {
        files.prepare()
        val driver = factory.open(files.next)
        val writer = CatalogWriter(CatalogDatabase(driver))
        writer.insertSets(listOf(SetDto(code = "tst", name = "Test Set", setType = "expansion")))
        writer.insert(rows)
        meta?.let(writer::writeMeta)
        driver.close()
    }

    @Test
    fun emptyWithoutACatalog() = runTest {
        assertNull(store.meta())
        assertEquals(emptyList(), store.allNames())
    }

    @Test
    fun readsBackWhatWasWritten() = runTest {
        val rows = listOf(row(1), row(2, oracle = 1, releasedAt = "2025-06-01"), row(3, names = setOf("Delver of Secrets // Insectile Aberration", "Delver of Secrets")))
        buildCandidate(rows, meta)
        holder.swapIn(files.next)

        assertEquals(meta, store.meta())
        assertEquals(rows[0].printing, store.printing(rows[0].printing.id))
        assertEquals(listOf(rows[1].printing, rows[0].printing), store.printingsOf(oracleIdOf(1)))
        assertEquals(
            setOf(CardName(oracleIdOf(1), "Test Card 1"), CardName(oracleIdOf(1), "Test Card 2"), CardName(oracleIdOf(3), "Delver of Secrets // Insectile Aberration"), CardName(oracleIdOf(3), "Delver of Secrets")),
            store.allNames().toSet(),
        )
        assertEquals(1L, holder.version.value)
        assertFalse(FileSystem.SYSTEM.exists(files.next))
    }

    @Test
    fun aCatalogWithoutSchemaVersionIsDiscarded() = runTest {
        buildCandidate(listOf(row(1)), meta = null)
        holder.swapIn(files.next)

        assertNull(store.meta())
        assertFalse(FileSystem.SYSTEM.exists(files.current))
    }

    @Test
    fun swappingReplacesTheInstalledCatalog() = runTest {
        buildCandidate(listOf(row(1)), meta)
        holder.swapIn(files.next)
        assertEquals("Test Card 1", store.printing(row(1).printing.id)?.name)

        val newer = meta.copy(gameplayHash = "sha256:def")
        buildCandidate(listOf(row(5)), newer)
        holder.swapIn(files.next)

        assertEquals(newer, store.meta())
        assertNull(store.printing(row(1).printing.id))
        assertEquals(2L, holder.version.value)
    }
}
```

- [ ] **Step 3: Run the test to verify it fails**

Run: `./gradlew :shared:data:jvmTest`
Expected: compilation FAILS (`CatalogFiles`, `CatalogDatabaseHolder`, `SqlCatalogStore`, `CatalogWriter` unresolved). `CatalogDatabase` is already generated from the `.sq` file.

- [ ] **Step 4: Implement files and the holder**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogFiles.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import okio.FileSystem
import okio.Path

/** Bump when Catalog.sq changes: an installed catalog with another version is discarded and re-downloaded. */
const val CATALOG_SCHEMA_VERSION = 1

class CatalogFiles(val fileSystem: FileSystem, val directory: Path) {
    val current: Path get() = directory / "catalog.db"
    val next: Path get() = directory / "catalog_next.db"
    val download: Path get() = directory / "default_cards.jsonl.gz"

    fun prepare() {
        fileSystem.createDirectories(directory)
        deleteTemporaries()
    }

    fun deleteTemporaries() {
        deleteWithSidecars(next)
        fileSystem.delete(download, mustExist = false)
    }

    /** Deletes a database file and its `-wal`, `-shm` and `-journal` companions. */
    fun deleteWithSidecars(database: Path) {
        fileSystem.delete(database, mustExist = false)
        deleteSidecars(database)
    }

    fun deleteSidecars(database: Path) {
        val parent = database.parent ?: return
        SIDECAR_SUFFIXES.forEach { fileSystem.delete(parent / (database.name + it), mustExist = false) }
    }

    private companion object {
        val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
    }
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogDatabaseHolder.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import app.cash.sqldelight.db.SqlDriver
import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path

fun interface CatalogDriverFactory {
    /** Opens (creating if needed) the catalog database at [path]. */
    fun open(path: Path): SqlDriver
}

/**
 * Owns the connection to the installed catalog. Reads and swaps are serialised, so a swap never
 * closes a connection mid-query. [version] increases on every swap, which tells caches to rebuild.
 */
class CatalogDatabaseHolder(
    private val files: CatalogFiles,
    private val driverFactory: CatalogDriverFactory,
) {
    private val mutex = Mutex()
    private var driver: SqlDriver? = null
    private var database: CatalogDatabase? = null
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    /** Runs [block] against the installed catalog, or returns null when none is installed. */
    suspend fun <T> read(block: (CatalogDatabase) -> T): T? = mutex.withLock { openIfPresent()?.let(block) }

    /** Replaces the installed catalog with [candidate], a closed and validated database file. */
    suspend fun swapIn(candidate: Path) {
        mutex.withLock {
            closeCurrent()
            files.deleteSidecars(files.current)
            files.deleteSidecars(candidate)
            files.fileSystem.atomicMove(candidate, files.current)
            _version.value += 1
        }
    }

    private fun openIfPresent(): CatalogDatabase? {
        database?.let { return it }
        if (!files.fileSystem.exists(files.current)) return null

        val opened = driverFactory.open(files.current)
        val candidate = CatalogDatabase(opened)
        val schema = candidate.catalogQueries.metaValue(MetaKeys.SCHEMA_VERSION).executeAsOneOrNull()?.toIntOrNull()
        if (schema != CATALOG_SCHEMA_VERSION) {
            opened.close()
            files.deleteWithSidecars(files.current)
            return null
        }
        driver = opened
        database = candidate
        return candidate
    }

    private fun closeCurrent() {
        driver?.close()
        driver = null
        database = null
    }
}

internal object MetaKeys {
    const val BULK_UPDATED_AT = "bulk_updated_at"
    const val GAMEPLAY_HASH = "gameplay_hash"
    const val SCHEMA_VERSION = "schema_version"
    const val PRINTING_COUNT = "printing_count"
}
```

- [ ] **Step 5: Implement the row mapping, writer and store**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogRowMapping.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.Face
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Prices
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.data.catalog.db.Printing as PrintingRow

internal fun CatalogRow.toPrintingRow(): PrintingRow = PrintingRow(
    id = printing.id.value,
    oracle_id = printing.oracleId.value,
    illustration_id = printing.illustrationId?.value,
    name = printing.name,
    lang = printing.language.code,
    set_code = printing.setCode.value,
    set_name = printing.setName,
    collector_number = printing.collectorNumber.value,
    rarity = printing.rarity.name,
    finishes = printing.finishes.sortedBy { it.ordinal }.joinToString(",") { it.name },
    layout = layout,
    frame = frame,
    promo = if (printing.isPromo) 1L else 0L,
    released_at = printing.releasedAt,
    artist = printing.artist,
    type_line = printing.typeLine,
    mana_cost = manaCost,
    mana_value = manaValue,
    color_identity = colorIdentity,
    legalities = legalitiesJson,
    image_small = printing.thumbnailUrl,
    image_normal = printing.imageUrl,
    image_large = imageLarge,
    image_art_crop = imageArtCrop,
    usd_cents = printing.prices.usd?.minorUnits,
    usd_foil_cents = printing.prices.usdFoil?.minorUnits,
    usd_etched_cents = printing.prices.usdEtched?.minorUnits,
    eur_cents = printing.prices.eur?.minorUnits,
    eur_foil_cents = printing.prices.eurFoil?.minorUnits,
)

internal fun CatalogRow.toFaceRows(): List<Face> =
    faces.map { Face(printing.id.value, it.index.toLong(), it.name, it.manaCost, it.typeLine) }

internal fun PrintingRow.toDomain(): Printing = Printing(
    id = PrintingId(id),
    oracleId = OracleId(oracle_id),
    illustrationId = illustration_id?.let(::IllustrationId),
    name = name,
    setCode = SetCode.of(set_code),
    setName = set_name,
    collectorNumber = CollectorNumber(collector_number),
    language = Language(lang),
    rarity = Rarity.valueOf(rarity),
    finishes = finishes.split(',').map(Finish::valueOf).toSet(),
    releasedAt = released_at,
    isPromo = promo != 0L,
    artist = artist,
    typeLine = type_line,
    thumbnailUrl = image_small,
    imageUrl = image_normal,
    prices = Prices(
        usd = usd_cents?.let { Money(it, Currency.USD) },
        usdFoil = usd_foil_cents?.let { Money(it, Currency.USD) },
        usdEtched = usd_etched_cents?.let { Money(it, Currency.USD) },
        eur = eur_cents?.let { Money(it, Currency.EUR) },
        eurFoil = eur_foil_cents?.let { Money(it, Currency.EUR) },
    ),
)
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogWriter.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta

/** Writes into a candidate catalog. Never used on the installed catalog. */
class CatalogWriter(private val database: CatalogDatabase) {
    private val queries = database.catalogQueries

    fun insert(rows: List<CatalogRow>) = database.transaction {
        rows.forEach { row ->
            queries.insertPrinting(row.toPrintingRow())
            row.toFaceRows().forEach(queries::insertFace)
            row.names.forEach { queries.insertName(row.printing.oracleId.value, it) }
        }
    }

    fun insertSets(sets: List<SetDto>) = database.transaction {
        sets.filterNot { it.digital }.forEach {
            queries.insertSet(it.code.lowercase(), it.name, it.setType, it.releasedAt, it.parentSetCode?.lowercase(), it.iconSvgUri)
        }
    }

    /** Written last: a catalog without a schema version is treated as incomplete and discarded. */
    fun writeMeta(meta: CatalogMeta) = database.transaction {
        queries.putMeta(MetaKeys.BULK_UPDATED_AT, meta.bulkUpdatedAt.toString())
        meta.gameplayHash?.let { queries.putMeta(MetaKeys.GAMEPLAY_HASH, it) }
        queries.putMeta(MetaKeys.PRINTING_COUNT, meta.printingCount.toString())
        queries.putMeta(MetaKeys.SCHEMA_VERSION, CATALOG_SCHEMA_VERSION.toString())
    }
}
```
`meta.bulkUpdatedAt` is a `kotlin.time.Instant`. If the compiler reports an opt-in requirement here, add `@file:OptIn(kotlin.time.ExperimentalTime::class)` to the top of this file.

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogQueries
import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SqlCatalogStore(
    private val holder: CatalogDatabaseHolder,
    private val io: CoroutineDispatcher,
) : CatalogStore {

    override suspend fun meta(): CatalogMeta? = withContext(io) {
        holder.read { readMeta(it.catalogQueries) }
    }

    override suspend fun printing(id: PrintingId): Printing? = withContext(io) {
        holder.read { it.catalogQueries.printingById(id.value).executeAsOneOrNull()?.toDomain() }
    }

    override suspend fun printingsOf(oracleId: OracleId): List<Printing> = withContext(io) {
        holder.read { db -> db.catalogQueries.printingsByOracle(oracleId.value).executeAsList().map { it.toDomain() } }.orEmpty()
    }

    override suspend fun allNames(): List<CardName> = withContext(io) {
        holder.read { db ->
            db.catalogQueries.allNames { oracleId, name -> CardName(OracleId(oracleId), name) }.executeAsList()
        }.orEmpty()
    }

    private fun readMeta(queries: CatalogQueries): CatalogMeta? {
        val bulk = queries.metaValue(MetaKeys.BULK_UPDATED_AT).executeAsOneOrNull() ?: return null
        return CatalogMeta(
            bulkUpdatedAt = Instant.parse(bulk),
            gameplayHash = queries.metaValue(MetaKeys.GAMEPLAY_HASH).executeAsOneOrNull(),
            printingCount = queries.metaValue(MetaKeys.PRINTING_COUNT).executeAsOneOrNull()?.toLongOrNull() ?: 0,
        )
    }
}
```

`shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/catalog/AndroidCatalogDriverFactory.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import okio.Path

/** Opens catalog files by absolute path. Android accepts absolute paths as database names. */
class AndroidCatalogDriverFactory(private val context: Context) : CatalogDriverFactory {
    override fun open(path: Path): SqlDriver = AndroidSqliteDriver(CatalogDatabase.Schema, context, path.toString())
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :shared:data:jvmTest :shared:data:compileAndroidMain`
Expected: PASS (15 earlier + 4 new). The Android source set compiles. If the task name differs, `./gradlew :shared:data:tasks --all | grep -i compile` lists it.

- [ ] **Step 7: Commit**

```bash
git add shared/data
git commit -m "Add catalog database schema, swap-safe holder and SQL store"
```

---

### Task 8: Catalog builder, installer and freshness source

**Files:**
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/{CatalogValidation,CatalogBuilder,ScryfallCatalogInstaller}.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/freshness/{ManifestDto,HttpFreshnessSource}.kt`
- Create: `shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/AndroidNetworkStatus.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/{CatalogBuilderTest,ScryfallCatalogInstallerTest}.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/freshness/HttpFreshnessSourceTest.kt`

**Interfaces:**
- Consumes: Tasks 5–7.
- Produces:
  - `class CatalogValidation(minPrintings: Long, requiredNames: Set<String>)` with `fun check(db: CatalogDatabase)` (throws `CatalogError.ValidationFailed`) and `CatalogValidation.PRODUCTION`
  - `class CatalogBuilder(fileSystem, driverFactory, mapper, json, validation)` with `fun build(source: Path, target: Path, sets: List<SetDto>, bulkUpdatedAt: Instant, gameplayHash: String?, onProgress: (Long) -> Unit): CatalogMeta`
  - `class ScryfallCatalogInstaller(client, builder, files, holder, io) : CatalogInstaller`, which only accepts URLs under `https://data.scryfall.io/`
  - `class HttpFreshnessSource(http: HttpClient, scryfall: ScryfallClient, manifestUrl: String) : FreshnessSource`
  - `@Serializable ManifestDto` (schema 1), the JSON contract Task 9 publishes
  - `class AndroidNetworkStatus(context: Context) : NetworkStatus` (androidMain)

- [ ] **Step 1: Write the failing tests**

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogBuilderTest.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.ScryfallFixtures
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.GzipSink
import okio.Path
import okio.buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CatalogBuilderTest {
    private val fs = FileSystem.SYSTEM
    private val files = CatalogFiles(fs, newTempDirectory())
    private val json = scryfallJson()
    private val bulkUpdatedAt = Instant.parse("2026-11-29T10:06:25.324Z")
    private val sets = listOf(SetDto(code = "c21", name = "Commander 2021", setType = "commander"))

    private fun builder(validation: CatalogValidation = CatalogValidation(minPrintings = 2, requiredNames = setOf("Sol Ring"))) =
        CatalogBuilder(fs, JdbcCatalogDriverFactory(), ScryfallCardMapper(json), json, validation)

    private fun writeGzip(path: Path, lines: List<String>) {
        GzipSink(fs.sink(path)).buffer().use { it.writeUtf8(lines.joinToString("\n", postfix = "\n")) }
    }

    @Test
    fun buildsFromGzippedJsonLines() = runTest {
        files.prepare()
        writeGzip(files.download, ScryfallFixtures.ALL_LINES + "")
        val progress = mutableListOf<Long>()

        val meta = builder().build(files.download, files.next, sets, bulkUpdatedAt, "sha256:abc") { progress += it }

        assertEquals(3, meta.printingCount)
        assertEquals("sha256:abc", meta.gameplayHash)
        assertEquals(3L, progress.last())

        val holder = CatalogDatabaseHolder(files, JdbcCatalogDriverFactory())
        holder.swapIn(files.next)
        val store = SqlCatalogStore(holder, Dispatchers.Unconfined)
        assertEquals(meta, store.meta())
        assertEquals("Sol Ring", store.printing(PrintingId(ScryfallFixtures.SOL_RING_ID))?.name)
        assertTrue(store.allNames().any { it.name == "Insectile Aberration" })
    }

    @Test
    fun acceptsUncompressedFilesToo() {
        files.prepare()
        fs.write(files.download) { writeUtf8(ScryfallFixtures.ALL_LINES.joinToString("\n")) }
        assertEquals(3, builder().build(files.download, files.next, sets, bulkUpdatedAt, null) {}.printingCount)
    }

    @Test
    fun skipsLinesThatDoNotParse() {
        files.prepare()
        writeGzip(files.download, ScryfallFixtures.ALL_LINES + """{"object":"card","id":42}""")
        assertEquals(3, builder().build(files.download, files.next, sets, bulkUpdatedAt, null) {}.printingCount)
    }

    @Test
    fun failsValidationWhenRequiredCardsAreMissing() {
        files.prepare()
        writeGzip(files.download, ScryfallFixtures.ALL_LINES)
        val strict = builder(CatalogValidation(minPrintings = 2, requiredNames = setOf("Sol Ring", "Lightning Bolt")))
        val error = assertFailsWith<CatalogError.ValidationFailed> {
            strict.build(files.download, files.next, sets, bulkUpdatedAt, null) {}
        }
        assertTrue(error.message!!.contains("Lightning Bolt"))
    }

    @Test
    fun failsValidationWhenTooSmall() {
        files.prepare()
        writeGzip(files.download, listOf(ScryfallFixtures.SOL_RING))
        assertFailsWith<CatalogError.ValidationFailed> {
            builder().build(files.download, files.next, sets, bulkUpdatedAt, null) {}
        }
    }
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCatalogInstallerTest.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.ScryfallFixtures
import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.FileSystem
import okio.GzipSink
import okio.buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class ScryfallCatalogInstallerTest {
    private val fs = FileSystem.SYSTEM
    private val files = CatalogFiles(fs, newTempDirectory())
    private val json = scryfallJson()
    private val holder = CatalogDatabaseHolder(files, JdbcCatalogDriverFactory())
    private val store = SqlCatalogStore(holder, Dispatchers.Unconfined)
    private var bulkLines = ScryfallFixtures.ALL_LINES

    private fun gzip(lines: List<String>): ByteArray {
        val buffer = Buffer()
        GzipSink(buffer).buffer().use { it.writeUtf8(lines.joinToString("\n")) }
        return buffer.readByteArray()
    }

    private val engine = MockEngine { request ->
        when (request.url.host) {
            "data.scryfall.io" -> respond(gzip(bulkLines), HttpStatusCode.OK)
            else -> respond("""{"object":"list","has_more":false,"data":[]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
    }

    private fun installer() = ScryfallCatalogInstaller(
        client = ScryfallClient(scryfallHttpClient(engine, "test", json), RateLimiter()),
        builder = CatalogBuilder(fs, JdbcCatalogDriverFactory(), ScryfallCardMapper(json), json, CatalogValidation(2, setOf("Sol Ring"))),
        files = files,
        holder = holder,
        io = Dispatchers.Unconfined,
    )

    private fun download(uri: String = "https://data.scryfall.io/default-cards/x.jsonl.gz") = CatalogAction.Download(
        downloadUri = uri,
        bulkUpdatedAt = Instant.parse("2026-11-29T10:06:25.324Z"),
        gameplayHash = "sha256:abc",
        compressedSizeBytes = null,
        reason = CatalogAction.Download.Reason.MISSING,
    )

    @Test
    fun installsAndCleansUp() = runTest {
        val progress = mutableListOf<InstallProgress>()
        val meta = installer().install(download()) { progress += it }

        assertEquals(meta, store.meta())
        assertTrue(progress.any { it is InstallProgress.Downloading })
        assertTrue(progress.any { it is InstallProgress.Building })
        assertEquals(InstallProgress.Swapping, progress.last())
        assertFalse(fs.exists(files.download))
        assertFalse(fs.exists(files.next))
    }

    @Test
    fun aFailedInstallKeepsTheOldCatalog() = runTest {
        val first = installer().install(download()) {}
        bulkLines = listOf(ScryfallFixtures.DIGITAL_ONLY)

        assertFailsWith<CatalogError.ValidationFailed> { installer().install(download()) {} }

        assertEquals(first, store.meta())
        assertFalse(fs.exists(files.next))
    }

    @Test
    fun refusesDownloadsFromOtherHosts() = runTest {
        assertFailsWith<CatalogError.ValidationFailed> { installer().install(download("https://example.com/x.gz")) {} }
    }

    @Test
    fun networkErrorsBecomeDownloadFailed() = runTest {
        val failing = MockEngine { respond("", HttpStatusCode.InternalServerError) }
        val installer = ScryfallCatalogInstaller(
            client = ScryfallClient(scryfallHttpClient(failing, "test", json), RateLimiter()),
            builder = CatalogBuilder(fs, JdbcCatalogDriverFactory(), ScryfallCardMapper(json), json, CatalogValidation(2, setOf("Sol Ring"))),
            files = files,
            holder = holder,
            io = Dispatchers.Unconfined,
        )
        val error = assertFailsWith<CatalogError.DownloadFailed> { installer.install(download()) {} }
        assertIs<Exception>(error.cause)
    }
}
```

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/freshness/HttpFreshnessSourceTest.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.freshness

import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class HttpFreshnessSourceTest {
    private val manifestUrl = "https://edulpn.github.io/mtg-collection-scanner/manifest.json"
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private var manifestBody = """
        {"schema":1,"generatedAt":"2026-11-29T12:17:03+00:00",
         "scryfall":{"bulkUpdatedAt":"2026-11-29T10:06:25.324+00:00",
                     "downloadUri":"https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
                     "compressedSize":81334802,"gameplayHash":"sha256:abc"},
         "newestSet":{"code":"tst","releasedAt":"2026-11-14"},"recommendation":"prices","artIndex":null}
    """.trimIndent()
    private var manifestStatus = HttpStatusCode.OK

    private val engine = MockEngine { request ->
        if (request.url.toString() == manifestUrl) {
            respond(manifestBody, manifestStatus, jsonHeaders)
        } else {
            respond(
                """{"type":"default_cards","updated_at":"2026-11-28T10:00:00.000+00:00","jsonl_download_uri":"https://data.scryfall.io/default-cards/b.jsonl.gz","compressed_size":80000000}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        }
    }
    private val http = scryfallHttpClient(engine, "test", scryfallJson())
    private val source = HttpFreshnessSource(http, ScryfallClient(http, RateLimiter()), manifestUrl)

    @Test
    fun parsesTheManifest() = runTest {
        val manifest = source.manifest()!!
        assertEquals(Instant.parse("2026-11-29T10:06:25.324Z"), manifest.bulkUpdatedAt)
        assertEquals("sha256:abc", manifest.gameplayHash)
        assertEquals(81_334_802, manifest.compressedSizeBytes)
        assertEquals(Recommendation.PRICES, manifest.recommendation)
    }

    @Test
    fun unknownSchemaIsIgnored() = runTest {
        manifestBody = manifestBody.replace("\"schema\":1", "\"schema\":2")
        assertNull(source.manifest())
    }

    @Test
    fun missingManifestIsNull() = runTest {
        manifestStatus = HttpStatusCode.NotFound
        assertNull(source.manifest())
    }

    @Test
    fun bulkInfoComesFromScryfall() = runTest {
        val bulk = source.bulkInfo()!!
        assertEquals("https://data.scryfall.io/default-cards/b.jsonl.gz", bulk.downloadUri)
        assertEquals(Instant.parse("2026-11-28T10:00:00Z"), bulk.updatedAt)
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:data:jvmTest`
Expected: compilation FAILS (`CatalogBuilder`, `CatalogValidation`, `ScryfallCatalogInstaller`, `HttpFreshnessSource` unresolved).

- [ ] **Step 3: Implement validation and the builder**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogValidation.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.domain.catalog.CatalogError

/** Checks a candidate catalog before it may be swapped in (spec §7.3 step 3). */
class CatalogValidation(
    private val minPrintings: Long,
    private val requiredNames: Set<String>,
) {
    fun check(db: CatalogDatabase) {
        val queries = db.catalogQueries
        val count = queries.printingCount().executeAsOne()
        if (count < minPrintings) {
            throw CatalogError.ValidationFailed("only $count printings, expected at least $minPrintings")
        }
        val missing = requiredNames.filter { queries.nameCount(it).executeAsOne() == 0L }
        if (missing.isNotEmpty()) {
            throw CatalogError.ValidationFailed("missing ${missing.joinToString()}")
        }
    }

    companion object {
        /** default_cards has over 100k non-digital rows; a file far below that is truncated or wrong. */
        val PRODUCTION = CatalogValidation(
            minPrintings = 80_000,
            requiredNames = setOf("Island", "Sol Ring", "Lightning Bolt"),
        )
    }
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogBuilder.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.data.scryfall.ScryfallCardDto
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import okio.FileSystem
import okio.GzipSource
import okio.Path
import okio.buffer
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Streams a default_cards JSON Lines file (gzipped or plain) into a new catalog database at `target`. */
class CatalogBuilder(
    private val fileSystem: FileSystem,
    private val driverFactory: CatalogDriverFactory,
    private val mapper: ScryfallCardMapper,
    private val json: Json,
    private val validation: CatalogValidation,
) {
    fun build(
        source: Path,
        target: Path,
        sets: List<SetDto>,
        bulkUpdatedAt: Instant,
        gameplayHash: String?,
        onProgress: (printingsWritten: Long) -> Unit,
    ): CatalogMeta {
        fileSystem.delete(target, mustExist = false)
        val driver = driverFactory.open(target)
        try {
            val database = CatalogDatabase(driver)
            val writer = CatalogWriter(database)
            writer.insertSets(sets)

            var written = 0L
            val batch = ArrayList<CatalogRow>(BATCH_SIZE)
            fun flush() {
                if (batch.isEmpty()) return
                writer.insert(batch)
                written += batch.size
                batch.clear()
                onProgress(written)
            }

            openLines(source).use { lines ->
                while (true) {
                    val line = lines.readUtf8Line() ?: break
                    if (line.isBlank()) continue
                    val card = try {
                        json.decodeFromString(ScryfallCardDto.serializer(), line)
                    } catch (_: SerializationException) {
                        continue
                    } catch (_: IllegalArgumentException) {
                        continue
                    }
                    (mapper.map(card) as? ScryfallCardMapper.Result.Mapped)?.let { batch += it.row }
                    if (batch.size == BATCH_SIZE) flush()
                }
            }
            flush()

            validation.check(database)
            val meta = CatalogMeta(bulkUpdatedAt, gameplayHash, written)
            writer.writeMeta(meta)
            return meta
        } finally {
            driver.close()
        }
    }

    private fun openLines(path: Path): BufferedSource {
        val gzipped = fileSystem.read(path) { request(2) && rangeEquals(0, GZIP_MAGIC) }
        val raw = fileSystem.source(path)
        return (if (gzipped) GzipSource(raw) else raw).buffer()
    }

    private companion object {
        const val BATCH_SIZE = 1_000
        val GZIP_MAGIC = "1f8b".decodeHex()
    }
}
```
If `okio.GzipSource` doesn't resolve from `commonMain`, add `expect fun gunzip(source: okio.Source): okio.Source` to `commonMain`. Then add actuals `= GzipSource(source)` in `androidMain`, `jvmMain` and `iosMain`, and call it here instead.

- [ ] **Step 4: Implement the installer**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCatalogInstaller.kt`:
```kotlin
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
```

- [ ] **Step 5: Implement the manifest DTO and freshness source**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/freshness/ManifestDto.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.freshness

import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The JSON published by `pipeline/freshness/freshness.py` (spec §7.4). */
@Serializable
data class ManifestDto(
    val schema: Int,
    val scryfall: ScryfallSection,
    val recommendation: String,
) {
    @Serializable
    data class ScryfallSection(
        val bulkUpdatedAt: String,
        val downloadUri: String,
        val compressedSize: Long? = null,
        val gameplayHash: String,
    )

    fun toDomain(): FreshnessManifest? {
        if (schema != SUPPORTED_SCHEMA) return null
        return FreshnessManifest(
            bulkUpdatedAt = Instant.parse(scryfall.bulkUpdatedAt),
            downloadUri = scryfall.downloadUri,
            compressedSizeBytes = scryfall.compressedSize,
            gameplayHash = scryfall.gameplayHash,
            recommendation = Recommendation.entries.firstOrNull { it.name.equals(recommendation, ignoreCase = true) }
                ?: Recommendation.NONE,
        )
    }

    companion object {
        const val SUPPORTED_SCHEMA = 1
    }
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/freshness/HttpFreshnessSource.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.freshness

import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.domain.catalog.BulkFileInfo
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class HttpFreshnessSource(
    private val http: HttpClient,
    private val scryfall: ScryfallClient,
    private val manifestUrl: String,
) : FreshnessSource {

    override suspend fun manifest(): FreshnessManifest? = nullOnFailure {
        val response = http.get(manifestUrl)
        if (response.status.isSuccess()) response.body<ManifestDto>().toDomain() else null
    }

    override suspend fun bulkInfo(): BulkFileInfo? = nullOnFailure {
        val bulk = scryfall.bulkData(DEFAULT_CARDS)
        BulkFileInfo(Instant.parse(bulk.updatedAt), bulk.fileUri, bulk.compressedSize)
    }

    private inline fun <T> nullOnFailure(block: () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val DEFAULT_CARDS = "default_cards"
    }
}
```
`nullOnFailure` takes a non-suspending lambda type but is `inline`, so suspend calls inside it are allowed.

`shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/AndroidNetworkStatus.kt`:
```kotlin
package dev.edulpn.cardscanner.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.edulpn.cardscanner.domain.catalog.NetworkStatus

class AndroidNetworkStatus(context: Context) : NetworkStatus {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override fun isUnmetered(): Boolean {
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :shared:data:jvmTest`
Expected: PASS (19 earlier + 13 new).

- [ ] **Step 7: Commit**

```bash
git add shared/data
git commit -m "Build, validate and install the catalog; read the freshness manifest"
```

---

### Task 9: Freshness manifest pipeline (Python + GitHub Pages)

**Files:**
- Create: `pipeline/freshness/freshness.py`, `pipeline/freshness/test_freshness.py`, `pipeline/requirements-dev.txt`, `pipeline/README.md`
- Create: `.github/workflows/freshness.yml`
- Modify: `.github/workflows/ci.yml` (add the `pipeline` job)

**Interfaces:**
- Produces: `https://edulpn.github.io/mtg-collection-scanner/manifest.json` in the `ManifestDto` shape (Task 8): `schema`, `generatedAt`, `scryfall{bulkUpdatedAt, downloadUri, compressedSize, gameplayHash}`, `newestSet{code, releasedAt}`, `recommendation`, `artIndex`.

- [ ] **Step 1: Write the failing tests**

`pipeline/requirements-dev.txt`:
```
pytest==9.2.0
```

`pipeline/freshness/test_freshness.py`:
```python
import json
from datetime import datetime, timezone

from freshness import build_manifest, gameplay_hash, newest_set, recommend

SOL_RING = {
    "object": "card", "id": "0afa0e33-4804-4b00-b625-c2d6b61090fc", "oracle_id": "6ad8011d-3471-4369-9d68-b264cc027487",
    "name": "Sol Ring", "lang": "en", "set": "c21", "set_name": "Commander 2021", "collector_number": "263",
    "rarity": "uncommon", "finishes": ["nonfoil"], "layout": "normal", "released_at": "2021-04-23",
    "type_line": "Artifact", "digital": False, "edhrec_rank": 1, "prices": {"usd": "1.49"},
}
DELVER = {
    "object": "card", "id": "11bf83bb-c95b-4b4f-9a56-ce7a1816307a", "oracle_id": "53f6d1c5-1f6b-4f3d-9d7c-5d4b6d0f8a11",
    "name": "Delver of Secrets // Insectile Aberration", "lang": "en", "set": "isd", "set_name": "Innistrad",
    "collector_number": "51", "rarity": "common", "finishes": ["nonfoil", "foil"], "layout": "transform",
    "released_at": "2011-09-30", "digital": False, "prices": {"usd": "0.25"},
    "card_faces": [{"name": "Delver of Secrets"}, {"name": "Insectile Aberration"}],
}
ARENA_ONLY = {**SOL_RING, "id": "4b2c3d4e-5f60-4a71-8b82-9c93a4b5c6d7", "name": "Arena Only", "digital": True}


def lines(*cards):
    return [json.dumps(c) for c in cards]


def test_hash_ignores_line_order():
    assert gameplay_hash(lines(SOL_RING, DELVER)) == gameplay_hash(lines(DELVER, SOL_RING))


def test_hash_ignores_prices_and_unrelated_fields():
    repriced = {**SOL_RING, "prices": {"usd": "99.00"}, "edhrec_rank": 2}
    assert gameplay_hash(lines(SOL_RING)) == gameplay_hash(lines(repriced))


def test_hash_changes_with_catalog_fields():
    renamed = {**SOL_RING, "name": "Sol Ring (errata)"}
    assert gameplay_hash(lines(SOL_RING)) != gameplay_hash(lines(renamed))
    refaced = {**DELVER, "card_faces": [{"name": "Delver of Secrets"}, {"name": "Insectile Abomination"}]}
    assert gameplay_hash(lines(DELVER)) != gameplay_hash(lines(refaced))


def test_hash_excludes_digital_cards_and_blank_lines():
    assert gameplay_hash(lines(SOL_RING)) == gameplay_hash(lines(SOL_RING, ARENA_ONLY) + ["", "\n"])


def test_hash_has_prefix():
    assert gameplay_hash(lines(SOL_RING)).startswith("sha256:")


def test_recommendation():
    previous = {"scryfall": {"bulkUpdatedAt": "2026-11-28T10:00:00+00:00", "gameplayHash": "sha256:a"}}
    assert recommend(None, "2026-11-29T10:00:00+00:00", "sha256:a") == "full"
    assert recommend(previous, "2026-11-29T10:00:00+00:00", "sha256:b") == "full"
    assert recommend(previous, "2026-11-29T10:00:00+00:00", "sha256:a") == "prices"
    assert recommend(previous, "2026-11-28T10:00:00+00:00", "sha256:a") == "none"


def test_newest_set_ignores_future_and_digital_sets():
    sets = [
        {"code": "old", "released_at": "2026-01-01", "digital": False},
        {"code": "new", "released_at": "2026-11-14", "digital": False},
        {"code": "alchemy", "released_at": "2026-11-20", "digital": True},
        {"code": "future", "released_at": "2027-02-01", "digital": False},
        {"code": "undated", "digital": False},
    ]
    assert newest_set(sets, today="2026-11-29") == {"code": "new", "releasedAt": "2026-11-14"}
    assert newest_set([], today="2026-11-29") is None


def test_manifest_shape():
    bulk = {
        "updated_at": "2026-11-29T10:06:25.324+00:00",
        "jsonl_download_uri": "https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
        "compressed_size": 81334802,
    }
    now = datetime(2026, 11, 29, 12, 17, 3, tzinfo=timezone.utc)
    manifest = build_manifest(bulk, "sha256:abc", None, {"code": "new", "releasedAt": "2026-11-14"}, now)
    assert manifest == {
        "schema": 1,
        "generatedAt": "2026-11-29T12:17:03+00:00",
        "scryfall": {
            "bulkUpdatedAt": "2026-11-29T10:06:25.324+00:00",
            "downloadUri": "https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
            "compressedSize": 81334802,
            "gameplayHash": "sha256:abc",
        },
        "newestSet": {"code": "new", "releasedAt": "2026-11-14"},
        "recommendation": "full",
        "artIndex": None,
    }
```

- [ ] **Step 2: Run the tests to verify they fail**

```bash
python3 -m venv .venv && .venv/bin/pip install -r pipeline/requirements-dev.txt
.venv/bin/pytest pipeline -q
```
Expected: FAIL with `ModuleNotFoundError: No module named 'freshness'`. (`.venv/` is already in `.gitignore`.)

- [ ] **Step 3: Implement the job**

`pipeline/freshness/freshness.py`:
```python
"""Publishes manifest.json: metadata about Scryfall's default_cards bulk file (spec §7.4).

The manifest holds no Scryfall card data: only timestamps, the download URL, a hash and the newest set code.
Uses the standard library only.

    python pipeline/freshness/freshness.py --previous previous.json --out site/manifest.json
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import sys
import tempfile
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable, Iterator

API = "https://api.scryfall.com"
USER_AGENT = "CardScannerPipeline/0.1"
MANIFEST_SCHEMA = 1

# Every field the app's catalog stores except prices: ScryfallCardDto / CardFaceDto in
# shared/data/.../scryfall/ScryfallCardDto.kt. Keep the two lists in sync.
CARD_FIELDS = (
    "id", "oracle_id", "illustration_id", "name", "lang", "set", "set_name", "collector_number", "rarity",
    "finishes", "layout", "frame", "promo", "released_at", "artist", "type_line", "mana_cost", "cmc",
    "color_identity", "legalities", "image_uris",
)
FACE_FIELDS = ("name", "mana_cost", "type_line", "oracle_id", "illustration_id", "artist", "image_uris")


def gameplay_record(card: dict) -> dict | None:
    """The part of a card object the catalog depends on, or None for cards the catalog skips."""
    if card.get("digital"):
        return None
    record = {field: card.get(field) for field in CARD_FIELDS}
    faces = card.get("card_faces")
    if faces:
        record["card_faces"] = [{field: face.get(field) for field in FACE_FIELDS} for face in faces]
    return record


def gameplay_hash(lines: Iterable[str]) -> str:
    """Order-independent hash over every catalog-relevant record. Price-only changes leave it unchanged."""
    digests = []
    for line in lines:
        line = line.strip()
        if not line:
            continue
        record = gameplay_record(json.loads(line))
        if record is None:
            continue
        canonical = json.dumps(record, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
        digests.append(hashlib.sha256(canonical.encode("utf-8")).hexdigest())
    digests.sort()
    total = hashlib.sha256()
    for digest in digests:
        total.update(digest.encode("ascii"))
    return "sha256:" + total.hexdigest()


def recommend(previous: dict | None, bulk_updated_at: str, hash_: str) -> str:
    """Change since the previous manifest. Informational: the app compares with its own state."""
    if previous is None:
        return "full"
    last = previous.get("scryfall", {})
    if last.get("gameplayHash") != hash_:
        return "full"
    if last.get("bulkUpdatedAt") != bulk_updated_at:
        return "prices"
    return "none"


def newest_set(sets: list[dict], today: str) -> dict | None:
    released = [s for s in sets if not s.get("digital") and s.get("released_at") and s["released_at"] <= today]
    if not released:
        return None
    latest = max(released, key=lambda s: s["released_at"])
    return {"code": latest["code"], "releasedAt": latest["released_at"]}


def build_manifest(bulk: dict, hash_: str, previous: dict | None, newest: dict | None, now: datetime) -> dict:
    return {
        "schema": MANIFEST_SCHEMA,
        "generatedAt": now.isoformat(timespec="seconds"),
        "scryfall": {
            "bulkUpdatedAt": bulk["updated_at"],
            "downloadUri": bulk.get("jsonl_download_uri") or bulk["download_uri"],
            "compressedSize": bulk.get("compressed_size"),
            "gameplayHash": hash_,
        },
        "newestSet": newest,
        "recommendation": recommend(previous, bulk["updated_at"], hash_),
        "artIndex": None,
    }


def _open(url: str):
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json;q=0.9,*/*;q=0.8"})
    return urllib.request.urlopen(request, timeout=120)


def _get_json(url: str) -> dict:
    with _open(url) as response:
        return json.load(response)


def _lines(path: Path) -> Iterator[str]:
    with path.open("rb") as raw:
        gzipped = raw.read(2) == b"\x1f\x8b"
    opener = gzip.open if gzipped else open
    with opener(path, "rt", encoding="utf-8") as text:
        yield from text


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--previous", type=Path, help="the previously published manifest.json, if any")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args(argv)

    previous = json.loads(args.previous.read_text()) if args.previous and args.previous.exists() else None
    bulk = _get_json(f"{API}/bulk-data/default_cards")
    sets = _get_json(f"{API}/sets")["data"]

    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "default_cards.jsonl.gz"
        with _open(bulk.get("jsonl_download_uri") or bulk["download_uri"]) as response, path.open("wb") as out:
            while chunk := response.read(1 << 20):
                out.write(chunk)
        hash_ = gameplay_hash(_lines(path))

    now = datetime.now(timezone.utc)
    manifest = build_manifest(bulk, hash_, previous, newest_set(sets, now.date().isoformat()), now)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(manifest, indent=2) + "\n")
    print(f"recommendation={manifest['recommendation']} {hash_}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.venv/bin/pytest pipeline -q`
Expected: `8 passed`.

- [ ] **Step 5: Run the job once for real, locally**

Run: `python3 pipeline/freshness/freshness.py --out build/manifest-check/manifest.json && cat build/manifest-check/manifest.json` (`build/` is git-ignored)
Expected: a `recommendation=full sha256:…` line, then a manifest whose `scryfall.downloadUri` starts with `https://data.scryfall.io/`. This makes three requests to Scryfall (two API calls and one file download), well within their limits.

- [ ] **Step 6: Write the workflows**

`.github/workflows/freshness.yml`:
```yaml
name: Freshness manifest

on:
  schedule:
    - cron: "17 */6 * * *"
  workflow_dispatch:

permissions:
  contents: read
  pages: write
  id-token: write

concurrency:
  group: pages
  cancel-in-progress: false

jobs:
  publish:
    runs-on: ubuntu-latest
    environment:
      name: github-pages
      url: ${{ steps.deploy.outputs.page_url }}
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-python@v7
        with:
          python-version: "3.13"
      - name: Fetch the previous manifest
        run: curl -fsSL https://edulpn.github.io/mtg-collection-scanner/manifest.json -o previous.json || rm -f previous.json
      - name: Build the manifest
        run: python pipeline/freshness/freshness.py --previous previous.json --out site/manifest.json
      - uses: actions/configure-pages@v6
      - uses: actions/upload-pages-artifact@v5
        with:
          path: site
      - id: deploy
        uses: actions/deploy-pages@v5
```

Append this job to `.github/workflows/ci.yml` under `jobs:`:
```yaml
  pipeline:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-python@v7
        with:
          python-version: "3.13"
      - run: pip install -r pipeline/requirements-dev.txt
      - run: pytest pipeline -q
```

`pipeline/README.md`:
```markdown
# pipeline

Jobs that run in GitHub Actions on this repository. None of them publish Scryfall card data (spec §10.1).

- `freshness/freshness.py`: every 6 hours, publishes `manifest.json` to GitHub Pages. It contains Scryfall's
  `default_cards` timestamp and URL plus a hash of the fields the app's catalog uses. The app reads it on launch
  to decide whether to re-download the catalog from Scryfall (spec §7.4).

Tests: `pytest pipeline` (stdlib only; pytest is the single dev dependency).
```

- [ ] **Step 7: Enable GitHub Pages (needs the owner's OK)**

This changes a repository setting, so **ask the owner before running it**:
```bash
gh api -X POST repos/edulpn/mtg-collection-scanner/pages -f build_type=workflow
```
Scheduled workflows and the `github-pages` environment only run from the default branch. So the first manifest is published after this branch is merged into `main`, by running `gh workflow run freshness.yml` or waiting for the cron. Until then, the app uses the direct Scryfall fallback (§7.4).

- [ ] **Step 8: Commit**

```bash
git add pipeline .github/workflows
git commit -m "Publish the catalog freshness manifest from CI"
```

---

### Task 10: Card search repository

**Files:**
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/DefaultCardSearchRepository.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/catalog/DefaultCardSearchRepositoryTest.kt`

**Interfaces:**
- Consumes: `CatalogStore`, `CardSearchRepository` (Task 2); `TrigramNameMatcher` (Task 4); `CatalogDatabaseHolder.version` (Task 7).
- Produces: `class DefaultCardSearchRepository(catalog: CatalogStore, catalogVersion: StateFlow<Long>, compute: CoroutineDispatcher) : CardSearchRepository`. Each result's printing is the newest non-promo printing, falling back to the newest of any kind. The matcher is rebuilt when `catalogVersion` changes.

- [ ] **Step 1: Write the failing test**

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/catalog/DefaultCardSearchRepositoryTest.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DefaultCardSearchRepositoryTest {
    private val promo = aPrinting(n = 1, name = "Sol Ring", oracle = 1, releasedAt = "2025-01-01", isPromo = true)
    private val newest = aPrinting(n = 2, name = "Sol Ring", oracle = 1, releasedAt = "2024-06-01")
    private val older = aPrinting(n = 3, name = "Sol Ring", oracle = 1, releasedAt = "2010-01-01")
    private val bolt = aPrinting(n = 4, name = "Lightning Bolt", oracle = 2)
    private val store = FakeCatalogStore(
        printings = listOf(promo, newest, older, bolt),
        names = listOf(CardName(oracleIdOf(1), "Sol Ring"), CardName(oracleIdOf(2), "Lightning Bolt")),
    )
    private val version = MutableStateFlow(1L)
    private val repository = DefaultCardSearchRepository(store, version, Dispatchers.Unconfined)

    @Test
    fun prefersTheNewestNonPromoPrinting() = runTest {
        val result = repository.search("Sol Rinq").first()
        assertEquals(oracleIdOf(1), result.oracleId)
        assertEquals(newest, result.printing)
    }

    @Test
    fun fallsBackToAPromoWhenThatIsAllThereIs() = runTest {
        store.printings = listOf(promo, bolt)
        assertEquals(promo, repository.search("sol ring").first().printing)
    }

    @Test
    fun shortQueriesReturnNothing() = runTest {
        assertTrue(repository.search("s").isEmpty())
        assertEquals(0, store.allNamesCalls)
    }

    @Test
    fun theMatcherIsCachedUntilTheCatalogChanges() = runTest {
        repository.search("sol")
        repository.search("bolt")
        assertEquals(1, store.allNamesCalls)

        version.value = 2
        repository.search("sol")
        assertEquals(2, store.allNamesCalls)
    }

    @Test
    fun noCatalogMeansNoResults() = runTest {
        store.names = emptyList()
        assertTrue(repository.search("sol ring").isEmpty())
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :shared:data:jvmTest`
Expected: compilation FAILS (`DefaultCardSearchRepository` unresolved).

- [ ] **Step 3: Implement**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/DefaultCardSearchRepository.kt`:
```kotlin
package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns search policy: which printing represents a card, and when the in-memory matcher is rebuilt. */
class DefaultCardSearchRepository(
    private val catalog: CatalogStore,
    private val catalogVersion: StateFlow<Long>,
    private val compute: CoroutineDispatcher,
) : CardSearchRepository {

    private val mutex = Mutex()
    private var cached: Pair<Long, TrigramNameMatcher>? = null

    override suspend fun search(query: String, limit: Int): List<CardSearchResult> {
        if (query.trim().length < MIN_QUERY_LENGTH) return emptyList()
        val matcher = matcher() ?: return emptyList()
        val matches = withContext(compute) { matcher.match(query, limit) }
        return matches.mapNotNull { match ->
            val printings = catalog.printingsOf(match.oracleId)
            val representative = printings.firstOrNull { !it.isPromo } ?: printings.firstOrNull() ?: return@mapNotNull null
            CardSearchResult(match.oracleId, representative, match.score)
        }
    }

    private suspend fun matcher(): TrigramNameMatcher? = mutex.withLock {
        val version = catalogVersion.value
        cached?.takeIf { it.first == version }?.second ?: run {
            val names = catalog.allNames()
            if (names.isEmpty()) {
                null
            } else {
                withContext(compute) { TrigramNameMatcher(names) }.also { cached = version to it }
            }
        }
    }

    private companion object {
        const val MIN_QUERY_LENGTH = 2
    }
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew :shared:data:jvmTest`
Expected: PASS (32 earlier + 5 new).

- [ ] **Step 5: Commit**

```bash
git add shared/data
git commit -m "Add card search repository over the name matcher"
```

---

### Task 11: ViewModels

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/{ViewState,Formatters}.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/catalog/{CatalogStatus,CatalogViewModel}.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/search/CardSearchViewModel.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/{catalog/CatalogViewModelTest,search/CardSearchViewModelTest,ui/FormattersTest}.kt`

**Interfaces:**
- Consumes: `RefreshCatalog`, `RefreshOutcome`, `CatalogStore`, `CardSearchRepository`, `InstallProgress` (Tasks 2–3); fakes from `:shared:testing`.
- Produces:
  - `sealed interface ViewState<out T> { Loading, Loaded(value), Empty, Error(error) }`
  - `fun formatMoney(money: Money): String`
  - `sealed interface CatalogStatus { Ready(meta, note), Installing(progress, current: CatalogMeta?), NeedsDownloadConsent(compressedSizeBytes) }` with `enum Note { NONE, OFFLINE, UPDATE_WAITING_FOR_WIFI, UPDATE_FAILED }`
  - `class CatalogViewModel(catalog: CatalogStore, refresh: RefreshCatalog) : ViewModel` with `state: StateFlow<ViewState<CatalogStatus>>`, `downloadNow()`, `syncNow()`, `retry()`
  - `class CardSearchViewModel(search: CardSearchRepository, debounce: Duration) : ViewModel` with `query: StateFlow<String>`, `state: StateFlow<ViewState<List<CardSearchResult>>>`, `onQueryChange(String)`, `retry()`

- [ ] **Step 1: Write the failing tests**

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/FormattersTest.kt`:
```kotlin
package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import kotlin.test.Test
import kotlin.test.assertEquals

class FormattersTest {
    @Test
    fun formatsMinorUnits() {
        assertEquals("$1.49", formatMoney(Money(149, Currency.USD)))
        assertEquals("€0.05", formatMoney(Money(5, Currency.EUR)))
        assertEquals("$120.00", formatMoney(Money(12_000, Currency.USD)))
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/search/CardSearchViewModelTest.kt`:
```kotlin
package dev.edulpn.cardscanner.features.search

import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeCardSearchRepository
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class CardSearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val solRing = CardSearchResult(aPrinting(1).oracleId, aPrinting(1, name = "Sol Ring"), 1.0)
    private val repository = FakeCardSearchRepository(results = { listOf(solRing) })

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = CardSearchViewModel(repository, debounce = 300.milliseconds)

    @Test
    fun keystrokesWithinTheDebounceIssueOneSearch() = runTest(dispatcher) {
        val vm = viewModel()
        listOf("s", "so", "sol", "sol ", "sol r").forEach(vm::onQueryChange)
        advanceTimeBy(301)
        runCurrent()
        assertEquals(listOf("sol r"), repository.queries)
        assertEquals(ViewState.Loaded(listOf(solRing)), vm.state.value)
    }

    @Test
    fun blankQueryIsEmptyWithoutSearching() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onQueryChange("   ")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)
        assertEquals(emptyList(), repository.queries)
    }

    @Test
    fun noMatchesIsEmpty() = runTest(dispatcher) {
        repository.results = { emptyList() }
        val vm = viewModel()
        vm.onQueryChange("zzzz")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)
    }

    @Test
    fun errorsAreShownAndRetryRecovers() = runTest(dispatcher) {
        repository.error = IllegalStateException("boom")
        val vm = viewModel()
        vm.onQueryChange("sol")
        advanceTimeBy(301)
        runCurrent()
        assertIs<ViewState.Error>(vm.state.value)

        repository.error = null
        vm.retry()
        runCurrent()
        assertEquals(ViewState.Loaded(listOf(solRing)), vm.state.value)
    }

    @Test
    fun resultsStayOnScreenWhileReSearching() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onQueryChange("sol")
        advanceTimeBy(301)
        runCurrent()

        repository.gate = CompletableDeferred()
        vm.onQueryChange("sol ring")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(ViewState.Loaded(listOf(solRing)), vm.state.value)

        repository.gate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("sol", "sol ring"), repository.queries)
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt`:
```kotlin
@file:OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.features.catalog

import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.CatalogFreshnessPolicy
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeCatalogInstaller
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeFreshnessSource
import dev.edulpn.cardscanner.testing.FakeNetworkStatus
import dev.edulpn.cardscanner.testing.aCatalogMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CatalogViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val installed = aCatalogMeta(bulkUpdatedAt = "2026-11-29T10:00:00Z", gameplayHash = "sha256:new")
    private val store = FakeCatalogStore()
    private val freshness = FakeFreshnessSource(
        manifest = FreshnessManifest(
            bulkUpdatedAt = Instant.parse("2026-11-29T10:00:00Z"),
            downloadUri = "https://data.scryfall.io/default-cards/x.jsonl.gz",
            compressedSizeBytes = 81_000_000,
            gameplayHash = "sha256:new",
            recommendation = Recommendation.FULL,
        ),
    )
    private val network = FakeNetworkStatus(unmetered = true)
    private val installer = FakeCatalogInstaller(store, progress = listOf(InstallProgress.Building(10))) { installed }
    private val refresh = RefreshCatalog(store, freshness, installer, network, CatalogFreshnessPolicy(7.days, 7.days))

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun ready(meta: dev.edulpn.cardscanner.domain.catalog.CatalogMeta, note: CatalogStatus.Note = CatalogStatus.Note.NONE) =
        ViewState.Loaded(CatalogStatus.Ready(meta, note))

    @Test
    fun anUpToDateCatalogIsReadyWithoutInstalling() = runTest(dispatcher) {
        store.meta = installed
        val vm = CatalogViewModel(store, refresh)
        runCurrent()
        assertEquals(ready(installed), vm.state.value)
        assertEquals(0, installer.installs.size)
    }

    @Test
    fun firstRunOnWifiInstallsAndReportsProgress() = runTest(dispatcher) {
        val vm = CatalogViewModel(store, refresh)
        val states = mutableListOf<ViewState<CatalogStatus>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { states += it } }
        runCurrent()

        assertTrue(states.contains(ViewState.Loaded(CatalogStatus.Installing(InstallProgress.Building(10), current = null))))
        assertEquals(ready(installed), vm.state.value)
    }

    @Test
    fun firstRunOnMobileDataAsksFirst() = runTest(dispatcher) {
        network.unmetered = false
        val vm = CatalogViewModel(store, refresh)
        runCurrent()
        assertEquals(ViewState.Loaded(CatalogStatus.NeedsDownloadConsent(81_000_000)), vm.state.value)

        vm.downloadNow()
        runCurrent()
        assertEquals(ready(installed), vm.state.value)
    }

    @Test
    fun anUpdateOnMobileDataKeepsTheCurrentCatalogUsable() = runTest(dispatcher) {
        val old = aCatalogMeta(gameplayHash = "sha256:old")
        store.meta = old
        network.unmetered = false
        val vm = CatalogViewModel(store, refresh)
        runCurrent()
        assertEquals(ready(old, CatalogStatus.Note.UPDATE_WAITING_FOR_WIFI), vm.state.value)
    }

    @Test
    fun failureWithoutCatalogIsAnErrorAndRetryRecovers() = runTest(dispatcher) {
        installer.result = { throw CatalogError.ValidationFailed("too small") }
        val vm = CatalogViewModel(store, refresh)
        runCurrent()
        assertIs<ViewState.Error>(vm.state.value)

        installer.result = { installed }
        vm.retry()
        runCurrent()
        assertEquals(ready(installed), vm.state.value)
    }

    @Test
    fun syncNowForcesADownload() = runTest(dispatcher) {
        store.meta = installed
        val vm = CatalogViewModel(store, refresh)
        runCurrent()

        vm.syncNow()
        runCurrent()
        assertEquals(CatalogAction.Download.Reason.FORCED, installer.installs.single().reason)
        assertEquals(ready(installed), vm.state.value)
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:features:jvmTest`
Expected: compilation FAILS (`ViewState`, `CatalogViewModel`, `CardSearchViewModel`, `formatMoney` unresolved).

- [ ] **Step 3: Implement `ViewState` and the formatter**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/ViewState.kt`:
```kotlin
package dev.edulpn.cardscanner.features.ui

/** The one shape every ViewModel exposes (spec §4.2). `Empty` is its own case, so Views never derive it. */
sealed interface ViewState<out T> {
    data object Loading : ViewState<Nothing>
    data class Loaded<T>(val value: T) : ViewState<T>
    data object Empty : ViewState<Nothing>
    data class Error(val error: Throwable) : ViewState<Nothing>
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt`:
```kotlin
package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money

fun formatMoney(money: Money): String {
    val symbol = when (money.currency) {
        Currency.USD -> "$"
        Currency.EUR -> "€"
    }
    val cents = (money.minorUnits % 100).toString().padStart(2, '0')
    return "$symbol${money.minorUnits / 100}.$cents"
}
```

- [ ] **Step 4: Implement the catalog status and ViewModel**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogStatus.kt`:
```kotlin
package dev.edulpn.cardscanner.features.catalog

import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.InstallProgress

sealed interface CatalogStatus {
    data class Ready(val meta: CatalogMeta, val note: Note = Note.NONE) : CatalogStatus

    /** [current] is the catalog still usable during an update; null on first install. */
    data class Installing(val progress: InstallProgress, val current: CatalogMeta?) : CatalogStatus

    /** No catalog yet and the network is metered: ask before a large download. */
    data class NeedsDownloadConsent(val compressedSizeBytes: Long?) : CatalogStatus

    enum class Note { NONE, OFFLINE, UPDATE_WAITING_FOR_WIFI, UPDATE_FAILED }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModel.kt`:
```kotlin
package dev.edulpn.cardscanner.features.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the app-wide catalog state. On creation it shows any installed catalog right away, then
 * checks freshness in the background (spec §7.4).
 */
class CatalogViewModel(
    private val catalog: CatalogStore,
    private val refresh: RefreshCatalog,
) : ViewModel() {

    private val _state = MutableStateFlow<ViewState<CatalogStatus>>(ViewState.Loading)
    val state: StateFlow<ViewState<CatalogStatus>> = _state.asStateFlow()

    private var current: CatalogMeta? = null
    private var job: Job? = null

    init {
        launchRefresh(force = false, allowMetered = false) {
            current = catalog.meta()
            current?.let { _state.value = ViewState.Loaded(CatalogStatus.Ready(it)) }
        }
    }

    /** The user agreed to download the first catalog over mobile data. */
    fun downloadNow() = launchRefresh(force = false, allowMetered = true)

    /** Settings → Sync now: re-download whatever the freshness check says. */
    fun syncNow() = launchRefresh(force = true, allowMetered = true)

    fun retry() = launchRefresh(force = false, allowMetered = false)

    private fun launchRefresh(force: Boolean, allowMetered: Boolean, before: suspend () -> Unit = {}) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            before()
            if (current == null) _state.value = ViewState.Loading
            val outcome = refresh(force, allowMetered) { progress ->
                _state.value = ViewState.Loaded(CatalogStatus.Installing(progress, current))
            }
            _state.value = outcome.toState()
            ((_state.value as? ViewState.Loaded)?.value as? CatalogStatus.Ready)?.let { current = it.meta }
        }
    }
}

internal fun RefreshOutcome.toState(): ViewState<CatalogStatus> = when (this) {
    is RefreshOutcome.UpToDate -> ViewState.Loaded(CatalogStatus.Ready(meta))
    is RefreshOutcome.Installed -> ViewState.Loaded(CatalogStatus.Ready(meta))
    is RefreshOutcome.Offline -> ViewState.Loaded(CatalogStatus.Ready(meta, CatalogStatus.Note.OFFLINE))
    is RefreshOutcome.WaitingForUnmetered -> current
        ?.let { ViewState.Loaded(CatalogStatus.Ready(it, CatalogStatus.Note.UPDATE_WAITING_FOR_WIFI)) }
        ?: ViewState.Loaded(CatalogStatus.NeedsDownloadConsent(pending.compressedSizeBytes))
    is RefreshOutcome.Failed -> current
        ?.let { ViewState.Loaded(CatalogStatus.Ready(it, CatalogStatus.Note.UPDATE_FAILED)) }
        ?: ViewState.Error(error)
}
```

- [ ] **Step 5: Implement the search ViewModel**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/search/CardSearchViewModel.kt`:
```kotlin
package dev.edulpn.cardscanner.features.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlin.time.Duration

@OptIn(FlowPreview::class)
class CardSearchViewModel(
    private val search: CardSearchRepository,
    private val debounce: Duration,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<ViewState<List<CardSearchResult>>>(ViewState.Empty)
    val state: StateFlow<ViewState<List<CardSearchResult>>> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _query.debounce(debounce).collectLatest { runSearch(it) }
        }
    }

    fun onQueryChange(value: String) {
        _query.value = value
    }

    fun retry() {
        viewModelScope.launch { runSearch(_query.value) }
    }

    private suspend fun runSearch(query: String) {
        if (query.isBlank()) {
            _state.value = ViewState.Empty
            return
        }
        // Keep results on screen while re-searching, so typing doesn't strobe.
        if (_state.value !is ViewState.Loaded) _state.value = ViewState.Loading
        _state.value = try {
            val results = search.search(query)
            if (results.isEmpty()) ViewState.Empty else ViewState.Loaded(results)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ViewState.Error(e)
        }
    }
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :shared:features:jvmTest`
Expected: PASS, 12 tests.

- [ ] **Step 7: Commit**

```bash
git add shared/features
git commit -m "Add catalog and card search ViewModels"
```

---

### Task 12: Screens, Koin wiring and the Android app

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/{Routes,App}.kt` (`App.kt` replaces the placeholder from Task 1)
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Components.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogGate.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/search/CardSearchScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/settings/SettingsScreen.kt`
- Create: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Create: `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt`
- Create: `androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt`
- Modify: `androidApp/src/main/AndroidManifest.xml` (`android:name=".CardScannerApplication"`)
- Test: `androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt`

**Interfaces:**
- Consumes: everything above.
- Produces:
  - `data class AppConfig(appVersion: String, manifestUrl: String)` and `fun appModules(config: AppConfig): List<Module>` in `dev.edulpn.cardscanner.app`
  - `val androidPlatformModule: Module` in `dev.edulpn.cardscanner.app`
  - `object Qualifiers { Io, Compute, CatalogDirectory }` in `dev.edulpn.cardscanner.app`

- [ ] **Step 1: Write the failing Koin verification test**

`androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt`:
```kotlin
package dev.edulpn.cardscanner

import android.content.Context
import dev.edulpn.cardscanner.app.AppConfig
import dev.edulpn.cardscanner.app.androidPlatformModule
import dev.edulpn.cardscanner.app.appModules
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
                JsonConfiguration::class, SerializersModule::class, // built inside scryfallJson()
            ),
        )
    }
}
```
If `verify` reports another missing type, check it. If it's a value built or passed explicitly inside a lambda definition, add it to `extraTypes` with a comment saying why. Anything else is a real missing binding, so add the definition.

Add the libraries those imports need to the `androidApp` test classpath, in `androidApp/build.gradle.kts` `dependencies { }`:
```kotlin
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.kotlinx.serialization.json)
```

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew :androidApp:testDebugUnitTest`
Expected: compilation FAILS (`AppConfig`, `appModules`, `androidPlatformModule` unresolved).

- [ ] **Step 3: Implement the Koin modules**

`shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`:
```kotlin
package dev.edulpn.cardscanner.app

import dev.edulpn.cardscanner.data.catalog.CatalogBuilder
import dev.edulpn.cardscanner.data.catalog.CatalogDatabaseHolder
import dev.edulpn.cardscanner.data.catalog.CatalogFiles
import dev.edulpn.cardscanner.data.catalog.CatalogValidation
import dev.edulpn.cardscanner.data.catalog.DefaultCardSearchRepository
import dev.edulpn.cardscanner.data.catalog.ScryfallCardMapper
import dev.edulpn.cardscanner.data.catalog.ScryfallCatalogInstaller
import dev.edulpn.cardscanner.data.catalog.SqlCatalogStore
import dev.edulpn.cardscanner.data.freshness.HttpFreshnessSource
import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CatalogFreshnessPolicy
import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.features.catalog.CatalogViewModel
import dev.edulpn.cardscanner.features.search.CardSearchViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

data class AppConfig(val appVersion: String, val manifestUrl: String)

object Qualifiers {
    val Io = named("io")
    val Compute = named("compute")
    val CatalogDirectory = named("catalogDirectory")
}

/**
 * The composition root. Platform modules add: `HttpClientEngine`, `okio.FileSystem`, `okio.Path` named
 * [Qualifiers.CatalogDirectory], `CatalogDriverFactory` and `NetworkStatus`.
 */
fun appModules(config: AppConfig): List<Module> = listOf(domainModule, dataModule(config), featuresModule)

private val domainModule = module {
    single { CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days) }
    factoryOf(::RefreshCatalog)
}

private fun dataModule(config: AppConfig) = module {
    single<CoroutineDispatcher>(Qualifiers.Io) { Dispatchers.IO }
    single<CoroutineDispatcher>(Qualifiers.Compute) { Dispatchers.Default }
    single { scryfallJson() }
    single { RateLimiter() } // not singleOf: Koin's constructor DSL ignores the default TimeSource argument
    single { scryfallHttpClient(engine = get(), appVersion = config.appVersion, json = get()) }
    singleOf(::ScryfallClient)
    single { CatalogFiles(fileSystem = get(), directory = get(Qualifiers.CatalogDirectory)) }
    singleOf(::CatalogDatabaseHolder)
    single<CatalogStore> { SqlCatalogStore(holder = get(), io = get(Qualifiers.Io)) }
    singleOf(::ScryfallCardMapper)
    single { CatalogValidation.PRODUCTION }
    singleOf(::CatalogBuilder)
    single<CatalogInstaller> {
        ScryfallCatalogInstaller(client = get(), builder = get(), files = get(), holder = get(), io = get(Qualifiers.Io))
    }
    single<FreshnessSource> { HttpFreshnessSource(http = get(), scryfall = get(), manifestUrl = config.manifestUrl) }
    single<CardSearchRepository> {
        DefaultCardSearchRepository(
            catalog = get(),
            catalogVersion = get<CatalogDatabaseHolder>().version,
            compute = get(Qualifiers.Compute),
        )
    }
}

private val featuresModule = module {
    viewModelOf(::CatalogViewModel)
    viewModel { CardSearchViewModel(search = get(), debounce = 250.milliseconds) }
}
```
`shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt`:
```kotlin
package dev.edulpn.cardscanner.app

import dev.edulpn.cardscanner.data.AndroidNetworkStatus
import dev.edulpn.cardscanner.data.catalog.AndroidCatalogDriverFactory
import dev.edulpn.cardscanner.data.catalog.CatalogDriverFactory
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
    single<NetworkStatus> { AndroidNetworkStatus(androidContext()) }
}
```

`androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt`:
```kotlin
package dev.edulpn.cardscanner

import android.app.Application
import dev.edulpn.cardscanner.app.AppConfig
import dev.edulpn.cardscanner.app.androidPlatformModule
import dev.edulpn.cardscanner.app.appModules
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class CardScannerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@CardScannerApplication)
            modules(appModules(AppConfig(appVersion = BuildConfig.VERSION_NAME, manifestUrl = MANIFEST_URL)) + androidPlatformModule)
        }
    }

    private companion object {
        const val MANIFEST_URL = "https://edulpn.github.io/mtg-collection-scanner/manifest.json"
    }
}
```

In `androidApp/src/main/AndroidManifest.xml`, add `android:name=".CardScannerApplication"` to the `<application>` element.

- [ ] **Step 4: Run the verification test**

Run: `./gradlew :androidApp:testDebugUnitTest`
Expected: PASS. Apply the `extraTypes` rule from Step 1 if `verify` names a plain value type.

- [ ] **Step 5: Implement the shared UI pieces and the catalog gate**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Components.kt`:
```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun CenteredMessage(message: String, modifier: Modifier = Modifier, showProgress: Boolean = false, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showProgress) CircularProgressIndicator()
        Text(message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

@Composable
fun ErrorMessage(error: Throwable, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    CenteredMessage(error.message ?: "Something went wrong.", modifier) {
        Button(onClick = onRetry) { Text("Try again") }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogGate.kt`:
```kotlin
package dev.edulpn.cardscanner.features.catalog

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ViewState

/** Shows [content] once a catalog is usable, and setup screens until then. */
@Composable
fun CatalogGate(
    state: ViewState<CatalogStatus>,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    content: @Composable (CatalogStatus) -> Unit,
) {
    when (state) {
        ViewState.Loading, ViewState.Empty -> CenteredMessage("Checking card data…", showProgress = true)
        is ViewState.Error -> ErrorMessage(state.error, onRetry)
        is ViewState.Loaded -> when (val status = state.value) {
            is CatalogStatus.NeedsDownloadConsent -> CenteredMessage(
                "Card Scanner needs Scryfall's card list (${megabytes(status.compressedSizeBytes)}) before it can search. " +
                    "You're on mobile data.",
            ) {
                Button(onClick = onDownload) { Text("Download now") }
            }
            is CatalogStatus.Installing -> if (status.current == null) {
                CenteredMessage(progressText(status.progress), showProgress = true)
            } else {
                content(status)
            }
            is CatalogStatus.Ready -> content(status)
        }
    }
}

/** A one-line strip above screen content for background catalog work. */
@Composable
fun CatalogBanner(status: CatalogStatus) {
    val text = when (status) {
        is CatalogStatus.Installing -> progressText(status.progress)
        is CatalogStatus.Ready -> when (status.note) {
            CatalogStatus.Note.NONE -> null
            CatalogStatus.Note.OFFLINE -> "Offline: using card data from ${status.meta.bulkUpdatedAt.toString().take(10)}."
            CatalogStatus.Note.UPDATE_WAITING_FOR_WIFI -> "A card data update will download on Wi-Fi."
            CatalogStatus.Note.UPDATE_FAILED -> "Couldn't update card data; using the current copy."
        }
        is CatalogStatus.NeedsDownloadConsent -> null
    } ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
    if (status is CatalogStatus.Installing) {
        val fraction = (status.progress as? InstallProgress.Downloading)?.let { p -> p.totalBytes?.let { p.bytesRead.toFloat() / it } }
        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

internal fun progressText(progress: InstallProgress): String = when (progress) {
    is InstallProgress.Downloading -> "Downloading card data… ${megabytes(progress.bytesRead)}" +
        (progress.totalBytes?.let { " of ${megabytes(it)}" } ?: "")
    is InstallProgress.Building -> "Building the card list… ${progress.printingsWritten} printings"
    InstallProgress.Swapping -> "Finishing…"
}

private fun megabytes(bytes: Long?): String = bytes?.let { "${it / 1_000_000} MB" } ?: "about 80 MB"
```
`bulkUpdatedAt` is a `kotlin.time.Instant`. If calling `toString()` on it needs opt-in in this module, add `@file:OptIn(kotlin.time.ExperimentalTime::class)` to the file.

- [ ] **Step 6: Implement the search screen, settings screen, routes and `App`**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/search/CardSearchScreen.kt`:
```kotlin
package dev.edulpn.cardscanner.features.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.features.catalog.CatalogBanner
import dev.edulpn.cardscanner.features.catalog.CatalogStatus
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.formatMoney

private const val CARD_ASPECT_RATIO = 63f / 88f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardSearchScreen(viewModel: CardSearchViewModel, catalogStatus: CatalogStatus, onOpenSettings: () -> Unit) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Card search") },
                actions = { TextButton(onClick = onOpenSettings) { Text("Settings") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            CatalogBanner(catalogStatus)
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::onQueryChange,
                label = { Text("Card name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Searching…", showProgress = true)
                ViewState.Empty -> CenteredMessage(
                    if (query.isBlank()) "Type at least two letters of a card name." else "No cards match \"$query\".",
                )
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> SearchResults(current.value)
            }
        }
    }
}

@Composable
private fun SearchResults(results: List<CardSearchResult>) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(results, key = { it.oracleId.value }) { SearchResultRow(it) }
    }
}

@Composable
private fun SearchResultRow(result: CardSearchResult) {
    val printing = result.printing
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Full card image, uncropped and undistorted (spec §7.9).
        AsyncImage(
            model = printing.thumbnailUrl,
            contentDescription = printing.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(56.dp).aspectRatio(CARD_ASPECT_RATIO),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(printing.name, style = MaterialTheme.typography.titleMedium)
            Text("${printing.setName} · #${printing.collectorNumber.value}", style = MaterialTheme.typography.bodySmall)
        }
        printing.prices.usd?.let { Text(formatMoney(it), style = MaterialTheme.typography.bodyMedium) }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/settings/SettingsScreen.kt`:
```kotlin
package dev.edulpn.cardscanner.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.features.catalog.CatalogStatus

/** The notices spec §10 requires. */
const val LEGAL_NOTICE =
    "Card Scanner is free software under the GNU General Public License v3.0.\n\n" +
        "Card data and images are provided by Scryfall. This app is not affiliated with or endorsed by Scryfall.\n\n" +
        "Card Scanner is unofficial Fan Content permitted under the Fan Content Policy. Not approved/endorsed by Wizards. " +
        "Portions of the materials used are property of Wizards of the Coast. ©Wizards of the Coast LLC."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(catalogStatus: CatalogStatus, onSyncNow: () -> Unit, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Card data", style = MaterialTheme.typography.titleMedium)
            val meta = when (catalogStatus) {
                is CatalogStatus.Ready -> catalogStatus.meta
                is CatalogStatus.Installing -> catalogStatus.current
                is CatalogStatus.NeedsDownloadConsent -> null
            }
            meta?.let {
                Text("Scryfall data from ${it.bulkUpdatedAt}")
                Text("${it.printingCount} printings")
            }
            val syncing = catalogStatus is CatalogStatus.Installing
            Button(onClick = onSyncNow, enabled = !syncing) { Text(if (syncing) "Syncing…" else "Sync now") }
            HorizontalDivider()
            Text("About", style = MaterialTheme.typography.titleMedium)
            Text(LEGAL_NOTICE, style = MaterialTheme.typography.bodySmall)
        }
    }
}
```

`SettingsScreen` also prints `bulkUpdatedAt` (a `kotlin.time.Instant`). Apply the same opt-in note as for `CatalogGate.kt` if needed.

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt`:
```kotlin
package dev.edulpn.cardscanner.features

import kotlinx.serialization.Serializable

/** Every destination. Routes carry ids, never models (spec §4.2). */
@Serializable
data object SearchRoute

@Serializable
data object SettingsRoute
```

Replace `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt`:
```kotlin
package dev.edulpn.cardscanner.features

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.edulpn.cardscanner.features.catalog.CatalogGate
import dev.edulpn.cardscanner.features.catalog.CatalogStatus
import dev.edulpn.cardscanner.features.catalog.CatalogViewModel
import dev.edulpn.cardscanner.features.search.CardSearchScreen
import dev.edulpn.cardscanner.features.settings.SettingsScreen
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun App() {
    MaterialTheme {
        val catalogViewModel = koinViewModel<CatalogViewModel>()
        val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
        CatalogGate(
            state = catalogState,
            onDownload = catalogViewModel::downloadNow,
            onRetry = catalogViewModel::retry,
        ) { status ->
            AppNavHost(catalogStatus = status, onSyncNow = catalogViewModel::syncNow)
        }
    }
}

@Composable
private fun AppNavHost(catalogStatus: CatalogStatus, onSyncNow: () -> Unit) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = SearchRoute) {
        composable<SearchRoute> {
            CardSearchScreen(
                viewModel = koinViewModel(),
                catalogStatus = catalogStatus,
                onOpenSettings = { navController.navigate(SettingsRoute) },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(catalogStatus = catalogStatus, onSyncNow = onSyncNow, onBack = { navController.popBackStack() })
        }
    }
}
```

- [ ] **Step 7: Run every check**

Run: `./gradlew check :androidApp:assembleDebug`
Expected: `BUILD SUCCESSFUL`. On macOS this also compiles and runs the iOS simulator tests.

- [ ] **Step 8: Check on the phone**

With the Pixel 10 Pro connected over USB with debugging enabled:
```bash
./gradlew :androidApp:installDebug
adb shell am start -n dev.edulpn.cardscanner/.MainActivity
```
Check each of these, then record the results in the PR description:
1. On Wi-Fi, a fresh install shows "Checking card data…", then download progress, then the build count. Finally the search screen appears. It takes a few minutes and about 80 MB.
2. Searching `sol rinq` lists **Sol Ring** first, with its card image and a USD price. `insectile aberation` finds **Delver of Secrets // Insectile Aberration**.
3. Force-stop the app, turn on airplane mode, and relaunch. Search still works, and the banner reads "Offline: using card data from …".
4. Settings shows the data date and printing count, plus the legal notice. **Sync now** re-downloads, and search keeps working during the sync.
5. `adb logcat -d | grep -i "FATAL"` shows nothing from `dev.edulpn.cardscanner`.

- [ ] **Step 9: Commit**

```bash
git add shared/features shared/app androidApp
git commit -m "Wire Koin and add catalog setup, card search and settings screens"
```

---

## Done when

- `./gradlew check :androidApp:assembleDebug` and `pytest pipeline` pass locally and in CI.
- The phone checks in Task 12 Step 8 pass.
- The branch `m0/foundation` is pushed. A PR to `main` is opened only after the owner says so, and the owner merges it.
- After the merge, with Pages enabled (Task 9 Step 7), `gh workflow run freshness.yml` publishes `https://edulpn.github.io/mtg-collection-scanner/manifest.json`.

## Spec coverage (M0 row of §12)

| M0 scope item | Task |
|---|---|
| Gradle KMP + Compose MP project, CI | 1 |
| Koin | 12 |
| Navigation | 12 |
| Scryfall client with rate limiter | 5 |
| Catalog builder + refresh | 6, 7, 8, 3 |
| Freshness job + manifest on GitHub Pages | 9 (publisher), 8 (reader), 3 (policy) |
| Card search screen (fuzzy name) | 4, 10, 11, 12 |
| Deferred to M1, as spec §7.4 now says | WorkManager scheduling, Scryfall `/migrations` |
