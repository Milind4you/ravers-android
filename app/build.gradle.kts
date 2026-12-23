import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Supabase keys live in the git-ignored local.properties (the Android
// equivalent of iOS's Secrets.xcconfig). Only the publishable key belongs here.
val secrets = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// Wallet compile flag, OFF by default. Enable with `WALLET_ENABLED=true` in local.properties
// or `./gradlew -PWALLET_ENABLED=true ...` (the Gradle property wins).
val walletEnabled = (project.findProperty("WALLET_ENABLED") as String?
    ?: secrets.getProperty("WALLET_ENABLED", "false")).trim().equals("true", ignoreCase = true)

// Play upload key: keystore.properties (git-ignored) next to settings.gradle.kts, with
//   storeFile=/absolute/path/to/ravers-upload.jks
//   storePassword=…   keyAlias=upload   keyPassword=…
// Without it, release builds fall back to the debug key for side-loaded test APKs, and a Play
// bundle (bundleRelease) refuses to build.
val uploadKeystore = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val hasUploadKey = uploadKeystore.getProperty("storeFile")?.let { file(it).exists() } == true

android {
    namespace = "com.ravers.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ravers.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 34
        versionName = "1.34"

        buildConfigField("String", "SUPABASE_URL", "\"${secrets.getProperty("SUPABASE_URL", "")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${secrets.getProperty("SUPABASE_ANON_KEY", "")}\"")
        // Edge Functions base URL for the wallet and till clients.
        buildConfigField("String", "FUNCTIONS_URL", "\"${secrets.getProperty("SUPABASE_URL", "").trimEnd('/')}/functions/v1\"")
        buildConfigField("boolean", "WALLET_ENABLED", walletEnabled.toString())
    }

    // With the wallet flag off the APK keeps the pre-wallet permission set: this overlay strips the
    // wallet's CAMERA / USE_BIOMETRIC (and androidx.biometric's USE_FINGERPRINT), the camera
    // features and CameraX's disabled metadata service from the merged manifest. Build-type
    // manifests merge over src/main, so it applies to every variant.
    if (!walletEnabled) {
        listOf("debug", "release").forEach { sourceSets.getByName(it).manifest.srcFile("src/walletOff/AndroidManifest.xml") }
    }

    signingConfigs {
        if (hasUploadKey) create("upload") {
            storeFile = file(uploadKeystore.getProperty("storeFile"))
            storePassword = uploadKeystore.getProperty("storePassword")
            keyAlias = uploadKeystore.getProperty("keyAlias")
            keyPassword = uploadKeystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8 + resource shrinking: smaller APK, and Compose runs optimised (non-debuggable) code.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Upload key when keystore.properties exists; otherwise the debug key, for side-loaded
            // test APKs only (bundleRelease refuses, see below).
            signingConfig = signingConfigs.getByName(if (hasUploadKey) "upload" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        // Rave Bunny's voice library is big: packed small, and only for 64-bit phones. Others keep the phone's own voice.
        jniLibs.useLegacyPackaging = true
        jniLibs.excludes += listOf("lib/armeabi-v7a/libonnxruntime*.so", "lib/x86/libonnxruntime*.so", "lib/x86_64/libonnxruntime*.so")
        // BouncyCastle (from :mesh) ships an OSGi manifest that clashes with another library's copy.
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }
}

// A Play bundle must never be signed with the debug key.
tasks.matching { it.name == "bundleRelease" }.configureEach {
    doFirst {
        check(hasUploadKey) { "bundleRelease needs the Play upload key: add keystore.properties (see app/build.gradle.kts)." }
    }
}

dependencies {
    // Offline friends group chat over the RAVERS Bluetooth mesh (BitChat based). See docs/offline-groups-protocol.md.
    implementation(project(":mesh"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.storage)
    implementation(libs.ktor.client.okhttp)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.zxing.core)
    implementation(libs.haze)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Wallet (Phase 1): biometric-gated signing, till scanner, pinned Edge Function client.
    // androidx.biometric also brings androidx.fragment (FragmentActivity for MainActivity).
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.okhttp)
    implementation(libs.cashfree.pg)

    // Rave Bunny's own voice (BunnyModel). The voice file itself is downloaded, never shipped in the APK.
    implementation(libs.onnxruntime.android)

    // Already comes with Compose as 1.3.1, which skips src/main/baseline-prof.txt on Android 15 and later.
    constraints { implementation("androidx.profileinstaller:profileinstaller:1.4.0") }

    testImplementation(libs.junit)
}
