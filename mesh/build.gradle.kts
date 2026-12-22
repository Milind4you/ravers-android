// Offline mesh for RAVERS: the mesh layer of permissionlesstech/bitchat-android (MIT), pinned to commit
// 2516244b222014cc32f35dbffc7cf5afb30cb865 (see docs/licenses/bitchat-android-LICENSE.txt), under
// com.ravers.mesh.bitchat, plus the RAVERS group chat layer in com.ravers.mesh.
// Wire format: docs/offline-groups-protocol.md.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.parcelize)
}

android {
    namespace = "com.ravers.mesh"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.ExperimentalStdlibApi", "-opt-in=kotlin.ExperimentalUnsignedTypes")
    }
    testOptions {
        // android.util.Log and friends return defaults in plain JVM unit tests.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.bouncycastle.bcprov)

    testImplementation(libs.junit)
}
