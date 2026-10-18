@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import com.metoly.metochat.buildlogic.applyPlugin
import com.metoly.metochat.buildlogic.kotlinMultiplatform
import com.metoly.metochat.buildlogic.libs
import com.metoly.metochat.buildlogic.library
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Convention for `:feature:<name>:impl` modules (screens, ViewModels, Koin module, entry installer).
 * Wires the common UI/DI/navigation stack so feature build files only list feature-specific deps.
 */
@Suppress("unused")
class KmpFeatureImplConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("metochat.kmp.compose")
            applyPlugin("kotlinSerialization")

            kotlinMultiplatform {
                sourceSets.getByName("commonMain").dependencies {
                    implementation(project(":core:common"))
                    implementation(project(":core:model"))
                    implementation(project(":core:domain"))
                    implementation(project(":core:designsystem"))
                    implementation(project(":core:ui"))
                    implementation(project(":core:navigation"))

                    implementation(libs.library("androidx-lifecycle-viewmodel"))
                    implementation(libs.library("androidx-lifecycle-viewmodelCompose"))
                    implementation(libs.library("androidx-lifecycle-runtimeCompose"))
                    implementation(libs.library("androidx-lifecycle-viewmodelNavigation3"))
                    implementation(libs.library("androidx-navigation3-ui"))

                    implementation(libs.library("koin-core"))
                    implementation(libs.library("koin-compose"))
                    implementation(libs.library("koin-compose-viewmodel"))

                    implementation(libs.library("kotlinx-coroutines-core"))
                    implementation(libs.library("kotlinx-collections-immutable"))
                    implementation(libs.library("kermit"))
                }
                sourceSets.getByName("commonTest").dependencies {
                    implementation(libs.library("kotlinx-coroutines-test"))
                    implementation(libs.library("turbine"))
                }
            }
        }
    }
}
