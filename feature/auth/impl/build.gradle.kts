plugins {
    alias(libs.plugins.metochat.kmp.feature.impl)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.feature.auth.api)
            implementation(libs.compose.material3.adaptive)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.feature.auth.impl.resources"
    generateResClass = always
}
