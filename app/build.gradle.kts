import java.util.Properties

// AGP 9 has Kotlin support built in, so there's no separate kotlin-android plugin here.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

// Release signing, kept out of the repo: the keystore is in the container's $HOME and its
// details are in local.properties (gitignored) or environment variables (e.g. for CI):
//   senrigan.signing.storeFile / SENRIGAN_SIGNING_STORE_FILE        path to the .jks
//   senrigan.signing.storePassword / SENRIGAN_SIGNING_STORE_PASSWORD
//   senrigan.signing.keyAlias / SENRIGAN_SIGNING_KEY_ALIAS
//   senrigan.signing.keyPassword / SENRIGAN_SIGNING_KEY_PASSWORD
// Without them the release APK is built unsigned (it can't be installed).
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun signing(name: String): String? =
    localProperties.getProperty("senrigan.signing.$name")
        ?: System.getenv("SENRIGAN_SIGNING_" + name.replace(Regex("([A-Z])"), "_$1").uppercase())
val releaseSigningConfigured = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { signing(it) != null }

android {
    namespace = "io.github.louscmh.senrigan"
    // Compose 1.13 needs the 37.1 SDK extension level; AGP 9 expresses minor API levels like this.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.louscmh.senrigan"
        minSdk = 30 // AccessibilityService.takeScreenshot
        targetSdk = 37
        versionCode = 8
        versionName = "1.0.0-beta"
    }

    signingConfigs {
        if (releaseSigningConfigured) create("release") {
            storeFile = file(signing("storeFile")!!)
            storePassword = signing("storePassword")
            keyAlias = signing("keyAlias")
            keyPassword = signing("keyPassword")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigningConfigured) signingConfig = signingConfigs.getByName("release")
        }
        // A release build (R8 on, same rules) that can go on the phone next to the debug app:
        // signed with the debug key, its own application ID. For checking that R8 didn't break
        // anything and for memory measurements: ./gradlew installReleaseCheck
        create("releaseCheck") {
            initWith(getByName("release"))
            applicationIdSuffix = ".check"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    // releaseCheck uses release's sources (the no-op DebugHooks stub), not its own folder.
    // (AGP 9's built-in Kotlin compiles the `kotlin` directories, which include `java` by default.)
    sourceSets.getByName("releaseCheck").kotlin.directories += "src/release/java"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // Robolectric (JVM) tests need the merged resources and manifest.
        unitTests.isIncludeAndroidResources = true
    }

    buildFeatures {
        compose = true
        buildConfig = true // BuildConfig.DEBUG gates debug-only overlay details
    }
}

dependencies {
    implementation(project(":ocr")) // includes :core

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.mlkit.text.japanese)
    implementation(libs.androidx.compose.ui.text.google.fonts)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Panel screenshot tests: Compose on the JVM via Robolectric, images compared by Roborazzi
    // (./gradlew :app:recordRoborazziDebug to update, :app:verifyRoborazziDebug to check).
    testImplementation(project(":cli")) // JdbcSqlDriver + mini dictionaries for real panel content
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing) // WorkManager for the settings screens in screenshot tests
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

roborazzi {
    // Reference images are committed (docs/DEVELOPING.md › Tests).
    outputDir.set(file("src/test/screenshots"))
}
