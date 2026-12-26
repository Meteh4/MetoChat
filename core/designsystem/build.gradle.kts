@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.compose)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            // Implementation detail: features use MetoBackdrop / MetoGlassSurface, never Haze types.
            implementation(libs.haze)
            // Liquid glass where runtime shaders exist; frosted blur on older Android (see MetoGlass.kt).
            implementation(libs.haze.glass)
            implementation(libs.haze.glass.material3)
            implementation(libs.haze.blur)
            implementation(libs.haze.blur.materials)
            implementation(libs.compose.material3.adaptive)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.core.designsystem.resources"
    generateResClass = always
}
