plugins {
    alias(libs.plugins.metochat.kmp.compose)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            // Implementation detail: features use MetoBackdrop / MetoGlassSurface, never Haze types.
            implementation(libs.haze)
            implementation(libs.haze.blur)
            implementation(libs.haze.blur.materials)
            implementation(libs.compose.material3.adaptive)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.core.designsystem.resources"
    generateResClass = always
}
