plugins {
    alias(libs.plugins.metochat.kmp.feature.api)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // Routes carry media sources (MediaViewerRoute).
            api(projects.core.model)
        }
    }
}
