@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.feature.impl)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.feature.profile.api)
            // The profile photo picker (the group photo picker uses the same).
            implementation(libs.filekit.dialogs.compose)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.feature.profile.impl.resources"
    generateResClass = always
}
