plugins {
    alias(libs.plugins.metochat.kmp.compose)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.designsystem)
            api(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.coil.compose)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.core.ui.resources"
    generateResClass = always
}
