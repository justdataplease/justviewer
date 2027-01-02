import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing reads environment variables first, then the git-ignored signing.properties.
val signingFile: File = rootProject.file("signing.properties")
val signingProps = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use { load(it) } }
fun signingValue(env: String, key: String): String? =
    providers.environmentVariable(env).orNull ?: signingProps.getProperty(key)

// The Drive API key for shared links opened without signing in, from the git-ignored local.properties (or
// JUSTVIEWER_DRIVE_API_KEY). Google limits it to the Drive API and this app's signing certificates. Without it,
// shared Drive links say they need a key; public buckets still open.
val localProps = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val driveApiKey: String = providers.environmentVariable("JUSTVIEWER_DRIVE_API_KEY").orNull ?: localProps.getProperty("drive.apiKey", "")

android {
    namespace = "com.justdataplease.justviewer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.justdataplease.justviewer"
        minSdk = 29
        targetSdk = 36
        versionCode = 14
        versionName = "0.9.0"
        buildConfigField("String", "DRIVE_API_KEY", "\"$driveApiKey\"")
        // Phones. The translation library would add some 7 MB for each of the two PC processors.
        ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a")
    }

    // Google ties Drive access to the signing certificate, so debug builds use the suite's shared debug key
    // (registered for this app) when it is present. Other checkouts fall back to their own debug key.
    val suiteDebugKey = providers.gradleProperty("justviewer.debugKeystore").orNull?.let { file(it) }
        ?: rootProject.file("../artifacts/suite/signing/debug.keystore")
    if (suiteDebugKey.exists()) signingConfigs.getByName("debug") {
        storeFile = suiteDebugKey
        storePassword = "android"
        keyAlias = "AndroidDebugKey"
        keyPassword = "android"
    }
    val releaseStore = signingValue("ANDROID_KEYSTORE_PATH", "storeFile")
    if (releaseStore != null) signingConfigs.create("release") {
        storeFile = file(releaseStore)
        storePassword = signingValue("ANDROID_KEYSTORE_PASSWORD", "storePassword")
        keyAlias = signingValue("ANDROID_KEY_ALIAS", "keyAlias")
        keyPassword = signingValue("ANDROID_KEY_PASSWORD", "keyPassword")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Compressed in the APK: the download is half the size.
    packaging.jniLibs.useLegacyPackaging = true
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.kotlinx.coroutines.play.services)
    // Drive access: Google's authorization client issues a read-only Drive token; no Google API client library.
    implementation(libs.play.services.auth)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)
    // Reads dates, camera details and embedded thumbnails from the first bytes of Cloud Storage JPEGs.
    implementation(libs.androidx.exifinterface)
    // Translates lyrics on the phone, without a key or an account.
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.language.id)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
