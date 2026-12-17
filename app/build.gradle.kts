plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.unifiedplayer"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.unifiedplayer"
        minSdk = 24
        targetSdk = 34
        // Version numbers are intentionally unchanged by the Kotlin conversion (treated as the initial version).
        versionCode = 2
        versionName = "2.0"
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // Media3 marks most of its player API @UnstableApi. Java only warns about that, Kotlin refuses to
        // compile without this opt-in. It is a compiler flag, not a dependency.
        freeCompilerArgs += "-opt-in=androidx.media3.common.util.UnstableApi"
    }
}

// Still only one dependency family: AndroidX Media3 (ExoPlayer). Nothing was added for Kotlin:
// no AndroidX core-ktx, no coroutines, no appcompat. (kotlin-stdlib is added automatically by the Kotlin plugin.)
dependencies {
    val media3 = "1.3.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3")
    implementation("androidx.media3:media3-ui:$media3")
}
