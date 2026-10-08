plugins {
    alias(libs.plugins.metochat.kmp.compose)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.designsystem)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.coil.compose)
        }
    }
}
