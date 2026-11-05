@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import org.gradle.api.tasks.Exec
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

// The JNI pair is generated outside Gradle. Check the actual ELF exports before APK packaging:
// Kotlin alone can compile against a stale .so, then crash on first MLS use. This is a build
// refusal, not a fallback to an older/unencrypted transport or an automatic vault reset.
val verifyAndroidMlsNative = tasks.register<Exec>("verifyAndroidMlsNative") {
    commandLine("python3", rootProject.file("scripts/verify-android-mls-native.py").absolutePath)
}
tasks.matching { it.name == "preBuild" || it.name.startsWith("pre") && it.name.endsWith("Build") }
    .configureEach { dependsOn(verifyAndroidMlsNative) }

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
    // FCM may stop the process before a cold MLS catch-up or encrypted thumbnail finishes.
    implementation(libs.androidx.work.runtime.ktx)
    // Logging: the push service reports what FCM delivered, so a missing notification can be traced
    // with `adb logcat` (R-*: logging uses Kermit, never println).
    implementation(libs.kermit)
    testImplementation(kotlin("test"))
}

android {
    namespace = "com.metoly.metochat"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.metoly.metochat"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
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
