plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.cadence.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cadence.player"
        minSdk = 26
        targetSdk = 34
        versionCode = 23
        versionName = "2.2.2"
        vectorDrawables { useSupportLibrary = true }
    }

    // The release key is never stored in the repository. CI restores it from GitHub secrets
    // (CADENCE_KEYSTORE_BASE64 / CADENCE_KEYSTORE_PASSWORD); local builds fall back to the debug key.
    val keystorePath: String? = System.getenv("CADENCE_KEYSTORE")
    signingConfigs {
        if (keystorePath != null) {
            create("cadence") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("CADENCE_KEYSTORE_PASSWORD")
                keyAlias = "cadence"
                keyPassword = System.getenv("CADENCE_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName(if (keystorePath != null) "cadence" else "debug")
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
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.palette:palette-ktx:1.0.0")

    // Installs the startup profile (src/main/baseline-prof.txt) on phones that don't get it from a store.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // Kept at 1.4.1: the DJ loop engine (LoopingAudioSink) is written and tested against it.
    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-common:$media3")
    implementation("com.google.guava:guava:33.2.1-android")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Reads and writes the information inside music files (title, artist, cover, lyrics). LGPL.
    implementation("net.jthink:jaudiotagger:3.0.1")

    testImplementation("junit:junit:4.13.2")
}
