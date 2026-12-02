plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.samsung.android.app.routines"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.samsung.android.app.routines"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-transport"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs.getByName("debug") {
        storeFile = rootProject.file(
            providers.environmentVariable("WATCHSYNC_DEBUG_KEYSTORE")
                .orElse("build/watchsync-debug.keystore").get()
        )
        enableV4Signing = false
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("io.github.libxposed:service:102.0.0")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("androidx.activity:activity-compose:1.12.4")
    val miuix = "0.9.5-rc03"
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-material-android:$miuix")
}
