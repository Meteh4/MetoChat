@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.feature.impl)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.feature.home.api)
            // Only the tab routes: the tab screens themselves come from the root entry provider.
            implementation(projects.feature.conversations.api)
            implementation(projects.feature.groups.api)
            implementation(projects.feature.profile.api)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.feature.home.impl.resources"
    generateResClass = always
}
