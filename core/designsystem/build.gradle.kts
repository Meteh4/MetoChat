plugins {
    alias(libs.plugins.metochat.kmp.compose)
}

kotlin {
    explicitApi()
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.core.designsystem.resources"
    generateResClass = always
}
