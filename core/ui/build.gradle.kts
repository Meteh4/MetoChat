@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.compose)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.designsystem)
            api(projects.core.model)
            api(libs.kotlinx.datetime)
            implementation(projects.core.common)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.coil.compose)
            // The shared full-screen profile-photo viewer uses the same zoom as chat media.
            implementation(libs.telephoto.zoomable)
            // Request headers of OpenStreetMap tiles (identifying User-Agent).
            implementation(libs.coil.network.core)
            implementation(libs.filekit.dialogs.compose)
            implementation(libs.kermit)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            // Runtime permission requests.
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.core.ktx)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.core.ui.resources"
    generateResClass = always
}
