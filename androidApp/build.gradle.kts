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
    implementation(projects.shared.platform)
    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.android)
    // The manifest switches off WorkManager's own startup entry, which lint checks against this module's classpath.
    implementation(libs.androidx.work.runtime)
    testImplementation(libs.junit)
    testImplementation(libs.koin.test)
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.kotlinx.serialization.json)
}
