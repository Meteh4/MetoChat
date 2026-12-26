@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.library)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(libs.androidx.navigation3.ui)
        }
    }
}
