@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    `kotlin-dsl`
}

group = "com.metoly.metochat.buildlogic"

dependencies {
    // compileOnly: the real plugin classes are provided by the root build (`apply false`).
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.composeCompiler.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("kmpLibrary") {
            id = libs.plugins.metochat.kmp.library.get().pluginId
            implementationClass = "KmpLibraryConventionPlugin"
        }
        register("kmpCompose") {
            id = libs.plugins.metochat.kmp.compose.get().pluginId
            implementationClass = "KmpComposeConventionPlugin"
        }
        register("kmpFeatureApi") {
            id = libs.plugins.metochat.kmp.feature.api.get().pluginId
            implementationClass = "KmpFeatureApiConventionPlugin"
        }
        register("kmpFeatureImpl") {
            id = libs.plugins.metochat.kmp.feature.impl.get().pluginId
            implementationClass = "KmpFeatureImplConventionPlugin"
        }
    }
}
