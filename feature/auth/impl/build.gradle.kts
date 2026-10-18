@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.feature.impl)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.feature.auth.api)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.feature.auth.impl.resources"
    generateResClass = always
}
