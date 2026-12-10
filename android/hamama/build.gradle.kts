plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21"
}

android {
    namespace = "app.hamama"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.hamama"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        vectorDrawables.useSupportLibrary = true

        // Default to the emulator's view of the host machine. Point this at the
        // deployed API for a release build:
        //   ./gradlew assembleRelease -Phamama.apiBase=https://api.hamama.app
        val apiBase = (project.findProperty("hamama.apiBase") as String?)
            ?: "http://10.0.2.2:8787"
        buildConfigField("String", "API_BASE", "\"$apiBase\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Wire in the same keystore as the Wesal app when it exists so CI can
            // sign without extra secrets. Never commit a keystore.
            val ks = file("../app/wesal-release.jks")
            signingConfig = if (ks.exists()) {
                signingConfigs.create("release") {
                    storeFile = ks
                    storePassword = System.getenv("KEYSTORE_PASS") ?: "wesal2026"
                    keyAlias = System.getenv("KEY_ALIAS") ?: "wesal"
                    keyPassword = System.getenv("KEY_PASS") ?: "wesal2026"
                }
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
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
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Socket + JSON. OkHttp is the de-facto standard and its WebSocket client is
    // well tested against proxies and flaky mobile networks.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // The device secret is the user's entire account, so it lives in
    // EncryptedSharedPreferences (hardware-backed Keystore) rather than plain prefs.
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
