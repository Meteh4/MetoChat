import com.metoly.metochat.buildlogic.applyPlugin
import com.metoly.metochat.buildlogic.androidLibrary
import com.metoly.metochat.buildlogic.kotlinMultiplatform
import com.metoly.metochat.buildlogic.libs
import com.metoly.metochat.buildlogic.library
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

/**
 * Adds Compose Multiplatform (UI, Material 3, resources) on top of `metochat.kmp.library`.
 *
 * Compose compiler reports: `./gradlew assemble -Pmetochat.composeReports=true`
 * (output in `build/compose-reports`).
 */
class KmpComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("metochat.kmp.library")
            applyPlugin("composeMultiplatform")
            applyPlugin("composeCompiler")

            extensions.configure<ComposeCompilerGradlePluginExtension> {
                stabilityConfigurationFiles.add(
                    rootProject.layout.projectDirectory.file("compose-stability.conf"),
                )
                if (providers.gradleProperty("metochat.composeReports").orNull == "true") {
                    reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
                    metricsDestination.set(layout.buildDirectory.dir("compose-reports"))
                }
            }

            kotlinMultiplatform {
                // Compose resources are packaged as Android assets.
                androidLibrary {
                    androidResources {
                        enable = true
                    }
                }
                sourceSets.getByName("commonMain").dependencies {
                    implementation(libs.library("compose-runtime"))
                    implementation(libs.library("compose-foundation"))
                    implementation(libs.library("compose-ui"))
                    implementation(libs.library("compose-material3"))
                    implementation(libs.library("compose-components-resources"))
                    implementation(libs.library("compose-uiToolingPreview"))
                }
            }

            // Preview tooling at Android runtime only (never part of the compile classpath).
            configurations.matching { it.name == "androidRuntimeClasspath" }.configureEach {
                dependencies.addLater(libs.library("compose-uiTooling"))
            }
        }
    }
}
