plugins {
    alias(libs.plugins.metochat.kmp.feature.impl)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.feature.conversations.api)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.feature.conversations.impl.resources"
    generateResClass = always
}
