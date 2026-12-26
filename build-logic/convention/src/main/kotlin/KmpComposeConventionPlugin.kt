@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import com.metoly.metochat.buildlogic.applyPlugin
import com.metoly.metochat.buildlogic.androidLibrary
import com.metoly.metochat.buildlogic.kotlinMultiplatform
import com.metoly.metochat.buildlogic.libs
import com.metoly.metochat.buildlogic.library
import java.io.File
import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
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

            // Never remove KGP's task-managed resource outputs during configuration: native
            // string accessors contain byte offsets into the packaged .cvr files.
            // Compose Resource Generator (KotlinPoet) wraps `impl` in backticks in package headers
            // and emits `map.put(...)` calls in resource collectors; rewrite those patterns in the
            // generated sources and add file-level suppressions for remaining generator artifacts.
            // The generated collector functions must keep their upstream `_collect<SourceSet><Chunk>Resources`
            // names: `GenerateActualResourceCollectorsTask` decides which collectors exist by searching the
            // accessor file's *text* for that exact underscored name, so renaming them makes every actual
            // collector task warn "A function '...' is not found" and silently drop the chunk, leaving
            // `Res.allStrings`/`allDrawables`/`allFonts`/`allPlurals` empty on that target. The leading
            // underscore is an IDE naming inspection only and is already covered by the file-level
            // `FunctionName`/`PrivatePropertyName` suppressions below.
            postProcessComposeResourceFiles(
                listOf(layout.buildDirectory.get().asFile.resolve("generated/compose/resourceGenerator/kotlin")),
            )

            tasks.matching {
                it.name == "generateResClass" ||
                    it.name == "generateComposeResClass" ||
                    it.name.startsWith("generateResourceAccessorsFor") ||
                    it.name.startsWith("generateExpectResourceCollectorsFor") ||
                    it.name.startsWith("generateActualResourceCollectorsFor")
            }.configureEach {
                inputs.property("suppressGeneratedIdeWarnings", 19)
                doLast(PostProcessComposeResourcesAction())
            }
        }
    }
}

/**
 * Post-processes each Compose Multiplatform resource generator task's own output directory with a
 * standalone [Action] class so Gradle's configuration cache never serializes a plugin or script
 * receiver and parallel resource tasks never touch each other's files.
 */
private class PostProcessComposeResourcesAction : Action<Task> {
    override fun execute(task: Task) {
        postProcessComposeResourceFiles(task.outputs.files.files)
    }
}

private fun postProcessComposeResourceFiles(roots: Iterable<File>) {
    val putCallRegex = Regex("""^(\s+)([A-Za-z0-9_]+)\.put\(([^,\n]+),\s*([^)\n]+)\)$""", RegexOption.MULTILINE)
    val composeResourcePathConcatRegex = Regex(""""(composeResources/[^"]+)" \+ path\b""")
    val existingSuppressRegex = Regex("""@file:Suppress\([\s\S]*?\)[ \t]*\r?\n*""")
    val suppression =
        "@file:Suppress(\"RedundantSuppression\", \"SpellCheckingInspection\", \"ConvertToStringTemplate\", \"LiftReturnOrAssignment\", \"ConvertTryFinallyToUseCall\", \"CanBeParameter\", \"unused\", \"UnusedSymbol\", \"CanBeVal\", \"BooleanLiteralArgument\", \"RemoveRedundantBackticks\", \"RedundantVisibilityModifier\", \"RemoveRedundantQualifierName\", \"RemoveExplicitTypeArguments\", \"JoinDeclarationAndAssignment\", \"ReplacePutWithAssignment\", \"ReplaceGetOrSet\", \"ReplaceCallWithBinaryOperator\", \"UnnecessaryVariable\", \"RedundantUnitReturnType\", \"RedundantSamConstructor\", \"RedundantLambdaArrow\", \"LocalVariableName\", \"PropertyName\", \"FunctionName\", \"ClassName\", \"ConstPropertyName\", \"PrivatePropertyName\", \"MayBeConstant\", \"ArrayInDataClass\", \"UnusedReceiverParameter\")\n"

    roots
        .filter { it.exists() }
        .forEach { outputRoot ->
            outputRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { ktFile ->
                    val original = ktFile.readText()
                    val transformed = original
                        .replace(".`impl`.", ".impl.")
                        .let { putCallRegex.replace(it, "$1$2[$3] = $4") }
                        .let { text ->
                            composeResourcePathConcatRegex.replace(text) { match ->
                                "\"${match.groupValues[1]}\$path\""
                            }
                        }
                    val cleaned = existingSuppressRegex.replace(transformed, "").trimStart('\r', '\n')
                    val updated = suppression + cleaned
                    if (updated != original) {
                        ktFile.writeText(updated)
                    }
                }
        }
}
