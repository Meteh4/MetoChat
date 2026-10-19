@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import com.metoly.metochat.buildlogic.applyPlugin
import com.metoly.metochat.buildlogic.configureKotlinMultiplatform
import java.io.File
import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task

/**
 * Base convention for every Kotlin Multiplatform library module.
 * Targets: Android, iosArm64, iosSimulatorArm64, Desktop (JVM).
 */
@Suppress("unused")
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            applyPlugin("kotlinMultiplatform")
            applyPlugin("androidMultiplatformLibrary")
            configureKotlinMultiplatform()

            // Immediately normalize any pre-existing KSP and BuildKonfig sources on disk during
            // Gradle Sync so IDE inspections see updated files even before generator tasks re-run.
            postProcessKspFiles(
                listOf(
                    layout.buildDirectory.get().asFile.resolve("generated/ksp"),
                    layout.buildDirectory.get().asFile.resolve("generated/source/buildConfig"),
                ),
            )

            tasks.matching {
                it.name.startsWith("ksp") || it.name.startsWith("generateBuildKonfig")
            }.configureEach {
                inputs.property("suppressGeneratedIdeWarnings", 19)
                doLast(PostProcessKspGeneratedSourcesAction())
            }
        }
    }
}

/**
 * Rewrites KSP-generated Kotlin files (such as Room `_Impl` classes) to clean up redundant
 * qualifiers, double-underscore private property names, split declarations/assignments, `map.put()`
 * calls, `.equals()` calls, unnamed boolean arguments on `performSuspending`, unmutated
 * `var _index` locals, and `if`/`else` branch assignments, and ensures a single file-level
 * `@file:Suppress(...)` annotation is present.
 *
 * Implemented as a standalone [Action] class operating only on `task.outputs.files` so Gradle's
 * configuration cache never serializes a script or plugin receiver and parallel KSP tasks never
 * touch each other's output directories.
 */
private class PostProcessKspGeneratedSourcesAction : Action<Task> {
    override fun execute(task: Task) {
        postProcessKspFiles(task.outputs.files.files)
    }
}

private fun postProcessKspFiles(roots: Iterable<File>) {
    val doubleUnderscoreRegex = Regex("""\b__([A-Za-z0-9]+)\b""")
    val negatedEqualsRegex = Regex("""!(_[A-Za-z0-9_]+)\.equals\((_[A-Za-z0-9_]+)\)""")
    val positiveEqualsRegex = Regex("""\b(_[A-Za-z0-9_]+)\.equals\((_[A-Za-z0-9_]+)\)""")
    val putCallRegex = Regex("""^(\s+)([A-Za-z0-9_]+)\.put\(([^,\n]+),\s*([^)\n]+)\)$""", RegexOption.MULTILINE)
    val splitAssignRegex = Regex("""^(\s+)val (_[A-Za-z0-9_]+): ([^\n=]+)\n\1\2 = """, RegexOption.MULTILINE)
    val nullableValIfAssignRegex = Regex(
        """^(\s+)val (_[A-Za-z0-9_]+): ([^\n=]+)\n\1if \((_stmt\.isNull\([^\n]+\))\) \{\n\1  \2 = null\n\1\} else \{\n\1  \2 = ([^\n]+)\n\1\}""",
        RegexOption.MULTILINE,
    )
    val nullableIfAssignRegex = Regex(
        """^(\s+)if \((_stmt\.isNull\([^\n]+\))\) \{\n\1  (_[A-Za-z0-9_]+) = null\n\1\} else \{\n\1  \3 = ([^\n]+)\n\1\}""",
        RegexOption.MULTILINE,
    )
    val stepIfAssignRegex = Regex(
        """^(\s+)val (_[A-Za-z0-9_]+): ([^\n=]+)\n\1if \(_stmt\.step\(\)\) \{\n([\s\S]*?)\1  \2 = ([\s\S]*?)\n\1\} else \{\n\1  \2 = null\n\1\}""",
        RegexOption.MULTILINE,
    )
    val performSuspendingRegex = Regex("""performSuspending\(_+db,\s*(true|false),\s*(true|false)\)""")
    val stmtBlockRegex = Regex("""var _index: Int = 1\b[\s\S]*?_stmt\.close\(\)""")
    val existingSuppressRegex = Regex("""@file:Suppress\([\s\S]*?\)[ \t]*\r?\n*""")
    val suppression =
        "@file:Suppress(\"RedundantSuppression\", \"SpellCheckingInspection\", \"ConvertToStringTemplate\", \"LiftReturnOrAssignment\", \"ConvertTryFinallyToUseCall\", \"CanBeParameter\", \"unused\", \"UnusedSymbol\", \"CanBeVal\", \"BooleanLiteralArgument\", \"RedundantVisibilityModifier\", \"RemoveRedundantQualifierName\", \"RemoveExplicitTypeArguments\", \"JoinDeclarationAndAssignment\", \"ReplacePutWithAssignment\", \"ReplaceGetOrSet\", \"ReplaceCallWithBinaryOperator\", \"UnnecessaryVariable\", \"RedundantUnitReturnType\", \"RedundantSamConstructor\", \"RedundantLambdaArrow\", \"LocalVariableName\", \"PropertyName\", \"FunctionName\", \"ClassName\", \"ConstPropertyName\", \"PrivatePropertyName\", \"MayBeConstant\", \"ArrayInDataClass\", \"UnusedReceiverParameter\")\n"

    roots
        .filter { it.exists() }
        .forEach { outputRoot ->
            outputRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { ktFile ->
                    val original = ktFile.readText()
                    val transformed = original
                        .replace("com.metoly.metochat.core.database.MetoDatabase", "MetoDatabase")
                        .replace("RoomOpenDelegate.ValidationResult", "ValidationResult")
                        .replace(
                            "val _autoMigrations: MutableList<Migration> = mutableListOf()",
                            "val _autoMigrations: MutableList<Migration> = ArrayList(autoMigrationSpecs.size)",
                        )
                        .let { doubleUnderscoreRegex.replace(it, "_$1") }
                        .let { negatedEqualsRegex.replace(it, "$1 != $2") }
                        .let { positiveEqualsRegex.replace(it, "$1 == $2") }
                        .let { performSuspendingRegex.replace(it, "performSuspending(_db, isReadOnly = $1, inTransaction = $2)") }
                        .let { putCallRegex.replace(it, "$1$2[$3] = $4") }
                        .let { splitAssignRegex.replace(it, "$1val $2: $3 = ") }
                        .let { nullableValIfAssignRegex.replace(it, "$1val $2: $3 = if ($4) {\n$1  null\n$1} else {\n$1  $5\n$1}") }
                        .let { nullableIfAssignRegex.replace(it, "$1$3 = if ($2) {\n$1  null\n$1} else {\n$1  $4\n$1}") }
                        .let { stepIfAssignRegex.replace(it, "$1val $2: $3 = if (_stmt.step()) {\n$4$1  $5\n$1} else {\n$1  null\n$1}") }
                        .let { text ->
                            stmtBlockRegex.replace(text) { match ->
                                val block = match.value
                                if ("_index++" in block || "_index +=" in block) {
                                    block
                                } else {
                                    block.replaceFirst("var _index: Int = 1", "val _index: Int = 1")
                                }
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
