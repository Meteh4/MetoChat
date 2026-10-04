plugins {
    alias(libs.plugins.metochat.kmp.library)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.domain)
            implementation(projects.core.network)
            implementation(libs.koin.core)
            implementation(libs.kermit)
        }
    }
}
