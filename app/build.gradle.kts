import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The Firebase config is per-install and git-excluded: a build without it
// still compiles, it just can't register for notifications (the app says so
// when notifications are turned on).
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "app.conduit.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.conduit.android"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 28
        versionName = "0.3.1-rc4"
    }

    // Release signing for Google Play: read from keystore.properties, which is
    // git-excluded (see docs/PLAY-RELEASE.md). Without the file a release build
    // is simply left unsigned, so debug builds and CI are unaffected.
    val keystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Installs beside the release build, so testing a debug APK (for
            // example a PR's CI artifact) leaves the release install and its
            // pairing untouched. No versionNameSuffix: the in-app updater
            // would rank "-debug" below the release and offer a broken update.
            applicationIdSuffix = ".debug"
        }
        release {
            // Shrinking is left OFF on purpose for the first release: nothing
            // has been tested with R8 (kotlinx.serialization, Tink and Firebase
            // need keep rules). Turn it on later, per docs/PLAY-RELEASE.md.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    buildFeatures {
        compose = true
    }

    lint {
        // Untranslated strings intentionally stay in English until iOS has a translation (tools/l10n/l10n.py).
        disable += "MissingTranslation"
        // Keep PR lint fast by focusing on shipping code/resources rather than test fixtures.
        ignoreTestSources = true
        // Skip unused report formats in CI; console/text output and baseline checks stay active.
        htmlReport = false
        xmlReport = false
        sarifReport = false
        // Track pre-existing findings so PRs fail only on newly introduced lint errors.
        baseline = file("lint-baseline.xml")
    }

    testOptions {
        // Robolectric (src/test ...ChannelsTest): the merged manifest and
        // resources on the unit-test classpath, as Robolectric requires.
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
            it.systemProperty("robolectric.logging.enabled", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    implementation(platform(libs.compose.bom))
    implementation(libs.material3)
    implementation(libs.material.icons.extended)
    implementation(libs.ui)
    implementation(libs.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.security.crypto)
    // App lock: BiometricPrompt with the device credential as the way back in.
    implementation(libs.biometric)
    // ChaCha20-Poly1305 on minSdk 26, where javax's cipher doesn't exist yet.
    implementation(libs.tink.android)
    // Health data for Hermes (Settings > Health): what iOS reads from HealthKit.
    implementation(libs.health.connect)
    implementation(libs.multiplatform.markdown.renderer.m3)
    implementation(libs.webkit)
    implementation(libs.browser)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.svg)
    // Inline video in replies and media cards (iOS AVPlayer), played in place
    // instead of handed to whichever app takes an ACTION_VIEW intent.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    // Walking past: Play services geofences for the shops Pulse asks this phone to watch.
    implementation(libs.play.services.location)
    // Sign-in QR scanning (iOS DashboardCodeScanner): CameraX + on-device ML Kit.
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.guava)
    // GPT-Live's audio and events travel over WebRTC, which Android doesn't have. This is Google's library in the
    // smaller of the builds made for LiveKit (7.7 MB on arm64, not 12.3), under a package name of its own.
    implementation(libs.webrtc)
    // Runs the wake phrase model on a locked phone (assets/wake), without a network. 4 MB on arm64.
    implementation(libs.litert)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.ui.test.junit4)
    debugImplementation(libs.ui.test.manifest)
}
