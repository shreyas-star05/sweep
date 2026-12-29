plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sweep.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sweep.app"
        minSdk = 30          // Android 11+: needed for the system recycle bin (trash) API
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"

        // Phones only. The emulator test adds x86_64 with -PtestAbi=x86_64.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + listOfNotNull(findProperty("testAbi") as String?) }
    }

    // One fixed key, so every new build installs over the previous one and keeps your data.
    signingConfigs {
        create("sweep") {
            storeFile = file("sweep.jks")
            storePassword = "sweepkey"
            keyAlias = "sweep"
            keyPassword = "sweepkey"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("sweep")
        }
        debug {
            signingConfig = signingConfigs.getByName("sweep")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Runs the small on-device image model used by "Pull the rest". No network.
    implementation("com.google.ai.edge.litert:litert:1.4.0")

    // Image loading only (local files). The app has no internet permission.
    implementation("io.coil-kt:coil-compose:2.7.0")
}
