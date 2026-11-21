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
    implementation(libs.androidx.startup.runtime)
    // FileKit's App Startup provider runs in the default process only; initialize it explicitly
    // before Koin so the debug process-death probe can create Room in its secondary process too.
    implementation(libs.filekit.core)
    // Supabase Auth's no-arg Settings provider is also process-local; initialize it before Koin.
    implementation(libs.multiplatform.settings.no.arg)
    implementation(libs.koin.android)
    implementation(libs.firebase.messaging)
    // Home-screen widgets: Jetpack Glance AppWidget (ADR 0049). Android-only, so it is declared on
    // the app shell rather than in commonMain.
    implementation(libs.androidx.glance.appwidget)
    // Logging: the push service reports what FCM delivered, so a missing notification can be traced
    // with `adb logcat` (R-*: logging uses Kermit, never println).
    implementation(libs.kermit)

    androidTestImplementation(project(":core:crypto"))
    // Direct UniFFI calls let the native smoke test report raw bootstrap/linker errors instead of
    // only the production runtime's payload-free failure category.
    androidTestImplementation(project(":core:crypto:mls-bindings"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}

android {
    namespace = "com.metoly.metochat"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    // Keep debug-only probe Activities in the Android variant's Kotlin compilation inputs.
    sourceSets {
        getByName("debug") {
            java.srcDir("src/debug/kotlin")
        }
    }

    defaultConfig {
        applicationId = "com.metoly.metochat"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
