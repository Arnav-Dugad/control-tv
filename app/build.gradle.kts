import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The private release key lives outside the project and is never committed. Without it, builds use the debug key.
val signing = Properties().apply {
    val file = File(System.getProperty("user.home"), ".android/control-tv-signing.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {
    namespace = "com.controltv.remote"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.controltv.remote"
        minSdk = 34 // Android 14
        targetSdk = 36
        versionCode = 10
        versionName = "2.0"
        // Phones and TVs use ARM. Build with -Pemulator to add the processors emulators use.
        ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a") + if (providers.gradleProperty("emulator").isPresent) listOf("x86", "x86_64") else emptyList()
        buildConfigField("String", "UPDATE_REPO", "\"Arnav-Dugad/control-tv\"")
    }

    signingConfigs {
        if (!signing.isEmpty) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging.dex.useLegacyPackaging = true // compressed, so updates download faster
    packaging.jniLibs.useLegacyPackaging = true
    packaging.resources.merges += "META-INF/LICENSE.md"
    packaging.resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    packaging.resources.excludes += listOf("win32-*/**", "darwin-*/**", "linux-*/**") // iroh for computers
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.flyfishxu:kadb:2.2.0")
    implementation("computer.iroh:iroh-android:2.0.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-compose:1.7.0")
    implementation("com.google.zxing:core:3.6.0")
    testImplementation("junit:junit:4.13.2")
}
