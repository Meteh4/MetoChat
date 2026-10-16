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
@Suppress("unused")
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

            // Preview tooling at Android runtime only (never part of the compilation classpath).
            configurations.matching { it.name == "androidRuntimeClasspath" }.configureEach {
                dependencies.addLater(libs.library("compose-uiTooling"))
            }

            // Compose Resource Generator (KotlinPoet) wraps `impl` in backticks in package headers
            // and emits `map.put(...)` calls in resource collectors; strip redundant backticks and
            // prepend file-level suppressions so IDE inspections stay clean.
            tasks.matching {
                it.name == "generateResClass" ||
                    it.name.startsWith("generateResourceAccessorsFor") ||
                    it.name.startsWith("generateExpectResourceCollectorsFor") ||
                    it.name.startsWith("generateActualResourceCollectorsFor")
            }.configureEach {
                inputs.property("suppressGeneratedIdeWarnings", 5)
                val composeGeneratedRoot = layout.buildDirectory.dir("generated/compose/resourceGenerator/kotlin")
                doLast {
                    val suppression =
                        "@file:Suppress(\"unused\", \"UnusedSymbol\", \"CanBeVal\", \"RemoveRedundantBackticks\", \"RedundantVisibilityModifier\", \"RemoveRedundantQualifierName\", \"RemoveExplicitTypeArguments\", \"JoinDeclarationAndAssignment\", \"ReplacePutWithAssignment\", \"ReplaceGetOrSet\", \"UnnecessaryVariable\", \"RedundantUnitReturnType\", \"LocalVariableName\", \"PropertyName\", \"FunctionName\", \"ClassName\", \"MayBeConstant\")\n"
                    val roots = outputs.files.files + listOfNotNull(composeGeneratedRoot.orNull?.asFile)
                    roots.filter { it.exists() }.forEach { outputRoot ->
                        outputRoot.walkTopDown()
                            .filter { it.isFile && it.extension == "kt" }
                            .forEach { ktFile ->
                                val content = ktFile.readText().replace(".`impl`.", ".impl.")
                                if (!content.startsWith(suppression)) {
                                    val cleaned = content.lineSequence()
                                        .dropWhile { it.startsWith("@file:Suppress(") }
                                        .joinToString("\n")
                                    ktFile.writeText(suppression + cleaned)
                                } else {
                                    ktFile.writeText(content)
                                }
                            }
                    }
                }
            }
        }
    }
}
