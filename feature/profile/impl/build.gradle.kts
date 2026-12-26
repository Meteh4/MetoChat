@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.feature.impl)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.feature.profile.api)
            implementation(projects.core.common)
            implementation(projects.core.domain)
            implementation(projects.core.ui)
            // The profile photo picker (the group photo picker uses the same).
            implementation(libs.filekit.dialogs.compose)
            // StorageViewModel and DevicesViewModel format instants themselves; the dependency is
            // declared here rather than borrowed from `core:ui`'s transitive edge.
            implementation(libs.kotlinx.datetime)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.feature.profile.impl.resources"
    generateResClass = always
}
