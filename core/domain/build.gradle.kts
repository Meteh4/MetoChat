plugins {
    alias(libs.plugins.metochat.kmp.library)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.common)
            api(projects.core.model)
            implementation(libs.koin.core)
        }
    }
}
