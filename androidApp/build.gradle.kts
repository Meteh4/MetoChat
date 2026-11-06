@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":shared"))
    // The Firebase service below reports the installation id and needs the app's foreground state.
    implementation(project(":core:data"))
    implementation(project(":core:domain"))
    implementation(project(":core:model"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.koin.android)
    implementation(libs.firebase.messaging)
    // Home-screen widgets: Jetpack Glance AppWidget (ADR 0049). Android-only, so it is declared on
    // the app shell rather than in commonMain.
    implementation(libs.androidx.glance.appwidget)
    // Logging: the push service reports what FCM delivered, so a missing notification can be traced
    // with `adb logcat` (R-*: logging uses Kermit, never println).
    implementation(libs.kermit)
}

// The version a release carries. CD passes the tag's name and the run number
// (`.github/workflows/cd.yml`); the defaults keep a local build exactly as it was.
val appVersionName = providers.gradleProperty("metochat.versionName").getOrElse("1.0")
val appVersionCode = providers.gradleProperty("metochat.versionCode").getOrElse("1").toIntOrNull() ?: 1

android {
    namespace = "com.metoly.metochat"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.metoly.metochat"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersionName
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    lint {
        disable += "ObsoleteSdkInt"
    }
}
